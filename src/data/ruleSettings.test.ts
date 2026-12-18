import { describe, expect, it } from "vitest";
import {
  DEFAULT_SWIPE_PRESET_ID,
  RULE_SETTINGS_PRESETS,
  getRuleSettingsPresetsForMode,
} from "./ruleSettings";
import { buildPresetSwipeDraft } from "../lib/swipeExpression";
import { normalizeSnapshot } from "../lib/snapshotNormalize";
import type { RawGkdSnapshot } from "../types/gkdSnapshot";

describe("rule settings presets", () => {
  it("includes a random interstitial preset for popups that may appear anytime", () => {
    const snapshot = normalizeSnapshot(buildRawSnapshot(), "blob://demo", "demo");
    const preset = RULE_SETTINGS_PRESETS.find(
      (item) => item.id === "random-interstitial",
    );

    expect(preset).toBeDefined();
    expect(preset?.label).toContain("插屏广告");
    expect(preset?.description).toContain("不知道什么时候");
    expect(preset?.detail).toContain("不要填 matchTime");
    expect(preset?.build(snapshot)).toEqual({
      groupName: "插屏广告",
      activityIds: "com.demo.MainActivity",
      matchTime: null,
      actionMaximum: 1,
      actionCd: 3000,
      resetMatch: "match",
    });
  });

  it("includes a resume ad preset for ads shown after returning from background", () => {
    const snapshot = normalizeSnapshot(buildRawSnapshot(), "blob://demo", "demo");
    const preset = RULE_SETTINGS_PRESETS.find((item) => item.id === "resume-ad");

    expect(preset).toBeDefined();
    expect(preset?.label).toContain("后台返回广告");
    expect(preset?.description).toContain("后台");
    expect(preset?.detail).toContain("重新回到应用");
    expect(preset?.build(snapshot)).toEqual({
      groupName: "后台返回广告",
      activityIds: "com.demo.MainActivity",
      matchTime: 15000,
      actionMaximum: 1,
      actionCd: null,
      resetMatch: "activity",
    });
  });

  it("includes three swipe presets with the specified defaults", () => {
    const snapshot = normalizeSnapshot(buildRawSnapshot(), "blob://demo", "demo");

    const feed = RULE_SETTINGS_PRESETS.find((item) => item.id === "swipe-feed");
    expect(feed?.mode).toBe("swipe");
    expect(feed?.label).toContain("信息流");
    expect(feed?.build(snapshot)).toEqual({
      groupName: "信息流滑动跳过",
      activityIds: "com.demo.MainActivity",
      action: "swipe",
      actionDelay: 200,
      actionCd: 1200,
      actionMaximum: null,
      matchTime: null,
      resetMatch: "",
      swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
    });

    const card = RULE_SETTINGS_PRESETS.find((item) => item.id === "swipe-card");
    expect(card?.mode).toBe("swipe");
    expect(card?.build(snapshot)).toEqual({
      groupName: "局部卡片侧滑",
      activityIds: "com.demo.MainActivity",
      action: "swipe",
      actionDelay: 300,
      actionCd: 1200,
      actionMaximum: null,
      matchTime: null,
      resetMatch: "",
      swipeDraft: buildPresetSwipeDraft("right", "node", 200),
    });

    const splash = RULE_SETTINGS_PRESETS.find((item) => item.id === "swipe-splash");
    expect(splash?.mode).toBe("swipe");
    expect(splash?.build(snapshot)).toEqual({
      groupName: "开屏滑动跳过",
      activityIds: "",
      action: "swipe",
      actionDelay: null,
      actionCd: 1200,
      actionMaximum: 1,
      matchTime: 10000,
      resetMatch: "app",
      swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
    });
  });

  it("filters presets by action mode and defaults legacy presets to click", () => {
    const click = getRuleSettingsPresetsForMode("click");
    const swipe = getRuleSettingsPresetsForMode("swipe");

    expect(click.some((item) => item.id === "splash")).toBe(true);
    expect(click.every((item) => item.mode !== "swipe")).toBe(true);
    expect(swipe.map((item) => item.id)).toEqual([
      "swipe-feed",
      "swipe-card",
      "swipe-splash",
    ]);
    expect(DEFAULT_SWIPE_PRESET_ID).toBe("swipe-feed");
    expect(RULE_SETTINGS_PRESETS.length).toBe(click.length + swipe.length);
  });
});

function buildRawSnapshot(): RawGkdSnapshot {
  return {
    id: 1,
    appId: "com.demo",
    activityId: "com.demo.MainActivity",
    screenWidth: 1080,
    screenHeight: 1920,
    isLandscape: false,
    appInfo: { id: "com.demo", name: "Demo" },
    nodes: [],
  };
}
