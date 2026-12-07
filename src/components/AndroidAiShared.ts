import {
  categorizeAiError,
  maskApiKey,
  normalizeAiConfig,
  type AiModelConfig,
  type AiRuleCandidate,
} from "../lib/aiModel";
import { redactSecrets } from "../lib/secretRedaction";
import { wasSelectorImported, type TestSubscriptionDraft } from "../lib/testSubscription";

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
      wasSelectorImported(draft, rulePrimarySelectorsForCheck(rule)),
    )
  );
}
