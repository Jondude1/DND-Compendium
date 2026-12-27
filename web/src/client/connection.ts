/** One player's link to the table, with reconnects. Frames are checked before anything sees them. */
import { HostMessage, PROTOCOL_VERSION, type PlayerMessage } from "../shared/protocol.js";
import type { TableEvent } from "./store.js";

export interface Credentials {
  name: string;
  /** Kept in memory only, never stored. */
  pin?: string;
  resume?: string;
}

/** Anything with the browser WebSocket's shape, so tests can pass a fake. */
export interface SocketLike {
  readyState: number;
  send(data: string): void;
  close(code?: number, reason?: string): void;
  onopen: ((ev: unknown) => void) | null;
  onclose: ((ev: unknown) => void) | null;
  onmessage: ((ev: { data: unknown }) => void) | null;
  onerror: ((ev: unknown) => void) | null;
}

export interface ConnectionOptions {
  endpoint: string;
  credentials: Credentials;
  client: string;
  onEvent: (e: TableEvent) => void;
  makeSocket?: (url: string) => SocketLike;
  /** Delay before reconnect attempt n (from 0). */
  backoff?: (attempt: number) => number;
}

const OPEN = 1;
const FINAL_DENIALS = new Set(["bad_pin", "name_taken", "kicked", "version", "closed"]);

export class TableConnection {
  private socket?: SocketLike;
  private attempt = 0;
  private stopped = false;
  private retryTimer?: ReturnType<typeof setTimeout>;
  private pingTimer?: ReturnType<typeof setInterval>;
  private pingN = 0;

  constructor(private readonly opts: ConnectionOptions) {}

  start(): void {
    this.stopped = false;
    this.open();
  }

  stop(): void {
    this.stopped = true;
    clearTimeout(this.retryTimer);
    clearInterval(this.pingTimer);
    this.socket?.close(1000, "Left the table");
  }

  /** Remember a new resume token so the next reconnect skips the PIN check. */
  setResume(resume: string): void {
    this.opts.credentials.resume = resume;
  }

  send(msg: PlayerMessage): boolean {
    if (!this.socket || this.socket.readyState !== OPEN) return false;
    this.socket.send(JSON.stringify(msg));
    return true;
  }

  private hello(): void {
    const { name, pin, resume } = this.opts.credentials;
    this.send({
      t: "hello",
      v: PROTOCOL_VERSION,
      name,
      client: this.opts.client,
      ...(pin ? { pin } : {}),
      ...(resume ? { resume } : {}),
    });
  }

  private open(): void {
    this.opts.onEvent({ type: "link", link: "connecting" });
    const make = this.opts.makeSocket ?? ((url: string) => new WebSocket(url) as unknown as SocketLike);
    const ws = make(this.opts.endpoint);
    this.socket = ws;
    ws.onopen = () => {
      this.attempt = 0;
      this.opts.onEvent({ type: "link", link: "open" });
      this.hello();
      clearInterval(this.pingTimer);
      this.pingTimer = setInterval(() => this.send({ t: "ping", n: this.pingN++ }), 25_000);
    };
    ws.onmessage = (ev) => {
      if (typeof ev.data !== "string") return;
      let json: unknown;
      try {
        json = JSON.parse(ev.data);
      } catch {
        return;
      }
      const parsed = HostMessage.safeParse(json);
      if (!parsed.success) return;
      const msg = parsed.data;
      if (msg.t === "welcome") this.setResume(msg.resume);
      if (msg.t === "relay" && msg.state === "host_online") this.hello();
      if (msg.t === "denied" && FINAL_DENIALS.has(msg.reason)) this.stopped = true;
      if (msg.t === "relay" && msg.state === "no_room") this.stopped = true;
      if (msg.t === "bye") this.stopped = true;
      this.opts.onEvent({ type: "message", msg });
    };
    ws.onerror = () => undefined;
    ws.onclose = () => {
      clearInterval(this.pingTimer);
      this.opts.onEvent({ type: "link", link: "closed" });
      if (this.socket !== ws || this.stopped) return;
      const wait = (this.opts.backoff ?? defaultBackoff)(this.attempt++);
      this.retryTimer = setTimeout(() => this.open(), wait);
    };
  }
}

export function defaultBackoff(attempt: number): number {
  const base = Math.min(30_000, 1000 * 2 ** attempt);
  return base / 2 + Math.random() * (base / 2);
}
