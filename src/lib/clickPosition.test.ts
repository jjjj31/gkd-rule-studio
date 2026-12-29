import { describe, expect, it } from "vitest";
import {
  collectAppDraftPositionHardErrors,
  detectPositionAnchor,
  evaluatePositionGuardrails,
  formatPositionRatio,
  formatPositionSummary,
  isClickPointInSystemEdgeZone,
  pixelToAdaptivePosition,
  reanchorPositionDraft,
  resolvePositionDraft,
  switchPositionDraftAnchor,
} from "./clickPosition";
import { normalizeSnapshot } from "./snapshotNormalize";
import { evaluateGkdPosition } from "./swipeExpression";
import type { GkdCoordinateEnv } from "./swipeExpression";
import type {
  ParsedGkdSnapshot,
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import type {
  AppRuleDraft,
  ClickPositionDraftConfig,
  RuleDraft,
} from "../types/ruleDraft";

function makeEnv(overrides: Partial<GkdCoordinateEnv> = {}): GkdCoordinateEnv {
  return {
    left: 140,
    top: 660,
    right: 940,
    bottom: 1640,
    width: 800,
    height: 980,
    screenWidth: 1080,
    screenHeight: 2400,
    random: 0.5,
    ...overrides,
  };
}

describe("formatPositionRatio", () => {
  it("formats up to 4 decimal places stripping trailing zeros and normalizing -0", () => {
    expect(formatPositionRatio(0)).toBe("0");
    expect(formatPositionRatio(-0)).toBe("0");
    expect(formatPositionRatio(-0.00001)).toBe("0");
    expect(formatPositionRatio(0.5)).toBe("0.5");
    expect(formatPositionRatio(1)).toBe("1");
    expect(formatPositionRatio(10)).toBe("10");
    expect(formatPositionRatio(0.1352)).toBe("0.1352");
    expect(formatPositionRatio(0.13524)).toBe("0.1352");
    expect(formatPositionRatio(0.13526)).toBe("0.1353");
    expect(formatPositionRatio(-0.0557)).toBe("-0.0557");
    // Does not snap values near 0.5 to 0.5
    expect(formatPositionRatio(0.4992)).toBe("0.4992");
    expect(formatPositionRatio(0.5008)).toBe("0.5008");
  });
});

describe("pixelToAdaptivePosition (ADR-0007)", () => {
  it("generates nearest-edge negative outside offset for Issue #17 Kuaishou modal card", () => {
    // Modal card: [140, 660, 940, 1640], w=800, h=980 on 1080x2400 (h/w=1.225 < 1.4, h < 0.65*2400)
    // Close button outside top-right at (985, 604):
    // hDist = 940 - 985 = -45 -> -45 / 800 = -0.05625 -> -0.0563
    // vDist = 604 - 660 = -56 -> -56 / 980 = -0.0571428... -> -0.0571
    const result = pixelToAdaptivePosition({ x: 985, y: 604 }, undefined, makeEnv());
    expect(result).toEqual({
      ok: true,
      anchor: "node",
      position: {
        right: "-width * 0.0563",
        top: "-height * 0.0571",
      },
    });
  });

  it("uses width * k on vertical axis for fullscreen stretch containers near top or bottom edge", () => {
    const fullscreenEnv = makeEnv({
      left: 0,
      top: 0,
      right: 1080,
      bottom: 2400,
      width: 1080,
      height: 2400,
    });
    // Top-right splash skip at (972, 162): right=108/1080=0.1, top=162/1080=0.15 (vDist=162 <= 0.35*2400=840)
    expect(pixelToAdaptivePosition({ x: 972, y: 162 }, "node", fullscreenEnv)).toEqual({
      ok: true,
      anchor: "node",
      position: {
        right: "width * 0.1",
        top: "width * 0.15",
      },
    });

    // Bottom-center close at (540, 2130): px === cx -> left=540/1080=0.5, bottom=(2400-2130)/1080=0.25
    expect(pixelToAdaptivePosition({ x: 540, y: 2130 }, "node", fullscreenEnv)).toEqual({
      ok: true,
      anchor: "node",
      position: {
        left: "width * 0.5",
        bottom: "width * 0.25",
      },
    });
  });

  it("uses height * k in vertical middle band of a fullscreen container", () => {
    const fullscreenEnv = makeEnv({
      left: 0,
      top: 0,
      right: 1080,
      bottom: 2400,
      width: 1080,
      height: 2400,
    });
    // Mid-section at (540, 1080): vDist = 1080 > 0.35 * 2400 = 840 -> height * (1080/2400) = height * 0.45
    expect(pixelToAdaptivePosition({ x: 540, y: 1080 }, "node", fullscreenEnv)).toEqual({
      ok: true,
      anchor: "node",
      position: {
        left: "width * 0.5",
        top: "height * 0.45",
      },
    });
  });

  it("uses width * k when h/w >= 1.4 even if h < 0.65 * screenHeight, including negative outside vDist", () => {
    // Tall card w=400, h=600 -> h/w = 1.5 >= 1.4; click above top edge at y=260 -> vDist = -40 <= 210
    const tallCardEnv = makeEnv({
      left: 340,
      top: 300,
      right: 740,
      bottom: 900,
      width: 400,
      height: 600,
    });
    expect(pixelToAdaptivePosition({ x: 300, y: 260 }, "node", tallCardEnv)).toEqual({
      ok: true,
      anchor: "node",
      position: {
        left: "-width * 0.1",
        top: "-width * 0.1",
      },
    });
  });

  it("picks left/top on exact center and does not snap near-center points", () => {
    const env = makeEnv({
      left: 100,
      top: 200,
      right: 500,
      bottom: 600,
      width: 400,
      height: 400,
    });
    expect(pixelToAdaptivePosition({ x: 300, y: 400 }, "node", env)).toEqual({
      ok: true,
      anchor: "node",
      position: {
        left: "width * 0.5",
        top: "height * 0.5",
      },
    });
    // 1px off center: left=(299-100)/400 = 0.4975, bottom=(600-401)/400 = 0.4975
    expect(pixelToAdaptivePosition({ x: 299, y: 401 }, "node", env)).toEqual({
      ok: true,
      anchor: "node",
      position: {
        left: "width * 0.4975",
        bottom: "height * 0.4975",
      },
    });
  });

  it("generates screenWidth/screenHeight proportional expressions in screen mode", () => {
    // 970 / 1080 = 0.898148... -> 0.8981, 658 / 2400 = 0.274166... -> 0.2742
    expect(pixelToAdaptivePosition({ x: 970, y: 658 }, "screen", makeEnv())).toEqual({
      ok: true,
      anchor: "screen",
      position: {
        x: "screenWidth * 0.8981",
        y: "screenHeight * 0.2742",
      },
    });
  });

  it("blocks zero-width or zero-height anchor nodes with field-level errors", () => {
    const zeroWidth = pixelToAdaptivePosition(
      { x: 100, y: 200 },
      "node",
      makeEnv({ width: 0, right: 140 }),
    );
    expect(zeroWidth.ok).toBe(false);
    if (!zeroWidth.ok) {
      expect(zeroWidth.errors.left).toBeTruthy();
      expect(zeroWidth.errors.top).toBeUndefined();
    }

    const zeroBoth = pixelToAdaptivePosition(
      { x: 100, y: 200 },
      "node",
      makeEnv({ width: 0, height: 0, right: 140, bottom: 660 }),
    );
    expect(zeroBoth.ok).toBe(false);
    if (!zeroBoth.ok) {
      expect(zeroBoth.errors.left).toBeTruthy();
      expect(zeroBoth.errors.top).toBeTruthy();
    }
  });
});

describe("detectPositionAnchor", () => {
  it("classifies node axes (left/right/top/bottom) without cross-screen variables or complex arithmetic as node", () => {
    expect(detectPositionAnchor({ right: "-width * 0.0557", top: "-height * 0.0569" })).toBe("node");
    expect(detectPositionAnchor({ right: "width * 0.1", top: "width * 0.15" })).toBe("node");
    expect(detectPositionAnchor({ left: "width / 2", bottom: "height * 0.2" })).toBe("node");
    expect(detectPositionAnchor({ left: "width * 1.0557", top: "height * -0.0569" })).toBe("node");
    expect(detectPositionAnchor({ left: 20, top: 30 })).toBe("node");
  });

  it("classifies pure x/y with screenWidth/screenHeight or numbers as screen", () => {
    expect(detectPositionAnchor({ x: "screenWidth * 0.8981", y: "screenHeight * 0.2742" })).toBe("screen");
    expect(detectPositionAnchor({ x: "screenWidth / 2", y: "screenHeight / 2" })).toBe("screen");
    expect(detectPositionAnchor({ x: 540, y: 960 })).toBe("screen");
  });

  it("classifies cross-axis, cross-screen variables, random, complex arithmetic, or redundant keys as custom", () => {
    expect(detectPositionAnchor({ x: "screenWidth * 0.9", top: "height * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ left: "screenWidth * 0.5", top: "height * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ x: "width * 0.5", y: "screenHeight * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ left: "width * 0.5 + 12", top: "height * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ x: "screenWidth - 48", y: "120" })).toBe("custom");
    expect(detectPositionAnchor({ left: "width * 0.5 + random * 4", top: "height * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ left: "100 / width", top: "height * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ left: "width * 0.5", x: "500", top: "height * 0.5" })).toBe("custom");
    expect(detectPositionAnchor({ left: "width * 0.5" })).toBe("custom");
  });
});

describe("switchPositionDraftAnchor & reanchorPositionDraft", () => {
  it("locks current visual pixel when switching node <-> screen", () => {
    const env = makeEnv();
    const nodeDraft: ClickPositionDraftConfig = {
      enabled: true,
      anchor: "node",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    };
    const toScreen = switchPositionDraftAnchor(nodeDraft, "screen", env);
    expect(toScreen.ok).toBe(true);
    if (!toScreen.ok) return;
    expect(toScreen.draft.anchor).toBe("screen");
    // Evaluated pixel: x = 940 - (-800 * 0.0563) = 985.04, y = 660 + (-980 * 0.0571) = 604.042
    // Screen ratios: 985.04 / 1080 = 0.91207 -> 0.9121; 604.042 / 2400 = 0.25168 -> 0.2517
    expect(toScreen.draft.position).toEqual({
      x: "screenWidth * 0.9121",
      y: "screenHeight * 0.2517",
    });

    const backToNode = switchPositionDraftAnchor(toScreen.draft, "node", env);
    expect(backToNode.ok).toBe(true);
    if (!backToNode.ok) return;
    expect(backToNode.draft.anchor).toBe("node");
    const evalOrig = evaluateGkdPosition(nodeDraft.position, env);
    const evalBack = evaluateGkdPosition(backToNode.draft.position, env);
    expect(evalOrig.ok && evalBack.ok).toBe(true);
    if (evalOrig.ok && evalBack.ok) {
      expect(Math.abs(evalBack.x - evalOrig.x)).toBeLessThan(0.2);
      expect(Math.abs(evalBack.y - evalOrig.y)).toBeLessThan(0.2);
    }
  });

  it("locks visual pixel when re-anchoring from fullscreen container to modal card", () => {
    const fullscreenEnv = makeEnv({
      left: 0,
      top: 0,
      right: 1080,
      bottom: 2400,
      width: 1080,
      height: 2400,
    });
    const cardEnv = makeEnv(); // [140, 660, 940, 1640], w=800, h=980
    // Start with point (985, 604) on fullscreen container:
    // right = 95/1080 = 0.088, top = 604/1080 = 0.5593 (vDist=604 <= 840 -> width)
    const oldDraft: ClickPositionDraftConfig = {
      enabled: true,
      anchor: "node",
      position: { right: "width * 0.088", top: "width * 0.5593" },
    };
    const reanchored = reanchorPositionDraft(oldDraft, fullscreenEnv, cardEnv);
    expect(reanchored.ok).toBe(true);
    if (!reanchored.ok) return;
    expect(reanchored.draft.anchor).toBe("node");
    // Eval on oldEnv: x = 1080 - 1080*0.088 = 984.96, y = 1080*0.5593 = 604.044
    // On cardEnv: right = (940 - 984.96)/800 = -0.0562, top = (604.044 - 660)/980 = -0.0570979... -> -0.0571
    expect(reanchored.draft.position).toEqual({
      right: "-width * 0.0562",
      top: "-height * 0.0571",
    });
  });

  it("evaluates random deterministically with 0.5 and falls back to fallbackPixel when expression fails", () => {
    const env = makeEnv({ random: undefined });
    const randomDraft: ClickPositionDraftConfig = {
      enabled: true,
      anchor: "custom",
      position: { left: "width * 0.5 + random * 100", top: "height * 0.5" },
    };
    // With random=0.5: x = 140 + 400 + 50 = 590, y = 660 + 490 = 1150
    const switched = switchPositionDraftAnchor(randomDraft, "screen", env);
    expect(switched.ok).toBe(true);
    if (switched.ok) {
      expect(switched.pixel).toEqual({ x: 590, y: 1150 });
      expect(switched.draft.position).toEqual({
        x: "screenWidth * 0.5463",
        y: "screenHeight * 0.4792",
      });
    }

    const brokenDraft: ClickPositionDraftConfig = {
      enabled: true,
      anchor: "custom",
      position: { left: "min(1, 2)", top: "height * 0.5" },
    };
    const withFallback = switchPositionDraftAnchor(brokenDraft, "screen", env, { x: 540, y: 1200 });
    expect(withFallback.ok).toBe(true);
    if (withFallback.ok) {
      expect(withFallback.draft.position).toEqual({
        x: "screenWidth * 0.5",
        y: "screenHeight * 0.5",
      });
    }

    const withoutFallback = switchPositionDraftAnchor(brokenDraft, "screen", env);
    expect(withoutFallback.ok).toBe(false);
  });

  it("preserves original draft and returns field errors when re-anchoring to zero-size node", () => {
    const oldEnv = makeEnv();
    const zeroEnv = makeEnv({ width: 0, right: 140 });
    const oldDraft: ClickPositionDraftConfig = {
      enabled: true,
      anchor: "node",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    };
    const result = reanchorPositionDraft(oldDraft, oldEnv, zeroEnv);
    expect(result.ok).toBe(false);
    expect(result.draft).toEqual(oldDraft);
    if (!result.ok) {
      expect(result.errors.left).toBeTruthy();
    }
  });
});

describe("resolvePositionDraft", () => {
  it("strips undefined/null keys and returns a clean GkdPosition", () => {
    const result = resolvePositionDraft({
      enabled: true,
      anchor: "node",
      position: {
        right: "-width * 0.0557",
        top: "-height * 0.0569",
        left: undefined,
        x: null as unknown as string,
      },
    });
    expect(result).toEqual({
      ok: true,
      position: {
        right: "-width * 0.0557",
        top: "-height * 0.0569",
      },
    });
    if (result.ok) {
      expect("left" in result.position).toBe(false);
      expect("x" in result.position).toBe(false);
    }
  });

  it("reports per-field errors for missing axes, empty strings, and invalid v1.13+ expressions", () => {
    expect(resolvePositionDraft(undefined).ok).toBe(false);

    const missingVertical = resolvePositionDraft({
      enabled: true,
      anchor: "node",
      position: { left: "width * 0.5" },
    });
    expect(missingVertical.ok).toBe(false);
    if (!missingVertical.ok) {
      expect(missingVertical.errors.y).toBeTruthy();
      expect(missingVertical.errors.x).toBeUndefined();
    }

    const badExpr = resolvePositionDraft({
      enabled: true,
      anchor: "custom",
      position: { left: "width ^ 2", top: "   ", right: "min(1,2)" },
    });
    expect(badExpr.ok).toBe(false);
    if (!badExpr.ok) {
      expect(badExpr.errors.left).toBeTruthy();
      expect(badExpr.errors.top).toBeTruthy();
      expect(badExpr.errors.right).toBeTruthy();
      expect(badExpr.errors.x).toBeUndefined();
      expect(badExpr.errors.y).toBeUndefined();
    }
  });
});

function makeAttr(overrides: Partial<SnapshotNodeAttr>): SnapshotNodeAttr {
  return {
    id: null,
    vid: null,
    name: "android.view.ViewGroup",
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
    right: 1080,
    bottom: 2400,
    width: 1080,
    height: 2400,
    childCount: 0,
    index: 0,
    depth: 0,
    ...overrides,
  };
}

function makeNode(id: number, pid: number, attrOverrides: Partial<SnapshotNodeAttr>): SnapshotNode {
  const attr = makeAttr(attrOverrides);
  return {
    id,
    pid,
    idQf: Boolean(attr.id),
    textQf: Boolean(attr.text),
    attr,
  };
}

function makeModalSnapshot(): ParsedGkdSnapshot {
  const raw: RawGkdSnapshot = {
    id: 801,
    appId: "com.demo.modal",
    activityId: "com.demo.modal.TaskCenterActivity",
    screenWidth: 1080,
    screenHeight: 2400,
    isLandscape: false,
    nodes: [
      makeNode(0, -1, {
        name: "android.widget.FrameLayout",
        left: 0,
        top: 0,
        right: 1080,
        bottom: 2400,
        width: 1080,
        height: 2400,
        childCount: 1,
        depth: 0,
      }),
      // Bare fullscreen container (id=1)
      makeNode(1, 0, {
        name: "android.view.ViewGroup",
        left: 0,
        top: 0,
        right: 1080,
        bottom: 2400,
        width: 1080,
        height: 2400,
        childCount: 2,
        depth: 1,
      }),
      // Modal card (id=2): [140, 660, 940, 1640], w=800, h=980
      makeNode(2, 1, {
        name: "android.view.ViewGroup",
        left: 140,
        top: 660,
        right: 940,
        bottom: 1640,
        width: 800,
        height: 980,
        childCount: 2,
        depth: 2,
      }),
      // Stable title text inside modal card (id=3)
      makeNode(3, 2, {
        name: "android.widget.TextView",
        text: "限时邀1位好友立得",
        left: 240,
        top: 760,
        right: 840,
        bottom: 840,
        width: 600,
        height: 80,
        depth: 3,
      }),
      // Dangerous CTA button inside modal card (id=4)
      makeNode(4, 2, {
        name: "android.widget.TextView",
        text: "立即下载",
        clickable: true,
        left: 240,
        top: 1380,
        right: 840,
        bottom: 1520,
        width: 600,
        height: 140,
        depth: 3,
        index: 1,
      }),
      // Small text node for extreme extrapolation test (id=5)
      makeNode(5, 1, {
        name: "android.widget.TextView",
        text: "广告",
        left: 120,
        top: 1800,
        right: 220,
        bottom: 1850,
        width: 100,
        height: 50,
        depth: 2,
        index: 1,
      }),
    ],
  };
  return normalizeSnapshot(raw, "blob:test-modal", "modal.zip");
}

function cleanPositionRule(overrides: Partial<RuleDraft> = {}): Partial<RuleDraft> {
  return {
    action: "clickCenter",
    matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
    activityIds: "com.demo.modal.TaskCenterActivity",
    actionCd: 1200,
    ...overrides,
  };
}

describe("isClickPointInSystemEdgeZone", () => {
  it("uses 6% horizontal and 5% vertical thresholds", () => {
    // 1080 * 0.06 = 64.8, 2400 * 0.05 = 120
    expect(isClickPointInSystemEdgeZone(64, 500, 1080, 2400)).toBe(true);
    expect(isClickPointInSystemEdgeZone(65, 500, 1080, 2400)).toBe(false);
    expect(isClickPointInSystemEdgeZone(1016, 500, 1080, 2400)).toBe(true);
    expect(isClickPointInSystemEdgeZone(1015, 500, 1080, 2400)).toBe(false);
    expect(isClickPointInSystemEdgeZone(540, 119, 1080, 2400)).toBe(true);
    expect(isClickPointInSystemEdgeZone(540, 120, 1080, 2400)).toBe(false);
    expect(isClickPointInSystemEdgeZone(540, 2281, 1080, 2400)).toBe(true);
    expect(isClickPointInSystemEdgeZone(540, 2280, 1080, 2400)).toBe(false);
  });
});

describe("evaluatePositionGuardrails", () => {
  const snapshot = makeModalSnapshot();
  const fullscreenNode = snapshot.nodeById.get(1)!;
  const cardNode = snapshot.nodeById.get(2)!;
  const smallTextNode = snapshot.nodeById.get(5)!;

  it("passes cleanly for a valid outside-node modal card micro-offset without false errors", () => {
    const report = evaluatePositionGuardrails({
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule(),
    });
    expect(report.anchor).toBe("node");
    expect(report.hardErrors).toEqual([]);
    expect(report.softWarnings).toEqual([]);
    expect(report.evaluation?.inBounds).toBe(true);
    expect(Math.round(report.evaluation!.x)).toBe(985);
    expect(Math.round(report.evaluation!.y)).toBe(604);
  });

  it("reports hard errors for evaluation failure, out-of-screen bounds, action conflict, and swipeArg conflict", () => {
    const offScreen = evaluatePositionGuardrails({
      position: { right: "-width * 0.5", top: "-height * 0.05" },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule(),
    });
    // x = 940 + 400 = 1340 > 1080 -> out of screen bounds
    expect(offScreen.evaluation?.inBounds).toBe(false);
    expect(offScreen.hardErrors.some((msg) => msg.includes("越界"))).toBe(true);

    const divZero = evaluatePositionGuardrails({
      position: { left: "100 / (width - width)", top: "height * 0.5" },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule(),
    });
    expect(divZero.evaluation).toBeNull();
    expect(divZero.hardErrors.some((msg) => msg.includes("除数"))).toBe(true);

    const actionConflict = evaluatePositionGuardrails({
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule({ action: "click" }),
    });
    expect(actionConflict.hardErrors.some((msg) => msg.includes("click"))).toBe(true);

    const swipeConflict = evaluatePositionGuardrails({
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule({
        swipeArg: {
          start: { x: "screenWidth * 0.5", y: "screenHeight * 0.7" },
          end: { x: "screenWidth * 0.5", y: "screenHeight * 0.3" },
          duration: 280,
        },
      }),
    });
    expect(swipeConflict.hardErrors.some((msg) => msg.includes("swipeArg"))).toBe(true);
  });

  it("produces all 7 spec soft warning categories with stable codes and penalties", () => {
    // 1. Bare fullscreen anchor + 3. fullscreen centered-modal drift
    const bareFullscreen = evaluatePositionGuardrails({
      position: { right: "width * 0.088", top: "width * 0.5593" },
      snapshot,
      anchorNode: fullscreenNode,
      rule: cleanPositionRule({
        matches: ["android.view.ViewGroup[visibleToUser=true]"],
      }),
    });
    const bareCodes = bareFullscreen.softWarnings.map((w) => w.code);
    expect(bareCodes).toContain("bare-fullscreen-anchor");
    expect(bareCodes).toContain("fullscreen-or-screen-ratio-drift");

    // 2. Extreme node extrapolation |k| > 1.5
    const extreme = evaluatePositionGuardrails({
      position: { left: "width * 7.45", top: "height * 0.5" },
      snapshot,
      anchorNode: smallTextNode,
      rule: cleanPositionRule({ matches: ['[text="广告"][visibleToUser=true]'] }),
    });
    expect(extreme.softWarnings.map((w) => w.code)).toContain("extreme-node-extrapolation");

    // 3b & 4. Screen ratio drift + hardcoded screen pixels
    const screenHardcoded = evaluatePositionGuardrails({
      position: { x: 960, y: 604 },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule(),
    });
    const screenCodes = screenHardcoded.softWarnings.map((w) => w.code);
    expect(screenCodes).toContain("fullscreen-or-screen-ratio-drift");
    expect(screenCodes).toContain("hardcoded-pixel-coords");

    // 5. Missing scope, missing visibleToUser, low actionCd without actionMaximum
    const missingGuards = evaluatePositionGuardrails({
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      snapshot,
      anchorNode: cardNode,
      rule: {
        action: "clickCenter",
        matches: ['@ViewGroup > [text="限时邀1位好友立得"]'],
        actionCd: 400,
      },
    });
    const guardCodes = missingGuards.softWarnings.map((w) => w.code);
    expect(guardCodes).toContain("missing-scope");
    expect(guardCodes).toContain("missing-visible-to-user");
    expect(guardCodes).toContain("low-action-cd");

    // 6. Edge gesture zone (left 6% / top 5%)
    const edgePoint = evaluatePositionGuardrails({
      position: { right: "width * 0.03", top: "width * 0.15" },
      snapshot,
      anchorNode: fullscreenNode,
      rule: cleanPositionRule({
        matches: ['@ViewGroup[visibleToUser=true] >n [text="限时邀1位好友立得"]'],
      }),
    });
    // x = 1080 - 32.4 = 1047.6 > 1080 * 0.94 = 1015.2 -> edge-gesture-zone
    // y = 162 -> 162/2400 = 0.0675 <= 0.18 and uses width -> no drift, no bare warning!
    expect(edgePoint.softWarnings.map((w) => w.code)).toEqual(["edge-gesture-zone"]);

    // 7. Dangerous CTA hit at evaluated point (lands on id=4 "立即下载" at [240..840, 1380..1520])
    const hitCta = evaluatePositionGuardrails({
      position: { left: "width * 0.5", bottom: "height * 0.1939" },
      snapshot,
      anchorNode: cardNode,
      rule: cleanPositionRule(),
    });
    // x = 140 + 400 = 540, y = 1640 - 190 = 1450 -> picks node id=4 ("立即下载")
    expect(hitCta.evaluatedTargetNodeId).toBe(4);
    expect(hitCta.softWarnings.map((w) => w.code)).toContain("dangerous-cta-at-point");
  });
});

describe("formatPositionSummary", () => {
  const snapshot = makeModalSnapshot();
  const cardNode = snapshot.nodeById.get(2)!;

  it("formats node outside/inside, screen, and custom expressions cleanly", () => {
    expect(
      formatPositionSummary(
        { right: "-width * 0.0557", top: "-height * 0.0569" },
        snapshot,
        cardNode,
      ),
    ).toBe("按节点 · 右外 5.6%, 上外 5.7%");

    expect(
      formatPositionSummary(
        { left: "width * 1.0557", top: "height * -0.0569" },
        snapshot,
        cardNode,
      ),
    ).toBe("按节点 · 右外 5.6%, 上外 5.7%");

    expect(
      formatPositionSummary(
        { right: "width * 0.1", top: "width * 0.15" },
        snapshot,
        snapshot.nodeById.get(1)!,
      ),
    ).toBe("按节点 · 右 10%, 上 15%");

    expect(
      formatPositionSummary(
        { x: "screenWidth * 0.8981", y: "screenHeight * 0.2742" },
        snapshot,
      ),
    ).toBe("按屏幕 · 89.8%, 27.4%");

    expect(
      formatPositionSummary({ x: "screenWidth * 0.9", top: "height * 0.5" }, snapshot, cardNode),
    ).toBe("自定义表达式");

    expect(
      formatPositionSummary({ left: "width * 0.5 + 12", top: "height * 0.5" }, snapshot, cardNode),
    ).toBe("自定义表达式");

    // 传入真实 anchorNode 但 snapshot=null 时，按 anchorNode 真实宽高（800×980）算比例而非 1000×1000
    expect(
      formatPositionSummary({ left: 400, top: 490 }, null, cardNode),
    ).toBe("按节点 · 左 50%, 上 50%");
    expect(
      formatPositionSummary({ right: "-width * 0.0563", top: "-height * 0.0571" }, null, cardNode),
    ).toBe("按节点 · 右外 5.6%, 上外 5.7%");
  });
});

describe("collectAppDraftPositionHardErrors", () => {
  const snapshot = makeModalSnapshot();
  const cardNode = snapshot.nodeById.get(2)!;

  it("blocks explicit position: null on rule or group instead of skipping validation", () => {
    const ruleNullPos = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [
        {
          key: 0,
          name: "规则级 null position",
          rules: [
            {
              key: 0,
              matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
              action: "clickCenter",
              position: null,
            },
          ],
        },
      ],
    } as unknown as AppRuleDraft;
    const ruleNullErrors = collectAppDraftPositionHardErrors(ruleNullPos, snapshot, cardNode);
    expect(ruleNullErrors.length).toBeGreaterThan(0);
    expect(ruleNullErrors.some((e) => e.includes("position") && e.includes("null"))).toBe(true);

    const groupNullPos = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [
        {
          key: 0,
          name: "组级 null position",
          position: null,
          rules: [
            {
              key: 0,
              matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
            },
          ],
        },
      ],
    } as unknown as AppRuleDraft;
    const groupNullErrors = collectAppDraftPositionHardErrors(groupNullPos, snapshot, cardNode);
    expect(groupNullErrors.length).toBeGreaterThan(0);
    expect(groupNullErrors.some((e) => e.includes("position") && e.includes("null"))).toBe(true);
  });

  it("passes valid outside-node click-position drafts and ordinary non-position drafts", () => {
    const validApp: AppRuleDraft = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [
        {
          key: 0,
          name: "任务弹窗关闭",
          activityIds: "com.demo.modal.TaskCenterActivity",
          rules: [
            {
              key: 0,
              matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
              action: "clickCenter",
              position: { right: "-width * 0.0563", top: "-height * 0.0571" },
            },
          ],
        },
      ],
    };
    expect(collectAppDraftPositionHardErrors(validApp, snapshot, cardNode)).toEqual([]);

    const plainClickApp: AppRuleDraft = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [{ key: 0, name: "普通点击", rules: [{ key: 0, matches: ['[text="跳过"]'] }] }],
    };
    expect(collectAppDraftPositionHardErrors(plainClickApp, snapshot, cardNode)).toEqual([]);
  });

  it("blocks group-level position, incompatible action, div-by-zero, and screen out-of-bounds", () => {
    const groupLevelPos: AppRuleDraft = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [
        {
          key: 0,
          name: "错误组级偏移",
          position: { right: "-width * 0.0563", top: "-height * 0.0571" },
          rules: [{ key: 0, matches: ['[text="限时邀1位好友立得"]'] }],
        },
      ],
    };
    expect(
      collectAppDraftPositionHardErrors(groupLevelPos, snapshot, cardNode).some((e) =>
        e.includes("app.groups[0].position"),
      ),
    ).toBe(true);

    const outOfBoundsApp: AppRuleDraft = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [
        {
          key: 0,
          name: "越界偏移",
          rules: [
            {
              key: 0,
              matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
              action: "clickCenter",
              position: { right: "-width * 0.5", top: "-height * 0.0571" },
            },
          ],
        },
      ],
    };
    expect(
      collectAppDraftPositionHardErrors(outOfBoundsApp, snapshot, cardNode).some((e) =>
        e.includes("越界"),
      ),
    ).toBe(true);

    const divZeroApp: AppRuleDraft = {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [
        {
          key: 0,
          name: "除零偏移",
          rules: [
            {
              key: 0,
              matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
              action: "clickCenter",
              position: { left: "100 / (width - width)", top: "height * 0.5" },
            },
          ],
        },
      ],
    };
    expect(
      collectAppDraftPositionHardErrors(divZeroApp, snapshot, cardNode).some((e) =>
        e.includes("除数"),
      ),
    ).toBe(true);
  });
});
