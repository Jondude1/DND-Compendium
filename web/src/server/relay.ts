/**
 * The relay: a small WebSocket switchboard so friends' browsers can reach a host that can't take
 * incoming connections, such as the DM's phone.
 *
 * It knows nothing about the game. It opens rooms for hosts that hold the relay key, gives each
 * browser a connection id, checks frames for size, rate and shape, and passes them along.
 * It stores nothing on disk and logs no message content.
 */
import { createServer, type IncomingMessage, type Server } from "node:http";
import { randomBytes, randomInt, timingSafeEqual, createHash } from "node:crypto";
import type { Duplex } from "node:stream";
import { WebSocketServer, WebSocket, type RawData } from "ws";
import {
  HostToRelay,
  MAX_HOST_FRAME,
  MAX_PLAYER_FRAME,
  PlayerMessage,
  PROTOCOL_VERSION,
  RoomCode,
  parseFrame,
  type RelayErrorCode,
} from "../shared/protocol.js";
import { TokenBucket } from "./rate.js";

export interface RelayOptions {
  /** Hosts must send this key to open a room. Required. */
  hostKey: string;
  /** Build id served at /version. */
  version: string;
  /** How long a room waits for its host to come back. Default 10 minutes. */
  graceMs?: number;
  /** Most browsers in one room. Default 16. */
  maxConns?: number;
  /** Most rooms at once. Default 200. */
  maxRooms?: number;
  /** Browser origins allowed to join, such as https://you.github.io. Empty allows any. */
  allowedOrigins?: string[];
  /** How long a host has to send `open`. Default 10 seconds. */
  openTimeoutMs?: number;
  /** Keep-alive ping interval. Default 30 seconds. */
  pingMs?: number;
}

export interface Relay {
  server: Server;
  /** Number of rooms open now, for tests and health checks. */
  roomCount(): number;
  close(): Promise<void>;
}

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

interface Room {
  code: string;
  secretHash: Buffer;
  host?: WebSocket;
  conns: Map<string, WebSocket>;
  nextConn: number;
  graceTimer?: NodeJS.Timeout;
}

type Alive = WebSocket & { isAlive?: boolean };

function sha256(s: string): Buffer {
  return createHash("sha256").update(s).digest();
}

function sameSecret(a: string, b: Buffer): boolean {
  return timingSafeEqual(sha256(a), b);
}

function send(ws: WebSocket | undefined, obj: unknown): void {
  if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj));
}

function rawToString(data: RawData): string {
  if (Array.isArray(data)) return Buffer.concat(data).toString("utf8");
  if (data instanceof ArrayBuffer) return Buffer.from(data).toString("utf8");
  return data.toString("utf8");
}

export function createRelay(opts: RelayOptions): Relay {
  if (!opts.hostKey || opts.hostKey.length < 16) {
    throw new Error("The relay needs a host key of at least 16 characters (RELAY_HOST_KEY).");
  }
  const graceMs = opts.graceMs ?? 10 * 60_000;
  const maxConns = opts.maxConns ?? 16;
  const maxRooms = opts.maxRooms ?? 200;
  const openTimeoutMs = opts.openTimeoutMs ?? 10_000;
  const pingMs = opts.pingMs ?? 30_000;
  const allowed = new Set((opts.allowedOrigins ?? []).filter(Boolean));
  const hostKeyHash = sha256(opts.hostKey);
  const rooms = new Map<string, Room>();

  const server = createServer((req, res) => {
    const url = new URL(req.url ?? "/", "http://relay");
    res.setHeader("Cache-Control", "no-store");
    res.setHeader("X-Content-Type-Options", "nosniff");
    if (req.method === "GET" && url.pathname === "/healthz") {
      res.writeHead(200, { "Content-Type": "application/json" }).end(JSON.stringify({ ok: true, rooms: rooms.size }));
    } else if (req.method === "GET" && url.pathname === "/version") {
      res.writeHead(200, { "Content-Type": "application/json", "Access-Control-Allow-Origin": "*" }).end(
        JSON.stringify({ version: opts.version, protocol: PROTOCOL_VERSION }),
      );
    } else {
      res.writeHead(404, { "Content-Type": "text/plain" }).end("Not found");
    }
  });

  const hostWss = new WebSocketServer({ noServer: true, maxPayload: MAX_HOST_FRAME + 4096 });
  const playWss = new WebSocketServer({ noServer: true, maxPayload: MAX_PLAYER_FRAME });

  server.on("upgrade", (req: IncomingMessage, socket: Duplex, head: Buffer) => {
    const url = new URL(req.url ?? "/", "http://relay");
    if (url.pathname === "/host") {
      hostWss.handleUpgrade(req, socket, head, (ws) => onHost(ws));
      return;
    }
    const m = /^\/play\/([A-Za-z0-9]{6})$/.exec(url.pathname);
    if (m) {
      const origin = req.headers.origin;
      if (allowed.size > 0 && (!origin || !allowed.has(origin))) {
        socket.write("HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n");
        socket.destroy();
        return;
      }
      const code = m[1]!.toUpperCase();
      playWss.handleUpgrade(req, socket, head, (ws) => onPlayer(ws, code));
      return;
    }
    socket.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n");
    socket.destroy();
  });

  function newCode(): string {
    for (;;) {
      let c = "";
      for (let i = 0; i < 6; i++) c += CODE_ALPHABET[randomInt(CODE_ALPHABET.length)];
      if (!rooms.has(c)) return c;
    }
  }

  function closeRoom(room: Room, why: "no_room"): void {
    if (room.graceTimer) clearTimeout(room.graceTimer);
    for (const ws of room.conns.values()) {
      send(ws, { t: "relay", state: why });
      ws.close(4404, "Room closed");
    }
    room.conns.clear();
    if (room.host && room.host.readyState === WebSocket.OPEN) room.host.close(1000, "Room closed");
    rooms.delete(room.code);
  }

  function onHost(ws: WebSocket): void {
    let room: Room | undefined;
    const timer = setTimeout(() => ws.close(4408, "Send open first"), openTimeoutMs);
    (ws as Alive).isAlive = true;
    ws.on("pong", () => ((ws as Alive).isAlive = true));

    const fail = (code: RelayErrorCode, close = false) => {
      send(ws, { t: "error", code });
      if (close) ws.close(4400, code);
    };

    ws.on("message", (data, isBinary) => {
      if (isBinary) return fail("bad_frame");
      const msg = parseFrame(HostToRelay, rawToString(data));
      if (!msg) return fail("bad_frame", !room);

      if (!room) {
        if (msg.t !== "open") return fail("bad_frame", true);
        clearTimeout(timer);
        if (!timingSafeEqual(sha256(msg.key), hostKeyHash)) return fail("bad_key", true);
        if (msg.room !== undefined) {
          const existing = rooms.get(msg.room);
          if (!existing || !msg.secret || !sameSecret(msg.secret, existing.secretHash)) return fail("bad_room", true);
          room = existing;
          if (room.graceTimer) clearTimeout(room.graceTimer);
          room.graceTimer = undefined;
          const old = room.host;
          room.host = ws;
          if (old && old !== ws) old.close(4409, "Replaced by a newer host connection");
          send(ws, { t: "opened", room: room.code, secret: msg.secret, conns: [...room.conns.keys()] });
        } else {
          if (rooms.size >= maxRooms) return fail("bad_room", true);
          const secret = randomBytes(32).toString("base64url");
          room = { code: newCode(), secretHash: sha256(secret), host: ws, conns: new Map(), nextConn: 1 };
          rooms.set(room.code, room);
          send(ws, { t: "opened", room: room.code, secret, conns: [] });
        }
        for (const p of room.conns.values()) send(p, { t: "relay", state: "host_online" });
        return;
      }

      switch (msg.t) {
        case "open":
          return fail("bad_frame");
        case "to": {
          const target = room.conns.get(msg.conn);
          if (!target) return;
          const out = JSON.stringify(msg.msg);
          if (Buffer.byteLength(out) > MAX_HOST_FRAME) return fail("too_big");
          if (target.readyState === WebSocket.OPEN) target.send(out);
          return;
        }
        case "drop": {
          const target = room.conns.get(msg.conn);
          target?.close(4000, "Removed by the host");
          return;
        }
        case "close":
          return closeRoom(room, "no_room");
      }
    });

    ws.on("close", () => {
      clearTimeout(timer);
      if (!room || room.host !== ws) return;
      room.host = undefined;
      if (!rooms.has(room.code)) return;
      for (const p of room.conns.values()) send(p, { t: "relay", state: "host_offline" });
      const r = room;
      r.graceTimer = setTimeout(() => closeRoom(r, "no_room"), graceMs);
    });
    ws.on("error", () => ws.terminate());
  }

  function onPlayer(ws: WebSocket, code: string): void {
    const room = RoomCode.safeParse(code).success ? rooms.get(code) : undefined;
    if (!room) {
      send(ws, { t: "relay", state: "no_room" });
      ws.close(4404, "No such room");
      return;
    }
    if (room.conns.size >= maxConns) {
      send(ws, { t: "relay", state: "busy" });
      ws.close(4429, "Room is full");
      return;
    }
    const conn = `c${room.nextConn++}`;
    room.conns.set(conn, ws);
    (ws as Alive).isAlive = true;
    ws.on("pong", () => ((ws as Alive).isAlive = true));
    const bucket = new TokenBucket(30, 3); // 30 frames at once, 3 a second after that
    let strikes = 0;

    send(ws, { t: "relay", state: room.host ? "host_online" : "host_offline" });
    send(room.host, { t: "conn", conn, open: true });

    ws.on("message", (data, isBinary) => {
      if (!bucket.take()) {
        if (++strikes > 20) ws.close(4429, "Too many messages");
        return;
      }
      if (isBinary) return;
      const msg = parseFrame(PlayerMessage, rawToString(data));
      if (!msg) return;
      send(room.host, { t: "from", conn, msg });
    });
    ws.on("close", () => {
      if (room.conns.get(conn) === ws) {
        room.conns.delete(conn);
        send(room.host, { t: "conn", conn, open: false });
      }
    });
    ws.on("error", () => ws.terminate());
  }

  const heartbeat = setInterval(() => {
    for (const wss of [hostWss, playWss]) {
      for (const client of wss.clients) {
        const c = client as Alive;
        if (c.isAlive === false) {
          c.terminate();
          continue;
        }
        c.isAlive = false;
        c.ping();
      }
    }
  }, pingMs);
  heartbeat.unref();

  return {
    server,
    roomCount: () => rooms.size,
    close: async () => {
      clearInterval(heartbeat);
      for (const r of [...rooms.values()]) closeRoom(r, "no_room");
      for (const c of [...hostWss.clients, ...playWss.clients]) c.terminate();
      hostWss.close();
      playWss.close();
      await new Promise<void>((resolve) => server.close(() => resolve()));
    },
  };
}
