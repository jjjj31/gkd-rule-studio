import { describe, expect, it } from "vitest";
import type { NormalizedSnapshotNode, ParsedGkdSnapshot } from "../types/gkdSnapshot";
import type { RuleSettings } from "../types/ruleDraft";
import { applyConditionEditorDraft, createConditionEditorModel } from "./conditionEditor";
import { createJsRegexToMatches } from "./regexFallback";
import { generateSelectorCandidates } from "./selectorStrategies";
import {
  analyzeTextTemplate,
  textToRegexSource,
} from "./textVariableSelector";

describe("textVariableSelector", () => {
  it("extracts prefix, suffix, and decimal+unit regex for download traffic text", () => {
    const template = analyzeTextTemplate("使用 37.82MB 流量下载");
    expect(template.hasVariable).toBe(true);
    expect(template.prefix).toBe("使用");
    expect(template.suffix).toBe("流量下载");
    expect(template.regex).toBe("(?i)^使用\\s*\\d+(?:[.,]\\d+)*\\s*MB\\s*流量下载$");

    // 兼容旧版 Android WebView 纯 JS 正则回退（(?i) 位于开头，不能写成 ^(?i)）
    const jsMatcher = createJsRegexToMatches(template.regex!);
    expect(jsMatcher("使用 37.82MB 流量下载")).toBe(true);
    expect(jsMatcher("使用 111mb 流量下载")).toBe(true);
    expect(jsMatcher("使用 5MB 流量下载")).toBe(true);
    expect(jsMatcher("立即下载")).toBe(false);
  });

  it("extracts prefix, suffix, and colon-time regex for countdown activity text", () => {
    const template = analyzeTextTemplate("距离活动结束 03:12:45 还有奖品");
    expect(template.hasVariable).toBe(true);
    expect(template.prefix).toBe("距离活动结束");
    expect(template.suffix).toBe("还有奖品");
    expect(template.regex).toBe("^距离活动结束\\s*\\d+(?:[:：]\\d+)+\\s*还有奖品$");

    const jsMatcher = createJsRegexToMatches(template.regex!);
    expect(jsMatcher("距离活动结束 03:12:45 还有奖品")).toBe(true);
    expect(jsMatcher("距离活动结束 12:00:01 还有奖品")).toBe(true);
    expect(jsMatcher("活动已结束")).toBe(false);
  });

  it("keeps thousands separators and multi-dot numbers fully matched", () => {
    for (const raw of ["1,234.56", "1.2.3"]) {
      const template = analyzeTextTemplate(raw);
      expect(template.regex).toBe("^\\d+(?:[.,]\\d+)*$");
      const jsMatcher = createJsRegexToMatches(template.regex!);
      expect(jsMatcher(raw)).toBe(true);
    }
  });

  it("prefers the longest unit so 5sec is not split into 5s + ec", () => {
    const template = analyzeTextTemplate("5sec");
    expect(template.variableCount).toBe(1);
    expect(template.regex).toBe("(?i)^\\d+(?:[.,]\\d+)*\\s*sec$");
    const jsMatcher = createJsRegexToMatches(template.regex!);
    expect(jsMatcher("5sec")).toBe(true);
    expect(jsMatcher("5ec")).toBe(false);
  });

  it("escapes regex metacharacters even when the text has no digits", () => {
    const template = analyzeTextTemplate("跳过(广告)+VIP.");
    expect(template.hasVariable).toBe(false);
    expect(template.regex).toBe("^跳过\\(广告\\)\\+VIP\\.$");

    const jsMatcher = createJsRegexToMatches(textToRegexSource("跳过(广告)+VIP."));
    expect(jsMatcher("跳过(广告)+VIP.")).toBe(true);
    expect(jsMatcher("跳过广告VIPx")).toBe(false);
  });

  it("generates stable vid + prefix/suffix fastQuery candidate and skips obfuscated vid", () => {
    const settings: RuleSettings = {
      groupName: "功能类-自动确认",
      activityIds: "com.example.app.DownloadActivity",
      matchTime: 10000,
      actionMaximum: 1,
      actionCd: null,
      resetMatch: "activity",
    };

    const makeNode = (
      id: number,
      pid: number,
      partial: Partial<NormalizedSnapshotNode["attr"]>,
      children: number[] = [],
    ): NormalizedSnapshotNode => ({
      id,
      pid,
      idQf: true,
      textQf: true,
      children,
      attr: {
        name: "android.widget.TextView",
        id: null,
        vid: null,
        text: null,
        desc: null,
        clickable: true,
        checkable: false,
        checked: false,
        focusable: true,
        editable: false,
        longClickable: false,
        visibleToUser: true,
        index: 0,
        depth: pid < 0 ? 0 : 1,
        childCount: children.length,
        left: 100,
        top: 800,
        right: 980,
        bottom: 920,
        width: 880,
        height: 120,
        ...partial,
      },
    });

    const buildSnap = (target: NormalizedSnapshotNode): ParsedGkdSnapshot => {
      const root = makeNode(
        0,
        -1,
        { name: "android.widget.FrameLayout", clickable: false, left: 0, top: 0, right: 1080, bottom: 2400, width: 1080, height: 2400 },
        [target.id],
      );
      return {
        id: 1,
        sourceName: "test-snapshot",
        appId: "com.example.app",
        activityId: "com.example.app.DownloadActivity",
        screenWidth: 1080,
        screenHeight: 2400,
        isLandscape: false,
        appInfo: { id: "com.example.app", name: "示例应用", versionName: "1.0" },
        nodes: [root, target],
        nodeById: new Map([
          [root.id, root],
          [target.id, target],
        ]),
        screenshotUrl: "",
      };
    };

    // 1. 稳定 vid + 流量文案 → 产出带 vid 的前后缀 fastQuery 候选且优先于纯正则
    const stableNode = makeNode(1, 0, {
      vid: "tv_download",
      text: "使用 37.82MB 流量下载",
    });
    const stableSnap = buildSnap(stableNode);
    const stableCandidates = generateSelectorCandidates({
      snapshot: stableSnap,
      pickedNode: stableNode,
      clickableAncestor: stableNode,
      ancestors: [stableSnap.nodes[0]],
      siblings: [],
      nearbyTextNodes: [],
      ruleSettings: settings,
    });
    const vidPrefixSuffix = stableCandidates.find(
      (c) =>
        c.rule.matches[0]?.includes('[vid="tv_download"]') &&
        c.rule.matches[0]?.includes('[text^="使用"]') &&
        c.rule.matches[0]?.includes('[text$="流量下载"]'),
    );
    expect(vidPrefixSuffix).toBeDefined();
    expect(vidPrefixSuffix?.rule.fastQuery).toBe(true);
    expect(vidPrefixSuffix?.validation.hitCount).toBe(1);

    // 2. 混淆 vid="c6n" + 倒计时活动文案 → 不得把混淆 vid 拼进文本前后缀候选，且正则与前后缀都能唯一命中
    const obfuscatedNode = makeNode(1, 0, {
      vid: "c6n",
      text: "距离活动结束 03:12:45 还有奖品",
    });
    const obfSnap = buildSnap(obfuscatedNode);
    const obfCandidates = generateSelectorCandidates({
      snapshot: obfSnap,
      pickedNode: obfuscatedNode,
      clickableAncestor: obfuscatedNode,
      ancestors: [obfSnap.nodes[0]],
      siblings: [],
      nearbyTextNodes: [],
      ruleSettings: settings,
    });
    const prefixSuffixOnly = obfCandidates.find(
      (c) =>
        c.rule.matches[0]?.includes('[text^="距离活动结束"]') &&
        c.rule.matches[0]?.includes('[text$="还有奖品"]'),
    );
    expect(prefixSuffixOnly).toBeDefined();
    expect(prefixSuffixOnly?.rule.matches[0]).not.toContain('vid="c6n"');
    expect(prefixSuffixOnly?.rule.fastQuery).toBe(true);
    expect(prefixSuffixOnly?.validation.hitCount).toBe(1);

    const pureRegexCandidate = obfCandidates.find((c) =>
      c.rule.matches[0]?.includes("[text~="),
    );
    expect(pureRegexCandidate).toBeDefined();
    expect(pureRegexCandidate?.rule.fastQuery).toBeUndefined();
    expect(pureRegexCandidate?.validation.hitCount).toBe(1);

    // 3. ConditionEditor：将 fastQuery 候选改为纯正则时自动关闭 fastQuery 并给出提示
    const editableCandidate = {
      ...prefixSuffixOnly!,
      actionPlan: {
        ...prefixSuffixOnly!.actionPlan,
        activityIds: prefixSuffixOnly!.rule.activityIds,
      },
    };
    const model = createConditionEditorModel(editableCandidate);
    expect(model.supported).toBe(true);
    if (!model.supported) return;
    const edited = applyConditionEditorDraft({
      snapshot: obfSnap,
      candidate: editableCandidate,
      draft: {
        ...model.draft,
        target: {
          ...model.draft.target,
          conditions: [
            {
              attr: "text",
              op: "matches",
              value: "^距离活动结束\\s*\\d+(?:[:：]\\d+)+\\s*还有奖品$",
            },
          ],
        },
      },
    });
    expect(edited.candidate).not.toBeNull();
    expect(edited.candidate?.rule.fastQuery).toBeUndefined();
    expect(edited.validation?.hitCount).toBe(1);
    expect(edited.normalizations?.some((n) => n.includes("fastQuery"))).toBe(true);
  });
});
