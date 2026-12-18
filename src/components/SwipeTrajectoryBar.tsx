/**
 * 改进版变体 A：画布正下方的紧凑滑动轨迹条。
 * 未选触发特征时只显示第 1 步引导；已选特征后提供方向预设、坐标基准、
 * 护栏提示与默认折叠的高级表达式设置。
 */
import { useEffect, useRef, useState, type RefObject } from "react";
import type {
  AiRuleCandidate,
} from "../lib/aiModel";
import { isAiCandidateSwipeTweaked } from "./AndroidAiShared";
import {
  buildPresetSwipeDraft,
  detectSwipeAnchor,
  evaluateGkdSwipeArg,
  pixelsToSwipeArg,
  validateGkdCoordinateExpression,
} from "../lib/swipeExpression";
import {
  buildCoordinateEnv,
  evaluateSwipeGuardrails,
  resolveSwipeDraftToArg,
  type SwipeSoftWarning,
} from "../lib/swipeGuardrails";
import type {
  NormalizedSnapshotNode,
  ParsedGkdSnapshot,
} from "../types/gkdSnapshot";
import type {
  GkdCoordValue,
  GkdPosition,
  GkdSwipeArg,
  RuleDraft,
  SwipeDirectionPreset,
  SwipeDraftConfig,
} from "../types/ruleDraft";

export { GKD_SWIPE_TRAJECTORY_HINT } from "./AndroidAiShared";

const DIRECTION_BUTTONS: ReadonlyArray<{
  key: "up" | "down" | "left" | "right";
  label: string;
}> = [
  { key: "up", label: "↑ 上滑" },
  { key: "down", label: "↓ 下滑" },
  { key: "left", label: "← 左滑" },
  { key: "right", label: "→ 右滑" },
];

const HORIZONTAL_KEYS: readonly (keyof GkdPosition)[] = ["left", "right", "x"];
const VERTICAL_KEYS: readonly (keyof GkdPosition)[] = ["top", "bottom", "y"];

export interface SwipeAxisKeys {
  horizontalKey: keyof GkdPosition;
  verticalKey: keyof GkdPosition;
}

export interface SwipeDraftFieldErrors {
  duration?: string;
  startHorizontal?: string;
  startVertical?: string;
  endHorizontal?: string;
  endVertical?: string;
}

export interface SwipeTrajectoryBarProps {
  snapshot: ParsedGkdSnapshot;
  triggerNode: NormalizedSnapshotNode | null;
  triggerSummary: string;
  draft: SwipeDraftConfig;
  guardrailRule?: Partial<RuleDraft>;
  aiCandidate?: AiRuleCandidate | null;
  /** 外部点击测试/复制/导出遇到非法滑动草稿时递增，自动展开高级表单并聚焦首个错误字段。 */
  focusErrorTrigger?: number;
  /** 省略 end 的存量原地按压规则：显式标注只读兼容。 */
  readOnlyPressOnly?: boolean;
  /** 滑动模式下已选触发节点后，是否已解锁画布放大镜重选触发节点。 */
  repickArmed?: boolean;
  onToggleRepick?: () => void;
  /** 用户补充的联合特征节点（AND 必须同时出现）。 */
  extraFeatures?: Array<{ id: number; label: string }>;
  addFeatureArmed?: boolean;
  onToggleAddFeature?: () => void;
  onRemoveExtraFeature?: (nodeId: number) => void;
  onDraftChange: (nextDraft: SwipeDraftConfig) => void;
  onRestoreAiSwipe?: () => void;
}

export function resolveSwipeAxisKeys(draft: SwipeDraftConfig): SwipeAxisKeys {
  if (draft.anchor === "screen") {
    return { horizontalKey: "x", verticalKey: "y" };
  }
  if (draft.anchor === "node") {
    return { horizontalKey: "left", verticalKey: "top" };
  }
  const findKey = (
    keys: readonly (keyof GkdPosition)[],
    fallback: keyof GkdPosition,
  ): keyof GkdPosition => {
    for (let i = 0; i < keys.length; i += 1) {
      const key = keys[i];
      if (draft.start[key] !== undefined && draft.end[key] !== undefined) {
        return key;
      }
    }
    for (let i = 0; i < keys.length; i += 1) {
      const key = keys[i];
      if (draft.start[key] !== undefined) return key;
    }
    for (let i = 0; i < keys.length; i += 1) {
      const key = keys[i];
      if (draft.end[key] !== undefined) return key;
    }
    return fallback;
  };
  return {
    horizontalKey: findKey(HORIZONTAL_KEYS, "x"),
    verticalKey: findKey(VERTICAL_KEYS, "y"),
  };
}

export function parseSwipeDraftDuration(
  draft: SwipeDraftConfig,
): number | null {
  const raw = draft.duration;
  if (typeof raw === "number") {
    return Number.isSafeInteger(raw) && raw > 0 ? raw : null;
  }
  const trimmed = raw.trim();
  if (!/^[0-9]+$/.test(trimmed)) return null;
  const value = Number(trimmed);
  return Number.isSafeInteger(value) && value > 0 ? value : null;
}

function validateAxisExpression(
  value: GkdCoordValue | undefined,
): string | undefined {
  if (value === undefined) return "请填写坐标表达式";
  if (typeof value === "string" && value.trim() === "") {
    return "请填写坐标表达式";
  }
  const compiled = validateGkdCoordinateExpression(value);
  if (!compiled.ok) return compiled.error;
  return undefined;
}

export function validateSwipeDraftFields(
  draft: SwipeDraftConfig,
): SwipeDraftFieldErrors {
  const errors: SwipeDraftFieldErrors = {};
  if (parseSwipeDraftDuration(draft) === null) {
    errors.duration = "时长必须是正整数（毫秒）";
  }
  const { horizontalKey, verticalKey } = resolveSwipeAxisKeys(draft);
  const startH = validateAxisExpression(draft.start[horizontalKey]);
  const startV = validateAxisExpression(draft.start[verticalKey]);
  const endH = validateAxisExpression(draft.end[horizontalKey]);
  const endV = validateAxisExpression(draft.end[verticalKey]);
  if (startH) errors.startHorizontal = startH;
  if (startV) errors.startVertical = startV;
  if (endH) errors.endHorizontal = endH;
  if (endV) errors.endVertical = endV;
  return errors;
}

export function applySwipeDirectionPreset(
  draft: SwipeDraftConfig,
  direction: "up" | "down" | "left" | "right",
): SwipeDraftConfig {
  const anchor: "screen" | "node" =
    draft.anchor === "node" ? "node" : "screen";
  const duration =
    parseSwipeDraftDuration(draft) ?? (anchor === "screen" ? 280 : 200);
  return buildPresetSwipeDraft(direction, anchor, duration);
}

function directionFromEvaluation(
  swipeArg: GkdSwipeArg,
  snapshot: ParsedGkdSnapshot,
  triggerNode: NormalizedSnapshotNode | null,
): SwipeDirectionPreset {
  const evaluation = evaluateGkdSwipeArg(
    swipeArg,
    buildCoordinateEnv(snapshot, triggerNode),
  );
  if (!evaluation.ok || evaluation.isPressOnly) return "custom";
  return evaluation.direction === "custom" ? "custom" : evaluation.direction;
}

/** 把一份 GkdSwipeArg 转成轨迹条可编辑的草稿（用于 AI 候选原地微调）。 */
export function draftFromSwipeArg(
  swipeArg: GkdSwipeArg,
  snapshot: ParsedGkdSnapshot,
  triggerNode: NormalizedSnapshotNode | null,
): SwipeDraftConfig {
  return {
    anchor: detectSwipeAnchor(swipeArg),
    direction: directionFromEvaluation(swipeArg, snapshot, triggerNode),
    start: { ...swipeArg.start },
    end: swipeArg.end ? { ...swipeArg.end } : {},
    duration: swipeArg.duration,
  };
}

/**
 * 切换坐标基准时，按当前快照像素位置反算等效比例，尽量保持箭头视觉位置不跳变。
 * 当前草稿无法求值时退回该基准的安全预设轨迹。
 */
export function switchSwipeAnchorDraft(
  draft: SwipeDraftConfig,
  nextAnchor: "screen" | "node",
  snapshot: ParsedGkdSnapshot,
  triggerNode: NormalizedSnapshotNode | null,
): SwipeDraftConfig {
  if (draft.anchor === nextAnchor) return draft;
  const env = buildCoordinateEnv(snapshot, triggerNode);
  const duration =
    parseSwipeDraftDuration(draft) ??
    (nextAnchor === "screen" ? 280 : 200);
  const resolved = resolveSwipeDraftToArg(draft);
  if (resolved.ok) {
    const evaluation = evaluateGkdSwipeArg(resolved.swipeArg, env);
    if (evaluation.ok) {
      const nextArg = pixelsToSwipeArg(
        {
          startX: evaluation.startX,
          startY: evaluation.startY,
          endX: evaluation.endX,
          endY: evaluation.endY,
        },
        nextAnchor,
        env,
        duration,
      );
      return {
        anchor: nextAnchor,
        direction: directionFromEvaluation(nextArg, snapshot, triggerNode),
        start: nextArg.start,
        end: nextArg.end ?? {},
        duration: nextArg.duration,
      };
    }
  }
  const fallbackDirection: "up" | "down" | "left" | "right" =
    draft.direction === "custom" ? "up" : draft.direction;
  return buildPresetSwipeDraft(fallbackDirection, nextAnchor, duration);
}

export function resolveSwipeDraftDirection(
  draft: SwipeDraftConfig,
  snapshot: ParsedGkdSnapshot,
  triggerNode: NormalizedSnapshotNode | null,
): SwipeDirectionPreset {
  const resolved = resolveSwipeDraftToArg(draft);
  if (!resolved.ok) return draft.direction;
  return directionFromEvaluation(resolved.swipeArg, snapshot, triggerNode);
}

function setAxisValue(
  position: GkdPosition,
  axis: "horizontal" | "vertical",
  key: keyof GkdPosition,
  value: string,
  preserveOtherKeys: boolean,
): GkdPosition {
  const next: GkdPosition = { ...position };
  if (!preserveOtherKeys) {
    const keys = axis === "horizontal" ? HORIZONTAL_KEYS : VERTICAL_KEYS;
    for (let i = 0; i < keys.length; i += 1) {
      const candidate = keys[i];
      if (candidate !== key) delete next[candidate];
    }
  }
  next[key] = value;
  return next;
}

const FIELD_ERROR_KEY_LABELS: Record<string, string> = {
  duration: "时长",
  "start.x": "起点水平坐标",
  "start.y": "起点垂直坐标",
  "end.x": "终点水平坐标",
  "end.y": "终点垂直坐标",
  "start.left": "起点水平坐标",
  "start.top": "起点垂直坐标",
  "end.left": "终点水平坐标",
  "end.top": "终点垂直坐标",
  "start.right": "起点水平坐标",
  "start.bottom": "起点垂直坐标",
  "end.right": "终点水平坐标",
  "end.bottom": "终点垂直坐标",
};

function formatResolveErrorKey(key: string): string {
  return FIELD_ERROR_KEY_LABELS[key] ?? key;
}

/**
 * 判断切换到「按节点滑动」反算等效坐标时，原轨迹起终点是否落在触发节点边界外。
 */
export function isSwipeOutsideTriggerNode(
  draft: SwipeDraftConfig,
  snapshot: ParsedGkdSnapshot,
  triggerNode: NormalizedSnapshotNode | null,
): boolean {
  if (!triggerNode) return false;
  const resolved = resolveSwipeDraftToArg(draft);
  if (!resolved.ok) return false;
  const evaluation = evaluateGkdSwipeArg(
    resolved.swipeArg,
    buildCoordinateEnv(snapshot, triggerNode),
  );
  if (!evaluation.ok) return false;
  const { left, top, right, bottom } = triggerNode.attr;
  const startOutside =
    evaluation.startX < left ||
    evaluation.startX > right ||
    evaluation.startY < top ||
    evaluation.startY > bottom;
  const endOutside =
    !evaluation.isPressOnly &&
    (evaluation.endX < left ||
      evaluation.endX > right ||
      evaluation.endY < top ||
      evaluation.endY > bottom);
  return startOutside || endOutside;
}

export function SwipeTrajectoryBar({
  snapshot,
  triggerNode,
  triggerSummary,
  draft,
  guardrailRule,
  aiCandidate,
  focusErrorTrigger,
  readOnlyPressOnly,
  repickArmed = false,
  onToggleRepick,
  extraFeatures,
  addFeatureArmed = false,
  onToggleAddFeature,
  onRemoveExtraFeature,
  onDraftChange,
  onRestoreAiSwipe,
}: SwipeTrajectoryBarProps) {
  const [anchorSwitchNotice, setAnchorSwitchNotice] = useState<string | null>(
    null,
  );
  const detailsRef = useRef<HTMLDetailsElement | null>(null);
  const durationInputRef = useRef<HTMLInputElement | null>(null);
  const startHInputRef = useRef<HTMLInputElement | null>(null);
  const startVInputRef = useRef<HTMLInputElement | null>(null);
  const endHInputRef = useRef<HTMLInputElement | null>(null);
  const endVInputRef = useRef<HTMLInputElement | null>(null);

  const hasAiSwipeCandidate = Boolean(aiCandidate);
  const isAiTweaked = isAiCandidateSwipeTweaked(aiCandidate);

  const axisKeys = resolveSwipeAxisKeys(draft);
  const fieldErrors = validateSwipeDraftFields(draft);
  const resolved = resolveSwipeDraftToArg(draft);
  let hardErrors: string[] = [];
  let softWarnings: SwipeSoftWarning[] = [];
  if (!resolved.ok) {
    const fromFields = [
      fieldErrors.duration,
      fieldErrors.startHorizontal,
      fieldErrors.startVertical,
      fieldErrors.endHorizontal,
      fieldErrors.endVertical,
    ].filter((item): item is string => Boolean(item));
    const coveredKeys: Record<string, true> = {
      duration: true,
      [`start.${axisKeys.horizontalKey}`]: true,
      [`start.${axisKeys.verticalKey}`]: true,
      [`end.${axisKeys.horizontalKey}`]: true,
      [`end.${axisKeys.verticalKey}`]: true,
    };
    const extras = Object.keys(resolved.errors)
      .filter((key) => coveredKeys[key] !== true)
      .map((key) => `${formatResolveErrorKey(key)}：${resolved.errors[key]}`);
    hardErrors = [...fromFields, ...extras];
    if (hardErrors.length === 0) {
      hardErrors = ["滑动轨迹草稿不完整，请检查高级设置"];
    }
  } else {
    const report = evaluateSwipeGuardrails({
      swipeArg: resolved.swipeArg,
      snapshot,
      triggerNode,
      rule: guardrailRule,
    });
    hardErrors = report.hardErrors;
    softWarnings = report.softWarnings;
  }

  useEffect(() => {
    if (!focusErrorTrigger) return;
    if (hardErrors.length === 0) return;
    if (detailsRef.current) {
      detailsRef.current.open = true;
    }
    const targetInput =
      (fieldErrors.duration ? durationInputRef.current : null) ??
      (fieldErrors.startHorizontal ? startHInputRef.current : null) ??
      (fieldErrors.startVertical ? startVInputRef.current : null) ??
      (fieldErrors.endHorizontal ? endHInputRef.current : null) ??
      (fieldErrors.endVertical ? endVInputRef.current : null) ??
      startHInputRef.current ??
      durationInputRef.current;
    if (targetInput) {
      targetInput.focus();
      if (typeof targetInput.scrollIntoView === "function") {
        targetInput.scrollIntoView({ block: "nearest" });
      }
    }
  }, [
    focusErrorTrigger,
    hardErrors.length,
    fieldErrors.duration,
    fieldErrors.startHorizontal,
    fieldErrors.startVertical,
    fieldErrors.endHorizontal,
    fieldErrors.endVertical,
  ]);

  if (!triggerNode && !hasAiSwipeCandidate) {
    return (
      <section className="swipe-trajectory-bar" aria-label="滑动轨迹">
        <div className="swipe-guide-card">
          第 1 步：请先在截图上点选需要识别的触发节点（如「广告」标签），选完后自动展开滑动方向与轨迹微调。
        </div>
      </section>
    );
  }

  const activeDirection = resolveSwipeDraftDirection(
    draft,
    snapshot,
    triggerNode,
  );
  const durationLabel =
    typeof draft.duration === "string" && draft.duration.trim() === ""
      ? "?"
      : String(draft.duration);
  const preserveOtherKeys = draft.anchor === "custom";
  const horizontalLabel = axisKeys.horizontalKey;
  const verticalLabel = axisKeys.verticalKey;

  const changePosition = (
    which: "start" | "end",
    axis: "horizontal" | "vertical",
    value: string,
  ): void => {
    const key =
      axis === "horizontal" ? axisKeys.horizontalKey : axisKeys.verticalKey;
    onDraftChange({
      ...draft,
      [which]: setAxisValue(
        draft[which],
        axis,
        key,
        value,
        preserveOtherKeys,
      ),
    });
  };

  return (
    <section className="swipe-trajectory-bar" aria-label="滑动轨迹">
      <div className="swipe-trigger-row">
        <span className="swipe-trigger-text">
          {addFeatureArmed
            ? "添加补充特征：在截图上拖动放大镜选另一个特征节点"
            : repickArmed
              ? "重选触发节点：在截图上拖动放大镜瞄准新节点"
              : `触发节点：${triggerSummary || "已选触发节点"}`}
        </span>
        {!hasAiSwipeCandidate && (onToggleRepick || onToggleAddFeature) && (
          <span className="swipe-trigger-actions">
            {onToggleRepick && (
              <button
                aria-pressed={repickArmed}
                className={`swipe-repick-btn ${repickArmed ? "is-active" : ""}`}
                type="button"
                onClick={onToggleRepick}
              >
                {repickArmed ? "取消重选" : "重选节点"}
              </button>
            )}
            {onToggleAddFeature && (
              <button
                aria-pressed={addFeatureArmed}
                className={`swipe-repick-btn ${addFeatureArmed ? "is-active" : ""}`}
                disabled={!addFeatureArmed && (extraFeatures?.length ?? 0) >= 4}
                type="button"
                onClick={onToggleAddFeature}
              >
                {addFeatureArmed ? "取消加特征" : "+ 加特征"}
              </button>
            )}
          </span>
        )}
        {readOnlyPressOnly && (
          <span className="swipe-chip swipe-chip-readonly">
            只读兼容（省略 end）
          </span>
        )}
        {isAiTweaked && (
          <span className="swipe-tweaked-wrap">
            <span className="swipe-chip swipe-chip-accent">已微调 AI 轨迹</span>
            {onRestoreAiSwipe && (
              <button
                className="swipe-chip-btn swipe-restore-btn"
                type="button"
                onClick={onRestoreAiSwipe}
              >
                恢复 AI 原轨迹
              </button>
            )}
          </span>
        )}
      </div>

      {extraFeatures && extraFeatures.length > 0 && (
        <div className="gkd-feature-chips" aria-label="补充特征节点">
          {extraFeatures.map((item, idx) => (
            <span key={item.id} className="gkd-feature-chip">
              <span>
                特征 {idx + 2}：{item.label}
              </span>
              {onRemoveExtraFeature && (
                <button
                  aria-label={`移除特征 ${item.label}`}
                  className="gkd-feature-chip-remove"
                  type="button"
                  onClick={() => onRemoveExtraFeature(item.id)}
                >
                  ×
                </button>
              )}
            </span>
          ))}
        </div>
      )}

      <div className="swipe-bar-controls">
        <div
          aria-label="滑动方向预设"
          className="swipe-direction-group"
          role="group"
        >
          {DIRECTION_BUTTONS.map((item) => (
            <button
              key={item.key}
              aria-pressed={activeDirection === item.key}
              className={`swipe-chip-btn${
                activeDirection === item.key ? " is-active" : ""
              }`}
              type="button"
              onClick={() => {
                setAnchorSwitchNotice(null);
                onDraftChange(applySwipeDirectionPreset(draft, item.key));
              }}
            >
              {item.label}
            </button>
          ))}
        </div>
        <div
          aria-label="坐标基准"
          className="swipe-anchor-group"
          role="group"
        >
          <button
            aria-pressed={draft.anchor === "screen"}
            className={`swipe-chip-btn${
              draft.anchor === "screen" ? " is-active" : ""
            }`}
            type="button"
            onClick={() => {
              setAnchorSwitchNotice(null);
              onDraftChange(
                switchSwipeAnchorDraft(draft, "screen", snapshot, triggerNode),
              );
            }}
          >
            按屏幕
          </button>
          <button
            aria-pressed={draft.anchor === "node"}
            className={`swipe-chip-btn${
              draft.anchor === "node" ? " is-active" : ""
            }`}
            type="button"
            onClick={() => {
              const outside = isSwipeOutsideTriggerNode(
                draft,
                snapshot,
                triggerNode,
              );
              setAnchorSwitchNotice(
                outside
                  ? "当前起终点部分落在触发节点边界外，已按节点比例反算；可拖动圆点微调或点击方向预设重置到节点内。"
                  : null,
              );
              onDraftChange(
                switchSwipeAnchorDraft(draft, "node", snapshot, triggerNode),
              );
            }}
          >
            按节点
          </button>
          {draft.anchor === "custom" && (
            <span className="swipe-chip swipe-chip-readonly">
              自定义表达式
            </span>
          )}
        </div>
      </div>

      {anchorSwitchNotice && (
        <div className="swipe-anchor-notice" role="status">
          <span>{anchorSwitchNotice}</span>
          <button
            aria-label="关闭提示"
            className="swipe-anchor-notice-close"
            type="button"
            onClick={() => setAnchorSwitchNotice(null)}
          >
            ×
          </button>
        </div>
      )}
      {hardErrors.length > 0 && (
        <div className="swipe-hard-errors" role="alert">
          <strong>需要修正：</strong>
          {hardErrors.join("；")}
        </div>
      )}
      {softWarnings.length > 0 && (
        <div className="swipe-soft-warnings" role="status">
          {softWarnings.slice(0, 2).map((warning) => (
            <span key={warning.code} className="swipe-soft-warning">
              ⚠ {warning.label}：{warning.reason}
            </span>
          ))}
        </div>
      )}

      <details ref={detailsRef} className="swipe-advanced">
        <summary>
          高级设置：时长 {durationLabel}ms 与坐标表达式
        </summary>
        <div className="swipe-advanced-grid">
          <label className="swipe-field">
            <span>
              时长（ms）
              <span aria-hidden="true" className="swipe-field-required">
                *
              </span>
            </span>
            <input
              ref={durationInputRef}
              aria-invalid={Boolean(fieldErrors.duration)}
              aria-required="true"
              className={`swipe-field-input${
                fieldErrors.duration ? " is-invalid" : ""
              }`}
              inputMode="numeric"
              required
              type="text"
              value={String(draft.duration)}
              onChange={(event) => {
                setAnchorSwitchNotice(null);
                onDraftChange({ ...draft, duration: event.target.value });
              }}
            />
            {fieldErrors.duration && (
              <small className="swipe-field-error" role="alert">
                {fieldErrors.duration}
              </small>
            )}
          </label>
          <SwipeExpressionField
            error={fieldErrors.startHorizontal}
            inputRef={startHInputRef}
            label={`起点水平（${horizontalLabel}）`}
            value={draft.start[axisKeys.horizontalKey]}
            onChange={(value) => {
              setAnchorSwitchNotice(null);
              changePosition("start", "horizontal", value);
            }}
          />
          <SwipeExpressionField
            error={fieldErrors.startVertical}
            inputRef={startVInputRef}
            label={`起点垂直（${verticalLabel}）`}
            value={draft.start[axisKeys.verticalKey]}
            onChange={(value) => {
              setAnchorSwitchNotice(null);
              changePosition("start", "vertical", value);
            }}
          />
          <SwipeExpressionField
            error={fieldErrors.endHorizontal}
            inputRef={endHInputRef}
            label={`终点水平（${horizontalLabel}）`}
            value={draft.end[axisKeys.horizontalKey]}
            onChange={(value) => {
              setAnchorSwitchNotice(null);
              changePosition("end", "horizontal", value);
            }}
          />
          <SwipeExpressionField
            error={fieldErrors.endVertical}
            inputRef={endVInputRef}
            label={`终点垂直（${verticalLabel}）`}
            value={draft.end[axisKeys.verticalKey]}
            onChange={(value) => {
              setAnchorSwitchNotice(null);
              changePosition("end", "vertical", value);
            }}
          />
        </div>
      </details>
    </section>
  );
}

function SwipeExpressionField({
  label,
  value,
  error,
  inputRef,
  onChange,
}: {
  label: string;
  value: GkdCoordValue | undefined;
  error?: string;
  inputRef?: RefObject<HTMLInputElement | null>;
  onChange: (value: string) => void;
}) {
  return (
    <label className="swipe-field">
      <span>
        {label}
        <span aria-hidden="true" className="swipe-field-required">
          *
        </span>
      </span>
      <input
        ref={inputRef}
        aria-invalid={Boolean(error)}
        aria-required="true"
        className={`swipe-field-input${error ? " is-invalid" : ""}`}
        required
        spellCheck={false}
        type="text"
        value={value === undefined ? "" : String(value)}
        onChange={(event) => onChange(event.target.value)}
      />
      {error && (
        <small className="swipe-field-error" role="alert">
          {error}
        </small>
      )}
    </label>
  );
}
