import {
  categorizeAiError,
  collectCandidateSwipeSummaries,
  maskApiKey,
  normalizeAiConfig,
  type AiModelConfig,
  type AiRuleCandidate,
} from "../lib/aiModel";
import { redactSecrets } from "../lib/secretRedaction";
import { normalizeSwipeArgForCompare } from "../lib/swipeExpression";
import { wasSelectorImported, type TestSubscriptionDraft } from "../lib/testSubscription";

/** 滑动规则的真机「轨迹提示」轻引导，供测试区、导出区与反馈面板复用。 */
export const GKD_SWIPE_TRAJECTORY_HINT =
  "滑动规则需 GKD 1.13+；建议在 GKD 设置中开启「轨迹提示」便于真机核对滑行位置与时长。";

export interface AiUiMessage {
  text: string;
  isError: boolean;
}

export type AiOperation = "test" | "generate" | "feedback" | null;

export const DEFAULT_AI_AUTO_TUNE_FIELDS: Pick<
  AiModelConfig,
  "maxTokens" | "maxTokensCeiling" | "maxTokensField" | "thinkingUnsupported"
> = {
  maxTokens: 16384,
  maxTokensCeiling: 0,
  maxTokensField: "auto",
  thinkingUnsupported: false,
};

export function createEmptyAiModelConfig(
  base?: Pick<
    AiModelConfig,
    "temperature" | "timeoutMs" | "supportsMultimodal" | "thinkingLevel"
  >,
): AiModelConfig {
  return {
    baseURL: "",
    apiKey: "",
    model: "",
    temperature: base?.temperature ?? 0.2,
    timeoutMs: base?.timeoutMs ?? 120000,
    supportsMultimodal: base?.supportsMultimodal ?? false,
    thinkingLevel: base?.thinkingLevel ?? "none",
    ...DEFAULT_AI_AUTO_TUNE_FIELDS,
  };
}

export function normalizeAiDraftConfig(input: Partial<AiModelConfig>): AiModelConfig {
  const normalized = normalizeAiConfig(input);
  return {
    ...normalized,
    baseURL: typeof input.baseURL === "string" ? input.baseURL : normalized.baseURL,
  };
}

export function formatAiError(cause: unknown, apiKey: string): string {
  const message = cause instanceof Error ? cause.message : "模型请求失败";
  const key = apiKey.trim();
  const withoutKey = key ? message.split(key).join(maskApiKey(key)) : message;
  const cleaned = redactSecrets(withoutKey);
  const diagnosis = categorizeAiError(cause);
  if (diagnosis.category !== "unknown") {
    return `${cleaned}\n${diagnosis.hint}`;
  }
  return cleaned;
}

export function formatAiOperationStatus(operation: AiOperation, elapsedSeconds: number): string {
  const seconds = `${elapsedSeconds} 秒`;
  if (operation === "test") return `正在测试连接，已等待 ${seconds}`;
  if (operation === "feedback") return `正在发送测试反馈并等待模型修正，已等待 ${seconds}`;
  return `模型正在生成规则候选，已等待 ${seconds}，长 prompt 可能需要 1-2 分钟`;
}

export function collectAiCandidateSelectors(candidate: AiRuleCandidate): string[] {
  return candidate.app.groups.flatMap((group) =>
    group.rules.flatMap((rule) => [
      ...(rule.matches ?? []),
      ...(rule.anyMatches ?? []),
    ]),
  );
}

export function rulePrimarySelectorsForCheck(rule: {
  matches?: string[];
  anyMatches?: string[];
}): string[] {
  if (Array.isArray(rule.matches) && rule.matches.length > 0) return rule.matches;
  if (Array.isArray(rule.anyMatches) && rule.anyMatches.length > 0) return rule.anyMatches;
  return [];
}

export function isAiCandidateImported(
  draft: TestSubscriptionDraft,
  candidate: AiRuleCandidate,
): boolean {
  const rules = candidate.app.groups.flatMap((group) => group.rules);
  return (
    rules.length > 0 &&
    rules.some((rule) =>
      wasSelectorImported(draft, rulePrimarySelectorsForCheck(rule), {
        action: rule.action,
        swipeArg: rule.swipeArg,
        position: rule.position,
      }),
    )
  );
}

/** 选中滑动候选是否已被画布原地微调（当前轨迹与 AI 原始轨迹不同）。 */
export function isAiCandidateSwipeTweaked(
  candidate: AiRuleCandidate | null | undefined,
): boolean {
  if (!candidate?.originalSwipeArg) return false;
  const current = collectCandidateSwipeSummaries(candidate)[0]?.swipeArg;
  if (!current) return true;
  return (
    JSON.stringify(normalizeSwipeArgForCompare(current)) !==
    JSON.stringify(normalizeSwipeArgForCompare(candidate.originalSwipeArg))
  );
}
