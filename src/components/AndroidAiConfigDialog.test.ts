import { describe, expect, it, vi } from "vitest";
import { attachModelPickerEscapeListener } from "./AndroidAiConfigDialog";
import { formatRedactedAiLogText } from "./AndroidLiteApp";

function createFakeWindowTarget() {
  const listeners = new Map<string, Set<EventListener>>();
  return {
    addEventListener(type: string, listener: EventListener) {
      let set = listeners.get(type);
      if (!set) {
        set = new Set();
        listeners.set(type, set);
      }
      set.add(listener);
    },
    removeEventListener(type: string, listener: EventListener) {
      listeners.get(type)?.delete(listener);
    },
    dispatchKeyDown(key: string) {
      let defaultPrevented = false;
      let propagationStopped = false;
      const event = {
        key,
        preventDefault() {
          defaultPrevented = true;
        },
        stopPropagation() {
          propagationStopped = true;
        },
      } as unknown as KeyboardEvent;
      for (const listener of [...(listeners.get("keydown") ?? [])]) {
        listener(event as unknown as Event);
      }
      return { defaultPrevented, propagationStopped };
    },
    listenerCount(type: string) {
      return listeners.get(type)?.size ?? 0;
    },
  };
}

describe("AndroidAiConfigDialog model picker Escape listener", () => {
  it("dismisses model picker and stops propagation on Escape, ignoring other keys", () => {
    const win = createFakeWindowTarget();
    const onDismiss = vi.fn();

    const detach = attachModelPickerEscapeListener(win, onDismiss);
    expect(win.listenerCount("keydown")).toBe(1);

    const enterResult = win.dispatchKeyDown("Enter");
    expect(enterResult).toEqual({
      defaultPrevented: false,
      propagationStopped: false,
    });
    expect(onDismiss).not.toHaveBeenCalled();

    const escResult = win.dispatchKeyDown("Escape");
    expect(escResult).toEqual({
      defaultPrevented: true,
      propagationStopped: true,
    });
    expect(onDismiss).toHaveBeenCalledTimes(1);

    detach();
    expect(win.listenerCount("keydown")).toBe(0);

    win.dispatchKeyDown("Escape");
    expect(onDismiss).toHaveBeenCalledTimes(1);
  });
});

describe("formatRedactedAiLogText", () => {
  it("redacts configured non-standard secrets when rendering AI request logs", () => {
    const rawSecret = "myplainrelaytoken8899";
    const output = formatRedactedAiLogText(
      [
        `[10:00:01] generate:error gateway rejected ${rawSecret}`,
        "[10:00:02] generate:done candidates=1",
      ],
      [rawSecret],
    );

    expect(output).not.toContain(rawSecret);
    expect(output).toContain("[REDACTED]");
    expect(output).toContain("generate:done candidates=1");
  });
});
