import { describe, expect, it } from "vitest";
import {
  ALLOWED_GKD_EXPRESSION_VARS,
  buildPresetSwipeDraft,
  detectSwipeAnchor,
  evaluateGkdCoordinateExpression,
  evaluateGkdPosition,
  evaluateGkdSwipeArg,
  formatRatioNumber,
  normalizeSwipeArgForCompare,
  pixelsToSwipeArg,
  validateGkdCoordinateExpression,
  type GkdCoordinateEnv,
} from "./swipeExpression";
import type { GkdPosition, GkdSwipeArg } from "../types/ruleDraft";

const env: GkdCoordinateEnv = {
  left: 10,
  top: 20,
  right: 110,
  bottom: 220,
  width: 100,
  height: 200,
  screenWidth: 1080,
  screenHeight: 1920,
};

function evalValue(raw: string | number, extra: Partial<GkdCoordinateEnv> = {}): number {
  const result = evaluateGkdCoordinateExpression(raw, { ...env, ...extra });
  if (!result.ok) {
    throw new Error(`期望求值成功，实际失败：${result.code} ${result.error}`);
  }
  return result.value;
}

describe("swipeExpression validate", () => {
  it("accepts all nine whitelisted variables", () => {
    expect(ALLOWED_GKD_EXPRESSION_VARS).toHaveLength(9);
    const values: Record<string, number> = {
      left: env.left,
      top: env.top,
      right: env.right,
      bottom: env.bottom,
      width: env.width,
      height: env.height,
      screenWidth: env.screenWidth,
      screenHeight: env.screenHeight,
      random: 0.42,
    };
    for (const name of ALLOWED_GKD_EXPRESSION_VARS) {
      expect(validateGkdCoordinateExpression(name)).toEqual({ ok: true });
      expect(evalValue(name, { random: 0.42 })).toBe(values[name]);
    }
  });

  it("parses arithmetic, precedence, unary prefix and scientific notation", () => {
    expect(evalValue("1 + 2 * 3")).toBe(7);
    expect(evalValue("(1 + 2) * 3")).toBe(9);
    expect(evalValue("-7 / 2")).toBe(-3.5);
    expect(evalValue("-7 % 3")).toBe(-1);
    expect(evalValue("7 % -3")).toBe(1);
    expect(evalValue("+5")).toBe(5);
    expect(evalValue("-(2 + 3)")).toBe(-5);
    expect(evalValue("((((1))))")).toBe(1);
    expect(evalValue("1e-3")).toBe(0.001);
    expect(evalValue("1E+2")).toBe(100);
    expect(evalValue("1.5e2")).toBe(150);
    expect(evalValue("0.5 + 0.25")).toBe(0.75);
  });

  it("keeps random samples consistent within a single expression", () => {
    expect(evalValue("random - random")).toBe(0);
    const sampled = evaluateGkdCoordinateExpression("random - random", env);
    expect(sampled.ok && sampled.value).toBe(0);
    expect(evalValue("random", { random: 0.9 })).toBe(0.9);
  });

  it.each([
    "2 ^ 3",
    "2 ** 3",
    "min(1,2)",
    "max(width,100)",
    "round(width*0.5)",
    ".5",
    "2.",
    "1.e2",
    "2width",
    "2(width+1)",
    "(width)2",
    "--2",
    "+-1",
    "++1",
    "pi",
    "NaN",
    "Infinity",
    "1 = 2",
    "[1]",
    "1\u3000+ 2",
    "1\u00a0+ 2",
  ])("rejects unsupported expression %j", (raw) => {
    const result = validateGkdCoordinateExpression(raw);
    expect(result.ok).toBe(false);
  });

  it("rejects expressions that exceed the nesting or length limit", () => {
    const deep = "(".repeat(200) + "1" + ")".repeat(200);
    expect(validateGkdCoordinateExpression(deep).ok).toBe(false);
    const long = "1".repeat(16385);
    expect(validateGkdCoordinateExpression(long).ok).toBe(false);
  });

  it("does not statically reject potential division by zero", () => {
    expect(validateGkdCoordinateExpression("100 / width")).toEqual({ ok: true });
  });

  it("reports division-by-zero and non-finite at runtime", () => {
    const divZero = evaluateGkdCoordinateExpression("100 / (width - width)", env);
    expect(divZero.ok).toBe(false);
    if (!divZero.ok) expect(divZero.code).toBe("division-by-zero");

    const modZero = evaluateGkdCoordinateExpression("5 % 0", env);
    expect(modZero.ok).toBe(false);
    if (!modZero.ok) expect(modZero.code).toBe("division-by-zero");

    const overflow = evaluateGkdCoordinateExpression("1e308 * 10", env);
    expect(overflow.ok).toBe(false);
    if (!overflow.ok) expect(overflow.code).toBe("non-finite");

    const nanInput = evaluateGkdCoordinateExpression(Number.NaN, env);
    expect(nanInput.ok).toBe(false);
    if (!nanInput.ok) expect(nanInput.code).toBe("non-finite");

    const infinityInput = evaluateGkdCoordinateExpression(Number.POSITIVE_INFINITY, env);
    expect(infinityInput.ok).toBe(false);
    if (!infinityInput.ok) expect(infinityInput.code).toBe("non-finite");
  });
});

describe("evaluateGkdPosition", () => {
  it("maps the six keys with reversed right/bottom semantics", () => {
    expect(evaluateGkdPosition({ left: 5, top: 5 }, env)).toMatchObject({ ok: true, x: 15, y: 25 });
    expect(evaluateGkdPosition({ right: 10, bottom: 20 }, env)).toMatchObject({ ok: true, x: 100, y: 200 });
    expect(evaluateGkdPosition({ x: 50, y: 60 }, env)).toMatchObject({ ok: true, x: 50, y: 60 });
  });

  it("honors same-axis priority left > right > x and top > bottom > y", () => {
    const result = evaluateGkdPosition(
      { left: 1, right: 2, x: 3, top: 1, bottom: 2, y: 3 },
      env,
    );
    expect(result).toMatchObject({ ok: true, x: env.left + 1, y: env.top + 1 });
  });

  it("still rejects a shadowed invalid expression", () => {
    const result = evaluateGkdPosition({ left: 5, right: "1 ** 2", top: 5 }, env);
    expect(result.ok).toBe(false);
    if (!result.ok) expect(result.field).toBe("right");
  });

  it("supports cross-axis mixes such as x + top", () => {
    expect(evaluateGkdPosition({ x: "100", top: "50" }, env)).toMatchObject({
      ok: true,
      x: 100,
      y: env.top + 50,
    });
  });

  it("uses closed-interval bounds", () => {
    expect(evaluateGkdPosition({ x: 0, y: 0 }, env)).toMatchObject({ ok: true, inBounds: true });
    expect(
      evaluateGkdPosition({ x: env.screenWidth, y: env.screenHeight }, env),
    ).toMatchObject({ ok: true, inBounds: true });
    expect(evaluateGkdPosition({ x: "-1", y: 0 }, env)).toMatchObject({ ok: true, inBounds: false });
    expect(
      evaluateGkdPosition({ x: env.screenWidth + 1, y: 0 }, env),
    ).toMatchObject({ ok: true, inBounds: false });
  });
});

describe("evaluateGkdSwipeArg", () => {
  const swipe: GkdSwipeArg = {
    start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
    end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
    duration: 280,
  };

  it("evaluates a normal trajectory", () => {
    const result = evaluateGkdSwipeArg(swipe, env);
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.startX).toBeCloseTo(540);
    expect(result.startY).toBeCloseTo(1382.4);
    expect(result.endX).toBeCloseTo(540);
    expect(result.endY).toBeCloseTo(537.6);
    expect(result.distancePx).toBeCloseTo(844.8);
    expect(result.direction).toBe("up");
    expect(result.inBounds).toBe(true);
    expect(result.isPressOnly).toBe(false);
  });

  it("falls back to a press-only trajectory when end is omitted", () => {
    const result = evaluateGkdSwipeArg({ start: { x: 100, y: 200 }, duration: 100 }, env);
    expect(result.ok).toBe(true);
    if (!result.ok) return;
    expect(result.isPressOnly).toBe(true);
    expect(result.startX).toBe(100);
    expect(result.endX).toBe(100);
    expect(result.endY).toBe(200);
    expect(result.distancePx).toBe(0);
    expect(result.direction).toBe("custom");
  });

  it("does not fall back to start when an existing end fails to evaluate", () => {
    const result = evaluateGkdSwipeArg(
      {
        start: { x: "100", y: "100" },
        end: { x: "100 / 0", y: "100" },
        duration: 280,
      },
      env,
    );
    expect(result.ok).toBe(false);
  });

  it("classifies diagonal trajectories (non-45deg) as custom while keeping slight skews cardinal", () => {
    // 明显斜线（约 38.7°，dx=500, dy=400）必须标为 custom
    const diagonal = evaluateGkdSwipeArg(
      { start: { x: 100, y: 200 }, end: { x: 600, y: 600 }, duration: 280 },
      env,
    );
    expect(diagonal.ok).toBe(true);
    if (diagonal.ok) {
      expect(diagonal.direction).toBe("custom");
      expect(diagonal.startInBounds).toBe(true);
      expect(diagonal.endInBounds).toBe(true);
    }

    // 轻微偏斜（约 11°，dx=500, dy=100）保持主方向 right
    const slightRight = evaluateGkdSwipeArg(
      { start: { x: 100, y: 500 }, end: { x: 600, y: 600 }, duration: 280 },
      env,
    );
    expect(slightRight.ok).toBe(true);
    if (slightRight.ok) {
      expect(slightRight.direction).toBe("right");
    }
  });
});

describe("cross-resolution helpers", () => {
  it("formatRatioNumber trims to at most two decimals", () => {
    expect(formatRatioNumber(0.5)).toBe("0.5");
    expect(formatRatioNumber(0.72)).toBe("0.72");
    expect(formatRatioNumber(0.18)).toBe("0.18");
    expect(formatRatioNumber(0)).toBe("0");
    expect(formatRatioNumber(1)).toBe("1");
    expect(formatRatioNumber(0.333)).toBe("0.33");
  });

  it("buildPresetSwipeDraft produces screen presets with no null keys", () => {
    const draft = buildPresetSwipeDraft("up", "screen");
    expect(draft.anchor).toBe("screen");
    expect(draft.direction).toBe("up");
    expect(draft.duration).toBe(280);
    expect(draft.start).toEqual({ x: "screenWidth * 0.5", y: "screenHeight * 0.72" });
    expect(draft.end).toEqual({ x: "screenWidth * 0.5", y: "screenHeight * 0.28" });
    for (const value of Object.values(draft.start).concat(Object.values(draft.end))) {
      expect(value === null || value === undefined).toBe(false);
    }
  });

  it("buildPresetSwipeDraft produces node presets with left/top keys", () => {
    const draft = buildPresetSwipeDraft("right", "node");
    expect(draft.duration).toBe(200);
    expect(draft.start).toEqual({ left: "width * 0.18", top: "height * 0.5" });
    expect(draft.end).toEqual({ left: "width * 0.82", top: "height * 0.5" });
    const keys = Object.keys(draft.start).concat(Object.keys(draft.end));
    expect(keys.every((key) => key === "left" || key === "top")).toBe(true);
  });

  it("buildPresetSwipeDraft stays ratio-stable across resolutions", () => {
    const draft = buildPresetSwipeDraft("up", "screen");
    const swipeArg: GkdSwipeArg = {
      start: draft.start,
      end: draft.end,
      duration: draft.duration as number,
    };
    const small = evaluateGkdSwipeArg(swipeArg, { ...env, screenWidth: 720, screenHeight: 1280 });
    const large = evaluateGkdSwipeArg(swipeArg, { ...env, screenWidth: 1440, screenHeight: 2560 });
    expect(small.ok && large.ok).toBe(true);
    if (!small.ok || !large.ok) return;
    expect(small.startY / 1280).toBeCloseTo(0.72);
    expect(large.startY / 2560).toBeCloseTo(0.72);
    expect(small.direction).toBe("up");
    expect(large.direction).toBe("up");
  });

  it("pixelsToSwipeArg converts screen pixels to ratio expressions", () => {
    const swipeArg = pixelsToSwipeArg(
      { startX: 540, startY: 1382.4, endX: 540, endY: 537.6 },
      "screen",
      env,
      280,
    );
    expect(swipeArg).toEqual({
      start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
      end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
      duration: 280,
    });
  });

  it("pixelsToSwipeArg converts node-relative pixels to ratio expressions", () => {
    const nodeEnv: GkdCoordinateEnv = { ...env, left: 100, top: 200, width: 200, height: 100 };
    const swipeArg = pixelsToSwipeArg(
      { startX: 150, startY: 250, endX: 250, endY: 250 },
      "node",
      nodeEnv,
      100,
    );
    expect(swipeArg).toEqual({
      start: { left: "width * 0.25", top: "height * 0.5" },
      end: { left: "width * 0.75", top: "height * 0.5" },
      duration: 100,
    });
  });

  it("detectSwipeAnchor distinguishes screen, node and custom", () => {
    expect(
      detectSwipeAnchor({
        start: { x: "screenWidth * 0.5", y: "screenHeight * 0.5" },
        end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
        duration: 280,
      }),
    ).toBe("screen");
    expect(
      detectSwipeAnchor({ start: { left: "width * 0.2", top: "height * 0.2" }, duration: 100 }),
    ).toBe("node");
    expect(
      detectSwipeAnchor({
        start: { right: "width * 0.1", top: "height * 0.5" },
        end: { right: "width * 0.1", bottom: "height * 0.5" },
        duration: 100,
      }),
    ).toBe("custom");
    expect(detectSwipeAnchor({ start: { x: "100", top: "50" }, duration: 100 })).toBe("custom");
    expect(
      detectSwipeAnchor({ start: { x: "width * 0.5", y: "screenHeight * 0.5" }, duration: 100 }),
    ).toBe("custom");
  });

  it("normalizeSwipeArgForCompare sorts keys and trims strings", () => {
    const normalized = normalizeSwipeArgForCompare({
      duration: 280,
      start: { y: " screenHeight * 0.5 ", x: "screenWidth*0.5" },
      end: undefined,
    });
    expect(JSON.stringify(normalized)).toBe(
      JSON.stringify({
        duration: 280,
        start: { x: "screenWidth*0.5", y: "screenHeight * 0.5" },
      }),
    );
  });
});

// 静态类型断言：Position 六键均为可选，SwipeArg 只要求 start + duration。
const _positionShape: GkdPosition = { left: 1, top: "height * 0.5" };
void _positionShape;
