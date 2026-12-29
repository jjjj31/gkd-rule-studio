/**
 * 点击偏移（GKD position）确定性智能坐标换算、锚点切换、草稿校验、分级护栏与人话摘要。
 *
 * 严格遵循 ADR-0007 与 GKD v1.13+ 坐标契约：
 * - 复用 swipeExpression.ts 的表达式编译/求值器（无 eval / new Function，兼容 Chromium 74）
 * - 默认按节点偏移（node），四边自动取最近边（left/right × top/bottom），支持合法节点外偏移
 * - 拉伸型竖向容器贴顶/底缘时纵轴乘 width，其余乘 height，系数最多 4 位小数去尾零不做中心吸附
 */
import { DANGEROUS_CLICK_WORDS } from "../data/riskWords";
import { nodeArea } from "../types/gkdSnapshot";
import type { NormalizedSnapshotNode, ParsedGkdSnapshot } from "../types/gkdSnapshot";
import type {
  AppRuleDraft,
  ClickPositionAnchor,
  ClickPositionDraftConfig,
  GkdCoordValue,
  GkdPosition,
  RuleDraft,
  RuleSettings,
} from "../types/ruleDraft";
import { validateAppRuleDraft } from "./gkdRuleValidation";
import { pickNodeAtPoint } from "./nodePicker";
import {
  evaluateGkdCoordinateExpression,
  evaluateGkdPosition,
  validateGkdCoordinateExpression,
} from "./swipeExpression";
import type { GkdCoordinateEnv } from "./swipeExpression";
import { buildCoordinateEnv } from "./swipeGuardrails";

export interface PositionPixelPoint {
  x: number;
  y: number;
}

export interface GkdPositionEvaluation {
  x: number;
  y: number;
  inBounds: boolean;
}

export type PositionSoftWarningCode =
  | "bare-fullscreen-anchor"
  | "extreme-node-extrapolation"
  | "fullscreen-or-screen-ratio-drift"
  | "hardcoded-pixel-coords"
  | "missing-scope"
  | "missing-visible-to-user"
  | "low-action-cd"
  | "edge-gesture-zone"
  | "dangerous-cta-at-point";

export interface PositionSoftWarning {
  code: PositionSoftWarningCode;
  penalty: number;
  label: string;
  reason: string;
}

export interface PositionGuardrailReport {
  anchor: ClickPositionAnchor;
  evaluation: GkdPositionEvaluation | null;
  evaluatedTargetNodeId: number | null;
  hardErrors: string[];
  softWarnings: PositionSoftWarning[];
}

export type AdaptivePositionResult =
  | { ok: true; anchor: "node" | "screen"; position: GkdPosition }
  | { ok: false; errors: Record<string, string> };

export type PositionDraftTransitionResult =
  | { ok: true; draft: ClickPositionDraftConfig; pixel: PositionPixelPoint }
  | { ok: false; draft: ClickPositionDraftConfig; errors: Record<string, string> };

export type PositionDraftResolveResult =
  | { ok: true; position: GkdPosition }
  | { ok: false; errors: Record<string, string> };

const POSITION_KEYS: readonly (keyof GkdPosition)[] = [
  "left",
  "top",
  "right",
  "bottom",
  "x",
  "y",
];

const SIMPLE_NUM_PART = "[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?";
const SIMPLE_SIGNED_NUM = `[+-]?\\s*${SIMPLE_NUM_PART}`;
const PLAIN_NUMBER_RE = new RegExp(`^${SIMPLE_SIGNED_NUM}$`);
const POSITIVE_PIXEL_RE = /^[0-9]+(?:\.[0-9]+)?$/;
const SEMANTIC_SELECTOR_ATTR_RE = /\b(?:text|desc|id|vid)\s*(?:=|!=|\*=|\^=|\$=|~=)/;
const VISIBLE_TO_USER_RE = /visibleToUser\s*=\s*true/;
const OVERLAY_HOTAREA_TOKENS: readonly string[] = [
  "hot_area",
  "click_area",
  "clickarea",
  "click_group",
  "ad_click",
  "splash_click",
  "shade",
  "mask",
];

function buildSimpleExprPattern(varsGroup: string): RegExp {
  return new RegExp(
    `^(?:${SIMPLE_SIGNED_NUM}|[+-]?\\s*(?:${varsGroup})(?:\\s*[*/]\\s*${SIMPLE_SIGNED_NUM})?|${SIMPLE_SIGNED_NUM}\\s*\\*\\s*[+-]?\\s*(?:${varsGroup}))$`,
  );
}

const SIMPLE_NODE_EXPR_RE = buildSimpleExprPattern("width|height");
const SIMPLE_SCREEN_EXPR_RE = buildSimpleExprPattern("screenWidth|screenHeight");

/**
 * 判断当前规则设置是否处于点击偏移模式（与滑动互斥，仅在 positionDraft.enabled 为 true 时激活）。
 */
export function isClickPositionEnabled(
  ruleSettings: Pick<RuleSettings, "action" | "positionDraft"> | undefined | null,
): boolean {
  return Boolean(
    ruleSettings &&
      ruleSettings.action !== "swipe" &&
      ruleSettings.positionDraft?.enabled,
  );
}

/**
 * 保留最多 4 位小数并去除末尾无意义 0，-0 归一为 "0"，不做隐式中心吸附。
 */
export function formatPositionRatio(ratio: number): string {
  if (!Number.isFinite(ratio)) return String(ratio);
  if (ratio === 0) return "0";
  const fixed = ratio.toFixed(4);
  const trimmed =
    fixed.indexOf(".") !== -1
      ? fixed.replace(/0+$/, "").replace(/\.$/, "")
      : fixed;
  return trimmed === "" || trimmed === "-0" ? "0" : trimmed;
}

function formatScaledExpression(base: string, ratio: number): string {
  const formatted = formatPositionRatio(ratio);
  if (formatted.charAt(0) === "-") {
    return `-${base} * ${formatted.slice(1)}`;
  }
  return `${base} * ${formatted}`;
}

/**
 * ADR-0007 智能跨分辨率坐标换算：
 * - 默认按节点（node）；零宽/零高退化节点输出字段级错误禁止除零；
 * - 按节点自动取最近边 left/right × top/bottom，外偏移自然带负号；
 * - 拉伸型竖向容器（h >= screenHeight * 0.65 || (w > 0 && h / w >= 1.4)）且 vDist <= 0.35 * h
 *   （含节点外负值）纵轴乘 width，其余乘 height；
 * - 按屏幕（screen）输出 x: "screenWidth * rx", y: "screenHeight * ry"。
 */
export function pixelToAdaptivePosition(
  point: PositionPixelPoint,
  anchor: "node" | "screen" = "node",
  env: GkdCoordinateEnv,
): AdaptivePositionResult {
  const resolvedAnchor: "node" | "screen" = anchor === "screen" ? "screen" : "node";
  const errors: Record<string, string> = {};

  if (!Number.isFinite(point.x)) {
    errors[resolvedAnchor === "screen" ? "x" : "left"] = "水平目标像素不是有限数字";
  }
  if (!Number.isFinite(point.y)) {
    errors[resolvedAnchor === "screen" ? "y" : "top"] = "垂直目标像素不是有限数字";
  }
  if (Object.keys(errors).length > 0) {
    return { ok: false, errors };
  }

  if (resolvedAnchor === "screen") {
    if (!Number.isFinite(env.screenWidth) || env.screenWidth <= 0) {
      errors.x = "屏幕宽度无效（<= 0），无法按屏幕生成水平比例（禁止除零）";
    }
    if (!Number.isFinite(env.screenHeight) || env.screenHeight <= 0) {
      errors.y = "屏幕高度无效（<= 0），无法按屏幕生成垂直比例（禁止除零）";
    }
    if (Object.keys(errors).length > 0) {
      return { ok: false, errors };
    }
    return {
      ok: true,
      anchor: "screen",
      position: {
        x: formatScaledExpression("screenWidth", point.x / env.screenWidth),
        y: formatScaledExpression("screenHeight", point.y / env.screenHeight),
      },
    };
  }

  const w = env.width;
  const h = env.height;
  if (!Number.isFinite(w) || w <= 0) {
    errors.left = "锚点节点宽度为 0 或无效，无法按节点生成水平偏移（禁止除零）";
  }
  if (!Number.isFinite(h) || h <= 0) {
    errors.top = "锚点节点高度为 0 或无效，无法按节点生成垂直偏移（禁止除零）";
  }
  if (Object.keys(errors).length > 0) {
    return { ok: false, errors };
  }

  const cx = env.left + w / 2;
  const cy = env.top + h / 2;

  const useLeft = point.x <= cx;
  const hKey: "left" | "right" = useLeft ? "left" : "right";
  const hDist = useLeft ? point.x - env.left : env.right - point.x;
  const hRatio = hDist / w;

  const useTop = point.y <= cy;
  const vKey: "top" | "bottom" = useTop ? "top" : "bottom";
  const vDist = useTop ? point.y - env.top : env.bottom - point.y;

  const isTallStretchContainer =
    (Number.isFinite(env.screenHeight) && env.screenHeight > 0 && h >= env.screenHeight * 0.65) ||
    h / w >= 1.4;
  const isNearVerticalEdge = vDist <= 0.35 * h;
  const vBase: "width" | "height" =
    isTallStretchContainer && isNearVerticalEdge ? "width" : "height";
  const vRatio = vBase === "width" ? vDist / w : vDist / h;

  const position: GkdPosition = {};
  position[hKey] = formatScaledExpression("width", hRatio);
  position[vKey] = formatScaledExpression(vBase, vRatio);

  return { ok: true, anchor: "node", position };
}

function isSimpleExpression(raw: GkdCoordValue, pattern: RegExp): boolean {
  if (!validateGkdCoordinateExpression(raw).ok) return false;
  if (typeof raw === "number") return Number.isFinite(raw);
  return pattern.test(raw.trim());
}

/**
 * 识别点击偏移坐标基准：
 * - 含 left/right × top/bottom 且仅用 width/height 简单乘除或常量 -> "node"
 * - 纯 x × y 且仅用 screenWidth/screenHeight 简单乘除或常量 -> "screen"
 * - 跨轴、跨屏混搭变量、random、复杂四则、同轴多键或缺轴 -> "custom"
 */
export function detectPositionAnchor(position: GkdPosition): ClickPositionAnchor {
  let hNodeCount = 0;
  let vNodeCount = 0;
  let hScreenCount = 0;
  let vScreenCount = 0;
  const filledValues: GkdCoordValue[] = [];

  for (let i = 0; i < POSITION_KEYS.length; i += 1) {
    const key = POSITION_KEYS[i];
    const value = position[key];
    if (value === undefined || value === null) continue;
    filledValues.push(value);
    if (key === "left" || key === "right") {
      hNodeCount += 1;
    } else if (key === "top" || key === "bottom") {
      vNodeCount += 1;
    } else if (key === "x") {
      hScreenCount += 1;
    } else if (key === "y") {
      vScreenCount += 1;
    }
  }

  const isPureNodeAxes =
    hNodeCount === 1 && vNodeCount === 1 && hScreenCount === 0 && vScreenCount === 0;
  const isPureScreenAxes =
    hScreenCount === 1 && vScreenCount === 1 && hNodeCount === 0 && vNodeCount === 0;

  if (isPureNodeAxes) {
    for (let i = 0; i < filledValues.length; i += 1) {
      if (!isSimpleExpression(filledValues[i], SIMPLE_NODE_EXPR_RE)) {
        return "custom";
      }
    }
    return "node";
  }

  if (isPureScreenAxes) {
    for (let i = 0; i < filledValues.length; i += 1) {
      if (!isSimpleExpression(filledValues[i], SIMPLE_SCREEN_EXPR_RE)) {
        return "custom";
      }
    }
    return "screen";
  }

  return "custom";
}

export function withDeterministicRandom(env: GkdCoordinateEnv): GkdCoordinateEnv {
  return {
    left: env.left,
    top: env.top,
    right: env.right,
    bottom: env.bottom,
    width: env.width,
    height: env.height,
    screenWidth: env.screenWidth,
    screenHeight: env.screenHeight,
    random: env.random !== undefined ? env.random : 0.5,
  };
}

function resolveLockedPixel(
  position: GkdPosition,
  env: GkdCoordinateEnv,
  fallbackPixel?: PositionPixelPoint | null,
): PositionPixelPoint | null {
  const evaluated = evaluateGkdPosition(position, withDeterministicRandom(env));
  if (evaluated.ok) {
    return { x: evaluated.x, y: evaluated.y };
  }
  if (
    fallbackPixel &&
    Number.isFinite(fallbackPixel.x) &&
    Number.isFinite(fallbackPixel.y)
  ) {
    return { x: fallbackPixel.x, y: fallbackPixel.y };
  }
  return null;
}

/**
 * 切换坐标基准（node <-> screen / custom）：锁定当前屏幕像素 (px, py) 不跳变，
 * 若原表达式可求值则按其求值（含 random=0.5），否则回退到 fallbackPixel 反算等效表达式。
 */
export function switchPositionDraftAnchor(
  draft: ClickPositionDraftConfig,
  nextAnchor: ClickPositionAnchor,
  env: GkdCoordinateEnv,
  fallbackPixel?: PositionPixelPoint | null,
): PositionDraftTransitionResult {
  const lockedPixel = resolveLockedPixel(draft.position, env, fallbackPixel);
  if (nextAnchor === "custom") {
    if (!lockedPixel) {
      return {
        ok: false,
        draft,
        errors: { position: "当前偏移表达式无法求值，且缺少兜底落点坐标" },
      };
    }
    return {
      ok: true,
      draft: {
        enabled: draft.enabled,
        anchor: "custom",
        position: draft.position,
      },
      pixel: lockedPixel,
    };
  }

  if (!lockedPixel) {
    return {
      ok: false,
      draft,
      errors: { position: "当前偏移表达式无法求值，且缺少兜底落点坐标" },
    };
  }

  const adapted = pixelToAdaptivePosition(lockedPixel, nextAnchor, env);
  if (!adapted.ok) {
    return { ok: false, draft, errors: adapted.errors };
  }

  return {
    ok: true,
    draft: {
      enabled: draft.enabled,
      anchor: adapted.anchor,
      position: adapted.position,
    },
    pixel: lockedPixel,
  };
}

/**
 * 更换锚点节点时锁定屏幕像素 (px, py) 不跳变：先按 oldEnv（含 random=0.5）求值原落点，
 * 再按 newEnv 反算等效表达式；若新锚点零宽/零高则保留原草稿并返回字段级错误。
 */
export function reanchorPositionDraft(
  draft: ClickPositionDraftConfig,
  oldEnv: GkdCoordinateEnv,
  newEnv: GkdCoordinateEnv,
  fallbackPixel?: PositionPixelPoint | null,
): PositionDraftTransitionResult {
  const lockedPixel = resolveLockedPixel(draft.position, oldEnv, fallbackPixel);
  if (!lockedPixel) {
    return {
      ok: false,
      draft,
      errors: { position: "原锚点下的偏移表达式无法求值，且缺少兜底落点坐标" },
    };
  }

  const targetAnchor: "node" | "screen" = draft.anchor === "screen" ? "screen" : "node";
  const adapted = pixelToAdaptivePosition(lockedPixel, targetAnchor, newEnv);
  if (!adapted.ok) {
    return { ok: false, draft, errors: adapted.errors };
  }

  return {
    ok: true,
    draft: {
      enabled: draft.enabled,
      anchor: adapted.anchor,
      position: adapted.position,
    },
    pixel: lockedPixel,
  };
}

/**
 * 清理编辑态点击偏移草稿为干净的 GkdPosition：
 * 去除 undefined / null 键，校验所有已填键符合 GKD v1.13+ 表达式语法，校验双轴完备。
 */
export function resolvePositionDraft(
  draft: ClickPositionDraftConfig | undefined,
): PositionDraftResolveResult {
  if (!draft) {
    return { ok: false, errors: { position: "缺少点击偏移草稿" } };
  }
  const raw = draft.position;
  const out: GkdPosition = {};
  const errors: Record<string, string> = {};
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
    if (typeof value === "string" && value.trim() === "") {
      errors[key] = "坐标表达式不能为空字符串";
      continue;
    }
    const compiled = validateGkdCoordinateExpression(value);
    if (!compiled.ok) {
      errors[key] = compiled.error;
      continue;
    }
    out[key] = value;
  }

  const hasHorizontal = out.left !== undefined || out.right !== undefined || out.x !== undefined;
  const hasVertical = out.top !== undefined || out.bottom !== undefined || out.y !== undefined;
  if (!hasHorizontal && !sawHorizontal) {
    errors.x = "缺少水平坐标（left/right/x 至少一项）";
  }
  if (!hasVertical && !sawVertical) {
    errors.y = "缺少垂直坐标（top/bottom/y 至少一项）";
  }

  if (Object.keys(errors).length > 0) {
    return { ok: false, errors };
  }
  return { ok: true, position: out };
}

/**
 * 判断点击偏移落点是否落入系统边缘手势区（左右 6% / 顶底 5%）。
 */
export function isClickPointInSystemEdgeZone(
  x: number,
  y: number,
  screenWidth: number,
  screenHeight: number,
): boolean {
  const edgeX = screenWidth * 0.06;
  const edgeY = screenHeight * 0.05;
  return (
    x < edgeX ||
    x > screenWidth - edgeX ||
    y < edgeY ||
    y > screenHeight - edgeY
  );
}

function collectRuleSelectors(rule?: Partial<RuleDraft>): string[] {
  const selectors: string[] = [];
  if (rule && Array.isArray(rule.matches)) {
    for (let i = 0; i < rule.matches.length; i += 1) selectors.push(rule.matches[i]);
  }
  if (rule && Array.isArray(rule.anyMatches)) {
    for (let i = 0; i < rule.anyMatches.length; i += 1) selectors.push(rule.anyMatches[i]);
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
    if (VISIBLE_TO_USER_RE.test(selectors[i])) return true;
  }
  return false;
}

function selectorsHaveSemanticFeature(selectors: string[]): boolean {
  for (let i = 0; i < selectors.length; i += 1) {
    if (SEMANTIC_SELECTOR_ATTR_RE.test(selectors[i])) return true;
  }
  return false;
}

function isHardcodedScreenPixelsForPosition(position: GkdPosition): boolean {
  const screenKeys: readonly ("x" | "y")[] = ["x", "y"];
  for (let i = 0; i < screenKeys.length; i += 1) {
    const value = position[screenKeys[i]];
    if (typeof value === "number") {
      if (Number.isFinite(value) && value > 1) return true;
    } else if (typeof value === "string") {
      const trimmed = value.trim();
      if (POSITIVE_PIXEL_RE.test(trimmed) && Number(trimmed) > 1) return true;
    }
  }
  return false;
}

function isPlainNumberCoord(value: GkdCoordValue): boolean {
  if (typeof value === "number") return Number.isFinite(value);
  return PLAIN_NUMBER_RE.test(value.trim());
}

function exprReferencesWidthOnly(value: GkdCoordValue | undefined): boolean {
  return (
    typeof value === "string" &&
    /\bwidth\b/.test(value) &&
    !/\bheight\b/.test(value)
  );
}

function exprReferencesHeight(value: GkdCoordValue | undefined): boolean {
  return typeof value === "string" && /\bheight\b/.test(value);
}

function describeNodeShort(node: NormalizedSnapshotNode): string {
  return (
    node.attr.text ||
    node.attr.desc ||
    node.attr.vid ||
    (node.attr.id ? node.attr.id.split("/").pop() || node.attr.id : "") ||
    node.attr.name.split(".").pop() ||
    node.attr.name
  );
}

function isDangerousPointTarget(
  snapshot: ParsedGkdSnapshot,
  node: NormalizedSnapshotNode,
  anchorNode?: NormalizedSnapshotNode | null,
): boolean {
  const textDesc = [node.attr.text, node.attr.desc]
    .filter(Boolean)
    .join(" ")
    .toLowerCase();
  for (let i = 0; i < DANGEROUS_CLICK_WORDS.length; i += 1) {
    if (textDesc.indexOf(DANGEROUS_CLICK_WORDS[i].toLowerCase()) !== -1) {
      return true;
    }
  }

  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  const ratio = screenArea > 0 ? nodeArea(node.attr) / screenArea : 1;
  if (anchorNode && node.id === anchorNode.id && ratio > 0.35) {
    return false;
  }

  const idVid = [node.attr.id, node.attr.vid]
    .filter(Boolean)
    .join(" ")
    .toLowerCase();
  const combined = `${textDesc} ${idVid}`;
  for (let i = 0; i < DANGEROUS_CLICK_WORDS.length; i += 1) {
    if (combined.indexOf(DANGEROUS_CLICK_WORDS[i].toLowerCase()) !== -1) {
      return true;
    }
  }
  for (let i = 0; i < OVERLAY_HOTAREA_TOKENS.length; i += 1) {
    if (combined.indexOf(OVERLAY_HOTAREA_TOKENS[i]) !== -1) {
      return true;
    }
  }
  return false;
}

/**
 * 评估点击偏移护栏（对应 spec §5.2）：
 * - 硬错误：求值失败、超出屏幕物理边界（合法节点外偏移不拦）、action 冲突或混带 swipeArg；
 * - 软警示：裸大容器锚点、|k|>1.5 节点外推、全屏/屏幕比例漂移、写死像素、缺少范围/可见/短冷却、
 *   边缘手势区（6%/5%）、落点命中危险 CTA 或广告热区。
 */
export function evaluatePositionGuardrails(input: {
  position: GkdPosition;
  snapshot: ParsedGkdSnapshot;
  anchorNode?: NormalizedSnapshotNode | null;
  rule?: Partial<RuleDraft>;
  group?: Partial<AppRuleDraft["groups"][number]>;
}): PositionGuardrailReport {
  const { position, snapshot, anchorNode, rule, group } = input;
  const anchor = detectPositionAnchor(position);
  const env = withDeterministicRandom(buildCoordinateEnv(snapshot, anchorNode));
  const hardErrors: string[] = [];
  const softWarnings: PositionSoftWarning[] = [];

  const rawEval = evaluateGkdPosition(position, env);
  let evaluation: GkdPositionEvaluation | null = null;
  if (!rawEval.ok) {
    hardErrors.push(`点击偏移坐标求值失败：${rawEval.error}`);
  } else {
    evaluation = { x: rawEval.x, y: rawEval.y, inBounds: rawEval.inBounds };
    if (!rawEval.inBounds) {
      hardErrors.push(
        `点击偏移落点越界：(${Math.round(rawEval.x)}, ${Math.round(rawEval.y)}) 超出屏幕 [0,${snapshot.screenWidth}] × [0,${snapshot.screenHeight}]`,
      );
    }
  }

  const ruleAction = rule?.action;
  if (
    ruleAction !== undefined &&
    ruleAction !== "clickCenter" &&
    ruleAction !== "longClickCenter"
  ) {
    hardErrors.push(
      `action "${ruleAction}" 与点击偏移 position 冲突：请改用 "clickCenter"（或 "longClickCenter"）或移除 position`,
    );
  }
  if (rule?.swipeArg !== undefined && rule?.swipeArg !== null) {
    hardErrors.push("点击偏移规则不能同时携带 swipeArg 滑动轨迹");
  }

  const selectors = collectRuleSelectors(rule);
  const effectiveActivityIds = (rule?.activityIds ?? group?.activityIds) as
    | string
    | string[]
    | undefined;
  const effectiveMatchTime = rule?.matchTime ?? group?.matchTime;
  const effectiveActionMaximum = rule?.actionMaximum ?? group?.actionMaximum;
  const effectiveActionCd = rule?.actionCd ?? group?.actionCd;
  const screenArea = snapshot.screenWidth * snapshot.screenHeight;

  // 1. 裸全屏/无特征大容器锚点
  if (anchorNode && screenArea > 0) {
    const areaRatio = nodeArea(anchorNode.attr) / screenArea;
    const hasNodeSemantic = Boolean(
      anchorNode.attr.text ||
        anchorNode.attr.desc ||
        anchorNode.attr.id ||
        anchorNode.attr.vid,
    );
    const hasSelectorSemantic =
      selectors.length > 0 && selectorsHaveSemanticFeature(selectors);
    if (areaRatio >= 0.35 && !hasNodeSemantic && !hasSelectorSemantic) {
      softWarnings.push({
        code: "bare-fullscreen-anchor",
        penalty: -24,
        label: "裸大容器锚点",
        reason:
          "锚点覆盖较大区域且缺少文字或资源 ID 特征约束，容易在正常页面误触，建议点「+ 加特征」或改选弹窗卡片/内部稳定节点。",
      });
    }
  }

  // 2. 节点外推倍率 |k| > 1.5
  if (
    anchor !== "screen" &&
    anchorNode &&
    anchorNode.attr.width > 0 &&
    anchorNode.attr.height > 0 &&
    evaluation
  ) {
    const w = anchorNode.attr.width;
    const h = anchorNode.attr.height;
    const hOutside =
      evaluation.x < anchorNode.attr.left
        ? anchorNode.attr.left - evaluation.x
        : evaluation.x > anchorNode.attr.right
          ? evaluation.x - anchorNode.attr.right
          : 0;
    const vOutside =
      evaluation.y < anchorNode.attr.top
        ? anchorNode.attr.top - evaluation.y
        : evaluation.y > anchorNode.attr.bottom
          ? evaluation.y - anchorNode.attr.bottom
          : 0;
    const vExpr = position.top !== undefined ? position.top : position.bottom;
    const hScale = hOutside / w;
    const vScale = vOutside / h;
    const vWidthScale = exprReferencesWidthOnly(vExpr) ? vOutside / w : 0;
    if (hScale > 1.5 || vScale > 1.5 || vWidthScale > 1.5) {
      softWarnings.push({
        code: "extreme-node-extrapolation",
        penalty: -14,
        label: "节点外推倍率过高",
        reason:
          "落点距离锚点节点边界超过自身尺寸 1.5 倍，大字体或不同 DPI 机型易漂移，建议改选更近或更大的弹窗卡片容器。",
      });
    }
  }

  // 3. 全屏拉伸容器居中弹窗漂移或 x/y 屏幕比例漂移
  if (anchor === "screen") {
    softWarnings.push({
      code: "fullscreen-or-screen-ratio-drift",
      penalty: -10,
      label: "屏幕比例跨机型易漂移",
      reason:
        "按屏幕比例（x/y）定位在小窗、分屏、折叠屏或不同宽高比机型上容易偏离，若页面存在稳定容器节点建议改用按节点偏移。",
    });
  } else if (
    anchorNode &&
    snapshot.screenWidth > 0 &&
    snapshot.screenHeight > 0 &&
    anchorNode.attr.width >= snapshot.screenWidth * 0.85 &&
    anchorNode.attr.height >= snapshot.screenHeight * 0.65 &&
    evaluation
  ) {
    const h = anchorNode.attr.height;
    const distTop = evaluation.y - anchorNode.attr.top;
    const distBottom = anchorNode.attr.bottom - evaluation.y;
    const minEdgeDist = Math.min(distTop, distBottom);
    const inMiddleBand = minEdgeDist > 0.18 * h;
    const vExpr = position.top !== undefined ? position.top : position.bottom;
    const nearEdgeWithHeight = minEdgeDist <= 0.35 * h && exprReferencesHeight(vExpr);
    if (inMiddleBand || nearEdgeWithHeight) {
      softWarnings.push({
        code: "fullscreen-or-screen-ratio-drift",
        penalty: -10,
        label: "全屏容器偏移跨屏易漂移",
        reason:
          "锚点为全屏拉伸容器，在 16:9 / 21:9 全面屏或平板上居中弹窗或按 height 定位容易点偏，建议优先改选弹窗卡片容器作为锚点。",
      });
    }
  }

  // 4. 屏幕轴写死绝对像素
  if (isHardcodedScreenPixelsForPosition(position)) {
    softWarnings.push({
      code: "hardcoded-pixel-coords",
      penalty: -8,
      label: "写死绝对像素坐标",
      reason:
        "屏幕轴坐标使用了写死的像素值，跨分辨率设备上落点可能偏离，建议改用 screenWidth / screenHeight 比例表达式。",
    });
  }

  // 5. 缺少 activityIds+matchTime / 缺 visibleToUser / 低冷却无次数上限
  if (!hasActivityScope(effectiveActivityIds) && effectiveMatchTime === undefined) {
    softWarnings.push({
      code: "missing-scope",
      penalty: -14,
      label: "缺少防误触范围",
      reason:
        "规则既没有限制 activityIds 也没有 matchTime，离开目标页面后可能在其他页面误点固定坐标。",
    });
  }

  if (!selectorsIncludeVisibleToUser(selectors)) {
    softWarnings.push({
      code: "missing-visible-to-user",
      penalty: -10,
      label: "选择器缺少可见节点限制",
      reason:
        "选择器未包含 visibleToUser=true，离屏缓存或底层残留节点可能导致盲点误触。",
    });
  }

  if (
    effectiveActionMaximum === undefined &&
    typeof effectiveActionCd === "number" &&
    effectiveActionCd < 800
  ) {
    softWarnings.push({
      code: "low-action-cd",
      penalty: -12,
      label: "冷却时间过短",
      reason:
        "未设置 actionMaximum 且 actionCd 小于 800ms，关闭动画未结束时可能连点穿透到底层页面。",
    });
  }

  // 6. 落点极贴屏幕边缘手势区（左右 6% / 顶底 5%）
  if (
    evaluation &&
    evaluation.inBounds &&
    isClickPointInSystemEdgeZone(
      evaluation.x,
      evaluation.y,
      snapshot.screenWidth,
      snapshot.screenHeight,
    )
  ) {
    softWarnings.push({
      code: "edge-gesture-zone",
      penalty: -8,
      label: "落点极贴屏幕边缘手势区",
      reason:
        "落点位于屏幕边缘手势区（左右 6% / 顶底 5%），可能被系统返回手势或状态栏拦截。",
    });
  }

  // 7. 落点 (evalX, evalY) 命中危险 CTA / 广告热区控件
  let evaluatedTargetNodeId: number | null = null;
  if (evaluation && evaluation.inBounds) {
    const targetPoint = {
      x: Math.round(evaluation.x),
      y: Math.round(evaluation.y),
    };
    const pick = pickNodeAtPoint(snapshot, targetPoint);
    if (pick) {
      evaluatedTargetNodeId = pick.pickedNode.id;
      let dangerousNode: NormalizedSnapshotNode | null = null;
      if (isDangerousPointTarget(snapshot, pick.pickedNode, anchorNode)) {
        dangerousNode = pick.pickedNode;
      } else if (
        pick.clickableAncestor &&
        (!anchorNode || pick.clickableAncestor.id !== anchorNode.id) &&
        screenArea > 0 &&
        nodeArea(pick.clickableAncestor.attr) / screenArea <= 0.25 &&
        isDangerousPointTarget(snapshot, pick.clickableAncestor, anchorNode)
      ) {
        dangerousNode = pick.clickableAncestor;
      }
      if (dangerousNode) {
        softWarnings.push({
          code: "dangerous-cta-at-point",
          penalty: -40,
          label: "落点命中危险 CTA 或广告热区",
          reason: `偏移落点 (${targetPoint.x}, ${targetPoint.y}) 命中疑似下载/领取/跳转或广告热区控件（${describeNodeShort(dangerousNode)}），请微调落点避开广告内容区。`,
        });
      }
    }
  }

  return {
    anchor,
    evaluation,
    evaluatedTargetNodeId,
    hardErrors,
    softWarnings,
  };
}

function formatPercent1(absRatio: number): string {
  const pct = absRatio * 100;
  if (!Number.isFinite(pct) || pct === 0) return "0%";
  const fixed = pct.toFixed(1);
  const trimmed = fixed.replace(/\.0$/, "");
  return `${trimmed === "-0" ? "0" : trimmed}%`;
}

function syntheticPositionEnv(anchor: "node" | "screen"): GkdCoordinateEnv {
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
      random: 0.5,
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
    random: 0.5,
  };
}

/**
 * 返回人话点击偏移摘要，如：
 * - "按节点 · 右外 5.6%, 上外 5.7%"
 * - "按屏幕 · 89.8%, 27.4%"
 * - "自定义表达式"
 */
export function formatPositionSummary(
  position: GkdPosition,
  snapshot?: ParsedGkdSnapshot | null,
  anchorNode?: NormalizedSnapshotNode | null,
): string {
  const anchor = detectPositionAnchor(position);
  if (anchor === "custom") {
    return "自定义表达式";
  }

  if (anchor === "screen") {
    const xRaw = position.x;
    const yRaw = position.y;
    if (xRaw === undefined || yRaw === undefined) return "自定义表达式";
    const hasRealScreen = Boolean(
      snapshot && snapshot.screenWidth > 0 && snapshot.screenHeight > 0,
    );
    const env = hasRealScreen
      ? withDeterministicRandom(buildCoordinateEnv(snapshot as ParsedGkdSnapshot, anchorNode))
      : syntheticPositionEnv("screen");
    const evalX = evaluateGkdCoordinateExpression(xRaw, env);
    const evalY = evaluateGkdCoordinateExpression(yRaw, env);
    if (!evalX.ok || !evalY.ok) return "自定义表达式";

    const formatScreenAxis = (
      raw: GkdCoordValue,
      value: number,
      dim: number,
    ): string => {
      if (!hasRealScreen && isPlainNumberCoord(raw)) {
        return `${Math.round(value)}px`;
      }
      const ratio = value / dim;
      const prefix = ratio < 0 ? "-" : "";
      return `${prefix}${formatPercent1(Math.abs(ratio))}`;
    };

    const xText = formatScreenAxis(xRaw, evalX.value, env.screenWidth);
    const yText = formatScreenAxis(yRaw, evalY.value, env.screenHeight);
    return `按屏幕 · ${xText}, ${yText}`;
  }

  const hKey: "left" | "right" = position.left !== undefined ? "left" : "right";
  const vKey: "top" | "bottom" = position.top !== undefined ? "top" : "bottom";
  const hRaw = position[hKey];
  const vRaw = position[vKey];
  if (hRaw === undefined || vRaw === undefined) return "自定义表达式";

  const hasRealAnchor = Boolean(
    anchorNode && anchorNode.attr.width > 0 && anchorNode.attr.height > 0,
  );
  const env: GkdCoordinateEnv = hasRealAnchor
    ? snapshot
      ? withDeterministicRandom(buildCoordinateEnv(snapshot, anchorNode))
      : {
          left: anchorNode!.attr.left,
          top: anchorNode!.attr.top,
          right: anchorNode!.attr.right,
          bottom: anchorNode!.attr.bottom,
          width: anchorNode!.attr.width,
          height: anchorNode!.attr.height,
          screenWidth: 1000,
          screenHeight: 1000,
          random: 0.5,
        }
    : syntheticPositionEnv("node");

  const evalH = evaluateGkdCoordinateExpression(hRaw, env);
  const evalV = evaluateGkdCoordinateExpression(vRaw, env);
  if (!evalH.ok || !evalV.ok) return "自定义表达式";

  const formatNodeAxis = (
    key: "left" | "right" | "top" | "bottom",
    raw: GkdCoordValue,
    value: number,
    axisSpan: number,
    denom: number,
  ): string => {
    const insideLabel =
      key === "left" ? "左" : key === "right" ? "右" : key === "top" ? "上" : "下";
    const nearOutLabel =
      key === "left"
        ? "左外"
        : key === "right"
          ? "右外"
          : key === "top"
            ? "上外"
            : "下外";
    const farOutLabel =
      key === "left"
        ? "右外"
        : key === "right"
          ? "左外"
          : key === "top"
            ? "下外"
            : "上外";

    if (!hasRealAnchor && isPlainNumberCoord(raw)) {
      if (value < 0) return `${nearOutLabel} ${Math.round(Math.abs(value))}px`;
      return `${insideLabel} ${Math.round(value)}px`;
    }

    if (value < 0) {
      return `${nearOutLabel} ${formatPercent1(Math.abs(value) / denom)}`;
    }
    if (value > axisSpan) {
      return `${farOutLabel} ${formatPercent1((value - axisSpan) / denom)}`;
    }
    return `${insideLabel} ${formatPercent1(value / denom)}`;
  };

  const hDenom = env.width;
  const vDenom = exprReferencesWidthOnly(vRaw) ? env.width : env.height;
  const hText = formatNodeAxis(hKey, hRaw, evalH.value, env.width, hDenom);
  const vText = formatNodeAxis(vKey, vRaw, evalV.value, env.height, vDenom);
  return `按节点 · ${hText}, ${vText}`;
}

/** 清洗 GkdPosition：仅保留 6 个坐标键中的非空值，去除 undefined / null 键。 */
export function cleanPositionKeys(position: GkdPosition): GkdPosition {
  const cleaned: GkdPosition = {};
  for (let i = 0; i < POSITION_KEYS.length; i += 1) {
    const key = POSITION_KEYS[i];
    const value = position[key];
    if (value !== undefined && value !== null) {
      cleaned[key] = value;
    }
  }
  return cleaned;
}

/**
 * 下发、测试、复制/导出前的统一点击偏移硬门禁：
 * 覆盖严格校验错误（含组级 position、action 冲突、null 键、非法表达式）与快照下求值/除零/屏幕越界。
 */
export function collectAppDraftPositionHardErrors(
  app: AppRuleDraft,
  snapshot?: ParsedGkdSnapshot | null,
  anchorNode?: NormalizedSnapshotNode | null,
): string[] {
  const hasPosition = app.groups.some((group) => {
    if (
      Object.prototype.hasOwnProperty.call(group, "position") &&
      group.position !== undefined
    ) {
      return true;
    }
    return group.rules.some(
      (rule) =>
        Object.prototype.hasOwnProperty.call(rule, "position") &&
        rule.position !== undefined,
    );
  });
  if (!hasPosition) return [];

  const errors: string[] = [];
  const pushUnique = (msg: string): void => {
    const trimmed = msg.trim();
    if (trimmed && !errors.includes(trimmed)) errors.push(trimmed);
  };

  const validation = validateAppRuleDraft(app, { strict: true });
  if (!validation.valid) {
    for (let i = 0; i < validation.issues.length; i += 1) {
      const issue = validation.issues[i];
      pushUnique(`${issue.path}: ${issue.message}`);
    }
  }

  if (snapshot) {
    for (let g = 0; g < app.groups.length; g += 1) {
      const group = app.groups[g];
      for (let r = 0; r < group.rules.length; r += 1) {
        const rule = group.rules[r];
        if (
          !rule.position ||
          typeof rule.position !== "object" ||
          Array.isArray(rule.position)
        ) {
          continue;
        }
        const report = evaluatePositionGuardrails({
          position: cleanPositionKeys(rule.position),
          snapshot,
          anchorNode: anchorNode ?? null,
          rule,
          group,
        });
        for (let e = 0; e < report.hardErrors.length; e += 1) {
          pushUnique(report.hardErrors[e]);
        }
      }
    }
  }

  return errors;
}
