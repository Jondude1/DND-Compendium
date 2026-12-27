/**
 * The battle map as SVG: terrain, light, fog of war, grid, tokens, square picking, zoom and pan, and
 * a measuring ruler. Our own look; it decides nothing about the rules.
 */
import type { TokenView, View } from "../../shared/protocol.js";
import type { Camera } from "./camera.js";
import { h, s } from "./dom.js";
import { feetBetween } from "./ruler.js";
import { DEFAULT_SETTINGS, type DisplaySettings } from "./settings.js";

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

/** What the map's tools are doing. Kept outside the map so it survives redraws. */
export interface Tools {
  mode: "select" | "measure";
  ruler?: { from: [number, number]; to: [number, number] };
}

export interface MapOptions {
  pick?: Pick;
  settings?: DisplaySettings;
  camera?: Camera;
  tools?: Tools;
}

export function renderMap(view: View | undefined, mySeat: string | undefined, opts: MapOptions | Pick = {}): Element {
  const o: MapOptions = "onPick" in opts ? { pick: opts } : opts;
  const settings = o.settings ?? DEFAULT_SETTINGS;
  const map = view?.map;
  if (!view || !map) return h("div", { class: "map-empty" }, "No map in this scene.");
  const w = map.width * CELL;
  const ht = map.height * CELL;
  const box = o.camera?.frame(w, ht) ?? { x: 0, y: 0, w, h: ht };
  const svg = s("svg", {
    class: `map${settings.contrast ? " contrast" : ""}${settings.reduceMotion ? " calm" : ""}${o.tools?.mode === "measure" ? " measuring" : ""}`,
    viewBox: `${box.x} ${box.y} ${box.w} ${box.h}`,
    role: "img",
    "aria-label": `${map.name}, ${map.width} by ${map.height} squares`,
  });
  svg.append(
    s(
      "defs",
      {},
      s(
        "radialGradient",
        { id: "token-shine", cx: "35%", cy: "30%", r: "75%" },
        s("stop", { offset: "0%", "stop-color": "#ffffff", "stop-opacity": "0.35" }),
        s("stop", { offset: "100%", "stop-color": "#000000", "stop-opacity": "0.25" }),
      ),
    ),
  );

  const cells = s("g", { class: "cells" });
  const fog = s("g", { class: "fog" });
  for (let y = 0; y < map.height; y++) {
    const row = map.terrain[y]!;
    const light = map.light?.[y];
    const seen = map.seen?.[y];
    for (let x = 0; x < map.width; x++) {
      const t = row[x]!;
      const l = light?.[x] ?? "b";
      const remembered = t !== "?" && seen?.[x] === "m";
      if (remembered && !settings.memory) {
        cells.append(s("rect", { x: x * CELL, y: y * CELL, width: CELL, height: CELL, class: "cell t-fog" }, s("title", {}, "unseen")));
        continue;
      }
      cells.append(
        s(
          "rect",
          { x: x * CELL, y: y * CELL, width: CELL, height: CELL, class: `cell t-${TERRAIN_CLASS[t]} l-${l}` },
          s("title", {}, `${TERRAIN_NAME[t]}${l === "d" ? ", dim light" : l === "x" ? ", darkness" : ""}${remembered ? ", remembered" : ""}`),
        ),
      );
      if (remembered) fog.append(s("rect", { x: x * CELL, y: y * CELL, width: CELL, height: CELL, class: "remembered" }));
    }
  }
  svg.append(cells, fog);

  if (settings.grid) {
    const grid = s("g", { class: "grid" });
    for (let x = 0; x <= map.width; x++) grid.append(s("line", { x1: x * CELL, y1: 0, x2: x * CELL, y2: ht }));
    for (let y = 0; y <= map.height; y++) grid.append(s("line", { x1: 0, y1: y * CELL, x2: w, y2: y * CELL }));
    svg.append(grid);
  }

  const current = view.turn?.current;
  const tokens = s("g", { class: "tokens" });
  for (const t of view.tokens) tokens.append(renderToken(t, t.id === current, t.seat !== undefined && t.seat === mySeat, settings));
  svg.append(tokens);

  if (o.pick) svg.append(pickLayer(o.pick, map.width, map.height));

  const rulerLayer = s("g", { class: "ruler" });
  svg.append(rulerLayer);
  if (o.tools?.ruler) drawRuler(rulerLayer, o.tools.ruler.from, o.tools.ruler.to);

  const wrap = h("div", { class: "map-wrap" }, svg);
  if (o.camera) attachCamera(svg, o.camera, w, ht);
  if (o.tools) attachRuler(svg, o.tools, rulerLayer, map.width, map.height);
  return wrap;
}

function renderToken(t: TokenView, isCurrent: boolean, isMine: boolean, settings: DisplaySettings): SVGElement {
  const size = t.size * CELL;
  const cx = t.x * CELL + size / 2;
  const cy = t.y * CELL + size / 2;
  const r = size / 2 - 3;
  const label = [t.name, t.hp ? `${t.hp.now} of ${t.hp.max} HP` : t.health, ...t.conditions].filter(Boolean).join(", ");
  const down = t.health === "down" || (t.hp !== undefined && t.hp.now <= 0);
  const g = s(
    "g",
    { class: `token side-${t.side}${isCurrent ? " current" : ""}${isMine ? " mine" : ""}${down ? " down" : ""}`, "data-id": t.id },
    s("title", {}, label),
    isCurrent ? s("circle", { class: "turn-ring", cx, cy, r: r + 3 }) : null,
    s("circle", { class: "body", cx, cy, r }),
    s("circle", { class: "shine", cx, cy, r, fill: "url(#token-shine)" }),
    s("text", { x: cx, y: cy, "dominant-baseline": "central", "text-anchor": "middle", "font-size": Math.max(10, size / 3) }, initials(t.name)),
  );
  if (t.hp && t.hp.max > 0) {
    const frac = Math.max(0, Math.min(1, t.hp.now / t.hp.max));
    const bw = size - 8;
    g.append(
      s("rect", { class: "hpbar-bg", x: t.x * CELL + 4, y: t.y * CELL + size - 6, width: bw, height: 4 }),
      s("rect", { class: `hpbar${frac <= 0.5 ? " low" : ""}`, x: t.x * CELL + 4, y: t.y * CELL + size - 6, width: bw * frac, height: 4 }),
    );
  } else if (t.health === "bloodied") {
    g.append(s("circle", { class: "bloodied", cx, cy, r: r - 2 }));
  }
  if (t.conditions.length > 0) {
    g.append(
      s("circle", { class: "cond-dot", cx: t.x * CELL + size - 6, cy: t.y * CELL + 6, r: 6 }),
      s("text", { class: "cond-count", x: t.x * CELL + size - 6, y: t.y * CELL + 6, "dominant-baseline": "central", "text-anchor": "middle" }, String(t.conditions.length)),
    );
  }
  if (settings.names) g.append(s("text", { class: "token-name", x: cx, y: t.y * CELL + size + 10, "text-anchor": "middle" }, t.name));
  return g;
}

function pickLayer(pick: Pick, width: number, height: number): SVGElement {
  const layer = s("g", { class: "pick" });
  for (const [x, y] of pick.cells) {
    if (x >= width || y >= height) continue;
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
  return layer;
}

/** Turns a pointer position into map units. */
function toMap(svg: SVGElement, clientX: number, clientY: number): [number, number] {
  const vb = (svg.getAttribute("viewBox") ?? "0 0 1 1").split(/\s+/).map(Number) as [number, number, number, number];
  const rect = svg.getBoundingClientRect();
  if (!rect.width || !rect.height) return [vb[0], vb[1]];
  return [vb[0] + ((clientX - rect.left) / rect.width) * vb[2], vb[1] + ((clientY - rect.top) / rect.height) * vb[3]];
}

function setBox(svg: SVGElement, camera: Camera): void {
  const b = camera.box;
  if (b) svg.setAttribute("viewBox", `${b.x} ${b.y} ${b.w} ${b.h}`);
}

function attachCamera(svg: SVGElement, camera: Camera, w: number, ht: number): void {
  camera.frame(w, ht);
  svg.addEventListener(
    "wheel",
    (ev) => {
      const e = ev as WheelEvent;
      e.preventDefault();
      const [px, py] = toMap(svg, e.clientX, e.clientY);
      camera.zoomBy(e.deltaY < 0 ? 1.15 : 1 / 1.15, px, py);
      setBox(svg, camera);
    },
    { passive: false },
  );
  // Drag to pan, unless the ruler is in use or the drag starts on a square to pick.
  let last: [number, number] | undefined;
  svg.addEventListener("pointerdown", (ev) => {
    const e = ev as PointerEvent;
    if (svg.classList.contains("measuring") || (e.target as Element | null)?.classList?.contains("pickable")) return;
    last = [e.clientX, e.clientY];
  });
  svg.addEventListener("pointermove", (ev) => {
    const e = ev as PointerEvent;
    if (!last || !camera.box) return;
    const rect = svg.getBoundingClientRect();
    if (!rect.width) return;
    const k = camera.box.w / rect.width;
    camera.panBy((e.clientX - last[0]) * k, (e.clientY - last[1]) * k);
    last = [e.clientX, e.clientY];
    setBox(svg, camera);
  });
  const stop = () => (last = undefined);
  svg.addEventListener("pointerup", stop);
  svg.addEventListener("pointerleave", stop);
}

function cellAt(svg: SVGElement, ev: Event, width: number, height: number): [number, number] | undefined {
  const e = ev as PointerEvent;
  const [mx, my] = toMap(svg, e.clientX, e.clientY);
  const x = Math.floor(mx / CELL);
  const y = Math.floor(my / CELL);
  return x >= 0 && y >= 0 && x < width && y < height ? [x, y] : undefined;
}

function attachRuler(svg: SVGElement, tools: Tools, layer: SVGElement, width: number, height: number): void {
  let dragging = false;
  svg.addEventListener("pointerdown", (ev) => {
    if (tools.mode !== "measure") return;
    const c = cellAt(svg, ev, width, height);
    if (!c) return;
    dragging = true;
    tools.ruler = { from: c, to: c };
    drawRuler(layer, c, c);
  });
  svg.addEventListener("pointermove", (ev) => {
    if (!dragging || !tools.ruler) return;
    const c = cellAt(svg, ev, width, height);
    if (!c) return;
    tools.ruler.to = c;
    drawRuler(layer, tools.ruler.from, c);
  });
  svg.addEventListener("pointerup", () => (dragging = false));
}

/** Draws the ruler between two squares' centres with the distance in feet. */
export function drawRuler(layer: SVGElement, from: [number, number], to: [number, number]): void {
  while (layer.firstChild) layer.removeChild(layer.firstChild);
  const c = (v: number) => v * CELL + CELL / 2;
  const feet = feetBetween(from, to);
  layer.append(
    s("line", { class: "ruler-line", x1: c(from[0]), y1: c(from[1]), x2: c(to[0]), y2: c(to[1]) }),
    s("circle", { class: "ruler-end", cx: c(from[0]), cy: c(from[1]), r: 4 }),
    s("circle", { class: "ruler-end", cx: c(to[0]), cy: c(to[1]), r: 4 }),
    s("rect", { class: "ruler-tag", x: c(to[0]) + 8, y: c(to[1]) - 22, width: 46, height: 18, rx: 4 }),
    s("text", { class: "ruler-text", x: c(to[0]) + 31, y: c(to[1]) - 13, "text-anchor": "middle", "dominant-baseline": "central", "data-feet": feet }, `${feet} ft`),
  );
}
