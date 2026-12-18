/**
 * 滑动规则共享护栏与自然语言摘要（M2 / M3 / M4 复用）。
 *
 * 纯函数模块：把编辑态 SwipeDraftConfig 解析为干净的 GkdSwipeArg、
 * 基于当前快照求值轨迹并给出硬阻断 / 软警示分级、生成人话摘要。
 * 复用 swipeExpression.ts 的表达式求值与坐标基准判定，均无 eval / new Function。
 */
import type { NormalizedSnapshotNode, ParsedGkdSnapshot } from "../types/gkdSnapshot";
import type {
  AppRuleDraft,
  GkdPosition,
  GkdSwipeArg,
  RuleDraft,
  SwipeCoordinateAnchor,
  SwipeDraftConfig,
} from "../types/ruleDraft";
import {
  detectSwipeAnchor,
  evaluateGkdSwipeArg,
  isSwipePointInSystemEdgeZone,
  validateGkdCoordinateExpression,
} from "./swipeExpression";
import type { GkdCoordinateEnv, GkdSwipeEvaluation } from "./swipeExpression";
import { validateAppRuleDraft } from "./gkdRuleValidation";

export interface SwipeSoftWarning {
  code:
    | "missing-scope"
    | "missing-visible-to-user"
    | "low-action-cd"
    | "edge-gesture-zone"
    | "short-distance"
    | "extreme-duration"
    | "small-node-anchor"
    | "hardcoded-pixel-coords";
  penalty: number;
  label: string;
  reason: string;
}

export interface SwipeGuardrailReport {
  anchor: SwipeCoordinateAnchor;
  evaluation: GkdSwipeEvaluation | null;
  hardErrors: string[];
  softWarnings: SwipeSoftWarning[];
}

const POSITION_KEYS: readonly (keyof GkdPosition)[] = [
  "left",
  "top",
  "right",
  "bottom",
  "x",
  "y",
];

const SCREEN_AXIS_KEYS: Record<string, true> = { x: true, y: true };

/** 由快照屏幕尺寸与触发节点边界构造表达式求值环境（缺节点时边界全 0）。 */
export function buildCoordinateEnv(
  snapshot: ParsedGkdSnapshot,
  triggerNode?: NormalizedSnapshotNode | null,
): GkdCoordinateEnv {
  const attr = triggerNode?.attr;
  return {
    left: attr ? attr.left : 0,
    top: attr ? attr.top : 0,
    right: attr ? attr.right : 0,
    bottom: attr ? attr.bottom : 0,
    width: attr ? attr.width : 0,
    height: attr ? attr.height : 0,
    screenWidth: snapshot.screenWidth,
    screenHeight: snapshot.screenHeight,
  };
}

function parseDuration(
  raw: number | string | undefined,
): { ok: true; value: number } | { ok: false; error: string } {
  if (typeof raw === "number") {
    if (Number.isSafeInteger(raw) && raw > 0) return { ok: true, value: raw };
    return { ok: false, error: "duration 必须是正整数（毫秒）" };
  }
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (!/^[0-9]+$/.test(trimmed)) {
      return { ok: false, error: "duration 必须是纯正整数字符串（毫秒）" };
    }
    const value = Number(trimmed);
    if (Number.isSafeInteger(value) && value > 0) return { ok: true, value };
    return { ok: false, error: "duration 必须是正整数（毫秒）" };
  }
  return { ok: false, error: "缺少 duration" };
}

function cleanPosition(
  raw: GkdPosition | undefined,
  prefix: string,
  errors: Record<string, string>,
): GkdPosition {
  const out: GkdPosition = {};
  let sawHorizontal = false;
  let sawVertical = false;
  for (let i = 0; i < POSITION_KEYS.length; i += 1) {
    const key = POSITION_KEYS[i];
    const value = raw ? raw[key] : undefined;
    if (value === undefined || value === null) continue;
    if (key === "left" || key === "right" || key === "x") {
      sawHorizontal = true;
    } else {
      sawVertical = true;
    }
    const compiled = validateGkdCoordinateExpression(value);
    if (!compiled.ok) {
      errors[`${prefix}.${key}`] = compiled.error;
      continue;
    }
    out[key] = value;
  }
  const hasHorizontal = out.left !== undefined || out.right !== undefined || out.x !== undefined;
  const hasVertical = out.top !== undefined || out.bottom !== undefined || out.y !== undefined;
  if (!hasHorizontal && !sawHorizontal) {
    errors[`${prefix}.x`] = "缺少水平坐标（left/right/x 至少一项）";
  }
  if (!hasVertical && !sawVertical) {
    errors[`${prefix}.y`] = "缺少垂直坐标（top/bottom/y 至少一项）";
  }
  return out;
}

/**
 * 把编辑态滑动草稿解析为干净的 GkdSwipeArg：校验 duration / start / end，
 * 丢弃 undefined 键、严禁 null 键，逐字段报错（键名如 duration、start.x、end.y、start.left）。
 */
export function resolveSwipeDraftToArg(
  draft: SwipeDraftConfig | undefined,
): { ok: true; swipeArg: GkdSwipeArg } | { ok: false; errors: Record<string, string> } {
  if (!draft) {
    return { ok: false, errors: { swipeArg: "缺少滑动草稿" } };
  }
  const errors: Record<string, string> = {};
  const durationResult = parseDuration(draft.duration);
  if (!durationResult.ok) {
    errors.duration = durationResult.error;
  }
  const start = cleanPosition(draft.start, "start", errors);
  const end = cleanPosition(draft.end, "end", errors);
  if (Object.keys(errors).length > 0) {
    return { ok: false, errors };
  }
  return {
    ok: true,
    swipeArg: {
      start,
      end,
      duration: (durationResult as { ok: true; value: number }).value,
    },
  };
}

interface EffectiveSwipeRule {
  activityIds?: string | string[];
  matchTime?: number;
  actionMaximum?: number;
  actionCd?: number;
  matches?: string[];
  anyMatches?: string[];
}

function collectSelectors(effective: EffectiveSwipeRule): string[] {
  const selectors: string[] = [];
  const matches = effective.matches;
  if (Array.isArray(matches)) {
    for (let i = 0; i < matches.length; i += 1) selectors.push(matches[i]);
  }
  const anyMatches = effective.anyMatches;
  if (Array.isArray(anyMatches)) {
    for (let i = 0; i < anyMatches.length; i += 1) selectors.push(anyMatches[i]);
  }
  return selectors;
}

function hasActivityScope(activityIds: string | string[] | undefined): boolean {
  if (typeof activityIds === "string") return activityIds.trim() !== "";
  if (Array.isArray(activityIds)) {
    return activityIds.some((id) => typeof id === "string" && id.trim() !== "");
  }
  return false;
}

function selectorsIncludeVisibleToUser(selectors: string[]): boolean {
  for (let i = 0; i < selectors.length; i += 1) {
    if (/visibleToUser\s*=\s*true/.test(selectors[i])) return true;
  }
  return false;
}

function isHardcodedScreenPixels(swipeArg: GkdSwipeArg): boolean {
  const positions: GkdPosition[] = [swipeArg.start];
  if (swipeArg.end !== undefined && swipeArg.end !== null) positions.push(swipeArg.end);
  for (let p = 0; p < positions.length; p += 1) {
    const position = positions[p];
    for (let i = 0; i < POSITION_KEYS.length; i += 1) {
      const key = POSITION_KEYS[i];
      if (SCREEN_AXIS_KEYS[key] !== true) continue;
      const value = position[key];
      if (typeof value === "number") {
        if (Number.isFinite(value) && value > 1) return true;
      } else if (typeof value === "string") {
        const trimmed = value.trim();
        if (/^[0-9]+(?:\.[0-9]+)?$/.test(trimmed) && Number(trimmed) > 1) return true;
      }
    }
  }
  return false;
}

/**
 * 评估滑动轨迹护栏：evaluateGkdSwipeArg 失败或起点/终点越界进 hardErrors；
 * 其余防狂滑 / 防滑不动风险进 softWarnings（负分建议）。
 */
export function evaluateSwipeGuardrails(input: {
  swipeArg: GkdSwipeArg;
  snapshot: ParsedGkdSnapshot;
  triggerNode?: NormalizedSnapshotNode | null;
  rule?: Partial<RuleDraft>;
  group?: Partial<AppRuleDraft["groups"][number]>;
}): SwipeGuardrailReport {
  const { swipeArg, snapshot, triggerNode, rule, group } = input;
  const anchor = detectSwipeAnchor(swipeArg);
  const env = buildCoordinateEnv(snapshot, triggerNode);
  const hardErrors: string[] = [];
  const softWarnings: SwipeSoftWarning[] = [];

  const rawEvaluation = evaluateGkdSwipeArg(swipeArg, env);
  let evaluation: GkdSwipeEvaluation | null = null;
  if (!rawEvaluation.ok) {
    hardErrors.push(`滑动轨迹求值失败：${rawEvaluation.error}`);
  } else {
    evaluation = rawEvaluation;
    if (!rawEvaluation.inBounds) {
      hardErrors.push(
        `滑动轨迹越界：起点/终点超出屏幕 [0,${snapshot.screenWidth}] × [0,${snapshot.screenHeight}]`,
      );
    }
  }

  const effective: EffectiveSwipeRule = {
    activityIds: (rule?.activityIds ?? group?.activityIds) as string | string[] | undefined,
    matchTime: rule?.matchTime ?? group?.matchTime,
    actionMaximum: rule?.actionMaximum ?? group?.actionMaximum,
    actionCd: rule?.actionCd ?? group?.actionCd,
    matches: rule?.matches,
    anyMatches: rule?.anyMatches,
  };

  if (!hasActivityScope(effective.activityIds) && effective.matchTime === undefined) {
    softWarnings.push({
      code: "missing-scope",
      penalty: -14,
      label: "缺少防狂滑范围",
      reason: "规则既没有限制 activityIds 也没有 matchTime，离开目标页面后可能反复狂滑。",
    });
  }

  if (!selectorsIncludeVisibleToUser(collectSelectors(effective))) {
    softWarnings.push({
      code: "missing-visible-to-user",
      penalty: -10,
      label: "选择器缺少可见节点限制",
      reason:
        "选择器未包含 visibleToUser=true，ViewPager 离屏缓存节点可能导致反复狂滑停不下来。",
    });
  }

  if (
    effective.actionMaximum === undefined &&
    typeof effective.actionCd === "number" &&
    effective.actionCd < 800
  ) {
    softWarnings.push({
      code: "low-action-cd",
      penalty: -12,
      label: "冷却时间过短",
      reason: "未设置 actionMaximum 且 actionCd 小于 800ms，特权模式下可能连续狂滑。",
    });
  }

  if (evaluation) {
    if (
      isSwipePointInSystemEdgeZone(
        evaluation.startX,
        evaluation.startY,
        snapshot.screenWidth,
        snapshot.screenHeight,
      )
    ) {
      softWarnings.push({
        code: "edge-gesture-zone",
        penalty: -8,
        label: "起点位于系统手势区",
        reason: "起点太靠近屏幕边缘（左右 10% / 顶底 8%），可能被系统返回手势拦截而滑不动。",
      });
    }

    if (!evaluation.isPressOnly) {
      const minDistance = 0.08 * Math.min(snapshot.screenWidth, snapshot.screenHeight);
      if (evaluation.distancePx < minDistance) {
        softWarnings.push({
          code: "short-distance",
          penalty: -12,
          label: "滑动距离过短",
          reason: "起终点距离不足屏幕短边的 8%，可能达不到翻页/划走的触发阈值。",
        });
      }
    }
  }

  if (swipeArg.duration < 100) {
    softWarnings.push({
      code: "extreme-duration",
      penalty: -8,
      label: "滑动时长过短",
      reason: "时长小于 100ms，采样点少且缺少惯性，可能无效。",
    });
  } else if (swipeArg.duration > 500) {
    softWarnings.push({
      code: "extreme-duration",
      penalty: -6,
      label: "滑动时长过长",
      reason: "时长大于 500ms，接近系统长按阈值，翻页容易回弹。",
    });
  }

  if (anchor === "node" && triggerNode) {
    const width = triggerNode.attr.width;
    const height = triggerNode.attr.height;
    const bothSmallPx = width < 120 && height < 120;
    const bothSmallRatio =
      width < 0.1 * snapshot.screenWidth && height < 0.1 * snapshot.screenWidth;
    if (bothSmallPx || bothSmallRatio) {
      softWarnings.push({
        code: "small-node-anchor",
        penalty: -10,
        label: "触发节点过小",
        reason: "按节点滑动但触发节点宽高都很小，容易滑不动，建议改用按屏幕滑动。",
      });
    }
  }

  if (isHardcodedScreenPixels(swipeArg)) {
    softWarnings.push({
      code: "hardcoded-pixel-coords",
      penalty: -8,
      label: "写死绝对像素坐标",
      reason: "屏幕轴坐标使用了写死的像素值，跨分辨率设备上轨迹可能偏离。",
    });
  }

  return { anchor, evaluation, hardErrors, softWarnings };
}

const DIRECTION_LABEL: Record<string, string> = {
  up: "上滑",
  down: "下滑",
  left: "左滑",
  right: "右滑",
};

function syntheticEnvForAnchor(anchor: SwipeCoordinateAnchor): GkdCoordinateEnv {
  if (anchor === "node") {
    return {
      left: 0,
      top: 0,
      right: 1000,
      bottom: 1000,
      width: 1000,
      height: 1000,
      screenWidth: 1000,
      screenHeight: 1000,
    };
  }
  return {
    left: 0,
    top: 0,
    right: 0,
    bottom: 0,
    width: 0,
    height: 0,
    screenWidth: 1000,
    screenHeight: 1000,
  };
}

/**
 * 输出人话轨迹摘要：如「按屏幕·上滑，280ms」「按节点·右滑，200ms」
 * 「自定义轨迹，280ms」「原地按压，300ms」。
 */
export function formatSwipeSummary(
  swipeArg: GkdSwipeArg,
  snapshot?: ParsedGkdSnapshot | null,
  triggerNode?: NormalizedSnapshotNode | null,
): string {
  const durationText = `${swipeArg.duration}ms`;
  if (!swipeArg.end) {
    return `原地按压，${durationText}`;
  }
  const anchor = detectSwipeAnchor(swipeArg);
  if (anchor === "custom") {
    return `自定义轨迹，${durationText}`;
  }
  const primaryEnv = snapshot
    ? buildCoordinateEnv(snapshot, triggerNode)
    : syntheticEnvForAnchor(anchor);
  let evaluation = evaluateGkdSwipeArg(swipeArg, primaryEnv);
  if (
    (!evaluation.ok || (evaluation.distancePx === 0 && !evaluation.isPressOnly && !triggerNode)) &&
    snapshot
  ) {
    evaluation = evaluateGkdSwipeArg(swipeArg, syntheticEnvForAnchor(anchor));
  }
  if (!evaluation.ok || evaluation.direction === "custom") {
    return `自定义轨迹，${durationText}`;
  }
  const anchorLabel = anchor === "screen" ? "按屏幕" : "按节点";
  const directionLabel = DIRECTION_LABEL[evaluation.direction] ?? "自定义";
  return `${anchorLabel}·${directionLabel}，${durationText}`;
}

/**
 * 收集整份 AppRuleDraft 中的滑动硬阻断错误（用于测试、复制与导出前门禁）。
 * 涵盖 GKD v1.13+ 严格静态结构/表达式校验，以及在给定快照下的屏幕越界检查。
 */
export function collectAppDraftSwipeHardErrors(
  app: AppRuleDraft,
  snapshot?: ParsedGkdSnapshot | null,
  triggerNode?: NormalizedSnapshotNode | null,
): string[] {
  const hasSwipeRule = app.groups.some((group) => {
    if (group.action === "swipe" || group.swipeArg !== undefined) return true;
    return group.rules.some(
      (rule) => rule.action === "swipe" || rule.swipeArg !== undefined,
    );
  });
  if (!hasSwipeRule) return [];

  const errors: string[] = [];
  const pushUnique = (msg: string): void => {
    const trimmed = msg.trim();
    if (trimmed && !errors.includes(trimmed)) errors.push(trimmed);
  };

  const validation = validateAppRuleDraft(app, { strict: true });
  if (!validation.valid) {
    for (const issue of validation.issues) {
      pushUnique(`${issue.path}: ${issue.message}`);
    }
  }

  if (snapshot) {
    for (const group of app.groups) {
      for (const rule of group.rules) {
        const effAction = rule.action ?? group.action;
        const effSwipeArg = rule.swipeArg ?? group.swipeArg;
        if (effAction !== "swipe" && effSwipeArg === undefined) continue;
        if (!effSwipeArg) {
          pushUnique("滑动规则缺少 swipeArg");
          continue;
        }
        const report = evaluateSwipeGuardrails({
          swipeArg: effSwipeArg,
          snapshot,
          triggerNode: triggerNode ?? null,
          rule,
          group,
        });
        for (const err of report.hardErrors) {
          pushUnique(err);
        }
      }
    }
  }

  return errors;
}
