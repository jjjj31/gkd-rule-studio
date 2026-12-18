import { describe, expect, it } from "vitest";
import { normalizeSnapshot } from "./snapshotNormalize";
import { buildPresetSwipeDraft } from "./swipeExpression";
import {
  buildCoordinateEnv,
  collectAppDraftSwipeHardErrors,
  evaluateSwipeGuardrails,
  formatSwipeSummary,
  resolveSwipeDraftToArg,
} from "./swipeGuardrails";
import type {
  ParsedGkdSnapshot,
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import type { GkdPosition, GkdSwipeArg, RuleDraft } from "../types/ruleDraft";

function makeSwipe(
  start: GkdPosition,
  end: GkdPosition | undefined,
  duration: number,
): GkdSwipeArg {
  const arg: GkdSwipeArg = { start, duration };
  if (end !== undefined) arg.end = end;
  return arg;
}

function baseRule(overrides: Partial<RuleDraft> = {}): Partial<RuleDraft> {
  return {
    matches: ['[text="广告"][visibleToUser=true]'],
    activityIds: "com.demo.MainActivity",
    actionCd: 1200,
    ...overrides,
  };
}

describe("resolveSwipeDraftToArg", () => {
  it("turns a preset draft into a clean swipeArg without null keys", () => {
    const result = resolveSwipeDraftToArg(buildPresetSwipeDraft("up", "screen", 280));
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.swipeArg.duration).toBe(280);
    expect(result.swipeArg.start).toEqual({
      x: "screenWidth * 0.5",
      y: "screenHeight * 0.72",
    });
    expect("left" in result.swipeArg.start).toBe(false);
    expect("right" in result.swipeArg.start).toBe(false);
  });

  it("accepts a pure positive-integer duration string", () => {
    const draft = buildPresetSwipeDraft("up", "screen", 280);
    const result = resolveSwipeDraftToArg({ ...draft, duration: "280" });
    expect(result.ok).toBe(true);
    if (result.ok) expect(result.swipeArg.duration).toBe(280);
  });

  it("rejects non-positive or malformed durations with a duration field error", () => {
    const draft = buildPresetSwipeDraft("up", "screen", 280);
    for (const bad of [0, -5, "0", "abc", "12.5", 1.5]) {
      const result = resolveSwipeDraftToArg({ ...draft, duration: bad as number | string });
      expect(result.ok).toBe(false);
      if (!result.ok) expect(result.errors.duration).toBeTruthy();
    }
  });

  it("drops null keys and reports missing axes / illegal expressions per field", () => {
    const withNullKey = resolveSwipeDraftToArg({
      anchor: "screen",
      direction: "up",
      duration: 250,
      start: { x: "screenWidth * 0.5", y: "screenHeight * 0.8", left: null as unknown as string },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.2" },
    });
    expect(withNullKey.ok).toBe(true);
    if (withNullKey.ok) expect("left" in withNullKey.swipeArg.start).toBe(false);

    const missingVertical = resolveSwipeDraftToArg({
      anchor: "screen",
      direction: "up",
      duration: 250,
      start: { x: "screenWidth * 0.5" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.2" },
    });
    expect(missingVertical.ok).toBe(false);
    if (!missingVertical.ok) expect(missingVertical.errors["start.y"]).toBeTruthy();

    const illegal = resolveSwipeDraftToArg({
      anchor: "screen",
      direction: "up",
      duration: 250,
      start: { x: "min(1, 2)", y: "screenHeight * 0.8" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.2" },
    });
    expect(illegal.ok).toBe(false);
    if (!illegal.ok) {
      expect(illegal.errors["start.x"]).not.toContain("缺少水平坐标");
      expect(illegal.errors["start.x"]).toContain("min");
    }

    const illegalCaret = resolveSwipeDraftToArg({
      anchor: "screen",
      direction: "up",
      duration: 250,
      start: { x: "screenWidth ^ 2", y: "screenHeight * 0.72" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
    });
    expect(illegalCaret.ok).toBe(false);
    if (!illegalCaret.ok) {
      expect(illegalCaret.errors["start.x"]).toContain("^");
      expect(illegalCaret.errors["start.x"]).not.toContain("缺少水平坐标");
    }
  });

  it("returns an error when the draft is missing", () => {
    expect(resolveSwipeDraftToArg(undefined).ok).toBe(false);
  });
});

describe("formatSwipeSummary", () => {
  it("describes screen and node direction presets", () => {
    const screenArg = resolveSwipeDraftToArg(buildPresetSwipeDraft("up", "screen", 280));
    const nodeArg = resolveSwipeDraftToArg(buildPresetSwipeDraft("right", "node", 200));
    expect(screenArg.ok && formatSwipeSummary(screenArg.swipeArg)).toBe("按屏幕·上滑，280ms");
    expect(nodeArg.ok && formatSwipeSummary(nodeArg.swipeArg)).toBe("按节点·右滑，200ms");
  });

  it("uses snapshot evaluation to detect direction and falls back for custom / press-only", () => {
    const snapshot = makeSnapshot();
    const screenArg = resolveSwipeDraftToArg(buildPresetSwipeDraft("down", "screen", 280));
    if (screenArg.ok) {
      expect(
        formatSwipeSummary(screenArg.swipeArg, snapshot, snapshot.nodeById.get(1)),
      ).toBe("按屏幕·下滑，280ms");
    }
    const custom = makeSwipe(
      { left: "width * 0.5", y: "screenHeight * 0.5" },
      { left: "width * 0.8", y: "screenHeight * 0.5" },
      300,
    );
    expect(formatSwipeSummary(custom)).toBe("自定义轨迹，300ms");
    const pressOnly = makeSwipe({ x: "screenWidth * 0.5", y: "screenHeight * 0.5" }, undefined, 300);
    expect(formatSwipeSummary(pressOnly)).toBe("原地按压，300ms");
  });
});

describe("evaluateSwipeGuardrails soft warnings", () => {
  const snapshot = makeSnapshot();
  const trigger = snapshot.nodeById.get(1) ?? null;
  const cleanArg = makeSwipe(
    { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
    { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
    280,
  );

  function codes(arg: GkdSwipeArg, rule: Partial<RuleDraft> = baseRule(), triggerNode = trigger) {
    return evaluateSwipeGuardrails({ swipeArg: arg, snapshot, triggerNode, rule }).softWarnings.map(
      (warning) => warning.code,
    );
  }

  it("returns no warnings for a clean screen swipe", () => {
    const report = evaluateSwipeGuardrails({
      swipeArg: cleanArg,
      snapshot,
      triggerNode: trigger,
      rule: baseRule(),
    });
    expect(report.hardErrors).toEqual([]);
    expect(report.softWarnings).toEqual([]);
    expect(report.anchor).toBe("screen");
    expect(report.evaluation?.inBounds).toBe(true);
  });

  it("flags missing scope when neither activityIds nor matchTime is set", () => {
    expect(codes(cleanArg, baseRule({ activityIds: undefined, matchTime: undefined }))).toContain(
      "missing-scope",
    );
  });

  it("flags selectors without visibleToUser", () => {
    expect(codes(cleanArg, baseRule({ matches: ['[text="广告"]'] }))).toContain(
      "missing-visible-to-user",
    );
  });

  it("flags short action cooldown without actionMaximum", () => {
    expect(codes(cleanArg, baseRule({ actionCd: 500, actionMaximum: undefined }))).toContain(
      "low-action-cd",
    );
  });

  it("flags a start point inside the edge gesture zone", () => {
    const edgeArg = makeSwipe(
      { x: "screenWidth * 0.05", y: "screenHeight * 0.5" },
      { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
      280,
    );
    expect(codes(edgeArg)).toContain("edge-gesture-zone");
  });

  it("flags a too-short distance", () => {
    const shortArg = makeSwipe(
      { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
      { x: "screenWidth * 0.5", y: "screenHeight * 0.52" },
      280,
    );
    expect(codes(shortArg)).toContain("short-distance");
  });

  it("flags extreme durations in both directions", () => {
    expect(codes({ ...cleanArg, duration: 80 })).toContain("extreme-duration");
    expect(codes({ ...cleanArg, duration: 600 })).toContain("extreme-duration");
  });

  it("flags a too-small node anchor", () => {
    const smallSnapshot = makeSnapshot(1000, 2000, 90, 100);
    const smallTrigger = smallSnapshot.nodeById.get(1) ?? null;
    const nodeArg = resolveSwipeDraftToArg(buildPresetSwipeDraft("right", "node", 200));
    if (!nodeArg.ok) throw new Error("node preset must resolve");
    const warnings = evaluateSwipeGuardrails({
      swipeArg: nodeArg.swipeArg,
      snapshot: smallSnapshot,
      triggerNode: smallTrigger,
      rule: baseRule(),
    }).softWarnings.map((warning) => warning.code);
    expect(warnings).toContain("small-node-anchor");
  });

  it("flags hardcoded absolute pixel coordinates on screen axes", () => {
    const hardcoded = makeSwipe({ x: 540, y: 960 }, { x: 540, y: 200 }, 280);
    expect(codes(hardcoded)).toContain("hardcoded-pixel-coords");
  });
});

describe("evaluateSwipeGuardrails hard errors", () => {
  const snapshot = makeSnapshot();
  const trigger = snapshot.nodeById.get(1) ?? null;

  it("blocks out-of-bounds trajectories", () => {
    const outOfBounds = makeSwipe(
      { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
      { x: "screenWidth * 0.5", y: "screenHeight * 1.5" },
      280,
    );
    const report = evaluateSwipeGuardrails({
      swipeArg: outOfBounds,
      snapshot,
      triggerNode: trigger,
      rule: baseRule(),
    });
    expect(report.hardErrors.length).toBeGreaterThan(0);
    expect(report.evaluation?.inBounds).toBe(false);
  });

  it("blocks trajectories whose expressions fail to evaluate", () => {
    const broken = makeSwipe(
      { x: "min(1, 2)", y: "screenHeight * 0.5" },
      { x: "screenWidth * 0.5", y: "screenHeight * 0.2" },
      280,
    );
    const report = evaluateSwipeGuardrails({
      swipeArg: broken,
      snapshot,
      triggerNode: trigger,
      rule: baseRule(),
    });
    expect(report.hardErrors.length).toBeGreaterThan(0);
    expect(report.evaluation).toBeNull();
  });

  it("collectAppDraftSwipeHardErrors blocks invalid or out-of-bounds swipe apps and passes valid ones", () => {
    const validApp = {
      id: "com.demo",
      name: "Demo",
      groups: [
        {
          key: 0,
          name: "滑动",
          rules: [
            {
              key: 0,
              matches: ['[text="广告"][visibleToUser=true]'],
              action: "swipe",
              swipeArg: makeSwipe(
                { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
                { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
                280,
              ),
            },
          ],
        },
      ],
    };
    expect(collectAppDraftSwipeHardErrors(validApp, snapshot, trigger)).toEqual([]);

    const outOfBoundsApp = {
      ...validApp,
      groups: [
        {
          ...validApp.groups[0],
          rules: [
            {
              ...validApp.groups[0].rules[0],
              swipeArg: makeSwipe(
                { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
                { x: "screenWidth * 0.5", y: "screenHeight * 1.6" },
                280,
              ),
            },
          ],
        },
      ],
    };
    expect(
      collectAppDraftSwipeHardErrors(outOfBoundsApp, snapshot, trigger).length,
    ).toBeGreaterThan(0);

    const clickApp = {
      id: "com.demo",
      name: "Demo",
      groups: [
        { key: 0, name: "点击", rules: [{ key: 0, matches: ['[text="跳过"]'] }] },
      ],
    };
    expect(collectAppDraftSwipeHardErrors(clickApp, snapshot, trigger)).toEqual([]);
  });
});

describe("buildCoordinateEnv", () => {
  it("uses trigger node bounds and falls back to zero without a node", () => {
    const snapshot = makeSnapshot();
    const trigger = snapshot.nodeById.get(1);
    const env = buildCoordinateEnv(snapshot, trigger);
    expect(env).toMatchObject({
      left: 400,
      top: 800,
      right: 600,
      bottom: 1200,
      width: 200,
      height: 400,
      screenWidth: 1000,
      screenHeight: 2000,
    });
    const emptyEnv = buildCoordinateEnv(snapshot, null);
    expect(emptyEnv.left).toBe(0);
    expect(emptyEnv.width).toBe(0);
  });
});

function makeSnapshot(
  screenWidth = 1000,
  screenHeight = 2000,
  nodeWidth = 200,
  nodeHeight = 400,
): ParsedGkdSnapshot {
  const raw: RawGkdSnapshot = {
    id: 1,
    appId: "com.demo",
    activityId: "com.demo.MainActivity",
    screenWidth,
    screenHeight,
    isLandscape: false,
    nodes: [
      node(0, -1, attr({ name: "android.widget.FrameLayout", right: screenWidth, bottom: screenHeight, width: screenWidth, height: screenHeight, childCount: 1 })),
      node(1, 0, attr({
        name: "android.widget.TextView",
        text: "广告",
        left: 400,
        top: 800,
        right: 400 + nodeWidth,
        bottom: 800 + nodeHeight,
        width: nodeWidth,
        height: nodeHeight,
      })),
    ],
  };
  return normalizeSnapshot(raw, "blob:test", "test.zip");
}

function node(id: number, pid: number, value: SnapshotNodeAttr): SnapshotNode {
  return { id, pid, idQf: Boolean(value.id), textQf: Boolean(value.text), attr: value };
}

function attr(overrides: Partial<SnapshotNodeAttr>): SnapshotNodeAttr {
  return {
    id: null,
    vid: null,
    name: "android.view.View",
    text: null,
    desc: null,
    clickable: false,
    focusable: false,
    checkable: false,
    checked: false,
    editable: false,
    longClickable: false,
    visibleToUser: true,
    left: 0,
    top: 0,
    right: 1000,
    bottom: 2000,
    width: 1000,
    height: 2000,
    childCount: 0,
    index: 0,
    depth: 0,
    ...overrides,
  };
}
