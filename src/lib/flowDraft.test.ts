import { describe, expect, it } from "vitest";
import {
  buildFlowHelpPrompt,
  collectFlowDraftHardErrors,
  collectFlowStepTransitionHints,
  createFlowAppRuleDraft,
  formatFlowStepActionBadge,
  stringifyFlowRuleDraft,
} from "./flowDraft";
import { pickExistingNode, pickNodeAtPoint } from "./nodePicker";
import { generateRegionSelectorCandidates } from "./regionCandidates";
import { generateSelectorCandidates } from "./selectorStrategies";
import { normalizeSnapshot } from "./snapshotNormalize";
import { DEFAULT_RULE_SETTINGS } from "../data/ruleSettings";
import { validateAppRuleDraft } from "./gkdRuleValidation";
import { buildPresetSwipeDraft } from "./swipeExpression";
import type {
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import type { FlowRuleStep } from "../types/flowDraft";
import type { ClickPositionDraftConfig, RuleSettings } from "../types/ruleDraft";

describe("flow draft generation", () => {
  it("generates one local multi-step group with preKeys", () => {
    const first = buildSnapshot("com.demo.MainActivity", "展开");
    const second = buildSnapshot("com.demo.PanelActivity", "关闭");
    const third = buildSnapshot("com.demo.ResultActivity", "返回");
    const steps = [
      buildStep("step-1", "点展开", first, { x: 160, y: 330 }),
      buildStep("step-2", "点关闭", second, { x: 160, y: 330 }),
      buildStep("step-3", "点返回", third, { x: 160, y: 330 }),
    ];

    const draft = createFlowAppRuleDraft({
      flowName: "展开后关闭",
      flowDesc: "测试多步骤本地规则拼接",
      steps,
    });

    expect(draft).not.toBeNull();
    expect(draft?.groups).toHaveLength(1);
    expect(draft?.groups[0]).toMatchObject({
      name: "展开后关闭",
      desc: "测试多步骤本地规则拼接",
    });
    expect(draft?.groups[0].rules).toHaveLength(3);
    expect(draft?.groups[0].rules.map((rule) => rule.key)).toEqual([1, 2, 3]);
    expect(draft?.groups[0].rules.map((rule) => rule.name)).toEqual([
      "点展开",
      "点关闭",
      "点返回",
    ]);
    expect(draft?.groups[0].rules[0].preKeys).toBeUndefined();
    expect(draft?.groups[0].rules[1].preKeys).toEqual([1]);
    expect(draft?.groups[0].rules[2].preKeys).toEqual([1, 2]);
    expect(draft?.groups[0].rules.map((rule) => rule.activityIds)).toEqual([
      "com.demo.MainActivity",
      "com.demo.PanelActivity",
      "com.demo.ResultActivity",
    ]);
  });

  it("respects a user-supplied preKeys override on a later step", () => {
    const first = buildSnapshot("com.demo.MainActivity", "展开");
    const second = buildSnapshot("com.demo.PanelActivity", "关闭");
    const third = buildSnapshot("com.demo.ResultActivity", "返回");
    const step1 = buildStep("step-1", "点展开", first, { x: 160, y: 330 });
    const step2 = buildStep("step-2", "点关闭", second, { x: 160, y: 330 });
    const step3 = buildStep("step-3", "点返回", third, { x: 160, y: 330 });
    // 步骤 3 显式只依赖步骤 1(不依赖 2),覆盖默认线性全串 [1,2]
    step3.preKeys = [1];

    const draft = createFlowAppRuleDraft({
      flowName: "旁路第 2 步",
      flowDesc: "测试手动 preKeys 覆盖",
      steps: [step1, step2, step3],
    });

    expect(draft?.groups[0].rules.map((rule) => rule.preKeys)).toEqual([
      undefined,
      [1],
      [1],
    ]);
  });

  it("builds a flow help prompt that asks AI to generate a complete rule", () => {
    const steps = [
      buildStep(
        "step-1",
        "点展开",
        buildSnapshot("com.demo.MainActivity", "展开"),
        { x: 160, y: 330 },
      ),
      buildStep(
        "step-2",
        "点关闭",
        buildSnapshot("com.demo.PanelActivity", "关闭"),
        { x: 160, y: 330 },
      ),
    ];

    const prompt = buildFlowHelpPrompt({
      flowName: "展开后关闭",
      flowDesc: "用多个快照生成一组连续操作规则",
      steps,
    });

    expect(prompt).toContain("请根据下面的多快照流程信息生成完整的多步骤 GKD 规则");
    expect(prompt).toContain("这是一份求助 prompt");
    expect(prompt).toContain("preKeys");
    expect(prompt).toContain("步骤 1：点展开");
    expect(prompt).toContain("步骤 2：点关闭");
    expect(prompt).toContain("com.demo.PanelActivity");
    expect(prompt).not.toContain("本地生成的 JSON5 草稿仅作为参考");
    expect(prompt).not.toContain("当前步骤推荐候选");
    expect(prompt).not.toContain("当前步骤候选 selector");
    expect(prompt).toContain("流氓广告");
    expect(prompt).toContain("shade/mask/hotArea/click_area");
    expect(prompt).toContain("candidates 数量 2-4 个");
    expect(prompt).toContain("测试版 A");
    expect(prompt).toContain("测试反馈格式");
    expect(prompt).toContain("是否误触");
    expect(prompt).toContain("用户点击只是手指常点的大概区域");
    expect(prompt).toContain("同一可视区域可能有多个节点");
    expect(prompt).toContain("不要把当前 pickedNode 当成唯一正确目标");
    expect(prompt).toContain("- 当前步骤节点树摘要：");
    expect(prompt).toContain("#0 FrameLayout");
    expect(prompt).toContain("#1 Button");
    expect(prompt).not.toContain("请审查下面这个本地生成的多步骤 GKD 规则草稿");
  });

  it("omits per-step node trees when includeNodeTrees is false but keeps pick targets", () => {
    const steps = [
      buildStep(
        "step-1",
        "点展开",
        buildSnapshot("com.demo.MainActivity", "展开"),
        { x: 150, y: 340 },
      ),
      buildStep(
        "step-2",
        "点关闭",
        buildSnapshot("com.demo.PanelActivity", "关闭"),
        { x: 160, y: 330 },
      ),
    ];

    const prompt = buildFlowHelpPrompt({
      flowName: "展开后关闭",
      flowDesc: "",
      steps,
      includeNodeTrees: false,
    });

    // 不再内嵌每步节点树，改为流程级指引读导出文件
    expect(prompt).not.toContain("当前步骤节点树摘要");
    expect(prompt).toContain("不再内嵌各步骤的节点树");
    expect(prompt).toContain("导出文件");
    // 每步的元信息和点击目标保留
    expect(prompt).toContain("步骤 1：点展开");
    expect(prompt).toContain("步骤 2：点关闭");
    expect(prompt).toContain("用户点击的目标节点：");
    // 每步场景参数保留
    expect(prompt).toContain("- 场景参数：");
    expect(prompt).toContain("- groupName:");
  });

  it("labels each step scenario when stepScenarios is provided", () => {
    const steps = [
      buildStep(
        "step-1",
        "点展开",
        buildSnapshot("com.demo.MainActivity", "展开"),
        { x: 150, y: 340 },
      ),
    ];

    const prompt = buildFlowHelpPrompt({
      flowName: "展开",
      flowDesc: "",
      steps,
      stepScenarios: {
        "step-1": { label: "开屏广告", description: "打开应用后一段时间内出现" },
      },
    });

    expect(prompt).toContain("- 场景: 开屏广告（打开应用后一段时间内出现）");
    expect(prompt).toContain("- 场景参数：");
  });
});

function buildStep(
  id: string,
  title: string,
  snapshot: ReturnType<typeof normalizeSnapshot>,
  point: { x: number; y: number },
): FlowRuleStep {
  const pickResult = pickNodeAtPoint(snapshot, point);
  expect(pickResult).not.toBeNull();
  const candidates = generateSelectorCandidates({
    snapshot,
    ruleSettings: {
      ...DEFAULT_RULE_SETTINGS,
      activityIds: snapshot.activityId ?? "",
    },
    pickedNode: pickResult!.pickedNode,
    ancestors: pickResult!.ancestors,
    siblings: pickResult!.siblings,
    clickableAncestor: pickResult!.clickableAncestor,
    nearbyTextNodes: pickResult!.nearbyTextNodes,
  });

  return {
    id,
    title,
    note: `${title} 后等待界面自然变化`,
    delayNote: "仅作为 prompt 上下文，不保证强流程顺序",
    ruleSettings: DEFAULT_RULE_SETTINGS,
    scenarioId: "function",
    snapshot,
    pickResult,
    candidates,
    selectedCandidate: candidates[0],
  };
}

function buildSnapshot(activityId: string, buttonText: string) {
  const raw: RawGkdSnapshot = {
    id: 1,
    appId: "com.demo",
    activityId,
    screenWidth: 1080,
    screenHeight: 1920,
    isLandscape: false,
    appInfo: { id: "com.demo", name: "Demo" },
    nodes: [
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          id: `com.demo:id/${buttonText}`,
          vid: buttonText,
          name: "android.widget.Button",
          text: buttonText,
          clickable: true,
          left: 100,
          top: 300,
          right: 260,
          bottom: 380,
        }),
      ),
    ],
  };

  return normalizeSnapshot(raw, "blob://demo", `${buttonText} snapshot`);
}

function node(id: number, pid: number, nodeAttr: SnapshotNodeAttr): SnapshotNode {
  return {
    id,
    pid,
    idQf: null,
    textQf: null,
    attr: nodeAttr,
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
    bottom: 1920,
    width: (overrides.right ?? 1080) - (overrides.left ?? 0),
    height: (overrides.bottom ?? 1920) - (overrides.top ?? 0),
    childCount: 0,
    index: 0,
    depth: overrides.name === "android.widget.FrameLayout" ? 0 : 1,
    ...overrides,
  };
}

describe("swipe flow prompt", () => {
  it("全滑动流程注入滑动契约与轨迹，且不出现 clickCenter/@ 强制警示", () => {
    const first = buildStep(
      "step-1",
      "上滑翻页",
      buildSnapshot("com.demo.MainActivity", "展开"),
      { x: 160, y: 330 },
    );
    const second = buildStep(
      "step-2",
      "再上滑",
      buildSnapshot("com.demo.PanelActivity", "关闭"),
      { x: 160, y: 330 },
    );
    const swipeSettings = {
      ...DEFAULT_RULE_SETTINGS,
      action: "swipe",
      swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
    };
    first.ruleSettings = swipeSettings;
    second.ruleSettings = swipeSettings;

    const prompt = buildFlowHelpPrompt({
      flowName: "连续上滑",
      flowDesc: "连续划走两页",
      steps: [first, second],
    });

    expect(prompt).toContain("GKD v1.13+ 滑动规则硬约束");
    expect(prompt).toContain("swipeArg");
    expect(prompt).toContain("用户当前滑动轨迹参考");
    expect(prompt).toContain("按屏幕·上滑");
    expect(prompt).toContain("【滑动规则】");
    expect(prompt).not.toContain('必须显式设置 action: "clickCenter"');
    expect(prompt).not.toContain("必须用 @ 语法提升点击目标");
    expect(prompt).not.toContain('无安全可点击父容器时改用 action: "clickCenter"');
  });
});

describe("three-state mixed flow assembly, badges, transition hints and dual hard-error gate", () => {
  function buildPopupCardSnapshot(activityId: string) {
    const raw: RawGkdSnapshot = {
      id: 2,
      appId: "com.demo",
      activityId,
      screenWidth: 1080,
      screenHeight: 2400,
      isLandscape: false,
      appInfo: { id: "com.demo", name: "Demo" },
      nodes: [
        node(
          0,
          -1,
          attr({
            name: "android.widget.FrameLayout",
            childCount: 1,
            right: 1080,
            bottom: 2400,
          }),
        ),
        node(
          1,
          0,
          attr({
            id: "com.demo:id/popup_card",
            vid: "popup_card",
            name: "android.widget.FrameLayout",
            clickable: false,
            left: 140,
            top: 660,
            right: 940,
            bottom: 1620,
            childCount: 1,
            depth: 1,
          }),
        ),
        node(
          2,
          1,
          attr({
            id: "com.demo:id/popup_title",
            vid: "popup_title",
            name: "android.widget.TextView",
            text: "限时福利",
            clickable: false,
            left: 340,
            top: 720,
            right: 740,
            bottom: 800,
            depth: 2,
          }),
        ),
      ],
    };
    return normalizeSnapshot(raw, "blob://demo-popup", "popup snapshot");
  }

  function buildConfiguredStep(input: {
    id: string;
    title: string;
    snapshot: ReturnType<typeof normalizeSnapshot>;
    targetNodeId: number;
    ruleSettings: RuleSettings;
    preKeys?: number[];
  }): FlowRuleStep {
    const targetNode = input.snapshot.nodeById.get(input.targetNodeId)!;
    const pickResult = pickExistingNode(input.snapshot, targetNode);
    const candidates = generateRegionSelectorCandidates({
      snapshot: input.snapshot,
      ruleSettings: input.ruleSettings,
      pickResult,
    });
    expect(candidates.length).toBeGreaterThan(0);
    return {
      id: input.id,
      title: input.title,
      note: "",
      delayNote: "",
      ...(input.preKeys ? { preKeys: input.preKeys } : {}),
      ruleSettings: input.ruleSettings,
      scenarioId: "custom",
      snapshot: input.snapshot,
      pickResult,
      candidates,
      selectedCandidate: candidates[0],
    };
  }

  it("assembles mixed click + click-position + swipe steps at rule level with preKeys and strict validity", () => {
    const clickSnap = buildSnapshot("com.demo.EntryActivity", "进入");
    const popupSnap = buildPopupCardSnapshot("com.demo.PopupActivity");
    const feedSnap = buildSnapshot("com.demo.FeedActivity", "动态");

    const positionDraft: ClickPositionDraftConfig = {
      enabled: true,
      anchor: "node",
      position: {
        right: "-width * 0.0563",
        top: "-height * 0.0571",
      },
    };
    const swipeDraft = buildPresetSwipeDraft("up", "screen", 280);

    const step1 = buildConfiguredStep({
      id: "step-click",
      title: "普通点击入口",
      snapshot: clickSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.EntryActivity",
      },
    });
    const step2 = buildConfiguredStep({
      id: "step-offset",
      title: "偏移关闭弹窗",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.PopupActivity",
        positionDraft,
      },
    });
    const step3 = buildConfiguredStep({
      id: "step-swipe",
      title: "上滑跳过广告",
      snapshot: feedSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.FeedActivity",
        action: "swipe",
        actionDelay: 350,
        swipeDraft,
        // 即使历史残留启用态 positionDraft，切到 swipe 时也绝不可与 swipeArg 并存
        positionDraft,
      },
    });

    const draft = createFlowAppRuleDraft({
      flowName: "三态混排流程",
      flowDesc: "点击 + 偏移 + 滑动",
      steps: [step1, step2, step3],
    });

    expect(draft).not.toBeNull();
    const group = draft!.groups[0];
    // 绝不把 action / position / swipeArg 提升到规则组级
    expect(group.action).toBeUndefined();
    expect(group.position).toBeUndefined();
    expect(group.swipeArg).toBeUndefined();

    expect(group.rules).toHaveLength(3);
    expect(group.rules.map((r) => r.key)).toEqual([1, 2, 3]);
    expect(group.rules.map((r) => r.preKeys)).toEqual([undefined, [1], [1, 2]]);

    // 第 1 步：普通点击
    expect(group.rules[0].position).toBeUndefined();
    expect(group.rules[0].swipeArg).toBeUndefined();

    // 第 2 步：点击偏移（规则级 clickCenter + 干净无 null position，无 swipeArg）
    expect(group.rules[1].action).toBe("clickCenter");
    expect(group.rules[1].position).toEqual({
      right: "-width * 0.0563",
      top: "-height * 0.0571",
    });
    expect(group.rules[1].swipeArg).toBeUndefined();

    // 第 3 步：滑动（规则级 swipe + swipeArg，无 position）
    expect(group.rules[2].action).toBe("swipe");
    expect(group.rules[2].swipeArg).toBeDefined();
    expect(group.rules[2].position).toBeUndefined();

    // 严格校验通过且 JSON5 无 null 键
    const strict = validateAppRuleDraft(draft!, { strict: true });
    expect(strict.valid).toBe(true);
    expect(stringifyFlowRuleDraft(draft!)).not.toContain(": null");
    expect(collectFlowDraftHardErrors([step1, step2, step3], draft)).toEqual([]);
  });

  it("preserves legacy longClickCenter action and strips null keys in offset step position", () => {
    const popupSnap = buildPopupCardSnapshot("com.demo.PopupActivity");
    const step = buildConfiguredStep({
      id: "step-long-offset",
      title: "长按偏移",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.PopupActivity",
        action: "longClickCenter",
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { left: "width * 0.5", top: "height * 0.5" },
        },
      },
    });
    // 模拟历史规则残留 null 键与误带的 swipeArg
    step.selectedCandidate = {
      ...step.selectedCandidate!,
      rule: {
        ...step.selectedCandidate!.rule,
        action: "longClickCenter",
        position: {
          left: "width * 0.5",
          top: "height * 0.5",
          right: null as unknown as undefined,
        },
        swipeArg: {
          start: { x: "screenWidth * 0.5", y: "screenHeight * 0.7" },
          end: { x: "screenWidth * 0.5", y: "screenHeight * 0.3" },
          duration: 280,
        },
      },
    };

    const draft = createFlowAppRuleDraft({
      flowName: "存量长按偏移",
      steps: [step],
    });
    expect(draft).not.toBeNull();
    const rule = draft!.groups[0].rules[0];
    expect(rule.action).toBe("longClickCenter");
    expect(rule.position).toEqual({ left: "width * 0.5", top: "height * 0.5" });
    expect("right" in (rule.position as Record<string, unknown>)).toBe(false);
    expect(rule.swipeArg).toBeUndefined();
    expect(validateAppRuleDraft(draft!, { strict: true }).valid).toBe(true);
  });

  it("formats three-state flow step action badges concisely", () => {
    const clickSnap = buildSnapshot("com.demo.EntryActivity", "进入");
    const popupSnap = buildPopupCardSnapshot("com.demo.PopupActivity");

    const clickStep = buildConfiguredStep({
      id: "s1",
      title: "点击",
      snapshot: clickSnap,
      targetNodeId: 1,
      ruleSettings: { ...DEFAULT_RULE_SETTINGS },
    });
    const nodeOffsetStep = buildConfiguredStep({
      id: "s2",
      title: "节点偏移",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { right: "-width * 0.0563", top: "-height * 0.0571" },
        },
      },
    });
    const screenOffsetStep = buildConfiguredStep({
      id: "s3",
      title: "屏幕偏移",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        positionDraft: {
          enabled: true,
          anchor: "screen",
          position: { x: "screenWidth * 0.8981", y: "screenHeight * 0.2742" },
        },
      },
    });
    const swipeStep = buildConfiguredStep({
      id: "s4",
      title: "上滑",
      snapshot: clickSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        action: "swipe",
        swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
      },
    });
    const brokenOffsetStep: FlowRuleStep = {
      ...nodeOffsetStep,
      id: "s5",
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { left: "width ** 2" },
        },
      },
    };

    expect(formatFlowStepActionBadge(clickStep)).toEqual({
      kind: "click",
      label: "点击",
      isSwipe: false,
      isPosition: false,
    });
    expect(formatFlowStepActionBadge(nodeOffsetStep)).toEqual({
      kind: "position",
      label: "偏移 · 右外 5.6%, 上外 5.7%",
      isSwipe: false,
      isPosition: true,
    });
    expect(formatFlowStepActionBadge(screenOffsetStep)).toEqual({
      kind: "position",
      label: "偏移 · 按屏幕 89.8%, 27.4%",
      isSwipe: false,
      isPosition: true,
    });
    expect(formatFlowStepActionBadge(swipeStep)).toEqual({
      kind: "swipe",
      label: "滑动 · 上滑 280ms",
      isSwipe: true,
      isPosition: false,
    });
    expect(formatFlowStepActionBadge(brokenOffsetStep)).toEqual({
      kind: "position",
      label: "偏移 · 坐标待修正",
      isSwipe: false,
      isPosition: true,
    });
  });

  it("emits transition delay hints when a step follows swipe or click-position with unset or low actionDelay", () => {
    const clickSnap = buildSnapshot("com.demo.EntryActivity", "进入");
    const popupSnap = buildPopupCardSnapshot("com.demo.PopupActivity");

    const step1Offset = buildConfiguredStep({
      id: "step-1",
      title: "偏移关弹窗",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { right: "-width * 0.0563", top: "-height * 0.0571" },
        },
      },
    });
    const step2ClickNoDelay = buildConfiguredStep({
      id: "step-2",
      title: "点确认",
      snapshot: clickSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        actionDelay: null,
      },
    });
    const step3Swipe = buildConfiguredStep({
      id: "step-3",
      title: "上滑翻页",
      snapshot: clickSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        action: "swipe",
        swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
      },
    });
    const step4ClickLowDelay = buildConfiguredStep({
      id: "step-4",
      title: "低延迟点击",
      snapshot: clickSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        actionDelay: 120,
      },
    });
    const step5ClickWithEnoughDelay = buildConfiguredStep({
      id: "step-5",
      title: "充足延迟点击",
      snapshot: clickSnap,
      targetNodeId: 1,
      preKeys: [3],
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        actionDelay: 400,
      },
    });

    const hints = collectFlowStepTransitionHints([
      step1Offset,
      step2ClickNoDelay,
      step3Swipe,
      step4ClickLowDelay,
      step5ClickWithEnoughDelay,
    ]);

    expect(hints).toHaveLength(2);
    expect(hints[0]).toMatchObject({
      stepId: "step-2",
      stepIndex: 1,
      previousStepId: "step-1",
      previousStepIndex: 0,
      previousActionKind: "position",
      currentActionDelay: null,
      recommendedActionDelayMs: 300,
    });
    expect(hints[0].message).toContain("actionDelay");

    expect(hints[1]).toMatchObject({
      stepId: "step-4",
      stepIndex: 3,
      previousStepId: "step-3",
      previousStepIndex: 2,
      previousActionKind: "swipe",
      currentActionDelay: 120,
      recommendedActionDelayMs: 400,
    });
    expect(hints[1].message).toContain("120ms");
    expect(hints[1].message).toContain("actionDelay");
  });

  it("blocks out-of-bounds offset steps through dual hard-error gating", () => {
    const popupSnap = buildPopupCardSnapshot("com.demo.PopupActivity");
    const oobStep = buildConfiguredStep({
      id: "step-oob",
      title: "越界偏移",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.PopupActivity",
        positionDraft: {
          enabled: true,
          anchor: "screen",
          position: { x: "screenWidth * 1.25", y: "screenHeight * 0.5" },
        },
      },
    });
    const draft = createFlowAppRuleDraft({
      flowName: "越界流程",
      steps: [oobStep],
    });
    const errors = collectFlowDraftHardErrors([oobStep], draft);
    expect(errors.length).toBeGreaterThan(0);
    expect(errors.some((msg) => msg.includes("越界"))).toBe(true);
  });

  it("prefers fresh positionDraft over stale candidateRule.position during flow assembly", () => {
    const popupSnap = buildPopupCardSnapshot("com.demo.PopupActivity");
    const baseStep = buildConfiguredStep({
      id: "step-stale-candidate",
      title: "更新后偏移",
      snapshot: popupSnap,
      targetNodeId: 1,
      ruleSettings: {
        ...DEFAULT_RULE_SETTINGS,
        activityIds: "com.demo.PopupActivity",
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { left: "width * 0.1", top: "height * 0.1" },
        },
      },
    });
    // 模拟用户拖动准星更新了 ruleSettings.positionDraft，但 selectedCandidate.rule.position 还是旧值
    const updatedStep: FlowRuleStep = {
      ...baseStep,
      ruleSettings: {
        ...baseStep.ruleSettings,
        positionDraft: {
          enabled: true,
          anchor: "node",
          position: { right: "-width * 0.0563", top: "-height * 0.0571" },
        },
      },
    };
    const badge = formatFlowStepActionBadge(updatedStep);
    expect(badge.label).toBe("偏移 · 右外 5.6%, 上外 5.7%");

    const draft = createFlowAppRuleDraft({
      flowName: "最新坐标优先流程",
      steps: [updatedStep],
    });
    expect(draft?.groups[0].rules[0].position).toEqual({
      right: "-width * 0.0563",
      top: "-height * 0.0571",
    });
  });
});
