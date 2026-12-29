/**
 * 规则和候选的类型定义。
 * RuleSettings：用户选择的规则参数（场景/活动/匹配时间等）。
 * SelectorCandidate：一条候选规则（含 strategyName → selector匹配 → 验证结果 → 评分 → 动作计划）。
 * AppRuleDraft：针对一个 App 的完整规则组，可 JSON5 序列化后导入 GKD。
 */

import type { NormalizedSnapshotNode, ParsedGkdSnapshot } from "./gkdSnapshot";

export type GkdCoordValue = string | number;

/** GKD Position 对象：横轴(left/right/x)与纵轴(top/bottom/y)各至少一项；严禁序列化 null 键。 */
export interface GkdPosition {
  left?: GkdCoordValue;
  top?: GkdCoordValue;
  right?: GkdCoordValue;
  bottom?: GkdCoordValue;
  x?: GkdCoordValue;
  y?: GkdCoordValue;
}

/** GKD SwipeArg 产物对象：duration 必填正整数；本工具生成时 start 与 end 均必填且无 null 键。 */
export interface GkdSwipeArg {
  start: GkdPosition;
  end?: GkdPosition;
  duration: number;
}

export type SwipeCoordinateAnchor = "screen" | "node" | "custom";
export type SwipeDirectionPreset = "up" | "down" | "left" | "right" | "custom";
export type ClickPositionAnchor = "node" | "screen" | "custom";

/** 编辑态滑动草稿：保存在 RuleSettings 中，切换回点击模式时不丢失，仅在 action==="swipe" 时参与装配。 */
export interface SwipeDraftConfig {
  anchor: SwipeCoordinateAnchor;
  direction: SwipeDirectionPreset;
  /** 起点/终点原始输入（支持标准比例表达式或用户手写表达式） */
  start: GkdPosition;
  end: GkdPosition;
  /** 正整数毫秒；编辑态允许暂存非法值以便字段旁报错而不清空 */
  duration: number | string;
}

/** 编辑态点击偏移草稿：保存在 RuleSettings 中，关闭偏移或切去滑动模式时不丢失。 */
export interface ClickPositionDraftConfig {
  enabled: boolean;
  anchor: ClickPositionAnchor;
  /** 偏移落点原始输入（支持标准比例表达式或用户手写表达式） */
  position: GkdPosition;
}

export interface RuleSettings {
  groupName: string;
  activityIds: string;
  matchTime: number | null;
  actionMaximum: number | null;
  actionCd: number | null;
  resetMatch: "app" | "activity" | "match" | "";
  action?: string;
  actionDelay?: number | null;
  forcedTime?: number | null;
  matchRoot?: boolean | null;
  swipeDraft?: SwipeDraftConfig;
  positionDraft?: ClickPositionDraftConfig;
}

/** prompt 里携带的场景信息：预设/自定义场景的名称和说明，帮助 AI 理解参数为什么这么选。 */
export interface PromptScenarioInfo {
  label: string;
  description?: string;
}

export type SelectorAttr =
  | "id"
  | "vid"
  | "text"
  | "desc"
  | "clickable"
  | "visibleToUser"
  | "width"
  | "height"
  | "text.length"
  | "depth"
  | "index"
  | "childCount";

export type SelectorOperator =
  | "eq"
  | "notEq"
  | "contains"
  | "startsWith"
  | "endsWith"
  | "notStartsWith"
  | "notEndsWith"
  | "matches"
  | "notMatches"
  | "lt"
  | "lte"
  | "gt"
  | "gte"
  | "orEq";

export interface SelectorCondition {
  attr: SelectorAttr;
  op: SelectorOperator;
  // orEq 时 value 是字符串数组，序列化为 [text="否" || text="暂不"]。
  value: string | number | boolean | string[];
}

export interface SimpleSelector {
  typeName?: string;
  at?: boolean;
  conditions: SelectorCondition[];
}

export type SelectorPlan =
  | {
      kind: "simple";
      selector: SimpleSelector;
    }
  | {
      kind: "parentChild";
      parent: SimpleSelector;
      child: SimpleSelector;
      clickTarget: "parent" | "child";
    }
  | {
      kind: "sibling";
      target: SimpleSelector;
      neighbor: SimpleSelector;
      relation: "next" | "previous";
      // 教程 §5.3.2.3：数字 = 固定距离（+1 / +2）；
      // 数字数组 = 元组表达式（+(1,2) 同时命中多个距离）；
      // "n" = 多项式简写（+n 等价 +(1n+0)，表示任意正距离）。
      distance: number | number[] | "n";
    }
  | {
      kind: "contextSibling";
      context: SimpleSelector;
      target: SimpleSelector;
      relation: "next" | "previous";
      // 同 sibling.distance。
      distance: number | number[] | "n";
    }
  | {
      kind: "matchesChain";
      context: SimpleSelector;
      target: SimpleSelector;
    }
  | {
      kind: "ancestorDescendant";
      ancestor: SimpleSelector;
      descendant: SimpleSelector;
    };

export interface RuleDraft {
  key: number;
  name?: string;
  preKeys?: number[];
  activityIds?: string | string[];
  excludeActivityIds?: string | string[];
  matches: string[];
  /** 官方规则可选分支：任一命中即满足该分支，但与 matches 同时存在时仍点击 matches 末项。 */
  anyMatches?: string[];
  /** 任一命中即否决本规则。 */
  excludeMatches?: string[];
  /** 全部命中才否决本规则。 */
  excludeAllMatches?: string[];
  enable?: boolean;
  versionCodes?: number[];
  excludeVersionCodes?: number[];
  versionNames?: string[];
  excludeVersionNames?: string[];
  versionCode?: unknown;
  versionName?: unknown;
  fastQuery?: boolean;
  action?: string;
  actionDelay?: number;
  matchTime?: number;
  actionMaximum?: number;
  actionCd?: number;
  forcedTime?: number;
  matchRoot?: boolean;
  resetMatch?: "app" | "activity" | "match";
  swipeArg?: GkdSwipeArg;
  position?: GkdPosition;
}

export interface RuleActionPlan {
  activityIds?: string | string[];
  action?: string;
  actionDelay?: number;
  matchTime?: number;
  actionMaximum?: number;
  actionCd?: number;
  forcedTime?: number;
  matchRoot?: boolean;
  resetMatch?: "app" | "activity" | "match";
  swipeArg?: GkdSwipeArg;
  position?: GkdPosition;
  rankAdjustment: number;
  riskNotes: string[];
  debugAdvice: string[];
}

export interface RuleGenerationPlan {
  selectorCandidates: SelectorCandidate[];
  preferredSelector: SelectorCandidate | null;
  actionPlan: RuleActionPlan | null;
  fallbackPlan: SelectorCandidate[];
  riskNotes: string[];
  debugAdvice: string[];
}

export interface AppRuleDraft {
  id: string;
  name: string;
  groups: Array<{
    key: number;
    name: string;
    desc?: string;
    fastQuery?: boolean;
    enable?: boolean;
    activityIds?: string | string[];
    excludeActivityIds?: string | string[];
    versionCodes?: number[];
    excludeVersionCodes?: number[];
    versionNames?: string[];
    excludeVersionNames?: string[];
    versionCode?: unknown;
    versionName?: unknown;
    matchTime?: number;
    actionMaximum?: number;
    actionCd?: number;
    forcedTime?: number;
    matchRoot?: boolean;
    resetMatch?: "app" | "activity" | "match";
    action?: string;
    swipeArg?: GkdSwipeArg;
    position?: GkdPosition;
    rules: RuleDraft[];
  }>;
}

export interface SelectorValidation {
  hitCount: number;
  clickNodes: NormalizedSnapshotNode[];
  supportNodes: NormalizedSnapshotNode[];
  /**
   * 规则层静态验证状态。旧调用方构造的结果可省略此字段。
   * satisfied：规则条件完整满足；unsatisfied：条件明确不满足；
   * invalid：存在非法/不可解析或范围条件不满足；partial：结果无法完整验证。
   */
  status?: "satisfied" | "unsatisfied" | "invalid" | "partial";
  /** 可选诊断；不依赖 Node 端专属类型，以保证现有测试夹具和调用方兼容。 */
  diagnostics?: string[];
  /** 当前快照中使规则被排除的选择器；仅用于诊断，不算点击目标。 */
  excludedMatches?: string[];
  /**
   * AI 路径专用：本工具无法解析、无法预览的 matches 字符串。
   * 来自 AI 候选的 matches 列表解析失败时，原文进这里，前端不画框并显示警示。
   */
  unparsedMatches?: string[];
}

export interface RiskItem {
  label: string;
  value: number;
  reason: string;
}

export interface RiskBreakdown {
  finalScore: number;
  level: "low" | "medium" | "high";
  items: RiskItem[];
  positiveScore: number;
  cappedPositiveScore: number;
  penaltyScore: number;
}

export type MvpStrategyName =
  | "stableResourceSemantic"
  | "exactVid"
  | "exactId"
  | "exactDesc"
  | "typePlusExactAttr"
  | "exactTextWithContext"
  | "textSkipGuarded"
  | "clickParentDirectChildText"
  | "clickParentByChildIdVid"
  | "simpleSiblingCancelVsCTA"
  | "simpleContextRelation"
  | "ambiguousTargetNarrowing"
  | "structuralTargetFallback"
  | "adContainerSkipFallback"
  | "clickableAncestorFallback"
  | "visibleNodeFallback"
  | "negativeActionVariantUnion";

export interface SelectorCandidate {
  id: string;
  strategyName: MvpStrategyName;
  title: string;
  plan: SelectorPlan;
  rule: RuleDraft;
  actionPlan: RuleActionPlan;
  groupName: string;
  baseScore: number;
  /** 排序惩罚分：同框候选点击了用户并未选中的节点时压低排名，避免"点了图标却生成文字标签规则"。 */
  rankPenalty?: number;
  validation: SelectorValidation;
  risk: RiskBreakdown;
  riskNotes: string[];
  debugAdvice: string[];
  debugReasons: string[];
}

export interface GenerationContext {
  snapshot: ParsedGkdSnapshot;
  ruleSettings: RuleSettings;
  pickedNode: NormalizedSnapshotNode;
  ancestors: NormalizedSnapshotNode[];
  siblings: NormalizedSnapshotNode[];
  clickableAncestor: NormalizedSnapshotNode | null;
  nearbyTextNodes: NormalizedSnapshotNode[];
}
