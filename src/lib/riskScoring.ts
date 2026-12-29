/**
 * 候选评分系统。
 * 基础分来自策略优先级，加上/减去命中数、活动匹配、坐标稳定性、文字风险、
 * 广告上下文检测、父节点风险、复杂度等维度 → 最终 finalScore + 风险等级。
 * 扣分规则数据来自 data/riskWords.ts。
 * @see actionPlan.ts 动作计划与评分并列
 */
import {
  DANGEROUS_CLICK_WORDS,
  GENERIC_ACTION_TEXT,
} from "../data/riskWords";
import { detectAdSdkForNode, matchAdSdkSkipSignal } from "../data/adSdkSignatures";
import { isDynamicActivityId, isDynamicCountdownText } from "./countdownText";
import { nodeArea } from "../types/gkdSnapshot";
import type { NormalizedSnapshotNode, ParsedGkdSnapshot } from "../types/gkdSnapshot";
import type {
  RiskBreakdown,
  RiskItem,
  RuleDraft,
  SelectorPlan,
  SelectorValidation,
  SimpleSelector,
} from "../types/ruleDraft";
import { evaluatePositionGuardrails } from "./clickPosition";
import type { PositionGuardrailReport } from "./clickPosition";
import { pickNodeAtPoint } from "./nodePicker";
import { detectSwipeAnchor } from "./swipeExpression";
import { evaluateSwipeGuardrails } from "./swipeGuardrails";

const SEMANTIC_RULE_SELECTOR_RE = /\b(?:text|desc|id|vid)\s*(?:=|!=|\*=|\^=|\$=|~=)/;

/** 评分入口：从基准分开始，累计各维度加减分 → RiskBreakdown。不改变候选结构，只产出打分。 */
export function scoreCandidate(input: {
  baseScore: number;
  snapshot: ParsedGkdSnapshot;
  plan: SelectorPlan;
  rule: RuleDraft;
  validation: SelectorValidation;
  allowNoActivityIds?: boolean;
}): RiskBreakdown {
  const { baseScore, snapshot, plan, rule, validation, allowNoActivityIds } =
    input;
  const items: RiskItem[] = [
    {
      label: "基础策略",
      value: baseScore,
      reason: "来自 selector 策略优先级",
    },
  ];

  if (validation.status && validation.status !== "satisfied") {
    items.push({
      label: "规则不可执行",
      value: -100,
      reason: "必需条件不满足、结果不完整或包含非法选择器",
    });
  }

  const target = validation.clickNodes[0] ?? null;
  const isClickPosition = rule.action !== "swipe" && Boolean(rule.position);
  const positionReport =
    isClickPosition && rule.position
      ? evaluatePositionGuardrails({
          position: rule.position,
          snapshot,
          anchorNode: target,
          rule,
        })
      : null;
  const evaluatedPointTargets = isClickPosition
    ? collectEvaluatedClickPointTargets(snapshot, positionReport, target)
    : [];

  addHitCountScore(items, validation.hitCount);
  addActivityScore(items, rule.activityIds, Boolean(allowNoActivityIds));
  addBoundsScore(items, snapshot, target, rule, plan);
  addClickableScore(items, target, rule.action, isClickPosition);
  addTextRiskScore(
    items,
    validation.clickNodes,
    plan,
    rule.action,
    isClickPosition,
    evaluatedPointTargets,
    target,
    snapshot,
  );
  addAnonymousAnchorScore(items, plan);
  addDynamicCountdownScore(items, plan);
  addAdSdkOverlayScore(
    items,
    validation.clickNodes,
    rule.action,
    isClickPosition,
    evaluatedPointTargets,
    target,
    snapshot,
  );
  addAdSdkSignatureScore(items, validation.clickNodes);
  addAdContextScore(
    items,
    snapshot,
    validation.clickNodes,
    rule.action,
    isClickPosition,
    evaluatedPointTargets,
    target,
  );
  addParentRiskScore(items, snapshot, plan, validation, isClickPosition);
  addComplexityScore(items, plan);
  addSwipeGuardrailScore(items, snapshot, rule, validation);
  addPositionGuardrailScore(items, positionReport);

  if (rule.action === "swipe") {
    for (let i = 0; i < items.length; i += 1) {
      if (items[i].reason.indexOf("点击目标") !== -1) {
        items[i].reason = items[i].reason.split("点击目标").join("触发节点");
      }
    }
  } else if (isClickPosition) {
    for (let i = 0; i < items.length; i += 1) {
      if (items[i].reason.indexOf("点击目标") !== -1) {
        items[i].reason = items[i].reason.split("点击目标").join("锚点节点");
      }
    }
  }

  const positiveScore = items
    .filter((item) => item.value > 0)
    .reduce((sum, item) => sum + item.value, 0);
  const penaltyScore = items
    .filter((item) => item.value < 0)
    .reduce((sum, item) => sum + item.value, 0);
  const cappedPositiveScore = Math.min(100, positiveScore);
  const finalScore = Math.max(
    0,
    Math.min(100, Math.round(cappedPositiveScore + penaltyScore)),
  );

  return {
    finalScore,
    level: finalScore >= 85 ? "low" : finalScore >= 70 ? "medium" : "high",
    items,
    positiveScore,
    cappedPositiveScore,
    penaltyScore,
  };
}

function addHitCountScore(items: RiskItem[], hitCount: number): void {
  if (hitCount === 1) {
    items.push({
      label: "唯一命中",
      value: 18,
      reason: "当前快照只命中一个点击目标",
    });
    return;
  }

  if (hitCount === 0) {
    items.push({
      label: "未命中",
      value: -50,
      reason: "生成 selector 在当前快照没有点击目标",
    });
    return;
  }

  items.push({
    label: "多命中",
    value: -12 * (hitCount - 1),
    reason: `当前快照命中 ${hitCount} 个点击目标`,
  });
}

function addActivityScore(
  items: RiskItem[],
  activityIds: string | string[] | undefined,
  allowNoActivityIds: boolean,
): void {
  const normalizedIds = (
    Array.isArray(activityIds) ? activityIds : activityIds ? [activityIds] : []
  )
    .map((id) => id.trim())
    .filter(Boolean);

  if (normalizedIds.length > 0) {
    if (normalizedIds.some((id) => isDynamicActivityId(id))) {
      items.push({
        label: "动态 activityIds",
        value: -15,
        reason: "activityIds 含运行期或 SDK 动态后缀，换实例或升级后易失配",
      });
    } else {
      items.push({
        label: "activityIds",
        value: 12,
        reason: "规则被限制在当前 Activity",
      });
    }
  } else if (allowNoActivityIds) {
    items.push({
      label: "短窗口替代",
      value: 4,
      reason: "未限制 Activity，但有短窗口/单次点击约束",
    });
  } else {
    items.push({
      label: "缺少 activityIds",
      value: -18,
      reason: "非明确开屏场景不建议裸 selector",
    });
  }
}

function addBoundsScore(
  items: RiskItem[],
  snapshot: ParsedGkdSnapshot,
  target: NormalizedSnapshotNode | null,
  rule: RuleDraft,
  plan: SelectorPlan,
): void {
  if (!target) return;
  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  const ratio = screenArea > 0 ? nodeArea(target.attr) / screenArea : 1;
  const isSwipe = rule.action === "swipe";
  const isClickPosition = !isSwipe && Boolean(rule.position);

  if (isSwipe) {
    if (ratio <= 0.03) {
      items.push({
        label: "小目标",
        value: 12,
        reason: "触发节点面积不超过屏幕 3%",
      });
      return;
    }
    if (ratio <= 0.08) {
      items.push({
        label: "目标尺寸",
        value: 6,
        reason: "触发节点面积不超过屏幕 8%",
      });
      return;
    }
    const anchor = rule.swipeArg ? detectSwipeAnchor(rule.swipeArg) : "screen";
    const hasSemantic = Boolean(
      target.attr.text || target.attr.desc || target.attr.id || target.attr.vid,
    );
    if (anchor === "node") {
      // 按节点滑动允许卡片/列表容器：仅在近乎整屏且无任何语义锚点时给轻警示。
      if (ratio > 0.9 && !hasSemantic) {
        items.push({
          label: "整屏无锚点容器",
          value: -10,
          reason: "按节点滑动的触发节点几乎覆盖整屏且无文字/资源锚点，可能是误选的背景容器。",
        });
      }
      return;
    }
    // 按屏幕滑动：仅在无具体 text/desc/id/vid 的泛化整屏容器时保留误触警示。
    if (!hasSemantic && ratio > 0.85) {
      items.push({
        label: "全屏目标",
        value: -60,
        reason: "触发节点几乎覆盖全屏且无文字/资源锚点，极可能是背景遮罩或广告容器",
      });
    } else if (!hasSemantic && ratio > 0.35) {
      items.push({
        label: "目标过大",
        value: -35,
        reason: "触发节点面积超过屏幕 35% 且无具体锚点，可能是泛化整屏容器",
      });
    }
    return;
  }

  if (isClickPosition) {
    if (ratio <= 0.03) {
      items.push({
        label: "小目标",
        value: 12,
        reason: "锚点节点面积不超过屏幕 3%",
      });
      return;
    }
    if (ratio <= 0.08) {
      items.push({
        label: "目标尺寸",
        value: 6,
        reason: "锚点节点面积不超过屏幕 8%",
      });
      return;
    }
    const hasNodeSemantic = Boolean(
      target.attr.text || target.attr.desc || target.attr.id || target.attr.vid,
    );
    const hasFeatureConstraint =
      hasNodeSemantic ||
      planHasSemanticFeature(plan) ||
      ruleSelectorsHaveSemanticFeature(rule);
    if (hasFeatureConstraint) {
      // 带有文本/ID/子特征约束的弹窗卡片容器免除面积扣分。
      return;
    }
    if (ratio > 0.85) {
      items.push({
        label: "裸全屏锚点",
        value: -60,
        reason:
          "锚点节点几乎覆盖全屏且缺少文字/ID/子特征约束，极易误触，请点「+ 加特征」或改选弹窗卡片",
      });
    } else if (ratio > 0.35) {
      items.push({
        label: "无特征大容器锚点",
        value: -35,
        reason:
          "锚点节点面积超过屏幕 35% 且缺少文字/ID/子特征约束，建议点「+ 加特征」或改选弹窗卡片",
      });
    } else if (ratio > 0.2) {
      items.push({
        label: "无特征容器偏大",
        value: -18,
        reason: "锚点节点面积超过屏幕 20% 且缺少文字/ID/子特征约束，建议补充特征约束",
      });
    }
    return;
  }

  if (ratio <= 0.03) {
    items.push({
      label: "小目标",
      value: 12,
      reason: "点击目标面积不超过屏幕 3%",
    });
    return;
  }

  if (ratio <= 0.08) {
    items.push({
      label: "目标尺寸",
      value: 6,
      reason: "点击目标面积不超过屏幕 8%",
    });
    return;
  }

  if (ratio > 0.85) {
    items.push({
      label: "全屏目标",
      value: -60,
      reason: "点击目标几乎覆盖全屏，极可能是背景遮罩或广告容器",
    });
    return;
  }

  if (ratio > 0.35) {
    items.push({
      label: "目标过大",
      value: -35,
      reason: "点击目标面积超过屏幕 35%",
    });
    return;
  }

  if (ratio > 0.2) {
    items.push({
      label: "目标偏大",
      value: -18,
      reason: "点击目标面积超过屏幕 20%",
    });
  }
}

function addClickableScore(
  items: RiskItem[],
  target: NormalizedSnapshotNode | null,
  action: string | undefined,
  isClickPosition: boolean,
): void {
  if (!target) return;
  // 滑动规则不依赖节点是否可点击：trigger node 无需 clickable，完全豁免点击降权。
  if (action === "swipe") return;

  if (isClickPosition) {
    const isCompatible =
      action === undefined ||
      action === "clickCenter" ||
      action === "longClickCenter";
    if (!isCompatible) {
      items.push({
        label: "动作与偏移坐标冲突",
        value: -50,
        reason: `action "${action}" 与 position 冲突，节点点击会静默忽略偏移坐标，请改用 clickCenter`,
      });
    }
    // 锚点节点无需 clickable=true，动作兼容时豁免不可点击降权。
    return;
  }

  if (target.attr.clickable) {
    items.push({
      label: "可点击目标",
      value: 8,
      reason: "最终点击节点本身 clickable=true",
    });
  } else if (action === "clickCenter" || action === "longClickCenter") {
    items.push({
      label: "不可点击目标",
      value: -8,
      reason: "最终点击节点不可点击，已使用 clickCenter 坐标点击",
    });
  } else {
    items.push({
      label: "不可点击且未坐标点击",
      value: -22,
      reason: "最终点击节点 clickable=false 且未使用 clickCenter，无障碍点击可能无效",
    });
  }
}

function addAnonymousAnchorScore(items: RiskItem[], plan: SelectorPlan): void {
  if (planHasSemanticFeature(plan)) return;
  items.push({
    label: "无语义锚点",
    value: -35,
    reason: "纯匿名结构选择器缺少文字或资源 ID 锚点，同页面极易误触",
  });
}

function addTextRiskScore(
  items: RiskItem[],
  clickNodes: NormalizedSnapshotNode[],
  plan: SelectorPlan,
  action: string | undefined,
  isClickPosition: boolean,
  evaluatedPointTargets: NormalizedSnapshotNode[],
  anchorNode: NormalizedSnapshotNode | null,
  snapshot: ParsedGkdSnapshot,
): void {
  if (clickNodes.length === 0) return;

  if (isClickPosition) {
    const hasDangerousPointHit = evaluatedPointTargets.some((node) => {
      const textDesc = [node.attr.text, node.attr.desc]
        .filter(Boolean)
        .join(" ")
        .toLowerCase();
      if (
        DANGEROUS_CLICK_WORDS.some((word) =>
          textDesc.includes(word.toLowerCase()),
        )
      ) {
        return true;
      }
      if (isLargeSelfAnchor(snapshot, node, anchorNode)) {
        return false;
      }
      const idVid = [node.attr.id, node.attr.vid]
        .filter(Boolean)
        .join(" ")
        .toLowerCase();
      return DANGEROUS_CLICK_WORDS.some((word) =>
        idVid.includes(word.toLowerCase()),
      );
    });
    if (hasDangerousPointHit) {
      items.push({
        label: "落点危险 CTA",
        value: -90,
        reason: "偏移落点命中的控件含下载、安装、打开等高危词",
      });
    }
  } else if (action !== "swipe") {
    // 滑动规则不会点进下载/详情，豁免危险 CTA 词的点击误触重罚。
    const hasDangerousHit = clickNodes.some((node) => {
      const nodeText = [
        node.attr.text,
        node.attr.desc,
        node.attr.id,
        node.attr.vid,
      ]
        .filter(Boolean)
        .join(" ")
        .toLowerCase();
      return DANGEROUS_CLICK_WORDS.some((word) =>
        nodeText.includes(word.toLowerCase()),
      );
    });

    if (hasDangerousHit) {
      items.push({
        label: "危险 CTA",
        value: -90,
        reason:
          clickNodes.length > 1
            ? "命中集合中包含下载、安装、打开等高危 CTA 节点"
            : "最终点击目标含下载、安装、打开等高危词",
      });
    }
  }

  const target = clickNodes[0];
  const text = target.attr.text ?? target.attr.desc ?? "";
  if (
    text &&
    GENERIC_ACTION_TEXT.includes(text) &&
    usesUnprotectedGenericText(plan, text)
  ) {
    items.push({
      label: "泛化短词",
      value: -20,
      reason: "短动作词缺少上下文 selector",
    });
  }
}

function addDynamicCountdownScore(items: RiskItem[], plan: SelectorPlan): void {
  if (!usesExactDynamicCountdownText(plan)) return;

  items.push({
    label: "动态倒计时",
    value: -45,
    reason: "selector 匹配了含具体秒数的跳过倒计时文本，跨秒数不稳定",
  });
}

function addAdSdkOverlayScore(
  items: RiskItem[],
  clickNodes: NormalizedSnapshotNode[],
  action: string | undefined,
  isClickPosition: boolean,
  evaluatedPointTargets: NormalizedSnapshotNode[],
  anchorNode: NormalizedSnapshotNode | null,
  snapshot: ParsedGkdSnapshot,
): void {
  // 滑动划走不会打开广告详情，豁免遮罩/热区的点击误触重罚。
  if (action === "swipe") return;
  if (isClickPosition) {
    const hasPointOverlay = evaluatedPointTargets.some(
      (node) =>
        !isLargeSelfAnchor(snapshot, node, anchorNode) &&
        isAdSdkOverlayTarget(node),
    );
    if (hasPointOverlay) {
      items.push({
        label: "落点广告遮罩热区",
        value: -90,
        reason: "偏移落点命中广告 SDK 遮罩/热区，可能打开广告详情",
      });
    }
    return;
  }
  if (!clickNodes.some((node) => isAdSdkOverlayTarget(node))) return;

  items.push({
    label: "广告遮罩热区",
    value: -90,
    reason: "最终点击目标像广告 SDK 遮罩/热区，可能打开广告详情",
  });
}

function addAdSdkSignatureScore(
  items: RiskItem[],
  clickNodes: NormalizedSnapshotNode[],
): void {
  const target = clickNodes[0] ?? null;
  if (!target) return;
  // 广告遮罩/热区不是跳过按钮，交给 addAdSdkOverlayScore 扣分，不在这里加分。
  if (clickNodes.some((node) => isAdSdkOverlayTarget(node))) return;
  const match = matchAdSdkSkipSignal(target);
  if (!match) return;
  items.push({
    label: `${match.sdk.label}跳过控件`,
    value: 12,
    reason: `命中 ${match.sdk.label} SDK 的跳过控件特征 ${match.signal}`,
  });
}

function addAdContextScore(
  items: RiskItem[],
  snapshot: ParsedGkdSnapshot,
  clickNodes: NormalizedSnapshotNode[],
  action: string | undefined,
  isClickPosition: boolean,
  evaluatedPointTargets: NormalizedSnapshotNode[],
  anchorNode: NormalizedSnapshotNode | null,
): void {
  const target = clickNodes[0] ?? null;
  if (!target) return;

  if (isClickPosition) {
    const hasPointHotArea = evaluatedPointTargets.some(
      (node) =>
        !isLargeSelfAnchor(snapshot, node, anchorNode) &&
        isLargeAdHotArea(snapshot, node),
    );
    if (hasPointHotArea) {
      items.push({
        label: "落点广告热区",
        value: -90,
        reason: "偏移落点命中广告热区或整屏广告容器",
      });
      return;
    }
  } else if (
    action !== "swipe" &&
    clickNodes.some((node) => isLargeAdHotArea(snapshot, node))
  ) {
    // 滑动规则豁免大广告热区 -90 重罚（划走不等于点进广告）。
    items.push({
      label: "广告热区",
      value: -90,
      reason:
        clickNodes.length > 1
          ? "命中集合中包含广告热区或整屏广告容器"
          : "最终点击目标像广告热区或整屏广告容器",
    });
    return;
  }

  if (hasAdAncestor(snapshot, target) && isSkipOrCloseNode(target)) {
    items.push({
      label: "广告容器上下文",
      value: 8,
      reason: "目标位于广告容器内，且具有跳过/关闭语义",
    });
  }
}

function addParentRiskScore(
  items: RiskItem[],
  snapshot: ParsedGkdSnapshot,
  plan: SelectorPlan,
  validation: SelectorValidation,
  isClickPosition: boolean,
): void {
  if (isClickPosition) return;
  if (plan.kind !== "parentChild" || plan.clickTarget !== "parent") return;

  const parent = validation.clickNodes[0];
  const child = validation.supportNodes[0];
  if (!parent || !child) return;

  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  const parentRatio = screenArea > 0 ? nodeArea(parent.attr) / screenArea : 1;
  const childArea = Math.max(1, nodeArea(child.attr));
  const areaRatio = nodeArea(parent.attr) / childArea;

  if (parentRatio > 0.35 || (areaRatio > 6 && parentRatio > 0.2)) {
    items.push({
      label: "父节点过大",
      value: -20,
      reason: "@ 抬升后的父节点点击区域偏大",
    });
  }
}

function addComplexityScore(items: RiskItem[], plan: SelectorPlan): void {
  if (plan.kind === "simple") return;

  const value = plan.kind === "matchesChain" ? 6 : -4;
  items.push({
    label: "结构复杂度",
    value,
    reason:
      plan.kind === "matchesChain"
        ? "上下文链降低泛化短词风险"
        : "使用了一跳结构关系，需要验证",
  });
}

function addSwipeGuardrailScore(
  items: RiskItem[],
  snapshot: ParsedGkdSnapshot,
  rule: RuleDraft,
  validation: SelectorValidation,
): void {
  if (rule.action !== "swipe" || !rule.swipeArg) return;
  const report = evaluateSwipeGuardrails({
    swipeArg: rule.swipeArg,
    snapshot,
    triggerNode: validation.clickNodes[0] ?? null,
    rule,
  });
  for (let i = 0; i < report.hardErrors.length; i += 1) {
    items.push({
      label: "滑动轨迹错误",
      value: -50,
      reason: report.hardErrors[i],
    });
  }
  for (let i = 0; i < report.softWarnings.length; i += 1) {
    const warning = report.softWarnings[i];
    items.push({
      label: warning.label,
      value: warning.penalty,
      reason: warning.reason,
    });
  }
}

function addPositionGuardrailScore(
  items: RiskItem[],
  positionReport: PositionGuardrailReport | null,
): void {
  if (!positionReport) return;
  for (let i = 0; i < positionReport.hardErrors.length; i += 1) {
    items.push({
      label: "偏移坐标错误",
      value: -50,
      reason: positionReport.hardErrors[i],
    });
  }
  for (let i = 0; i < positionReport.softWarnings.length; i += 1) {
    const warning = positionReport.softWarnings[i];
    items.push({
      label: warning.label,
      value: warning.penalty,
      reason: warning.reason,
    });
  }
}

function collectEvaluatedClickPointTargets(
  snapshot: ParsedGkdSnapshot,
  positionReport: PositionGuardrailReport | null,
  anchorNode: NormalizedSnapshotNode | null,
): NormalizedSnapshotNode[] {
  if (
    !positionReport ||
    !positionReport.evaluation ||
    !positionReport.evaluation.inBounds
  ) {
    return [];
  }
  const targetPoint = {
    x: Math.round(positionReport.evaluation.x),
    y: Math.round(positionReport.evaluation.y),
  };
  const pick = pickNodeAtPoint(snapshot, targetPoint);
  if (!pick) return [];
  const targets: NormalizedSnapshotNode[] = [pick.pickedNode];
  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  if (
    pick.clickableAncestor &&
    pick.clickableAncestor.id !== pick.pickedNode.id &&
    (!anchorNode || pick.clickableAncestor.id !== anchorNode.id) &&
    screenArea > 0 &&
    nodeArea(pick.clickableAncestor.attr) / screenArea <= 0.25
  ) {
    targets.push(pick.clickableAncestor);
  }
  return targets;
}

function isLargeSelfAnchor(
  snapshot: ParsedGkdSnapshot,
  node: NormalizedSnapshotNode,
  anchorNode: NormalizedSnapshotNode | null,
): boolean {
  if (!anchorNode || node.id !== anchorNode.id) return false;
  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  return screenArea > 0 && nodeArea(node.attr) / screenArea > 0.35;
}

function planHasSemanticFeature(plan: SelectorPlan): boolean {
  return getPlanSelectors(plan).some((selector) =>
    selector.conditions.some(
      (condition) =>
        condition.attr === "id" ||
        condition.attr === "vid" ||
        condition.attr === "text" ||
        condition.attr === "desc",
    ),
  );
}

function ruleSelectorsHaveSemanticFeature(rule: RuleDraft): boolean {
  const selectors: string[] = [];
  if (Array.isArray(rule.matches)) {
    for (let i = 0; i < rule.matches.length; i += 1) selectors.push(rule.matches[i]);
  }
  if (Array.isArray(rule.anyMatches)) {
    for (let i = 0; i < rule.anyMatches.length; i += 1) selectors.push(rule.anyMatches[i]);
  }
  return selectors.some((sel) => SEMANTIC_RULE_SELECTOR_RE.test(sel));
}

function hasContext(plan: SelectorPlan): boolean {
  return (
    plan.kind === "matchesChain" ||
    plan.kind === "contextSibling" ||
    plan.kind === "sibling"
  );
}

function usesUnprotectedGenericText(plan: SelectorPlan, text: string): boolean {
  if (hasContext(plan)) return false;
  if (hasGuardedTextSelector(plan)) return false;

  switch (plan.kind) {
    case "simple":
      return selectorUsesGenericText(plan.selector, text);
    case "parentChild":
      return (
        selectorUsesGenericText(plan.child, text) ||
        selectorUsesGenericText(plan.parent, text)
      );
    case "sibling":
    case "contextSibling":
    case "matchesChain":
      return false;
    case "ancestorDescendant":
      return (
        selectorUsesGenericText(plan.descendant, text) ||
        selectorUsesGenericText(plan.ancestor, text)
      );
  }
}

function hasGuardedTextSelector(plan: SelectorPlan): boolean {
  const selectors = getPlanSelectors(plan);
  return selectors.some((selector) => {
    const hasText = selector.conditions.some((condition) => {
      return condition.attr === "text" || condition.attr === "desc";
    });
    if (!hasText) return false;

    const guardAttrs = new Set(selector.conditions.map((condition) => condition.attr));
    return (
      (guardAttrs.has("text.length") && guardAttrs.has("visibleToUser")) ||
      (hasStableResourceAnchor(selector) && guardAttrs.has("visibleToUser"))
    );
  });
}

function hasStableResourceAnchor(selector: SimpleSelector): boolean {
  return selector.conditions.some((condition) => {
    return (
      (condition.attr === "id" || condition.attr === "vid") &&
      condition.op === "eq"
    );
  });
}

function selectorUsesGenericText(
  selector: SimpleSelector,
  text: string,
): boolean {
  return selector.conditions.some((condition) => {
    if (condition.attr !== "text" && condition.attr !== "desc") return false;
    const value = String(condition.value);
    return value === text || text.includes(value) || value.includes(text);
  });
}

function usesExactDynamicCountdownText(plan: SelectorPlan): boolean {
  return getPlanSelectors(plan).some((selector) =>
    selector.conditions.some((condition) => {
      if (condition.attr !== "text" && condition.attr !== "desc") return false;
      const value = String(condition.value).trim();
      if (!value) return false;
      if (condition.op === "eq") {
        return isDynamicCountdownText(value);
      }
      if (
        condition.op === "startsWith" ||
        condition.op === "contains" ||
        condition.op === "endsWith"
      ) {
        return isCountdownDigitLiteral(value);
      }
      return false;
    }),
  );
}

function isCountdownDigitLiteral(value: string): boolean {
  if (isDynamicCountdownText(value)) return true;
  if (/^(?:跳过|skip)[\s|｜·•:：\-/()（）]*\d+/i.test(value)) return true;
  if (/\d+[\s|｜·•:：\-/()（）]*(?:s|秒)?[\s|｜·•:：\-/()（）]*后?[\s|｜·•:：\-/()（）]*(?:跳过|skip)/i.test(value)) {
    return true;
  }
  if (/^\(?（?\d+\s*(?:s|秒)[)）]?$/i.test(value)) return true;
  return false;
}

function hasAdAncestor(
  snapshot: ParsedGkdSnapshot,
  node: NormalizedSnapshotNode,
): boolean {
  let pid = node.pid;
  while (pid >= 0) {
    const parent = snapshot.nodeById.get(pid);
    if (!parent) return false;
    if (isAdLikeNode(parent)) return true;
    pid = parent.pid;
  }
  return false;
}

function isLargeAdHotArea(
  snapshot: ParsedGkdSnapshot,
  node: NormalizedSnapshotNode,
): boolean {
  const screenArea = snapshot.screenWidth * snapshot.screenHeight;
  const ratio = screenArea > 0 ? nodeArea(node.attr) / screenArea : 1;
  return ratio > 0.2 && isAdLikeNode(node);
}

function isAdSdkOverlayTarget(node: NormalizedSnapshotNode): boolean {
  const value = [node.attr.id, node.attr.vid, node.attr.desc, node.attr.text]
    .filter(Boolean)
    .join(" ")
    .toLowerCase();
  const hasSkipOrClose =
    value.includes("skip") ||
    value.includes("跳过") ||
    value.includes("close") ||
    value.includes("关闭");
  const hasOverlaySignal =
    value.includes("shade") ||
    value.includes("mask") ||
    value.includes("hotarea") ||
    value.includes("hot_area") ||
    value.includes("click_area") ||
    value.includes("clickarea") ||
    value.includes("click_group") ||
    value.includes("ad_click") ||
    value.includes("splash_click");

  return hasOverlaySignal && (hasSkipOrClose || isAdLikeValue(value) || value.includes("click_group"));
}

function isAdLikeValue(value: string): boolean {
  return (
    value.includes("advert") ||
    value.includes("splash") ||
    value.includes("interstitial") ||
    value.includes("nativead") ||
    value.includes("ad_") ||
    value.includes("_ad")
  );
}

function isAdLikeNode(node: NormalizedSnapshotNode): boolean {
  if (detectAdSdkForNode(node) !== null) return true;
  const value = `${node.attr.id ?? ""} ${node.attr.vid ?? ""} ${node.attr.name}`.toLowerCase();
  return (
    value.includes("advert") ||
    value.includes("splash") ||
    value.includes("interstitial") ||
    value.includes("nativead") ||
    value.includes("ptgadvertlayout") ||
    value.includes("hotarea") ||
    /\bad\b/.test(value)
  );
}

function isSkipOrCloseNode(node: NormalizedSnapshotNode): boolean {
  const value = [node.attr.text, node.attr.desc, node.attr.id, node.attr.vid]
    .filter(Boolean)
    .join(" ")
    .toLowerCase();
  return (
    value.includes("跳过") ||
    value.includes("关闭") ||
    value.includes("skip") ||
    value.includes("close") ||
    value.includes("cancel")
  );
}

function getPlanSelectors(plan: SelectorPlan): SimpleSelector[] {
  switch (plan.kind) {
    case "simple":
      return [plan.selector];
    case "parentChild":
      return [plan.parent, plan.child];
    case "sibling":
      return [plan.target, plan.neighbor];
    case "contextSibling":
      return [plan.context, plan.target];
    case "matchesChain":
      return [plan.context, plan.target];
    case "ancestorDescendant":
      return [plan.ancestor, plan.descendant];
  }
}
