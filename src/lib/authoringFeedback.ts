import type { AiFeedbackResult } from "./aiModel";

export type AuthoringFeedbackCategory =
  | "not-triggered"
  | "triggered-no-close"
  | "mistouch"
  | "swipe-no-effect"
  | "swipe-wrong-direction"
  | "swipe-loop"
  | "swipe-mistouch"
  | "position-no-trigger"
  | "position-false-trigger"
  | "position-off-target"
  | "position-no-effect"
  | "node-unavailable"
  | "static-unsatisfied"
  | "scope-or-timing-pending"
  | "other";

export type AuthoringFeedbackEvidence =
  | "user-observation"
  | "static-validation"
  | "unknown";

export interface AuthoringFeedbackInput {
  result: AuthoringFeedbackCategory | AiFeedbackResult | string;
  category?: AuthoringFeedbackCategory;
  note?: string;
  staticValidation?: "unsatisfied" | "partial" | "satisfied" | "unknown";
  diagnostics?: string[];
  limitations?: string[];
  knownLimitations?: string[];
  snapshotId?: number | string;
  appId?: string;
}

export interface AuthoringFeedbackDescription {
  category: AuthoringFeedbackCategory;
  legacyResult: Exclude<AiFeedbackResult, "success"> | "other";
  label: string;
  evidence: AuthoringFeedbackEvidence;
  confidence: "observed" | "unknown";
  reasons: string[];
  repairHint: string;
  note: string;
  snapshotId?: number | string;
  appId?: string;
  knownLimitations: string[];
}

const CATEGORIES = new Set<AuthoringFeedbackCategory>([
  "not-triggered",
  "triggered-no-close",
  "mistouch",
  "swipe-no-effect",
  "swipe-wrong-direction",
  "swipe-loop",
  "swipe-mistouch",
  "position-no-trigger",
  "position-false-trigger",
  "position-off-target",
  "position-no-effect",
  "node-unavailable",
  "static-unsatisfied",
  "scope-or-timing-pending",
  "other",
]);

export const LABELS: Record<AuthoringFeedbackCategory, string> = {
  "not-triggered": "未触发（用户观察）",
  "triggered-no-close": "触发但未关闭（用户观察）",
  mistouch: "误触（用户观察）",
  "swipe-no-effect": "触发了但没滑走（距离/时长/边缘问题）",
  "swipe-wrong-direction": "滑动方向反了或位置偏了",
  "swipe-loop": "反复狂滑停不下来",
  "swipe-mistouch": "误滑了正常页面",
  "position-no-trigger": "未触发（规则没匹配到锚点）",
  "position-false-trigger": "误触发了正常页面（锚点太宽泛）",
  "position-off-target": "触发了但点偏了（落点没对准目标）",
  "position-no-effect": "触发了但没点掉（疑似动画未稳/穿透连点或点击被遮挡）",
  "node-unavailable": "节点不可用",
  "static-unsatisfied": "静态条件不满足",
  "scope-or-timing-pending": "范围或时机待核对",
  other: "其他问题",
};

const REPAIR_HINTS: Record<AuthoringFeedbackCategory, string> = {
  "not-triggered": "重新测试并确认快照与当前页面一致。",
  "triggered-no-close": "检查动作和目标是否属于关闭控件。",
  mistouch: "缩窄 selector 并避开广告或跳转入口。",
  "swipe-no-effect": "检查滑动距离、duration、边缘手势拦截或补 actionDelay，可保留原触发选择器。",
  "swipe-wrong-direction": "对调或调整 swipeArg 起终点与坐标基准，可保留原触发选择器。",
  "swipe-loop": "补 [visibleToUser=true]、调大 actionCd（>=1200）或 actionDelay，必要时补 excludeMatches，可保留原触发选择器。",
  "swipe-mistouch": "缩窄 matches 并限制 activityIds，禁止重用原选择器。",
  "position-no-trigger": "锚点选择器未命中目标弹窗，必须更换 matches（避开动态属性），必要时改选同弹窗内更稳的锚点并重算 position。",
  "position-false-trigger": "锚点选择器过于宽泛导致误触正常页面，必须更换并收窄 matches（补弹窗业务文案、activityIds 与 [visibleToUser=true]），严禁重用原选择器。",
  "position-off-target": "锚点已验证命中，允许保留原锚点 matches；建议开启 GKD「轨迹提示」核对真机红点落点，集中修订规则级 position 并保持 action: \"clickCenter\"。",
  "position-no-effect": "锚点已验证命中，允许保留原锚点 matches；建议开启 GKD「轨迹提示」核对真机红点，集中调整 actionDelay / actionCd / matchRoot 或微调 position 避开遮挡，保持 action: \"clickCenter\"。",
  "node-unavailable": "重新抓取快照，并改用稳定的上下文。",
  "static-unsatisfied": "检查页面和 App 版本条件是否适用。",
  "scope-or-timing-pending": "核对 Activity、匹配窗口和冷却状态。",
  other: "补充症状、页面变化和是否误触。",
};

/** 真机核对点击偏移红点的轻量提示（TS + Kotlin 同构文案）。 */
export const POSITION_TRAIL_HINT =
  "真机核对提示：建议开启 GKD「轨迹提示」，测试一次即可直接看到真机点击红点是否落在关闭按钮上。";

const LEGACY_RESULTS = new Set<AuthoringFeedbackCategory>([
  "not-triggered",
  "triggered-no-close",
  "mistouch",
  "other",
]);

/**
 * 滑动手势类 / 防连滑类反馈：允许 AI 保留已命中的触发 matches 选择器，
 * 集中调 swipeArg（起终点/方向/时长）或 [visibleToUser=true]/actionCd/actionDelay。
 */
const SWIPE_GESTURE_OR_LOOP_CATEGORIES = new Set<AuthoringFeedbackCategory>([
  "swipe-no-effect",
  "swipe-wrong-direction",
  "swipe-loop",
]);

/** 判断该反馈是否属于「滑动手势或防连滑调参」问题（允许保留已验证命中的触发选择器）。 */
export function isSwipeGestureOrLoopFeedback(category: string): boolean {
  return SWIPE_GESTURE_OR_LOOP_CATEGORIES.has(category as AuthoringFeedbackCategory);
}

const POSITION_TRIGGER_OR_ANCHOR_CATEGORIES = new Set<AuthoringFeedbackCategory>([
  "position-no-trigger",
  "position-false-trigger",
]);

const POSITION_COORD_OR_TIMING_CATEGORIES = new Set<AuthoringFeedbackCategory>([
  "position-off-target",
  "position-no-effect",
]);

/** 判断该反馈是否属于点击偏移「触发/锚点类」失败（严禁复用原 matches）。 */
export function isPositionTriggerOrAnchorFeedback(category: string): boolean {
  return POSITION_TRIGGER_OR_ANCHOR_CATEGORIES.has(
    category as AuthoringFeedbackCategory,
  );
}

/** 判断该反馈是否属于点击偏移「坐标/时机类」失败（明确允许保留已验证命中的原锚点 matches）。 */
export function isPositionCoordOrTimingFeedback(category: string): boolean {
  return POSITION_COORD_OR_TIMING_CATEGORIES.has(
    category as AuthoringFeedbackCategory,
  );
}

/** 点击偏移模式下的结构化反馈选项（分根因：触发/锚点类 vs 坐标/时机类 vs 兜底）。 */
export const POSITION_FEEDBACK_OPTIONS: ReadonlyArray<{
  value: AuthoringFeedbackCategory;
  label: string;
  group: "trigger" | "position" | "fallback";
}> = [
  {
    value: "position-no-trigger",
    label: LABELS["position-no-trigger"],
    group: "trigger",
  },
  {
    value: "position-false-trigger",
    label: LABELS["position-false-trigger"],
    group: "trigger",
  },
  {
    value: "position-off-target",
    label: LABELS["position-off-target"],
    group: "position",
  },
  {
    value: "position-no-effect",
    label: LABELS["position-no-effect"],
    group: "position",
  },
  { value: "other", label: LABELS.other, group: "fallback" },
];

/**
 * 滑动模式下的失败反馈选项（供 M3 面板直接渲染）：
 * 触发类 not-triggered / swipe-mistouch / swipe-loop、手势类 swipe-no-effect / swipe-wrong-direction、兜底 other。
 */
export const SWIPE_FEEDBACK_OPTIONS: ReadonlyArray<{
  value: AuthoringFeedbackCategory;
  label: string;
  group: "trigger" | "gesture" | "fallback";
}> = [
  { value: "not-triggered", label: LABELS["not-triggered"], group: "trigger" },
  { value: "swipe-mistouch", label: LABELS["swipe-mistouch"], group: "trigger" },
  { value: "swipe-loop", label: LABELS["swipe-loop"], group: "trigger" },
  { value: "swipe-no-effect", label: LABELS["swipe-no-effect"], group: "gesture" },
  {
    value: "swipe-wrong-direction",
    label: LABELS["swipe-wrong-direction"],
    group: "gesture",
  },
  { value: "other", label: LABELS.other, group: "fallback" },
];

export function normalizeAuthoringFeedbackResult(
  value: string,
): AuthoringFeedbackCategory {
  return CATEGORIES.has(value as AuthoringFeedbackCategory)
    ? (value as AuthoringFeedbackCategory)
    : "other";
}

export function toLegacyFeedbackResult(
  result: AuthoringFeedbackCategory,
): Exclude<AiFeedbackResult, "success"> {
  return LEGACY_RESULTS.has(result)
    ? result as Exclude<AiFeedbackResult, "success">
    : "other";
}

export function classifyAuthoringFeedback(
  input: AuthoringFeedbackInput,
): AuthoringFeedbackDescription {
  const category = normalizeAuthoringFeedbackResult(input.category ?? input.result);
  const knownLimitations = unique([
    ...(input.knownLimitations ?? []),
    ...(input.limitations ?? []),
  ]);
  const reasons = unique([...(input.diagnostics ?? []), ...knownLimitations]);
  let evidence: AuthoringFeedbackEvidence = "user-observation";
  let confidence: "observed" | "unknown" = "observed";

  if (category === "static-unsatisfied" && input.staticValidation === "unsatisfied") {
    evidence = "static-validation";
  } else if (category === "static-unsatisfied" || category === "scope-or-timing-pending") {
    evidence = "unknown";
    confidence = "unknown";
  } else if (category === "not-triggered") {
    confidence = "unknown";
  }

  return {
    category,
    legacyResult: toLegacyFeedbackResult(category),
    label: LABELS[category],
    evidence,
    confidence,
    reasons,
    repairHint: REPAIR_HINTS[category],
    note: input.note?.trim() ?? "",
    snapshotId: input.snapshotId,
    appId: input.appId,
    knownLimitations,
  };
}

export function formatAuthoringFeedbackEvidence(
  evidence: AuthoringFeedbackEvidence,
): "用户反馈" | "快照验证" | "待核对" {
  return evidence === "user-observation"
    ? "用户反馈"
    : evidence === "static-validation"
      ? "快照验证"
      : "待核对";
}

export function formatAuthoringFeedbackPrompt(feedback: {
  description: AuthoringFeedbackDescription;
  staticValidation?: "unsatisfied" | "partial" | "satisfied" | "unknown";
}): string {
  const data = {
    result: feedback.description.category,
    label: feedback.description.label,
    evidence: feedback.description.evidence,
    confidence: feedback.description.confidence,
    userNote: feedback.description.note || null,
    snapshotId: feedback.description.snapshotId ?? null,
    appId: feedback.description.appId ?? null,
    staticValidation: feedback.staticValidation ?? null,
    reasons: feedback.description.reasons,
    knownLimitations: feedback.description.knownLimitations,
    repairHint: feedback.description.repairHint,
  };
  return [
    "testing feedback (structured):",
    JSON.stringify(data, null, 2),
    "user 备注只代表用户观察，不是已确认的根因。",
    "证据规则：user-observation 和「用户观察」只记录用户看到的现象；静态验证结果单独列出。没有设备运行日志时不要断言根因。",
    "AI revision contract: 不要因为规则内容不同就宣布修正版有效；修正版必须重新验证和测试。",
  ].join("\n");
}

function unique(items: string[]): string[] {
  return [...new Set(items.map((item) => item.trim()).filter(Boolean))];
}
