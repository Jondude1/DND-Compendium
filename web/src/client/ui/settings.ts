/** Display settings for the table, kept in this browser only. */
import { h } from "./dom.js";

export interface DisplaySettings {
  grid: boolean;
  names: boolean;
  /** Stronger token colours and outlines. */
  contrast: boolean;
  /** No pulsing or animated highlights. */
  reduceMotion: boolean;
  /** Show remembered squares dimmed instead of hidden. */
  memory: boolean;
}

export const DEFAULT_SETTINGS: DisplaySettings = { grid: true, names: false, contrast: false, reduceMotion: false, memory: true };

const KEY = "dndc:display";

type Store = Pick<Storage, "getItem" | "setItem">;

export function loadSettings(store: Store, prefersReducedMotion = false): DisplaySettings {
  const base = { ...DEFAULT_SETTINGS, reduceMotion: prefersReducedMotion };
  try {
    const raw = store.getItem(KEY);
    if (!raw) return base;
    const v = JSON.parse(raw) as Record<string, unknown>;
    const out = { ...base };
    for (const k of Object.keys(DEFAULT_SETTINGS) as (keyof DisplaySettings)[]) if (typeof v[k] === "boolean") out[k] = v[k] as boolean;
    return out;
  } catch {
    return base;
  }
}

export function saveSettings(store: Store, s: DisplaySettings): void {
  store.setItem(KEY, JSON.stringify(s));
}

const LABELS: Record<keyof DisplaySettings, [string, string]> = {
  grid: ["Grid lines", "Draw the squares on the map"],
  names: ["Token names", "Show names under tokens"],
  contrast: ["High contrast", "Bolder token colours and outlines"],
  reduceMotion: ["Reduce motion", "No pulsing highlights"],
  memory: ["Remembered areas", "Show places you've seen before, dimmed"],
};

export function renderSettings(s: DisplaySettings, onChange: (s: DisplaySettings) => void): HTMLElement {
  const form = h("form", { class: "settings", onsubmit: (ev: Event) => ev.preventDefault() }, h("h3", {}, "Display"));
  for (const k of Object.keys(LABELS) as (keyof DisplaySettings)[]) {
    const box = h("input", { type: "checkbox", name: k, checked: s[k] });
    box.addEventListener("change", () => onChange({ ...s, [k]: box.checked }));
    form.append(h("label", { class: "setting" }, box, h("span", {}, h("strong", {}, LABELS[k][0]), h("span", { class: "muted" }, LABELS[k][1]))));
  }
  form.append(h("p", { class: "muted" }, "These settings stay in this browser."));
  return form;
}
