import { useEffect, useMemo, useRef, useState } from "react";
import type { ParsedGkdSnapshot, NormalizedSnapshotNode } from "../types/gkdSnapshot";
import type { SelectorCandidate } from "../types/ruleDraft";
import { copyTextToClipboard } from "../lib/clipboard";
import { createJsRegexToMatches } from "../lib/regexFallback";
import { analyzeTextTemplate } from "../lib/textVariableSelector";
import {
  applyConditionEditorDraft,
  clearPositionOnActionConflict,
  createConditionEditorModel,
  createConditionRowId,
  fixPositionActionConflictToClickCenter,
  selectorFromSnapshotNode,
  type ConditionEditorCondition,
  type ConditionEditorDraft,
  type ConditionEditorSelector,
} from "../lib/conditionEditor";
import { formatPositionSummary } from "../lib/clickPosition";
import { formatSwipeSummary } from "../lib/swipeGuardrails";
import "./ConditionEditor.css";

export interface ConditionEditorProps {
  snapshot: ParsedGkdSnapshot;
  candidate: SelectorCandidate;
  onPreview?: (candidate: SelectorCandidate | null) => void;
  onApply: (candidate: SelectorCandidate) => void;
  onCancel?: () => void;
}

const ATTR_LABELS = {
  text: "文字",
  desc: "描述",
  id: "资源 ID",
  vid: "VID",
} as const;

const OP_LABELS = {
  eq: "等于",
  contains: "包含",
  startsWith: "开头是",
  endsWith: "结尾是",
  matches: "正则 (~=)",
} as const;
const EXECUTION_LABELS: Record<string, string> = {
  activityIds: "适用页面", fastQuery: "快速查询", action: "动作",
  actionDelay: "动作延迟（毫秒）", matchTime: "匹配窗口（毫秒）",
  actionMaximum: "最多执行次数", actionCd: "动作间隔（毫秒）",
  forcedTime: "强制查询时间（毫秒）", matchRoot: "从根节点查询", resetMatch: "重置条件",
  swipeArg: "滑动轨迹（只读）", position: "自定义坐标（只读）",
};

export function ConditionEditor({
  snapshot,
  candidate,
  onPreview,
  onApply,
  onCancel,
}: ConditionEditorProps) {
  const [workingCandidate, setWorkingCandidate] = useState(candidate);
  const model = useMemo(
    () => createConditionEditorModel(workingCandidate),
    [workingCandidate],
  );
  const [draft, setDraft] = useState<ConditionEditorDraft | null>(
    model.supported ? model.draft : null,
  );
  const [loadedCandidate, setLoadedCandidate] = useState(candidate);
  const [advanced, setAdvanced] = useState(false);
  const [copyStatus, setCopyStatus] = useState("");

  useEffect(() => {
    setLoadedCandidate(candidate);
    setWorkingCandidate(candidate);
    const nextModel = createConditionEditorModel(candidate);
    setDraft(nextModel.supported ? nextModel.draft : null);
  }, [candidate]);

  const result = useMemo(
    () =>
      draft
        ? applyConditionEditorDraft({ snapshot, candidate: workingCandidate, draft })
        : { candidate: null, previewCandidate: undefined, validation: null },
    [draft, snapshot, workingCandidate],
  );

  useEffect(() => {
    onPreview?.(draft ? result.previewCandidate ?? null : loadedCandidate);
  }, [draft, loadedCandidate, onPreview, result.previewCandidate]);

  function cancelEditing() {
    onPreview?.(loadedCandidate);
    onCancel?.();
  }

  function applyEditing() {
    if (!result.candidate) return;
    onPreview?.(result.candidate);
    onApply(result.candidate);
  }

  if (!model.supported || !draft) {
    const reason = model.supported ? "条件草稿未加载。" : model.reason;
    return (
      <section className="condition-editor condition-editor-advanced" aria-label="条件编辑器">
        <header>
          <div>
            <strong>高级 JSON</strong>
            <span>只读：这条候选含条件表单不能无损表达的字段。</span>
          </div>
          <button type="button" onClick={cancelEditing}>
            取消
          </button>
        </header>
        <p role="status">{reason} 条件未做部分改写，完整原文保留如下。</p>
        <pre>{JSON.stringify(candidate.rule, null, 2)}</pre>
        <button
          type="button"
          onClick={() => {
            void copyTextToClipboard(JSON.stringify(candidate.rule, null, 2)).then(
              () => setCopyStatus("已复制完整规则"),
              () => setCopyStatus("复制失败，请手动选择上方 JSON"),
            );
          }}
        >
          复制完整规则
        </button>
        <span role="status">{copyStatus}</span>
      </section>
    );
  }

  const validation = result.validation;
  const relation = draft.relation;
  const isSwipeRule =
    workingCandidate.rule.action === "swipe" || Boolean(workingCandidate.rule.swipeArg);
  const isPositionRule =
    !isSwipeRule && Boolean(workingCandidate.rule.position);
  const readOnlyRuleFields = model.readOnlyRuleFields;
  const positionActionConflict =
    result.positionActionConflict ?? model.positionActionConflict;
  const targetLabel = isSwipeRule
    ? "触发节点"
    : isPositionRule
      ? "锚点节点"
      : "点击目标";

  return (
    <section className="condition-editor" aria-label="条件编辑器">
      <header>
        <div>
          <strong>修改定位规则</strong>
          <span>
            条件默认全部满足；每个候选
            {isSwipeRule
              ? "触发最后一个节点"
              : isPositionRule
                ? "锚定最后一个节点并执行偏移点击"
                : "点击最后一个目标"}
            。执行设置完整展示并随规则保留。
          </span>
          {readOnlyRuleFields.length > 0 && (
            <span>执行设置只读；需要调整时可返回场景设置。</span>
          )}
        </div>
        <div className="condition-editor-header-actions">
          <button
            type="button"
            onClick={cancelEditing}
          >
            取消
          </button>
          <button type="button" onClick={() => setAdvanced((value) => !value)}>
            {advanced ? "隐藏高级 JSON" : "高级 JSON"}
          </button>
        </div>
      </header>

      {readOnlyRuleFields.length > 0 && <details className="condition-editor-execution">
        <summary>执行设置（随规则保留）</summary>
        <dl>{readOnlyRuleFields.map((field) => <div key={field}>
          <dt>{EXECUTION_LABELS[field] ?? field}</dt>
          <dd>
            {field === "swipeArg" && workingCandidate.rule.swipeArg ? (
              <>
                <span>{formatSwipeSummary(workingCandidate.rule.swipeArg)}</span>
                <small>轨迹请在上方截图画布或轨迹条微调</small>
              </>
            ) : field === "position" && workingCandidate.rule.position ? (
              <>
                <span>
                  {formatPositionSummary(
                    workingCandidate.rule.position,
                    snapshot,
                    validation?.clickNodes[0] ?? null,
                  )}
                </span>
                <small>偏移坐标只读，请在原生画布微调</small>
              </>
            ) : (
              JSON.stringify(workingCandidate.rule[field])
            )}
          </dd>
        </div>)}</dl>
      </details>}
      {positionActionConflict && (
        <div className="condition-editor-conflict" role="alert">
          <strong>{positionActionConflict.message}</strong>
          <div className="condition-editor-conflict-actions">
            <button
              type="button"
              onClick={() =>
                setWorkingCandidate((current) =>
                  fixPositionActionConflictToClickCenter(current),
                )
              }
            >
              {`切回 ${positionActionConflict.recommendedAction}`}
            </button>
            <button
              type="button"
              onClick={() =>
                setWorkingCandidate((current) =>
                  clearPositionOnActionConflict(current),
                )
              }
            >
              清除偏移坐标
            </button>
          </div>
        </div>
      )}
      <ConditionFields
        label={targetLabel}
        value={draft.target}
        onChange={(target) => setDraft({ ...draft, target })}
      />

      <div className="condition-editor-relation">
        <label>
          <span>上下文</span>
          <select
            value={relation.kind}
            onChange={(event) => {
              const kind = event.target.value;
              if (kind === "none") {
                setDraft({ ...draft, relation: { kind: "none" } });
                return;
              }
              const context = suggestedContext(snapshot, draft.target, kind);
              if (!context) return;
              setDraft({ ...draft, relation: context });
            }}
          >
            <option value="none">无</option>
            <option value="parentChild">父子</option>
            <option value="adjacent">相邻兄弟</option>
          </select>
        </label>

        {relation.kind === "parentChild" && (
          <label>
            <span>上下文位置</span>
            <select
              value={relation.contextRole}
              onChange={(event) =>
                setDraft({
                  ...draft,
                  relation: {
                    ...relation,
                    contextRole: event.target.value === "parent" ? "parent" : "child",
                  },
                })
              }
            >
              <option value="parent">父节点</option>
              <option value="child">子节点</option>
            </select>
          </label>
        )}
        {relation.kind === "adjacent" && (
          <label>
            <span>上下文位置</span>
            <select
              value={relation.contextPosition}
              onChange={(event) =>
                setDraft({
                  ...draft,
                  relation: {
                    ...relation,
                    contextPosition: event.target.value === "before" ? "before" : "after",
                  },
                })
              }
            >
              <option value="before">目标前一个</option>
              <option value="after">目标后一个</option>
            </select>
          </label>
        )}

        {relation.kind === "none" ? (
          <p>当前只有一个目标条件组；可添加一位父/子或相邻节点缩小范围。</p>
        ) : (
          <ConditionFields
            label="上下文节点"
            value={relation.context}
            onChange={(context) => setDraft({ ...draft, relation: { ...relation, context } })}
          />
        )}
      </div>

      {relation.kind !== "none" && (
        <label className="condition-editor-node-picker">
          <span>从当前快照选择上下文节点</span>
          <select
            value=""
            onChange={(event) => {
              const node = snapshot.nodeById.get(Number(event.target.value));
              if (node) {
                setDraft({
                  ...draft,
                  relation: { ...relation, context: selectorFromSnapshotNode(node) },
                });
              }
            }}
          >
            <option value="">选择节点…</option>
            {snapshot.nodes.map((node) => (
              <option key={node.id} value={node.id}>
                {nodeOptionLabel(node)}
              </option>
            ))}
          </select>
        </label>
      )}

      <div className="condition-editor-validation" role="status">
        {result.error ? (
          <strong>{result.error}</strong>
        ) : (
          <strong>
            当前快照命中 {validation?.hitCount ?? 0} 个{targetLabel}
          </strong>
        )}
        {(validation?.hitCount ?? 0) > 1 && (
          <span>
            {isSwipeRule
              ? "规则较宽，会按首个命中触发节点执行滑动，不会一次对全部节点重复触发。"
              : "规则较宽，会在这些节点中分别尝试；不会一次点击全部节点。"}
          </span>
        )}
        {result.normalizations?.map((note) => <span key={note}>{note}</span>)}
        {result.previewCandidate &&
          !result.previewCandidate.rule.fastQuery &&
          result.previewCandidate.rule.matches.some((selector) => selector.includes("~=")) && (
            <span className="condition-editor-fastquery-hint">
              提示：纯正则（~=）无法走 fastQuery（快速查询），优先推荐「稳定 vid/id + 开头/结尾」匹配。
            </span>
          )}
        {result.preservedRuleFields && result.preservedRuleFields.length > 0 && (
          <span>已保留执行字段：{result.preservedRuleFields.join("、")}</span>
        )}
        {result.preservedActionPlanFields &&
          result.preservedActionPlanFields.length > 0 && (
            <span>
              已保留动作计划：{result.preservedActionPlanFields.join("、")}；请用高级 JSON 查看完整值。
            </span>
          )}
      </div>

      <div className="condition-editor-actions">
        <button
          type="button"
          onClick={cancelEditing}
        >
          取消编辑
        </button>
        <button
          type="button"
          disabled={!result.candidate}
          onClick={applyEditing}
        >
          应用条件
        </button>
      </div>

      {advanced && (
        <div className="condition-editor-json">
          <pre>{JSON.stringify(result.previewCandidate?.rule ?? workingCandidate.rule, null, 2)}</pre>
          <button
            type="button"
            onClick={() => {
              void copyTextToClipboard(
                JSON.stringify(result.previewCandidate?.rule ?? workingCandidate.rule, null, 2),
              )
                .then(
                  () => setCopyStatus("已复制当前完整规则"),
                  () => setCopyStatus("复制失败，请手动选择 JSON"),
                );
            }}
          >
            复制当前 JSON
          </button>
          <button type="button" onClick={() => setAdvanced(false)}>
            高级 JSON 只读
          </button>
          <span role="status">{copyStatus}</span>
        </div>
      )}
    </section>
  );
}

function conditionMatchesVariableForm(
  condition: ConditionEditorCondition,
  template: ReturnType<typeof analyzeTextTemplate>,
): boolean {
  switch (condition.op) {
    case "matches":
      return condition.value === template.regex;
    case "startsWith":
      return condition.value === template.prefix;
    case "endsWith":
      return condition.value === template.suffix;
    default:
      return false;
  }
}

export function remapVariableSourcesAfterRemove(
  current: Record<number, string>,
  removedIndex: number,
): Record<number, string> {
  const next: Record<number, string> = {};
  for (const [key, source] of Object.entries(current)) {
    const idx = Number(key);
    if (idx < removedIndex) {
      next[idx] = source;
    } else if (idx > removedIndex) {
      next[idx - 1] = source;
    }
  }
  return next;
}

function ConditionFields({
  label,
  value,
  onChange,
}: {
  label: string;
  value: ConditionEditorSelector;
  onChange: (value: ConditionEditorSelector) => void;
}) {
  const [variableSources, setVariableSources] = useState<Record<number, string>>({});
  const lastEmittedValueRef = useRef<ConditionEditorSelector>(value);

  useEffect(() => {
    if (lastEmittedValueRef.current !== value) {
      lastEmittedValueRef.current = value;
      setVariableSources({});
    }
  }, [value]);

  const emitValue = (nextValue: ConditionEditorSelector) => {
    lastEmittedValueRef.current = nextValue;
    onChange(nextValue);
  };

  const update = (index: number, patch: Partial<ConditionEditorCondition>) => {
    const nextConditions = value.conditions.map((condition, current) =>
      current === index ? { ...condition, ...patch } : condition,
    );
    setVariableSources((current) => {
      const next = { ...current };
      const previousCondition = value.conditions[index];
      const nextCondition = nextConditions[index];
      if (!previousCondition || !nextCondition) return current;

      if (patch.attr && patch.attr !== "text" && patch.attr !== "desc") {
        delete next[index];
      } else if (patch.value !== undefined) {
        if (analyzeTextTemplate(patch.value).hasVariable) {
          next[index] = patch.value;
        } else {
          delete next[index];
        }
      } else if (
        patch.op === "matches" &&
        !next[index] &&
        analyzeTextTemplate(previousCondition.value).hasVariable
      ) {
        next[index] = previousCondition.value;
      } else if (patch.op !== undefined && patch.op !== "matches") {
        if (!analyzeTextTemplate(nextCondition.value).hasVariable) {
          delete next[index];
        }
      }
      return next;
    });
    emitValue({
      ...value,
      conditions: nextConditions,
    });
  };

  const applyVariableForm = (
    index: number,
    form: "prefixSuffix" | "startsWith" | "endsWith" | "regex",
    source: string,
    template: ReturnType<typeof analyzeTextTemplate>,
  ) => {
    const condition = value.conditions[index];
    if (!condition) return;
    const baseId = condition.id ?? createConditionRowId();
    const replacements: ConditionEditorCondition[] = [];
    if (form === "prefixSuffix" && template.prefix && template.suffix) {
      replacements.push(
        { id: baseId, attr: condition.attr, op: "startsWith", value: template.prefix },
        {
          id: createConditionRowId(),
          attr: condition.attr,
          op: "endsWith",
          value: template.suffix,
        },
      );
    } else if (form === "startsWith" && template.prefix) {
      replacements.push({
        id: baseId,
        attr: condition.attr,
        op: "startsWith",
        value: template.prefix,
      });
    } else if (form === "endsWith" && template.suffix) {
      replacements.push({
        id: baseId,
        attr: condition.attr,
        op: "endsWith",
        value: template.suffix,
      });
    } else if (form === "regex" && template.regex) {
      replacements.push({
        id: baseId,
        attr: condition.attr,
        op: "matches",
        value: template.regex,
      });
    }
    if (replacements.length === 0) return;

    const previous = value.conditions[index - 1];
    const next = value.conditions[index + 1];
    const isPrefixSuffixPair =
      (condition.op === "startsWith" &&
        next?.op === "endsWith" &&
        next.attr === condition.attr &&
        variableSources[index + 1] === source) ||
      (condition.op === "endsWith" &&
        previous?.op === "startsWith" &&
        previous.attr === condition.attr &&
        variableSources[index - 1] === source);
    const start = condition.op === "endsWith" && isPrefixSuffixPair ? index - 1 : index;
    const count = isPrefixSuffixPair ? 2 : 1;

    const nextConditions = [...value.conditions];
    nextConditions.splice(start, count, ...replacements);
    setVariableSources((current) => {
      const nextSources: Record<number, string> = {};
      for (const [key, value] of Object.entries(current)) {
        const currentIndex = Number(key);
        if (currentIndex < start) {
          nextSources[currentIndex] = value;
        } else if (currentIndex >= start + count) {
          nextSources[currentIndex - count + replacements.length] = value;
        }
      }
      for (let offset = 0; offset < replacements.length; offset += 1) {
        nextSources[start + offset] = source;
      }
      return nextSources;
    });
    emitValue({ ...value, conditions: nextConditions });
  };

  return (
    <fieldset className="condition-editor-fields">
      <legend>{label}</legend>
      <label>
        <span>类型</span>
        <input
          value={value.typeName}
          placeholder="任意类型"
          onChange={(event) => emitValue({ ...value, typeName: event.target.value })}
        />
      </label>
      {value.conditions.map((condition, index) => {
        const rememberedSource = variableSources[index];
        const variableSource =
          rememberedSource ??
          (condition.op !== "matches" ? condition.value : "");
        const candidateTemplate =
          (condition.attr === "text" || condition.attr === "desc") && variableSource
            ? analyzeTextTemplate(variableSource)
            : null;
        const variableTemplate =
          candidateTemplate?.hasVariable &&
          (!rememberedSource || conditionMatchesVariableForm(condition, candidateTemplate))
            ? candidateTemplate
            : null;
        return (
          <div
            className="condition-editor-condition-wrap"
            key={condition.id ?? `cond-fallback-${index}`}
          >
            <div className="condition-editor-condition">
              <select
                aria-label={`${label}条件 ${index + 1} 属性`}
                value={condition.attr}
                onChange={(event) =>
                  update(index, {
                    attr: event.target.value as ConditionEditorCondition["attr"],
                  })
                }
              >
                {Object.entries(ATTR_LABELS).map(([attr, text]) => (
                  <option key={attr} value={attr}>{text}</option>
                ))}
              </select>
              <select
                aria-label={`${label}条件 ${index + 1} 关系`}
                value={condition.op}
                onChange={(event) =>
                  update(index, {
                    op: event.target.value as ConditionEditorCondition["op"],
                  })
                }
              >
                {Object.entries(OP_LABELS).map(([op, text]) => (
                  <option key={op} value={op}>{text}</option>
                ))}
              </select>
              <input
                aria-label={`${label}条件 ${index + 1} 值`}
                value={condition.value}
                onChange={(event) => update(index, { value: event.target.value })}
              />
              <button
                type="button"
                aria-label={`删除${label}条件 ${index + 1}`}
                onClick={() => {
                  setVariableSources((current) =>
                    remapVariableSourcesAfterRemove(current, index),
                  );
                  emitValue({
                    ...value,
                    conditions: value.conditions.filter((_, current) => current !== index),
                  });
                }}
              >
                删除
              </button>
            </div>
            {variableTemplate?.hasVariable && (
              <div className="condition-editor-variable-bar">
                <span>检测到动态变量：</span>
                {variableTemplate.prefix && variableTemplate.suffix && (
                  <button
                    type="button"
                    onClick={() =>
                      applyVariableForm(index, "prefixSuffix", variableSource, variableTemplate)
                    }
                  >
                    前后缀组合
                  </button>
                )}
                {variableTemplate.prefix && (
                  <button
                    type="button"
                    onClick={() =>
                      applyVariableForm(index, "startsWith", variableSource, variableTemplate)
                    }
                  >
                    仅开头
                  </button>
                )}
                {variableTemplate.suffix && (
                  <button
                    type="button"
                    onClick={() =>
                      applyVariableForm(index, "endsWith", variableSource, variableTemplate)
                    }
                  >
                    仅结尾
                  </button>
                )}
                {variableTemplate.regex && (
                  <button
                    type="button"
                    onClick={() =>
                      applyVariableForm(index, "regex", variableSource, variableTemplate)
                    }
                  >
                    变量正则
                  </button>
                )}
              </div>
            )}
          </div>
        );
      })}
      <div className="condition-editor-field-actions">
        <button
          type="button"
          onClick={() =>
            emitValue({
              ...value,
              conditions: [
                ...value.conditions,
                { id: createConditionRowId(), attr: "text", op: "eq", value: "" },
              ],
            })
          }
        >
          添加条件
        </button>
        <label className="condition-editor-toggle">
          <input
            type="checkbox"
            checked={value.clickable}
            onChange={(event) => emitValue({ ...value, clickable: event.target.checked })}
          />
          可点击
        </label>
        <label className="condition-editor-toggle">
          <input
            type="checkbox"
            checked={value.visibleToUser}
            onChange={(event) =>
              emitValue({ ...value, visibleToUser: event.target.checked })
            }
          />
          用户可见
        </label>
      </div>
    </fieldset>
  );
}

function suggestedContext(
  snapshot: ParsedGkdSnapshot,
  target: ConditionEditorSelector,
  kind: string,
): ConditionEditorDraft["relation"] {
  const matching = snapshot.nodes.find((node) => nodeMatches(node, target));
  if (kind === "parentChild" && matching) {
    const parent = snapshot.nodeById.get(matching.pid);
    if (parent) {
      return {
        kind: "parentChild",
        contextRole: "parent",
        context: selectorFromSnapshotNode(parent),
      };
    }
  }
  if (kind === "adjacent" && matching && matching.pid >= 0) {
    const siblings = snapshot.nodes.filter(
      (node) => node.pid === matching.pid && node.id !== matching.id,
    );
    if (siblings.length > 0) {
      return {
        kind: "adjacent",
        contextPosition: "before",
        context: selectorFromSnapshotNode(siblings[0]),
      };
    }
  }
  return { kind: "none" };
}

function nodeMatches(node: NormalizedSnapshotNode, selector: ConditionEditorSelector): boolean {
  const type = node.attr.name.slice(node.attr.name.lastIndexOf(".") + 1);
  if (selector.typeName && selector.typeName !== type) return false;
  return selector.conditions.every((condition) => {
    const value = node.attr[condition.attr];
    if (typeof value !== "string") return false;
    switch (condition.op) {
      case "eq":
        return value === condition.value;
      case "contains":
        return value.includes(condition.value);
      case "startsWith":
        return value.startsWith(condition.value);
      case "endsWith":
        return value.endsWith(condition.value);
      case "matches":
        try {
          return createJsRegexToMatches(condition.value)(value);
        } catch {
          return false;
        }
    }
  });
}

function nodeOptionLabel(node: NormalizedSnapshotNode): string {
  const label =
    node.attr.text ||
    node.attr.desc ||
    node.attr.vid ||
    node.attr.id ||
    node.attr.name.slice(node.attr.name.lastIndexOf(".") + 1) ||
    String(node.id);
  return `#${node.id} ${label}`;
}
