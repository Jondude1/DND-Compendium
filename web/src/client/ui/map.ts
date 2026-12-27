/** Draws the battle map as SVG: terrain, light, fog and tokens. */
import type { TokenView, View } from "../../shared/protocol.js";
import { h, s } from "./dom.js";

export const CELL = 32;

const TERRAIN_CLASS: Record<string, string> = {
  ".": "open",
  ",": "difficult",
  "#": "wall",
  o: "low",
  H: "high",
  "?": "fog",
};

const TERRAIN_NAME: Record<string, string> = {
  ".": "open ground",
  ",": "difficult terrain",
  "#": "wall",
  o: "low cover",
  H: "high cover",
  "?": "unseen",
};

function initials(name: string): string {
  const parts = name.trim().split(/\s+/);
  return (parts.length > 1 ? parts[0]![0]! + parts[1]![0]! : name.slice(0, 2)).toUpperCase();
}

export interface Pick {
  label: string;
  cells: [number, number][];
  onPick(x: number, y: number): void;
}

export function renderMap(view: View | undefined, mySeat: string | undefined, pick?: Pick): Element {
  const map = view?.map;
  if (!view || !map) return h("div", { class: "map-empty" }, "No map in this scene.");
  const w = map.width * CELL;
  const ht = map.height * CELL;
  const svg = s("svg", {
    class: "map",
    viewBox: `0 0 ${w} ${ht}`,
    role: "img",
    "aria-label": `${map.name}, ${map.width} by ${map.height} squares`,
  });

  const cells = s("g", { class: "cells" });
  for (let y = 0; y < map.height; y++) {
    const row = map.terrain[y]!;
    const light = map.light?.[y];
    for (let x = 0; x < map.width; x++) {
      const t = row[x]!;
      const l = light?.[x] ?? "b";
      cells.append(
        s(
          "rect",
          { x: x * CELL, y: y * CELL, width: CELL, height: CELL, class: `cell t-${TERRAIN_CLASS[t]} l-${l}` },
          s("title", {}, `${TERRAIN_NAME[t]}${l === "d" ? ", dim light" : l === "x" ? ", darkness" : ""}`),
        ),
      );
    }
  }
  svg.append(cells);

  const current = view.turn?.current;
  const tokens = s("g", { class: "tokens" });
  for (const t of view.tokens) tokens.append(renderToken(t, t.id === current, t.seat !== undefined && t.seat === mySeat));
  svg.append(tokens);
  if (pick) {
    const layer = s("g", { class: "pick" });
    for (const [x, y] of pick.cells) {
      if (x >= map.width || y >= map.height) continue;
      const choose = () => pick.onPick(x, y);
      layer.append(
        s(
          "rect",
          {
            x: x * CELL + 1,
            y: y * CELL + 1,
            width: CELL - 2,
            height: CELL - 2,
            class: "pickable",
            role: "button",
            tabindex: 0,
            "aria-label": `${pick.label}: square ${x}, ${y}`,
            "data-cell": `${x},${y}`,
            onclick: choose,
            onkeydown: (ev: Event) => {
              const k = (ev as KeyboardEvent).key;
              if (k === "Enter" || k === " ") {
                ev.preventDefault();
                choose();
              }
            },
          },
          s("title", {}, `${pick.label} here`),
        ),
      );
    }
    svg.append(layer);
  }
  return h("div", { class: "map-wrap" }, svg);
}

function renderToken(t: TokenView, isCurrent: boolean, isMine: boolean): SVGElement {
  const size = t.size * CELL;
  const cx = t.x * CELL + size / 2;
  const cy = t.y * CELL + size / 2;
  const r = size / 2 - 3;
  const label = [t.name, t.hp ? `${t.hp.now} of ${t.hp.max} HP` : t.health, ...t.conditions].filter(Boolean).join(", ");
  const g = s(
    "g",
    { class: `token side-${t.side}${isCurrent ? " current" : ""}${isMine ? " mine" : ""}`, "data-id": t.id },
    s("title", {}, label),
    s("circle", { cx, cy, r }),
    s("text", { x: cx, y: cy, "dominant-baseline": "central", "text-anchor": "middle" }, initials(t.name)),
  );
  if (t.hp && t.hp.max > 0) {
    const frac = Math.max(0, Math.min(1, t.hp.now / t.hp.max));
    const bw = size - 8;
    g.append(
      s("rect", { class: "hpbar-bg", x: t.x * CELL + 4, y: t.y * CELL + size - 6, width: bw, height: 4 }),
      s("rect", { class: "hpbar", x: t.x * CELL + 4, y: t.y * CELL + size - 6, width: bw * frac, height: 4 }),
    );
  }
  if (t.conditions.length > 0) g.append(s("circle", { class: "cond-dot", cx: t.x * CELL + size - 6, cy: t.y * CELL + 6, r: 4 }));
  return g;
}
