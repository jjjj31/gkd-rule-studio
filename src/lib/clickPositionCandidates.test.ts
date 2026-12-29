import { describe, expect, it } from "vitest";
import { DEFAULT_RULE_SETTINGS } from "../data/ruleSettings";
import type {
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import type { RuleSettings } from "../types/ruleDraft";
import { applyActionPlanToRule, buildActionPlan } from "./actionPlan";
import { isClickPositionEnabled } from "./clickPosition";
import {
  parseCustomScenario,
  resolveCustomScenarioSettings,
} from "./customScenario";
import { validateAppRuleDraft } from "./gkdRuleValidation";
import { pickExistingNode } from "./nodePicker";
import {
  generateRegionSelectorCandidates,
  reapplyPositionDraftToCandidates,
} from "./regionCandidates";
import { scoreCandidate } from "./riskScoring";
import { createAppRuleDraft } from "./ruleDraft";
import { normalizeSnapshot } from "./snapshotNormalize";

describe("local click-position candidate generation, scoring split, and exporter", () => {
  it("generates low-risk, anchor-locked, visibleToUser rule-level clickCenter + position for Issue #17 Kuaishou modal card", () => {
    const snapshot = buildKuaishouModalSnapshot();
    const cardNode = snapshot.nodeById.get(2)!;
    const pick = pickExistingNode(snapshot, cardNode);
    const settings: RuleSettings = {
      ...DEFAULT_RULE_SETTINGS,
      groupName: "弹窗广告",
      activityIds: "com.demo.modal.TaskCenterActivity",
      matchTime: 10000,
      actionMaximum: 1,
      actionCd: 1200,
      resetMatch: "activity",
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: {
          right: "-width * 0.0563",
          top: "-height * 0.0571",
        },
      },
    };

    expect(isClickPositionEnabled(settings)).toBe(true);
    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: settings,
      pickResult: pick,
    });
    expect(candidates.length).toBeGreaterThan(0);

    // No @ elevation strategies emitted
    const forbiddenStrategies = new Set([
      "clickableAncestorFallback",
      "clickParentDirectChildText",
      "clickParentByChildIdVid",
      "adContainerSkipFallback",
    ]);
    expect(
      candidates.some((c) => forbiddenStrategies.has(c.strategyName)),
    ).toBe(false);

    const top = candidates[0];
    expect(top.validation.clickNodes.map((n) => n.id)).toEqual([2]);
    expect(top.rule.matches.join(" && ")).toContain("visibleToUser=true");
    expect(top.rule.action).toBe("clickCenter");
    expect(top.rule.position).toEqual({
      right: "-width * 0.0563",
      top: "-height * 0.0571",
    });
    expect(top.risk.level).toBe("low");
    expect(top.risk.finalScore).toBeGreaterThanOrEqual(85);
    expect(
      top.riskNotes.some((n) => n.includes("避免 clickNode 无效")),
    ).toBe(false);
    expect(top.debugAdvice.join(" ")).toContain("轨迹提示");
    expect(
      top.risk.items.some((i) => i.reason.includes("锚点节点")),
    ).toBe(true);
    expect(
      top.risk.items.some((i) => i.reason.includes("点击目标")),
    ).toBe(false);

    const appDraft = createAppRuleDraft(snapshot, top, candidates);
    const group = appDraft.groups[0];
    const rule = group.rules[0];
    expect(group.action).toBeUndefined();
    expect(group.position).toBeUndefined();
    expect(rule.action).toBe("clickCenter");
    expect(rule.position).toEqual({
      right: "-width * 0.0563",
      top: "-height * 0.0571",
    });
    expect(validateAppRuleDraft(appDraft, { strict: true }).valid).toBe(true);
  });

  it("does not let clickable visual-stack siblings steal rank 0 from the chosen non-clickable anchor", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.TextView",
          text: "弹窗标题",
          clickable: false,
          left: 200,
          top: 400,
          right: 600,
          bottom: 480,
          width: 400,
          height: 80,
          depth: 1,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          id: "com.demo.modal:id/skip_btn",
          vid: "skip_btn",
          name: "android.widget.Button",
          clickable: true,
          left: 200,
          top: 400,
          right: 600,
          bottom: 480,
          width: 400,
          height: 80,
          depth: 1,
          index: 1,
        }),
      ),
    ]);
    const textNode = snapshot.nodeById.get(1)!;
    const pick = pickExistingNode(snapshot, textNode);
    const settings: RuleSettings = {
      ...DEFAULT_RULE_SETTINGS,
      activityIds: "com.demo.modal.TaskCenterActivity",
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: { right: "-width * 0.1", top: "height * 0.5" },
      },
    };

    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: settings,
      pickResult: pick,
    });
    expect(candidates[0].validation.clickNodes.map((n) => n.id)).toEqual([1]);
    expect(candidates[0].rule.action).toBe("clickCenter");
    expect(candidates[0].rule.position).toEqual({
      right: "-width * 0.1",
      top: "height * 0.5",
    });
  });

  it("allows visibleNodeFallback on an anonymous non-clickable anchor even when a clickable ancestor exists", () => {
    const snapshot = buildSnapshot([
      node(
        0,
        -1,
        attr({
          name: "android.widget.FrameLayout",
          clickable: true,
          left: 0,
          top: 0,
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          childCount: 2,
          depth: 0,
        }),
      ),
      node(
        1,
        0,
        attr({
          name: "android.view.View",
          clickable: false,
          left: 100,
          top: 300,
          right: 900,
          bottom: 900,
          width: 800,
          height: 600,
          childCount: 0,
          depth: 1,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          name: "android.view.View",
          clickable: false,
          left: 100,
          top: 1000,
          right: 900,
          bottom: 1600,
          width: 800,
          height: 600,
          childCount: 0,
          depth: 1,
          index: 1,
        }),
      ),
    ]);
    const pick = pickExistingNode(snapshot, snapshot.nodeById.get(1)!);
    expect(pick.clickableAncestor?.id).toBe(0);

    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.modal.TaskCenterActivity",
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { right: "width * 0.08", top: "height * 0.1" },
        },
      },
      pickResult: pick,
    });
    expect(
      candidates.some((c) => c.strategyName === "visibleNodeFallback"),
    ).toBe(true);
    expect(
      candidates.some((c) => c.strategyName === "clickableAncestorFallback"),
    ).toBe(false);
  });

  it("keeps heavy high-risk penalty and guidance on bare fullscreen ViewGroup anchor", () => {
    const snapshot = buildSnapshot([
      node(
        0,
        -1,
        attr({
          name: "android.widget.FrameLayout",
          left: 0,
          top: 0,
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          childCount: 1,
          depth: 0,
        }),
      ),
      node(
        1,
        0,
        attr({
          name: "android.view.ViewGroup",
          clickable: false,
          left: 0,
          top: 0,
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          childCount: 0,
          depth: 1,
        }),
      ),
    ]);
    const pick = pickExistingNode(snapshot, snapshot.nodeById.get(1)!);
    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.modal.TaskCenterActivity",
        actionCd: 1200,
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { right: "width * 0.088", top: "width * 0.5593" },
        },
      },
      pickResult: pick,
    });

    const top = candidates[0];
    expect(top.validation.clickNodes.map((n) => n.id)).toEqual([1]);
    expect(top.risk.level).toBe("high");
    expect(top.risk.finalScore).toBeLessThan(50);
    expect(
      top.risk.items.some(
        (item) =>
          item.value <= -24 &&
          (item.reason.includes("+ 加特征") || item.reason.includes("弹窗卡片")),
      ),
    ).toBe(true);
  });

  it("penalizes offset landing on dangerous CTA button while not falsely penalizing anchor node itself", () => {
    const snapshot = buildKuaishouModalSnapshot();
    const cardPick = pickExistingNode(snapshot, snapshot.nodeById.get(2)!);
    const baseSettings: RuleSettings = {
      ...DEFAULT_RULE_SETTINGS,
      groupName: "弹窗广告",
      activityIds: "com.demo.modal.TaskCenterActivity",
      matchTime: 10000,
      actionMaximum: 1,
      actionCd: 1200,
      resetMatch: "activity",
      positionDraft: {
        enabled: true,
        anchor: "node",
        // Evaluates to (540, 1450), hitting node #4 TextView("立即下载")
        position: { left: "width * 0.5", bottom: "height * 0.1939" },
      },
    };

    const dangerousCandidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: baseSettings,
      pickResult: cardPick,
    });
    const dangerousTop = dangerousCandidates[0];
    expect(dangerousTop.risk.level).toBe("high");
    expect(dangerousTop.risk.finalScore).toBe(0);
    expect(dangerousTop.actionPlan.rankAdjustment).toBeLessThanOrEqual(-60);
    expect(
      dangerousTop.risk.items.some(
        (item) => item.label === "落点危险 CTA" && item.value === -90,
      ),
    ).toBe(true);
    expect(
      dangerousTop.risk.items.some(
        (item) =>
          item.label === "落点命中危险 CTA 或广告热区" && item.value === -40,
      ),
    ).toBe(true);

    // Anchoring on node #4 ("立即下载") itself while offsetting outside onto safe blank area (985, 604)
    // should NOT suffer dangerous CTA penalty for the anchor text!
    const downloadAnchorPick = pickExistingNode(snapshot, snapshot.nodeById.get(4)!);
    const safeFromDownloadAnchor = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...baseSettings,
        positionDraft: {
          enabled: true,
          anchor: "screen",
          position: { x: "screenWidth * 0.912", y: "screenHeight * 0.2517" },
        },
      },
      pickResult: downloadAnchorPick,
    });
    const safeTop = safeFromDownloadAnchor[0];
    expect(
      safeTop.risk.items.some((item) => item.label.includes("危险 CTA")),
    ).toBe(false);
    expect(safeTop.actionPlan.rankAdjustment).toBeGreaterThan(-60);
  });

  it("penalizes incompatible clickNode + position action conflict in scoreCandidate", () => {
    const snapshot = buildKuaishouModalSnapshot();
    const card = snapshot.nodeById.get(2)!;
    const risk = scoreCandidate({
      baseScore: 96,
      snapshot,
      plan: {
        kind: "simple",
        selector: {
          conditions: [
            { attr: "vid", op: "eq", value: "dialog_card" },
            { attr: "visibleToUser", op: "eq", value: true },
          ],
        },
      },
      rule: {
        key: 0,
        matches: ['[vid="dialog_card"][visibleToUser=true]'],
        activityIds: "com.demo.modal.TaskCenterActivity",
        action: "clickNode",
        position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      },
      validation: {
        hitCount: 1,
        clickNodes: [card],
        supportNodes: [],
        status: "satisfied",
      },
    });
    expect(risk.level).toBe("high");
    expect(
      risk.items.some(
        (item) =>
          item.value === -50 &&
          (item.label.includes("冲突") || item.reason.includes("clickNode")),
      ),
    ).toBe(true);
  });

  it("preserves longClickCenter and prevents findWebViewActionCandidate from dropping position", () => {
    const snapshot = buildKuaishouModalSnapshot();
    const card = snapshot.nodeById.get(2)!;
    const plan = {
      kind: "simple" as const,
      selector: {
        conditions: [
          { attr: "vid" as const, op: "eq" as const, value: "dialog_card" },
          { attr: "visibleToUser" as const, op: "eq" as const, value: true },
        ],
      },
    };
    const settings: RuleSettings = {
      ...DEFAULT_RULE_SETTINGS,
      activityIds: "com.demo.modal.TaskCenterActivity",
      action: "longClickCenter",
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      },
    };
    const actionPlan = buildActionPlan({
      snapshot,
      pickedNode: card,
      plan,
      validation: { hitCount: 1, clickNodes: [card], supportNodes: [] },
      strategyName: "stableResourceSemantic",
      ruleSettings: settings,
    });
    expect(actionPlan.action).toBe("longClickCenter");
    expect(actionPlan.position).toEqual({
      right: "-width * 0.0563",
      top: "-height * 0.0571",
    });

    const applied = applyActionPlanToRule(
      { key: 0, matches: ['[vid="dialog_card"][visibleToUser=true]'] },
      actionPlan,
    );
    expect(applied.action).toBe("longClickCenter");
    expect(applied.position).toEqual(actionPlan.position);

    const primaryCandidate = {
      id: "stable-0",
      strategyName: "stableResourceSemantic" as const,
      title: "稳定资源",
      plan,
      rule: applied,
      actionPlan,
      groupName: "弹窗广告",
      baseScore: 98,
      validation: {
        hitCount: 1,
        clickNodes: [card],
        supportNodes: [],
        status: "satisfied" as const,
      },
      risk: scoreCandidate({
        baseScore: 98,
        snapshot,
        plan,
        rule: applied,
        validation: {
          hitCount: 1,
          clickNodes: [card],
          supportNodes: [],
          status: "satisfied",
        },
      }),
      riskNotes: actionPlan.riskNotes,
      debugAdvice: actionPlan.debugAdvice,
      debugReasons: [],
    };
    const webViewFallback = {
      ...primaryCandidate,
      id: "ad-fallback-1",
      strategyName: "adContainerSkipFallback" as const,
      rule: {
        key: 0,
        matches: ['[vid="ad_container"] >> [text^="跳过"]'],
        action: "clickCenter",
        actionDelay: 2500,
        matchRoot: true,
      },
      actionPlan: {
        ...actionPlan,
        action: "clickCenter",
        actionDelay: 2500,
        matchRoot: true,
        position: undefined,
      },
    };
    const draft = createAppRuleDraft(snapshot, primaryCandidate, [webViewFallback]);
    expect(draft.groups[0].rules).toHaveLength(1);
    expect(draft.groups[0].rules[0].position).toEqual(applied.position);
    expect(draft.groups[0].rules[0].action).toBe("longClickCenter");
  });

  it("keeps reapplyPositionDraftToCandidates consistent with full regeneration and isolates click cache", () => {
    const snapshot = buildKuaishouModalSnapshot();
    const pick = pickExistingNode(snapshot, snapshot.nodeById.get(2)!);
    const safeSettings: RuleSettings = {
      ...DEFAULT_RULE_SETTINGS,
      groupName: "弹窗广告",
      activityIds: "com.demo.modal.TaskCenterActivity",
      matchTime: 10000,
      actionMaximum: 1,
      actionCd: 1200,
      resetMatch: "activity",
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: { right: "-width * 0.0563", top: "-height * 0.0571" },
      },
    };
    const dangerousSettings: RuleSettings = {
      ...safeSettings,
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: { left: "width * 0.5", bottom: "height * 0.1939" },
      },
    };
    const invalidSettings: RuleSettings = {
      ...safeSettings,
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: { left: "width * 0.5" },
      },
    };

    const safeCandidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: safeSettings,
      pickResult: pick,
    });
    const reappliedDangerous = reapplyPositionDraftToCandidates({
      candidates: safeCandidates,
      snapshot,
      ruleSettings: dangerousSettings,
    });
    const freshDangerous = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: dangerousSettings,
      pickResult: pick,
    });

    const freshById = new Map(freshDangerous.map((c) => [c.id, c]));
    for (const patched of reappliedDangerous) {
      const fresh = freshById.get(patched.id);
      expect(fresh).toBeDefined();
      expect(patched.rule).toEqual(fresh!.rule);
      expect(patched.actionPlan).toEqual(fresh!.actionPlan);
      expect(patched.risk).toEqual(fresh!.risk);
      expect(patched.riskNotes).toEqual(fresh!.riskNotes);
    }

    // Invalid positionDraft clears rule.position & actionPlan.position
    const reappliedInvalid = reapplyPositionDraftToCandidates({
      candidates: safeCandidates,
      snapshot,
      ruleSettings: invalidSettings,
    });
    expect(reappliedInvalid[0].rule.position).toBeUndefined();
    expect(reappliedInvalid[0].actionPlan.position).toBeUndefined();
    expect(
      reappliedInvalid[0].riskNotes.some((n) => n.includes("点击偏移草稿尚不完整")),
    ).toBe(true);

    // Turning off positionDraft.enabled does NOT leak position from cache
    const normalClick = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...safeSettings,
        positionDraft: {
          ...safeSettings.positionDraft!,
          enabled: false,
        },
      },
      pickResult: pick,
    });
    expect(normalClick[0].rule.position).toBeUndefined();
  });

  it("parses, normalizes, and resolves optional positionDraft in custom scenarios without breaking omitted cases", () => {
    const snapshot = buildKuaishouModalSnapshot();

    const structured = parseCustomScenario(
      `{
        name: '弹窗外偏移关闭',
        groupName: '弹窗广告',
        activityIds: 'current',
        matchTime: 10000,
        actionMaximum: 1,
        actionCd: 1200,
        resetMatch: 'activity',
        positionDraft: {
          enabled: true,
          anchor: 'node',
          position: { right: '-width * 0.0563', top: '-height * 0.0571', left: null },
        },
      }`,
      null,
      "兜底",
    );
    expect(structured.settings.action).toBe("clickCenter");
    expect(structured.settings.positionDraft).toEqual({
      enabled: true,
      anchor: "node",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });
    const resolvedCurrent = resolveCustomScenarioSettings(structured, snapshot);
    expect(resolvedCurrent.activityIds).toBe("com.demo.modal.TaskCenterActivity");
    expect(resolvedCurrent.positionDraft).toEqual(structured.settings.positionDraft);

    const disabledDraft = parseCustomScenario(
      `{
        name: '暂存关闭态偏移',
        activityIds: 'empty',
        positionDraft: {
          enabled: false,
          anchor: 'node',
          position: { right: '-width * 0.0563', top: '-height * 0.0571' },
        },
      }`,
      null,
      "兜底",
    );
    expect(disabledDraft.settings.action).toBeUndefined();
    expect(disabledDraft.settings.positionDraft).toEqual({
      enabled: false,
      anchor: "node",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });

    const shorthand = parseCustomScenario(
      `{
        name: '屏幕比例长按偏移',
        activityIds: 'empty',
        action: 'longClickCenter',
        position: { x: 'screenWidth * 0.8981', y: 'screenHeight * 0.2742' },
      }`,
      null,
      "兜底",
    );
    expect(shorthand.settings.action).toBe("longClickCenter");
    expect(shorthand.settings.positionDraft).toEqual({
      enabled: true,
      anchor: "screen",
      position: { x: "screenWidth * 0.8981", y: "screenHeight * 0.2742" },
    });

    const invalid = parseCustomScenario(
      `{
        name: '非法偏移忽略',
        activityIds: 'empty',
        positionDraft: {
          enabled: true,
          anchor: 'node',
          position: { left: 'width ** 2' },
        },
      }`,
      null,
      "兜底",
    );
    expect("positionDraft" in invalid.settings).toBe(false);

    const plain = parseCustomScenario(
      `{ name: '普通点击', activityIds: 'empty' }`,
      null,
      "兜底",
    );
    expect("positionDraft" in plain.settings).toBe(false);
  });

  it("refreshes bare-fullscreen-anchor risk notes when extra features are added and removed", () => {
    const snapshot = buildKuaishouModalSnapshot();
    const fullscreenNode = snapshot.nodeById.get(1)!;
    const titleFeatureNode = snapshot.nodeById.get(3)!;
    const pick = pickExistingNode(snapshot, fullscreenNode);
    const offsetSettings: RuleSettings = {
      ...DEFAULT_RULE_SETTINGS,
      activityIds: snapshot.activityId!,
      positionDraft: {
        enabled: true,
        anchor: "node",
        position: { right: "width * 0.088", top: "width * 0.148" },
      },
    };

    const bareCandidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: offsetSettings,
      pickResult: pick,
    });
    const bareAnchor = bareCandidates.find(
      (c) => c.validation.clickNodes[0]?.id === fullscreenNode.id && c.rule.matches.length === 1,
    );
    expect(bareAnchor).toBeDefined();
    expect(bareAnchor!.riskNotes.some((n) => n.includes("裸大容器锚点"))).toBe(true);
    expect(bareAnchor!.actionPlan.riskNotes.some((n) => n.includes("裸大容器锚点"))).toBe(true);

    const withFeature = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: offsetSettings,
      pickResult: pick,
      extraFeatureNodes: [titleFeatureNode],
    });
    const featuredAnchor = withFeature.find((c) => c.id === bareAnchor!.id);
    expect(featuredAnchor).toBeDefined();
    expect(featuredAnchor!.rule.matches.length).toBeGreaterThan(1);
    expect(featuredAnchor!.riskNotes.some((n) => n.includes("裸大容器锚点"))).toBe(false);
    expect(featuredAnchor!.actionPlan.riskNotes.some((n) => n.includes("裸大容器锚点"))).toBe(false);

    // 清空特征后若仍为裸大容器，应重新包含裸大容器锚点提示
    const afterCleared = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: offsetSettings,
      pickResult: pick,
      extraFeatureNodes: [],
    });
    const clearedAnchor = afterCleared.find((c) => c.id === bareAnchor!.id);
    expect(clearedAnchor).toBeDefined();
    expect(clearedAnchor!.riskNotes.some((n) => n.includes("裸大容器锚点"))).toBe(true);
  });
});

function buildKuaishouModalSnapshot() {
  return buildSnapshot([
    node(
      0,
      -1,
      attr({
        name: "android.widget.FrameLayout",
        left: 0,
        top: 0,
        right: 1080,
        bottom: 2400,
        width: 1080,
        height: 2400,
        childCount: 1,
        depth: 0,
      }),
    ),
    node(
      1,
      0,
      attr({
        name: "android.view.ViewGroup",
        clickable: true,
        left: 0,
        top: 0,
        right: 1080,
        bottom: 2400,
        width: 1080,
        height: 2400,
        childCount: 2,
        depth: 1,
      }),
    ),
    node(
      2,
      1,
      attr({
        name: "android.view.ViewGroup",
        clickable: false,
        left: 140,
        top: 660,
        right: 940,
        bottom: 1640,
        width: 800,
        height: 980,
        childCount: 2,
        depth: 2,
        index: 0,
      }),
    ),
    node(
      3,
      2,
      attr({
        name: "android.widget.TextView",
        text: "限时邀1位好友立得",
        clickable: false,
        left: 240,
        top: 760,
        right: 840,
        bottom: 840,
        width: 600,
        height: 80,
        depth: 3,
        index: 0,
      }),
    ),
    node(
      4,
      2,
      attr({
        name: "android.widget.TextView",
        text: "立即下载",
        clickable: true,
        left: 240,
        top: 1380,
        right: 840,
        bottom: 1520,
        width: 600,
        height: 140,
        depth: 3,
        index: 1,
      }),
    ),
    node(
      5,
      1,
      attr({
        id: "com.demo.modal:id/ad_click_area",
        vid: "ad_click_area",
        name: "android.view.View",
        clickable: true,
        left: 200,
        top: 1900,
        right: 880,
        bottom: 2120,
        width: 680,
        height: 220,
        depth: 2,
        index: 1,
      }),
    ),
  ]);
}

function buildSnapshot(nodes: SnapshotNode[]) {
  const raw: RawGkdSnapshot = {
    id: 801,
    appId: "com.demo.modal",
    activityId: "com.demo.modal.TaskCenterActivity",
    screenWidth: 1080,
    screenHeight: 2400,
    isLandscape: false,
    appInfo: { id: "com.demo.modal", name: "Demo Modal" },
    nodes,
  };
  return normalizeSnapshot(raw, "blob://demo", "kuaishou-modal");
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
