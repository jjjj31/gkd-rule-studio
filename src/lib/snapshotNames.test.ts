import { describe, expect, it } from "vitest";
import {
  loadSnapshotNames,
  persistSnapshotNames,
  removeSnapshotName,
  sanitizeSnapshotFileName,
  snapshotOptionLabel,
} from "./snapshotNames";
import { formatSnapshotOption } from "./deviceApi";
import type { DeviceSnapshotSummary } from "../types/gkdSnapshot";

describe("snapshotNames", () => {
  it("sanitizes illegal filename characters and keeps chinese names", () => {
    expect(sanitizeSnapshotFileName("微信/开屏:广告*?")).toBe("微信 开屏 广告");
    expect(sanitizeSnapshotFileName("  多个   空格\t换行  ")).toBe("多个 空格 换行");
    expect(sanitizeSnapshotFileName("结尾点... ")).toBe("结尾点");
    expect(sanitizeSnapshotFileName("名字.")).toBe("名字");
    expect(sanitizeSnapshotFileName("a".repeat(80)).length).toBe(60);
    expect(sanitizeSnapshotFileName("   ")).toBe("");
    expect(sanitizeSnapshotFileName("微信开屏")).toBe("微信开屏");
  });

  it("labels renamed snapshots with the custom name first", () => {
    const snapshot = summary();
    const auto = snapshotOptionLabel(snapshot, null);
    expect(auto).toBe(snapshotOptionLabel(snapshot));
    expect(snapshotOptionLabel(snapshot, " 微信开屏 ")).toBe(
      `微信开屏（${auto}）`,
    );
  });

  it("shows only the time and app name, never the activity id", () => {
    const snapshot: DeviceSnapshotSummary = {
      ...summary(),
      id: 1786809355900,
      activityId: null,
    };
    const label = snapshotOptionLabel(snapshot, null);
    expect(label).toBe(formatSnapshotOption(snapshot));
    expect(label).toContain("演示应用");
    expect(label).not.toContain("MainActivity");
    expect(formatSnapshotOption(snapshot)).not.toContain("未知页面");
    expect(snapshotOptionLabel(snapshot, "桌面截图")).toContain("桌面截图");
  });

  it("persists and reloads names through localStorage", () => {
    const original = (globalThis as { localStorage?: Storage }).localStorage;
    const store = new Map<string, string>();
    (globalThis as { localStorage?: Storage }).localStorage = {
      length: 0,
      clear: () => store.clear(),
      getItem: (key) => store.get(key) ?? null,
      key: () => null,
      removeItem: (key) => void store.delete(key),
      setItem: (key, value) => void store.set(key, value),
    };

    try {
      persistSnapshotNames({ "1786809355977": "微信开屏" });
      expect(loadSnapshotNames()).toEqual({ "1786809355977": "微信开屏" });

      // 空名条目视为删除，损坏 JSON 回退空表。
      persistSnapshotNames({ "1": "  " });
      expect(loadSnapshotNames()).toEqual({});
      store.set("gkd-rule-studio-snapshot-names", "{not json");
      expect(loadSnapshotNames()).toEqual({});
    } finally {
      (globalThis as { localStorage?: Storage }).localStorage = original;
    }
  });

  it("removes a single custom name and keeps the input map untouched", () => {
    const names = { "1786809355977": "微信开屏", "2": "淘宝首页" };
    const next = removeSnapshotName(1786809355977, names);
    expect(next).toEqual({ "2": "淘宝首页" });
    expect(names).toEqual({ "1786809355977": "微信开屏", "2": "淘宝首页" });
    expect(removeSnapshotName("2", next)).toEqual({});
    expect(removeSnapshotName("missing", next)).toEqual({ "2": "淘宝首页" });
  });

  it("falls back to the current local store and does not persist by itself", () => {
    const storage = installMemoryStorage();
    try {
      persistSnapshotNames({ "1786809355977": "微信开屏", "2": "淘宝首页" });
      expect(removeSnapshotName("1786809355977")).toEqual({ "2": "淘宝首页" });
      expect(loadSnapshotNames()).toEqual({ "1786809355977": "微信开屏", "2": "淘宝首页" });
    } finally {
      storage.restore();
    }
  });
});

function installMemoryStorage(): { restore: () => void } {
  const original = (globalThis as { localStorage?: Storage }).localStorage;
  const store = new Map<string, string>();
  (globalThis as { localStorage?: Storage }).localStorage = {
    length: 0,
    clear: () => store.clear(),
    getItem: (key) => store.get(key) ?? null,
    key: () => null,
    removeItem: (key) => void store.delete(key),
    setItem: (key, value) => void store.set(key, value),
  };
  return {
    restore: () => {
      (globalThis as { localStorage?: Storage }).localStorage = original;
    },
  };
}

function summary(): DeviceSnapshotSummary {
  return {
    id: 1786809355977,
    appId: "com.demo.app",
    activityId: "com.demo.app.MainActivity",
    screenWidth: 1080,
    screenHeight: 1920,
    isLandscape: false,
    appInfo: { id: "com.demo.app", name: "演示应用" },
  };
}
