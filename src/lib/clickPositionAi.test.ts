import JSON5 from "json5";
import { describe, expect, it } from "vitest";
import { DEFAULT_RULE_SETTINGS } from "../data/ruleSettings";
import type { RawGkdSnapshot, SnapshotNodeAttr } from "../types/gkdSnapshot";
import type { RuleSettings } from "../types/ruleDraft";
import type { FlowRuleStep } from "../types/flowDraft";
import {
  AI_POSITION_RULE_CONTRACT,
  AI_POSITION_RULE_EXAMPLE,
  AI_RULE_OUTPUT_CONTRACT,
  AI_RULE_OUTPUT_EXAMPLE,
  AI_SWIPE_RULE_CONTRACT,
  AI_SWIPE_RULE_EXAMPLE,
  getAiRuleOutputContract,
  getAiRuleOutputExample,
} from "./aiRuleContract";
import {
  assessAiAutoRepairNeed,
  buildAiStaticFailurePrompt,
  deduplicateCandidatesByRule,
  rerankAiCandidates,
  verifyAiCandidates,
} from "./aiCandidateVerification";
import {
  buildAiBatchFeedbackMessages,
  buildAiGenerateMessages,
  buildExternalFeedbackPrompt,
  collectCandidatePositionSummaries,
  compactPromptForAi,
  formatFeedbackHistoryForPrompt,
  overrideAiCandidatePosition,
  restoreAiCandidatePosition,
  type AiRuleCandidate,
} from "./aiModel";
import {
  POSITION_FEEDBACK_OPTIONS,
  POSITION_TRAIL_HINT,
  isPositionCoordOrTimingFeedback,
  isPositionTriggerOrAnchorFeedback,
} from "./authoringFeedback";
import {
  formatFewShotExamples,
  getDistilledFewShotLibrary,
  retrieveOnDeviceFewShot,
} from "./fewShotRetrieval";
import { buildFlowHelpPrompt } from "./flowDraft";
import { validateAppRuleDraft } from "./gkdRuleValidation";
import { buildHelpPrompt } from "./helpPrompt";
import { pickExistingNode } from "./nodePicker";
import { normalizeSnapshot } from "./snapshotNormalize";

function makeAttr(
  overrides: Partial<SnapshotNodeAttr> & {
    name: string;
    left: number;
    top: number;
    right: number;
    bottom: number;
    width: number;
    height: number;
    childCount: number;
    index: number;
    depth: number;
  },
): SnapshotNodeAttr {
  return {
    id: null,
    vid: null,
    text: null,
    desc: null,
    clickable: false,
    focusable: false,
    checkable: false,
    checked: false,
    editable: false,
    longClickable: false,
    visibleToUser: true,
    ...overrides,
  };
}

function buildModalSnapshot(appId = "com.demo.modal") {
  const raw: RawGkdSnapshot = {
    id: 901,
    appId,
    activityId: `${appId}.TaskCenterActivity`,
    screenWidth: 1080,
    screenHeight: 2400,
    isLandscape: false,
    appInfo: { id: appId, name: "Demo Modal" },
    nodes: [
      {
        id: 0,
        pid: -1,
        idQf: false,
        textQf: false,
        attr: makeAttr({
          name: "android.widget.FrameLayout",
          clickable: false,
          visibleToUser: true,
          left: 0,
          top: 0,
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          childCount: 1,
          index: 0,
          depth: 0,
        }),
      },
      {
        id: 1,
        pid: 0,
        idQf: false,
        textQf: false,
        attr: makeAttr({
          name: "android.view.ViewGroup",
          clickable: true,
          visibleToUser: true,
          left: 0,
          top: 0,
          right: 1080,
          bottom: 2400,
          width: 1080,
          height: 2400,
          childCount: 2,
          index: 0,
          depth: 1,
        }),
      },
      {
        id: 2,
        pid: 1,
        idQf: false,
        textQf: false,
        attr: makeAttr({
          name: "android.view.ViewGroup",
          clickable: false,
          visibleToUser: true,
          left: 140,
          top: 660,
          right: 940,
          bottom: 1640,
          width: 800,
          height: 980,
          childCount: 2,
          index: 0,
          depth: 2,
        }),
      },
      {
        id: 3,
        pid: 2,
        idQf: false,
        textQf: true,
        attr: makeAttr({
          name: "android.widget.TextView",
          text: "限时邀1位好友立得",
          clickable: false,
          visibleToUser: true,
          left: 240,
          top: 760,
          right: 840,
          bottom: 840,
          width: 600,
          height: 80,
          childCount: 0,
          index: 0,
          depth: 3,
        }),
      },
      {
        id: 4,
        pid: 2,
        idQf: false,
        textQf: true,
        attr: makeAttr({
          name: "android.widget.TextView",
          text: "立即下载",
          clickable: true,
          visibleToUser: true,
          left: 240,
          top: 1380,
          right: 840,
          bottom: 1520,
          width: 600,
          height: 140,
          childCount: 0,
          index: 1,
          depth: 3,
        }),
      },
      {
        id: 5,
        pid: 1,
        idQf: true,
        textQf: false,
        attr: makeAttr({
          name: "android.view.View",
          id: `${appId}:id/ad_click_area`,
          vid: "ad_click_area",
          clickable: true,
          visibleToUser: true,
          left: 200,
          top: 1900,
          right: 880,
          bottom: 2120,
          width: 680,
          height: 220,
          childCount: 0,
          index: 1,
          depth: 2,
        }),
      },
    ],
  };
  return normalizeSnapshot(raw, "blob:test", "modal.zip");
}

function buildOffsetRuleSettings(): RuleSettings {
  return {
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
}

describe("Slice 1: click-position AI contract, prompt injection & gated few-shot", () => {
  it("AI_POSITION_RULE_EXAMPLE 的每个候选都通过 strict 校验且无组级 position/null 键", () => {
    const parsed = JSON5.parse(AI_POSITION_RULE_EXAMPLE) as {
      candidates: Array<{ app: unknown }>;
    };
    expect(parsed.candidates.length).toBeGreaterThanOrEqual(2);
    for (const candidate of parsed.candidates) {
      const result = validateAppRuleDraft(candidate.app, {
        strict: true,
        validateSelectors: true,
      });
      expect(result.valid, JSON.stringify(result.issues)).toBe(true);
    }
  });

  it("getAiRuleOutputContract/Example 仅在 includePosition: true 时注入点击偏移契约，普通点击与滑动零污染", () => {
    expect(getAiRuleOutputContract()).toBe(AI_RULE_OUTPUT_CONTRACT);
    expect(getAiRuleOutputContract({ includeSwipe: true })).toBe(
      `${AI_RULE_OUTPUT_CONTRACT}\n\n${AI_SWIPE_RULE_CONTRACT}`,
    );
    expect(getAiRuleOutputContract({ includeSwipe: true })).not.toContain(
      "点击偏移规则硬约束",
    );
    expect(getAiRuleOutputContract({ includePosition: true })).toContain(
      AI_POSITION_RULE_CONTRACT,
    );
    expect(getAiRuleOutputContract({ includePosition: true })).not.toContain(
      AI_SWIPE_RULE_CONTRACT,
    );
    expect(
      getAiRuleOutputContract({ includeSwipe: true, includePosition: true }),
    ).toContain(AI_SWIPE_RULE_CONTRACT);
    expect(
      getAiRuleOutputContract({ includeSwipe: true, includePosition: true }),
    ).toContain(AI_POSITION_RULE_CONTRACT);

    expect(getAiRuleOutputExample()).toBe(AI_RULE_OUTPUT_EXAMPLE);
    expect(getAiRuleOutputExample({ includeSwipe: true })).toBe(
      `${AI_RULE_OUTPUT_EXAMPLE}\n\n${AI_SWIPE_RULE_EXAMPLE}`,
    );
    expect(getAiRuleOutputExample({ includePosition: true })).toContain(
      AI_POSITION_RULE_EXAMPLE,
    );
    expect(getAiRuleOutputExample({ includePosition: true })).not.toContain(
      AI_SWIPE_RULE_EXAMPLE,
    );
  });

  it("buildHelpPrompt 在点击偏移模式下注入契约与参考像素（位于应用信息之后）、关闭 @ 抬升警示、允许换更稳锚点，且压缩后不丢", () => {
    const snapshot = buildModalSnapshot();
    const anchor = snapshot.nodeById.get(2)!; // clickable=false modal card
    const pick = pickExistingNode(snapshot, anchor);
    const settings = buildOffsetRuleSettings();

    const prompt = buildHelpPrompt({
      snapshot,
      pickResult: pick,
      ruleSettings: settings,
    });

    expect(prompt).toContain("GKD v1.13+ 点击偏移规则硬约束");
    expect(prompt).toContain('action: "clickCenter"');
    expect(prompt).toContain("width * k");
    expect(prompt).toContain("[visibleToUser=true]");
    expect(prompt).toContain("用户当前点击偏移参考");
    expect(prompt).toContain("(985, 604)");
    expect(prompt).toContain("-width * 0.0563");
    expect(prompt).toContain("允许改选同弹窗内更稳的锚点节点");
    // 必须位于 "应用信息：" 之后，防止 trimHeaderPreservingCriticalFacts 裁掉
    const appInfoIdx = prompt.indexOf("应用信息：");
    const posRefIdx = prompt.indexOf("用户当前点击偏移参考");
    expect(appInfoIdx).toBeGreaterThan(-1);
    expect(posRefIdx).toBeGreaterThan(appInfoIdx);
    // 关闭不可点击 @ 抬升警示
    expect(prompt).not.toContain("【关键警示】");
    expect(prompt).not.toContain("必须使用 @ 抬升语法");
    // 压缩后保留点击偏移关键事实
    const compacted = compactPromptForAi(prompt);
    expect(compacted).toContain("用户当前点击偏移参考");
    expect(compacted).toContain("(985, 604)");
    expect(compacted).toContain("-width * 0.0563");

    // 内置 AI system prompt 也按需注入 position 契约
    const messages = buildAiGenerateMessages({
      mode: "single",
      prompt,
    });
    const sys = String(messages[0].content);
    expect(sys).toContain("GKD v1.13+ 点击偏移规则硬约束");
    expect(sys).not.toContain("GKD v1.13+ 滑动规则硬约束");
  });

  it("buildHelpPrompt 普通点击模式不注入任何点击偏移契约或参考段落", () => {
    const snapshot = buildModalSnapshot();
    const pick = pickExistingNode(snapshot, snapshot.nodeById.get(3)!);
    const prompt = buildHelpPrompt({
      snapshot,
      pickResult: pick,
      ruleSettings: DEFAULT_RULE_SETTINGS,
    });
    expect(prompt).not.toContain("GKD v1.13+ 点击偏移规则硬约束");
    expect(prompt).not.toContain("用户当前点击偏移参考");
    const messages = buildAiGenerateMessages({ mode: "single", prompt });
    expect(String(messages[0].content)).not.toContain("GKD v1.13+ 点击偏移规则硬约束");
  });

  it("buildFlowHelpPrompt 在含点击偏移步骤时注入 position 契约与步骤落点参考并关闭该步 @ 抬升警示", () => {
    const snapshot = buildModalSnapshot();
    const step1: FlowRuleStep = {
      id: "step-1",
      title: "弹窗外偏移关闭",
      note: "点右上角关闭叉",
      delayNote: "",
      ruleSettings: buildOffsetRuleSettings(),
      scenarioId: "modal",
      snapshot,
      pickResult: pickExistingNode(snapshot, snapshot.nodeById.get(2)!),
      candidates: [],
      selectedCandidate: null,
    };
    const prompt = buildFlowHelpPrompt({
      flowName: "偏移关闭流程",
      steps: [step1],
    });
    expect(prompt).toContain("GKD v1.13+ 点击偏移规则硬约束");
    expect(prompt).toContain("用户当前点击偏移参考");
    expect(prompt).toContain("(985, 604)");
    expect(prompt).not.toContain("必须用 @ 语法提升点击目标");
  });

  it("distilledFewShot 含 click_position 范例，默认检索严格过滤（零污染），仅 includePosition: true 时优先召回", () => {
    const library = getDistilledFewShotLibrary();
    const posRecords = library.filter(
      (record) => record.selectorShape.kind === "click_position",
    );
    expect(posRecords.length).toBeGreaterThanOrEqual(2);
    expect(posRecords.length).toBeLessThanOrEqual(3);
    for (const rec of posRecords) {
      expect(rec.position).toBeDefined();
    }

    const snapshot = buildModalSnapshot();
    const pick = pickExistingNode(snapshot, snapshot.nodeById.get(2)!);

    const defaultHits = retrieveOnDeviceFewShot({
      snapshot,
      pickResult: pick,
      k: 3,
    });
    expect(defaultHits.length).toBe(3);
    expect(
      defaultHits.every((hit) => hit.record.selectorShape.kind !== "click_position"),
    ).toBe(true);

    const positionHits = retrieveOnDeviceFewShot({
      snapshot,
      pickResult: pick,
      k: 3,
      includePosition: true,
    });
    expect(positionHits.length).toBeGreaterThanOrEqual(2);
    expect(positionHits[0].record.selectorShape.kind).toBe("click_position");
    expect(positionHits[0].record.position).toBeDefined();

    const formatted = formatFewShotExamples(positionHits).join("\n");
    expect(formatted).toContain("position:");
    expect(formatted).toContain("clickCenter");
  });
});

function makePositionCandidate(
  id: string,
  overrides: {
    matches?: string[];
    action?: string;
    position?: Record<string, unknown>;
    groupPosition?: Record<string, unknown>;
    groupAction?: string;
    swipeArg?: unknown;
    activityIds?: string[];
    actionMaximum?: number;
    actionCd?: number;
  } = {},
): AiRuleCandidate {
  const rule: Record<string, unknown> = {
    key: 0,
    matches: overrides.matches ?? [
      '@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]',
    ],
    activityIds: overrides.activityIds ?? ["com.demo.modal.TaskCenterActivity"],
  };
  if (overrides.action !== undefined) rule.action = overrides.action;
  if (overrides.position !== undefined) rule.position = overrides.position;
  if (overrides.swipeArg !== undefined) rule.swipeArg = overrides.swipeArg;
  if (overrides.actionMaximum !== undefined) {
    rule.actionMaximum = overrides.actionMaximum;
  }
  if (overrides.actionCd !== undefined) rule.actionCd = overrides.actionCd;

  const group: Record<string, unknown> = {
    key: 0,
    name: "弹窗广告",
    matchTime: 10000,
    actionMaximum: overrides.actionMaximum ?? 1,
    actionCd: overrides.actionCd ?? 1200,
    resetMatch: "activity",
    rules: [rule],
  };
  if (overrides.groupPosition !== undefined) {
    group.position = overrides.groupPosition;
  }
  if (overrides.groupAction !== undefined) {
    group.action = overrides.groupAction;
  }

  return {
    id,
    title: `测试版 ${id}`,
    summary: "点击偏移候选",
    risk: "风险低",
    app: {
      id: "com.demo.modal",
      name: "Demo Modal",
      groups: [group],
    } as AiRuleCandidate["app"],
  };
}

describe("Slice 2: 3-tier position verification, auto-repair gate & readiness scoring", () => {
  const desiredPoint = { x: 985, y: 604 };

  it("Tier 1 (<=4% shortSide): AI 改选更稳的弹窗卡片锚点并精准命中期望落点，不判 wrong_target，不扣分，不触发自动返修", () => {
    const snapshot = buildModalSnapshot();
    // 用户最初点偏命中全屏容器 #1；AI 自主改选更稳的弹窗卡片 #2（不可点击、面积约 30%）
    const initialPicked = snapshot.nodeById.get(1)!;
    const cand = makePositionCandidate("tier1", {
      action: "clickCenter",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });

    const verifications = verifyAiCandidates(snapshot, [cand], initialPicked, {
      desiredOffsetPoint: desiredPoint,
      isClickPositionMode: true,
    });
    expect(verifications[0].status).toBe("pass");
    expect(verifications[0].failureCodes).toEqual([]);
    expect(verifications[0].hitPickedNode).toBe(true);
    expect(verifications[0].extraNodeIds).toEqual([]);

    const reranked = rerankAiCandidates(snapshot, [cand], initialPicked, {
      desiredOffsetPoint: desiredPoint,
      isClickPositionMode: true,
    });
    expect(reranked.bestPassed).toBe(true);
    const assessment = assessAiAutoRepairNeed(
      snapshot,
      reranked,
      initialPicked,
      { desiredOffsetPoint: desiredPoint, isClickPositionMode: true },
    );
    expect(assessment.needsRepair).toBe(false);
    expect(assessment.reasons).toEqual([]);
  });

  it("Tier 2 (4%~8% shortSide): 通过并记录软提醒（偏移约 Npx、可画布微调），不触发自动返修，且排名低于 Tier 1", () => {
    const snapshot = buildModalSnapshot();
    const initialPicked = snapshot.nodeById.get(1)!;
    const tier1 = makePositionCandidate("tier1", {
      action: "clickCenter",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });
    // right: width * 0.0188 => x = 940 - 15.04 = 924.96, dist ≈ 60px (5.6% of 1080)
    const tier2 = makePositionCandidate("tier2", {
      action: "clickCenter",
      position: { right: "width * 0.0188", top: "-height * 0.0571" },
    });

    const v2 = verifyAiCandidates(snapshot, [tier2], initialPicked, {
      desiredOffsetPoint: desiredPoint,
      isClickPositionMode: true,
    })[0];
    expect(v2.status).toBe("pass");
    expect(v2.failureCodes).toEqual([]);
    expect(v2.diagnostics.join("\n")).toContain("60px");
    expect(v2.diagnostics.join("\n")).toContain("画布原地微调");

    const rerankedOnly2 = rerankAiCandidates(snapshot, [tier2], initialPicked, {
      desiredOffsetPoint: desiredPoint,
      isClickPositionMode: true,
    });
    expect(rerankedOnly2.bestPassed).toBe(true);
    const assessment2 = assessAiAutoRepairNeed(
      snapshot,
      rerankedOnly2,
      initialPicked,
      { desiredOffsetPoint: desiredPoint, isClickPositionMode: true },
    );
    expect(assessment2.needsRepair).toBe(false);

    const rerankedBoth = rerankAiCandidates(
      snapshot,
      [tier2, tier1],
      initialPicked,
      { desiredOffsetPoint: desiredPoint, isClickPositionMode: true },
    );
    expect(rerankedBoth.rankedCandidates.map((c) => c.id)).toEqual([
      "tier1",
      "tier2",
    ]);
  });

  it("Tier 3 (>8% shortSide): 判 wrong_position 失败并触发自动返修，诊断与返修提示包含实算落点、目标落点与 (Δx, Δy)", () => {
    const snapshot = buildModalSnapshot();
    const initialPicked = snapshot.nodeById.get(1)!;
    // 卡片中心 (540, 1150) 距 (985, 604) 约 704px >> 86.4px
    const tier3 = makePositionCandidate("tier3", {
      action: "clickCenter",
      position: { left: "width * 0.5", top: "height * 0.5" },
    });

    const v = verifyAiCandidates(snapshot, [tier3], initialPicked, {
      desiredOffsetPoint: desiredPoint,
      isClickPositionMode: true,
    })[0];
    expect(v.status).toBe("fail");
    expect(v.failureCodes).toContain("wrong_position");
    expect(v.failureCodes).not.toContain("wrong_target");
    const diag = v.diagnostics.join("\n");
    expect(diag).toContain("(540, 1150)");
    expect(diag).toContain("(985, 604)");
    expect(diag).toContain("-445");
    expect(diag).toContain("+546");

    const reranked = rerankAiCandidates(snapshot, [tier3], initialPicked, {
      desiredOffsetPoint: desiredPoint,
      isClickPositionMode: true,
    });
    expect(reranked.bestPassed).toBe(false);
    const assessment = assessAiAutoRepairNeed(
      snapshot,
      reranked,
      initialPicked,
      { desiredOffsetPoint: desiredPoint, isClickPositionMode: true },
    );
    expect(assessment.needsRepair).toBe(true);

    const failurePrompt = buildAiStaticFailurePrompt({
      snapshot,
      candidates: [tier3],
      verifications: [v],
      pickedNode: initialPicked,
      qualityReasons: assessment.reasons,
      options: { desiredOffsetPoint: desiredPoint, isClickPositionMode: true },
    });
    expect(failurePrompt).toContain("(540, 1150)");
    expect(failurePrompt).toContain("(985, 604)");
    expect(failurePrompt).toContain("-445");
    expect(failurePrompt).toContain("+546");
    expect(failurePrompt).toContain('action: "clickCenter"');
    expect(failurePrompt).not.toContain("必须在可点击父容器前加 @");
  });

  it("硬错误拦截：组级 position、clickNode+position、null 键、非法语法与屏幕越界均判静态失败并触发自动返修", () => {
    const snapshot = buildModalSnapshot();
    const initialPicked = snapshot.nodeById.get(1)!;
    const opts = { desiredOffsetPoint: desiredPoint, isClickPositionMode: true };

    const groupPos = makePositionCandidate("group-pos", {
      action: "clickCenter",
      groupPosition: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });
    const clickNodeConflict = makePositionCandidate("click-node", {
      action: "clickNode",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });
    const nullKeyPos = makePositionCandidate("null-key", {
      action: "clickCenter",
      position: { right: "-width * 0.0563", top: "-height * 0.0571", x: null },
    });
    const badSyntaxPos = makePositionCandidate("bad-syntax", {
      action: "clickCenter",
      position: { right: "width ^ 2", top: "-height * 0.0571" },
    });
    const oobPos = makePositionCandidate("oob", {
      action: "clickCenter",
      position: { right: "-width * 0.3", top: "-height * 0.0571" },
    });

    for (const [cand, expectedCode] of [
      [groupPos, "invalid_position"],
      [clickNodeConflict, "invalid_position"],
      [nullKeyPos, "invalid_position"],
      [badSyntaxPos, "invalid_position"],
      [oobPos, "position_out_of_bounds"],
    ] as const) {
      const v = verifyAiCandidates(snapshot, [cand], initialPicked, opts)[0];
      expect(v.status, cand.id).toBe("fail");
      expect(v.failureCodes, cand.id).toContain(expectedCode);
      const reranked = rerankAiCandidates(snapshot, [cand], initialPicked, opts);
      const assessment = assessAiAutoRepairNeed(
        snapshot,
        reranked,
        initialPicked,
        opts,
      );
      expect(assessment.needsRepair, cand.id).toBe(true);
    }
  });

  it("评分校准：有效带 position 规则检查 (evalX, evalY) 处危险 CTA；去重保留同选择器异坐标候选", () => {
    const snapshot = buildModalSnapshot();
    const initialPicked = snapshot.nodeById.get(1)!;
    // 落点落在 #4 "立即下载" (540, 1450)
    const ctaPoint = { x: 540, y: 1450 };
    const ctaCand = makePositionCandidate("hits-cta", {
      action: "clickCenter",
      position: { left: "width * 0.5", bottom: "height * 0.1939" },
    });
    const reranked = rerankAiCandidates(snapshot, [ctaCand], initialPicked, {
      desiredOffsetPoint: ctaPoint,
      isClickPositionMode: true,
    });
    const assessment = assessAiAutoRepairNeed(
      snapshot,
      reranked,
      initialPicked,
      { desiredOffsetPoint: ctaPoint, isClickPositionMode: true },
    );
    expect(assessment.needsRepair).toBe(true);
    expect(assessment.reasons.join("\n")).toContain("CTA");

    // candidateCoreFingerprint 纳入规则级 position，不同坐标不互相吞并
    const candA = makePositionCandidate("pos-a", {
      action: "clickCenter",
      position: { right: "-width * 0.0563", top: "-height * 0.0571" },
    });
    const candB = makePositionCandidate("pos-b", {
      action: "clickCenter",
      position: { right: "-width * 0.02", top: "-height * 0.04" },
    });
    expect(deduplicateCandidatesByRule([candA, candB]).map((c) => c.id)).toEqual([
      "pos-a",
      "pos-b",
    ]);

    // 面积 > 35% 的有特征卡片容器作锚点时，豁免普通点击的 -40 大容器误罚，不触发自动返修
    const largeCardRaw: RawGkdSnapshot = {
      id: 902,
      appId: "com.demo.modal",
      activityId: "com.demo.modal.TaskCenterActivity",
      screenWidth: 1080,
      screenHeight: 2400,
      isLandscape: false,
      appInfo: { id: "com.demo.modal", name: "Demo Modal" },
      nodes: [
        {
          id: 0,
          pid: -1,
          idQf: false,
          textQf: false,
          attr: makeAttr({
            name: "android.widget.FrameLayout",
            clickable: false,
            visibleToUser: true,
            left: 0,
            top: 0,
            right: 1080,
            bottom: 2400,
            width: 1080,
            height: 2400,
            childCount: 1,
            index: 0,
            depth: 0,
          }),
        },
        {
          id: 1,
          pid: 0,
          idQf: false,
          textQf: false,
          attr: makeAttr({
            name: "android.view.ViewGroup",
            clickable: false,
            visibleToUser: true,
            left: 100,
            top: 500,
            right: 980,
            bottom: 1740,
            width: 880,
            height: 1240,
            childCount: 1,
            index: 0,
            depth: 1,
          }),
        },
        {
          id: 2,
          pid: 1,
          idQf: false,
          textQf: true,
          attr: makeAttr({
            name: "android.widget.TextView",
            text: "限时邀1位好友立得",
            clickable: false,
            visibleToUser: true,
            left: 200,
            top: 620,
            right: 880,
            bottom: 700,
            width: 680,
            height: 80,
            childCount: 0,
            index: 0,
            depth: 2,
          }),
        },
      ],
    };
    const largeCardSnap = normalizeSnapshot(largeCardRaw, "blob:large", "large.zip");
    const largeCardAnchor = largeCardSnap.nodeById.get(1)!;
    // right: 980 - 0.05*880 = 936? Use right: -width * 0.02 => 997.6, top: -height * 0.04 => 450.4
    const largeCardCand = makePositionCandidate("large-card", {
      action: "clickCenter",
      position: { right: "-width * 0.02", top: "-height * 0.04" },
    });
    const largeReranked = rerankAiCandidates(
      largeCardSnap,
      [largeCardCand],
      largeCardAnchor,
      { desiredOffsetPoint: { x: 998, y: 450 }, isClickPositionMode: true },
    );
    expect(largeReranked.bestPassed).toBe(true);
    const largeAssess = assessAiAutoRepairNeed(
      largeCardSnap,
      largeReranked,
      largeCardAnchor,
      { desiredOffsetPoint: { x: 998, y: 450 }, isClickPositionMode: true },
    );
    expect(largeAssess.needsRepair).toBe(false);
  });
});

describe("Slice 3: AI candidate position override/restore & root-cause-split feedback loop", () => {
  it("overrideAiCandidatePosition 保留 matches、设置规则级 clickCenter（或保留 longClickCenter）、清 swipeArg、记录首版 originalPosition 且支持恢复", () => {
    const originalPos = { right: "-width * 0.0563", top: "-height * 0.0571" };
    const nextPos1 = { right: "-width * 0.04", top: "-height * 0.05" };
    const nextPos2 = { x: "screenWidth * 0.912", y: "screenHeight * 0.2517" };

    const cand = makePositionCandidate("override-a", {
      action: "clickCenter",
      position: originalPos,
      swipeArg: {
        start: { x: "screenWidth * 0.5", y: "screenHeight * 0.7" },
        end: { x: "screenWidth * 0.5", y: "screenHeight * 0.3" },
        duration: 280,
      },
    });

    const first = overrideAiCandidatePosition(cand, nextPos1);
    const firstRule = first.app.groups[0].rules[0];
    expect(firstRule.action).toBe("clickCenter");
    expect(firstRule.position).toEqual(nextPos1);
    expect(firstRule.swipeArg).toBeUndefined();
    expect(firstRule.matches).toEqual(cand.app.groups[0].rules[0].matches);
    expect(first.originalPosition).toEqual(originalPos);

    // 二次微调不得覆盖首次保存的 originalPosition
    const second = overrideAiCandidatePosition(first, nextPos2);
    expect(second.app.groups[0].rules[0].position).toEqual(nextPos2);
    expect(second.originalPosition).toEqual(originalPos);

    // 一键恢复
    const restored = restoreAiCandidatePosition(second);
    expect(restored.app.groups[0].rules[0].position).toEqual(originalPos);
    expect(restored.app.groups[0].rules[0].action).toBe("clickCenter");
    expect(restored.app.groups[0].rules[0].matches).toEqual(
      cand.app.groups[0].rules[0].matches,
    );

    // longClickCenter 保持原长按动作
    const longClickCand = makePositionCandidate("override-long", {
      action: "longClickCenter",
      position: originalPos,
    });
    const longOverridden = overrideAiCandidatePosition(longClickCand, nextPos1);
    expect(longOverridden.app.groups[0].rules[0].action).toBe("longClickCenter");

    // collectCandidatePositionSummaries 完整抽取 action/position/actionDelay/actionCd/matchRoot
    const detailedCand: AiRuleCandidate = {
      ...cand,
      app: {
        ...cand.app,
        groups: [
          {
            ...cand.app.groups[0],
            actionCd: 1500,
            rules: [
              {
                key: 0,
                matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
                action: "clickCenter",
                position: originalPos,
                actionDelay: 300,
                matchRoot: true,
              },
            ],
          },
        ],
      },
    };
    expect(collectCandidatePositionSummaries(detailedCand)).toEqual([
      {
        action: "clickCenter",
        position: originalPos,
        actionDelay: 300,
        actionCd: 1500,
        matchRoot: true,
      },
    ]);
  });

  it("分根因反馈：坐标/时机类允许保留原锚点 matches 并回传完整参数与轨迹提示；触发/锚点类严禁复现原 selector", () => {
    expect(POSITION_FEEDBACK_OPTIONS.map((o) => o.value)).toEqual([
      "position-no-trigger",
      "position-false-trigger",
      "position-off-target",
      "position-no-effect",
      "other",
    ]);
    expect(isPositionTriggerOrAnchorFeedback("position-no-trigger")).toBe(true);
    expect(isPositionTriggerOrAnchorFeedback("position-false-trigger")).toBe(true);
    expect(isPositionCoordOrTimingFeedback("position-off-target")).toBe(true);
    expect(isPositionCoordOrTimingFeedback("position-no-effect")).toBe(true);
    expect(isPositionCoordOrTimingFeedback("position-no-trigger")).toBe(false);
    expect(POSITION_TRAIL_HINT).toContain("轨迹提示");

    const pos = { right: "-width * 0.0563", top: "-height * 0.0571" };
    const cand: AiRuleCandidate = {
      id: "cand-pos",
      title: "测试版 A",
      summary: "弹窗卡片微外偏移",
      risk: "风险低",
      app: {
        id: "com.demo.modal",
        name: "Demo Modal",
        groups: [
          {
            key: 0,
            name: "弹窗广告",
            actionCd: 1200,
            rules: [
              {
                key: 0,
                matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
                action: "clickCenter",
                position: pos,
                actionDelay: 250,
                matchRoot: true,
              },
            ],
          },
        ],
      },
    };

    const history = [
      {
        at: 1000,
        generation: 1,
        note: "",
        items: [
          {
            candidateId: "cand-pos",
            title: "测试版 A",
            result: "position-off-target",
            note: "红点落在关闭叉左侧一点",
            selectors: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
            action: "clickCenter",
            position: pos,
            actionDelay: 250,
            actionCd: 1200,
            matchRoot: true,
          },
        ],
      },
    ];

    const historyText = formatFeedbackHistoryForPrompt(history);
    expect(historyText).toContain("action=clickCenter");
    expect(historyText).toContain("position=");
    expect(historyText).toContain("-width * 0.0563");
    expect(historyText).toContain("actionDelay=250");
    expect(historyText).toContain("actionCd=1200");
    expect(historyText).toContain("matchRoot=true");
    expect(historyText).toContain("允许保留已验证命中的原锚点 matches");

    // 坐标/时机类外部反馈
    for (const category of ["position-off-target", "position-no-effect"] as const) {
      const prompt = buildExternalFeedbackPrompt(
        [{ candidate: cand, result: "other", category, note: "真机红点偏左" }],
        false,
        history,
      );
      expect(prompt).toContain("keep-anchor-selector");
      expect(prompt).toContain("允许保留已验证命中的原锚点 matches");
      expect(prompt).toContain("action=clickCenter");
      expect(prompt).toContain("-width * 0.0563");
      expect(prompt).toContain("actionDelay=250");
      expect(prompt).toContain("actionCd=1200");
      expect(prompt).toContain("matchRoot=true");
      expect(prompt).toContain("轨迹提示");
    }

    // 触发/锚点类外部反馈：严禁复用原 selector
    for (const category of ["position-no-trigger", "position-false-trigger"] as const) {
      const prompt = buildExternalFeedbackPrompt(
        [{ candidate: cand, result: "other", category, note: "主页也误点了" }],
        false,
      );
      expect(prompt).toContain("replace-selector");
      expect(prompt).toContain("严禁重复前面轮次已被证实失败的 selector");
      expect(prompt).not.toContain("允许保留已验证命中的原锚点 matches");
      expect(prompt).toContain("轨迹提示");
    }

    // 内置 AI 批量反馈：系统提示词注入 position 契约 + 坐标类允许保留原锚点 matches
    const batchMessages = buildAiBatchFeedbackMessages({
      mode: "single",
      originalPrompt: "点击偏移原始上下文",
      feedbacks: [
        { candidate: cand, result: "other", category: "position-off-target", note: "偏左 20px" },
      ],
      feedbackHistory: history,
    });
    expect(String(batchMessages[0].content)).toContain("GKD v1.13+ 点击偏移规则硬约束");
    expect(String(batchMessages[1].content)).toContain("允许保留已验证命中的原锚点 matches");
    expect(String(batchMessages[1].content)).toContain("轨迹提示");
  });

  it("点击偏移模式下 AI 漏写 position 退化为普通点击时判硬失败并触发自动返修（非点击动作豁免）", () => {
    const snapshot = buildModalSnapshot();
    const fullscreenNode = snapshot.nodeById.get(1)!;
    const desired = { x: 985, y: 604 };

    // 退化为点击全屏容器中心 (540, 1200)，严重偏离目标 (985, 604)
    const missingPosOffCenter: AiRuleCandidate = {
      id: "missing-pos-off-center",
      title: "测试版：漏写 position 点击全屏容器中心",
      summary: "漏写了 position",
      risk: "点偏",
      app: {
        id: snapshot.appId,
        name: "Demo Modal",
        groups: [
          {
            key: 0,
            name: "弹窗广告",
            activityIds: snapshot.activityId!,
            rules: [
              {
                key: 0,
                matches: ["ViewGroup[clickable=true][visibleToUser=true]"],
                action: "clickCenter",
              },
            ],
          },
        ],
      },
    };

    const options = { isClickPositionMode: true, desiredOffsetPoint: desired };
    const [verifOff] = verifyAiCandidates(snapshot, [missingPosOffCenter], fullscreenNode, options);
    expect(verifOff.status).toBe("fail");
    expect(verifOff.failureCodes).toContain("wrong_position");
    expect(verifOff.diagnostics.some((d) => d.includes("缺少 position 字段"))).toBe(true);

    const rerankedOff = rerankAiCandidates(snapshot, [missingPosOffCenter], fullscreenNode, options);
    expect(rerankedOff.bestPassed).toBe(false);
    const assessmentOff = assessAiAutoRepairNeed(snapshot, rerankedOff, fullscreenNode, options);
    expect(assessmentOff.needsRepair).toBe(true);
    expect(assessmentOff.reasons.some((r) => r.includes("缺少 position 字段"))).toBe(true);

    // 即使命中节点中心恰巧在目标 8% 内，偏移模式下漏写 position 也不静默 PASS
    const nearTargetOptions = { isClickPositionMode: true, desiredOffsetPoint: { x: 540, y: 1200 } };
    const [verifNear] = verifyAiCandidates(snapshot, [missingPosOffCenter], fullscreenNode, nearTargetOptions);
    expect(verifNear.status).toBe("fail");
    expect(verifNear.failureCodes.some((c) => c === "invalid_position" || c === "wrong_position")).toBe(true);
    expect(verifNear.diagnostics.some((d) => d.includes("缺少 position 字段"))).toBe(true);

    // back / none 非点击动作不受 missing position 拦截
    const backRule: AiRuleCandidate = {
      ...missingPosOffCenter,
      id: "back-action-exempt",
      app: {
        ...missingPosOffCenter.app,
        groups: [
          {
            ...missingPosOffCenter.app.groups[0],
            rules: [
              {
                key: 0,
                matches: ["ViewGroup[clickable=true][visibleToUser=true]"],
                action: "back",
              },
            ],
          },
        ],
      },
    };
    const [verifBack] = verifyAiCandidates(snapshot, [backRule], fullscreenNode, options);
    expect(verifBack.failureCodes).not.toContain("wrong_position");
    expect(verifBack.failureCodes).not.toContain("invalid_position");
  });
});
