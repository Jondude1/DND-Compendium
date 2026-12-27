/** The side panels: prompts, the log, the hero sheet and chat. */
import type { LogLine, Prompt, Sheet, TokenView, View } from "../../shared/protocol.js";
import type { ChatLine } from "../store.js";
import { h } from "./dom.js";

export interface PromptHandlers {
  choose(promptId: string, choice: string, cells?: [number, number][]): void;
  freeText(promptId: string, text: string): void;
}

export function renderPrompt(p: Prompt, on: PromptHandlers, now: () => number = Date.now): HTMLElement {
  const card = h("section", { class: "prompt", "aria-live": "assertive", "data-prompt": p.id }, h("h2", {}, p.title));
  if (p.text) card.append(h("p", {}, p.text));
  if (p.deadline) {
    const secs = Math.max(0, Math.round((Date.parse(p.deadline) - now()) / 1000));
    card.append(h("p", { class: "deadline" }, `The DM chooses for you in ${secs} s if you don't.`));
  }
  const list = h("div", { class: "choices" });
  for (const c of p.choices) {
    list.append(
      h(
        "button",
        { type: "button", class: `choice${c.cells ? " needs-square" : ""}`, "data-choice": c.id, onclick: () => on.choose(p.id, c.id, c.cells) },
        h("span", { class: "label" }, c.label),
        c.detail ? h("span", { class: "detail" }, c.detail) : null,
      ),
    );
  }
  card.append(list);
  if (p.freeText) {
    const input = h("input", { type: "text", maxlength: p.freeText.maxLength, placeholder: p.freeText.placeholder, "aria-label": "Your own action" });
    const form = h(
      "form",
      {
        class: "free",
        onsubmit: (ev: Event) => {
          ev.preventDefault();
          const v = input.value.trim();
          if (v) on.freeText(p.id, v);
        },
      },
      input,
      h("button", { type: "submit" }, "Send"),
    );
    card.append(form);
  }
  return card;
}

const KIND_LABEL: Record<LogLine["kind"], string> = {
  narration: "",
  action: "",
  roll: "🎲 ",
  speech: "",
  system: "",
};

export function renderLog(log: LogLine[]): HTMLElement {
  const ol = h("ol", { class: "log", "aria-live": "polite" });
  for (const l of log) {
    const li = h("li", { class: `log-${l.kind}` });
    if (l.who && l.kind === "speech") li.append(h("strong", {}, `${l.who}: `));
    li.append(`${KIND_LABEL[l.kind]}${l.text}`);
    if (l.math) li.append(h("span", { class: "math" }, l.math));
    ol.append(li);
  }
  return ol;
}

function mod(score: number): string {
  const m = Math.floor((score - 10) / 2);
  return m >= 0 ? `+${m}` : `${m}`;
}

export function renderSheet(hero: Sheet["hero"] | undefined): HTMLElement {
  if (!hero) return h("p", { class: "muted" }, "Your hero's sheet appears once the DM seats you.");
  const ab = hero.abilities;
  const abilities = h("dl", { class: "abilities" });
  for (const [k, v] of Object.entries(ab)) abilities.append(h("div", {}, h("dt", {}, k.toUpperCase()), h("dd", {}, `${v} (${mod(v)})`)));
  const root = h(
    "div",
    { class: "sheet" },
    h("h3", {}, hero.name),
    h("p", { class: "muted" }, [hero.species, `${hero.className}${hero.subclass ? ` (${hero.subclass})` : ""}`, `level ${hero.level}`].filter(Boolean).join(" · ")),
    h(
      "div",
      { class: "stats" },
      h("span", {}, `HP ${hero.hp.now}/${hero.hp.max}${hero.hp.temp ? ` +${hero.hp.temp}` : ""}`),
      h("span", {}, `AC ${hero.ac}`),
      h("span", {}, `Speed ${hero.speed} ft`),
      h("span", {}, `Proficiency +${hero.proficiency}`),
    ),
    abilities,
  );
  const slots = hero.slots.map(([left, max], i) => (max > 0 ? `${i + 1}: ${left}/${max}` : "")).filter(Boolean);
  if (slots.length) root.append(h("p", {}, `Spell slots ${slots.join(", ")}`));
  if (hero.features.length) {
    const ul = h("ul", { class: "features" });
    for (const f of hero.features) ul.append(h("li", {}, h("strong", {}, f.name), f.uses ? ` (${f.uses})` : "", f.text ? h("p", {}, f.text) : null));
    root.append(h("h4", {}, "Features"), ul);
  }
  if (hero.items.length) {
    const ul = h("ul", { class: "items" });
    for (const it of hero.items) {
      const tags = [it.equipped ? "equipped" : "", it.magic ? "magic" : "", it.attuned ? "attuned" : ""].filter(Boolean).join(", ");
      ul.append(h("li", { class: it.magic ? "magic" : "" }, `${it.qty > 1 ? `${it.qty} × ` : ""}${it.name}`, tags ? h("span", { class: "muted" }, ` (${tags})`) : null));
    }
    root.append(h("h4", {}, "Items"), ul);
  }
  if (hero.spells.length) {
    const ul = h("ul", { class: "spells" });
    for (const sp of hero.spells) ul.append(h("li", {}, `${sp.name} (${sp.level === 0 ? "cantrip" : `level ${sp.level}`})${sp.prepared ? "" : ", not prepared"}`));
    root.append(h("h4", {}, "Spells"), ul);
  }
  return root;
}

export function renderTurn(view: View | undefined): HTMLElement | null {
  if (!view?.turn) return null;
  const byId = new Map<string, TokenView>(view.tokens.map((t) => [t.id, t]));
  const ol = h("ol", { class: "initiative" });
  for (const tid of view.turn.order) {
    const t = byId.get(tid);
    ol.append(h("li", { class: tid === view.turn.current ? "current" : "" }, t?.name ?? "Someone"));
  }
  return h("div", { class: "turn" }, h("p", {}, `Round ${view.turn.round}`), ol);
}

export function renderChat(lines: ChatLine[]): HTMLElement {
  const ol = h("ol", { class: "chat-lines", "aria-live": "polite" });
  for (const c of lines) ol.append(h("li", { class: c.ooc ? "ooc" : "ic" }, h("strong", {}, `${c.from}${c.ooc ? " (table)" : ""}: `), c.text));
  return ol;
}
