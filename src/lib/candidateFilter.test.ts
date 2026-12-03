import { describe, expect, it } from "vitest";
import type { SelectorCandidate, SelectorPlan } from "../types/ruleDraft";
import {
  classifyCandidateCategories,
  countCandidateFilters,
  filterCandidates,
  matchesCandidateFilter,
} from "./candidateFilter";

function makeCandidate(
  overrides: Partial<SelectorCandidate> & {
    id: string;
    strategyName: SelectorCandidate["strategyName"];
    matches: string[];
    plan?: SelectorPlan;
  },
): SelectorCandidate {
  const { id, strategyName, matches, plan, ...rest } = overrides;
  return {
    id,
    strategyName,
    title: rest.title ?? strategyName,
    plan: plan ?? {
      kind: "simple",
      selector: { conditions: [] },
    },
    rule: rest.rule ?? {
      key: 0,
      matches,
    },
    actionPlan: rest.actionPlan ?? {
      rankAdjustment: 0,
      riskNotes: [],
      debugAdvice: [],
    },
    groupName: rest.groupName ?? "功能类-自动生成",
    baseScore: rest.baseScore ?? 70,
    validation: rest.validation ?? {
      hitCount: 1,
      clickNodes: [],
      supportNodes: [],
    },
    risk: rest.risk ?? {
      finalScore: 80,
      level: "low",
      items: [],
      positiveScore: 80,
      cappedPositiveScore: 80,
      penaltyScore: 0,
    },
    riskNotes: rest.riskNotes ?? [],
    debugAdvice: rest.debugAdvice ?? [],
    debugReasons: rest.debugReasons ?? [],
  };
}

describe("candidateFilter", () => {
  it("classifies pure text and desc candidates under text", () => {
    const textCandidate = makeCandidate({
      id: "c-text",
      strategyName: "textSkipGuarded",
      title: "开屏跳过按钮",
      matches: ['TextView[text^="跳过"][text.length<8][visibleToUser=true]'],
      plan: {
        kind: "simple",
        selector: {
          typeName: "TextView",
          conditions: [
            { attr: "text", op: "startsWith", value: "跳过" },
            { attr: "visibleToUser", op: "eq", value: true },
          ],
        },
      },
    });

    const descCandidate = makeCandidate({
      id: "c-desc",
      strategyName: "exactDesc",
      title: "无障碍描述定位",
      matches: ['ImageView[desc="关闭广告"][visibleToUser=true]'],
    });

    expect([...classifyCandidateCategories(textCandidate)]).toEqual(["all", "text"]);
    expect([...classifyCandidateCategories(descCandidate)]).toEqual(["all", "text"]);
    expect(matchesCandidateFilter(textCandidate, "id")).toBe(false);
    expect(matchesCandidateFilter(textCandidate, "variant")).toBe(false);
  });

  it("classifies id and vid candidates under id without false hyphen variant matches", () => {
    const vidCandidate = makeCandidate({
      id: "c-vid",
      strategyName: "exactVid",
      title: "控件 vid 定位",
      matches: ['ImageView[vid="iv-skip-ad"][clickable=true]'],
      plan: {
        kind: "simple",
        selector: {
          typeName: "ImageView",
          conditions: [{ attr: "vid", op: "eq", value: "iv-skip-ad" }],
        },
      },
    });

    const idCandidate = makeCandidate({
      id: "c-id",
      strategyName: "exactId",
      title: "完整 id 定位",
      matches: ['[id="com.demo:id/btn-close"][visibleToUser=true]'],
    });

    expect([...classifyCandidateCategories(vidCandidate)]).toEqual(["all", "id"]);
    expect([...classifyCandidateCategories(idCandidate)]).toEqual(["all", "id"]);
    expect(matchesCandidateFilter(idCandidate, "variant")).toBe(false);

    const textLenCandidate = makeCandidate({
      id: "c-text-len",
      strategyName: "typePlusExactAttr",
      title: "控件类型收窄",
      matches: ['TextView[id="com.demo:id/btn-close"][text.length>0]'],
    });
    expect(matchesCandidateFilter(textLenCandidate, "id")).toBe(true);
    expect(matchesCandidateFilter(textLenCandidate, "text")).toBe(true);
    expect(matchesCandidateFilter(textLenCandidate, "variant")).toBe(false);
  });

  it("supports multi-category classification for mixed id + text + structural variant candidates", () => {
    const mixedResourceText = makeCandidate({
      id: "c-mixed",
      strategyName: "stableResourceSemantic",
      title: "稳定资源 + 跳过语义",
      matches: ['[vid="iv_skip"][text^="跳过"]'],
    });

    const parentChildText = makeCandidate({
      id: "c-parent-text",
      strategyName: "clickParentDirectChildText",
      title: "点击可点父节点",
      matches: ['@[clickable=true] > [text="跳过"]'],
      plan: {
        kind: "parentChild",
        clickTarget: "parent",
        parent: { conditions: [{ attr: "clickable", op: "eq", value: true }] },
        child: { conditions: [{ attr: "text", op: "eq", value: "跳过" }] },
      },
    });

    const siblingCancel = makeCandidate({
      id: "c-sibling",
      strategyName: "simpleSiblingCancelVsCTA",
      title: "旁边按钮确认位置",
      matches: ['[text="暂不升级"] - [text="立即升级"]'],
      plan: {
        kind: "sibling",
        relation: "previous",
        distance: 1,
        target: { conditions: [{ attr: "text", op: "eq", value: "暂不升级" }] },
        neighbor: { conditions: [{ attr: "text", op: "eq", value: "立即升级" }] },
      },
    });

    const unionVariant = makeCandidate({
      id: "c-union",
      strategyName: "negativeActionVariantUnion",
      title: "否定动作变体合并",
      matches: ['TextView[text="否" || text="暂不"][visibleToUser=true]'],
    });

    const parentChildId = makeCandidate({
      id: "c-parent-id",
      strategyName: "clickParentByChildIdVid",
      title: "子控件定位父点击",
      matches: ['@[clickable=true] > [vid="ad_close"]'],
    });

    const all = [
      mixedResourceText,
      parentChildText,
      siblingCancel,
      unionVariant,
      parentChildId,
    ];

    expect([...classifyCandidateCategories(mixedResourceText)]).toEqual(["all", "text", "id"]);
    expect([...classifyCandidateCategories(parentChildText)]).toEqual(["all", "text", "variant"]);
    expect([...classifyCandidateCategories(siblingCancel)]).toEqual(["all", "text", "variant"]);
    expect([...classifyCandidateCategories(unionVariant)]).toEqual(["all", "text", "variant"]);
    expect([...classifyCandidateCategories(parentChildId)]).toEqual(["all", "id", "variant"]);

    expect(countCandidateFilters(all)).toEqual({
      all: 5,
      text: 4,
      id: 2,
      variant: 4,
    });
    expect(filterCandidates(all, "id").map((c) => c.id)).toEqual([
      "c-mixed",
      "c-parent-id",
    ]);
    expect(filterCandidates(all, "variant").map((c) => c.id)).toEqual([
      "c-parent-text",
      "c-sibling",
      "c-union",
      "c-parent-id",
    ]);
  });

  it("handles ancestorDescendant / matchesChain combinators and empty candidate lists", () => {
    const ancestorCandidate = makeCandidate({
      id: "c-ancestor",
      strategyName: "adContainerSkipFallback",
      title: "广告容器内跳过兜底",
      matches: ['FrameLayout <<2 [text="跳过"]'],
    });

    const chainCandidate = makeCandidate({
      id: "c-chain",
      strategyName: "ambiguousTargetNarrowing",
      title: "多命中自动收窄",
      matches: ['[vid="dialog_root"]', '[text="关闭"]'],
    });

    const structuralCandidate = makeCandidate({
      id: "c-struct",
      strategyName: "structuralTargetFallback",
      title: "匿名控件结构定位",
      matches: ["ImageView[childCount=0][width<120]"],
    });

    const list = [ancestorCandidate, chainCandidate, structuralCandidate];

    expect(countCandidateFilters(list)).toEqual({
      all: 3,
      text: 2,
      id: 1,
      variant: 3,
    });

    expect(countCandidateFilters([])).toEqual({
      all: 0,
      text: 0,
      id: 0,
      variant: 0,
    });
    expect(filterCandidates([], "all")).toEqual([]);
    expect(filterCandidates([], "text")).toEqual([]);
    expect(filterCandidates([], "id")).toEqual([]);
    expect(filterCandidates([], "variant")).toEqual([]);
  });
});
