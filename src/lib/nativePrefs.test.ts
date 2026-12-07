import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { saveCustomScenarios } from "./customScenario";
import {
  MIRRORED_APP_PREF_KEYS,
  hydrateMirroredPrefs,
  readMirroredPref,
  removeMirroredPref,
  writeMirroredPref,
} from "./nativePrefs";

function createMemoryStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear: () => map.clear(),
    getItem: (key) => map.get(key) ?? null,
    key: (index) => [...map.keys()][index] ?? null,
    removeItem: (key) => {
      map.delete(key);
    },
    setItem: (key, value) => {
      map.set(key, String(value));
    },
  };
}

describe("nativePrefs", () => {
  const originalWindow = (globalThis as { window?: unknown }).window;
  const originalLocalStorage = (globalThis as { localStorage?: Storage }).localStorage;
  const originalSessionStorage = (globalThis as { sessionStorage?: Storage }).sessionStorage;

  let nativeStore: Map<string, string>;
  let receiverErrors: string[];
  let mockWindow: { GkdAndroidBridge?: Window["GkdAndroidBridge"] };

  beforeEach(() => {
    nativeStore = new Map<string, string>();
    receiverErrors = [];
    (globalThis as { localStorage?: Storage }).localStorage = createMemoryStorage();
    (globalThis as { sessionStorage?: Storage }).sessionStorage = createMemoryStorage();

    const bridge: NonNullable<Window["GkdAndroidBridge"]> = {
      getNativeUiPref(this: unknown, key: string): string {
        if (this !== bridge) receiverErrors.push(`get:${key}`);
        return nativeStore.get(key) ?? "";
      },
      setNativeUiPref(this: unknown, key: string, value: string): void {
        if (this !== bridge) receiverErrors.push(`set:${key}`);
        nativeStore.set(key, value);
      },
      removeNativeUiPref(this: unknown, key: string): void {
        if (this !== bridge) receiverErrors.push(`remove:${key}`);
        nativeStore.delete(key);
      },
    };
    mockWindow = { GkdAndroidBridge: bridge };
    (globalThis as { window?: unknown }).window = mockWindow;
  });

  afterEach(() => {
    (globalThis as { window?: unknown }).window = originalWindow;
    (globalThis as { localStorage?: Storage }).localStorage = originalLocalStorage;
    (globalThis as { sessionStorage?: Storage }).sessionStorage = originalSessionStorage;
  });

  it("writes and reads roundtrip while preserving bridge receiver binding", () => {
    writeMirroredPref("gkd-rule-builder-device-url", "http://127.0.0.1:8888");
    expect(localStorage.getItem("gkd-rule-builder-device-url")).toBe(
      "http://127.0.0.1:8888",
    );
    expect(nativeStore.get("gkd-rule-builder-device-url")).toBe(
      "http://127.0.0.1:8888",
    );
    expect(readMirroredPref("gkd-rule-builder-device-url")).toBe(
      "http://127.0.0.1:8888",
    );
    expect(receiverErrors).toEqual([]);
  });

  it("restores cleared localStorage from native SharedPreferences on read and hydrate", () => {
    nativeStore.set("gkd-rule-studio-ai-config", '{"model":"deepseek-chat"}');
    nativeStore.set("gkd-rule-builder-device-url", "http://192.168.1.9:8888");

    expect(readMirroredPref("gkd-rule-studio-ai-config")).toBe(
      '{"model":"deepseek-chat"}',
    );
    expect(localStorage.getItem("gkd-rule-studio-ai-config")).toBe(
      '{"model":"deepseek-chat"}',
    );

    hydrateMirroredPrefs();
    expect(localStorage.getItem("gkd-rule-builder-device-url")).toBe(
      "http://192.168.1.9:8888",
    );
    expect(receiverErrors).toEqual([]);
  });

  it("removes both localStorage and native mirror so deleted configs never resurrect", () => {
    writeMirroredPref("gkd-rule-studio-ai-config", '{"apiKey":"secret"}');
    expect(nativeStore.has("gkd-rule-studio-ai-config")).toBe(true);

    removeMirroredPref("gkd-rule-studio-ai-config");
    expect(localStorage.getItem("gkd-rule-studio-ai-config")).toBeNull();
    expect(nativeStore.has("gkd-rule-studio-ai-config")).toBe(false);

    hydrateMirroredPrefs();
    expect(localStorage.getItem("gkd-rule-studio-ai-config")).toBeNull();
    expect(readMirroredPref("gkd-rule-studio-ai-config")).toBeNull();
    expect(receiverErrors).toEqual([]);
  });

  it("backfills existing localStorage values into native mirror on hydrate without touching sessionStorage", () => {
    localStorage.setItem("gkd-rule-studio-snapshot-names", '{"1":"开屏"}');
    sessionStorage.setItem("gkd-rule-builder-device-url", "http://session-only");

    hydrateMirroredPrefs();

    expect(nativeStore.get("gkd-rule-studio-snapshot-names")).toBe('{"1":"开屏"}');
    expect(nativeStore.has("gkd-rule-builder-device-url")).toBe(false);
    expect(MIRRORED_APP_PREF_KEYS).toContain("gkd-rule-studio-custom-scenarios");
  });

  it("degrades gracefully when GkdAndroidBridge is absent or throws", () => {
    delete mockWindow.GkdAndroidBridge;
    writeMirroredPref("gkd-rule-builder-device-url", "http://127.0.0.1:8888");
    expect(readMirroredPref("gkd-rule-builder-device-url")).toBe(
      "http://127.0.0.1:8888",
    );
    removeMirroredPref("gkd-rule-builder-device-url");
    expect(readMirroredPref("gkd-rule-builder-device-url")).toBeNull();

    mockWindow.GkdAndroidBridge = {
      getNativeUiPref: () => {
        throw new Error("boom");
      },
      setNativeUiPref: () => {
        throw new Error("boom");
      },
      removeNativeUiPref: () => {
        throw new Error("boom");
      },
    };
    expect(() => writeMirroredPref("k", "v")).not.toThrow();
    expect(readMirroredPref("k")).toBe("v");
    expect(() => removeMirroredPref("k")).not.toThrow();
    expect(() => hydrateMirroredPrefs()).not.toThrow();
  });

  it("propagates primary localStorage write failures so callers such as saveCustomScenarios can roll back", () => {
    const quotaError = new Error("QuotaExceededError");
    const failingStorage = createMemoryStorage();
    failingStorage.setItem = () => {
      throw quotaError;
    };
    (globalThis as { localStorage?: Storage }).localStorage = failingStorage;

    expect(() =>
      writeMirroredPref("gkd-rule-studio-custom-scenarios", "[]"),
    ).toThrow(quotaError);
    // 仍尽力写入原生镜像，不吞掉主存储异常
    expect(nativeStore.get("gkd-rule-studio-custom-scenarios")).toBe("[]");
    expect(() => saveCustomScenarios([])).toThrow(quotaError);
  });
});
