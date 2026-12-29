/** 候选卡片的"小白话"引导标签：给排序和打分结果加一行可读建议（推荐/安全/谨慎/危险）。 */
import type { SelectorCandidate } from "../types/ruleDraft";
import { formatPositionSummary } from "./clickPosition";

export type CandidateGuidanceTone = "recommend" | "safe" | "caution" | "danger";

export interface CandidateGuidance {
  tone: CandidateGuidanceTone;
  label: string;
  reason: string;
}

export function getCandidateGuidance(
  candidate: SelectorCandidate,
  index: number,
): CandidateGuidance {
  const selectorText = candidate.rule.matches.join(" && ").toLowerCase();
  const isClickPosition =
    candidate.rule.action !== "swipe" && Boolean(candidate.rule.position);

  if (isClickPosition && candidate.rule.position) {
    const positionSummary = formatPositionSummary(candidate.rule.position);
    if (
      index === 0 &&
      candidate.validation.hitCount === 1 &&
      candidate.risk.level === "low"
    ) {
      return {
        tone: "recommend",
        label: "建议选这个",
        reason: `锚点节点唯一命中且风险低，执行偏移点击（${positionSummary}）；建议开启 GKD「轨迹提示」核对真机点击红点。`,
      };
    }

    if (candidate.validation.hitCount !== 1) {
      return {
        tone: "caution",
        label: "需要复核",
        reason: `当前命中 ${candidate.validation.hitCount} 个锚点节点，可能偏离目标位置。`,
      };
    }

    if (candidate.risk.level === "high") {
      const hasBareAnchor = candidate.risk.items.some(
        (item) =>
          item.label === "裸全屏锚点" ||
          item.label === "无特征大容器锚点" ||
          item.label === "裸大容器锚点",
      );
      if (hasBareAnchor) {
        return {
          tone: "danger",
          label: "不建议",
          reason: "锚点节点缺少特征约束，请点「+ 加特征」或换选弹窗卡片后再测试。",
        };
      }
      const hasPointDanger = candidate.risk.items.some(
        (item) =>
          item.label.includes("落点") || item.label === "偏移坐标错误",
      );
      if (hasPointDanger) {
        return {
          tone: "danger",
          label: "不建议",
          reason: "偏移落点存在越界或命中危险控件风险，请微调落点并开启 GKD「轨迹提示」核对红点。",
        };
      }
      return {
        tone: "danger",
        label: "不建议",
        reason: "偏移规则风险较高，请核对锚点节点与落点，并开启 GKD「轨迹提示」确认点击红点。",
      };
    }

    return {
      tone: "safe",
      label: "备选",
      reason: `偏移点击（${positionSummary}）备选锚点节点；测试时建议开启 GKD「轨迹提示」核对红点。`,
    };
  }

  if (isAdOverlaySelector(selectorText)) {
    return {
      tone: "danger",
      label: "不要优先选",
      reason: "像遮罩或广告热区，可能会打开广告。",
    };
  }

  if (targetsCountdownText(candidate, selectorText)) {
    return {
      tone: "caution",
      label: "先看父节点",
      reason: "这是倒计时文字层，真正可点通常在外层父节点。",
    };
  }

  if (isClickableParentStrategy(candidate.strategyName)) {
    return {
      tone: "safe",
      label: "可选",
      reason: "用文字或子控件定位，并点击外层可点区域。",
    };
  }

  if (
    index === 0 &&
    candidate.validation.hitCount === 1 &&
    candidate.risk.level === "low"
  ) {
    return {
      tone: "recommend",
      label: "建议选这个",
      reason: "小白用户直接选这项；它唯一命中且风险最低。",
    };
  }

  if (candidate.validation.hitCount !== 1) {
    return {
      tone: "caution",
      label: "需要复核",
      reason: `当前命中 ${candidate.validation.hitCount} 个，可能点到相似控件。`,
    };
  }

  if (candidate.risk.level === "high") {
    return {
      tone: "danger",
      label: "不建议",
      reason: "风险分较高，除非推荐项失败再测试。",
    };
  }

  return {
    tone: "safe",
    label: "备选",
    reason: "可作为推荐项失败后的测试候选。",
  };
}

function isAdOverlaySelector(selectorText: string): boolean {
  return [
    "shade",
    "mask",
    "hotarea",
    "hot_area",
    "click_area",
    "clickarea",
    "click_group",
    "ad_click",
    "splash_click",
  ].some((word) => selectorText.includes(word));
}

function targetsCountdownText(
  candidate: SelectorCandidate,
  selectorText: string,
): boolean {
  if (
    candidate.strategyName === "clickParentDirectChildText" ||
    candidate.strategyName === "clickParentByChildIdVid" ||
    candidate.strategyName === "adContainerSkipFallback"
  ) {
    return false;
  }

  return (
    selectorText.includes("text^=\"跳过\"") ||
    selectorText.includes("text=\"跳过") ||
    selectorText.includes("text^=\"skip\"") ||
    selectorText.includes("text=\"skip")
  );
}

function isClickableParentStrategy(
  strategyName: SelectorCandidate["strategyName"],
): boolean {
  return (
    strategyName === "clickParentDirectChildText" ||
    strategyName === "clickParentByChildIdVid"
  );
}
