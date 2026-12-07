import { describe, expect, it, vi } from "vitest";
import {
  attachEscapeDismissListener,
  clientPointToCanvasPoint,
  commitRedactionRects,
  createRedactionHistory,
  rectFromPoints,
  resetRedactionRects,
  undoRedactionRects,
} from "./useRedactionCanvas";

describe("useRedactionCanvas core helpers", () => {
  it("maps client coordinates into clamped canvas pixel coordinates", () => {
    const bounds = { left: 100, top: 50, width: 200, height: 400 };
    expect(clientPointToCanvasPoint(200, 250, bounds, 1000, 2000)).toEqual({
      x: 500,
      y: 1000,
    });
    expect(clientPointToCanvasPoint(10, -20, bounds, 1000, 2000)).toEqual({
      x: 0,
      y: 0,
    });
    expect(clientPointToCanvasPoint(999, 999, bounds, 1000, 2000)).toEqual({
      x: 1000,
      y: 2000,
    });
  });

  it("manages immutable commit, undo, and reset history stacks", () => {
    const r1 = rectFromPoints(10, 20, 60, 80);
    const r2 = rectFromPoints(100, 100, 120, 130);
    const initial = createRedactionHistory([r1]);
    expect(initial.rects).toEqual([r1]);
    expect(initial.past).toEqual([[]]);

    const committed = commitRedactionRects(initial, [r1, r2]);
    expect(committed.rects).toEqual([r1, r2]);
    expect(committed.past).toHaveLength(2);

    const undoneOnce = undoRedactionRects(committed);
    expect(undoneOnce.rects).toEqual([r1]);
    const undoneTwice = undoRedactionRects(undoneOnce);
    expect(undoneTwice.rects).toEqual([]);
    expect(undoRedactionRects(undoneTwice)).toBe(undoneTwice);

    expect(resetRedactionRects()).toEqual({ rects: [], past: [] });
  });

  it("handles Escape dismissal with optional capture phase and clean detach", () => {
    const listeners: Array<{
      type: string;
      fn: EventListener;
      capture: boolean;
    }> = [];
    const target = {
      addEventListener(type: string, fn: EventListener, capture?: boolean | AddEventListenerOptions) {
        listeners.push({ type, fn, capture: Boolean(capture) });
      },
      removeEventListener(type: string, fn: EventListener, capture?: boolean | EventListenerOptions) {
        const idx = listeners.findIndex(
          (item) => item.type === type && item.fn === fn && item.capture === Boolean(capture),
        );
        if (idx >= 0) listeners.splice(idx, 1);
      },
    };
    const onDismiss = vi.fn();
    const detach = attachEscapeDismissListener(target, onDismiss, { capture: true });
    expect(listeners).toHaveLength(1);
    expect(listeners[0].capture).toBe(true);

    const event = {
      key: "Escape",
      preventDefault: vi.fn(),
      stopPropagation: vi.fn(),
    } as unknown as Event;
    listeners[0].fn(event);
    expect(onDismiss).toHaveBeenCalledTimes(1);

    detach();
    expect(listeners).toHaveLength(0);
  });
});
