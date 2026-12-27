/** Zoom and pan for the map, as an SVG viewBox. The maths is plain so it can be tested. */

export interface Box {
  x: number;
  y: number;
  w: number;
  h: number;
}

export const MIN_SCALE = 0.5;
export const MAX_SCALE = 4;

/** The box that shows the whole map. */
export function fit(width: number, height: number): Box {
  return { x: 0, y: 0, w: width, h: height };
}

/** Zooms by `factor` (above 1 zooms in) keeping the point (px, py), in map units, where it is. */
export function zoom(b: Box, factor: number, px: number, py: number, full: Box): Box {
  const scale = full.w / b.w;
  const next = Math.min(MAX_SCALE, Math.max(MIN_SCALE, scale * factor));
  const w = full.w / next;
  const h = full.h / next;
  const x = px - ((px - b.x) * w) / b.w;
  const y = py - ((py - b.y) * h) / b.h;
  return clamp({ x, y, w, h }, full);
}

/** Moves the view by (dx, dy) map units. */
export function pan(b: Box, dx: number, dy: number, full: Box): Box {
  return clamp({ ...b, x: b.x - dx, y: b.y - dy }, full);
}

/** Keeps at least a quarter of the map on screen. */
function clamp(b: Box, full: Box): Box {
  const mx = b.w * 0.75;
  const my = b.h * 0.75;
  return {
    ...b,
    x: Math.min(full.w - b.w + mx, Math.max(-mx, b.x)),
    y: Math.min(full.h - b.h + my, Math.max(-my, b.y)),
  };
}

export class Camera {
  box?: Box;
  private full?: Box;

  /** Called with each new map size; keeps the current view if the size didn't change. */
  frame(width: number, height: number): Box {
    if (!this.full || this.full.w !== width || this.full.h !== height || !this.box) {
      this.full = fit(width, height);
      this.box = this.full;
    }
    return this.box;
  }

  zoomBy(factor: number, px?: number, py?: number): void {
    if (!this.box || !this.full) return;
    this.box = zoom(this.box, factor, px ?? this.box.x + this.box.w / 2, py ?? this.box.y + this.box.h / 2, this.full);
  }

  panBy(dx: number, dy: number): void {
    if (!this.box || !this.full) return;
    this.box = pan(this.box, dx, dy, this.full);
  }

  reset(): void {
    if (this.full) this.box = this.full;
  }
}
