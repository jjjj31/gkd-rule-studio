import { useEffect, useMemo, useRef, useState, type MouseEvent } from "react";
import { Bot, ClipboardCopy, Copy, ListChecks, Plus, RefreshCw } from "lucide-react";
import { verifyAiCandidates, type AiCandidateVerification } from "../lib/aiCandidateVerification";
import type {
  AiCandidateFeedback,
  AiFeedbackResult,
  AiModelConfig,
  AiRuleCandidate,
} from "../lib/aiModel";
import { copyTextToClipboard } from "../lib/clipboard";
import {
  aiCandidateSourceKey,
  findInlineTestItem,
  type InlineAiSession,
  type InlineRuleTestItem,
  type InlineRuleTestingState,
  type InlineTestStatus,
} from "../lib/inlineRuleTesting";
import { stringifyRuleDraft } from "../lib/ruleDraft";
import { redactSecrets } from "../lib/secretRedaction";
import { validateAiCandidateAgainstSnapshot } from "../lib/selectorMatcher";
import type { TestSubscriptionDraft } from "../lib/testSubscription";
import type { ParsedGkdSnapshot } from "../types/gkdSnapshot";
import {
  collectAiCandidateSelectors,
  formatAiOperationStatus,
  isAiCandidateImported,
  type AiOperation,
  type AiUiMessage,
} from "./AndroidAiShared";
import { inlineStatusLabel, renderInlineCandidateActions } from "./AndroidInlineActions";

/** 工作区内置 AI 规则生成与多轮测试反馈面板。 */
export function AndroidAiPanel({
  config,
  canGenerate,
  candidates,
  workspaceMode,
  generatedMode,
  importingItemIds,
  inlineTesting,
  selectedAiCandidateId,
  session,
  sessionCount,
  snapshot,
  elapsedSeconds,
  loading,
  message,
  operation,
  testSubscription,
  onGenerate,
  onNewSession,
  onOpenSessions,
  onAddCandidate,
  onEndCandidateTest,
  onMarkCandidate,
  onImportCandidate,
  onSelectAiCandidate,
  onSendFeedback,
}: {
  config: AiModelConfig;
  canGenerate: boolean;
  candidates: AiRuleCandidate[];
  workspaceMode: "single" | "flow";
  generatedMode: "single" | "flow" | null;
  importingItemIds: Set<string>;
  inlineTesting: InlineRuleTestingState;
  selectedAiCandidateId: string | null;
  session: InlineAiSession | null;
  sessionCount: number;
  snapshot: ParsedGkdSnapshot | null;
  elapsedSeconds: number;
  loading: boolean;
  message: AiUiMessage | null;
  operation: AiOperation;
  testSubscription: TestSubscriptionDraft;
  onGenerate: () => void;
  onNewSession: () => void;
  onOpenSessions: () => void;
  onAddCandidate: (candidate: AiRuleCandidate) => void;
  onEndCandidateTest: (itemId: string) => void;
  onMarkCandidate: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onImportCandidate: (item: InlineRuleTestItem) => void;
  onSelectAiCandidate: (candidateId: string) => void;
  onSendFeedback: (feedbacks: AiCandidateFeedback[]) => void;
}) {
  const hasConfig = Boolean(
    config.baseURL.trim() && config.apiKey.trim() && config.model.trim(),
  );
  const feedbackMode = (generatedMode ?? workspaceMode) === "flow" ? "flow" : "single";
  const currentGeneration = session?.generation ?? (candidates.length > 0 ? 1 : 0);
  const sessionKey = `${session?.id ?? "no-session"}:${currentGeneration}`;
  const candidateTestStatuses = useMemo(() => {
    const map: Record<string, InlineTestStatus> = {};
    if (!session) return map;
    for (const candidate of candidates) {
      const item = findInlineTestItem(
        inlineTesting,
        "ai-candidate",
        session.mode,
        session.snapshotId,
        session.controlKey,
        aiCandidateSourceKey(session.id, candidate.id, session.generation),
      );
      if (item) {
        map[candidate.id] = item.status;
      }
    }
    return map;
  }, [candidates, inlineTesting, session]);

  const primaryButtonLabel = loading
    ? operation === "feedback"
      ? "反馈修正中"
      : "生成中"
    : !canGenerate
      ? "新 session 后生成"
      : workspaceMode === "flow"
        ? "生成流程规则"
        : "生成 AI 规则";

  return (
    <div className="android-tab-content android-ai-panel">
      <div className="android-ai-heading">
        <div className="android-section-title">
          <h2>AI 规则候选</h2>
          <span>
            当前模型：{config.model || "未配置"}
            {session
              ? ` · 当前会话：${
                  currentGeneration > 0 ? `第 ${currentGeneration} 轮` : "新会话（待生成）"
                }`
              : ""}
          </span>
        </div>
        <button
          aria-label="管理 AI sessions"
          className="android-button android-ai-session-trigger"
          disabled={loading}
          type="button"
          onClick={onOpenSessions}
        >
          <ListChecks size={15} />
          <span>会话 ({sessionCount})</span>
        </button>
      </div>

      {session && (
        <div className="android-target-summary android-ai-session-banner">
          <strong>
            {session.appName ? `${session.appName} · ` : ""}
            {session.nodeId !== undefined ? `节点 #${session.nodeId} · ` : ""}
            {currentGeneration > 0
              ? `第 ${currentGeneration} 轮候选（共 ${candidates.length} 条）`
              : "空白新会话（点击下方按钮开始生成）"}
          </strong>
          <span>
            {session.contextSummary || session.title}
            {session.feedbackHistory.length > 0
              ? ` · 已完成 ${session.feedbackHistory.length} 轮反馈迭代（本轮已自动屏蔽旧轮次候选）`
              : ""}
          </span>
          {session.feedbackHistory.length > 0 && (
            <details className="android-ai-history-details">
              <summary>
                查看前 {session.feedbackHistory.length} 轮反馈记录（已与当前第 {currentGeneration} 轮隔离）
              </summary>
              <div className="inline-test-feedback-list">
                {session.feedbackHistory.map((entry, idx) => (
                  <div
                    key={`${entry.at}-${idx}`}
                    className="inline-test-feedback-entry"
                  >
                    <small>
                      第 {entry.generation ?? idx + 1} 轮反馈 ·{" "}
                      {new Date(entry.at).toLocaleTimeString("zh-CN", {
                        hour12: false,
                      })}
                    </small>
                    <span>{entry.note}</span>
                  </div>
                ))}
              </div>
            </details>
          )}
        </div>
      )}

      <div className="android-ai-actions">
        <button
          className="android-button"
          disabled={loading}
          type="button"
          onClick={onNewSession}
        >
          <Plus size={16} />
          新 session
        </button>
        <button
          className="android-button android-button-primary"
          disabled={!hasConfig || loading || !canGenerate}
          type="button"
          onClick={onGenerate}
        >
          {loading ? <RefreshCw className="spin" size={16} /> : <Bot size={16} />}
          {primaryButtonLabel}
        </button>
      </div>

      {loading && (
        <div className="android-ai-busy" role="status">
          <RefreshCw className="spin" size={18} />
          <span>{formatAiOperationStatus(operation, elapsedSeconds)}</span>
        </div>
      )}
      {message && (
        <div className="android-ai-message-row">
          <p className="android-ai-message">{message.text}</p>
          {message.isError && (
            <button
              aria-label="复制详细报错"
              className="android-icon-button"
              title="复制脱敏后的详细报错"
              type="button"
              onClick={() =>
                void copyTextToClipboard(
                  redactSecrets(message.text, { secrets: [config.apiKey] }),
                )
              }
            >
              <Copy size={14} />
            </button>
          )}
        </div>
      )}
      {generatedMode && generatedMode !== workspaceMode && (
        <p className="android-ai-warning">
          当前显示的是{generatedMode === "flow" ? "流程" : "单步"}模式候选，重新生成后会更新。
        </p>
      )}

      {candidates.length > 0 ? (
        <div className="android-ai-candidate-list">
          {candidates.map((candidate) => (
            <AndroidAiCandidateCard
              key={`${sessionKey}:${candidate.id}`}
              candidate={candidate}
              importingItemIds={importingItemIds}
              inlineTesting={inlineTesting}
              imported={isAiCandidateImported(testSubscription, candidate)}
              isSelected={candidate.id === selectedAiCandidateId}
              session={session}
              snapshot={snapshot}
              onAddCandidate={onAddCandidate}
              onEndTest={onEndCandidateTest}
              onImport={onImportCandidate}
              onMarkTest={onMarkCandidate}
              onSelect={onSelectAiCandidate}
            />
          ))}
          <AndroidAiBatchFeedbackPanel
            key={sessionKey}
            actionLabel={`发送第 ${currentGeneration || 1} 轮反馈并生成第 ${(currentGeneration || 1) + 1} 轮候选`}
            candidateTestStatuses={candidateTestStatuses}
            candidates={candidates}
            flowMode={feedbackMode === "flow"}
            generation={currentGeneration || 1}
            loading={loading}
            sessionKey={sessionKey}
            onSubmit={onSendFeedback}
          />
        </div>
      ) : null}
    </div>
  );
}

export function AndroidAiCandidateCard({
  candidate,
  imported,
  importingItemIds,
  inlineTesting,
  isSelected,
  session,
  snapshot,
  onAddCandidate,
  onEndTest,
  onMarkTest,
  onImport,
  onSelect,
}: {
  candidate: AiRuleCandidate;
  imported: boolean;
  importingItemIds?: Set<string>;
  inlineTesting: InlineRuleTestingState;
  isSelected: boolean;
  session: InlineAiSession | null;
  snapshot: ParsedGkdSnapshot | null;
  onAddCandidate: (candidate: AiRuleCandidate) => void;
  onEndTest: (itemId: string) => void;
  onMarkTest: (
    itemId: string,
    status: Exclude<InlineTestStatus, "idle" | "testing">,
  ) => void;
  onImport: (item: InlineRuleTestItem) => void;
  onSelect: (candidateId: string) => void;
}) {
  const selectors = collectAiCandidateSelectors(candidate);
  const [copiedJson5, setCopiedJson5] = useState(false);
  const testItem = session
    ? findInlineTestItem(
        inlineTesting,
        "ai-candidate",
        session.mode,
        session.snapshotId,
        session.controlKey,
        aiCandidateSourceKey(session.id, candidate.id, session.generation),
      )
    : null;
  const isImported = imported || Boolean(testItem?.importedAt);

  const candidateValidation = useMemo(() => {
    if (!snapshot) return null;
    return validateAiCandidateAgainstSnapshot(candidate, snapshot);
  }, [candidate, snapshot]);
  const pickedNode = useMemo(() => {
    if (!snapshot || session?.nodeId === undefined || session.nodeId === null) {
      return null;
    }
    const nodeId =
      typeof session.nodeId === "number"
        ? session.nodeId
        : Number(session.nodeId);
    return Number.isFinite(nodeId) ? snapshot.nodeById.get(nodeId) ?? null : null;
  }, [session?.nodeId, snapshot]);
  const candidateVerification = useMemo(() => {
    if (!snapshot) return null;
    return verifyAiCandidates(snapshot, [candidate], pickedNode)[0] ?? null;
  }, [candidate, pickedNode, snapshot]);
  const verificationPassed =
    candidateVerification?.status === "pass" &&
    candidateVerification.allRulesPass;

  async function copyCandidateJson5(
    event: MouseEvent<HTMLButtonElement>,
  ): Promise<void> {
    event.stopPropagation();
    await copyTextToClipboard(stringifyRuleDraft(candidate.app));
    setCopiedJson5(true);
    window.setTimeout(() => setCopiedJson5(false), 1300);
  }

  const unparsed = candidateValidation?.unparsedMatches ?? [];

  return (
    <article
      className={`android-ai-candidate-card${isSelected ? " selected" : ""}`}
      role="button"
      tabIndex={0}
      onClick={() => onSelect(candidate.id)}
      onKeyDown={(e) => {
        if (e.key === "Enter" || e.key === " ") onSelect(candidate.id);
      }}
    >
      <div className="android-ai-candidate-head">
        <div>
          <strong>
            {candidate.title}
            {session && session.generation > 1
              ? `（第 ${session.generation} 轮）`
              : ""}
          </strong>
          <span>{candidate.summary || "AI 未提供验证说明"}</span>
        </div>
        {isImported && <em>已导入</em>}
      </div>
      {candidate.risk && <p className="android-ai-risk">{candidate.risk}</p>}
      {unparsed.length > 0 ? (
        <p className="android-ai-warning">
          ⚠️ {unparsed.length} 条 selector 本工具无法预览，需人工验证：
          {unparsed.slice(0, 2).map((match) => (
            <code key={match}>{match}</code>
          ))}
          {unparsed.length > 2 ? " …" : null}
        </p>
      ) : null}
      {candidateVerification && unparsed.length === 0 ? (
        <p
          className={
            verificationPassed ? "android-ai-message" : "android-ai-warning"
          }
        >
          {verificationPassed
            ? `本地验证：${formatAiVerificationSummary(candidateVerification)}`
            : candidateVerification.status === "pass"
              ? `本地验证部分通过：${formatAiVerificationSummary(candidateVerification)}`
              : `本地验证未通过：${formatAiVerificationSummary(candidateVerification)}`}
        </p>
      ) : null}
      <div className="android-ai-selector-list">
        {selectors.slice(0, 4).map((selector, index) => (
          <code key={`${candidate.id}-${index}`}>{selector}</code>
        ))}
      </div>
      <div className="android-action-row">
        <span className={`inline-test-status status-${testItem?.status ?? "idle"}`}>
          {inlineStatusLabel(testItem?.status ?? "idle")}
        </span>
        <button
          className="android-candidate-detail"
          type="button"
          onClick={(event) => void copyCandidateJson5(event)}
        >
          {copiedJson5 ? "已复制 JSON5" : "复制 JSON5"}
        </button>
        {renderInlineCandidateActions({
          item: testItem,
          imported: isImported,
          importing: Boolean(testItem && importingItemIds?.has(testItem.id)),
          feedbackActions: true,
          targetLabel: "测试",
          onStart: () => onAddCandidate(candidate),
          onEnd: onEndTest,
          onMark: onMarkTest,
          onImport,
        })}
      </div>
    </article>
  );
}

function formatAiVerificationSummary(
  verification: AiCandidateVerification,
): string {
  const passedRule = verification.rules.find((rule) => rule.status === "pass");
  const hit = passedRule?.hitNodes[0];
  if (verification.status === "pass" && hit) {
    const label = hit.text || hit.desc;
    const className = hit.className.slice(hit.className.lastIndexOf(".") + 1) || hit.className;
    const failedRules = verification.rules.filter(
      (rule) => rule.status !== "pass",
    ).length;
    const suffix =
      !verification.allRulesPass && failedRules > 0
        ? `；另有 ${failedRules} 条规则未通过`
        : "";
    return `唯一命中 #${hit.id} ${className}${label ? ` ${JSON.stringify(label)}` : ""}${suffix}`;
  }
  if (verification.diagnostics.length > 0) {
    const extra =
      verification.diagnostics.length > 1
        ? `；另有 ${verification.diagnostics.length - 1} 条问题`
        : "";
    return `${verification.diagnostics[0]}${extra}`;
  }
  if (verification.status === "unknown") {
    return "缺少可对照的用户选点，只能确认命中数量。";
  }
  return "没有规则同时满足解析、唯一命中和目标一致。";
}

type AiFeedbackDraft = Record<
  string,
  {
    enabled: boolean;
    result: Exclude<AiFeedbackResult, "success">;
    note: string;
  }
>;

export function AndroidAiBatchFeedbackPanel({
  actionLabel,
  candidates,
  candidateTestStatuses,
  flowMode,
  generation,
  loading,
  sessionKey,
  onSubmit,
}: {
  actionLabel: string;
  candidates: AiRuleCandidate[];
  candidateTestStatuses?: Record<string, InlineTestStatus>;
  flowMode: boolean;
  generation?: number;
  loading: boolean;
  sessionKey: string;
  onSubmit: (feedbacks: AiCandidateFeedback[]) => void;
}) {
  const [drafts, setDrafts] = useState<AiFeedbackDraft>({});
  const manualUncheckedRef = useRef<Set<string>>(new Set());
  const lastSessionKeyRef = useRef<string>(sessionKey);

  useEffect(() => {
    const sessionKeyChanged = lastSessionKeyRef.current !== sessionKey;
    if (sessionKeyChanged) {
      lastSessionKeyRef.current = sessionKey;
      manualUncheckedRef.current.clear();
    }
    setDrafts((current) => {
      const base = sessionKeyChanged ? {} : current;
      const next: AiFeedbackDraft = {};
      for (const candidate of candidates) {
        const existing = base[candidate.id];
        const cardStatus = candidateTestStatuses?.[candidate.id];
        const cardMarkedFailed =
          cardStatus === "invalid" ||
          cardStatus === "mistouch" ||
          cardStatus === "other";
        const cardMarkedValid = cardStatus === "valid";
        const autoEnable =
          cardMarkedFailed && !manualUncheckedRef.current.has(candidate.id);
        next[candidate.id] = {
          enabled: cardMarkedValid
            ? false
            : existing
              ? existing.enabled || autoEnable
              : autoEnable,
          result:
            existing?.result ??
            (cardStatus === "mistouch" ? "mistouch" : "not-triggered"),
          note: existing?.note ?? "",
        };
      }
      return next;
    });
  }, [candidates, candidateTestStatuses, sessionKey]);

  const selectedFeedbacks = candidates
    .map((candidate) => {
      const draft = drafts[candidate.id];
      if (!draft?.enabled) return null;
      return {
        candidate,
        result: flowMode ? "flow-note" : draft.result,
        note: draft.note,
      } satisfies AiCandidateFeedback;
    })
    .filter((item): item is AiCandidateFeedback => item !== null);

  return (
    <section className="android-ai-feedback-summary">
      <div className="android-section-title">
        <h2>
          测试反馈汇总
          {generation && generation > 0 ? `（当前第 ${generation} 轮）` : ""}
        </h2>
        <span>
          在上方候选点「无效」会自动勾选此项；勾选未生效的候选并选好现象后发送，即可进入下一轮修正。
        </span>
      </div>
      <div className="android-ai-feedback-list">
        {candidates.map((candidate) => {
          const draft = drafts[candidate.id] ?? {
            enabled: false,
            result: "not-triggered",
            note: "",
          };
          return (
            <div key={`${sessionKey}:${candidate.id}`} className="android-ai-feedback-row">
              <label className="android-ai-feedback-check">
                <input
                  checked={draft.enabled}
                  disabled={loading}
                  type="checkbox"
                  onChange={(event) => {
                    const checked = event.target.checked;
                    if (!checked) {
                      manualUncheckedRef.current.add(candidate.id);
                    } else {
                      manualUncheckedRef.current.delete(candidate.id);
                    }
                    setDrafts((current) => ({
                      ...current,
                      [candidate.id]: {
                        ...draft,
                        enabled: checked,
                      },
                    }));
                  }}
                />
                <strong>{candidate.title}</strong>
              </label>
              {!flowMode && (
                <select
                  aria-label="失效原因"
                  disabled={!draft.enabled || loading}
                  value={draft.result}
                  onChange={(event) =>
                    setDrafts((current) => ({
                      ...current,
                      [candidate.id]: {
                        ...draft,
                        result: event.target.value as Exclude<AiFeedbackResult, "success">,
                      },
                    }))
                  }
                >
                  <option value="not-triggered">未触发</option>
                  <option value="triggered-no-close">触发但没关闭</option>
                  <option value="mistouch">误触广告</option>
                  <option value="other">其他</option>
                </select>
              )}
              <textarea
                className="android-textarea android-ai-note"
                disabled={!draft.enabled || loading}
                placeholder={
                  flowMode
                    ? "写流程测试结果：停在哪一步、是否误触、需要什么延迟"
                    : "补充说明，可留空"
                }
                rows={1}
                value={draft.note}
                onChange={(event) =>
                  setDrafts((current) => ({
                    ...current,
                    [candidate.id]: {
                      ...draft,
                      note: event.target.value,
                    },
                  }))
                }
              />
            </div>
          );
        })}
      </div>
      <button
        className="android-button android-button-primary"
        disabled={loading || selectedFeedbacks.length === 0}
        type="button"
        onClick={() => {
          onSubmit(selectedFeedbacks);
        }}
      >
        {loading ? <RefreshCw className="spin" size={16} /> : <ClipboardCopy size={16} />}
        {loading
          ? "正在发送反馈并生成新一轮候选..."
          : selectedFeedbacks.length > 0
            ? `${actionLabel}（已选 ${selectedFeedbacks.length} 条）`
            : "请先勾选未生效的候选后再发送反馈"}
      </button>
    </section>
  );
}
