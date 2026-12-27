/**
 * A stand-in host for trying the website and testing it before the real host (the Kotlin `host/`
 * module on the DM's device) exists. It speaks the relay link and the player link exactly as
 * PROTOCOL.md says, and runs a tiny scripted scene.
 *
 * It is NOT the rules engine. Its "attack" is a single demo roll so the log has something to show.
 * Everything real (rules, dice, campaign, AI) belongs to the Kotlin modules.
 */
import { randomBytes, scryptSync, timingSafeEqual, randomUUID } from "node:crypto";
import WebSocket from "ws";
import {
  PROTOCOL_VERSION,
  RelayToHost,
  parseFrame,
  type HostMessage,
  type LogLine,
  type MapView,
  type PlayerMessage,
  type TokenView,
} from "../shared/protocol.js";

export interface DemoHostOptions {
  relayUrl: string;
  hostKey: string;
  campaign?: string;
  /** Seat new players in the next free hero without asking the DM. Default true. */
  autoSeat?: boolean;
  /** Fixed dice for tests. */
  roll?: (sides: number) => number;
}

interface Player {
  id: string;
  name: string;
  pinSalt: Buffer;
  pinHash: Buffer;
  resume: string;
  seat?: string;
  conn?: string;
  badPins: number[];
}

interface Seat {
  id: string;
  hero: string;
  className: string;
  tokenId: string;
}

const MAP_ROWS = [
  "############",
  "#....,,....#",
  "#.o......H.#",
  "#....##....#",
  "#....##..o.#",
  "#.,........#",
  "#......,,..#",
  "############",
];
const LIGHT_ROWS = [
  "xxxxxxxxxxxx",
  "xddddddddddx",
  "xdbbbbbbbbdx",
  "xdbbbbbbbbdx",
  "xdbbbbbbbbdx",
  "xdbbbbbbbbdx",
  "xddddddddddx",
  "xxxxxxxxxxxx",
];

const SEATS: Seat[] = [
  { id: "seat-1", hero: "Aldric", className: "Fighter", tokenId: "aldric" },
  { id: "seat-2", hero: "Mira", className: "Rogue", tokenId: "mira" },
  { id: "seat-3", hero: "Tomas", className: "Cleric", tokenId: "tomas" },
  { id: "seat-4", hero: "Selka", className: "Wizard", tokenId: "selka" },
];

function hashPin(pin: string, salt: Buffer): Buffer {
  return scryptSync(pin, salt, 32, { N: 1 << 14, r: 8, p: 1 });
}

export class DemoHost {
  room = "";
  private secret = "";
  private ws?: WebSocket;
  private readonly players = new Map<string, Player>();
  private readonly conns = new Map<string, string | undefined>();
  private rev = 0;
  private log: LogLine[] = [];
  private tokens: TokenView[];
  private turnIndex = 0;
  private round = 1;
  private openPrompt?: { id: string; seat: string };
  private readonly campaign: string;
  private readonly roll: (sides: number) => number;

  constructor(private readonly opts: DemoHostOptions) {
    this.campaign = opts.campaign ?? "The Watchtower (demo)";
    this.roll = opts.roll ?? ((s) => 1 + Math.floor(Math.random() * s));
    this.tokens = [
      ...SEATS.map((s, i): TokenView => ({
        id: s.tokenId,
        name: s.hero,
        x: 2 + i,
        y: 5,
        size: 1,
        side: "party",
        seat: s.id,
        hp: { now: 24, max: 24, temp: 0 },
        conditions: [],
      })),
      { id: "hob-1", name: "Hobgoblin", x: 8, y: 2, size: 1, side: "foe", conditions: [] },
      { id: "wolf", name: "Dire Wolf", x: 9, y: 4, size: 2, side: "foe", conditions: [] },
    ];
    this.say("narration", "Rain hammers the broken watchtower. Something moves on the upper floor.");
  }

  /** Opens a room on the relay. Resolves with the room code. */
  start(): Promise<string> {
    return new Promise((resolve, reject) => {
      const ws = new WebSocket(`${this.opts.relayUrl.replace(/\/$/, "")}/host`);
      this.ws = ws;
      ws.on("open", () => ws.send(JSON.stringify({ t: "open", v: PROTOCOL_VERSION, key: this.opts.hostKey })));
      ws.on("message", (data) => {
        const msg = parseFrame(RelayToHost, data.toString());
        if (!msg) return;
        switch (msg.t) {
          case "opened":
            this.room = msg.room;
            this.secret = msg.secret;
            resolve(msg.room);
            break;
          case "error":
            reject(new Error(`Relay said ${msg.code}`));
            break;
          case "conn":
            if (msg.open) this.conns.set(msg.conn, undefined);
            else this.onLeave(msg.conn);
            break;
          case "from":
            this.onFrom(msg.conn, msg.msg as PlayerMessage);
            break;
        }
      });
      ws.on("error", reject);
    });
  }

  /** The secret that lets this host take its room back after a dropped connection. */
  get roomSecret(): string {
    return this.secret;
  }

  stop(): void {
    this.ws?.close();
  }

  private to(conn: string, msg: HostMessage): void {
    this.ws?.send(JSON.stringify({ t: "to", conn, msg }));
  }

  private onLeave(conn: string): void {
    const pid = this.conns.get(conn);
    this.conns.delete(conn);
    if (pid) {
      const p = this.players.get(pid);
      if (p && p.conn === conn) p.conn = undefined;
    }
  }

  private onFrom(conn: string, msg: PlayerMessage): void {
    if (msg.t === "ping") return this.to(conn, { t: "pong", n: msg.n });
    if (msg.t === "hello") return this.onHello(conn, msg);
    const pid = this.conns.get(conn);
    const player = pid ? this.players.get(pid) : undefined;
    if (!player) return; // must say hello first
    if (msg.t === "chat") {
      const line = { t: "chat" as const, from: player.name, text: msg.text, ooc: msg.ooc, at: new Date().toISOString() };
      for (const c of this.conns.keys()) if (this.conns.get(c)) this.to(c, line);
      return;
    }
    if (msg.t === "answer") this.onAnswer(player, msg.promptId, msg.choice, msg.text, msg.cell);
  }

  private onHello(conn: string, msg: Extract<PlayerMessage, { t: "hello" }>): void {
    const name = msg.name.trim();
    let player = [...this.players.values()].find((p) => p.name.toLowerCase() === name.toLowerCase());
    if (player) {
      const now = Date.now();
      player.badPins = player.badPins.filter((t) => now - t < 10 * 60_000);
      const byResume = msg.resume !== undefined && msg.resume.length === player.resume.length &&
        timingSafeEqual(Buffer.from(msg.resume), Buffer.from(player.resume));
      if (!byResume) {
        if (player.badPins.length >= 5) {
          return this.to(conn, { t: "denied", reason: "bad_pin", text: "Too many wrong PINs. Try again in 10 minutes." });
        }
        if (msg.pin === undefined || !timingSafeEqual(hashPin(msg.pin, player.pinSalt), player.pinHash)) {
          player.badPins.push(now);
          return this.to(conn, { t: "denied", reason: "bad_pin", text: "That PIN doesn't match this name." });
        }
      }
      if (player.conn && player.conn !== conn) this.ws?.send(JSON.stringify({ t: "drop", conn: player.conn }));
    } else {
      if (msg.pin === undefined) return this.to(conn, { t: "denied", reason: "bad_pin", text: "Pick a PIN to join." });
      if (this.players.size >= 12) return this.to(conn, { t: "denied", reason: "full" });
      const salt = randomBytes(16);
      player = {
        id: `p-${randomUUID().slice(0, 8)}`,
        name,
        pinSalt: salt,
        pinHash: hashPin(msg.pin, salt),
        resume: randomBytes(24).toString("base64url"),
        badPins: [],
      };
      this.players.set(player.id, player);
      if (this.opts.autoSeat ?? true) {
        const taken = new Set([...this.players.values()].map((p) => p.seat));
        player.seat = SEATS.find((s) => !taken.has(s.id))?.id;
      }
    }
    player.conn = conn;
    this.conns.set(conn, player.id);
    const seat = SEATS.find((s) => s.id === player!.seat);
    this.to(conn, {
      t: "welcome",
      v: PROTOCOL_VERSION,
      campaign: { name: this.campaign },
      you: { playerId: player.id, name: player.name, ...(seat ? { seat: { id: seat.id, hero: seat.hero } } : {}) },
      resume: player.resume,
    });
    if (!seat) {
      this.to(conn, { t: "waiting", text: "Every hero is taken. The DM will seat you soon." });
      return;
    }
    this.say("system", `${player.name} joined as ${seat.hero}.`);
    this.sendSheet(player, seat);
    this.broadcastViews();
    this.promptIfTheirTurn();
  }

  private sendSheet(player: Player, seat: Seat): void {
    if (!player.conn) return;
    const token = this.tokens.find((t) => t.id === seat.tokenId)!;
    this.to(player.conn, {
      t: "sheet",
      hero: {
        name: seat.hero,
        className: seat.className,
        level: 3,
        ac: 16,
        speed: 30,
        hp: token.hp ?? { now: 24, max: 24, temp: 0 },
        abilities: { str: 16, dex: 14, con: 14, int: 10, wis: 12, cha: 8 },
        proficiency: 2,
        slots: [],
        features: [],
        items: [{ name: "Potion of Healing", qty: 1, equipped: false, magic: true, attuned: false }],
        spells: [],
      },
    });
  }

  /** Each player gets their own view: foes' exact HP stays hidden. */
  private viewFor(player: Player): HostMessage {
    const map: MapView = { name: "Ruined watchtower", width: 12, height: 8, terrain: MAP_ROWS, light: LIGHT_ROWS };
    const order = [...SEATS.map((s) => s.tokenId), "hob-1", "wolf"];
    const tokens = this.tokens.map((t) => {
      if (t.side !== "foe") return t;
      const { hp, ...rest } = t;
      void hp;
      return { ...rest, health: "unhurt" };
    });
    void player;
    return {
      t: "view",
      rev: this.rev,
      scene: { title: "The watchtower", text: "Night. Heavy rain. Two shapes wait on the upper floor." },
      map,
      tokens,
      turn: { round: this.round, order, current: order[this.turnIndex % order.length]! },
      log: this.log.slice(-200),
    };
  }

  private broadcastViews(): void {
    this.rev++;
    for (const p of this.players.values()) if (p.conn) this.to(p.conn, this.viewFor(p));
  }

  private say(kind: LogLine["kind"], text: string, math?: string, who?: string): void {
    this.log.push({ id: `l${this.log.length + 1}`, kind, text, ...(math ? { math } : {}), ...(who ? { who } : {}) });
  }

  private currentSeat(): Seat | undefined {
    const order = [...SEATS.map((s) => s.tokenId), "hob-1", "wolf"];
    const tokenId = order[this.turnIndex % order.length];
    return SEATS.find((s) => s.tokenId === tokenId);
  }

  private promptIfTheirTurn(): void {
    const seat = this.currentSeat();
    if (!seat) return this.foeTurn();
    const player = [...this.players.values()].find((p) => p.seat === seat.id);
    if (!player) return this.endTurn(`${seat.hero} holds their ground.`);
    // A seated player who has left doesn't hold up the table in this demo.
    if (!player.conn) return this.endTurn(`${seat.hero} hesitates.`);
    if (this.openPrompt?.seat === seat.id) return;
    const token = this.tokens.find((t) => t.id === seat.tokenId)!;
    const id = `q${randomUUID().slice(0, 8)}`;
    this.openPrompt = { id, seat: seat.id };
    this.to(player.conn, {
      t: "prompt",
      id,
      title: `${seat.hero}'s turn`,
      text: "Pick what to do. This demo offers a few moves; the real host lists every legal action.",
      choices: [
        { id: "move", label: "Move", detail: "Up to 10 ft in this demo", cells: this.nearbyOpen(token) },
        { id: "attack", label: "Attack the hobgoblin", detail: "Demo roll: d20 + 5 against AC 18" },
        { id: "wait", label: "End turn" },
      ],
      freeText: { placeholder: "Try something…", maxLength: 300 },
    });
  }

  /** Open squares within two steps of a token that nobody stands on. */
  private nearbyOpen(token: TokenView): [number, number][] {
    const out: [number, number][] = [];
    for (let dy = -2; dy <= 2; dy++) {
      for (let dx = -2; dx <= 2; dx++) {
        const x = token.x + dx;
        const y = token.y + dy;
        if ((dx === 0 && dy === 0) || MAP_ROWS[y]?.[x] !== "." && MAP_ROWS[y]?.[x] !== ",") continue;
        if (this.tokens.some((t) => x >= t.x && x < t.x + t.size && y >= t.y && y < t.y + t.size)) continue;
        out.push([x, y]);
      }
    }
    return out;
  }

  private onAnswer(player: Player, promptId: string, choice?: string, text?: string, cell?: [number, number]): void {
    if (!this.openPrompt || this.openPrompt.id !== promptId || this.openPrompt.seat !== player.seat || !player.conn) return;
    const seat = SEATS.find((s) => s.id === player.seat)!;
    const token = this.tokens.find((t) => t.id === seat.tokenId)!;
    this.openPrompt = undefined;
    this.to(player.conn, { t: "promptDone", id: promptId });
    if (text && !choice) {
      this.say("speech", `"${text}"`, undefined, seat.hero);
      return this.endTurn(`The DM considers ${seat.hero}'s idea.`);
    }
    switch (choice) {
      case "move": {
        const ok = cell && this.nearbyOpen(token).some(([x, y]) => x === cell[0] && y === cell[1]);
        if (!ok) {
          this.say("system", `${seat.hero} can't move there.`);
          return this.endTurn();
        }
        token.x = cell[0];
        token.y = cell[1];
        return this.endTurn(`${seat.hero} moves.`);
      }
      case "attack": {
        const d = this.roll(20);
        const total = d + 5;
        this.say("roll", `${seat.hero} attacks the hobgoblin and ${total >= 18 ? "hits" : "misses"}.`, `d20 ${d} + 5 = ${total} vs AC 18`, seat.hero);
        return this.endTurn();
      }
      default:
        return this.endTurn(`${seat.hero} waits.`);
    }
  }

  private endTurn(line?: string): void {
    if (line) this.say("action", line);
    this.turnIndex++;
    if (this.turnIndex % (SEATS.length + 2) === 0) this.round++;
    this.broadcastViews();
    setImmediate(() => this.promptIfTheirTurn());
  }

  private foeTurn(): void {
    if (![...this.players.values()].some((p) => p.conn)) return; // nobody watching: pause
    const order = [...SEATS.map((s) => s.tokenId), "hob-1", "wolf"];
    const foe = this.tokens.find((t) => t.id === order[this.turnIndex % order.length])!;
    this.endTurn(`The ${foe.name.toLowerCase()} snarls and holds its position.`);
  }
}
