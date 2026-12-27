/**
 * Invite links look like `…/#/join/ROOM?relay=wss://relay.example` (through a relay) or
 * `…/#/join/ROOM?host=wss://table.example/play` (straight to a host on a home server).
 */
import { RoomCode } from "../shared/protocol.js";

export interface Invite {
  room: string;
  /** The WebSocket address to open. */
  endpoint: string;
}

function wsUrl(raw: string | null): URL | undefined {
  if (!raw) return undefined;
  try {
    const u = new URL(raw);
    if (u.protocol !== "wss:" && u.protocol !== "ws:") return undefined;
    if (u.username || u.password) return undefined;
    return u;
  } catch {
    return undefined;
  }
}

/** Reads an invite from a location hash. Returns undefined for anything that isn't a valid invite. */
export function parseInvite(hash: string): Invite | undefined {
  const m = /^#\/join\/([^?]+)(?:\?(.*))?$/.exec(hash);
  if (!m) return undefined;
  const room = decodeURIComponent(m[1]!).toUpperCase();
  if (!RoomCode.safeParse(room).success) return undefined;
  const q = new URLSearchParams(m[2] ?? "");
  const relay = wsUrl(q.get("relay"));
  if (relay) {
    relay.pathname = `${relay.pathname.replace(/\/$/, "")}/play/${room}`;
    relay.search = "";
    relay.hash = "";
    return { room, endpoint: relay.toString() };
  }
  const host = wsUrl(q.get("host"));
  if (host) return { room, endpoint: host.toString() };
  return undefined;
}

/** True when a page on https would be blocked from opening a plain ws:// address. */
export function isMixedContent(endpoint: string, pageProtocol: string): boolean {
  return pageProtocol === "https:" && endpoint.startsWith("ws:");
}
