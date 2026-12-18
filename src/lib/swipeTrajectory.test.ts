import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import { isSwipeStartInSystemEdgeZone } from "../components/ScreenshotCanvas";
import {
  applySwipeDirectionPreset,
  draftFromSwipeArg,
  isSwipeOutsideTriggerNode,
  parseSwipeDraftDuration,
  resolveSwipeAxisKeys,
  switchSwipeAnchorDraft,
  validateSwipeDraftFields,
} from "../components/SwipeTrajectoryBar";
import { formatActionLabel } from "../components/CandidateDrawer";
import {
  FailureFeedbackPanel,
  failureFeedbackResultValue,
} from "../components/FailureFeedbackPanel";
import {
  isAiCandidateImported,
  isAiCandidateSwipeTweaked,
} from "../components/AndroidAiShared";
import {
  overrideAiCandidateSwipeArg,
  type AiRuleCandidate,
} from "./aiModel";
import { normalizeSnapshot } from "./snapshotNormalize";
import {
  buildPresetSwipeDraft,
  evaluateGkdSwipeArg,
} from "./swipeExpression";
import {
  buildCoordinateEnv,
  resolveSwipeDraftToArg,
} from "./swipeGuardrails";
import {
  addAppDraftToTestSubscription,
  createEmptyTestSubscription,
  markImportedAndClearBuffer,
} from "./testSubscription";
import type {
  ParsedGkdSnapshot,
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import type {
  GkdSwipeArg,
  SelectorCandidate,
  SwipeDraftConfig,
} from "../types/ruleDraft";

describe("SwipeTrajectoryBar pure helpers", () => {
  it("applies direction presets while keeping the current anchor and duration", () => {
    const screenDraft = buildPresetSwipeDraft("up", "screen", 280);
    const leftDraft = applySwipeDirectionPreset(screenDraft, "left");
    expect(leftDraft.anchor).toBe("screen");
    expect(leftDraft.direction).toBe("left");
    expect(leftDraft.duration).toBe(280);
    expect(leftDraft.start).toEqual({
      x: "screenWidth * 0.82",
      y: "screenHeight * 0.5",
    });
    expect(leftDraft.end).toEqual({
      x: "screenWidth * 0.18",
      y: "screenHeight * 0.5",
    });

    const nodeDraft = buildPresetSwipeDraft("right", "node", 200);
    const downDraft = applySwipeDirectionPreset(nodeDraft, "down");
    expect(downDraft.anchor).toBe("node");
    expect(downDraft.direction).toBe("down");
    expect(downDraft.duration).toBe(200);
    expect(downDraft.start).toEqual({
      left: "width * 0.5",
      top: "height * 0.18",
    });
    expect(downDraft.end).toEqual({
      left: "width * 0.5",
      top: "height * 0.82",
    });
  });

  it("falls back to screen anchor when applying a direction to a custom draft", () => {
    const custom: SwipeDraftConfig = {
      anchor: "custom",
      direction: "custom",
      start: { x: "screenWidth * 0.5", top: "height * 0.5" },
      end: { x: "screenWidth * 0.5", top: "height * 0.8" },
      duration: 240,
    };
    const next = applySwipeDirectionPreset(custom, "up");
    expect(next.anchor).toBe("screen");
    expect(next.direction).toBe("up");
    expect(next.duration).toBe(240);
  });

  it("parses only positive integer durations and keeps invalid raw strings", () => {
    const draft = buildPresetSwipeDraft("up", "screen", 280);
    expect(parseSwipeDraftDuration(draft)).toBe(280);
    expect(parseSwipeDraftDuration({ ...draft, duration: " 280 " })).toBe(280);
    expect(parseSwipeDraftDuration({ ...draft, duration: "12.5" })).toBeNull();
    expect(parseSwipeDraftDuration({ ...draft, duration: "abc" })).toBeNull();
    expect(parseSwipeDraftDuration({ ...draft, duration: 0 })).toBeNull();
    expect(parseSwipeDraftDuration({ ...draft, duration: -5 })).toBeNull();
  });

  it("reports field errors without mutating invalid input", () => {
    const bad: SwipeDraftConfig = {
      anchor: "screen",
      direction: "up",
      start: { x: "screenWidth +", y: "screenHeight * 0.5" },
      end: { x: "screenWidth * 0.5" },
      duration: "abc",
    };
    const errors = validateSwipeDraftFields(bad);
    expect(errors.duration).toBeTruthy();
    expect(errors.startHorizontal).toBeTruthy();
    expect(errors.startVertical).toBeUndefined();
    expect(errors.endVertical).toBeTruthy();
    expect(bad.duration).toBe("abc");
    expect(bad.start.x).toBe("screenWidth +");

    const valid = validateSwipeDraftFields(
      buildPresetSwipeDraft("up", "screen", 280),
    );
    expect(valid).toEqual({});
  });

  it("resolves custom axis keys from filled expressions", () => {
    const custom: SwipeDraftConfig = {
      anchor: "custom",
      direction: "custom",
      start: { x: "screenWidth * 0.5", top: "height * 0.5" },
      end: { x: "screenWidth * 0.5", top: "height * 0.8" },
      duration: 240,
    };
    expect(resolveSwipeAxisKeys(custom)).toEqual({
      horizontalKey: "x",
      verticalKey: "top",
    });
    expect(resolveSwipeAxisKeys(buildPresetSwipeDraft("up", "node", 200))).toEqual({
      horizontalKey: "left",
      verticalKey: "top",
    });
  });

  it("switches anchor by pixel-equivalent ratios and falls back on broken drafts", () => {
    const snapshot = makeSnapshot();
    const trigger = snapshot.nodeById.get(1) ?? null;
    const env = buildCoordinateEnv(snapshot, trigger);
    const screenDraft: SwipeDraftConfig = {
      anchor: "screen",
      direction: "down",
      start: { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.55" },
      duration: 250,
    };

    const nodeDraft = switchSwipeAnchorDraft(
      screenDraft,
      "node",
      snapshot,
      trigger,
    );
    expect(nodeDraft.anchor).toBe("node");
    expect(nodeDraft.direction).toBe("down");
    expect(nodeDraft.duration).toBe(250);
    expect(nodeDraft.start).toEqual({
      left: "width * 0.5",
      top: "height * 0.5",
    });
    expect(nodeDraft.end).toEqual({
      left: "width * 0.5",
      top: "height * 0.75",
    });

    const back = switchSwipeAnchorDraft(nodeDraft, "screen", snapshot, trigger);
    expect(back.anchor).toBe("screen");
    const backResolved = resolveSwipeDraftToArg(back);
    expect(backResolved.ok).toBe(true);
    if (backResolved.ok) {
      const backEval = evaluateGkdSwipeArg(backResolved.swipeArg, env);
      expect(backEval.ok).toBe(true);
      if (backEval.ok) {
        expect(backEval.startX).toBeCloseTo(500, 0);
        expect(backEval.startY).toBeCloseTo(1000, 0);
        expect(backEval.endX).toBeCloseTo(500, 0);
        expect(backEval.endY).toBeCloseTo(1100, 0);
      }
    }

    const custom: SwipeDraftConfig = {
      anchor: "custom",
      direction: "custom",
      start: { x: "screenWidth * 0.5", top: "height * 0.5" },
      end: { x: "screenWidth * 0.5", top: "height * 0.75" },
      duration: 240,
    };
    const screenFromCustom = switchSwipeAnchorDraft(
      custom,
      "screen",
      snapshot,
      trigger,
    );
    expect(screenFromCustom.anchor).toBe("screen");
    expect(screenFromCustom.duration).toBe(240);
    const customResolved = resolveSwipeDraftToArg(screenFromCustom);
    expect(customResolved.ok).toBe(true);
    if (customResolved.ok) {
      const customEval = evaluateGkdSwipeArg(customResolved.swipeArg, env);
      expect(customEval.ok && customEval.startX).toBeCloseTo(500, 0);
      expect(customEval.ok && customEval.startY).toBeCloseTo(1000, 0);
      expect(customEval.ok && customEval.endY).toBeCloseTo(1100, 0);
    }

    const broken: SwipeDraftConfig = {
      anchor: "custom",
      direction: "left",
      start: { x: "bad(" },
      end: {},
      duration: 200,
    };
    const fallback = switchSwipeAnchorDraft(
      broken,
      "node",
      snapshot,
      trigger,
    );
    expect(fallback.anchor).toBe("node");
    expect(fallback.direction).toBe("left");
    expect(fallback.duration).toBe(200);
  });

  it("derives editable drafts from swipeArg and keeps press-only read-only direction", () => {
    const snapshot = makeSnapshot();
    const trigger = snapshot.nodeById.get(1) ?? null;
    const resolved = resolveSwipeDraftToArg(
      buildPresetSwipeDraft("up", "screen", 280),
    );
    expect(resolved.ok).toBe(true);
    if (resolved.ok) {
      const draft = draftFromSwipeArg(resolved.swipeArg, snapshot, trigger);
      expect(draft.anchor).toBe("screen");
      expect(draft.direction).toBe("up");
      expect(draft.duration).toBe(280);
      expect(draft.start).toEqual(resolved.swipeArg.start);
      expect(draft.end).toEqual(resolved.swipeArg.end ?? {});
    }
    const pressOnly = draftFromSwipeArg(
      {
        start: { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
        duration: 300,
      },
      snapshot,
      trigger,
    );
    expect(pressOnly.direction).toBe("custom");
    expect(pressOnly.end).toEqual({});
  });

  it("isSwipeOutsideTriggerNode detects trajectories extending outside trigger node bounds", () => {
    const snapshot = makeSnapshot();
    const trigger = snapshot.nodeById.get(1) ?? null;
    const screenUp = buildPresetSwipeDraft("up", "screen", 280);
    expect(isSwipeOutsideTriggerNode(screenUp, snapshot, trigger)).toBe(true);

    const nodeRight = buildPresetSwipeDraft("right", "node", 200);
    expect(isSwipeOutsideTriggerNode(nodeRight, snapshot, trigger)).toBe(false);
  });
});

describe("ScreenshotCanvas edge gesture zone", () => {
  it("flags left/right 10% and top/bottom 8% bands", () => {
    expect(isSwipeStartInSystemEdgeZone(50, 1000, 1000, 2000)).toBe(true);
    expect(isSwipeStartInSystemEdgeZone(100, 1000, 1000, 2000)).toBe(false);
    expect(isSwipeStartInSystemEdgeZone(950, 1000, 1000, 2000)).toBe(true);
    expect(isSwipeStartInSystemEdgeZone(100, 150, 1000, 2000)).toBe(true);
    expect(isSwipeStartInSystemEdgeZone(100, 1800, 1000, 2000)).toBe(false);
    expect(isSwipeStartInSystemEdgeZone(500, 1850, 1000, 2000)).toBe(true);
  });
});

describe("swipe labels and feedback options", () => {
  it("formats swipe actions as human summaries and other actions in Chinese", () => {
    const resolved = resolveSwipeDraftToArg(
      buildPresetSwipeDraft("up", "screen", 280),
    );
    expect(resolved.ok).toBe(true);
    if (!resolved.ok) return;
    const swipeCandidate = {
      actionPlan: {
        action: "swipe",
        swipeArg: resolved.swipeArg,
        rankAdjustment: 0,
        riskNotes: [],
        debugAdvice: [],
      },
      rule: { key: 0, matches: [], action: "swipe", swipeArg: resolved.swipeArg },
    } as unknown as SelectorCandidate;
    expect(formatActionLabel(swipeCandidate)).toBe("滑动（按屏幕·上滑，280ms）");

    const longClickCandidate = {
      actionPlan: {
        action: "longClick",
        rankAdjustment: 0,
        riskNotes: [],
        debugAdvice: [],
      },
      rule: { key: 0, matches: [], action: "longClick" },
    } as unknown as SelectorCandidate;
    expect(formatActionLabel(longClickCandidate)).toBe("长按");

    const missingSwipeCandidate = {
      actionPlan: {
        action: "swipe",
        rankAdjustment: 0,
        riskNotes: [],
        debugAdvice: [],
      },
      rule: { key: 0, matches: [], action: "swipe" },
    } as unknown as SelectorCandidate;
    expect(formatActionLabel(missingSwipeCandidate)).toBe("滑动（缺少轨迹）");
  });

  it("shows swipe feedback options and the trajectory hint when isSwipeRule is set", () => {
    expect(failureFeedbackResultValue("swipe-no-effect")).toBe(
      "swipe-no-effect",
    );
    expect(failureFeedbackResultValue("unknown-value")).toBe("other");

    const swipeHtml = renderToStaticMarkup(
      createElement(FailureFeedbackPanel, {
        feedback: { result: "not-triggered", note: "" },
        isSwipeRule: true,
      }),
    );
    expect(swipeHtml).toContain("触发了但没滑走");
    expect(swipeHtml).toContain("滑动方向反了或位置偏了");
    expect(swipeHtml).toContain("轨迹提示");

    const clickHtml = renderToStaticMarkup(
      createElement(FailureFeedbackPanel, {
        feedback: { result: "not-triggered", note: "" },
      }),
    );
    expect(clickHtml).not.toContain("轨迹提示");
  });
});

describe("AI swipe candidate state helpers", () => {
  it("detects manual swipe tweaks against originalSwipeArg with normalized comparison", () => {
    const original: GkdSwipeArg = {
      start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
      duration: 280,
    };
    const candidate = makeAiSwipeCandidate(original);
    expect(isAiCandidateSwipeTweaked(candidate)).toBe(false);

    const tweaked = overrideAiCandidateSwipeArg(candidate, {
      ...original,
      duration: 320,
    });
    expect(isAiCandidateSwipeTweaked(tweaked)).toBe(true);

    const normalizedSame = overrideAiCandidateSwipeArg(tweaked, {
      duration: 280,
      start: { y: "screenHeight * 0.72", x: "screenWidth * 0.5" },
      end: { y: "screenHeight * 0.28", x: "screenWidth * 0.5" },
    });
    expect(isAiCandidateSwipeTweaked(normalizedSame)).toBe(false);
  });

  it("distinguishes imported action and swipe trajectory when checking duplicates", () => {
    const original: GkdSwipeArg = {
      start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
      duration: 280,
    };
    const candidate = makeAiSwipeCandidate(original);
    const draft = addAppDraftToTestSubscription(
      createEmptyTestSubscription(),
      candidate.app,
    );
    const imported = markImportedAndClearBuffer(draft, 1);
    expect(isAiCandidateImported(imported, candidate)).toBe(true);

    const differentTrajectory = makeAiSwipeCandidate({
      ...original,
      duration: 300,
    });
    expect(isAiCandidateImported(imported, differentTrajectory)).toBe(false);

    const clickCandidate = makeAiSwipeCandidate(original, "click");
    expect(isAiCandidateImported(imported, clickCandidate)).toBe(false);
  });
});

function makeAiSwipeCandidate(
  swipeArg: GkdSwipeArg,
  action: "swipe" | "click" = "swipe",
): AiRuleCandidate {
  const rule =
    action === "swipe"
      ? {
          key: 0,
          matches: ['[text="广告"][visibleToUser=true]'],
          action: "swipe" as const,
          swipeArg,
        }
      : {
          key: 0,
          matches: ['[text="广告"][visibleToUser=true]'],
          action: "click" as const,
        };
  return {
    id: `candidate-${action}`,
    title: "滑动候选",
    summary: "",
    risk: "",
    app: {
      id: "com.demo",
      name: "Demo",
      groups: [
        {
          key: 0,
          name: "测试",
          rules: [rule],
        },
      ],
    },
  };
}

function makeSnapshot(): ParsedGkdSnapshot {
  const raw: RawGkdSnapshot = {
    id: 1,
    appId: "com.demo",
    activityId: "com.demo.MainActivity",
    screenWidth: 1000,
    screenHeight: 2000,
    isLandscape: false,
    nodes: [
      makeNode(0, -1, {
        name: "android.widget.FrameLayout",
        right: 1000,
        bottom: 2000,
        width: 1000,
        height: 2000,
        childCount: 1,
      }),
      makeNode(1, 0, {
        name: "android.widget.TextView",
        text: "广告",
        left: 400,
        top: 800,
        right: 600,
        bottom: 1200,
        width: 200,
        height: 400,
      }),
    ],
  };
  return normalizeSnapshot(raw, "blob:test", "swipe-trajectory.zip");
}

function makeNode(
  id: number,
  pid: number,
  overrides: Partial<SnapshotNodeAttr>,
): SnapshotNode {
  return {
    id,
    pid,
    idQf: Boolean(overrides.id),
    textQf: Boolean(overrides.text),
    attr: makeAttr(overrides),
  };
}

function makeAttr(overrides: Partial<SnapshotNodeAttr>): SnapshotNodeAttr {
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
    depth: 1,
    ...overrides,
  };
}
