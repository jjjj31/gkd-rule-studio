import { describe, expect, it } from "vitest";
import { describeRulePreview } from "./authoringPreview";
import { normalizeSnapshot } from "./snapshotNormalize";
import type { RawGkdSnapshot } from "../types/gkdSnapshot";
import type { AppRuleDraft, GkdSwipeArg, SelectorValidation } from "../types/ruleDraft";

const snapshot = normalizeSnapshot({
  id: 1, appId: "com.demo", activityId: "com.demo.MainActivity",
  screenWidth: 100, screenHeight: 200, isLandscape: false, nodes: [],
} satisfies RawGkdSnapshot, "", "fixture");
const validation: SelectorValidation = { hitCount: 1, clickNodes: [], supportNodes: [] };

const screenUpSwipe: GkdSwipeArg = {
  start: { x: "screenWidth * 0.5", y: "screenHeight * 0.72" },
  end: { x: "screenWidth * 0.5", y: "screenHeight * 0.28" },
  duration: 280,
};

describe("rule preview shown before device testing", () => {
  it("describes inherited limits and rule overrides from the delivered app rule", () => {
    const app: AppRuleDraft = {
      id: "com.demo", name: "Demo", groups: [{
        key: 0, name: "弹窗", matchTime: 10000, actionMaximum: 1, resetMatch: "app",
        rules: [{ key: 0, matches: ['[text="关闭"]'], action: "longClick", actionMaximum: 2,
          activityIds: ".MainActivity" }],
      }],
    };
    const preview = describeRulePreview(app, snapshot, validation);
    expect(preview.summaries[0]).toContain("长按");
    expect(preview.summaries[0]).toContain("最多 2 次");
    expect(preview.summaries[0]).toContain("重新进入应用后 10 秒内");
    expect(preview.summaries[0]).toContain("MainActivity");
    expect(preview.unknowns.join(" ")).toContain("时间");
    expect(preview.status).toBe("当前快照命中 1 个点击目标");
  });

  it("does not invent a time window for a periodic scenario or claim device success", () => {
    const app: AppRuleDraft = { id: "com.demo", name: "Demo", groups: [{
      key: 0, name: "周期弹窗", actionCd: 3000, resetMatch: "match", rules: [{ key: 0, matches: ['[text="关闭"]'] }],
    }] };
    const preview = describeRulePreview(app, snapshot, validation);
    expect(preview.summaries[0]).toContain("间隔至少 3 秒");
    expect(preview.summaries[0]).not.toContain("秒内");
    expect(preview.unknowns.join(" ")).toContain("事件节点");
    expect(preview.snapshotLabel).toContain("快照 #1");
    expect(preview.status).not.toContain("有效");
  });

  it("reports partial and unsatisfied rule conditions instead of implying a complete validation", () => {
    const app: AppRuleDraft = { id: "com.demo", name: "Demo", groups: [] };
    const partial = describeRulePreview(app, snapshot, {
      ...validation, status: "partial", diagnostics: ["版本范围信息不足"],
    });
    expect(partial.status).toContain("未完整验证");
    expect(partial.diagnostics).toContain("版本范围信息不足");
    const failed = describeRulePreview(app, snapshot, {
      ...validation, hitCount: 0, status: "unsatisfied", diagnostics: ["当前 Activity 不匹配"],
    });
    expect(failed.status).toBe("当前快照不满足规则条件");
  });

  it("describes a swipe rule with human trajectory, trigger-node wording and a device reminder", () => {
    const app: AppRuleDraft = {
      id: "com.demo", name: "Demo", groups: [{
        key: 0, name: "信息流滑动跳过", actionCd: 1200,
        rules: [{ key: 0, matches: ['[text="广告"][visibleToUser=true]'], swipeArg: screenUpSwipe }],
      }],
    };
    const preview = describeRulePreview(app, snapshot, { hitCount: 1, clickNodes: [], supportNodes: [] });
    expect(preview.summaries[0]).toContain("滑动（按屏幕·上滑，280ms）");
    expect(preview.status).toBe("当前快照命中 1 个触发节点");
    expect(preview.targetLabel).toBe("当前没有已确认的触发节点");
    expect(preview.unknowns.join(" ")).toContain("滑动惯性");
  });

  it("inherits group-level swipe config when the rule only carries matches", () => {
    const app: AppRuleDraft = {
      id: "com.demo", name: "Demo", groups: [{
        key: 0, name: "组级滑动", action: "swipe", actionCd: 1200, swipeArg: screenUpSwipe,
        rules: [{ key: 0, matches: ['[text="上滑"][visibleToUser=true]'] }],
      }],
    };
    const preview = describeRulePreview(app, snapshot, { hitCount: 1, clickNodes: [], supportNodes: [] });
    expect(preview.summaries[0]).toContain("滑动（按屏幕·上滑，280ms）");
    expect(preview.status).toBe("当前快照命中 1 个触发节点");
    expect(preview.unknowns.join(" ")).toContain("滑动惯性");
  });

  it("describes a click-position rule with anchor-node wording, 偏移点击 summary, and GKD 轨迹提示 reminder", () => {
    const app: AppRuleDraft = {
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "弹窗关闭",
        actionCd: 1200,
        rules: [{
          key: 0,
          matches: ['@ViewGroup[visibleToUser=true] > [text="限时邀1位好友立得"]'],
          action: "clickCenter",
          position: { right: "-width * 0.0557", top: "-height * 0.0569" },
        }],
      }],
    };
    const preview = describeRulePreview(app, snapshot, {
      hitCount: 1,
      clickNodes: [],
      supportNodes: [],
    });
    expect(preview.summaries[0]).toContain("偏移点击（按节点 · 右外 5.6%, 上外 5.7%）");
    expect(preview.status).toBe("当前快照命中 1 个锚点节点");
    expect(preview.targetLabel).toBe("当前没有已确认的锚点节点");
    expect(preview.unknowns.join(" ")).toContain("轨迹提示");
    expect(preview.unknowns.join(" ")).toContain("红点");
  });

  it("explicitly marks legacy group-level position as ignored by GKD and prompts migration", () => {
    const app: AppRuleDraft = {
      id: "com.demo",
      name: "Demo",
      groups: [{
        key: 0,
        name: "遗留组级偏移",
        action: "clickCenter",
        position: { right: "-width * 0.0557", top: "-height * 0.0569" },
        rules: [{
          key: 0,
          matches: ['[text="弹窗"][visibleToUser=true]'],
        }],
      }],
    };
    const preview = describeRulePreview(app, snapshot, {
      hitCount: 1,
      clickNodes: [],
      supportNodes: [],
    });
    expect(preview.summaries[0]).toContain("组级遗留");
    expect(preview.summaries[0]).toContain("已忽略");
    expect(preview.summaries[0]).toContain("请迁移");
    expect(preview.unknowns.some((u) => u.includes("组级") && u.includes("忽略"))).toBe(true);
  });
});
