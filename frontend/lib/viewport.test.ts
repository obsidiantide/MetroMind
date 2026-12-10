import { describe, expect, it } from "vitest";
import {
  MAX_SCALE, WHOLE_NETWORK, boundingBox, clampViewport, fitBox, panBy, parseViewport, viewportStorageKey,
  viewportTransform, zoomAt,
} from "@/lib/viewport";

const [W, H] = [900, 640];

describe("map viewport", () => {
  it("zooms about a point, which stays put on screen", () => {
    const v = zoomAt(WHOLE_NETWORK, 2, 300, 200, W, H);
    expect(v.scale).toBe(2);
    expect(v).toEqual({ scale: 2, tx: -300, ty: -200 });
    // The content point under (300, 200) is still drawn there.
    expect(300 * v.scale + v.tx).toBe(300);
    expect(200 * v.scale + v.ty).toBe(200);
  });

  it("never zooms out beyond the whole network nor in beyond the limit", () => {
    expect(zoomAt(WHOLE_NETWORK, 0.5, 450, 320, W, H)).toEqual(WHOLE_NETWORK);
    let v = WHOLE_NETWORK;
    for (let i = 0; i < 10; i++) v = zoomAt(v, 2, 450, 320, W, H);
    expect(v.scale).toBe(MAX_SCALE);
    expect(zoomAt(v, 1 / 64, 0, 0, W, H)).toEqual(WHOLE_NETWORK);
  });

  it("pans within the edges of the network", () => {
    const zoomed = zoomAt(WHOLE_NETWORK, 2, 0, 0, W, H);
    expect(zoomed).toEqual({ scale: 2, tx: 0, ty: 0 });
    expect(panBy(zoomed, -100, -50, W, H)).toEqual({ scale: 2, tx: -100, ty: -50 });
    // Content twice the frame's size can move at most one frame width or height.
    expect(panBy(zoomed, -5000, -5000, W, H)).toEqual({ scale: 2, tx: -W, ty: -H });
    expect(panBy(zoomed, 300, 300, W, H)).toEqual(zoomed);
    expect(panBy(WHOLE_NETWORK, 40, -40, W, H)).toEqual(WHOLE_NETWORK);
  });

  it("clamps a stored view and writes it as an SVG transform", () => {
    expect(clampViewport({ scale: 20, tx: 10, ty: -1e6 }, W, H)).toEqual({ scale: MAX_SCALE, tx: 0, ty: -H * 7 });
    expect(viewportTransform({ scale: 1.5, tx: -12.34567, ty: 0 })).toBe("translate(-12.346,0) scale(1.5)");
  });

  it("fits a box into the frame with a margin, centred", () => {
    expect(boundingBox([])).toBeNull();
    const box = boundingBox([[400, 300], [500, 340], [450, 320]])!;
    expect(box).toEqual({ minX: 400, minY: 300, maxX: 500, maxY: 340 });
    // 100 × 40 into 900 × 640 less 40 each side: the width binds at 820 / 100 = 8.2, capped at the zoom limit.
    const v = fitBox(box, W, H, 40);
    expect(v.scale).toBe(MAX_SCALE);
    expect(450 * v.scale + v.tx).toBe(450);
    expect(320 * v.scale + v.ty).toBe(320);

    // 410 × 280: the height binds at 560 / 280 = 2; the box's centre lands on the frame's.
    const wide = fitBox({ minX: 100, minY: 100, maxX: 510, maxY: 380 }, W, H, 40);
    expect(wide).toEqual({ scale: 2, tx: 450 - 305 * 2, ty: 320 - 240 * 2 });
  });

  it("never fits beyond the whole network, and keeps a box near an edge inside it", () => {
    expect(fitBox({ minX: 0, minY: 0, maxX: W, maxY: H }, W, H, 40)).toEqual(WHOLE_NETWORK);
    // A single point in the corner: closest zoom, pushed back so the view does not leave the network.
    expect(fitBox({ minX: 0, minY: 0, maxX: 0, maxY: 0 }, W, H, 40)).toEqual({ scale: MAX_SCALE, tx: 0, ty: 0 });
  });

  it("reads back a stored view, clamped, and rejects anything else", () => {
    expect(parseViewport(JSON.stringify({ scale: 2, tx: -100, ty: -50 }), W, H)).toEqual({ scale: 2, tx: -100, ty: -50 });
    expect(parseViewport(JSON.stringify({ scale: 99, tx: 50, ty: 0 }), W, H)).toEqual({ scale: MAX_SCALE, tx: 0, ty: 0 });
    for (const raw of [null, "", "{", "null", "3", '{"scale":"2","tx":0,"ty":0}', '{"scale":2,"tx":0}']) {
      expect(parseViewport(raw, W, H)).toBeNull();
    }
    expect(viewportStorageKey("Baku")).toBe("metromind.mapView.Baku");
  });
});
