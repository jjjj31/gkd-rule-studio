import { describe, expect, it } from "vitest";
import { getCandidateGuidance } from "./candidateGuidance";
import type { GkdPosition, RiskItem, SelectorCandidate } from "../types/ruleDraft";

describe("candidate guidance", () => {
  it("marks the top low-risk unique skip parent as the default choice", () => {
    const guidance = getCandidateGuidance(
      candidate({
        strategyName: "stableResourceSemantic",
        match: '[vid="tobid_interstitial_skip_ll"][visibleToUser=true]',
      }),
      0,
    );

    expect(guidance.tone).toBe("recommend");
    expect(guidance.label).toBe("建议选这个");
    expect(guidance.reason).toContain("小白用户");
  });

  it("warns users away from ad overlays and click hot areas", () => {
    const guidance = getCandidateGuidance(
      candidate({
        strategyName: "exactVid",
        match: '[vid="tobid_interstitial_skip_shade"][visibleToUser=true]',
      }),
      1,
    );

    expect(guidance.tone).toBe("danger");
    expect(guidance.label).toBe("不要优先选");
    expect(guidance.reason).toContain("遮罩或广告热区");
  });

  it("warns when the selector targets countdown text instead of the clickable parent", () => {
    const guidance = getCandidateGuidance(
      candidate({
        strategyName: "textSkipGuarded",
        match: 'TextView[text^="跳过"][text.length<10][width<=500][height<=300][visibleToUser=true]',
      }),
      2,
    );

    expect(guidance.tone).toBe("caution");
    expect(guidance.label).toBe("先看父节点");
    expect(guidance.reason).toContain("倒计时文字");
  });

  it("describes low-risk click-position candidates with 锚点节点, 偏移点击 summary, and 轨迹提示 guidance", () => {
    const guidance = getCandidateGuidance(
      candidate({
        strategyName: "ambiguousTargetNarrowing",
        match: '@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]',
        action: "clickCenter",
        position: { right: "-width * 0.0557", top: "-height * 0.0569" },
      }),
      0,
    );

    expect(guidance.tone).toBe("recommend");
    expect(guidance.label).toBe("建议选这个");
    expect(guidance.reason).toContain("锚点节点");
    expect(guidance.reason).toContain("偏移点击（按节点 · 右外 5.6%, 上外 5.7%）");
    expect(guidance.reason).toContain("轨迹提示");
  });

  it("guides users to add features or switch to a modal card for high-risk bare fullscreen click-position anchors", () => {
    const guidance = getCandidateGuidance(
      candidate({
        strategyName: "visibleNodeFallback",
        match: "ViewGroup[visibleToUser=true]",
        action: "clickCenter",
        position: { right: "width * 0.088", top: "width * 0.5593" },
        riskLevel: "high",
        finalScore: 0,
        riskItems: [
          {
            label: "裸全屏锚点",
            value: -60,
            reason: "锚点节点几乎覆盖全屏且缺少文字/ID/子特征约束，请点「+ 加特征」或改选弹窗卡片",
          },
        ],
      }),
      0,
    );

    expect(guidance.tone).toBe("danger");
    expect(guidance.label).toBe("不建议");
    expect(guidance.reason).toContain("+ 加特征");
    expect(guidance.reason).toContain("弹窗卡片");
  });
});

function candidate(input: {
  strategyName: SelectorCandidate["strategyName"];
  match: string;
  hitCount?: number;
  riskLevel?: SelectorCandidate["risk"]["level"];
  finalScore?: number;
  action?: string;
  position?: GkdPosition;
  riskItems?: RiskItem[];
}): SelectorCandidate {
  return {
    id: `${input.strategyName}-${input.match}`,
    strategyName: input.strategyName,
    title: input.strategyName,
    plan: {
      kind: "simple",
      selector: { conditions: [] },
    },
    rule: {
      key: 0,
      matches: [input.match],
      ...(input.action ? { action: input.action } : {}),
      ...(input.position ? { position: input.position } : {}),
    },
    actionPlan: {
      rankAdjustment: 0,
      riskNotes: [],
      debugAdvice: [],
      ...(input.action ? { action: input.action } : {}),
      ...(input.position ? { position: input.position } : {}),
    },
    groupName: "开屏广告",
    baseScore: input.finalScore ?? 100,
    validation: {
      hitCount: input.hitCount ?? 1,
      clickNodes: [],
      supportNodes: [],
    },
    risk: {
      finalScore: input.finalScore ?? 100,
      level: input.riskLevel ?? "low",
      items: input.riskItems ?? [],
      positiveScore: input.finalScore ?? 100,
      cappedPositiveScore: input.finalScore ?? 100,
      penaltyScore: 0,
    },
    riskNotes: [],
    debugAdvice: [],
    debugReasons: [],
  };
}
