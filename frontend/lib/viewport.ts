/**
 * Pan and zoom of the network map: the map content is scaled by `scale` and shifted by (`tx`, `ty`) in SVG units,
 * so a point p of the content is drawn at p · scale + t. The view never zooms out beyond the whole network nor pans
 * past its edges, so the map always fills its frame.
 */
export interface Viewport {
  scale: number;
  tx: number;
  ty: number;
}

export const WHOLE_NETWORK: Viewport = { scale: 1, tx: 0, ty: 0 };
export const MAX_SCALE = 8;

/** Keeps `v` within the zoom limits and the content covering a frame of `width` × `height`. */
export function clampViewport(v: Viewport, width: number, height: number): Viewport {
  const scale = Math.min(MAX_SCALE, Math.max(1, v.scale));
  const clamp = (t: number, size: number) => Math.min(0, Math.max(size - size * scale, t));
  return { scale, tx: clamp(v.tx, width), ty: clamp(v.ty, height) };
}

/** Zooms by `factor` about the frame point (`px`, `py`), which stays where it is on screen. */
export function zoomAt(v: Viewport, factor: number, px: number, py: number, width: number, height: number): Viewport {
  const scale = Math.min(MAX_SCALE, Math.max(1, v.scale * factor));
  const [cx, cy] = [(px - v.tx) / v.scale, (py - v.ty) / v.scale];
  return clampViewport({ scale, tx: px - cx * scale, ty: py - cy * scale }, width, height);
}

/** Moves the content by (`dx`, `dy`) frame units. */
export function panBy(v: Viewport, dx: number, dy: number, width: number, height: number): Viewport {
  return clampViewport({ ...v, tx: v.tx + dx, ty: v.ty + dy }, width, height);
}

/** The SVG transform that applies `v` to the map content. */
export function viewportTransform(v: Viewport): string {
  return `translate(${round(v.tx)},${round(v.ty)}) scale(${round(v.scale)})`;
}

function round(n: number) {
  return Math.round(n * 1000) / 1000;
}

/** An axis-aligned box in frame (SVG) units. */
export interface Box {
  minX: number;
  minY: number;
  maxX: number;
  maxY: number;
}

/** The box around frame points, or null for none. */
export function boundingBox(points: [number, number][]): Box | null {
  if (points.length === 0) return null;
  const xs = points.map(([x]) => x);
  const ys = points.map(([, y]) => y);
  return { minX: Math.min(...xs), minY: Math.min(...ys), maxX: Math.max(...xs), maxY: Math.max(...ys) };
}

/**
 * The view that shows `box` as large as it fits in the frame with `margin` units to spare on each side, centred.
 * The zoom stays within the usual limits, so a box as large as the network gives the whole network and a single
 * point gives the closest zoom; the result is clamped like any other view, so near an edge the box is shown
 * off-centre rather than past the network's edge.
 */
export function fitBox(box: Box, width: number, height: number, margin: number): Viewport {
  const [w, h] = [box.maxX - box.minX, box.maxY - box.minY];
  const fit = Math.min(w > 0 ? (width - 2 * margin) / w : Infinity, h > 0 ? (height - 2 * margin) / h : Infinity);
  const scale = Math.min(MAX_SCALE, Math.max(1, fit));
  const [cx, cy] = [(box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2];
  return clampViewport({ scale, tx: width / 2 - cx * scale, ty: height / 2 - cy * scale }, width, height);
}

/**
 * A view read back from storage, or null when `raw` is missing or not a view (hand-edited, from an older format).
 * It is clamped to the frame, so a view saved for a different frame size or zoom limit still fills the map.
 */
export function parseViewport(raw: string | null, width: number, height: number): Viewport | null {
  if (!raw) return null;
  let v: unknown;
  try {
    v = JSON.parse(raw);
  } catch {
    return null;
  }
  if (typeof v !== "object" || v === null) return null;
  const { scale, tx, ty } = v as Record<string, unknown>;
  if (![scale, tx, ty].every((n) => typeof n === "number" && Number.isFinite(n))) return null;
  return clampViewport({ scale: scale as number, tx: tx as number, ty: ty as number }, width, height);
}

/** Storage key of the map view for one city's network, so a view of Baku is not applied to another network. */
export function viewportStorageKey(city: string): string {
  return `metromind.mapView.${city}`;
}
