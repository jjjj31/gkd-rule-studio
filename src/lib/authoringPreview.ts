import type { ParsedGkdSnapshot } from "../types/gkdSnapshot";
import type { AppRuleDraft, SelectorValidation } from "../types/ruleDraft";
import { RULE_ACTION_NAMES } from "../data/ruleSettings";
import { formatPositionSummary } from "./clickPosition";
import { formatSwipeSummary } from "./swipeGuardrails";

type PreviewGroup = AppRuleDraft["groups"][number];
type PreviewRule = PreviewGroup["rules"][number];

interface RuleEntry {
  group: PreviewGroup;
  rule: PreviewRule;
}

function isSwipeEntry(entry: RuleEntry): boolean {
  const effective = { ...entry.group, ...entry.rule };
  return effective.action === "swipe" || Boolean(effective.swipeArg);
}

function isPositionEntry(entry: RuleEntry): boolean {
  if (isSwipeEntry(entry)) return false;
  return Boolean(entry.rule.position ?? entry.group.position);
}

export function describeRulePreview(
  app: AppRuleDraft,
  snapshot: ParsedGkdSnapshot,
  validation: SelectorValidation,
) {
  const unknowns = new Set<string>();
  const ruleEntries: RuleEntry[] = app.groups.flatMap((group) =>
    group.rules.map((rule) => ({ group, rule })),
  );
  const hasRules = ruleEntries.length > 0;
  const anySwipe = hasRules && ruleEntries.some(isSwipeEntry);
  const allSwipe = hasRules && ruleEntries.every(isSwipeEntry);
  const primarySwipe = hasRules && isSwipeEntry(ruleEntries[0]);
  const swipeMode = allSwipe || primarySwipe;
  const anyPosition = hasRules && ruleEntries.some(isPositionEntry);
  const allPosition = hasRules && ruleEntries.every(isPositionEntry);
  const primaryPosition = hasRules && isPositionEntry(ruleEntries[0]);
  const positionMode = !swipeMode && (allPosition || primaryPosition);

  let hasLegacyGroupPosition = false;
  const summaries = app.groups.flatMap((group) => group.rules.map((rule) => {
    const effective = { ...group, ...rule };
    const isSwipe = effective.action === "swipe" || Boolean(effective.swipeArg);
    const hasRulePosition =
      !isSwipe && rule.position !== undefined && rule.position !== null;
    const hasLegacyGroupOnlyPosition =
      !isSwipe &&
      !hasRulePosition &&
      group.position !== undefined &&
      group.position !== null;
    if (hasLegacyGroupOnlyPosition) {
      hasLegacyGroupPosition = true;
    }
    const actionText = isSwipe
      ? effective.swipeArg
        ? `滑动（${formatSwipeSummary(effective.swipeArg, snapshot, validation.clickNodes[0])}）`
        : "滑动"
      : hasRulePosition
        ? `偏移点击（${formatPositionSummary(rule.position!, snapshot, validation.clickNodes[0])}）`
        : hasLegacyGroupOnlyPosition
          ? `偏移点击（${formatPositionSummary(group.position!, snapshot, validation.clickNodes[0])}；组级遗留，GKD 已忽略，请迁移）`
          : RULE_ACTION_NAMES[effective.action ?? "click"] ?? `动作：${effective.action}`;
    const parts = [actionText];
    const activities = typeof effective.activityIds === "string"
      ? [effective.activityIds] : effective.activityIds ?? [];
    parts.push(activities.length ? `页面：${activities.join("、")}` : "应用内所有页面");
    const excludedActivities = typeof effective.excludeActivityIds === "string"
      ? [effective.excludeActivityIds] : effective.excludeActivityIds ?? [];
    if (excludedActivities.length) parts.push(`排除页面：${excludedActivities.join("、")}`);
    if (effective.matchTime !== undefined) {
      const reset = effective.resetMatch ?? "activity";
      const origin = reset === "app" ? "重新进入应用" : reset === "match"
        ? "从不匹配切到匹配" : "Activity 刷新";
      parts.push(`${origin}后 ${effective.matchTime / 1000} 秒内`);
      unknowns.add("匹配时间窗口是否仍有效，需要设备运行状态确认。");
    }
    if (effective.actionMaximum !== undefined) {
      parts.push(`最多 ${effective.actionMaximum} 次`);
      unknowns.add("剩余执行次数需要设备运行状态确认。");
    }
    if (effective.actionCd !== undefined) {
      parts.push(`间隔至少 ${effective.actionCd / 1000} 秒`);
      unknowns.add("当前冷却状态需要设备运行状态确认。");
    }
    if (effective.actionDelay !== undefined) parts.push(`延迟 ${effective.actionDelay / 1000} 秒`);
    if (effective.preKeys?.length) unknowns.add("前置步骤是否执行，需要设备日志或实际测试确认。");
    if (!effective.matchRoot) unknowns.add("当前按快照全树验证；设备的事件节点查询范围尚未确认。");
    return parts.join("；");
  }));

  if (anySwipe) {
    unknowns.add("滑动惯性、边缘手势拦截与切页效果需真机测试确认。");
  }
  if (anyPosition) {
    unknowns.add("建议开启 GKD「轨迹提示」，真机核对点击红点是否落在关闭按钮上。");
  }
  if (hasLegacyGroupPosition) {
    unknowns.add(
      "检测到规则组级遗留 position，GKD v1.13.2 会静默忽略，请迁移至规则级 rules[].position。",
    );
  }

  const stamp = typeof snapshot.id === "number" && snapshot.id > 1e11
    ? new Date(snapshot.id).toLocaleString("zh-CN") : `#${snapshot.id}（采集时间未知）`;
  return {
    snapshotLabel: `快照 ${stamp} · ${snapshot.activityId ?? "Activity 未知"}`,
    status: validation.status === "invalid" || validation.unparsedMatches?.length
      ? "规则解析或身份检查失败，未完整验证"
      : validation.status === "partial" ? "当前快照未完整验证"
      : validation.status === "unsatisfied" ? "当前快照不满足规则条件"
      : swipeMode
        ? `当前快照命中 ${validation.hitCount} 个触发节点`
        : positionMode
          ? `当前快照命中 ${validation.hitCount} 个锚点节点`
          : `当前快照命中 ${validation.hitCount} 个点击目标`,
    diagnostics: validation.diagnostics ?? [],
    targetLabel: validation.clickNodes.length
      ? `${swipeMode ? "触发节点" : positionMode ? "锚点节点" : "当前目标"}：${[...new Set(validation.clickNodes.slice(0, 3).map((node) =>
        node.attr.text || node.attr.desc || node.attr.vid || node.attr.id || `节点 #${node.id}`,
      ))].join("、")}${validation.clickNodes.length > 3 ? "等" : ""}`
      : swipeMode
        ? "当前没有已确认的触发节点"
        : positionMode
          ? "当前没有已确认的锚点节点"
          : "当前没有已确认的点击目标",
    summaries,
    unknowns: [...unknowns],
  };
}
