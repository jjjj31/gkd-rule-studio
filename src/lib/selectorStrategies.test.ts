import { describe, expect, it } from "vitest";
import { pickNodeAtPoint } from "./nodePicker";
import { normalizeSnapshot } from "./snapshotNormalize";
import { generateSelectorCandidates } from "./selectorStrategies";
import {
  applyActionPlanToRule,
  buildActionPlan,
  diagnoseRuleRun,
} from "./actionPlan";
import { isDynamicActivityId } from "./countdownText";
import { scoreCandidate } from "./riskScoring";
import { createAppRuleDraft, stringifyRuleDraft } from "./ruleDraft";
import { serializePlan } from "./selectorSerialize";
import { DEFAULT_RULE_SETTINGS } from "../data/ruleSettings";
import { buildPresetSwipeDraft } from "./swipeExpression";
import type {
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";

describe("swipe mode selector strategies", () => {
  it("focuses the trigger node, injects visibleToUser and exempts click-oriented penalties", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.AdvertView",
          id: "com.demo:id/ad_card",
          vid: "ad_card",
          text: "广告推荐",
          clickable: false,
          left: 0,
          top: 600,
          right: 600,
          bottom: 1400,
          width: 600,
          height: 800,
          index: 0,
        }),
      ),
    ]);
    const pick = pickNodeAtPoint(snapshot, { x: 300, y: 1000 });
    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        action: "swipe",
        swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(candidates.length).toBeGreaterThan(0);
    // 不再被改写为 clickCenter，统一输出 swipe 动作且不带 position。
    expect(candidates.every((candidate) => candidate.rule.action === "swipe")).toBe(true);
    expect(candidates.every((candidate) => candidate.rule.position === undefined)).toBe(true);
    // 跳过强制抬升可点击父容器/广告容器的点击专属策略。
    const skipped = [
      "clickParentDirectChildText",
      "clickParentByChildIdVid",
      "clickableAncestorFallback",
      "adContainerSkipFallback",
    ];
    expect(
      candidates.some((candidate) => skipped.includes(candidate.strategyName)),
    ).toBe(false);

    const sample =
      candidates.find((candidate) => candidate.strategyName === "exactVid") ??
      candidates[0];
    expect(sample.rule.swipeArg).toBeDefined();
    expect(sample.rule.matches.join(" ")).toContain("[visibleToUser=true]");

    const values = sample.risk.items.map((item) => item.value);
    expect(values).not.toContain(-22);
    expect(values).not.toContain(-90);
    expect(
      sample.risk.items.some((item) =>
        ["广告热区", "危险 CTA", "广告遮罩热区", "不可点击且未坐标点击"].includes(item.label),
      ),
    ).toBe(false);
  });
});

describe("selector MVP flow", () => {
  it("generates exact and context candidates for a clicked action button", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 3 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.TextView",
          text: "更新提示",
          left: 100,
          top: 100,
          right: 400,
          bottom: 160,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          id: "com.demo:id/cancel",
          vid: "cancel",
          name: "android.widget.Button",
          text: "取消",
          clickable: true,
          left: 100,
          top: 300,
          right: 260,
          bottom: 380,
          index: 1,
        }),
      ),
      node(
        3,
        0,
        attr({
          name: "android.widget.Button",
          text: "立即升级",
          clickable: true,
          left: 300,
          top: 300,
          right: 520,
          bottom: 380,
          index: 2,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 160, y: 330 });
    expect(pick?.pickedNode.id).toBe(2);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(candidates.some((candidate) => candidate.strategyName === "exactVid")).toBe(true);
    expect(
      candidates.some(
        (candidate) => candidate.strategyName === "exactTextWithContext",
      ),
    ).toBe(true);
    expect(
      candidates.some(
        (candidate) => candidate.strategyName === "simpleSiblingCancelVsCTA",
      ),
    ).toBe(true);
    expect(candidates[0].validation.hitCount).toBeGreaterThanOrEqual(1);
  });

  it("candidate validation uses the final rule and inherited Activity scope", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          id: "com.demo:id/cancel",
          vid: "cancel",
          name: "android.widget.Button",
          text: "取消",
          clickable: true,
          index: 0,
        }),
      ),
    ]);
    const pick = pickNodeAtPoint(snapshot, { x: 100, y: 100 });
    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: ".OtherActivity",
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });
    const candidate = candidates.find((item) => item.strategyName === "exactVid");

    expect(candidate).toBeDefined();
    expect(candidate?.validation).toMatchObject({
      status: "unsatisfied",
      hitCount: 0,
    });
    expect(candidate?.risk.level).toBe("high");
  });

  it("generates a parent-click selector when child text is not clickable", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.FrameLayout",
          clickable: true,
          left: 700,
          top: 40,
          right: 900,
          bottom: 120,
          childCount: 1,
        }),
      ),
      node(
        2,
        1,
        attr({
          name: "android.widget.TextView",
          text: "跳过 3",
          left: 730,
          top: 58,
          right: 870,
          bottom: 104,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 760, y: 80 });
    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const parentClick = candidates.find(
      (candidate) => candidate.strategyName === "clickParentDirectChildText",
    );

    expect(parentClick?.rule.matches[0]).toContain("@[clickable=true] > TextView");
    expect(parentClick?.validation.clickNodes[0].id).toBe(1);
  });

  it("generates a fallback selector for an attribute-less child inside a clickable region", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.LinearLayout",
          clickable: true,
          left: 80,
          top: 200,
          right: 520,
          bottom: 360,
          width: 440,
          height: 160,
          childCount: 1,
        }),
      ),
      node(
        2,
        1,
        attr({
          name: "android.view.View",
          left: 120,
          top: 230,
          right: 480,
          bottom: 330,
          width: 360,
          height: 100,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 300, y: 280 });
    expect(pick?.pickedNode.id).toBe(2);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const fallback = candidates.find(
      (candidate) => candidate.strategyName === "clickableAncestorFallback",
    );

    expect(fallback).toBeDefined();
    expect(fallback?.validation.hitCount).toBeGreaterThanOrEqual(1);
    expect(fallback?.rule.matches[0]).toContain("clickable=true");
  });

  it("generates a fallback selector for an attribute-less clickable node", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.FrameLayout",
          clickable: true,
          left: 40,
          top: 80,
          right: 1040,
          bottom: 520,
          width: 1000,
          height: 440,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 600, y: 200 });
    expect(pick?.pickedNode.id).toBe(1);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const fallback = candidates.find(
      (candidate) => candidate.strategyName === "visibleNodeFallback",
    );

    expect(fallback).toBeDefined();
    expect(fallback?.validation.clickNodes[0].id).toBe(1);
    expect(fallback?.rule.matches[0]).toContain("visibleToUser=true");
  });

  it("keeps stable skip resource and WebView fallback without exact countdown text", () => {
    const snapshot = buildCloudNotesSplashSnapshot();

    const pick = pickNodeAtPoint(snapshot, { x: 1900, y: 140 });
    expect(pick?.pickedNode.id).toBe(4);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: snapshot.activityId ?? "",
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(
      candidates.some(
        (candidate) =>
          candidate.rule.matches[0] ===
          '[vid="tv_ad_skip"][text^="跳过"][visibleToUser=true]',
      ),
    ).toBe(true);

    expect(
      candidates.some(
        (candidate) =>
          candidate.rule.matches[0] ===
          'FrameLayout[id="com.jideos.jnotes:id/ptgAdvertLayout"] TextView[text^="跳过"][text.length<10][width<=500][height<=300][visibleToUser=true]',
      ),
    ).toBe(true);

    expect(candidates[0].rule.matches[0]).not.toBe('TextView[text="跳过3"]');
    expect(
      candidates.find((candidate) => candidate.rule.matches[0] === 'TextView[text="跳过3"]'),
    ).toBeUndefined();
  });

  it("diagnoses matched-but-no-effect as action strategy and recommends delayed clickCenter retries", () => {
    const snapshot = buildCloudNotesSplashSnapshot();
    const pick = pickNodeAtPoint(snapshot, { x: 1900, y: 140 });
    expect(pick?.pickedNode.id).toBe(4);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: snapshot.activityId ?? "",
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(candidates[0].rule.matches[0]).toBe(
      'FrameLayout[id="com.jideos.jnotes:id/ptgAdvertLayout"] TextView[text^="跳过"][text.length<10][width<=500][height<=300][visibleToUser=true]',
    );
    expect(candidates[0].strategyName).toBe("adContainerSkipFallback");
    expect(candidates[0].actionPlan).toMatchObject({
      action: "clickCenter",
      actionDelay: 2500,
      actionMaximum: 3,
      actionCd: 1000,
      forcedTime: 10000,
      matchRoot: true,
      resetMatch: "app",
    });

    expect(
      candidates.some(
        (candidate) =>
          candidate.rule.matches[0] ===
          '[vid="tv_ad_skip"][text^="跳过"][visibleToUser=true]',
      ),
    ).toBe(true);

    const diagnosis = diagnoseRuleRun({
      selectorMatched: true,
      hasTriggerRecord: true,
      uiStateChanged: false,
    });

    expect(diagnosis.diagnosis).toBe("action_failed_or_too_early");
    expect(diagnosis.debugAdvice.join("\n")).toContain("actionDelay");
    expect(diagnosis.debugAdvice.join("\n")).toContain("clickCenter");

    const draft = createAppRuleDraft(snapshot, candidates[0], candidates);
    expect(draft.groups[0]).toMatchObject({
      name: "全屏广告",
      matchRoot: true,
      forcedTime: 10000,
      matchTime: 10000,
      actionMaximum: 3,
      actionCd: 1000,
      resetMatch: "app",
    });
    expect(draft.groups[0].activityIds).toBeUndefined();
    expect(draft.groups[0].rules[0]).toMatchObject({
      matches: [
        'FrameLayout[id="com.jideos.jnotes:id/ptgAdvertLayout"] TextView[text^="跳过"][text.length<10][width<=500][height<=300][visibleToUser=true]',
      ],
      activityIds: "com.jideos.module_start.pad.SplashActivity",
      action: "clickCenter",
      actionDelay: 2500,
    });
    expect(draft.groups[0].rules.map((rule) => rule.matches[0])).toEqual([
      'FrameLayout[id="com.jideos.jnotes:id/ptgAdvertLayout"] TextView[text^="跳过"][text.length<10][width<=500][height<=300][visibleToUser=true]',
    ]);
    const preview = stringifyRuleDraft(draft);
    expect(preview).toContain(
      'matches: \'FrameLayout[id="com.jideos.jnotes:id/ptgAdvertLayout"] TextView[text^="跳过"][text.length<10][width<=500][height<=300][visibleToUser=true]\'',
    );
    expect(preview).not.toContain("tv_ad_skip");
  });

  it("does not rank ad SDK skip shade overlays above real skip layout resources", () => {
    const snapshot = buildGuoguoSplashSnapshot();

    const pick = pickNodeAtPoint(snapshot, { x: 1015, y: 165 });
    expect(pick?.pickedNode.attr.vid).toBe("tobid_splash_skip_shade");

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: snapshot.activityId ?? "",
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(candidates[0].rule.matches[0]).toContain("tobid_splash_skip_ll");
    expect(candidates[0].risk.finalScore).toBeGreaterThanOrEqual(85);

    const shadeCandidate = candidates.find((candidate) =>
      candidate.rule.matches[0].includes("tobid_splash_skip_shade"),
    );
    expect(shadeCandidate).toBeDefined();
    expect(shadeCandidate!.risk.finalScore).toBeLessThan(70);
    expect(shadeCandidate!.risk.items.map((item) => item.label)).toContain(
      "广告遮罩热区",
    );
  });

  it("keeps native splash skip layouts as node clicks without WebView action overrides", () => {
    const snapshot = buildGuoguoSplashShadeSnapshot();

    const pick = pickNodeAtPoint(snapshot, { x: 115, y: 115 });
    expect(pick?.pickedNode.attr.vid).toBe("tobid_splash_skip_shade");

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        groupName: "开屏广告",
        activityIds: "",
        matchTime: 30000,
        actionMaximum: 1,
        resetMatch: "app",
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(candidates[0].rule).toMatchObject({
      matches: ['[vid="tobid_splash_skip_ll"][visibleToUser=true]'],
      fastQuery: true,
      activityIds: ["app.video.guoguo.MainActivity"],
      matchTime: 30000,
      actionMaximum: 1,
      resetMatch: "app",
    });
    expect(candidates[0].rule.action).toBeUndefined();
    expect(candidates[0].rule.forcedTime).toBeUndefined();
    expect(candidates[0].rule.matchRoot).toBeUndefined();
  });

  it("generates a low-risk interstitial skip rule without locking dynamic activityIds", () => {
    const snapshot = buildGuoguoInterstitialSnapshot();

    const pick = pickNodeAtPoint(snapshot, { x: 380, y: 625 });
    expect(pick?.pickedNode.attr.vid).toBe("tobid_interstitial_skip_text");

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        groupName: "开屏广告",
        activityIds: "",
        matchTime: 30000,
        actionMaximum: 1,
        resetMatch: "app",
      },
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    expect(candidates[0].rule).toMatchObject({
      matches: ['[vid="tobid_interstitial_skip_ll"][visibleToUser=true]'],
      fastQuery: true,
      matchTime: 30000,
      actionMaximum: 1,
      resetMatch: "app",
    });
    // InterstitialView_4012003 属于动态 Activity 后缀，不应自动锁死进 activityIds
    expect(candidates[0].rule.activityIds).toBeUndefined();
    expect(candidates[0].rule.action).toBeUndefined();
    expect(candidates[0].rule.forcedTime).toBeUndefined();
    expect(candidates[0].rule.matchRoot).toBeUndefined();
    expect(candidates[0].risk.level).toBe("low");

    const draft = createAppRuleDraft(snapshot, candidates[0], candidates);
    expect(draft.groups[0].activityIds).toBeUndefined();
    expect(draft.groups[0].rules[0].activityIds).toBeUndefined();
  });

  it("excludes oversized skip nodes from textSkipGuarded via width/height guard", () => {
    // 搜索框或超大 CTA 也可能含"跳过"二字，但 width>500 或 height>300 不应匹配。
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.EditText",
          text: "跳过广告",
          left: 0,
          top: 800,
          right: 1080,
          bottom: 900,
          width: 1080,
          height: 100,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          name: "android.widget.TextView",
          text: "跳过",
          left: 0,
          top: 100,
          right: 1080,
          bottom: 500,
          width: 1080,
          height: 400,
          index: 1,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 200, y: 300 });
    expect(pick?.pickedNode.id).toBe(2);
    // 这个节点 text="跳过" 但 height=400 > 300，应该被尺寸保护排除。

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const textSkip = candidates.find(
      (candidate) => candidate.strategyName === "textSkipGuarded",
    );
    // textSkipGuarded 应该生成，但它的 validation.hitCount 应该是 0，
    // 因为 width/height 保护条件把这个超大节点排除了。
    expect(textSkip).toBeDefined();
    expect(textSkip?.validation.hitCount).toBe(0);
  });

  it("generates sibling candidate when cancel and CTA are separated by 5 nodes", () => {
    // 教程 §5.3.2.2 提到兄弟之间可以有多跳关系（+n）。
    // 之前 distance>3 就 return []，现在放宽到 5，覆盖更多传统弹窗布局。
    // 注意：取消和 CTA 之间的占位节点不能含其它 CTA/上下文词，
    // 否则 find 会先匹配到更近的那个。
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 7 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.Button",
          text: "取消",
          clickable: true,
          left: 100,
          top: 600,
          right: 260,
          bottom: 680,
          index: 0,
        }),
      ),
      node(2, 0, attr({ name: "android.view.View", index: 1 })),
      node(3, 0, attr({ name: "android.view.View", index: 2 })),
      node(4, 0, attr({ name: "android.view.View", index: 3 })),
      node(5, 0, attr({ name: "android.view.View", index: 4 })),
      node(
        6,
        0,
        attr({
          name: "android.widget.Button",
          text: "立即升级",
          clickable: true,
          left: 300,
          top: 600,
          right: 520,
          bottom: 680,
          index: 5,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 160, y: 640 });
    expect(pick?.pickedNode.id).toBe(1);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    // 取消在 index=0，CTA 在 index=5，distance=5，应该生成 sibling 候选。
    const sibling = candidates.find(
      (candidate) => candidate.strategyName === "simpleSiblingCancelVsCTA",
    );
    expect(sibling).toBeDefined();
    expect(sibling?.validation.hitCount).toBeGreaterThanOrEqual(1);
    // 序列化结果应是 +5（distance>1 时格式 +数字）。
    expect(sibling?.rule.matches[0]).toContain("+5");
  });

  it("emits a +(n) polynomial sibling candidate when context is 2+ nodes away", () => {
    // 教程 §5.3.2.3.2：上下文和目标之间隔 ≥2 个节点时，
    // 不同快照里距离可能漂移，额外产出 +(n) 多项式候选兼容变体。
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 3 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.TextView",
          text: "通知服务未开启",
          left: 100,
          top: 100,
          right: 400,
          bottom: 160,
          index: 0,
        }),
      ),
      node(2, 0, attr({ name: "android.view.View", index: 1 })),
      node(
        3,
        0,
        attr({
          name: "android.widget.Button",
          text: "取消",
          clickable: true,
          left: 100,
          top: 300,
          right: 260,
          bottom: 360,
          index: 2,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 160, y: 330 });
    expect(pick?.pickedNode.id).toBe(3);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    // 应同时有一条固定 +2 候选和一条 +(n) 多项式候选。
    const contextRelations = candidates.filter(
      (candidate) => candidate.strategyName === "simpleContextRelation",
    );
    expect(contextRelations.length).toBeGreaterThanOrEqual(2);

    const fixed = contextRelations.find((c) => c.rule.matches[0].includes("+2"));
    const polynomial = contextRelations.find((c) => c.rule.matches[0].includes("+n"));
    expect(fixed).toBeDefined();
    expect(polynomial).toBeDefined();
    // 多项式 baseScore 应低于固定（体现不确定性）。
    expect(polynomial!.baseScore).toBeLessThan(fixed!.baseScore);
  });

  it("serializes tuple +(1,2) and polynomial +n relations correctly", () => {
    // 教程 §5.3.2.3：元组 +(1,2) / 多项式 +n 是合法 selector 语法。
    // 这里直接验证 serializePlan 对三种 distance 形态的输出格式。
    const target = { conditions: [{ attr: "text" as const, op: "eq" as const, value: "取消" }] };
    const neighbor = { conditions: [{ attr: "text" as const, op: "eq" as const, value: "更新" }] };

    // distance=1 → "+"
    const single = serializePlan({
      kind: "sibling",
      target,
      neighbor,
      relation: "next",
      distance: 1,
    });
    expect(single[0]).toContain('+ [text="更新"]');
    expect(single[0]).not.toContain("+1");

    // distance=[1,2] → "+(1,2)"
    const tuple = serializePlan({
      kind: "sibling",
      target,
      neighbor,
      relation: "next",
      distance: [1, 2],
    });
    expect(tuple[0]).toContain("+(1,2)");

    // distance="n" → "+n"
    const poly = serializePlan({
      kind: "sibling",
      target,
      neighbor,
      relation: "next",
      distance: "n",
    });
    expect(poly[0]).toContain("+n");
  });

  it("emits orEq variant union candidate for negation action text", () => {
    // 研究报告 logicalOrVariantUnion："否"/"暂不"/"不了" 是同义否定动作，
    // 不同 App 用不同文案，合并成 [text="否" || text="暂不" || text="不了"] 可跨 App 复用。
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.Button",
          text: "否",
          clickable: true,
          left: 100,
          top: 600,
          right: 260,
          bottom: 680,
          index: 0,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 160, y: 640 });
    expect(pick?.pickedNode.id).toBe(1);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const variant = candidates.find(
      (candidate) => candidate.strategyName === "negativeActionVariantUnion",
    );
    expect(variant).toBeDefined();
    // 序列化结果应包含 orEq 合并格式。
    expect(variant?.rule.matches[0]).toContain("||");
    expect(variant?.rule.matches[0]).toContain("text=\"否\"");
    expect(variant?.rule.matches[0]).toContain("text=\"暂不\"");
    expect(variant?.rule.matches[0]).toContain("text=\"不了\"");
    // 该候选应能命中当前快照中 text="否" 的节点。
    expect(variant?.validation.hitCount).toBeGreaterThanOrEqual(1);
  });

  it("narrows a duplicated target with a unique ancestor", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          id: "com.demo:id/dialog_renew",
          name: "android.widget.FrameLayout",
          text: "会员到期",
          left: 40,
          top: 200,
          right: 520,
          bottom: 700,
          childCount: 2,
          index: 0,
        }),
      ),
      node(
        2,
        1,
        attr({
          name: "android.widget.TextView",
          text: "续费后继续使用",
          left: 60,
          top: 240,
          right: 500,
          bottom: 300,
          index: 0,
        }),
      ),
      node(
        3,
        1,
        attr({
          name: "android.widget.Button",
          text: "关闭",
          clickable: true,
          left: 60,
          top: 600,
          right: 220,
          bottom: 680,
          index: 1,
        }),
      ),
      node(
        4,
        0,
        attr({
          id: "com.demo:id/dialog_ad",
          name: "android.widget.FrameLayout",
          text: "广告",
          left: 540,
          top: 200,
          right: 1020,
          bottom: 700,
          childCount: 1,
          index: 1,
        }),
      ),
      node(
        5,
        4,
        attr({
          name: "android.widget.Button",
          text: "关闭",
          clickable: true,
          left: 560,
          top: 600,
          right: 720,
          bottom: 680,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 120, y: 640 });
    expect(pick?.pickedNode.id).toBe(3);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const narrowed = candidates.find(
      (candidate) => candidate.strategyName === "ambiguousTargetNarrowing",
    );
    expect(narrowed).toBeDefined();
    expect(narrowed?.validation.hitCount).toBe(1);
    expect(narrowed?.validation.clickNodes[0]?.id).toBe(3);
  });

  it("narrows a duplicated target with a unique adjacent sibling", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 4 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.TextView",
          text: "广告A",
          left: 40,
          top: 200,
          right: 300,
          bottom: 260,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          name: "android.widget.Button",
          text: "关闭",
          clickable: true,
          left: 40,
          top: 280,
          right: 200,
          bottom: 360,
          index: 1,
        }),
      ),
      node(
        3,
        0,
        attr({
          name: "android.widget.TextView",
          text: "广告B",
          left: 540,
          top: 200,
          right: 800,
          bottom: 260,
          index: 2,
        }),
      ),
      node(
        4,
        0,
        attr({
          name: "android.widget.Button",
          text: "关闭",
          clickable: true,
          left: 540,
          top: 280,
          right: 700,
          bottom: 360,
          index: 3,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 100, y: 320 });
    expect(pick?.pickedNode.id).toBe(2);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const narrowed = candidates.find(
      (candidate) =>
        candidate.strategyName === "ambiguousTargetNarrowing" &&
        candidate.validation.clickNodes[0]?.id === 2,
    );
    expect(narrowed).toBeDefined();
    expect(narrowed?.validation.hitCount).toBe(1);
  });

  it("falls back to structural index for an anonymous duplicate", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          name: "android.view.ViewGroup",
          clickable: true,
          left: 40,
          top: 200,
          right: 124,
          bottom: 284,
          width: 84,
          height: 84,
          childCount: 1,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          name: "android.view.ViewGroup",
          clickable: true,
          left: 140,
          top: 200,
          right: 224,
          bottom: 284,
          width: 84,
          height: 84,
          childCount: 1,
          index: 1,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 180, y: 240 });
    expect(pick?.pickedNode.id).toBe(2);

    const candidates = generateSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: pick!.pickedNode,
      ancestors: pick!.ancestors,
      siblings: pick!.siblings,
      clickableAncestor: pick!.clickableAncestor,
      nearbyTextNodes: pick!.nearbyTextNodes,
    });

    const structural = candidates.find(
      (candidate) => candidate.strategyName === "structuralTargetFallback",
    );
    expect(structural).toBeDefined();
    expect(structural?.rule.matches[0]).toContain("index=1");
    expect(structural?.validation.hitCount).toBe(1);
    expect(structural?.validation.clickNodes[0]?.id).toBe(2);
  });

  it("identifies multi-level anonymous classes and hex-suffixed dynamic activityIds without false positives", () => {
    expect(isDynamicActivityId("com.windmill.sdk.widget.InterstitialView_4012003")).toBe(true);
    expect(isDynamicActivityId("com.demo.Ad$1")).toBe(true);
    expect(isDynamicActivityId("com.demo.Foo$1$2")).toBe(true);
    expect(isDynamicActivityId("com.demo.AdActivity_a1b2c3d4")).toBe(true);
    expect(isDynamicActivityId("com.demo.AdActivity_1a2b3c")).toBe(true);

    expect(isDynamicActivityId("com.demo.MainActivity")).toBe(false);
    expect(isDynamicActivityId("com.demo.SplashActivity")).toBe(false);
    expect(isDynamicActivityId("com.demo.Foo$Inner")).toBe(false);
    expect(isDynamicActivityId("com.demo.Coffee_Facade")).toBe(false);
  });

  it("removes fastQuery on WebView/ad layers, respects explicit settings, and avoids blind delay on native splash skip", () => {
    // 1. WebView 倒计时场景：textSkipGuarded 原本带 fastQuery=true，但 WebView 上下文应移除 fastQuery
    const webViewSnap = buildCloudNotesSplashSnapshot();
    const webPick = pickNodeAtPoint(webViewSnap, { x: 1900, y: 140 });
    const webCandidates = generateSelectorCandidates({
      snapshot: webViewSnap,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: webViewSnap.activityId ?? "",
      },
      pickedNode: webPick!.pickedNode,
      ancestors: webPick!.ancestors,
      siblings: webPick!.siblings,
      clickableAncestor: webPick!.clickableAncestor,
      nearbyTextNodes: webPick!.nearbyTextNodes,
    });
    const webTextSkip = webCandidates.find((c) => c.strategyName === "textSkipGuarded");
    expect(webTextSkip).toBeDefined();
    expect(webTextSkip?.rule.fastQuery).toBeUndefined();

    // 2. 用户显式配置 matchTime / actionMaximum / actionCd 时必须被尊重
    const explicitPlan = buildActionPlan({
      snapshot: webViewSnap,
      pickedNode: webPick!.pickedNode,
      plan: webCandidates[0].plan,
      validation: webCandidates[0].validation,
      strategyName: webCandidates[0].strategyName,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        matchTime: 18000,
        actionMaximum: 5,
        actionCd: 2500,
      },
    });
    expect(explicitPlan).toMatchObject({
      matchTime: 18000,
      actionMaximum: 5,
      actionCd: 2500,
    });
    const appliedRule = applyActionPlanToRule(
      { key: 0, matches: ['[text^="跳过"]'], fastQuery: true },
      explicitPlan,
    );
    expect(appliedRule.fastQuery).toBeUndefined();

    // 3. 普通非 WebView 可点击开屏跳过按钮含倒计时，不应盲目强加 2500~3500ms 延迟
    const nativeSplashSnap = buildSnapshot(
      [
        node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
        node(
          1,
          0,
          attr({
            name: "android.widget.Button",
            text: "跳过 3s",
            clickable: true,
            left: 840,
            top: 80,
            right: 1020,
            bottom: 150,
            width: 180,
            height: 70,
          }),
        ),
      ],
      { activityId: "com.demo.SplashActivity" },
    );
    const nativePick = pickNodeAtPoint(nativeSplashSnap, { x: 920, y: 115 });
    const nativeCandidates = generateSelectorCandidates({
      snapshot: nativeSplashSnap,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickedNode: nativePick!.pickedNode,
      ancestors: nativePick!.ancestors,
      siblings: nativePick!.siblings,
      clickableAncestor: nativePick!.clickableAncestor,
      nearbyTextNodes: nativePick!.nearbyTextNodes,
    });
    expect(nativeCandidates[0].actionPlan.actionDelay).toBeUndefined();
  });

  it("penalizes dynamic activityIds, inspects all multi-hit clickNodes, and catches countdown digits in startsWith/contains", () => {
    const snap = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.Button",
          text: "跳过",
          clickable: true,
          left: 860,
          top: 60,
          right: 1020,
          bottom: 130,
          width: 160,
          height: 70,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          name: "android.widget.Button",
          text: "立即下载",
          clickable: true,
          left: 200,
          top: 1600,
          right: 880,
          bottom: 1720,
          width: 680,
          height: 120,
          index: 1,
        }),
      ),
    ]);

    const safeNode = snap.nodeById.get(1)!;
    const dangerNode = snap.nodeById.get(2)!;

    // 1. 动态 activityIds 扣 -15 而非 +12
    const dynamicActScore = scoreCandidate({
      baseScore: 90,
      snapshot: snap,
      plan: { kind: "simple", selector: { conditions: [{ attr: "text", op: "eq", value: "跳过" }] } },
      rule: { key: 0, matches: ['[text="跳过"]'], activityIds: "com.demo.Foo$1$2" },
      validation: { hitCount: 1, clickNodes: [safeNode], supportNodes: [], status: "satisfied" },
    });
    expect(dynamicActScore.items).toContainEqual(
      expect.objectContaining({ label: "动态 activityIds", value: -15 }),
    );

    // 2. 多命中（hitCount > 1）时遍历所有 clickNodes，第二个节点是危险 CTA 也要扣 -90
    const multiHitScore = scoreCandidate({
      baseScore: 90,
      snapshot: snap,
      plan: { kind: "simple", selector: { conditions: [{ attr: "clickable", op: "eq", value: true }] } },
      rule: { key: 0, matches: ["[clickable=true]"], activityIds: "com.demo.MainActivity" },
      validation: {
        hitCount: 2,
        clickNodes: [safeNode, dangerNode],
        supportNodes: [],
        status: "satisfied",
      },
    });
    expect(multiHitScore.items).toContainEqual(
      expect.objectContaining({ label: "危险 CTA", value: -90 }),
    );

    // 3. startsWith / contains 含具体秒数数字（如 [text^="跳过 3"]）触发动态倒计时扣分；[text^="跳过"] 不误杀
    const startsWithDigit = scoreCandidate({
      baseScore: 80,
      snapshot: snap,
      plan: {
        kind: "simple",
        selector: { conditions: [{ attr: "text", op: "startsWith", value: "跳过 3" }] },
      },
      rule: { key: 0, matches: ['[text^="跳过 3"]'], activityIds: "com.demo.MainActivity" },
      validation: { hitCount: 1, clickNodes: [safeNode], supportNodes: [], status: "satisfied" },
    });
    expect(startsWithDigit.items).toContainEqual(
      expect.objectContaining({ label: "动态倒计时", value: -45 }),
    );

    const startsWithClean = scoreCandidate({
      baseScore: 80,
      snapshot: snap,
      plan: {
        kind: "simple",
        selector: { conditions: [{ attr: "text", op: "startsWith", value: "跳过" }] },
      },
      rule: { key: 0, matches: ['[text^="跳过"]'], activityIds: "com.demo.MainActivity" },
      validation: { hitCount: 1, clickNodes: [safeNode], supportNodes: [], status: "satisfied" },
    });
    expect(startsWithClean.items.some((item) => item.label === "动态倒计时")).toBe(false);
  });
});

function buildSnapshot(
  nodes: SnapshotNode[],
  overrides: Partial<
    Pick<RawGkdSnapshot, "appId" | "activityId" | "screenWidth" | "screenHeight">
  > = {},
) {
  const raw: RawGkdSnapshot = {
    id: 1,
    appId: overrides.appId ?? "com.demo",
    activityId: overrides.activityId ?? "com.demo.MainActivity",
    screenWidth: overrides.screenWidth ?? 1080,
    screenHeight: overrides.screenHeight ?? 2400,
    isLandscape: false,
    appInfo: {
      id: overrides.appId ?? "com.demo",
      name: "Demo",
    },
    nodes,
  };

  return normalizeSnapshot(raw, "blob:test", "test.zip");
}

function node(id: number, pid: number, attrValue: SnapshotNodeAttr): SnapshotNode {
  return {
    id,
    pid,
    idQf: Boolean(attrValue.id),
    textQf: Boolean(attrValue.text),
    attr: attrValue,
  };
}

function attr(overrides: Partial<SnapshotNodeAttr>): SnapshotNodeAttr {
  return {
    id: null,
    vid: null,
    name: "android.view.View",
    text: null,
    desc: null,
    clickable: false,
    focusable: false,
    checkable: false,
    checked: false,
    editable: false,
    longClickable: false,
    visibleToUser: true,
    left: 0,
    top: 0,
    right: 1080,
    bottom: 2400,
    width: (overrides.right ?? 1080) - (overrides.left ?? 0),
    height: (overrides.bottom ?? 2400) - (overrides.top ?? 0),
    childCount: 0,
    index: 0,
    depth: 0,
    ...overrides,
  };
}

function buildCloudNotesSplashSnapshot() {
  return buildSnapshot(
    [
      node(
        0,
        -1,
        attr({
          name: "android.widget.FrameLayout",
          right: 2000,
          bottom: 2800,
          width: 2000,
          height: 2800,
          childCount: 5,
        }),
      ),
      node(
        1,
        0,
        attr({
          id: "com.jideos.jnotes:id/ptgAdvertLayout",
          vid: "ptgAdvertLayout",
          name: "android.widget.FrameLayout",
          clickable: true,
          right: 2000,
          bottom: 2800,
          width: 2000,
          height: 2800,
          childCount: 4,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          id: "com.jideos.jnotes:id/tv_ad_skip",
          vid: "tv_ad_skip",
          name: "android.widget.TextView",
          text: "跳过",
          clickable: true,
          left: 1737,
          top: 63,
          right: 1937,
          bottom: 180,
          width: 200,
          height: 117,
          index: 1,
        }),
      ),
      node(
        3,
        1,
        attr({
          name: "android.webkit.WebView",
          right: 2000,
          bottom: 2800,
          width: 2000,
          height: 2800,
          childCount: 4,
        }),
      ),
      node(
        4,
        3,
        attr({
          name: "android.widget.TextView",
          text: "跳过3",
          left: 1845,
          top: 110,
          right: 1975,
          bottom: 172,
          width: 130,
          height: 62,
        }),
      ),
      node(
        5,
        3,
        attr({
          name: "android.widget.TextView",
          text: "点击跳转至详情页或第三方应用",
          clickable: true,
          left: 500,
          top: 2400,
          right: 1500,
          bottom: 2520,
          width: 1000,
          height: 120,
        }),
      ),
      node(
        6,
        3,
        attr({
          name: "android.widget.TextView",
          text: "摇动手机 了解更多",
          clickable: true,
          left: 700,
          top: 2200,
          right: 1300,
          bottom: 2300,
          width: 600,
          height: 100,
        }),
      ),
      node(
        7,
        3,
        attr({
          name: "android.widget.TextView",
          text: "oppo软件商店 >",
          clickable: true,
          left: 700,
          top: 2050,
          right: 1300,
          bottom: 2140,
          width: 600,
          height: 90,
        }),
      ),
      node(
        8,
        1,
        attr({
          id: "com.jideos.jnotes:id/ptgSplashHotArea",
          vid: "ptgSplashHotArea",
          name: "android.widget.FrameLayout",
          clickable: true,
          right: 2000,
          bottom: 2800,
          width: 2000,
          height: 2800,
          index: 4,
        }),
      ),
    ],
    {
      appId: "com.jideos.jnotes",
      activityId: "com.jideos.module_start.pad.SplashActivity",
      screenWidth: 2000,
      screenHeight: 2800,
    },
  );
}

function buildGuoguoSplashSnapshot() {
  return buildSnapshot(
    [
      node(
        0,
        -1,
        attr({
          name: "android.widget.FrameLayout",
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          childCount: 4,
        }),
      ),
      node(
        1,
        0,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_skip_ll",
          vid: "tobid_splash_skip_ll",
          name: "android.widget.LinearLayout",
          clickable: true,
          left: 830,
          top: 70,
          right: 1010,
          bottom: 160,
          width: 180,
          height: 90,
          childCount: 1,
          index: 0,
        }),
      ),
      node(
        2,
        1,
        attr({
          name: "android.widget.TextView",
          text: "跳过",
          left: 860,
          top: 92,
          right: 980,
          bottom: 138,
          width: 120,
          height: 46,
          index: 0,
        }),
      ),
      node(
        3,
        0,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_skip_shade",
          vid: "tobid_splash_skip_shade",
          name: "android.view.View",
          clickable: true,
          left: 820,
          top: 60,
          right: 1020,
          bottom: 170,
          width: 200,
          height: 110,
          index: 1,
        }),
      ),
      node(
        4,
        0,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_ad_click_area",
          vid: "tobid_splash_ad_click_area",
          name: "android.widget.FrameLayout",
          clickable: true,
          left: 0,
          top: 0,
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          index: 2,
        }),
      ),
    ],
    {
      appId: "com.shizi.tool.p3",
      activityId: "app.video.guoguo.MainActivity",
      screenWidth: 1080,
      screenHeight: 2400,
    },
  );
}

function buildGuoguoSplashShadeSnapshot() {
  return buildSnapshot(
    [
      node(
        0,
        -1,
        attr({
          name: "android.widget.FrameLayout",
          right: 1264,
          bottom: 2780,
          width: 1264,
          height: 2780,
          childCount: 2,
        }),
      ),
      node(
        13,
        0,
        attr({
          name: "android.widget.RelativeLayout",
          right: 1264,
          bottom: 2780,
          width: 1264,
          height: 2780,
          childCount: 4,
          depth: 3,
        }),
      ),
      node(
        15,
        13,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_bg_shade",
          vid: "tobid_splash_bg_shade",
          name: "android.view.View",
          clickable: true,
          right: 1264,
          bottom: 2780,
          width: 1264,
          height: 2780,
          index: 1,
          depth: 4,
        }),
      ),
      node(
        16,
        13,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_sound_and_skip_layout",
          vid: "tobid_splash_sound_and_skip_layout",
          name: "android.widget.LinearLayout",
          left: 105,
          top: 105,
          right: 298,
          bottom: 188,
          width: 193,
          height: 83,
          childCount: 1,
          index: 2,
          depth: 5,
        }),
      ),
      node(
        17,
        16,
        attr({
          name: "android.widget.FrameLayout",
          left: 105,
          top: 105,
          right: 298,
          bottom: 188,
          width: 193,
          height: 83,
          childCount: 2,
          depth: 6,
        }),
      ),
      node(
        18,
        17,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_skip_shade",
          vid: "tobid_splash_skip_shade",
          name: "android.view.View",
          clickable: true,
          left: 105,
          top: 105,
          right: 298,
          bottom: 188,
          width: 193,
          height: 83,
          index: 0,
          depth: 7,
        }),
      ),
      node(
        19,
        17,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_skip_ll",
          vid: "tobid_splash_skip_ll",
          name: "android.widget.LinearLayout",
          clickable: true,
          left: 105,
          top: 105,
          right: 298,
          bottom: 188,
          width: 193,
          height: 83,
          childCount: 1,
          index: 1,
          depth: 7,
        }),
      ),
      node(
        20,
        19,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_skip_text",
          vid: "tobid_splash_skip_text",
          name: "android.widget.TextView",
          text: "跳过｜1",
          left: 140,
          top: 123,
          right: 263,
          bottom: 170,
          width: 123,
          height: 47,
          depth: 8,
        }),
      ),
      node(
        30,
        13,
        attr({
          id: "com.shizi.tool.p3:id/tobid_splash_cta_bt",
          vid: "tobid_splash_cta_bt",
          name: "android.widget.TextView",
          text: "浏览",
          clickable: true,
          left: 70,
          top: 2535,
          right: 1194,
          bottom: 2675,
          width: 1124,
          height: 140,
          index: 3,
          depth: 5,
        }),
      ),
    ],
    {
      appId: "com.shizi.tool.p3",
      activityId: "app.video.guoguo.MainActivity",
      screenWidth: 1264,
      screenHeight: 2780,
    },
  );
}

function buildGuoguoInterstitialSnapshot() {
  return buildSnapshot(
    [
      node(
        0,
        -1,
        attr({
          name: "android.widget.FrameLayout",
          left: 152,
          top: 524,
          right: 1112,
          bottom: 2395,
          width: 960,
          height: 1871,
          childCount: 1,
        }),
      ),
      node(
        8,
        0,
        attr({
          id: "com.shizi.tool.p3:id/tobid_interstitial_click_group",
          vid: "tobid_interstitial_click_group",
          name: "android.widget.FrameLayout",
          clickable: true,
          left: 152,
          top: 524,
          right: 1112,
          bottom: 2220,
          width: 960,
          height: 1696,
          childCount: 1,
          depth: 6,
        }),
      ),
      node(
        15,
        8,
        attr({
          id: "com.shizi.tool.p3:id/tobid_interstitial_sound_and_skip_layout",
          vid: "tobid_interstitial_sound_and_skip_layout",
          name: "android.widget.LinearLayout",
          left: 215,
          top: 587,
          right: 478,
          bottom: 664,
          width: 263,
          height: 77,
          childCount: 2,
          depth: 11,
        }),
      ),
      node(
        17,
        15,
        attr({
          id: "com.shizi.tool.p3:id/tobid_interstitial_skip_shade",
          vid: "tobid_interstitial_skip_shade",
          name: "android.view.View",
          clickable: true,
          left: 310,
          top: 588,
          right: 478,
          bottom: 662,
          width: 168,
          height: 74,
          index: 0,
          depth: 12,
        }),
      ),
      node(
        18,
        15,
        attr({
          id: "com.shizi.tool.p3:id/tobid_interstitial_skip_ll",
          vid: "tobid_interstitial_skip_ll",
          name: "android.widget.LinearLayout",
          clickable: true,
          left: 310,
          top: 588,
          right: 478,
          bottom: 662,
          width: 168,
          height: 74,
          childCount: 1,
          index: 1,
          depth: 12,
        }),
      ),
      node(
        19,
        18,
        attr({
          id: "com.shizi.tool.p3:id/tobid_interstitial_skip_text",
          vid: "tobid_interstitial_skip_text",
          name: "android.widget.TextView",
          text: "跳过｜2",
          left: 345,
          top: 606,
          right: 443,
          bottom: 644,
          width: 98,
          height: 38,
          index: 0,
          depth: 14,
        }),
      ),
      node(
        27,
        0,
        attr({
          id: "com.shizi.tool.p3:id/tobid_interstitial_cta_bt",
          vid: "tobid_interstitial_cta_bt",
          name: "android.widget.TextView",
          text: "浏览",
          clickable: true,
          left: 152,
          top: 2255,
          right: 1112,
          bottom: 2395,
          width: 960,
          height: 140,
          index: 2,
          depth: 7,
        }),
      ),
    ],
    {
      appId: "com.shizi.tool.p3",
      activityId: "com.windmill.sdk.widget.InterstitialView_4012003",
      screenWidth: 1264,
      screenHeight: 2780,
    },
  );
}
