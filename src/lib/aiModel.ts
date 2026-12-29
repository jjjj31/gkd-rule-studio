/**
 * AI 模型集成。
 * 负责：profile 管理（多组 API 配置）、请求组装/发送/解析、测试连接、多模态降级、
 * 反馈循环（把测试结果发给 AI 让 AI 修正候选）。
 * 内置 AI 和外部 AI（粘贴模式）共用 parseAiCandidates 做正则提取。
 * @see helpPrompt.ts 单步 prompt 构建
 * @see inlineRuleTesting.ts AI session 存储与测试
 */
import JSON5 from "json5";
import type {
  AppRuleDraft,
  GkdPosition,
  GkdSwipeArg,
  RuleDraft,
} from "../types/ruleDraft";
import { enhancedFetch } from "./networkExtension";
import {
  POSITION_TRAIL_HINT,
  classifyAuthoringFeedback,
  formatAuthoringFeedbackPrompt,
  isPositionCoordOrTimingFeedback,
  isPositionTriggerOrAnchorFeedback,
  isSwipeGestureOrLoopFeedback,
  normalizeAuthoringFeedbackResult,
  type AuthoringFeedbackCategory,
} from "./authoringFeedback";
import {
  assertValidAppRuleDraft,
  validateAppRuleDraft,
  formatGkdRuleValidationIssues,
} from "./gkdRuleValidation";
import {
  getAiRuleOutputContract,
  getAiRuleOutputExample,
} from "./aiRuleContract";
import {
  readMirroredPref,
  removeMirroredPref,
  writeMirroredPref,
} from "./nativePrefs";
import { redactSecrets } from "./secretRedaction";

export type AiMode = "single" | "flow";

/** 思考档位：none 跟随服务端不主动发送，off 显式关闭，其余为强度。 */
export type AiThinkingLevel = "none" | "off" | "low" | "medium" | "high";

export const AI_THINKING_LEVEL_OPTIONS: ReadonlyArray<{
  value: AiThinkingLevel;
  label: string;
}> = [
  { value: "none", label: "跟随默认（不发送）" },
  { value: "off", label: "关闭思考" },
  { value: "low", label: "低" },
  { value: "medium", label: "中" },
  { value: "high", label: "高" },
];

export type AiMaxTokensField =
  | "auto"
  | "max_tokens"
  | "max_completion_tokens";

export type AiFeedbackResult =
  | "success"
  | "not-triggered"
  | "triggered-no-close"
  | "mistouch"
  | "swipe-no-effect"
  | "swipe-wrong-direction"
  | "swipe-loop"
  | "swipe-mistouch"
  | "other";

export interface AiModelConfig {
  baseURL: string;
  apiKey: string;
  model: string;
  temperature: number;
  timeoutMs: number;
  supportsMultimodal: boolean;
  thinkingLevel: AiThinkingLevel;
  /** 当前输出上限；遇 finish_reason=length 时尝试翻倍。 */
  maxTokens: number;
  /** 服务端拒收后学到的上限；0 表示尚未学到。 */
  maxTokensCeiling: number;
  /** 输出上限字段名；auto 按模型家族选择。 */
  maxTokensField: AiMaxTokensField;
  /** 服务端拒收思考参数后置为 true，后续请求不再发送思考字段。 */
  thinkingUnsupported: boolean;
}

export interface AiModelProfile {
  id: string;
  name: string;
  config: AiModelConfig;
}

export interface AiModelProfileStore {
  activeId: string;
  profiles: AiModelProfile[];
}

export interface AiChatMessage {
  role: "system" | "user" | "assistant";
  content: AiChatMessageContent;
}

export type AiChatMessageContent =
  | string
  | Array<
      | {
          type: "text";
          text: string;
        }
      | {
          type: "image_url";
          image_url: {
            url: string;
          };
        }
    >;

export interface AiRuleCandidate {
  id: string;
  title: string;
  summary: string;
  risk: string;
  app: AppRuleDraft;
  /** 画布原地微调前的 AI 原始滑动轨迹，供「恢复 AI 原轨迹」一键还原；可选，不破坏既有字段。 */
  originalSwipeArg?: GkdSwipeArg;
  /** 画布原地微调前的 AI 原始点击偏移坐标，供「恢复 AI 原坐标」一键还原；可选，不破坏既有字段。 */
  originalPosition?: GkdPosition;
}

type AppRuleGroup = AppRuleDraft["groups"][number];

/** 规则的有效动作：规则级优先，未写时继承规则组级。 */
function effectiveRuleAction(group: AppRuleGroup, rule: RuleDraft): string | undefined {
  return rule.action !== undefined ? rule.action : group.action;
}

/** 规则的有效 swipeArg：规则级优先，未写时继承规则组级。 */
function effectiveRuleSwipeArg(
  group: AppRuleGroup,
  rule: RuleDraft,
): GkdSwipeArg | undefined {
  return rule.swipeArg !== undefined ? rule.swipeArg : group.swipeArg;
}

function isSwipeRuleCandidate(group: AppRuleGroup, rule: RuleDraft): boolean {
  if (effectiveRuleAction(group, rule) === "swipe") return true;
  return effectiveRuleSwipeArg(group, rule) !== undefined;
}

/** 候选是否包含至少一条滑动规则（用于条件注入滑动契约/系统提示词）。 */
export function candidateHasSwipeRule(candidate: AiRuleCandidate): boolean {
  return candidate.app.groups.some((group) =>
    group.rules.some((rule) => isSwipeRuleCandidate(group, rule)),
  );
}

/** 判断一段 prompt 文本是否包含滑动规则标识（action: swipe 或 swipeArg 契约；避免点击偏移“与 swipeArg 互斥”误判）。 */
export function promptLooksLikeSwipe(text: string): boolean {
  return (
    /action\s*[:=]\s*["']?swipe\b/i.test(text) ||
    text.includes("GKD v1.13+ 滑动规则硬约束") ||
    text.includes("用户当前滑动轨迹参考") ||
    text.includes("【滑动规则】") ||
    /swipeArg\s*[:=]/.test(text)
  );
}

function isPositionRuleCandidate(group: AppRuleGroup, rule: RuleDraft): boolean {
  if (isSwipeRuleCandidate(group, rule)) return false;
  return (
    (rule.position !== undefined && rule.position !== null) ||
    (group.position !== undefined && group.position !== null)
  );
}

/** 候选是否包含至少一条非滑动的点击偏移规则（用于条件注入 position 契约与反馈选项）。 */
export function candidateHasPositionRule(candidate: AiRuleCandidate): boolean {
  return candidate.app.groups.some((group) =>
    group.rules.some((rule) => isPositionRuleCandidate(group, rule)),
  );
}

/** 判断一段 prompt 文本是否包含点击偏移规则标识（仅点击偏移模式文本会命中，普通点击/滑动零误报）。 */
export function promptLooksLikePosition(text: string): boolean {
  return (
    text.includes("GKD v1.13+ 点击偏移规则硬约束") ||
    text.includes("用户当前点击偏移参考") ||
    text.includes("【点击偏移规则】") ||
    text.includes("参考 position:")
  );
}

export interface CandidateSwipeSummary {
  action: string;
  swipeArg: GkdSwipeArg;
  actionCd: number | null;
  actionDelay: number | null;
}

/** 抽取候选中所有滑动规则的有效 action / swipeArg / actionCd / actionDelay 摘要。 */
export function collectCandidateSwipeSummaries(
  candidate: AiRuleCandidate,
): CandidateSwipeSummary[] {
  const summaries: CandidateSwipeSummary[] = [];
  for (const group of candidate.app.groups) {
    for (const rule of group.rules) {
      if (!isSwipeRuleCandidate(group, rule)) continue;
      const swipeArg = effectiveRuleSwipeArg(group, rule);
      if (!swipeArg) continue;
      const actionCd: number | null =
        rule.actionCd ??
        (rule as { cd?: number }).cd ??
        (group as { actionCd?: number }).actionCd ??
        null;
      const actionDelay: number | null =
        rule.actionDelay ??
        (rule as { delay?: number }).delay ??
        (group as { actionDelay?: number }).actionDelay ??
        null;
      summaries.push({
        action: effectiveRuleAction(group, rule) ?? "swipe",
        swipeArg,
        actionCd,
        actionDelay,
      });
    }
  }
  return summaries;
}

function findPrimarySwipeRuleIndex(
  candidate: AiRuleCandidate,
): { groupIndex: number; ruleIndex: number } | null {
  for (let g = 0; g < candidate.app.groups.length; g += 1) {
    const group = candidate.app.groups[g];
    for (let r = 0; r < group.rules.length; r += 1) {
      if (isSwipeRuleCandidate(group, group.rules[r])) {
        return { groupIndex: g, ruleIndex: r };
      }
    }
  }
  if (candidate.app.groups.length > 0 && candidate.app.groups[0].rules.length > 0) {
    return { groupIndex: 0, ruleIndex: 0 };
  }
  return null;
}

/**
 * 纯函数：在不改动 matches 的前提下，把候选主滑动规则的 action 置为 "swipe"、
 * swipeArg 更新为 nextSwipeArg 并移除 position，同时保留原轨迹 originalSwipeArg 以便恢复。
 */
export function overrideAiCandidateSwipeArg(
  candidate: AiRuleCandidate,
  nextSwipeArg: GkdSwipeArg,
): AiRuleCandidate {
  const target = findPrimarySwipeRuleIndex(candidate);
  if (!target) return candidate;
  const group = candidate.app.groups[target.groupIndex];
  const originalRule = group.rules[target.ruleIndex];
  const previousSwipeArg =
    originalRule.swipeArg !== undefined
      ? originalRule.swipeArg
      : group.swipeArg !== undefined
        ? group.swipeArg
        : undefined;

  const nextGroups = candidate.app.groups.map((grp, gIdx) => {
    if (gIdx !== target.groupIndex) return grp;
    return {
      ...grp,
      rules: grp.rules.map((rule, rIdx) => {
        if (rIdx !== target.ruleIndex) return rule;
        const nextRule: RuleDraft = {
          ...rule,
          action: "swipe",
          swipeArg: nextSwipeArg,
        };
        delete nextRule.position;
        return nextRule;
      }),
    };
  });

  return {
    ...candidate,
    app: { ...candidate.app, groups: nextGroups },
    originalSwipeArg: candidate.originalSwipeArg ?? previousSwipeArg,
  };
}

/**
 * 纯函数：把候选主滑动规则恢复为 AI 原始轨迹（若存在 originalSwipeArg）。
 * 保留 matches 与其它字段不变，仅在无原始轨迹时原样返回。
 */
export function restoreAiCandidateSwipeArg(candidate: AiRuleCandidate): AiRuleCandidate {
  if (!candidate.originalSwipeArg) return candidate;
  const target = findPrimarySwipeRuleIndex(candidate);
  if (!target) return candidate;
  const originalSwipeArg = candidate.originalSwipeArg;
  const nextGroups = candidate.app.groups.map((grp, gIdx) => {
    if (gIdx !== target.groupIndex) return grp;
    return {
      ...grp,
      rules: grp.rules.map((rule, rIdx) => {
        if (rIdx !== target.ruleIndex) return rule;
        return { ...rule, action: "swipe", swipeArg: originalSwipeArg };
      }),
    };
  });
  return { ...candidate, app: { ...candidate.app, groups: nextGroups } };
}

export interface CandidatePositionSummary {
  action: string;
  position: GkdPosition;
  actionDelay: number | null;
  actionCd: number | null;
  matchRoot: boolean | null;
}

function cleanCandidatePositionKeys(position: GkdPosition): GkdPosition {
  const cleaned: GkdPosition = {};
  const keys: readonly (keyof GkdPosition)[] = [
    "left",
    "top",
    "right",
    "bottom",
    "x",
    "y",
  ];
  for (let i = 0; i < keys.length; i += 1) {
    const key = keys[i];
    const value = position[key];
    if (value !== undefined && value !== null) {
      cleaned[key] = value;
    }
  }
  return cleaned;
}

/** 抽取候选中所有非滑动点击偏移规则的有效 action / position / actionDelay / actionCd / matchRoot 摘要。 */
export function collectCandidatePositionSummaries(
  candidate: AiRuleCandidate,
): CandidatePositionSummary[] {
  const summaries: CandidatePositionSummary[] = [];
  for (const group of candidate.app.groups) {
    for (const rule of group.rules) {
      if (isSwipeRuleCandidate(group, rule)) continue;
      const rawPos = rule.position ?? group.position;
      if (!rawPos) continue;
      const position = cleanCandidatePositionKeys(rawPos);
      if (Object.keys(position).length === 0) continue;
      const actionDelay: number | null =
        rule.actionDelay ??
        (rule as { delay?: number }).delay ??
        (group as { actionDelay?: number }).actionDelay ??
        (group as { delay?: number }).delay ??
        null;
      const actionCd: number | null =
        rule.actionCd ??
        (rule as { cd?: number }).cd ??
        (group as { actionCd?: number }).actionCd ??
        (group as { cd?: number }).cd ??
        null;
      const matchRoot: boolean | null =
        rule.matchRoot !== undefined
          ? rule.matchRoot
          : group.matchRoot !== undefined
            ? group.matchRoot
            : null;
      summaries.push({
        action: effectiveRuleAction(group, rule) ?? "clickCenter",
        position,
        actionDelay,
        actionCd,
        matchRoot,
      });
    }
  }
  return summaries;
}

function findPrimaryPositionRuleIndex(
  candidate: AiRuleCandidate,
): { groupIndex: number; ruleIndex: number } | null {
  for (let g = 0; g < candidate.app.groups.length; g += 1) {
    const group = candidate.app.groups[g];
    for (let r = 0; r < group.rules.length; r += 1) {
      if (isPositionRuleCandidate(group, group.rules[r])) {
        return { groupIndex: g, ruleIndex: r };
      }
    }
  }
  if (candidate.app.groups.length > 0 && candidate.app.groups[0].rules.length > 0) {
    return { groupIndex: 0, ruleIndex: 0 };
  }
  return null;
}

/**
 * 纯函数：在不改动 matches 的前提下，把候选主点击偏移规则的 action 置为 "clickCenter"（若原为 "longClickCenter" 则保留）、
 * 规则级 position 更新为 nextPosition 并清除 swipeArg（以及目标组历史组级 position），
 * 首次覆写时保存 originalPosition 以便一键恢复。
 */
export function overrideAiCandidatePosition(
  candidate: AiRuleCandidate,
  nextPosition: GkdPosition,
): AiRuleCandidate {
  const target = findPrimaryPositionRuleIndex(candidate);
  if (!target) return candidate;
  const group = candidate.app.groups[target.groupIndex];
  const originalRule = group.rules[target.ruleIndex];
  const rawPrevious =
    originalRule.position !== undefined && originalRule.position !== null
      ? originalRule.position
      : group.position !== undefined && group.position !== null
        ? group.position
        : undefined;
  const previousPosition = rawPrevious
    ? cleanCandidatePositionKeys(rawPrevious)
    : undefined;
  const cleanedNext = cleanCandidatePositionKeys(nextPosition);
  const resolvedAction =
    originalRule.action === "longClickCenter" || group.action === "longClickCenter"
      ? "longClickCenter"
      : "clickCenter";

  const nextGroups = candidate.app.groups.map((grp, gIdx) => {
    if (gIdx !== target.groupIndex) return grp;
    const nextGroup: AppRuleGroup = {
      ...grp,
      rules: grp.rules.map((rule, rIdx) => {
        if (rIdx !== target.ruleIndex) return rule;
        const nextRule: RuleDraft = {
          ...rule,
          action: resolvedAction,
          position: cleanedNext,
        };
        delete nextRule.swipeArg;
        return nextRule;
      }),
    };
    if (nextGroup.position !== undefined) {
      delete nextGroup.position;
    }
    return nextGroup;
  });

  return {
    ...candidate,
    app: { ...candidate.app, groups: nextGroups },
    originalPosition: candidate.originalPosition ?? previousPosition,
  };
}

/**
 * 纯函数：把候选主点击偏移规则恢复为 AI 原始坐标（若存在 originalPosition）。
 * 保留 matches 与其它字段不变，仅在无原始坐标时原样返回。
 */
export function restoreAiCandidatePosition(
  candidate: AiRuleCandidate,
): AiRuleCandidate {
  if (!candidate.originalPosition) return candidate;
  const target = findPrimaryPositionRuleIndex(candidate);
  if (!target) return candidate;
  const originalPosition = cleanCandidatePositionKeys(candidate.originalPosition);
  const group = candidate.app.groups[target.groupIndex];
  const originalRule = group.rules[target.ruleIndex];
  const resolvedAction =
    originalRule.action === "longClickCenter" || group.action === "longClickCenter"
      ? "longClickCenter"
      : "clickCenter";

  const nextGroups = candidate.app.groups.map((grp, gIdx) => {
    if (gIdx !== target.groupIndex) return grp;
    return {
      ...grp,
      rules: grp.rules.map((rule, rIdx) => {
        if (rIdx !== target.ruleIndex) return rule;
        const nextRule: RuleDraft = {
          ...rule,
          action: resolvedAction,
          position: originalPosition,
        };
        delete nextRule.swipeArg;
        return nextRule;
      }),
    };
  });
  return { ...candidate, app: { ...candidate.app, groups: nextGroups } };
}

/** AI 供应商连接状态 */
export type AiConnectionStatus =
  | { status: "unknown" }
  | { status: "testing" }
  | { status: "connected"; lastTested: number }
  | { status: "failed"; error: string; category: AiErrorCategory; lastTested: number };

export type AiErrorCategory =
  | "network"
  | "http"
  | "auth"
  | "parse"
  | "server"
  | "unknown";

export interface AiConnectionDiagnosis {
  category: AiErrorCategory;
  message: string;
  hint: string;
}

export interface BuildAiGenerateMessagesInput {
  mode: AiMode;
  prompt: string;
  imageUrl?: string;
  /** false 时跳过 compactPromptForAi 的行数/字符限制；仅用于全树实验。 */
  compactPrompt?: boolean;
}

export interface BuildAiFeedbackMessagesInput {
  mode: AiMode;
  originalPrompt: string;
  candidate: AiRuleCandidate;
  result: AiFeedbackResult | "flow-note";
  category?: AuthoringFeedbackCategory;
  note: string;
  imageUrl?: string;
  snapshotId?: number | string;
  appId?: string;
  staticValidation?: "unsatisfied" | "partial" | "satisfied" | "unknown";
  diagnostics?: string[];
  limitations?: string[];
  knownLimitations?: string[];
}

export interface AiCandidateFeedback {
  candidate: AiRuleCandidate;
  result: Exclude<AiFeedbackResult, "success"> | "flow-note";
  /** 精确分类；提供时优先于 legacy result，result 仅保留兼容。 */
  category?: AuthoringFeedbackCategory;
  note: string;
  snapshotId?: number | string;
  appId?: string;
  staticValidation?: "unsatisfied" | "partial" | "satisfied" | "unknown";
  diagnostics?: string[];
  knownLimitations?: string[];
}

export interface AiFeedbackHistoryItem {
  candidateId: string;
  title: string;
  result: string;
  note: string;
  selectors?: string[];
  /** 滑动/点击偏移候选回传：动作、swipeArg / position、延迟/冷却/matchRoot，便于下一轮精准调参。 */
  action?: string;
  swipeArg?: GkdSwipeArg;
  position?: GkdPosition;
  actionCd?: number;
  actionDelay?: number;
  matchRoot?: boolean;
}

export interface AiFeedbackHistoryRound {
  at: number;
  note: string;
  generation?: number;
  items?: AiFeedbackHistoryItem[];
}

export interface BuildAiBatchFeedbackMessagesInput {
  mode: AiMode;
  originalPrompt: string;
  feedbacks: AiCandidateFeedback[];
  imageUrl?: string;
  feedbackHistory?: AiFeedbackHistoryRound[];
}

export interface RequestAiCandidatesInput {
  config: AiModelConfig;
  messages: AiChatMessage[];
  onDebugLog?: (line: string) => void;
  /** 仅在请求成功后才回调，用于把自愈后的参数写回对应模型配置。 */
  onConfigAdjusted?: (patch: Partial<AiModelConfig>) => void;
}

export interface AiRequestPayload {
  url: string;
  body: string;
  headers: Record<string, string>;
  timeoutMs: number;
  promptChars: number;
  bodyChars: number;
}

export interface AiTokenUsage {
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
}

export interface AiRequestResult {
  candidates: AiRuleCandidate[];
  content: string;
  usage: AiTokenUsage | null;
  elapsedMs: number;
  promptChars: number;
  responseChars: number;
}

export class AiCandidateParseError extends Error {
  readonly content: string;
  readonly usage: AiTokenUsage | null;
  readonly elapsedMs: number;
  readonly promptChars: number;

  constructor(
    message: string,
    details: {
      content: string;
      usage: AiTokenUsage | null;
      elapsedMs: number;
      promptChars: number;
    },
  ) {
    super(message);
    this.name = "AiCandidateParseError";
    this.content = details.content;
    this.usage = details.usage;
    this.elapsedMs = details.elapsedMs;
    this.promptChars = details.promptChars;
  }
}

interface ChatCompletionResponse {
  choices?: Array<{
    finish_reason?: string;
    message?: {
      content?: string;
      reasoning_content?: string;
    };
    text?: string;
  }>;
  output_text?: string;
  content?: string;
  error?:
    | string
    | {
        message?: string;
        code?: string | number;
        type?: string;
        param?: string;
        detail?: string;
        error?: string;
      };
  message?: string;
  usage?: {
    prompt_tokens?: number;
    completion_tokens?: number;
    total_tokens?: number;
    input_tokens?: number;
    output_tokens?: number;
  };
}

const CONFIG_STORAGE_KEY = "gkd-rule-studio-ai-config";
const PROFILE_STORAGE_KEY = "gkd-rule-studio-ai-profiles";

const DEFAULT_CONFIG: AiModelConfig = {
  baseURL: "https://api.openai.com/v1",
  apiKey: "",
  model: "gpt-4.1-mini",
  temperature: 0.2,
  timeoutMs: 120000,
  supportsMultimodal: false,
  thinkingLevel: "none",
  maxTokens: 16384,
  maxTokensCeiling: 0,
  maxTokensField: "auto",
  thinkingUnsupported: false,
};

const MIN_GENERATION_TIMEOUT_MS = 120000;
const AI_DEFAULT_MAX_TOKENS = 16384;
const AI_FALLBACK_MAX_TOKENS = 8192;
const AI_MIN_MAX_TOKENS = 1024;
const AI_MAX_MAX_TOKENS = 131072;
const AI_MAX_SELF_HEAL_ATTEMPTS = 8;
const MAX_COMPACT_TREE_LINES = 65;
const MAX_COMPACT_FLOW_STEP_TREE_LINES = 35;
const MAX_COMPACT_PROMPT_CHARS = 18000;
const MIN_COMPACT_TREE_BUDGET_CHARS = 2800;

export function loadAiConfig(): AiModelConfig {
  const store = loadAiProfileStore();
  const active = getActiveAiProfile(store);
  if (active) return active.config;

  const raw = readMirroredPref(CONFIG_STORAGE_KEY);
  if (!raw) return DEFAULT_CONFIG;
  try {
    return normalizeAiConfig(JSON.parse(raw) as Partial<AiModelConfig>);
  } catch {
    return DEFAULT_CONFIG;
  }
}

export function saveAiConfig(config: AiModelConfig): void {
  const normalized = normalizeAiConfig(config);
  writeMirroredPref(CONFIG_STORAGE_KEY, JSON.stringify(normalized));
  saveAiProfileStore(upsertAiProfile(loadAiProfileStore(), createAiProfile(normalized)));
}

export function clearAiConfig(): void {
  removeMirroredPref(CONFIG_STORAGE_KEY);
  removeMirroredPref(PROFILE_STORAGE_KEY);
}

export function loadAiProfileStore(): AiModelProfileStore {
  const raw = readMirroredPref(PROFILE_STORAGE_KEY);
  if (raw) {
    try {
      return normalizeAiProfileStore(JSON.parse(raw) as Partial<AiModelProfileStore>);
    } catch {
      // Fall through to legacy config migration.
    }
  }

  const legacyRaw = readMirroredPref(CONFIG_STORAGE_KEY);
  if (!legacyRaw) {
    const profile = createAiProfile(DEFAULT_CONFIG);
    return { activeId: profile.id, profiles: [profile] };
  }

  try {
    const profile = createAiProfile(JSON.parse(legacyRaw) as Partial<AiModelConfig>);
    return { activeId: profile.id, profiles: [profile] };
  } catch {
    const profile = createAiProfile(DEFAULT_CONFIG);
    return { activeId: profile.id, profiles: [profile] };
  }
}

export function saveAiProfileStore(store: AiModelProfileStore): void {
  const normalized = normalizeAiProfileStore(store);
  writeMirroredPref(PROFILE_STORAGE_KEY, JSON.stringify(normalized));
  const active = getActiveAiProfile(normalized);
  if (active) {
    writeMirroredPref(CONFIG_STORAGE_KEY, JSON.stringify(active.config));
  }
}

export function createAiProfile(
  config: Partial<AiModelConfig>,
  name?: string,
  id = `ai-profile-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
): AiModelProfile {
  const normalized = normalizeAiConfig(config);
  return {
    id,
    name: normalizeAiProfileName(name, normalized),
    config: normalized,
  };
}

export function upsertAiProfile(
  store: AiModelProfileStore,
  profile: AiModelProfile,
  options: { activate?: boolean } = {},
): AiModelProfileStore {
  const normalizedProfile = normalizeAiProfile(profile);
  const activate = options.activate !== false;
  const nextProfiles = store.profiles.some((item) => item.id === normalizedProfile.id)
    ? store.profiles.map((item) =>
        item.id === normalizedProfile.id ? normalizedProfile : item,
      )
    : [...store.profiles, normalizedProfile];

  return normalizeAiProfileStore({
    activeId: activate
      ? normalizedProfile.id
      : store.activeId || normalizedProfile.id,
    profiles: nextProfiles,
  });
}

export function deleteAiProfile(
  store: AiModelProfileStore,
  profileId: string,
): AiModelProfileStore {
  const nextProfiles = store.profiles.filter((item) => item.id !== profileId);
  if (nextProfiles.length === 0) {
    const profile = createAiProfile(DEFAULT_CONFIG);
    return { activeId: profile.id, profiles: [profile] };
  }
  const activeId =
    store.activeId === profileId ? nextProfiles[0]?.id ?? "" : store.activeId;
  return normalizeAiProfileStore({ activeId, profiles: nextProfiles });
}

export function setActiveAiProfile(
  store: AiModelProfileStore,
  profileId: string,
): AiModelProfileStore {
  return normalizeAiProfileStore({
    ...store,
    activeId: profileId,
  });
}

export function getActiveAiProfile(
  store: AiModelProfileStore,
): AiModelProfile | null {
  return (
    store.profiles.find((profile) => profile.id === store.activeId) ??
    store.profiles[0] ??
    null
  );
}

export function normalizeAiConfig(input: Partial<AiModelConfig>): AiModelConfig {
  const baseURL =
    typeof input.baseURL === "string"
      ? input.baseURL.trim().replace(/\/+$/g, "")
      : DEFAULT_CONFIG.baseURL;
  const apiKey = typeof input.apiKey === "string" ? input.apiKey.trim() : "";
  const model =
    typeof input.model === "string" ? input.model.trim() : DEFAULT_CONFIG.model;
  const temperature =
    typeof input.temperature === "number" && Number.isFinite(input.temperature)
      ? Math.min(2, Math.max(0, input.temperature))
      : DEFAULT_CONFIG.temperature;
  const timeoutMs =
    typeof input.timeoutMs === "number" && Number.isFinite(input.timeoutMs)
      ? Math.min(300000, Math.max(5000, Math.round(input.timeoutMs)))
      : DEFAULT_CONFIG.timeoutMs;
  const supportsMultimodal = input.supportsMultimodal === true;
  const thinkingLevel: AiThinkingLevel =
    input.thinkingLevel === "none" ||
    input.thinkingLevel === "off" ||
    input.thinkingLevel === "low" ||
    input.thinkingLevel === "medium" ||
    input.thinkingLevel === "high"
      ? input.thinkingLevel
      : DEFAULT_CONFIG.thinkingLevel;
  const maxTokens = clampMaxTokens(
    typeof input.maxTokens === "number" && Number.isFinite(input.maxTokens)
      ? input.maxTokens
      : DEFAULT_CONFIG.maxTokens,
  );
  const maxTokensCeiling =
    typeof input.maxTokensCeiling === "number" &&
    Number.isFinite(input.maxTokensCeiling) &&
    input.maxTokensCeiling > 0
      ? clampMaxTokens(input.maxTokensCeiling)
      : 0;
  const maxTokensField: AiMaxTokensField =
    input.maxTokensField === "max_tokens" ||
    input.maxTokensField === "max_completion_tokens" ||
    input.maxTokensField === "auto"
      ? input.maxTokensField
      : DEFAULT_CONFIG.maxTokensField;
  const thinkingUnsupported = input.thinkingUnsupported === true;

  return {
    baseURL,
    apiKey,
    model,
    temperature,
    timeoutMs,
    supportsMultimodal,
    thinkingLevel,
    maxTokens,
    maxTokensCeiling,
    maxTokensField,
    thinkingUnsupported,
  };
}

function clampMaxTokens(value: number): number {
  return Math.min(
    AI_MAX_MAX_TOKENS,
    Math.max(AI_MIN_MAX_TOKENS, Math.round(value)),
  );
}

function effectiveMaxTokens(config: AiModelConfig): number {
  return config.maxTokensCeiling > 0
    ? Math.min(config.maxTokens, config.maxTokensCeiling)
    : config.maxTokens;
}

export function pickAiAutoTunePatch(
  patch: Partial<AiModelConfig>,
): Partial<AiModelConfig> {
  const result: Partial<AiModelConfig> = {};
  if (patch.maxTokens !== undefined) result.maxTokens = patch.maxTokens;
  if (patch.maxTokensCeiling !== undefined) {
    result.maxTokensCeiling = patch.maxTokensCeiling;
  }
  if (patch.maxTokensField !== undefined) {
    result.maxTokensField = patch.maxTokensField;
  }
  if (patch.thinkingUnsupported !== undefined) {
    result.thinkingUnsupported = patch.thinkingUnsupported;
  }
  return result;
}

export function isSameAiModelTarget(
  a: AiModelConfig,
  b: AiModelConfig,
): boolean {
  const normA = normalizeAiConfig(a);
  const normB = normalizeAiConfig(b);
  return normA.baseURL === normB.baseURL && normA.model === normB.model;
}

/**
 * 后台自适应调参持久化到目标档案：原地更新而不强切当前 activeId，并在目标改变时跳过写回。
 */
export function applyAiProfileAutoTune(
  store: AiModelProfileStore,
  targetProfileId: string,
  originConfig: AiModelConfig,
  patch: Partial<AiModelConfig>,
): {
  store: AiModelProfileStore;
  updatedProfile: AiModelProfile | null;
  skippedReason?: "empty-patch" | "profile-missing" | "target-changed";
} {
  const autoTunePatch = pickAiAutoTunePatch(patch);
  if (Object.keys(autoTunePatch).length === 0) {
    return { store, updatedProfile: null, skippedReason: "empty-patch" };
  }
  const targetProfile = store.profiles.find((item) => item.id === targetProfileId);
  if (!targetProfile) {
    return { store, updatedProfile: null, skippedReason: "profile-missing" };
  }
  if (!isSameAiModelTarget(targetProfile.config, originConfig)) {
    return { store, updatedProfile: null, skippedReason: "target-changed" };
  }
  const updatedProfile: AiModelProfile = {
    ...targetProfile,
    config: normalizeAiConfig({
      ...targetProfile.config,
      ...autoTunePatch,
    }),
  };
  return {
    store: upsertAiProfile(store, updatedProfile, { activate: false }),
    updatedProfile,
  };
}

/**
 * 保存配置弹窗草稿时合并持久档案：切换目标则重置自愈状态；目标未变则保留后台刚学会的自愈参数。
 */
export function mergeSavedAiProfileConfig(
  previous: AiModelConfig | undefined,
  draft: AiModelConfig,
): AiModelConfig {
  if (!previous) return normalizeAiConfig(draft);
  const prevNorm = normalizeAiConfig(previous);
  const next = withAiProfileModelChange(prevNorm, draft);
  if (next.baseURL !== prevNorm.baseURL || next.model !== prevNorm.model) {
    return next;
  }
  return normalizeAiConfig({
    ...next,
    maxTokens: prevNorm.maxTokens,
    maxTokensCeiling: prevNorm.maxTokensCeiling,
    maxTokensField: prevNorm.maxTokensField,
    thinkingUnsupported:
      next.thinkingLevel !== prevNorm.thinkingLevel
        ? false
        : prevNorm.thinkingUnsupported,
  });
}

/**
 * 用户改动 Base URL 或模型名时，旧的输出上限记忆不再可信，清空后重新试探。
 */
export function withAiProfileModelChange(
  previous: AiModelConfig,
  next: AiModelConfig,
): AiModelConfig {
  const normalized = normalizeAiConfig(next);
  const before = normalizeAiConfig(previous);
  if (
    normalized.baseURL !== before.baseURL ||
    normalized.model !== before.model
  ) {
    return {
      ...normalized,
      maxTokens: AI_DEFAULT_MAX_TOKENS,
      maxTokensCeiling: 0,
      maxTokensField: "auto",
      thinkingUnsupported: false,
    };
  }
  return normalized;
}

export function withAiGenerationTimeout(config: AiModelConfig): AiModelConfig {
  const normalized = normalizeAiConfig(config);
  return {
    ...normalized,
    timeoutMs: Math.max(normalized.timeoutMs, MIN_GENERATION_TIMEOUT_MS),
  };
}

const ZERO_WIDTH_PATTERN = /[\u200B-\u200D\u2060\uFEFF]/g;

function normalizeUrlCharacters(value: string): string {
  return value
    .replace(ZERO_WIDTH_PATTERN, "")
    .replace(/[\uFF01-\uFF5E]/g, (char) =>
      String.fromCharCode(char.charCodeAt(0) - 0xfee0),
    )
    .replace(/\u3000/g, " ")
    .trim();
}

function collapseDuplicateVersionSegments(path: string): string {
  return path.replace(/\/+(v\d+(?:beta)?)(?:\/+\1)+(?=\/|$)/gi, "/$1");
}

const VENDOR_BASE_PATHS: ReadonlyArray<{
  matches: (host: string) => boolean;
  path: string;
}> = [
  {
    matches: (host) => host === "open.bigmodel.cn",
    path: "/api/paas/v4",
  },
  {
    matches: (host) => host.endsWith(".volces.com") || host === "volces.com",
    path: "/api/v3",
  },
  {
    matches: (host) => host === "dashscope.aliyuncs.com",
    path: "/compatible-mode/v1",
  },
  {
    matches: (host) => host === "generativelanguage.googleapis.com",
    path: "/v1beta/openai",
  },
  {
    matches: (host) => host === "openrouter.ai" || host.endsWith(".openrouter.ai"),
    path: "/api/v1",
  },
  {
    matches: (host) => host === "api.groq.com",
    path: "/openai/v1",
  },
  {
    matches: (host) => host === "api.fireworks.ai",
    path: "/inference/v1",
  },
  {
    matches: (host) => host === "api.perplexity.ai",
    path: "",
  },
  {
    matches: (host) =>
      host === "api.openai.com" ||
      host === "api.deepseek.com" ||
      host === "api.moonshot.cn" ||
      host === "api.siliconflow.cn" ||
      host === "api.mistral.ai" ||
      host === "api.x.ai" ||
      host === "api.together.xyz",
    path: "/v1",
  },
];

/**
 * 清洗用户粘贴的 Base URL：全角/零宽字符、重复版本段、常见厂商默认路径。
 * 返回不带尾部斜杠、也不带 /chat/completions 的 Base URL。
 */
export function normalizeAiBaseUrl(baseURL: string): string {
  let value = normalizeUrlCharacters(baseURL);
  if (!value) return "";
  if (
    /^[a-z][a-z0-9+.-]*:\/\//i.test(value) &&
    !/^https?:\/\//i.test(value)
  ) {
    throw new Error("Base URL 仅支持 http(s) 协议");
  }
  if (!/^https?:\/\//i.test(value)) {
    const hostPart = value.startsWith("[")
      ? value.slice(1, value.indexOf("]"))
      : (value.split(/[/:?#]/)[0] ?? "");
    const isLocalHost =
      /^(?:localhost|127\.0\.0\.1|0\.0\.0\.0|::1)$/i.test(hostPart);
    value = `${isLocalHost ? "http" : "https"}://${value}`;
  }

  let url: URL;
  try {
    url = new URL(value);
  } catch {
    throw new Error("Base URL 格式不正确，请填写完整的 http(s) 地址");
  }

  const host = url.hostname.toLowerCase();
  let path = collapseDuplicateVersionSegments(
    url.pathname.replace(/\/{2,}/g, "/").replace(/\/+$/g, ""),
  );

  if (
    host === "api.anthropic.com" ||
    /(^|\/)anthropic(\/|$)/i.test(path) ||
    /\/messages$/i.test(path)
  ) {
    throw new Error(
      "检测到 Anthropic 原生接口路径（/messages 或 /anthropic）。本工具仅支持 OpenAI 兼容的 /chat/completions，请改填 .../v1 或服务商的 compatible-mode 地址。",
    );
  }
  if (/\/responses$/i.test(path)) {
    throw new Error(
      "检测到 OpenAI Responses 端点（/responses）。请把 Base URL 改为 .../v1，本工具使用 /chat/completions。",
    );
  }

  if (!path) {
    path = "/";
  }

  if (!/\/chat\/completions$/i.test(path)) {
    const vendor = VENDOR_BASE_PATHS.find((item) => item.matches(host));
    if (vendor) {
      if (path === "/") {
        path = vendor.path || "/";
      } else if (
        vendor.path &&
        /^\/(?:v\d+(?:beta)?|api|openai|compatible-mode)$/i.test(path)
      ) {
        path = vendor.path;
      }
    } else if (path === "/") {
      path = "/v1";
    }
  }

  path = collapseDuplicateVersionSegments(path);
  url.pathname = path;
  url.search = "";
  url.hash = "";
  return url.toString().replace(/\/+$/g, "");
}

export function buildChatCompletionsUrl(baseURL: string): string {
  const normalized = normalizeAiBaseUrl(baseURL);
  if (!normalized) return "";
  if (/\/chat\/completions$/i.test(normalized)) return normalized;
  return `${normalized}/chat/completions`;
}

export function buildAiModelsUrl(baseURL: string): string {
  const chatUrl = buildChatCompletionsUrl(baseURL);
  if (!chatUrl) return "";
  return chatUrl.replace(/\/chat\/completions$/i, "/models");
}

export type AiThinkingFamily =
  | "openai-reasoning"
  | "gemini"
  | "qwen"
  | "glm"
  | "unknown";

export const AI_THINKING_PARAM_KEYS = [
  "reasoning_effort",
  "thinking",
  "enable_thinking",
  "thinking_budget",
] as const;

export function detectAiThinkingFamily(model: string): AiThinkingFamily {
  const value = model.trim().toLowerCase();
  if (!value) return "unknown";
  if (/(^|[/:_-])(o1|o3|o4)(?:$|[-.])|gpt-5|gpt-6/.test(value)) {
    return "openai-reasoning";
  }
  if (/gemini-(?:2\.5|3|4)|gemini-(?:pro|flash)/.test(value)) {
    return "gemini";
  }
  if (/qwen(?:3|-3)|qwq|qvq/.test(value)) {
    return "qwen";
  }
  if (/glm-(?:4\.[5-9]|[5-9])|chatglm/.test(value)) {
    return "glm";
  }
  return "unknown";
}

/**
 * 只对高置信度模型家族翻译思考档位；未知模型不发送额外字段，避免 400。
 */
export function buildAiThinkingParams(
  model: string,
  level: AiThinkingLevel,
): Record<string, unknown> {
  if (level === "none") return {};
  const family = detectAiThinkingFamily(model);
  switch (family) {
    case "openai-reasoning":
      return { reasoning_effort: level === "off" ? "minimal" : level };
    case "gemini":
      return { reasoning_effort: level === "off" ? "none" : level };
    case "qwen":
      if (level === "off") return { enable_thinking: false };
      return {
        enable_thinking: true,
        thinking_budget:
          level === "low" ? 1024 : level === "medium" ? 4096 : 8192,
      };
    case "glm":
      return { thinking: { type: level === "off" ? "disabled" : "enabled" } };
    default:
      return {};
  }
}

export function resolveAiMaxTokensField(
  config: AiModelConfig,
): Exclude<AiMaxTokensField, "auto"> {
  if (
    config.maxTokensField === "max_tokens" ||
    config.maxTokensField === "max_completion_tokens"
  ) {
    return config.maxTokensField;
  }
  return detectAiThinkingFamily(config.model) === "openai-reasoning"
    ? "max_completion_tokens"
    : "max_tokens";
}

export function maskApiKey(apiKey: string): string {
  const value = apiKey.trim();
  if (!value) return "";
  if (value.length <= 8) return "****";
  return `${value.slice(0, 4)}...${value.slice(-4)}`;
}

const CONNECTION_STATUS_KEY = "gkd-rule-studio-ai-connection-status";

export function categorizeAiError(cause: unknown): AiConnectionDiagnosis {
  const message = cause instanceof Error ? cause.message : String(cause);
  const lower = message.toLowerCase();

  if (/finish_reason=length|输出被截断|输出上限/.test(message)) {
    return {
      category: "server",
      message,
      hint: "模型输出被截断，已尝试自动提高输出上限。若仍失败，请换用输出上限更高的模型或缩短 Prompt。",
    };
  }

  if (
    /(max_tokens|max_completion_tokens)/i.test(message) &&
    /(too large|unsupported|not support|invalid|maximum|exceed|limit)/i.test(message)
  ) {
    return {
      category: "http",
      message,
      hint: "服务端拒绝了当前输出上限，已自动回退并记住该模型的上限。若仍失败，请检查模型名是否支持 Chat Completions。",
    };
  }

  if (
    /(reasoning_effort|enable_thinking|thinking_budget|thinking)/i.test(message) &&
    /(unknown|unsupported|not support|invalid|unrecognized|不允许|不支持)/i.test(message)
  ) {
    return {
      category: "http",
      message,
      hint: "服务端不接受该思考参数，已自动改为不发送思考字段并记住。可尝试把思考档位设为「跟随默认」。",
    };
  }

  // API Key 问题
  if (
    lower.includes("api key") ||
    lower.includes("apikey") ||
    lower.includes("invalid key") ||
    lower.includes("unauthorized") ||
    lower.includes("403") ||
    lower.includes("401")
  ) {
    return { category: "auth", message, hint: "API Key 无效或被拒绝，请检查是否填写正确。某些服务商需要添加 sk- 前缀。" };
  }

  // HTTP 错误（除 auth 外的 4xx/5xx）
  if (
    lower.includes("404") ||
    lower.includes("not found") ||
    lower.includes("500") ||
    lower.includes("502") ||
    lower.includes("503") ||
    lower.includes("service unavailable")
  ) {
    if (lower.includes("404") || lower.includes("not found")) {
      return { category: "http", message, hint: "接口地址不存在（HTTP 404），检查 Base URL 路径。常见问题：缺少 /v1/ 路径段。" };
    }
    return { category: "server", message, hint: "服务端返回了错误响应，请稍后重试或检查模型是否可用。" };
  }

  if (
    lower.includes("400") ||
    lower.includes("bad request") ||
    lower.includes("invalid_request_error")
  ) {
    return {
      category: "http",
      message,
      hint: "服务端拒绝了请求（HTTP 400）。上方已附响应体原文；请检查 Base URL、模型名、思考档位与账号权限。",
    };
  }

  if (lower.includes("429") || lower.includes("rate limit") || lower.includes("too many requests")) {
    return {
      category: "server",
      message,
      hint: "请求过于频繁或额度不足（HTTP 429），请稍后重试或检查账号额度。",
    };
  }

  // 超时
  if (
    lower.includes("timeout") ||
    lower.includes("timed out") ||
    lower.includes("请求超时")
  ) {
    return { category: "network", message, hint: "请求超时，模型响应过慢或网络不稳定。可增大超时时间，或换用响应更快的模型。" };
  }

  // 网络错误
  if (
    lower.includes("network") ||
    lower.includes("econnrefused") ||
    lower.includes("econnreset") ||
    lower.includes("enotfound") ||
    lower.includes("fetch failed") ||
    lower.includes("abort") ||
    lower.includes("socket")
  ) {
    return { category: "network", message, hint: "网络连接失败，请检查设备网络和 Base URL 是否正确。若在手机上使用，确认手机能访问该地址。" };
  }

  // 解析错误
  if (
    lower.includes("parse") ||
    lower.includes("json") ||
    lower.includes("json5")
  ) {
    return { category: "parse", message, hint: "AI 返回内容格式异常，不是有效的 JSON5 规则。可在调试日志中查看原始响应，或重试生成。" };
  }

  // 多模态/图片不支持
  if (
    lower.includes("image_url") ||
    lower.includes("multimodal") ||
    lower.includes("vision") ||
    lower.includes("not support") ||
    lower.includes("unsupported")
  ) {
    return { category: "server", message, hint: "当前模型不支持图片识别（多模态），已自动降级为纯文本重试。可换用支持多模态的模型。" };
  }

  return { category: "unknown", message, hint: "未知错误，请查看调试日志获取详细信息。" };
}

export function saveConnectionStatus(status: AiConnectionStatus): void {
  try {
    localStorage.setItem(CONNECTION_STATUS_KEY, JSON.stringify(status));
  } catch {
    // 静默失败
  }
}

export function loadConnectionStatus(): AiConnectionStatus {
  try {
    const raw = localStorage.getItem(CONNECTION_STATUS_KEY);
    if (!raw) return { status: "unknown" };
    return JSON.parse(raw) as AiConnectionStatus;
  } catch {
    return { status: "unknown" };
  }
}

export function buildAiGenerateMessages({
  mode,
  prompt,
  imageUrl,
  compactPrompt = true,
}: BuildAiGenerateMessagesInput): AiChatMessage[] {
  const promptForAi = compactPrompt ? compactPromptForAi(prompt) : prompt;
  const userText = [
    mode === "flow" ? "请生成多步骤流程规则候选。" : "请生成单步规则候选。",
    "候选必须按诊断矩阵覆盖不同失败原因，不要只改标题或重复同一种 selector。",
    imageUrl
      ? "已附带当前快照截图，请结合截图视觉位置、节点树和候选 selector 判断真实按钮层。"
      : "",
    "下面是工具生成的关键上下文 prompt：",
    promptForAi,
  ]
    .filter(Boolean)
    .join("\n\n");
  return [
    {
      role: "system",
      content: buildSystemPrompt(
        mode,
        promptLooksLikeSwipe(prompt),
        promptLooksLikePosition(prompt),
      ),
    },
    {
      role: "user",
      content: buildUserContent(userText, imageUrl),
    },
  ];
}

export function buildAiAutoRepairMessages({
  originalPrompt,
  failurePrompt,
  imageUrl,
}: {
  originalPrompt: string;
  failurePrompt: string;
  imageUrl?: string;
}): AiChatMessage[] {
  const userText = [
    "上一轮候选未能直接通过本地静态快照验靶或稳定性检查，请严格对照下面的失败诊断直接修正并重新返回 2-3 个候选。",
    imageUrl ? "已附带当前快照截图，请结合视觉布局和同屏文案锚点修正。" : "",
    "",
    failurePrompt,
    "",
    "原始快照上下文参考：",
    compactPromptForAi(originalPrompt),
    "",
    "重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。",
  ]
    .filter((line) => line !== "")
    .join("\n");
  const combined = `${originalPrompt}\n${failurePrompt}`;
  return [
    {
      role: "system",
      content: buildSystemPrompt(
        "single",
        promptLooksLikeSwipe(combined),
        promptLooksLikePosition(combined),
      ),
    },
    {
      role: "user",
      content: buildUserContent(userText, imageUrl),
    },
  ];
}

export function buildAiFeedbackMessages({
  mode,
  originalPrompt,
  candidate,
  result,
  category,
  note,
  imageUrl,
  snapshotId,
  appId,
  staticValidation,
  diagnostics,
  limitations,
  knownLimitations,
}: BuildAiFeedbackMessagesInput): AiChatMessage[] {
  const feedback = formatAuthoringFeedbackPrompt({
    description: classifyAuthoringFeedback({
      result,
      category,
      note,
      staticValidation,
      diagnostics,
      limitations,
      knownLimitations,
      snapshotId,
      appId,
    }),
    staticValidation,
  });
  const userText = [
    mode === "flow"
      ? "用户测试了一个流程规则候选，请根据反馈修正并重新给出 1-3 个候选。"
      : "用户测试了一个单步规则候选，请根据反馈修正并重新给出 1-3 个候选。",
    imageUrl ? "已附带当前会话截图，请结合截图和测试反馈修正规则。" : "",
    "",
    "原始上下文：",
    compactPromptForAi(originalPrompt),
    "",
    "上次 AI 候选：",
    JSON5.stringify(candidate, null, 2),
    "",
    "测试结果：",
    normalizeAuthoringFeedbackResult(category ?? result),
    feedback,
    "",
    "用户补充说明：",
    note.trim() || "-",
    "",
    "重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。",
  ]
    .filter((line) => line !== "")
    .join("\n");
  return [
    {
      role: "system",
      content: buildSystemPrompt(
        mode,
        candidateHasSwipeRule(candidate) || promptLooksLikeSwipe(originalPrompt),
        candidateHasPositionRule(candidate) ||
          promptLooksLikePosition(originalPrompt) ||
          isPositionCoordOrTimingFeedback(String(category ?? result)) ||
          isPositionTriggerOrAnchorFeedback(String(category ?? result)),
      ),
    },
    {
      role: "user",
      content: buildUserContent(userText, imageUrl),
    },
  ];
}

export function buildAiBatchFeedbackMessages({
  mode,
  originalPrompt,
  feedbacks,
  imageUrl,
  feedbackHistory,
}: BuildAiBatchFeedbackMessagesInput): AiChatMessage[] {
  const historyLines = formatFeedbackHistoryForPrompt(feedbackHistory);
  const hasGestureOrLoopFeedback = feedbacks.some((feedback) =>
    isSwipeGestureOrLoopFeedback(String(feedback.category ?? feedback.result)),
  );
  const hasPositionCoordFeedback = feedbacks.some((feedback) =>
    isPositionCoordOrTimingFeedback(String(feedback.category ?? feedback.result)),
  );
  const involvesPositionFeedback =
    hasPositionCoordFeedback ||
    feedbacks.some(
      (feedback) =>
        candidateHasPositionRule(feedback.candidate) ||
        isPositionTriggerOrAnchorFeedback(
          String(feedback.category ?? feedback.result),
        ),
    ) ||
    promptLooksLikePosition(originalPrompt);

  let selectorConstraintLine: string;
  if (hasGestureOrLoopFeedback && hasPositionCoordFeedback) {
    selectorConstraintLine =
      "重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。本轮返回的每个候选都必须是针对最新反馈修正后的新方案：对于“未触发/误触”类失败严禁原样返回失败 selector；对于滑动手势/防连滑失败允许保留已验证命中的触发 matches 并重点调 swipeArg/冷却；对于点击偏移“点偏了/没点掉”失败允许保留已验证命中的原锚点 matches，重点修订规则级 position 或 actionDelay/actionCd/matchRoot。";
  } else if (hasPositionCoordFeedback) {
    selectorConstraintLine =
      "重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。本轮返回的每个候选都必须是针对最新反馈修正后的新方案：对于点击偏移“未触发/误触发正常页面”类失败严禁原样返回失败 selector；对于“触发了但点偏了/没点掉”类失败，明确允许保留已验证命中的原锚点 matches，集中修订规则级 position 或 actionDelay/actionCd/matchRoot（保持 action: \"clickCenter\"）。";
  } else if (hasGestureOrLoopFeedback) {
    selectorConstraintLine =
      "重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。本轮返回的每个候选都必须是针对最新反馈修正后的新方案：对于“未触发/误滑”类失败严禁原样返回失败 selector；对于“手势未滑走/方向位置偏移/反复狂滑”类失败，允许保留已验证命中的触发 matches，集中调整 swipeArg（起终点/方向/时长）或 [visibleToUser=true]/actionCd/actionDelay。";
  } else {
    selectorConstraintLine =
      "重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。本轮返回的每个候选都必须是针对最新反馈修正后的新方案，严禁原样返回上一轮或历史轮次已被反馈失败的 selector。";
  }

  const userText = [
    mode === "flow"
      ? "用户批量测试了多个流程规则候选，请根据所有反馈修正并重新给出 1-3 个候选。"
      : "用户批量测试了多个单步规则候选，请根据所有反馈修正并重新给出 1-3 个候选。",
    imageUrl ? "已附带当前会话截图，请结合截图和批量测试反馈修正规则。" : "",
    "",
    "原始上下文：",
    compactPromptForAi(originalPrompt),
    ...(historyLines ? ["", historyLines] : []),
    "",
    selectorConstraintLine,
    ...(involvesPositionFeedback ? [POSITION_TRAIL_HINT] : []),
    "",
    "本轮批量测试反馈：",
    JSON5.stringify(
      feedbacks.map((feedback) => ({
        candidateId: feedback.candidate.id,
        title: feedback.candidate.title,
        result: normalizeAuthoringFeedbackResult(feedback.category ?? feedback.result),
        note: feedback.note.trim() || "-",
        summary: formatAuthoringFeedbackPrompt({
          description: classifyAuthoringFeedback(feedback),
          staticValidation: feedback.staticValidation,
        }),
        candidate: feedback.candidate,
      })),
      null,
      2,
    ),
  ]
    .filter((line) => line !== "")
    .join("\n");
  return [
    {
      role: "system",
      content: buildSystemPrompt(
        mode,
        feedbacks.some((feedback) => candidateHasSwipeRule(feedback.candidate)) ||
          promptLooksLikeSwipe(originalPrompt),
        involvesPositionFeedback,
      ),
    },
    {
      role: "user",
      content: buildUserContent(userText, imageUrl),
    },
  ];
}

export function formatFeedbackHistoryForPrompt(
  feedbackHistory: AiFeedbackHistoryRound[] | undefined,
): string {
  if (!feedbackHistory || feedbackHistory.length === 0) return "";
  const anyGestureOrLoop = feedbackHistory.some((round) =>
    (round.items ?? []).some((item) => isSwipeGestureOrLoopFeedback(item.result)),
  );
  const anyPositionCoordOrTiming = feedbackHistory.some((round) =>
    (round.items ?? []).some((item) => isPositionCoordOrTimingFeedback(item.result)),
  );
  const lines = feedbackHistory.map((round, index) => {
    const roundNum = round.generation ?? index + 1;
    if (round.items && round.items.length > 0) {
      const details = round.items
        .map((item) => {
          const selectors =
            item.selectors && item.selectors.length > 0
              ? `（已失败 selector: ${item.selectors.join(" && ")}）`
              : "";
          const noteText = item.note?.trim() ? `，备注：${item.note.trim()}` : "";
          const paramDetail = formatHistoryRuleParamsDetail(item);
          const selectorPolicy = isTriggerOrMistouchFeedback(item.result)
            ? "（触发/锚点类：必须更换已失败的 selector）"
            : isPositionCoordOrTimingFeedback(item.result)
              ? "（坐标/时机类：允许保留已验证命中的原锚点 matches，重点调 position / actionDelay / actionCd / matchRoot）"
              : isSwipeGestureOrLoopFeedback(item.result)
                ? "（手势/防连滑类：允许保留已验证命中的 matches，重点调 swipeArg / 可见性 / 冷却）"
                : "";
          return `  - ${item.title}: ${item.result}${paramDetail}${selectors}${noteText}${selectorPolicy}`;
        })
        .join("\n");
      return `第 ${roundNum} 轮历史反馈：\n${details}`;
    }
    return `第 ${roundNum} 轮历史反馈：${round.note}`;
  });
  let headerLine: string;
  if (anyGestureOrLoop && anyPositionCoordOrTiming) {
    headerLine =
      "历史轮次失败记录（触发/误触类失败须更换 selector；滑动手势/防连滑类允许保留 matches 调 swipeArg/冷却；点击偏移坐标/时机类允许保留已验证命中的原锚点 matches，重点调 position / actionDelay / actionCd / matchRoot）：";
  } else if (anyPositionCoordOrTiming) {
    headerLine =
      "历史轮次失败记录（触发/锚点类失败须更换 selector；点击偏移坐标/时机类失败允许保留已验证命中的原锚点 matches，重点调整规则级 position / actionDelay / actionCd / matchRoot）：";
  } else if (anyGestureOrLoop) {
    headerLine =
      "历史轮次失败记录（触发/误触类失败须更换 selector；滑动手势或防连滑类失败允许保留已验证命中的 matches，重点调整 swipeArg、[visibleToUser=true]、actionCd/actionDelay）：";
  } else {
    headerLine =
      "历史轮次失败记录（严禁重复以下已被真机测试证实失败的 selector 或方案）：";
  }
  return [headerLine, ...lines].join("\n");
}

function formatHistoryRuleParamsDetail(item: AiFeedbackHistoryItem): string {
  const parts: string[] = [];
  if (item.action) parts.push(`action=${item.action}`);
  if (item.swipeArg) parts.push(`swipeArg=${JSON.stringify(item.swipeArg)}`);
  if (item.position) {
    parts.push(`position=${JSON.stringify(cleanCandidatePositionKeys(item.position))}`);
  }
  if (typeof item.actionDelay === "number") parts.push(`actionDelay=${item.actionDelay}`);
  if (typeof item.actionCd === "number") parts.push(`actionCd=${item.actionCd}`);
  if (typeof item.matchRoot === "boolean") parts.push(`matchRoot=${item.matchRoot}`);
  return parts.length > 0 ? `｜${parts.join(" ")}` : "";
}

function isTriggerOrMistouchFeedback(category: string): boolean {
  return (
    category === "not-triggered" ||
    category === "mistouch" ||
    category === "swipe-mistouch" ||
    isPositionTriggerOrAnchorFeedback(category)
  );
}

export function compactPromptForAi(prompt: string): string {
  if (isFlowHelpPrompt(prompt)) {
    return compactFlowPromptForAi(prompt);
  }

  const [rawBeforeTree, treeExcerpt, afterTree] = splitPromptTreeExcerpt(prompt);
  // 内置 AI 的 system 消息已包含完整 AI_RULE_OUTPUT_CONTRACT 与 AI_RULE_OUTPUT_EXAMPLE，
  // 去掉 user 消息中的重复契约块与外部专用测试反馈格式，腾出空间给目标节点树。
  const strippedBeforeTree = stripRedundantExternalSections(rawBeforeTree);
  const compactLines = compactPromptLines(strippedBeforeTree);
  if (treeExcerpt.length === 0) {
    if (afterTree.length > 0) {
      compactLines.push("", ...afterTree);
    }
    return limitCompactPromptChars(compactLines.join("\n").trim());
  }

  const pickedNodeToken = extractPickedNodeToken(rawBeforeTree);
  const keptTreeLines = selectTreeWindowLines(
    treeExcerpt,
    MAX_COMPACT_TREE_LINES,
    pickedNodeToken,
  );
  const omittedByLineLimit = treeExcerpt.length - keptTreeLines.length;
  let headerText = compactLines.join("\n").trim();
  const tailText = afterTree.length > 0 ? `\n\n${afterTree.join("\n")}` : "";
  const treeHeader = `\n\n节点树摘要（目标相关节选，最多 ${MAX_COMPACT_TREE_LINES} 行，用于判断父子层、遮罩层和真实按钮层）：\n`;

  const omittedNoteReserve = 48;
  const desiredTreeChars = Math.min(
    MIN_COMPACT_TREE_BUDGET_CHARS,
    keptTreeLines.reduce((sum, line) => sum + line.length + 1, 0),
  );
  let availableForTree =
    MAX_COMPACT_PROMPT_CHARS - headerText.length - treeHeader.length - tailText.length - omittedNoteReserve;

  if (availableForTree < desiredTreeChars) {
    headerText = compressRedundantHeaderSections(
      headerText,
      desiredTreeChars - availableForTree,
    );
    availableForTree =
      MAX_COMPACT_PROMPT_CHARS - headerText.length - treeHeader.length - tailText.length - omittedNoteReserve;
  }

  if (availableForTree < Math.min(1200, desiredTreeChars)) {
    const minTreeNeed = Math.min(1800, desiredTreeChars);
    const maxHeaderChars = Math.max(
      400,
      MAX_COMPACT_PROMPT_CHARS - treeHeader.length - tailText.length - minTreeNeed - omittedNoteReserve,
    );
    headerText = trimHeaderPreservingCriticalFacts(headerText, maxHeaderChars);
    availableForTree =
      MAX_COMPACT_PROMPT_CHARS - headerText.length - treeHeader.length - tailText.length - omittedNoteReserve;
  }

  const fittedTreeLines = fitTreeLinesWithinBudget(
    keptTreeLines,
    Math.max(0, availableForTree),
    pickedNodeToken,
  );

  const totalOmitted = omittedByLineLimit + (keptTreeLines.length - fittedTreeLines.length);
  const omittedNote =
    totalOmitted > 0 ? `\n... 已省略 ${totalOmitted} 行节点树摘要` : "";

  const assembled = `${headerText}${treeHeader}${fittedTreeLines.join("\n")}${omittedNote}${tailText}`.trim();
  return limitCompactPromptChars(assembled);
}

function isFlowHelpPrompt(prompt: string): boolean {
  return (
    prompt.includes("- 当前步骤节点树摘要：") ||
    /\n步骤\s+\d+：/.test(prompt)
  );
}

function compactFlowPromptForAi(prompt: string): string {
  const cleaned = stripRedundantExternalSections(prompt);
  const segments = cleaned.split(/(?=\n步骤\s+\d+：)/);
  if (segments.length <= 1) {
    return limitCompactPromptChars(compactPromptLines(cleaned).join("\n").trim());
  }

  let preamble = compactPromptLines(segments[0] ?? "").join("\n").trim();
  const parsedSteps = segments.slice(1).map((segment) => {
    const marker = "\n- 当前步骤节点树摘要：";
    const markerIdx = segment.indexOf(marker);
    if (markerIdx < 0) {
      return {
        header: compactPromptLines(segment).join("\n").trim(),
        treeLines: [] as string[],
        pickedToken: extractPickedNodeToken(segment),
      };
    }
    const header = compactPromptLines(segment.slice(0, markerIdx)).join("\n").trim();
    const rawTree = segment.slice(markerIdx + marker.length);
    const treeLines = rawTree
      .split(/\r?\n/)
      .map((line) => line.trimEnd())
      .filter((line) => line.trim().length > 0);
    return {
      header,
      treeLines,
      pickedToken: extractPickedNodeToken(header),
    };
  });

  const stepsWithTreesCount = parsedSteps.filter((s) => s.treeLines.length > 0).length;
  const separatorOverhead = (parsedSteps.length + (preamble ? 1 : 0)) * 2;
  const treeWrapperOverhead = stepsWithTreesCount * 64;
  const fixedOverhead = separatorOverhead + treeWrapperOverhead + 32;

  const computeAvailableForTrees = () => {
    const headersLen = parsedSteps.reduce((sum, s) => sum + s.header.length, 0);
    return MAX_COMPACT_PROMPT_CHARS - preamble.length - headersLen - fixedOverhead;
  };

  const comfortablePerStepTree = 360;
  const minimumPerStepTree = 200;

  if (
    stepsWithTreesCount > 0 &&
    computeAvailableForTrees() < stepsWithTreesCount * comfortablePerStepTree
  ) {
    preamble = compactFlowPreamble(preamble);
  }

  if (
    stepsWithTreesCount > 0 &&
    computeAvailableForTrees() < stepsWithTreesCount * comfortablePerStepTree
  ) {
    for (const step of parsedSteps) {
      step.header = compactFlowStepHeader(step.header, false);
    }
  }

  if (
    stepsWithTreesCount > 0 &&
    computeAvailableForTrees() < stepsWithTreesCount * minimumPerStepTree
  ) {
    for (const step of parsedSteps) {
      step.header = compactFlowStepHeader(step.header, true);
    }
  }

  const minTotalTreeReserve = stepsWithTreesCount * 150;
  const maxHeaderAndPreambleBudget =
    MAX_COMPACT_PROMPT_CHARS - fixedOverhead - minTotalTreeReserve;
  const currentTextLen =
    preamble.length + parsedSteps.reduce((sum, s) => sum + s.header.length, 0);
  if (maxHeaderAndPreambleBudget > 0 && currentTextLen > maxHeaderAndPreambleBudget) {
    const maxPreamble = Math.min(
      preamble.length,
      Math.max(120, Math.floor(maxHeaderAndPreambleBudget * 0.12)),
    );
    if (preamble.length > maxPreamble) {
      preamble = `${preamble.slice(0, Math.max(60, maxPreamble - 12)).trimEnd()}\n...`;
    }
    const remainingForHeaders = Math.max(
      parsedSteps.length * 80,
      maxHeaderAndPreambleBudget - preamble.length,
    );
    const totalStepHeaderChars = parsedSteps.reduce((sum, s) => sum + s.header.length, 0);
    if (totalStepHeaderChars > remainingForHeaders) {
      const perStepCap = Math.max(
        80,
        Math.floor(remainingForHeaders / Math.max(1, parsedSteps.length)),
      );
      for (const step of parsedSteps) {
        if (step.header.length > perStepCap) {
          step.header = capFlowStepHeaderPreservingTarget(step.header, perStepCap);
        }
      }
    }
  }

  const availableForTrees = Math.max(0, computeAvailableForTrees());
  const windowedSteps = parsedSteps.map((step) =>
    step.treeLines.length > 0
      ? selectTreeWindowLines(
          step.treeLines,
          MAX_COMPACT_FLOW_STEP_TREE_LINES,
          step.pickedToken,
        )
      : [],
  );

  const perStepBudgets = allocateProportionalBudgets(
    windowedSteps.map((lines) => (lines.length > 0 ? lines.join("\n").length : 0)),
    availableForTrees,
  );

  const compactedSteps = parsedSteps.map((step, index) => {
    const windowed = windowedSteps[index] ?? [];
    const budget = perStepBudgets[index] ?? 0;
    if (step.treeLines.length === 0) return step.header;
    if (budget <= 0) {
      return [
        step.header,
        `  ... 已按预算省略本步 ${step.treeLines.length} 行节点树摘要`,
      ].join("\n");
    }
    const fitted = fitTreeLinesWithinBudget(windowed, budget, step.pickedToken);
    const omitted = step.treeLines.length - fitted.length;
    const lines = [
      step.header,
      "- 当前步骤节点树摘要：",
      ...fitted,
      ...(omitted > 0 ? [`  ... 已省略 ${omitted} 行本步节点树摘要`] : []),
    ];
    return lines.join("\n");
  });

  const assembled = [preamble, ...compactedSteps].filter(Boolean).join("\n\n").trim();
  return limitCompactPromptChars(assembled);
}

function compactFlowPreamble(preamble: string): string {
  const flowInfoIdx = preamble.indexOf("流程信息：");
  if (flowInfoIdx > 0) {
    const firstLine = preamble.split("\n")[0]?.trim() ?? "";
    const flowInfo = preamble.slice(flowInfoIdx).trim();
    return [firstLine, "（规则与格式细则见 system 指令）", "", flowInfo]
      .filter((line, i) => i === 2 || Boolean(line))
      .join("\n");
  }
  return preamble;
}

function compactFlowStepHeader(header: string, aggressive: boolean): string {
  const lines = header.split("\n");
  const out: string[] = [];
  let skipIndentedSection = false;

  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i]!;
    if (i === 0) {
      out.push(line);
      continue;
    }
    if (skipIndentedSection) {
      if (/^\s{2,}/.test(line)) {
        if (
          line.includes("点击偏移参考") ||
          line.includes("当前锚点节点:") ||
          line.includes("用户期望偏移落点像素:") ||
          line.includes("参考 position:") ||
          line.includes("换锚点说明:")
        ) {
          out.push(line);
        }
        continue;
      }
      skipIndentedSection = false;
    }
    if (/^- 场景参数：/.test(line)) {
      skipIndentedSection = true;
      continue;
    }
    if (/^- (?:sourceName|appName):/.test(line)) {
      continue;
    }
    if (/^- (?:note|delayNote):/.test(line) && line.length > 140) {
      out.push(`${line.slice(0, 137)}...`);
      continue;
    }
    if (aggressive && /^- 本步真实 (?:vid|id) 白名单:/.test(line) && line.length > 160) {
      out.push(`${line.slice(0, 157)}...`);
      continue;
    }
    out.push(line);
  }
  return out.join("\n").trim();
}

function capFlowStepHeaderPreservingTarget(header: string, maxChars: number): string {
  if (header.length <= maxChars) return header;
  const lines = header.split("\n");
  const titleLine = lines[0] ?? "";
  const targetIdx = lines.findIndex((line) => /用户点击的?目标节点/.test(line));
  const criticalLines: string[] = [titleLine];
  if (targetIdx > 0) {
    criticalLines.push(lines[targetIdx]!);
    if (lines[targetIdx + 1] !== undefined) {
      criticalLines.push(lines[targetIdx + 1]!);
    }
  }
  const criticalText = criticalLines.join("\n");
  if (criticalText.length <= maxChars) {
    return criticalText;
  }
  return `${criticalText.slice(0, Math.max(40, maxChars - 3)).trimEnd()}...`;
}

function allocateProportionalBudgets(needs: number[], totalBudget: number): number[] {
  const budgets = needs.map(() => 0);
  let remaining = Math.max(0, totalBudget);
  const active = new Set<number>();
  needs.forEach((need, index) => {
    if (need > 0) active.add(index);
  });
  while (active.size > 0 && remaining > 0) {
    const share = Math.floor(remaining / active.size);
    if (share <= 0) {
      for (const index of active) {
        if (remaining <= 0) break;
        if (budgets[index]! < needs[index]!) {
          budgets[index]! += 1;
          remaining -= 1;
        }
      }
      break;
    }
    let satisfiedAny = false;
    for (const index of [...active]) {
      const deficit = needs[index]! - budgets[index]!;
      if (deficit <= share) {
        budgets[index]! += deficit;
        remaining -= deficit;
        active.delete(index);
        satisfiedAny = true;
      }
    }
    if (!satisfiedAny) {
      for (const index of active) {
        budgets[index]! += share;
        remaining -= share;
      }
      break;
    }
  }
  return budgets;
}

function extractPickedNodeToken(text: string): string | null {
  const headingMatch = /用户点击的?目标节点/.exec(text);
  const searchArea = headingMatch ? text.slice(headingMatch.index) : text;
  const pickedIdMatch = /(?:"id"|'id'|\bid)\s*:\s*(\d+)/.exec(searchArea);
  return pickedIdMatch?.[1] ? `#${pickedIdMatch[1]} ` : null;
}

function selectTreeWindowLines(
  lines: string[],
  maxLines: number,
  pickedNodeToken: string | null,
): string[] {
  if (lines.length <= maxLines) return lines;
  const pickedIndex = pickedNodeToken
    ? lines.findIndex((line) => line.trimStart().startsWith(pickedNodeToken))
    : -1;
  if (pickedIndex < 0 || pickedIndex < maxLines) {
    return lines.slice(0, maxLines);
  }
  const half = Math.floor(maxLines / 2);
  let start = Math.max(0, pickedIndex - half);
  let end = start + maxLines;
  if (end > lines.length) {
    end = lines.length;
    start = Math.max(0, end - maxLines);
  }
  return lines.slice(start, end);
}

function compressRedundantHeaderSections(headerText: string, neededSavings: number): string {
  let result = headerText;
  let saved = 0;

  const trimListSection = (title: string, maxItems: number) => {
    if (saved >= neededSavings) return;
    const escaped = title.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    const regex = new RegExp(`(${escaped}\\n)([\\s\\S]*?)(?=\\n\\n|$)`);
    result = result.replace(regex, (full, heading: string, body: string) => {
      const items = body.split("\n").filter((l) => l.trim().length > 0);
      if (items.length <= maxItems) return full;
      const replacement = `${heading}${items.slice(0, maxItems).join("\n")}\n... 已精简 ${items.length - maxItems} 条`;
      saved += Math.max(0, full.length - replacement.length);
      return replacement;
    });
  };

  trimListSection("附近文本/描述节点：", 4);
  trimListSection("同级节点：", 4);
  trimListSection("祖先链（从近到远）：", 5);

  if (saved < neededSavings) {
    const before = result.length;
    result = result.replace(
      /\n相似历史案例[\s\S]*?(?=\n(?:应用信息：|用户点击的?目标节点：|同屏业务文案锚点参考|$))/,
      "\n（相似历史案例已按预算省略）\n",
    );
    saved += Math.max(0, before - result.length);
  }

  if (saved < neededSavings) {
    const before = result.length;
    result = result.replace(
      /\n高频错误对照[\s\S]*?(?=\n输出格式|\n应用信息：|$)/,
      "\n",
    );
    saved += Math.max(0, before - result.length);
  }

  return result;
}

function trimHeaderPreservingCriticalFacts(headerText: string, maxChars: number): string {
  if (headerText.length <= maxChars) return headerText;
  const criticalStart = headerText.indexOf("应用信息：");
  if (criticalStart >= 0) {
    const criticalTail = headerText.slice(criticalStart);
    if (criticalStart > 0 && criticalTail.length < maxChars - 120) {
      const prefixBudget = maxChars - criticalTail.length - 60;
      return `${headerText.slice(0, Math.max(0, prefixBudget)).trimEnd()}\n（部分通用说明已精简）\n\n${criticalTail}`;
    }
    // criticalTail 本身超限时，彻底舍弃泛用前文，优先保留 criticalTail 头部（应用信息 + 目标节点 + 可点击性警示 + 白名单）
    if (criticalTail.length <= maxChars) {
      return criticalTail;
    }
    return `${criticalTail.slice(0, Math.max(200, maxChars - 32)).trimEnd()}\n... 已精简后续非关键上下文`;
  }
  return `${headerText.slice(0, Math.max(200, maxChars - 40)).trimEnd()}\n... 已精简部分前文`;
}

function fitTreeLinesWithinBudget(
  lines: string[],
  budgetChars: number,
  pickedNodeToken: string | null,
): string[] {
  if (budgetChars <= 0 || lines.length === 0) return [];
  const totalChars = lines.reduce((sum, line) => sum + line.length + 1, 0);
  if (totalChars <= budgetChars) return lines;

  const capLine = (line: string, limit: number): string => {
    if (line.length <= limit) return line;
    if (limit <= 4) return line.slice(0, Math.max(0, limit));
    return `${line.slice(0, limit - 3)}...`;
  };

  const pickedIndex = pickedNodeToken
    ? lines.findIndex((line) => line.trimStart().startsWith(pickedNodeToken))
    : -1;
  if (pickedIndex < 0) {
    const out: string[] = [];
    let used = 0;
    for (const line of lines) {
      const nextLen = line.length + (out.length > 0 ? 1 : 0);
      if (used + nextLen > budgetChars) {
        if (out.length === 0) {
          out.push(capLine(line, budgetChars));
        }
        break;
      }
      out.push(line);
      used += nextLen;
    }
    return out;
  }

  // 从 pickedNode 所在行向前后扩展，确保目标节点及父兄节点优先保留在预算内
  let start = pickedIndex;
  let end = pickedIndex;
  const pickedLine = capLine(lines[pickedIndex]!, budgetChars);
  let used = pickedLine.length;
  while (start > 0 || end < lines.length - 1) {
    let expanded = false;
    if (start > 0) {
      const nextLen = lines[start - 1]!.length + 1;
      if (used + nextLen <= budgetChars) {
        start -= 1;
        used += nextLen;
        expanded = true;
      }
    }
    if (end < lines.length - 1) {
      const nextLen = lines[end + 1]!.length + 1;
      if (used + nextLen <= budgetChars) {
        end += 1;
        used += nextLen;
        expanded = true;
      }
    }
    if (!expanded) break;
  }
  const result = lines.slice(start, end + 1);
  result[pickedIndex - start] = pickedLine;
  return result;
}

function stripRedundantExternalSections(beforeTree: string): string {
  return beforeTree
    .replace(
      /\n字段类型硬约束[\s\S]*?(?=\n(?:应用信息：|GKD v1\.13\+ (?:滑动|点击偏移)规则硬约束))/,
      "\n（字段类型硬约束与 JSON5 示例已在 system 指令中给出，此处省略重复文本）\n",
    )
    .replace(/\n\d+\.\s*代码块之后附上“测试反馈格式”[^\n]*/g, "");
}

function limitCompactPromptChars(prompt: string): string {
  if (prompt.length <= MAX_COMPACT_PROMPT_CHARS) return prompt;
  const selfCheckIdx = prompt.lastIndexOf("\n输出前自检");
  if (selfCheckIdx > 0) {
    const tail = prompt.slice(selfCheckIdx);
    const keepHead = MAX_COMPACT_PROMPT_CHARS - tail.length - 80;
    if (keepHead > 400) {
      return [
        prompt.slice(0, keepHead).trimEnd(),
        "",
        `... 已按内置 AI 请求限制省略 ${prompt.length - keepHead - tail.length} 个字符`,
        tail.trimStart(),
      ].join("\n");
    }
  }
  return [
    prompt.slice(0, MAX_COMPACT_PROMPT_CHARS - 80).trimEnd(),
    "",
    `... 已按内置 AI 请求限制省略 ${prompt.length - MAX_COMPACT_PROMPT_CHARS + 80} 个字符`,
  ].join("\n");
}

function splitPromptTreeExcerpt(prompt: string): [string, string[], string[]] {
  const parts = prompt.split(/\n节点树摘要：/);
  if (parts.length < 2) return [prompt, [], []];
  const beforeTree = parts[0] ?? prompt;
  const afterMarker = parts.slice(1).join("\n节点树摘要：");
  const selfCheckIndex = afterMarker.indexOf("\n输出前自检");
  const treeText = selfCheckIndex >= 0 ? afterMarker.slice(0, selfCheckIndex) : afterMarker;
  const tailText = selfCheckIndex >= 0 ? afterMarker.slice(selfCheckIndex) : "";
  const treeExcerpt = treeText
    .split(/\r?\n/)
    .map((line) => line.trimEnd())
    .filter((line) => line.trim().length > 0);
  const afterTree = tailText
    .split(/\r?\n/)
    .map((line) => line.trimEnd())
    .filter((line) => line.trim().length > 0);
  return [beforeTree, treeExcerpt, afterTree];
}

function compactPromptLines(prompt: string): string[] {
  const lines = prompt
    .split(/\r?\n/)
    .map((line) => line.trimEnd());
  const compactLines: string[] = [];
  let blankCount = 0;

  for (const line of lines) {
    if (!line.trim()) {
      blankCount += 1;
      if (blankCount <= 1) compactLines.push("");
      continue;
    }
    blankCount = 0;
    compactLines.push(line);
  }

  while (compactLines.length > 0 && !compactLines[compactLines.length - 1]?.trim()) {
    compactLines.pop();
  }
  return compactLines;
}

export async function requestAiCandidates({
  config,
  messages,
  onDebugLog,
  onConfigAdjusted,
}: RequestAiCandidatesInput): Promise<AiRuleCandidate[]> {
  const result = await requestAiCandidatesDetailed({
    config,
    messages,
    onDebugLog,
    onConfigAdjusted,
  });
  return result.candidates;
}

export async function requestAiCandidatesDetailed({
  config,
  messages,
  onDebugLog,
  onConfigAdjusted,
}: RequestAiCandidatesInput): Promise<AiRequestResult> {
  const normalized = normalizeAiConfig(config);
  if (!normalized.baseURL) {
    throw new Error("请先填写大模型 Base URL");
  }
  if (!normalized.apiKey) {
    throw new Error("请先填写大模型 API Key");
  }
  if (!normalized.model) {
    throw new Error("请先填写模型名称");
  }

  const startedAt = Date.now();
  const tuning = createInitialAiTuningState(normalized);

  let lastResponse: ChatCompletionResponse | null = null;
  let lastContent = "";

  for (let attempt = 0; attempt < AI_MAX_SELF_HEAL_ATTEMPTS; attempt++) {
    const payload = buildAiRequestPayloadForAttempt(
      normalized,
      messages,
      tuning,
      onDebugLog,
    );
    let response: ChatCompletionResponse;
    try {
      response = await postAiJson(payload, onDebugLog);
    } catch (cause) {
      const message = cause instanceof Error ? cause.message : String(cause);
      if (
        Object.keys(tuning.thinkingParams).length > 0 &&
        isThinkingParamRejection(message)
      ) {
        tuning.thinkingParams = {};
        tuning.adjustments.thinkingUnsupported = true;
        onDebugLog?.(
          `self-heal:thinking-unsupported attempt=${attempt + 1} reason=${formatTransientError(cause, normalized.apiKey)}`,
        );
        continue;
      }
      if (isMaxTokensRejection(message)) {
        if (switchMaxTokensField(message, tuning)) {
          onDebugLog?.(
            `self-heal:max-tokens-field=${tuning.maxTokensField} attempt=${attempt + 1}`,
          );
          continue;
        }
        const fallback = resolveRejectedMaxTokens(message, tuning);
        if (fallback.maxTokens !== tuning.maxTokens) {
          onDebugLog?.(
            `self-heal:max-tokens-fallback ${tuning.maxTokens}->${fallback.maxTokens} attempt=${attempt + 1}`,
          );
          tuning.maxTokens = fallback.maxTokens;
          tuning.adjustments.maxTokens = fallback.maxTokens;
          if (fallback.ceiling !== undefined) {
            tuning.maxTokensCeiling = fallback.ceiling;
            tuning.adjustments.maxTokensCeiling = fallback.ceiling;
          }
          continue;
        }
      }
      throw cause;
    }

    lastResponse = response;
    const finishReason = extractAiFinishReason(response);
    if (finishReason === "length") {
      const nextMaxTokens = nextMaxTokensAfterTruncation(tuning);
      if (nextMaxTokens > tuning.maxTokens) {
        onDebugLog?.(
          `self-heal:length ${tuning.maxTokens}->${nextMaxTokens} attempt=${attempt + 1}`,
        );
        tuning.maxTokens = nextMaxTokens;
        tuning.adjustments.maxTokens = nextMaxTokens;
        continue;
      }
      onDebugLog?.(
        `self-heal:length-capped maxTokens=${tuning.maxTokens} ceiling=${tuning.maxTokensCeiling || "-"}`,
      );
    }

    const content = extractAiResponseContent(response);
    lastContent = content;
    if (!content) {
      onDebugLog?.(`response:empty ${summarizeAiResponseShape(response)}`);
      if (finishReason === "length") {
        throw new Error(
          `模型输出在思考阶段被截断（finish_reason=length），当前输出上限 ${tuning.maxTokens} tokens 已无法再提高。请换用输出上限更高的模型或缩短 Prompt。`,
        );
      }
      const responseError = extractJsonErrorDetail(response);
      throw new Error(
        (responseError
          ? redactSecrets(responseError, { secrets: [normalized.apiKey] })
          : "") ||
          `模型返回了空 content：${summarizeAiResponseShape(response)}`,
      );
    }

    let candidates: AiRuleCandidate[];
    try {
      candidates = parseAiCandidates(content);
    } catch (cause) {
      onDebugLog?.(
        `response:content-parse-error ${summarizeTextForLog(content)}`,
      );
      const detail = cause instanceof Error ? cause.message : "JSON5 解析失败";
      if (finishReason === "length") {
        throw new Error(
          `模型输出被截断（finish_reason=length），当前输出上限 ${tuning.maxTokens} tokens 已无法再提高。请换用输出上限更高的模型或缩短 Prompt。响应片段：${summarizeTextForLog(content)}`,
        );
      }
      throw new AiCandidateParseError(
        `AI 返回规则不是有效 JSON5：${detail}；响应片段：${summarizeTextForLog(content)}`,
        {
          content,
          usage: extractAiTokenUsage(response),
          elapsedMs: Date.now() - startedAt,
          promptChars: payload.promptChars,
        },
      );
    }

    persistSelfHealingAdjustments(tuning, onConfigAdjusted, onDebugLog);

    return {
      candidates,
      content,
      usage: extractAiTokenUsage(response),
      elapsedMs: Date.now() - startedAt,
      promptChars: payload.promptChars,
      responseChars: content.length,
    };
  }

  const lastDetail = lastResponse
    ? summarizeAiResponseShape(lastResponse)
    : lastContent
      ? summarizeTextForLog(lastContent)
      : "无响应";
  throw new Error(
    `模型参数自愈重试次数过多（${AI_MAX_SELF_HEAL_ATTEMPTS} 次），最后一次响应：${lastDetail}`,
  );
}

interface AiSelfHealingState {
  maxTokens: number;
  maxTokensCeiling: number;
  maxTokensField: Exclude<AiMaxTokensField, "auto">;
  thinkingParams: Record<string, unknown>;
  adjustments: Partial<AiModelConfig>;
}

function createInitialAiTuningState(
  config: AiModelConfig,
): AiSelfHealingState {
  return {
    maxTokens: effectiveMaxTokens(config),
    maxTokensCeiling: config.maxTokensCeiling,
    maxTokensField: resolveAiMaxTokensField(config),
    thinkingParams: config.thinkingUnsupported
      ? {}
      : buildAiThinkingParams(config.model, config.thinkingLevel),
    adjustments: {},
  };
}

function persistSelfHealingAdjustments(
  tuning: AiSelfHealingState,
  onConfigAdjusted: ((patch: Partial<AiModelConfig>) => void) | undefined,
  onDebugLog?: (line: string) => void,
): void {
  if (Object.keys(tuning.adjustments).length === 0) return;
  const summary = redactSecrets(JSON.stringify(tuning.adjustments));
  onDebugLog?.(`self-heal:adjusted ${summary}`);
  if (!onConfigAdjusted) return;
  try {
    onConfigAdjusted(tuning.adjustments);
    onDebugLog?.(`self-heal:persisted ${summary}`);
  } catch (cause) {
    onDebugLog?.(
      `self-heal:persist-error ${cause instanceof Error ? cause.message : String(cause)}`,
    );
  }
}

export function extractAiFinishReason(response: unknown): string {
  if (!isRecord(response)) return "";
  const choices = Array.isArray(response.choices) ? response.choices : [];
  const choice = choices[0];
  if (!isRecord(choice)) return "";
  return firstNonEmptyString(choice.finish_reason).toLowerCase();
}

function isThinkingParamRejection(message: string): boolean {
  if (!/(reasoning_effort|enable_thinking|thinking_budget|thinking)/i.test(message)) {
    return false;
  }
  return /(unknown|unsupported|not\s+support|invalid|unrecognized|unexpected|extra|illegal|too\s+(?:small|large)|at\s+least|minimum|greater|400|不允许|不支持|未知|无效|disabled|至少|最小|超出)/i.test(
    message,
  );
}

function isMaxTokensRejection(message: string): boolean {
  if (
    !/(max_tokens|max_completion_tokens|max\s+output|output\s+tokens|maximum\s+context|context\s+length)/i.test(
      message,
    )
  ) {
    return false;
  }
  return /(400|invalid|unsupported|not\s+support|too\s+large|too\s+small|exceed|maximum|minimum|limit|out\s+of\s+range|must\s+be\s+(?:less|greater)|at\s+least|greater|不能超过|超出|无效|至少|最小)/i.test(
    message,
  );
}

function nextMaxTokensFieldForMessage(
  current: Exclude<AiMaxTokensField, "auto">,
  message: string,
): Exclude<AiMaxTokensField, "auto"> | null {
  const prefersCompletion =
    /(?:use|instead|请使用)[^.\n]{0,40}max_completion_tokens/i.test(message);
  const prefersLegacy =
    /(?:use|instead|请使用)[^.\n]{0,40}max_tokens/i.test(message) &&
    !prefersCompletion;
  if (current === "max_tokens" && prefersCompletion) {
    return "max_completion_tokens";
  }
  if (current === "max_completion_tokens" && prefersLegacy) {
    return "max_tokens";
  }
  return null;
}

function switchMaxTokensField(
  message: string,
  tuning: AiSelfHealingState,
): boolean {
  const next = nextMaxTokensFieldForMessage(tuning.maxTokensField, message);
  if (!next) return false;
  tuning.maxTokensField = next;
  tuning.adjustments.maxTokensField = next;
  return true;
}

function resolveRejectedMaxTokens(
  message: string,
  tuning: AiSelfHealingState,
): { maxTokens: number; ceiling?: number } {
  const parsed = parseMaxTokensLimit(message);
  if (parsed !== undefined) {
    const limit = clampMaxTokens(parsed);
    return { maxTokens: limit, ceiling: limit };
  }
  const fallbackCeiling =
    tuning.maxTokensCeiling > 0
      ? tuning.maxTokensCeiling
      : AI_FALLBACK_MAX_TOKENS;
  const maxTokens = Math.min(
    AI_FALLBACK_MAX_TOKENS,
    fallbackCeiling,
    tuning.maxTokens,
  );
  const ceiling = Math.min(maxTokens, AI_FALLBACK_MAX_TOKENS);
  return {
    maxTokens,
    ceiling,
  };
}

function parseMaxTokensLimit(message: string): number | undefined {
  const patterns = [
    /maximum(?:\s+(?:context\s+length|output|tokens?))?\s*(?:is|of|=|:)?\s*(\d{3,7})/i,
    /max(?:imum)?\s+(?:context\s+length|output\s+tokens?|tokens?)\s*(?:is|of|=|:)?\s*(\d{3,7})/i,
    /(?:limited|limit)\s+(?:to|is|of)\s*(\d{3,7})/i,
    /最大(?:值|长度|输出)?\s*(?:为|是|:)?\s*(\d{3,7})/,
  ];
  for (const pattern of patterns) {
    const match = message.match(pattern);
    if (match) {
      const value = Number(match[1]);
      if (Number.isFinite(value) && value > 0) return value;
    }
  }
  return undefined;
}

function nextMaxTokensAfterTruncation(tuning: AiSelfHealingState): number {
  const doubled = Math.min(tuning.maxTokens * 2, AI_MAX_MAX_TOKENS);
  if (tuning.maxTokensCeiling <= 0) return doubled;
  return Math.min(doubled, tuning.maxTokensCeiling);
}

export function extractAiTokenUsage(response: unknown): AiTokenUsage | null {
  if (!isRecord(response) || !isRecord(response.usage)) return null;
  const promptTokens = firstFiniteNumber(
    response.usage.prompt_tokens,
    response.usage.input_tokens,
  );
  const completionTokens = firstFiniteNumber(
    response.usage.completion_tokens,
    response.usage.output_tokens,
  );
  const totalTokens = firstFiniteNumber(response.usage.total_tokens);
  if (
    promptTokens === undefined &&
    completionTokens === undefined &&
    totalTokens === undefined
  ) {
    return null;
  }
  return {
    ...(promptTokens !== undefined ? { promptTokens } : {}),
    ...(completionTokens !== undefined ? { completionTokens } : {}),
    ...(totalTokens !== undefined ? { totalTokens } : {}),
  };
}

export function extractAiResponseContent(response: unknown): string {
  if (!isRecord(response)) return "";
  const direct = firstNonEmptyString(response.output_text, response.content);
  if (direct) return direct;

  const choices = Array.isArray(response.choices) ? response.choices : [];
  for (const choice of choices) {
    if (!isRecord(choice)) continue;
    const message = isRecord(choice.message) ? choice.message : null;
    const content = message
      ? firstNonEmptyString(message.content, message.reasoning_content)
      : "";
    const fallback = firstNonEmptyString(content, choice.text);
    if (fallback) return fallback;
  }

  return "";
}

export async function buildAiRequestPayload({
  config,
  messages,
  onDebugLog,
}: RequestAiCandidatesInput): Promise<AiRequestPayload> {
  const normalized = normalizeAiConfig(config);
  return buildAiRequestPayloadForAttempt(
    normalized,
    messages,
    createInitialAiTuningState(normalized),
    onDebugLog,
  );
}

function buildAiRequestPayloadForAttempt(
  normalized: AiModelConfig,
  messages: AiChatMessage[],
  tuning: Pick<
    AiSelfHealingState,
    "maxTokens" | "maxTokensField" | "thinkingParams"
  >,
  onDebugLog?: (line: string) => void,
): AiRequestPayload {
  const requestBody: Record<string, unknown> = {
    model: normalized.model,
    temperature: normalized.temperature,
    [tuning.maxTokensField]: tuning.maxTokens,
    messages,
  };
  if (Object.keys(tuning.thinkingParams).length > 0) {
    Object.assign(requestBody, tuning.thinkingParams);
  }
  if (typeof requestBody.thinking_budget === "number") {
    requestBody.thinking_budget = Math.min(
      requestBody.thinking_budget,
      Math.max(256, Math.floor(tuning.maxTokens / 2)),
    );
  }
  const body = JSON.stringify(requestBody);
  const promptChars = messages.reduce(
    (sum, message) => sum + aiMessageTextContent(message.content).length,
    0,
  );
  const payload: AiRequestPayload = {
    url: buildChatCompletionsUrl(normalized.baseURL),
    body,
    headers: {
      Authorization: `Bearer ${normalized.apiKey}`,
      "Content-Type": "application/json",
    },
    timeoutMs: normalized.timeoutMs,
    promptChars,
    bodyChars: body.length,
  };
  onDebugLog?.(
    [
      "request",
      `url=${payload.url}`,
      `model=${normalized.model}`,
      `timeoutMs=${payload.timeoutMs}`,
      `promptChars=${payload.promptChars}`,
      `bodyChars=${payload.bodyChars}`,
      `maxTokens=${tuning.maxTokens}`,
      `maxTokensField=${tuning.maxTokensField}`,
      `thinking=${Object.keys(tuning.thinkingParams).join(",") || "-"}`,
      `multimodal=${messages.some((message) => hasImageContent(message.content))}`,
      `apiKey=${maskApiKey(normalized.apiKey)}`,
    ].join(" "),
  );
  return payload;
}

export async function testAiConnection(
  config: AiModelConfig,
  onDebugLog?: (line: string) => void,
): Promise<string> {
  const normalized = normalizeAiConfig(config);
  if (!normalized.baseURL) {
    throw new Error("请先填写大模型 Base URL");
  }
  if (!normalized.apiKey) {
    throw new Error("请先填写大模型 API Key");
  }
  if (!normalized.model) {
    throw new Error("请先填写模型名称");
  }

  const messages: AiChatMessage[] = [
    { role: "user", content: "ping" },
  ];
  const startedAt = Date.now();
  let maxTokensField = resolveAiMaxTokensField(normalized);
  let raw: AiRawResponse;
  try {
    raw = await sendAiRequest(
      {
        method: "POST",
        url: buildChatCompletionsUrl(normalized.baseURL),
        headers: {
          Authorization: `Bearer ${normalized.apiKey}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          model: normalized.model,
          messages,
          [maxTokensField]: 1,
        }),
        timeoutMs: Math.min(normalized.timeoutMs, 60000),
      },
      onDebugLog,
    );
  } catch (cause) {
    const message = cause instanceof Error ? cause.message : String(cause);
    if (
      isMaxTokensRejection(message) &&
      (/max_completion_tokens/i.test(message) ||
        /(at\s+least|minimum|too\s+small|greater|>=|至少|最小)/i.test(message))
    ) {
      const nextField = nextMaxTokensFieldForMessage(maxTokensField, message);
      if (nextField) maxTokensField = nextField;
      onDebugLog?.(`test:retry maxTokensField=${maxTokensField} value=16`);
      raw = await sendAiRequest(
        {
          method: "POST",
          url: buildChatCompletionsUrl(normalized.baseURL),
          headers: {
            Authorization: `Bearer ${normalized.apiKey}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            model: normalized.model,
            messages,
            [maxTokensField]: 16,
          }),
          timeoutMs: Math.min(normalized.timeoutMs, 60000),
        },
        onDebugLog,
      );
    } else {
      throw cause;
    }
  }

  const bodyError = extractAiErrorMessageFromBody(raw.text, normalized.apiKey);
  if (bodyError) {
    throw new Error(`模型返回错误：${bodyError}`);
  }
  onDebugLog?.(
    `test:done status=${raw.status} ms=${Date.now() - startedAt} responseChars=${raw.text.length}`,
  );
  return `连接成功（HTTP ${raw.status}，模型 ${normalized.model}）`;
}

export async function fetchAiModels(
  config: AiModelConfig,
  onDebugLog?: (line: string) => void,
): Promise<string[]> {
  const normalized = normalizeAiConfig(config);
  if (!normalized.baseURL) {
    throw new Error("请先填写大模型 Base URL");
  }
  if (!normalized.apiKey) {
    throw new Error("请先填写大模型 API Key");
  }

  const url = buildAiModelsUrl(normalized.baseURL);
  onDebugLog?.(`models:start url=${url}`);
  const raw = await sendAiRequest(
    {
      method: "GET",
      url,
      headers: {
        Authorization: `Bearer ${normalized.apiKey}`,
        Accept: "application/json",
      },
      timeoutMs: Math.min(normalized.timeoutMs, 30000),
    },
    onDebugLog,
  );
  const models = parseAiModelsResponse(raw.text);
  onDebugLog?.(`models:done count=${models.length}`);
  return models;
}

export function parseAiModelsResponse(text: string): string[] {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text) as unknown;
  } catch {
    throw new Error(
      `模型列表响应不是有效 JSON：${summarizeTextForLog(text)}`,
    );
  }
  const items = Array.isArray(parsed)
    ? parsed
    : isRecord(parsed)
      ? Array.isArray(parsed.data)
        ? parsed.data
        : Array.isArray(parsed.models)
          ? parsed.models
          : []
      : [];
  const ids = items
    .map((item) => {
      if (typeof item === "string") return item.trim();
      if (!isRecord(item)) return "";
      return firstNonEmptyString(item.id, item.name, item.model);
    })
    .filter(Boolean);
  return [...new Set(ids)].sort((a, b) => a.localeCompare(b));
}

export function aiMessageTextContent(content: AiChatMessageContent): string {
  if (typeof content === "string") return content;
  return content
    .filter((part) => part.type === "text")
    .map((part) => (part.type === "text" ? part.text : ""))
    .join("\n");
}

export function stripAiMessageImages(messages: AiChatMessage[]): AiChatMessage[] {
  return messages.map((message) => ({
    ...message,
    content: aiMessageTextContent(message.content),
  }));
}

export function aiMessagesHaveImage(messages: AiChatMessage[]): boolean {
  return messages.some((message) => hasImageContent(message.content));
}

export function shouldRetryTextOnlyAfterMultimodalError(cause: unknown): boolean {
  const message = cause instanceof Error ? cause.message : String(cause);
  return /(^|\D)(400|404|415|422)(\D|$)|image_url|image|vision|multimodal|unsupported|not\s+support/i.test(
    message,
  );
}

function buildUserContent(
  text: string,
  imageUrl: string | undefined,
): AiChatMessageContent {
  const trimmedImageUrl = imageUrl?.trim();
  if (!trimmedImageUrl) return text;
  return [
    {
      type: "text",
      text,
    },
    {
      type: "image_url",
      image_url: {
        url: trimmedImageUrl,
      },
    },
  ];
}

function hasImageContent(content: AiChatMessageContent): boolean {
  return (
    Array.isArray(content) &&
    content.some((part) => part.type === "image_url" && Boolean(part.image_url.url))
  );
}

/**
 * 外部 AI 精简反馈文本：粘回同一个对话时用。
 * 不重发原始 prompt 或完整规则 JSON，仅附每版关键选择器摘要与结构化测试诊断。
 */
export function buildExternalFeedbackPrompt(
  feedbacks: AiCandidateFeedback[],
  flowMode: boolean,
  feedbackHistory?: AiFeedbackHistoryRound[],
): string {
  const historyLines = formatFeedbackHistoryForPrompt(feedbackHistory);
  let allowKeepSwipeSelector = false;
  let allowKeepPositionAnchor = false;
  let hasPositionContext = false;
  const lines = feedbacks.map((feedback) => {
    const description = classifyAuthoringFeedback(feedback);
    const gestureOrLoop = isSwipeGestureOrLoopFeedback(description.category);
    const positionCoordOrTiming = isPositionCoordOrTimingFeedback(
      description.category,
    );
    const positionTriggerOrAnchor = isPositionTriggerOrAnchorFeedback(
      description.category,
    );
    if (gestureOrLoop) allowKeepSwipeSelector = true;
    if (positionCoordOrTiming) allowKeepPositionAnchor = true;
    const label = feedback.result === "flow-note" ? "流程备注" : description.label;
    const selectors = feedback.candidate.app.groups.flatMap((group) =>
      group.rules.flatMap((rule) => [
        ...(rule.matches ?? []),
        ...(rule.anyMatches ?? []),
      ]),
    );
    const selectorSummary =
      selectors.length > 0 ? selectors.slice(0, 4).join(" && ") : "-";
    const swipeSummaries = collectCandidateSwipeSummaries(feedback.candidate);
    const positionSummaries = collectCandidatePositionSummaries(feedback.candidate);
    if (
      positionSummaries.length > 0 ||
      positionCoordOrTiming ||
      positionTriggerOrAnchor
    ) {
      hasPositionContext = true;
    }
    const selectorPolicy = positionCoordOrTiming
      ? "keep-anchor-selector"
      : gestureOrLoop
        ? "keep-trigger-selector"
        : isTriggerOrMistouchFeedback(description.category)
          ? "replace-selector"
          : "unspecified";
    const structured: Record<string, unknown> = {
      result: description.category,
      label: description.label,
      evidence: description.evidence,
      confidence: description.confidence,
      userNote: description.note || null,
      snapshotId: description.snapshotId ?? null,
      appId: description.appId ?? null,
      staticValidation: feedback.staticValidation ?? null,
      reasons: description.reasons,
      knownLimitations: description.knownLimitations,
      repairHint: description.repairHint,
      swipe: swipeSummaries.map((summary) => ({
        action: summary.action,
        swipeArg: summary.swipeArg,
        actionCd: summary.actionCd,
        actionDelay: summary.actionDelay,
      })),
      ...(positionSummaries.length > 0
        ? {
            position: positionSummaries.map((summary) => ({
              action: summary.action,
              position: summary.position,
              actionDelay: summary.actionDelay,
              actionCd: summary.actionCd,
              matchRoot: summary.matchRoot,
            })),
          }
        : {}),
      selectorPolicy,
    };
    return [
      `- ${feedback.candidate.title}：${label}（选择器：${selectorSummary}）`,
      ...(swipeSummaries.length > 0
        ? [
            `滑动手势参数：${swipeSummaries
              .map(
                (summary) =>
                  `action=${summary.action} swipeArg=${JSON.stringify(summary.swipeArg)} actionCd=${summary.actionCd ?? "-"} actionDelay=${summary.actionDelay ?? "-"}`,
              )
              .join("；")}`,
          ]
        : []),
      ...(positionSummaries.length > 0
        ? [
            `点击偏移参数：${positionSummaries
              .map(
                (summary) =>
                  `action=${summary.action} position=${JSON.stringify(summary.position)} actionDelay=${summary.actionDelay ?? "-"} actionCd=${summary.actionCd ?? "-"} matchRoot=${summary.matchRoot ?? "-"}`,
              )
              .join("；")}`,
          ]
        : []),
      "testing feedback (structured):",
      JSON.stringify(structured, null, 2),
    ].join("\n");
  });

  let closingGuidance: string;
  if (allowKeepSwipeSelector && allowKeepPositionAnchor) {
    closingGuidance =
      "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。滑动手势/防连滑类反馈允许保留已验证命中的触发 matches 并调 swipeArg/冷却；点击偏移坐标/时机类反馈允许保留已验证命中的原锚点 matches，重点修订规则级 position 或 actionDelay/actionCd/matchRoot；触发/误触类反馈仍必须更换已失败 selector，不要复述节点树或原始 prompt。";
  } else if (allowKeepPositionAnchor) {
    closingGuidance =
      "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。该条反馈属于点击偏移坐标或时机调参问题，明确允许保留已验证命中的原锚点 matches，请重点修订规则级 position（保持 action: \"clickCenter\"）或 actionDelay/actionCd/matchRoot；但触发/锚点类反馈仍必须更换已失败 selector，不要复述节点树或原始 prompt。";
  } else if (allowKeepSwipeSelector) {
    closingGuidance =
      "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。该条反馈属于滑动手势或防连滑调参问题，允许保留已验证命中的 matches 触发选择器，请重点调整 swipeArg（起终点/方向/时长）或 [visibleToUser=true]/actionCd/actionDelay；但触发/误触类反馈仍必须更换已失败 selector，不要复述节点树或原始 prompt。";
  } else {
    closingGuidance =
      "请基于本对话上面已经给出的测试版规则修正，只返回修正后的 JSON5 代码块，所有修正版必须放在唯一一个 ```json5 代码块中，作为一个 candidates 数组统一输出。格式：{ candidates: [...] }。本轮候选严禁重复前面轮次已被证实失败的 selector，不要复述节点树或原始 prompt。";
  }

  return [
    flowMode
      ? "以上流程测试版的测试结果如下（每步是否触发、停在哪、是否误触见备注）："
      : "以上各测试版的测试结果如下：",
    ...lines,
    ...(historyLines ? ["", historyLines] : []),
    "",
    "证据规则：user-observation 只代表用户观察而非已确认根因；静态验证结果单独列出；修正版必须重新验证测试。",
    ...(hasPositionContext ? [POSITION_TRAIL_HINT] : []),
    closingGuidance,
  ].join("\n");
}

export function parseAiCandidates(source: string): AiRuleCandidate[] {
  const fencedSnippets = extractFencedSnippets(source);
  let candidates = parseFencedSnippets(fencedSnippets);

  if (candidates.length === 0) {
    const objectSnippets = extractBalancedObjects(source);
    candidates = parseCandidateSnippets(objectSnippets);
  }

  if (candidates.length === 0) {
    const raw = extractJsonLikeText(source);
    const repaired = tryRepairJson5(raw);
    const parsed = JSON5.parse(repaired) as unknown;
    candidates = normalizeAiCandidatePayload(parsed, true);
  }

  const seenIds = new Set<string>();
  return candidates.map((candidate, index, allCandidates) => {
    const raw = candidate.id?.trim();
    const id = raw && !seenIds.has(raw) ? raw : `ai-${index + 1}`;
    seenIds.add(id);
    return {
      ...candidate,
      id,
      title: shouldReplaceCandidateTitle(candidate.title, allCandidates)
        ? `测试版 ${candidateLabel(index)}`
        : candidate.title,
    };
  });
}

function cleanCodeSnippet(snippet: string): string {
  return snippet
    .trim()
    .replace(
      /^((?:\s|\/\/[^\n]*\n|\/\*[\s\S]*?\*\/)*)(?:export\s+default|module\.exports\s*=)\s+/i,
      "$1",
    )
    .replace(/;+\s*$/, "")
    .trim();
}

function parseFencedSnippets(snippets: string[]): AiRuleCandidate[] {
  const out: AiRuleCandidate[] = [];
  for (const snippet of uniqueStrings(snippets)) {
    const cleaned = cleanCodeSnippet(snippet);
    const direct = parseCandidateSnippets([tryRepairJson5(cleaned)]);
    if (direct.length > 0) {
      out.push(...direct);
      continue;
    }
    const balanced = extractBalancedObjects(cleaned);
    if (balanced.length > 0) {
      out.push(...parseCandidateSnippets(balanced));
    }
  }
  return out;
}

function parseCandidateSnippets(snippets: string[]): AiRuleCandidate[] {
  return uniqueStrings(snippets).flatMap((text) => {
    try {
      return normalizeAiCandidatePayload(JSON5.parse(text) as unknown);
    } catch {
      return [];
    }
  });
}

/**
 * 轻量级 JSON5 修复：尝试常见的 AI 输出问题后重新解析。
 * 1. 直接解析
 * 2. 若源是数组但缺少外层 candidates 包裹 → 包成 { candidates: [...] }
 * 3. 若失败则恢复原始内容（让上游抛出更准确的错误）
 */
export function tryRepairJson5(source: string): string {
  // 先试直接解析且结构符合 candidates 格式
  try {
    const parsed = JSON5.parse(source);
    if (
      isRecord(parsed) &&
      (Array.isArray(parsed.candidates) || isAppDraftLike(parsed))
    ) {
      return source;
    }
  } catch {
    // fall through to repair
  }

  const trimmed = source.trim();

  // 首字符是 [ → 可能是裸 candidates 数组，尝试包裹
  if (trimmed.startsWith("[")) {
    const wrapped = `{ candidates: ${trimmed} }`;
    try {
      JSON5.parse(wrapped);
      return wrapped;
    } catch {
      // 包裹失败，继续
    }
  }

  // 原样返回，让 parseAiCandidates 的 fallback 抛出具体错误
  return source;
}

function buildSystemPrompt(
  mode: AiMode,
  includeSwipe = false,
  includePosition = false,
): string {
  const diagnosisLine = includeSwipe && includePosition
    ? '诊断矩阵（本次含滑动与点击偏移任务）：滑动步骤使用 action: "swipe" + swipeArg；点击偏移步骤在规则级显式写 action: "clickCenter" + position（允许换同弹窗更稳锚点并重算 position）；不同测试版覆盖锚点/触发层/时机参数差异。'
    : includeSwipe
      ? "诊断矩阵（本次为滑动任务）：测试版 A 用最稳定的触发 selector + 标准 start/end/duration 滑动；测试版 B 验证同框节点/父节点触发层并调整坐标基准或防连滑参数；测试版 C 仅在需要时调整 actionCd/actionDelay；禁止默认退化为纯点击或 clickCenter。"
      : includePosition
        ? '诊断矩阵（本次为点击偏移任务）：测试版 A 用高置信稳定锚点 + 规则级 action: "clickCenter" 与精准相对 position；测试版 B 改选同弹窗内更稳的弹窗卡片或业务文案锚点并重算相对 position（保持实算落点精准命中目标像素）；测试版 C 按需调整 actionDelay/actionCd/matchRoot 等防穿透时机参数。'
        : "诊断矩阵：测试版 A 使用本地最高分/最短稳定 selector 的立即点击保守方案（禁止无故添加 actionDelay）；测试版 B 验证同框节点、父节点或真实按钮层（同样立即点击，不加 actionDelay）；测试版 C 仅在倒计时刚出现不可点或需要重点击时调整 actionDelay/actionCd/actionMaximum 等执行参数；测试版 D 仅在上下文有 WebView、广告容器、遮罩或热区证据时生成兜底方案。";
  return [
    "你是 GKD 规则专家。你必须只返回一个 JSON/JSON5 对象，不要返回 Markdown、解释或节点树复述。",
    "返回格式：{ candidates: [{ id, title, summary, risk, app }] }。",
    "candidates 数量为 2-4 个，反馈修正时数量为 1-3 个。",
    "每个候选的 id 和 title 必须唯一，id 使用 candidate-a/candidate-b 这类稳定短 id。",
    "title 必须使用“测试版 A / 测试版 B / 测试版 C”这种互不重复的短名称；禁止使用“粘贴规则”“规则1”“方案”等泛称。",
    "app 必须是 GKD 应用规则对象：{ id, name, groups }，groups[].rules[].matches 必须是字符串数组。",
    "summary 说明验证思路；risk 说明误触风险。",
    getAiRuleOutputContract({ includeSwipe, includePosition }),
    `完整 JSON5 示例（只学习字段结构，不要照抄 appId/selector）：\n${getAiRuleOutputExample({ includeSwipe, includePosition })}`,
    diagnosisLine,
    ...(includeSwipe
      ? [
          "本次是滑动规则任务：动作应为 action: 'swipe' 并带 swipeArg（start/end/duration），触发节点只用于识别触发时机，不需要 clickable=true；严禁把滑动改写成 clickCenter 或强行用 @ 抬升至外层容器，也不要把所有规则写死为点击。",
        ]
      : []),
    ...(includePosition
      ? [
          "本次包含点击偏移任务：必须在规则级显式写 action: 'clickCenter' 与相对 position（严禁写到规则组级、严禁 null 键、严禁与 swipeArg 混用）；锚点节点不需要 clickable=true，严禁强行 @ 抬升破坏锚点边界，允许改选同弹窗内更稳的锚点节点并重算相对 position 命中用户期望落点。",
        ]
      : []),
    "不同候选必须覆盖不同失败原因，不能只是重复同一个 matches 或只改规则名称。",
    "不要生成下载、安装、打开、浏览、查看详情等正向 CTA 点击规则。",
    mode === "flow"
      ? "当前是流程模式，候选应覆盖完整多步骤规则，必要时使用 preKeys。"
      : "当前是单步模式，候选应覆盖不同 selector/action 策略。",
  ].join("\n");
}

function shouldReplaceCandidateTitle(
  title: string,
  candidates: AiRuleCandidate[],
): boolean {
  const normalized = title.trim();
  if (!normalized) return true;
  if (/^粘贴规则\s*\d*$/u.test(normalized) && candidates.length > 1) return true;
  return candidates.filter((candidate) => candidate.title.trim() === normalized).length > 1;
}

function candidateLabel(index: number): string {
  return String.fromCharCode("A".charCodeAt(0) + index);
}

function extractJsonLikeText(source: string): string {
  const fenced = /```(?:json5?|javascript|js)?\s*([\s\S]*?)```/i.exec(source);
  if (fenced?.[1]) return cleanCodeSnippet(fenced[1]);

  const firstArray = source.indexOf("[");
  const lastArray = source.lastIndexOf("]");
  const firstObject = source.indexOf("{");
  const lastObject = source.lastIndexOf("}");
  if (
    firstArray >= 0 &&
    lastArray > firstArray &&
    (firstObject < 0 || firstArray < firstObject)
  ) {
    return cleanCodeSnippet(source.slice(firstArray, lastArray + 1));
  }
  if (firstObject >= 0 && lastObject > firstObject) {
    return cleanCodeSnippet(source.slice(firstObject, lastObject + 1));
  }
  return cleanCodeSnippet(source);
}

function extractFencedSnippets(source: string): string[] {
  const snippets: string[] = [];
  const fencePattern = /```(?:json5?|javascript|js)?\s*([\s\S]*?)```/gi;
  for (const match of source.matchAll(fencePattern)) {
    if (match[1]?.trim()) snippets.push(match[1].trim());
  }
  return uniqueStrings(snippets);
}

function extractBalancedObjects(source: string): string[] {
  const snippets: string[] = [];
  let start = -1;
  let depth = 0;
  let quote: string | null = null;
  let escaped = false;

  for (let index = 0; index < source.length; index += 1) {
    const char = source[index]!;
    if (quote) {
      if (escaped) {
        escaped = false;
      } else if (char === "\\") {
        escaped = true;
      } else if (char === quote) {
        quote = null;
      }
      continue;
    }

    if (depth > 0) {
      // 跳过 JSON5 单行注释 // ...
      if (char === "/" && source[index + 1] === "/") {
        index += 2;
        while (index < source.length && source[index] !== "\n") {
          index += 1;
        }
        continue;
      }
      // 跳过 JSON5 块注释 /* ... */
      if (char === "/" && source[index + 1] === "*") {
        index += 2;
        while (
          index + 1 < source.length &&
          !(source[index] === "*" && source[index + 1] === "/")
        ) {
          index += 1;
        }
        index += 1;
        continue;
      }
      if (char === '"' || char === "'" || char === "`") {
        quote = char;
        continue;
      }
    }

    if (char === "{") {
      if (depth === 0) start = index;
      depth += 1;
      continue;
    }
    if (char !== "}" || depth === 0) continue;

    depth -= 1;
    if (depth === 0 && start >= 0) {
      snippets.push(source.slice(start, index + 1).trim());
      start = -1;
    }
  }

  return snippets;
}

function normalizeAiCandidatePayload(
  parsed: unknown,
  throwOnInvalid = false,
): AiRuleCandidate[] {
  if (isRecord(parsed) && Array.isArray(parsed.candidates)) {
    return parsed.candidates.map((candidate, index) => normalizeCandidate(candidate, index));
  }

  if (isAppDraftLike(parsed)) {
    const app = normalizeAppDraft(parsed);
    assertValidAppRuleDraft(app, "AI 返回的 app", {
      strict: true,
      validateSelectors: true,
    });
    return [
      {
        id: "pasted-rule-1",
        title: "粘贴规则 1",
        summary: "从 AI 粘贴内容提取",
        risk: "请先加入测试区验证",
        app,
      },
    ];
  }

  if (throwOnInvalid) {
    throw new Error("AI 返回内容必须包含 candidates 数组或 GKD app 规则对象");
  }
  return [];
}

function isAppDraftLike(value: unknown): boolean {
  return (
    isRecord(value) &&
    typeof value.id === "string" &&
    Array.isArray(value.groups) &&
    value.groups.some(
      (group) =>
        isRecord(group) &&
        Array.isArray(group.rules) &&
        group.rules.some(
          (rule) =>
            isRecord(rule) &&
            (typeof rule.matches === "string" ||
              Array.isArray(rule.matches) ||
              typeof rule.anyMatches === "string" ||
              Array.isArray(rule.anyMatches)),
        ),
    )
  );
}

function uniqueStrings(items: string[]): string[] {
  return [...new Set(items)];
}

function normalizeCandidate(value: unknown, index: number): AiRuleCandidate {
  if (!isRecord(value)) {
    throw new Error(`AI 返回候选 ${index + 1} 必须是对象`);
  }
  if (!value.app) {
    throw new Error("AI 返回候选缺少 app");
  }

  const candidate = {
    id: typeof value.id === "string" && value.id.trim() ? value.id.trim() : `ai-${index + 1}`,
    title:
      typeof value.title === "string" && value.title.trim()
        ? value.title.trim()
        : `测试版 ${index + 1}`,
    summary: typeof value.summary === "string" ? value.summary : "",
    risk: typeof value.risk === "string" ? value.risk : "",
    app: normalizeAppDraft(value.app),
  };
  const validation = validateAppRuleDraft(candidate.app, {
    strict: true,
    validateSelectors: true,
  });
  if (!validation.valid) {
    throw new Error(
      `AI 返回候选 ${index + 1} 的 app 不合法：${formatGkdRuleValidationIssues(validation)}`,
    );
  }
  return candidate;
}

function normalizeAiProfileStore(
  store: Partial<AiModelProfileStore>,
): AiModelProfileStore {
  const profiles = Array.isArray(store.profiles)
    ? store.profiles.map(normalizeAiProfile)
    : [];
  const fallback = profiles[0] ?? createAiProfile(DEFAULT_CONFIG);
  const activeId =
    typeof store.activeId === "string" &&
    profiles.some((profile) => profile.id === store.activeId)
      ? store.activeId
      : fallback.id;

  return {
    activeId,
    profiles: profiles.length > 0 ? profiles : [fallback],
  };
}

function normalizeAiProfile(value: unknown): AiModelProfile {
  if (!isRecord(value)) {
    return createAiProfile(DEFAULT_CONFIG);
  }
  const config = normalizeAiConfig(
    isRecord(value.config) ? (value.config as Partial<AiModelConfig>) : {},
  );
  const id =
    typeof value.id === "string" && value.id.trim()
      ? value.id.trim()
      : `ai-profile-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
  const name = typeof value.name === "string" ? value.name : "";
  return {
    id,
    name: normalizeAiProfileName(name, config),
    config,
  };
}

function normalizeAiProfileName(name: string | undefined, config: AiModelConfig): string {
  const trimmed = name?.trim();
  if (trimmed) return trimmed;
  try {
    const host = new URL(config.baseURL).host || config.baseURL;
    return `${config.model} / ${host}`;
  } catch {
    return `${config.model} / ${config.baseURL}`;
  }
}

function normalizeAppDraft(value: unknown): AppRuleDraft {
  if (!isRecord(value) || typeof value.id !== "string") {
    throw new Error("AI 返回 app 缺少 id");
  }
  if (!Array.isArray(value.groups)) {
    throw new Error("AI 返回 app 缺少 groups");
  }

  return {
    id: value.id,
    name: typeof value.name === "string" ? value.name : value.id,
    groups: value.groups.map(normalizeGroupDraft),
  };
}

function normalizeGroupDraft(value: unknown): AppRuleDraft["groups"][number] {
  if (!isRecord(value) || !Array.isArray(value.rules)) {
    throw new Error("AI 返回 group 缺少 rules");
  }

  const group = {
    ...value,
    key: typeof value.key === "number" ? value.key : 0,
    name: typeof value.name === "string" ? value.name : "AI 规则候选",
    rules: value.rules.map(normalizeRuleDraft),
  } as AppRuleDraft["groups"][number];
  return group;
}

function normalizeRuleDraft(value: unknown): RuleDraft {
  if (!isRecord(value)) {
    throw new Error("AI 返回 rule 必须是对象");
  }
  const matches = normalizeRuleMatches(value.matches, "matches");
  const anyMatches = normalizeRuleMatches(value.anyMatches, "anyMatches");
  const excludeMatches = normalizeRuleMatches(value.excludeMatches, "excludeMatches");
  const excludeAllMatches = normalizeRuleMatches(
    value.excludeAllMatches,
    "excludeAllMatches",
  );
  if (matches.length === 0 && anyMatches.length === 0) {
    throw new Error("AI 返回 rule 缺少 matches");
  }

  const normalized: Record<string, unknown> = {
    ...value,
    key: typeof value.key === "number" ? value.key : 0,
    ...(anyMatches.length > 0 ? { anyMatches } : {}),
    ...(excludeMatches.length > 0 ? { excludeMatches } : {}),
    ...(excludeAllMatches.length > 0 ? { excludeAllMatches } : {}),
  };
  if (matches.length > 0) {
    normalized.matches = matches;
  } else {
    delete normalized.matches;
  }
  return normalized as unknown as RuleDraft;
}

function normalizeRuleMatches(value: unknown, field: string): string[] {
  if (value === undefined || value === null) return [];
  if (typeof value === "string") return [value];
  if (!Array.isArray(value) || !value.every((item) => typeof item === "string")) {
    throw new Error(`AI 返回 rule.${field} 必须是选择器文字或全字符串数组`);
  }
  return value;
}

const AI_MAX_RETRIES = 2;
const AI_RETRY_BASE_DELAY_MS = 1500;

function isTransientNetworkError(cause: unknown): boolean {
  const message = cause instanceof Error ? cause.message : String(cause);
  const lower = message.toLowerCase();
  // 网络层临时错误
  if (
    lower.includes("software caused connection abort") ||
    lower.includes("connection reset") ||
    lower.includes("broken pipe") ||
    lower.includes("network request failed") ||
    lower.includes("请求超时") ||
    lower.includes("timeout") ||
    lower.includes("abort") ||
    lower.includes("econnreset") ||
    lower.includes("econnaborted") ||
    lower.includes("etimedout") ||
    lower.includes("network io error") ||
    lower.includes("socket closed")
  ) {
    return true;
  }
  // HTTP 5xx 服务器临时错误也重试
  return /^HTTP\s+5\d\d/.test(message) || /(^|\D)(500|502|503|504)(\D|$)/.test(lower);
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => globalThis.setTimeout(resolve, ms));
}

async function postAiJson(
  payload: AiRequestPayload,
  onDebugLog?: (line: string) => void,
): Promise<ChatCompletionResponse> {
  const raw = await sendAiRequest(
    {
      method: "POST",
      url: payload.url,
      headers: payload.headers,
      body: payload.body,
      timeoutMs: payload.timeoutMs,
    },
    onDebugLog,
  );
  return parseAiResponseBody(raw.text, onDebugLog);
}

interface AiRawResponse {
  status: number;
  text: string;
}

interface AiHttpRequest {
  method: "GET" | "POST";
  url: string;
  headers: Record<string, string>;
  body?: string;
  timeoutMs: number;
}

async function sendAiRequest(
  request: AiHttpRequest,
  onDebugLog?: (line: string) => void,
): Promise<AiRawResponse> {
  let lastError: unknown;
  const secret = bearerSecret(request.headers);

  for (let attempt = 0; attempt <= AI_MAX_RETRIES; attempt++) {
    try {
      return await attemptSendAiRequest(request, onDebugLog);
    } catch (cause) {
      lastError = cause;
      if (attempt < AI_MAX_RETRIES && isTransientNetworkError(cause)) {
        const delay = Math.min(
          AI_RETRY_BASE_DELAY_MS * Math.pow(2, attempt),
          12000,
        );
        onDebugLog?.(
          `retry:attempt=${attempt + 1}/${AI_MAX_RETRIES + 1} delay=${delay}ms reason=${formatTransientError(cause, secret)}`,
        );
        await sleep(delay);
        continue;
      }
      throw cause;
    }
  }
  throw lastError;
}

async function attemptSendAiRequest(
  request: AiHttpRequest,
  onDebugLog?: (line: string) => void,
): Promise<AiRawResponse> {
  const bridge = getAndroidBridge();
  if (bridge) {
    if (request.method === "POST" && typeof bridge.postJson === "function") {
      return postJsonWithAndroidBridge(request, onDebugLog);
    }
    if (request.method === "GET" && typeof bridge.getJson === "function") {
      return getJsonWithAndroidBridge(request, onDebugLog);
    }
    throw new Error(
      "当前 Android 版本不支持该网络请求，请升级 App 后重试",
    );
  }

  const startedAt = Date.now();
  onDebugLog?.(`fetch:start method=${request.method}`);
  const response = await enhancedFetch(
    request.url,
    {
      method: request.method,
      headers: request.headers,
      ...(request.body !== undefined ? { body: request.body } : {}),
    },
    {
      timeout: request.timeoutMs,
    },
  );
  const text = await response.text();
  onDebugLog?.(
    `fetch:result status=${response.status} ms=${Date.now() - startedAt} responseChars=${text.length}`,
  );
  if (!response.ok) {
    throw new Error(
      formatHttpError(response.status, text, bearerSecret(request.headers)),
    );
  }
  return { status: response.status, text };
}

function formatTransientError(cause: unknown, secret?: string): string {
  const secretOptions = secret ? { secrets: [secret] } : {};
  if (cause instanceof Error) {
    const message = redactSecrets(cause.message, secretOptions);
    return message.length > 100 ? message.slice(0, 100) + "..." : message;
  }
  return redactSecrets(String(cause), secretOptions).slice(0, 100);
}

function getAndroidBridge(): Window["GkdAndroidBridge"] | undefined {
  return typeof window !== "undefined" ? window.GkdAndroidBridge : undefined;
}

function callAndroidBridge(
  request: AiHttpRequest,
  invoke: (requestId: string) => void,
  onDebugLog?: (line: string) => void,
): Promise<AiRawResponse> {
  return new Promise((resolve, reject) => {
    const requestId = `ai-${Date.now()}-${Math.random().toString(36).slice(2)}`;
    const startedAt = Date.now();
    const secret = bearerSecret(request.headers);
    const secretOptions = secret ? { secrets: [secret] } : {};
    onDebugLog?.(`bridge:start requestId=${requestId}`);

    const previous = window.__GkdAndroidBridgeResult;
    let settled = false;

    const handler = (id: string, result: { ok: boolean; status?: number; body?: string; error?: string; [key: string]: unknown }) => {
      if (id !== requestId) {
        previous?.(id, result);
        return;
      }
      if (settled) return;
      settled = true;
      cleanup();
      const safeResultError = result.error
        ? redactSecrets(String(result.error), secretOptions)
        : "-";
      onDebugLog?.(
        `bridge:result requestId=${requestId} ok=${result.ok} status=${result.status ?? "-"} ms=${Date.now() - startedAt} responseChars=${result.body?.length ?? 0} error=${safeResultError}`,
      );
      if (!result.ok) {
        const status = result.status ?? 0;
        const body = result.body ?? "";
        // 4xx/5xx 都透传响应体，思考参数与 max_tokens 拒收检测才能读到原因。
        if (status >= 400 && body.trim()) {
          reject(
            new Error(
              formatHttpError(status, body, secret),
            ),
          );
        } else {
          reject(
            new Error(
              redactSecrets(
                result.error || `Android 网络请求失败（HTTP ${status || "?"}）`,
                secretOptions,
              ),
            ),
          );
        }
        return;
      }
      resolve({ status: result.status ?? 0, text: result.body ?? "" });
    };

    const timeout = window.setTimeout(() => {
      if (settled) return;
      settled = true;
      cleanup();
      const message = `模型请求超时：已等待 ${Math.round(request.timeoutMs / 1000)} 秒`;
      onDebugLog?.(`bridge:timeout requestId=${requestId} ms=${Date.now() - startedAt}`);
      reject(new Error(message));
    }, request.timeoutMs + 1500);

    window.__GkdAndroidBridgeResult = handler;

    function cleanup(): void {
      window.clearTimeout(timeout);
      if (window.__GkdAndroidBridgeResult === handler) {
        window.__GkdAndroidBridgeResult = previous;
      }
    }

    invoke(requestId);
  });
}

function postJsonWithAndroidBridge(
  request: AiHttpRequest,
  onDebugLog?: (line: string) => void,
): Promise<AiRawResponse> {
  const bridge = getAndroidBridge();
  if (!bridge || typeof bridge.postJson !== "function") {
    throw new Error("Android 网络桥不可用");
  }
  return callAndroidBridge(
    request,
    (requestId) =>
      bridge.postJson!(
        requestId,
        request.url,
        JSON.stringify(request.headers),
        request.body ?? "",
        request.timeoutMs,
      ),
    onDebugLog,
  );
}

function getJsonWithAndroidBridge(
  request: AiHttpRequest,
  onDebugLog?: (line: string) => void,
): Promise<AiRawResponse> {
  const bridge = getAndroidBridge();
  if (!bridge || typeof bridge.getJson !== "function") {
    throw new Error("当前 Android 版本不支持拉取模型列表，请升级 App");
  }
  return callAndroidBridge(
    request,
    (requestId) =>
      bridge.getJson!(
        requestId,
        request.url,
        JSON.stringify(request.headers),
        request.timeoutMs,
      ),
    onDebugLog,
  );
}

function bearerSecret(headers: Record<string, string>): string | undefined {
  const authorization = headers.Authorization ?? headers.authorization;
  if (!authorization) return undefined;
  const secret = authorization.replace(/^Bearer\s+/i, "").trim();
  return secret || undefined;
}

function firstNonEmptyErrorField(
  ...values: Array<unknown>
): string {
  for (const value of values) {
    if (typeof value === "string") {
      const trimmed = value.trim();
      if (trimmed) return trimmed;
    } else if (typeof value === "number" && Number.isFinite(value)) {
      return String(value);
    }
  }
  return "";
}

function extractJsonErrorDetail(parsed: ChatCompletionResponse): string {
  if (!parsed || typeof parsed !== "object") return "";
  if (typeof parsed.error === "string") {
    return parsed.error.trim();
  }
  if (parsed.error && typeof parsed.error === "object") {
    const message = firstNonEmptyErrorField(
      parsed.error.message,
      parsed.error.detail,
      parsed.error.error,
      parsed.message,
    );
    const code = firstNonEmptyErrorField(
      parsed.error.code,
      parsed.error.type,
      parsed.error.param,
    );
    if (message) {
      return code ? `${message}（${code}）` : message;
    }
    if (code) {
      return code;
    }
    if (Object.keys(parsed.error).length > 0) {
      return JSON.stringify(parsed.error);
    }
  }
  return firstNonEmptyErrorField(parsed.message);
}

function formatHttpError(
  status: number,
  body: string,
  secret?: string,
): string {
  const sanitized = redactSecrets(
    body,
    secret ? { secrets: [secret] } : {},
  ).trim();
  let detail = sanitized;
  try {
    const parsed = JSON.parse(sanitized) as ChatCompletionResponse;
    const extracted = extractJsonErrorDetail(parsed);
    if (extracted) {
      detail = extracted;
    }
  } catch {
    // 非 JSON 错误体保留原文片段。
  }
  const snippet =
    detail.length > 800 ? `${detail.slice(0, 800)}…` : detail || "未知错误";
  return `模型请求失败 ${status}: ${snippet}`;
}

export function extractAiErrorMessageFromBody(
  text: string,
  secret?: string,
): string {
  try {
    const parsed = JSON.parse(text) as ChatCompletionResponse;
    const detail = extractJsonErrorDetail(parsed);
    return detail
      ? redactSecrets(detail, secret ? { secrets: [secret] } : {})
      : "";
  } catch {
    return "";
  }
}

function parseAiResponseBody(
  text: string,
  onDebugLog?: (line: string) => void,
): ChatCompletionResponse {
  try {
    return JSON.parse(text) as ChatCompletionResponse;
  } catch {
    const sse = parseSseResponseBody(text);
    if (sse) return sse;
    const summary = summarizeTextForLog(text);
    onDebugLog?.(`response:non-json ${summary}`);
    throw new Error(`模型响应不是有效 JSON：${summary}`);
  }
}

function parseSseResponseBody(text: string): ChatCompletionResponse | null {
  const dataLines = text
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line.startsWith("data:"))
    .map((line) => line.slice(5).trim())
    .filter((line) => line && line !== "[DONE]");
  if (dataLines.length === 0) return null;

  const chunks: string[] = [];
  for (const line of dataLines) {
    try {
      const parsed = JSON.parse(line) as unknown;
      const piece = extractAiResponseContent(parsed);
      if (piece) chunks.push(piece);
    } catch {
      return null;
    }
  }

  return { choices: [{ message: { content: chunks.join("") } }] };
}

function firstNonEmptyString(...values: unknown[]): string {
  for (const value of values) {
    if (typeof value === "string" && value.trim()) return value;
  }
  return "";
}

function firstFiniteNumber(...values: unknown[]): number | undefined {
  for (const value of values) {
    if (typeof value === "number" && Number.isFinite(value)) return value;
  }
  return undefined;
}

function summarizeTextForLog(text: string): string {
  const compact = text.replace(/\s+/g, " ").trim();
  if (compact.length <= 420) return compact || "<empty>";
  return `${compact.slice(0, 240)} ... ${compact.slice(-160)}`;
}

function summarizeAiResponseShape(response: unknown): string {
  if (!isRecord(response)) return "shape=non-object";
  const keys = Object.keys(response).slice(0, 12).join(",");
  const choice = Array.isArray(response.choices) ? response.choices[0] : null;
  const choiceKeys = isRecord(choice) ? Object.keys(choice).slice(0, 12).join(",") : "-";
  const message = isRecord(choice) && isRecord(choice.message) ? choice.message : null;
  const messageKeys = message ? Object.keys(message).slice(0, 12).join(",") : "-";
  const finishReason = isRecord(choice) ? firstNonEmptyString(choice.finish_reason) || "-" : "-";
  const contentValue = message ? message.content : undefined;
  const reasoningValue = message ? message.reasoning_content : undefined;
  const contentLength = typeof contentValue === "string" ? contentValue.length : "-";
  const reasoningLength =
    typeof reasoningValue === "string" ? reasoningValue.length : "-";
  const messagePreview =
    typeof contentValue === "string" && contentValue.trim()
      ? ` content=${summarizeTextForLog(contentValue)}`
      : "";
  return `keys=${keys || "-"} choiceKeys=${choiceKeys} messageKeys=${messageKeys} finish=${finishReason} contentLen=${contentLength} reasoningLen=${reasoningLength}${messagePreview}`;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
