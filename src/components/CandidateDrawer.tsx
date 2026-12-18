import { useEffect, useMemo, useState } from "react";
import { Check, Eye, X } from "lucide-react";
import {
  CANDIDATE_FILTER_OPTIONS,
  countCandidateFilters,
  filterCandidates,
  type CandidateFilterCategory,
} from "../lib/candidateFilter";
import { RULE_ACTION_NAMES } from "../data/ruleSettings";
import { formatSwipeSummary } from "../lib/swipeGuardrails";
import type { SelectorCandidate } from "../types/ruleDraft";
import "../styles/workspace-google.css";

export interface CandidateDrawerProps {
  open: boolean;
  candidates: SelectorCandidate[];
  selectedId: string | null;
  onSelect: (candidate: SelectorCandidate) => void;
  onPreview?: (candidate: SelectorCandidate) => void;
  onClose: () => void;
}

const STRATEGY_LABELS: Record<SelectorCandidate["strategyName"], string> = {
  stableResourceSemantic: "稳定资源 + 跳过语义",
  exactVid: "按控件编号识别（vid）",
  exactId: "按完整编号识别（id）",
  exactDesc: "按无障碍说明识别",
  typePlusExactAttr: "按类型 + 属性识别",
  exactTextWithContext: "上下文保护短文本",
  textSkipGuarded: "开屏跳过按钮",
  clickParentDirectChildText: "点击可点父节点",
  clickParentByChildIdVid: "子控件定位父点击",
  simpleSiblingCancelVsCTA: "旁边按钮确认位置",
  simpleContextRelation: "同层提示确认位置",
  ambiguousTargetNarrowing: "多命中自动收窄",
  structuralTargetFallback: "匿名控件结构定位",
  adContainerSkipFallback: "广告容器内跳过兜底",
  clickableAncestorFallback: "可点击父区域兜底",
  visibleNodeFallback: "可见节点兜底",
  negativeActionVariantUnion: "否定动作变体合并",
};

function formatRiskBadge(level: SelectorCandidate["risk"]["level"]): {
  label: string;
  tone: "tone-primary" | "tone-warn" | "tone-bad";
} {
  if (level === "low") return { label: "低风险", tone: "tone-primary" };
  if (level === "medium") return { label: "中风险", tone: "tone-warn" };
  return { label: "高风险", tone: "tone-bad" };
}

export function formatActionLabel(candidate: SelectorCandidate): string {
  const action = candidate.actionPlan.action ?? candidate.rule.action;
  const swipeArg = candidate.actionPlan.swipeArg ?? candidate.rule.swipeArg;
  if (action === "swipe" || swipeArg) {
    return `滑动（${swipeArg ? formatSwipeSummary(swipeArg) : "缺少轨迹"}）`;
  }
  if (!action) return "默认点击";
  return RULE_ACTION_NAMES[action] ?? action;
}

export function CandidateDrawer({
  open,
  candidates,
  selectedId,
  onSelect,
  onPreview,
  onClose,
}: CandidateDrawerProps) {
  const [filter, setFilter] = useState<CandidateFilterCategory>("all");

  useEffect(() => {
    if (!open) return;
    setFilter("all");
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        onClose();
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [open, onClose]);

  const counts = useMemo(() => countCandidateFilters(candidates), [candidates]);
  const filteredCandidates = useMemo(
    () => filterCandidates(candidates, filter),
    [candidates, filter],
  );
  const indexMap = useMemo(() => {
    const map = new Map<string, number>();
    candidates.forEach((item, idx) => {
      map.set(item.id, idx + 1);
    });
    return map;
  }, [candidates]);

  if (!open) return null;

  return (
    <div
      className="gkd-sheet-backdrop"
      role="presentation"
      onClick={onClose}
    >
      <section
        aria-label="全部规则候选"
        aria-modal="true"
        className="gkd-sheet-panel gkd-candidate-drawer"
        role="dialog"
        onClick={(event) => event.stopPropagation()}
      >
        <div className="gkd-sheet-handle" aria-hidden="true" />
        <div className="gkd-sheet-head">
          <h2>全部识别方案（{candidates.length}）</h2>
          <button
            aria-label="关闭全部候选"
            className="android-icon-button"
            type="button"
            onClick={onClose}
          >
            <X size={18} />
          </button>
        </div>

        <div
          aria-label="候选筛选分类"
          className="gkd-filter-tabs"
          role="tablist"
        >
          {CANDIDATE_FILTER_OPTIONS.map((option) => {
            const active = filter === option.id;
            const count = counts[option.id];
            return (
              <button
                key={option.id}
                aria-selected={active}
                className={`gkd-filter-pill${active ? " active" : ""}`}
                role="tab"
                type="button"
                onClick={() => setFilter(option.id)}
              >
                {option.label} ({count})
              </button>
            );
          })}
        </div>

        <div className="gkd-drawer-cand-list">
          {filteredCandidates.length === 0 ? (
            <div className="gkd-drawer-empty">
              当前分类暂无候选规则，可切换「全部」查看全部 {candidates.length} 条候选
            </div>
          ) : (
            filteredCandidates.map((candidate) => {
              const originalIndex = indexMap.get(candidate.id) ?? 1;
              const isSelected = candidate.id === selectedId;
              const risk = formatRiskBadge(candidate.risk.level);
              const strategyLabel =
                STRATEGY_LABELS[candidate.strategyName] ?? candidate.title;
              const selectorCode = candidate.rule.matches.join("\n&& ");
              const hasFastQuery = Boolean(candidate.rule.fastQuery);
              const hitCount = candidate.validation.hitCount;

              return (
                <article
                  key={candidate.id}
                  className={`gkd-drawer-cand-item${isSelected ? " active" : ""}`}
                >
                  <div className="gkd-drawer-cand-head">
                    <div className="gkd-drawer-cand-title">
                      <span className="gkd-drawer-cand-idx">#{originalIndex}</span>
                      <strong>{strategyLabel}</strong>
                    </div>
                    {isSelected && (
                      <span className="gkd-drawer-chip tone-primary">
                        <Check size={12} />
                        当前已选
                      </span>
                    )}
                  </div>

                  <div className="gkd-drawer-chips">
                    <span
                      className={`gkd-drawer-chip ${
                        hitCount === 1 ? "tone-good" : "tone-warn"
                      }`}
                    >
                      {hitCount === 1 ? "唯一命中 1" : `命中 ${hitCount}`}
                    </span>
                    <span className={`gkd-drawer-chip ${risk.tone}`}>
                      {risk.label} · {candidate.risk.finalScore}
                    </span>
                    <span className="gkd-drawer-chip">
                      {formatActionLabel(candidate)}
                    </span>
                    {hasFastQuery && (
                      <span className="gkd-drawer-chip">fastQuery</span>
                    )}
                  </div>

                  <pre className="gkd-drawer-selector-box">
                    <code>{selectorCode || "(空选择器)"}</code>
                  </pre>

                  <div className="gkd-drawer-cand-actions">
                    {onPreview && (
                      <button
                        className="android-button"
                        type="button"
                        onClick={() => onPreview(candidate)}
                      >
                        <Eye size={14} />
                        <span>预览命中</span>
                      </button>
                    )}
                    <button
                      className="android-button android-button-primary"
                      type="button"
                      onClick={() => onSelect(candidate)}
                    >
                      <Check size={14} />
                      <span>选用此候选</span>
                    </button>
                  </div>
                </article>
              );
            })
          )}
        </div>
      </section>
    </div>
  );
}
