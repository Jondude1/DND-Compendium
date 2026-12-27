import type { AddressInfo } from "node:net";
import WebSocket from "ws";
import { createRelay, type Relay, type RelayOptions } from "../src/server/relay.js";

export const KEY = "test-host-key-0123456789";

export async function startRelay(extra: Partial<RelayOptions> = {}): Promise<{ relay: Relay; url: string; http: string }> {
  const relay = createRelay({ hostKey: KEY, version: "test", ...extra });
  await new Promise<void>((r) => relay.server.listen(0, "127.0.0.1", r));
  const port = (relay.server.address() as AddressInfo).port;
  return { relay, url: `ws://127.0.0.1:${port}`, http: `http://127.0.0.1:${port}` };
}

/** A WebSocket that queues every frame, so tests can await the next one. */
export class Client {
  readonly ws: WebSocket;
  private readonly queue: unknown[] = [];
  private waiters: ((m: unknown) => void)[] = [];
  closed: Promise<{ code: number }>;

  constructor(url: string, headers: Record<string, string> = {}) {
    this.ws = new WebSocket(url, { headers });
    this.ws.on("message", (d) => {
      const m = JSON.parse(d.toString());
      const w = this.waiters.shift();
      if (w) w(m);
      else this.queue.push(m);
    });
    this.closed = new Promise((r) => this.ws.on("close", (code) => r({ code })));
    this.ws.on("error", () => undefined);
  }

  opened(): Promise<void> {
    return new Promise((resolve, reject) => {
      if (this.ws.readyState === WebSocket.OPEN) return resolve();
      this.ws.once("open", () => resolve());
      this.ws.once("unexpected-response", (_req, res) => reject(new Error(`HTTP ${res.statusCode}`)));
      this.ws.once("error", reject);
    });
  }

  send(obj: unknown): void {
    this.ws.send(typeof obj === "string" ? obj : JSON.stringify(obj));
  }

  next<T = any>(ms = 3000): Promise<T> {
    const q = this.queue.shift();
    if (q !== undefined) return Promise.resolve(q as T);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.waiters = this.waiters.filter((w) => w !== done);
        reject(new Error("No frame arrived"));
      }, ms);
      const done = (m: unknown) => {
        clearTimeout(timer);
        resolve(m as T);
      };
      this.waiters.push(done);
    });
  }

  /** Waits for the next frame matching `pred`, skipping others. */
  async until<T = any>(pred: (m: any) => boolean, ms = 3000): Promise<T> {
    const end = Date.now() + ms;
    for (;;) {
      const m = await this.next(Math.max(1, end - Date.now()));
      if (pred(m)) return m as T;
    }
  }

  /** Resolves true if no frame arrives within `ms`. */
  async quiet(ms = 200): Promise<boolean> {
    try {
      await this.next(ms);
      return false;
    } catch {
      return true;
    }
  }

  close(): void {
    this.ws.close();
  }
}

export async function openRoom(url: string): Promise<{ host: Client; room: string; secret: string }> {
  const host = new Client(`${url}/host`);
  await host.opened();
  host.send({ t: "open", v: 1, key: KEY });
  const opened = await host.next();
  return { host, room: opened.room, secret: opened.secret };
}
