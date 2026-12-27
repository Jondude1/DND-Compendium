/** The website's state, changed only by `reduce`, so it is easy to test. */
import type { HostMessage, Prompt, Sheet, View } from "../shared/protocol.js";

export type Link = "connecting" | "open" | "closed";

export interface ChatLine {
  from: string;
  text: string;
  ooc: boolean;
  at: string;
}

export interface TableState {
  link: Link;
  /** What the relay says about the host. Undefined when talking to a host directly. */
  host?: "online" | "offline" | "gone";
  campaign?: string;
  you?: { playerId: string; name: string; seat?: { id: string; hero: string } };
  waiting?: string;
  denied?: { reason: string; text?: string };
  view?: View;
  sheet?: Sheet["hero"];
  prompts: Prompt[];
  chat: ChatLine[];
  notices: { level: "info" | "warn"; text: string }[];
  bye?: string;
  /** Set by `welcome`: the token to store for rejoining. */
  resume?: string;
}

export const initialState: TableState = { link: "connecting", prompts: [], chat: [], notices: [] };

const MAX_CHAT = 200;
const MAX_NOTICES = 5;

export type TableEvent =
  | { type: "link"; link: Link }
  | { type: "message"; msg: HostMessage }
  | { type: "answered"; promptId: string };

export function reduce(s: TableState, e: TableEvent): TableState {
  if (e.type === "link") {
    return e.link === "closed" ? { ...s, link: "closed", prompts: [] } : { ...s, link: e.link };
  }
  if (e.type === "answered") return { ...s, prompts: s.prompts.filter((p) => p.id !== e.promptId) };
  const m = e.msg;
  switch (m.t) {
    case "relay":
      if (m.state === "host_online") return { ...s, host: "online" };
      if (m.state === "host_offline") return { ...s, host: "offline", prompts: [] };
      if (m.state === "busy") return { ...s, host: "gone", denied: { reason: "full", text: "This table is full." } };
      return { ...s, host: "gone" };
    case "welcome":
      return { ...s, campaign: m.campaign.name, you: m.you, resume: m.resume, denied: undefined, waiting: undefined, bye: undefined };
    case "you":
      return { ...s, you: m.you, waiting: m.you.seat ? undefined : s.waiting };
    case "denied":
      return { ...s, denied: { reason: m.reason, ...(m.text ? { text: m.text } : {}) } };
    case "waiting":
      return { ...s, waiting: m.text };
    case "view":
      if (s.view && m.rev < s.view.rev) return s; // an older view arrived late
      return { ...s, view: m, waiting: undefined };
    case "sheet":
      return { ...s, sheet: m.hero };
    case "prompt":
      return { ...s, prompts: [...s.prompts.filter((p) => p.id !== m.id), m] };
    case "promptDone":
      return { ...s, prompts: s.prompts.filter((p) => p.id !== m.id) };
    case "chat":
      return { ...s, chat: [...s.chat, { from: m.from, text: m.text, ooc: m.ooc, at: m.at }].slice(-MAX_CHAT) };
    case "notice":
      return { ...s, notices: [...s.notices, { level: m.level, text: m.text }].slice(-MAX_NOTICES) };
    case "bye":
      return { ...s, bye: m.reason, prompts: [] };
    case "pong":
      return s;
  }
}
