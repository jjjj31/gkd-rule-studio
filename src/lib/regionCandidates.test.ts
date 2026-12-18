import { describe, expect, it } from "vitest";
import { DEFAULT_RULE_SETTINGS } from "../data/ruleSettings";
import type {
  RawGkdSnapshot,
  SnapshotNode,
  SnapshotNodeAttr,
} from "../types/gkdSnapshot";
import { pickNodeAtPoint } from "./nodePicker";
import {
  generateRegionSelectorCandidates,
  reapplySwipeDraftToCandidates,
} from "./regionCandidates";
import { validateSelectorPlan } from "./selectorMatcher";
import { normalizeSnapshot } from "./snapshotNormalize";
import { buildPresetSwipeDraft } from "./swipeExpression";

describe("same-region selector candidates", () => {
  it("includes candidates from other nodes with the same selected bounds", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          name: "android.view.View",
          left: 100,
          top: 200,
          right: 420,
          bottom: 320,
          width: 320,
          height: 120,
        }),
      ),
      node(
        2,
        0,
        attr({
          id: "com.demo:id/close",
          vid: "close",
          name: "android.widget.ImageButton",
          desc: "关闭",
          clickable: true,
          left: 100,
          top: 200,
          right: 420,
          bottom: 320,
          width: 320,
          height: 120,
          index: 1,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 180, y: 260 });
    expect(pick?.pickedNode.id).toBe(1);

    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickResult: pick!,
    });

    expect(
      candidates.some(
        (candidate) =>
          candidate.rule.matches[0] === "ImageButton[vid=\"close\"]" ||
          candidate.rule.matches[0] === "[vid=\"close\"]",
      ),
    ).toBe(true);
    expect(candidates.some((candidate) => candidate.id.startsWith("same-region-2-"))).toBe(true);
    expect(candidates[0].debugReasons[0]).toContain("同框节点 #2");
  });

  it("includes candidates from sibling nodes inside the same compact visual region", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.FrameLayout",
          clickable: true,
          left: 100,
          top: 100,
          right: 220,
          bottom: 220,
          width: 120,
          height: 120,
          childCount: 2,
        }),
      ),
      node(
        2,
        1,
        attr({
          name: "android.view.View",
          left: 100,
          top: 100,
          right: 155,
          bottom: 220,
          width: 55,
          height: 120,
        }),
      ),
      node(
        3,
        1,
        attr({
          id: "com.demo:id/close_icon",
          vid: "close_icon",
          name: "android.widget.ImageView",
          desc: "关闭",
          left: 160,
          top: 130,
          right: 205,
          bottom: 175,
          width: 45,
          height: 45,
          index: 1,
        }),
      ),
    ]);

    const garbagePick = pickNodeAtPoint(snapshot, { x: 125, y: 160 });
    expect(garbagePick?.pickedNode.id).toBe(2);

    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickResult: garbagePick!,
    });

    expect(
      candidates.some(
        (candidate) =>
          candidate.id.startsWith("same-region-3-") &&
          candidate.rule.matches.some((match) => match.includes("close_icon")),
      ),
    ).toBe(true);
  });

  it("scores a candidate near the user's tap above a far-away stable-vid button", () => {
    // 屏幕左上角有个稳定 vid 跳过按钮，屏幕中部右侧是用户真正点中的普通按钮。
    // 修复前：到处扫 stableResourceSemantic 会把远处跳过按钮产成高 baseScore 候选，
    // 因邻近性打分已移除，不再验证命中节点位置。
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 3 })),
      node(
        1,
        0,
        attr({
          id: "com.demo:id/splash_skip_ll",
          vid: "splash_skip_ll",
          name: "android.widget.ImageView",
          text: "跳过",
          clickable: true,
          left: 40,
          top: 40,
          right: 140,
          bottom: 100,
          width: 100,
          height: 60,
          index: 0,
        }),
      ),
      node(
        2,
        0,
        attr({
          id: "com.demo:id/apply",
          vid: "apply",
          name: "android.widget.Button",
          text: "应用",
          clickable: true,
          left: 800,
          top: 800,
          right: 980,
          bottom: 880,
          width: 180,
          height: 80,
          index: 1,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 890, y: 840 });
    expect(pick?.pickedNode.id).toBe(2);

    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: DEFAULT_RULE_SETTINGS,
      pickResult: pick!,
    });

    const top = candidates[0];
    expect(top.validation.clickNodes.length).toBeGreaterThan(0);
    expect(top.risk.finalScore).toBeGreaterThan(0);
  });

  it("ranks by selector hits even when activityIds do not match the snapshot", () => {
    // activityIds 只决定规则何时生效，不该影响候选之间的排序。曾经这里用
    // 带 activityIds 的校验结果排序，Activity 对不上时候选命中集合全空，
    // 排序退化成纯按 baseScore 排，把点到别的控件的候选顶到了第一。
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 2 })),
      node(
        1,
        0,
        attr({
          name: "android.widget.FrameLayout",
          left: 100,
          top: 100,
          right: 400,
          bottom: 400,
          width: 300,
          height: 300,
          childCount: 1,
        }),
      ),
      node(
        2,
        1,
        attr({
          id: "com.demo:id/close_button",
          vid: "close_button",
          name: "android.widget.Button",
          text: "关闭",
          clickable: true,
          left: 150,
          top: 150,
          right: 250,
          bottom: 200,
          width: 100,
          height: 50,
        }),
      ),
    ]);

    const pick = pickNodeAtPoint(snapshot, { x: 150, y: 160 });
    expect(pick?.pickedNode.id).toBe(2);

    const candidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: { ...DEFAULT_RULE_SETTINGS, activityIds: "com.demo.OtherActivity" },
      pickResult: {
        ...pick!,
        pickedNode: snapshot.nodeById.get(1)!,
        clickableAncestor: null,
      },
    });

    expect(candidates.length).toBeGreaterThan(1);
    expect(candidates.every((candidate) => candidate.validation.clickNodes.length === 0)).toBe(
      true,
    );
    // 用户选中的是大容器，close_button 只是里面的子控件，基础分却更高；
    // 修复前按分数排会把它顶到第一。
    expect(
      candidates.some(
        (candidate) =>
          candidate.rule.matches.join(" ").includes("close_button") &&
          candidate.baseScore > candidates[0].baseScore,
      ),
    ).toBe(true);
    const top = candidates[0];
    expect(validateSelectorPlan(snapshot, top.plan).clickNodes.map((node) => node.id)).toEqual([1]);
  });

  it("caches base candidates across swipeDraft edits and click/swipe toggles without leaking swipeArg", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 1 })),
      node(
        1,
        0,
        attr({
          id: "com.demo:id/ad_badge",
          vid: "ad_badge",
          name: "android.widget.TextView",
          text: "广告",
          clickable: false,
          left: 100,
          top: 200,
          right: 260,
          bottom: 260,
          width: 160,
          height: 60,
        }),
      ),
    ]);
    const pick = pickNodeAtPoint(snapshot, { x: 150, y: 230 });
    expect(pick?.pickedNode.id).toBe(1);

    const clickCandidates = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: { ...DEFAULT_RULE_SETTINGS, activityIds: "com.demo.MainActivity" },
      pickResult: pick!,
    });
    expect(clickCandidates[0].rule.action).not.toBe("swipe");
    expect(clickCandidates[0].rule.swipeArg).toBeUndefined();

    const swipeUpSettings = {
      ...DEFAULT_RULE_SETTINGS,
      activityIds: "com.demo.MainActivity",
      action: "swipe",
      swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
    };
    const swipeUp = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: swipeUpSettings,
      pickResult: pick!,
    });
    expect(swipeUp[0].rule.action).toBe("swipe");
    expect(swipeUp[0].rule.swipeArg?.duration).toBe(280);
    expect(swipeUp[0].rule.swipeArg?.start.y).toBe("screenHeight * 0.72");

    // 命中缓存并仅轻量重算 swipeDraft：应更新坐标与时长，且与直接调用 reapply 一致
    const swipeLeftSettings = {
      ...swipeUpSettings,
      swipeDraft: buildPresetSwipeDraft("left", "node", 200),
    };
    const swipeLeft = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: swipeLeftSettings,
      pickResult: pick!,
    });
    const directPatched = reapplySwipeDraftToCandidates({
      candidates: swipeUp,
      snapshot,
      ruleSettings: swipeLeftSettings,
    });
    expect(swipeLeft[0].rule.swipeArg?.duration).toBe(200);
    expect(swipeLeft[0].rule.swipeArg?.start.left).toBe("width * 0.82");
    expect(swipeLeft[0].rule.swipeArg).toEqual(directPatched[0].rule.swipeArg);

    // 非法草稿时应清除旧 swipeArg 并写入阻断说明
    const invalidSwipe = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...swipeUpSettings,
        swipeDraft: {
          ...buildPresetSwipeDraft("up", "screen", 280),
          duration: 0,
        },
      },
      pickResult: pick!,
    });
    expect(invalidSwipe[0].rule.swipeArg).toBeUndefined();
    expect(invalidSwipe[0].actionPlan.swipeArg).toBeUndefined();
    expect(
      invalidSwipe[0].riskNotes.some((note) => note.includes("滑动草稿尚不完整")),
    ).toBe(true);

    // 切回点击模式不污染点击缓存
    const clickAgain = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: { ...DEFAULT_RULE_SETTINGS, activityIds: "com.demo.MainActivity" },
      pickResult: pick!,
    });
    expect(clickAgain[0].rule.action).not.toBe("swipe");
    expect(clickAgain[0].rule.swipeArg).toBeUndefined();
  });

  it("prepends extraFeatureNodes as AND matches segments in both click and swipe modes while keeping primary target last", () => {
    const snapshot = buildSnapshot([
      node(0, -1, attr({ name: "android.widget.FrameLayout", childCount: 3 })),
      node(
        1,
        0,
        attr({
          id: "com.demo:id/close_btn",
          vid: "close_btn",
          name: "android.widget.Button",
          text: "关闭",
          clickable: true,
          left: 860,
          top: 120,
          right: 980,
          bottom: 200,
          width: 120,
          height: 80,
        }),
      ),
      node(
        2,
        0,
        attr({
          id: "com.demo:id/ad_tag",
          vid: "ad_tag",
          name: "android.widget.TextView",
          text: "广告",
          clickable: false,
          left: 60,
          top: 1400,
          right: 180,
          bottom: 1460,
          width: 120,
          height: 60,
        }),
      ),
      node(
        3,
        0,
        attr({
          name: "android.widget.ImageView",
          desc: "立即下载标识",
          clickable: false,
          left: 220,
          top: 1400,
          right: 420,
          bottom: 1460,
          width: 200,
          height: 60,
        }),
      ),
    ]);
    const primaryPick = pickNodeAtPoint(snapshot, { x: 900, y: 160 });
    expect(primaryPick?.pickedNode.id).toBe(1);
    const adTagNode = snapshot.nodeById.get(2)!;
    const downloadDescNode = snapshot.nodeById.get(3)!;

    // 点击模式 + 1 个支持 fastQuery 的补充特征
    const clickMulti = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: { ...DEFAULT_RULE_SETTINGS, activityIds: "com.demo.MainActivity" },
      pickResult: primaryPick!,
      extraFeatureNodes: [adTagNode],
    });
    expect(clickMulti[0].rule.matches.length).toBeGreaterThanOrEqual(2);
    expect(clickMulti[0].rule.matches[0]).toContain("ad_tag");
    expect(clickMulti[0].rule.matches[clickMulti[0].rule.matches.length - 1]).toContain("close_btn");
    expect(clickMulti[0].validation.clickNodes.map((n) => n.id)).toEqual([1]);
    expect(clickMulti[0].validation.supportNodes.map((n) => n.id)).toContain(2);

    // 再叠加一个纯 desc 补充特征：fastQuery 必须安全关闭
    const clickWithDescExtra = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: { ...DEFAULT_RULE_SETTINGS, activityIds: "com.demo.MainActivity" },
      pickResult: primaryPick!,
      extraFeatureNodes: [adTagNode, downloadDescNode],
    });
    expect(clickWithDescExtra[0].rule.matches.length).toBeGreaterThanOrEqual(3);
    expect(clickWithDescExtra[0].rule.fastQuery).toBeUndefined();
    expect(clickWithDescExtra[0].validation.clickNodes.map((n) => n.id)).toEqual([1]);
    expect(clickWithDescExtra[0].validation.supportNodes.map((n) => n.id)).toEqual(
      expect.arrayContaining([2, 3]),
    );

    // 滑动模式 + 补充特征，且切方向后不丢失多段 matches
    const swipeSettings = {
      ...DEFAULT_RULE_SETTINGS,
      activityIds: "com.demo.MainActivity",
      action: "swipe",
      swipeDraft: buildPresetSwipeDraft("up", "screen", 280),
    };
    const swipeMultiUp = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: swipeSettings,
      pickResult: primaryPick!,
      extraFeatureNodes: [adTagNode],
    });
    const swipeMultiDown = generateRegionSelectorCandidates({
      snapshot,
      ruleSettings: {
        ...swipeSettings,
        swipeDraft: buildPresetSwipeDraft("down", "screen", 300),
      },
      pickResult: primaryPick!,
      extraFeatureNodes: [adTagNode],
    });
    expect(swipeMultiUp[0].rule.action).toBe("swipe");
    expect(swipeMultiUp[0].rule.matches.length).toBeGreaterThanOrEqual(2);
    expect(swipeMultiDown[0].rule.matches).toEqual(swipeMultiUp[0].rule.matches);
    expect(swipeMultiDown[0].rule.swipeArg?.duration).toBe(300);
  });
});

function buildSnapshot(nodes: SnapshotNode[]) {
  const raw: RawGkdSnapshot = {
    id: 1,
    appId: "com.demo",
    activityId: "com.demo.MainActivity",
    screenWidth: 1080,
    screenHeight: 1920,
    isLandscape: false,
    appInfo: { id: "com.demo", name: "Demo" },
    nodes,
  };

  return normalizeSnapshot(raw, "blob://demo", "test snapshot");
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
    bottom: 1920,
    width: (overrides.right ?? 1080) - (overrides.left ?? 0),
    height: (overrides.bottom ?? 1920) - (overrides.top ?? 0),
    childCount: 0,
    index: 0,
    depth: 0,
    ...overrides,
  };
}
