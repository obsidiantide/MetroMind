import { cleanup } from "@testing-library/react";
import { afterEach } from "vitest";

// Unmount whatever a test rendered, and forget any map view it saved, so the next one starts afresh.
afterEach(() => {
  cleanup();
  if (typeof window !== "undefined") window.localStorage.clear();
});

// jsdom has no PointerEvent, so pointer events fired in tests would lose their coordinates; a MouseEvent carries them.
if (typeof window !== "undefined" && !("PointerEvent" in window)) {
  class PointerEvent extends MouseEvent {
    readonly pointerId: number;
    constructor(type: string, init: PointerEventInit = {}) {
      super(type, init);
      this.pointerId = init.pointerId ?? 1;
    }
  }
  Object.assign(window, { PointerEvent });
}
