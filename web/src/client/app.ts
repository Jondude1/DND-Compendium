/** Puts the website together: invite, join form, table screen. */
import { Pin, PlayerName } from "../shared/protocol.js";
import { TableConnection, type SocketLike } from "./connection.js";
import { isMixedContent, parseInvite, type Invite } from "./invite.js";
import { initialState, reduce, type TableEvent, type TableState } from "./store.js";
import { clear, h } from "./ui/dom.js";
import { Camera } from "./ui/camera.js";
import { renderMap, type Tools } from "./ui/map.js";
import { loadSettings, renderSettings, saveSettings, type DisplaySettings } from "./ui/settings.js";
import { renderChat, renderLog, renderPrompt, renderSheet, renderTurn } from "./ui/panels.js";

export interface AppOptions {
  root: HTMLElement;
  hash: string;
  pageProtocol: string;
  storage: Pick<Storage, "getItem" | "setItem" | "removeItem">;
  buildId: string;
  makeSocket?: (url: string) => SocketLike;
}

interface Saved {
  name: string;
  resume?: string;
}

const key = (room: string) => `dndc:table:${room}`;

function loadSaved(storage: AppOptions["storage"], room: string): Saved | undefined {
  try {
    const raw = storage.getItem(key(room));
    if (!raw) return undefined;
    const v = JSON.parse(raw) as Saved;
    return typeof v.name === "string" ? v : undefined;
  } catch {
    return undefined;
  }
}

const DENIAL_TEXT: Record<string, string> = {
  bad_pin: "That PIN doesn't match this name.",
  name_taken: "Someone at this table already uses that name.",
  kicked: "The DM removed you from this table.",
  full: "This table is full.",
  closed: "This table is closed.",
  version: "This website is out of date. Reload the page.",
};

export class App {
  private state: TableState = initialState;
  private conn?: TableConnection;
  private invite?: Invite;
  private tab: "log" | "sheet" | "chat" | "settings" = "log";
  private readonly camera = new Camera();
  private readonly tools: Tools = { mode: "select" };
  private settings!: DisplaySettings;
  /** Set while the player is picking a square for a choice. */
  private picking?: { promptId: string; choice: string; label: string; cells: [number, number][] };
  private rendered: Partial<Record<string, unknown>> = {};
  private el!: {
    status: HTMLElement;
    title: HTMLElement;
    map: HTMLElement;
    turn: HTMLElement;
    prompts: HTMLElement;
    panel: HTMLElement;
    tabs: HTMLElement;
    toolbar: HTMLElement;
  };

  constructor(private readonly o: AppOptions) {}

  start(): void {
    const reduced = typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
    this.settings = loadSettings(this.o.storage, reduced);
    this.invite = parseInvite(this.o.hash);
    if (!this.invite) return this.showLanding();
    if (isMixedContent(this.invite.endpoint, this.o.pageProtocol)) {
      return this.showMessage("This invite points to an address without encryption (ws://), which browsers block on secure pages. Ask the DM for a wss:// invite.");
    }
    const saved = loadSaved(this.o.storage, this.invite.room);
    if (saved?.resume) this.connect({ name: saved.name, resume: saved.resume });
    else this.showJoin(saved?.name);
  }

  /** For tests. */
  get current(): TableState {
    return this.state;
  }

  private showLanding(): void {
    clear(this.o.root);
    const input = h("input", { type: "url", placeholder: "Paste your invite link", "aria-label": "Invite link" });
    const err = h("p", { class: "error", role: "alert" });
    this.o.root.append(
      h(
        "main",
        { class: "landing" },
        h("h1", {}, "DND Compendium"),
        h("p", {}, "Join a game your DM is running. Ask them for an invite link."),
        h(
          "form",
          {
            onsubmit: (ev: Event) => {
              ev.preventDefault();
              const hash = input.value.includes("#") ? input.value.slice(input.value.indexOf("#")) : "";
              if (!parseInvite(hash)) {
                err.textContent = "That doesn't look like an invite link.";
                return;
              }
              location.hash = hash;
              location.reload();
            },
          },
          input,
          h("button", { type: "submit" }, "Open"),
        ),
        err,
      ),
    );
  }

  private showMessage(text: string): void {
    clear(this.o.root);
    this.o.root.append(h("main", { class: "landing" }, h("h1", {}, "DND Compendium"), h("p", { role: "alert" }, text)));
  }

  private showJoin(name?: string, error?: string): void {
    clear(this.o.root);
    this.rendered = {};
    const nameIn = h("input", { type: "text", name: "name", autocomplete: "nickname", maxlength: 32, required: true, value: name ?? "", "aria-label": "Your name" });
    const pinIn = h("input", { type: "password", name: "pin", inputmode: "numeric", autocomplete: "current-password", pattern: "\\d{4,8}", maxlength: 8, required: true, "aria-label": "PIN" });
    const err = h("p", { class: "error", role: "alert" }, error ?? "");
    this.o.root.append(
      h(
        "main",
        { class: "join" },
        h("h1", {}, "Join the table"),
        h("p", { class: "muted" }, `Room ${this.invite!.room}`),
        h(
          "form",
          {
            onsubmit: (ev: Event) => {
              ev.preventDefault();
              const n = PlayerName.safeParse(nameIn.value);
              const p = Pin.safeParse(pinIn.value);
              if (!n.success) err.textContent = n.error.issues[0]?.message ?? "Check your name.";
              else if (!p.success) err.textContent = p.error.issues[0]?.message ?? "Check your PIN.";
              else this.connect({ name: n.data, pin: p.data });
            },
          },
          h("label", {}, "Name", nameIn),
          h("label", {}, "PIN", pinIn),
          h("p", { class: "muted" }, "New here? Pick any 4 to 8 digits. You'll need the same name and PIN to rejoin from another device."),
          h("button", { type: "submit" }, "Join"),
        ),
        err,
      ),
    );
  }

  private connect(cred: { name: string; pin?: string; resume?: string }): void {
    this.state = initialState;
    this.buildTable();
    this.conn?.stop();
    this.conn = new TableConnection({
      endpoint: this.invite!.endpoint,
      credentials: { ...cred },
      client: `web/${this.o.buildId}`,
      onEvent: (e) => this.dispatch(e, cred.name),
      ...(this.o.makeSocket ? { makeSocket: this.o.makeSocket } : {}),
    });
    this.conn.start();
  }

  private dispatch(e: TableEvent, name: string): void {
    this.state = reduce(this.state, e);
    if (e.type === "message" && e.msg.t === "welcome") {
      this.o.storage.setItem(key(this.invite!.room), JSON.stringify({ name: e.msg.you.name, resume: e.msg.resume }));
    }
    if (e.type === "message" && e.msg.t === "denied" && ["bad_pin", "name_taken"].includes(e.msg.reason)) {
      this.o.storage.setItem(key(this.invite!.room), JSON.stringify({ name }));
      this.conn?.stop();
      return this.showJoin(name, e.msg.text ?? DENIAL_TEXT[e.msg.reason]);
    }
    this.renderTable();
  }

  private buildTable(): void {
    clear(this.o.root);
    this.rendered = {};
    const tabs = h("nav", { class: "tabs", role: "tablist" });
    for (const [id, label] of [["log", "Story"], ["sheet", "Hero"], ["chat", "Chat"], ["settings", "Settings"]] as const) {
      tabs.append(h("button", { type: "button", role: "tab", "data-tab": id, onclick: () => this.setTab(id) }, label));
    }
    const chatIn = h("input", { type: "text", maxlength: 1000, placeholder: "Say something", "aria-label": "Message" });
    const ooc = h("input", { type: "checkbox", "aria-label": "Out of character" });
    const chatForm = h(
      "form",
      {
        class: "chat-form",
        onsubmit: (ev: Event) => {
          ev.preventDefault();
          const text = chatIn.value.trim();
          if (text && this.conn?.send({ t: "chat", text, ooc: ooc.checked })) chatIn.value = "";
        },
      },
      chatIn,
      h("label", { class: "ooc" }, ooc, "Table talk"),
      h("button", { type: "submit" }, "Send"),
    );
    const tool = (label: string, title: string, run: () => void, attrs: Record<string, string> = {}) =>
      h("button", { type: "button", class: "tool", title, "aria-label": title, onclick: run, ...attrs }, label);
    const toolbar = h(
      "div",
      { class: "toolbar", role: "toolbar", "aria-label": "Map tools" },
      tool("+", "Zoom in", () => this.zoom(1.25)),
      tool("−", "Zoom out", () => this.zoom(1 / 1.25)),
      tool("⤢", "Show the whole map", () => this.zoom(0)),
      tool("📏", "Measure distance", () => this.toggleMeasure(), { "data-tool": "measure", "aria-pressed": "false" }),
    );
    this.el = {
      toolbar,
      status: h("div", { class: "status", role: "status" }),
      title: h("h1", {}, "DND Compendium"),
      map: h("div", { class: "map-area" }),
      turn: h("div", { class: "turn-area" }),
      prompts: h("div", { class: "prompts" }),
      panel: h("div", { class: "panel" }),
      tabs,
    };
    this.o.root.append(
      h(
        "div",
        { class: "table" },
        h("header", {}, this.el.title, this.el.status),
        h("div", { class: "board" }, this.el.toolbar, this.el.map, this.el.turn),
        h("aside", {}, this.el.prompts, tabs, this.el.panel, chatForm),
      ),
    );
    this.renderTable();
  }

  private zoom(factor: number): void {
    if (factor === 0) this.camera.reset();
    else this.camera.zoomBy(factor);
    this.redrawMap();
  }

  private toggleMeasure(): void {
    this.tools.mode = this.tools.mode === "measure" ? "select" : "measure";
    if (this.tools.mode === "select") this.tools.ruler = undefined;
    this.el.toolbar.querySelector('[data-tool="measure"]')?.setAttribute("aria-pressed", String(this.tools.mode === "measure"));
    this.redrawMap();
  }

  private changeSettings(next: DisplaySettings): void {
    this.settings = next;
    saveSettings(this.o.storage, next);
    this.redrawMap();
    this.rendered.panel = undefined;
    this.renderTable();
  }

  private redrawMap(): void {
    this.rendered.map = undefined;
    this.renderTable();
  }

  private setTab(tab: "log" | "sheet" | "chat" | "settings"): void {
    this.tab = tab;
    this.rendered.panel = undefined;
    this.renderTable();
  }

  private once(part: string, dep: unknown, draw: () => void): void {
    if (this.rendered[part] === dep && dep !== undefined) return;
    this.rendered[part] = dep;
    draw();
  }

  private renderTable(): void {
    const st = this.state;
    if (!this.el) return;
    this.el.title.textContent = st.campaign ?? "DND Compendium";
    this.el.status.textContent = this.statusText();
    this.el.status.className = `status ${st.link === "open" && st.host !== "offline" ? "ok" : "warn"}`;

    if (this.picking && !st.prompts.some((p) => p.id === this.picking!.promptId)) this.picking = undefined;
    const pick = this.picking;
    this.once("map", pick ? `${st.view?.rev}:${pick.promptId}:${pick.choice}` : st.view, () => {
      clear(this.el.map);
      if (pick) {
        this.el.map.append(
          h(
            "div",
            { class: "pick-bar", role: "status" },
            `Tap a highlighted square: ${pick.label}`,
            h("button", { type: "button", onclick: () => this.cancelPick() }, "Cancel"),
          ),
        );
      }
      this.el.map.append(
        renderMap(
          st.view,
          st.you?.seat?.id,
          {
            settings: this.settings,
            camera: this.camera,
            tools: this.tools,
            ...(pick ? { pick: { label: pick.label, cells: pick.cells, onPick: (x: number, y: number) => this.answer(pick.promptId, { choice: pick.choice, cell: [x, y] }) } } : {}),
          },
        ),
      );
    });
    this.once("turn", st.view, () => {
      clear(this.el.turn);
      const t = renderTurn(st.view);
      if (t) this.el.turn.append(t);
    });
    this.once("prompts", st.prompts, () => {
      clear(this.el.prompts);
      for (const p of st.prompts) {
        this.el.prompts.append(
          renderPrompt(p, {
            choose: (id, choice, cells) => (cells ? this.startPick(id, choice, cells) : this.answer(id, { choice })),
            freeText: (id, text) => this.answer(id, { text }),
          }),
        );
      }
    });
    for (const b of this.el.tabs.querySelectorAll("button")) b.setAttribute("aria-selected", String(b.dataset.tab === this.tab));
    const dep = this.tab === "log" ? st.view?.log : this.tab === "sheet" ? st.sheet ?? null : this.tab === "settings" ? this.settings : st.chat;
    this.once("panel", dep, () => {
      clear(this.el.panel);
      if (this.tab === "log") this.el.panel.append(renderLog(st.view?.log ?? []));
      else if (this.tab === "sheet") this.el.panel.append(renderSheet(st.sheet));
      else if (this.tab === "settings") this.el.panel.append(renderSettings(this.settings, (next) => this.changeSettings(next)));
      else this.el.panel.append(renderChat(st.chat));
    });
  }

  private startPick(promptId: string, choice: string, cells: [number, number][]): void {
    const label = this.state.prompts.find((p) => p.id === promptId)?.choices.find((c) => c.id === choice)?.label ?? "Pick a square";
    this.picking = { promptId, choice, label, cells };
    this.renderTable();
  }

  private cancelPick(): void {
    this.picking = undefined;
    this.renderTable();
  }

  private answer(promptId: string, a: { choice?: string; cell?: [number, number]; text?: string }): void {
    if (this.conn?.send({ t: "answer", promptId, ...a })) {
      this.picking = undefined;
      this.dispatch({ type: "answered", promptId }, this.state.you?.name ?? "");
    }
  }

  private statusText(): string {
    const st = this.state;
    if (st.bye) return st.bye;
    if (st.denied) return DENIAL_TEXT[st.denied.reason] ?? "You can't join this table.";
    if (st.host === "gone") return "This table isn't open. Ask the DM for a new invite.";
    if (st.link === "connecting") return "Connecting…";
    if (st.link === "closed") return "Connection lost. Reconnecting…";
    if (st.host === "offline") return "The DM's device is offline. Waiting for it to come back…";
    if (st.waiting) return st.waiting;
    if (!st.you) return "Joining…";
    return st.you.seat ? `Playing ${st.you.seat.hero} as ${st.you.name}` : `Watching as ${st.you.name}`;
  }
}

