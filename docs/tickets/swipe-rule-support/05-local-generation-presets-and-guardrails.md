---
title: 设计本地滑动候选生成、预设场景与防误滑护栏策略
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 01-gkd-swipe-spec-and-community-practices.md
  - 03-domain-model-and-coordinates.md
---

# 设计本地滑动候选生成、预设场景与防误滑护栏策略

## 问题

结合 [调查 GKD 官方与社区的滑动规则规范及实战坑点](01-gkd-swipe-spec-and-community-practices.md) 的社区经验与 [确定滑动规则的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-coordinates.md) 的模型定义，决定本地生成链路如何适配滑动规则：

1. **特征节点选择器生成**：在滑动规则中，用户选中的特征节点（如「广告」文字标签）往往本身 `clickable=false`。本地策略与排序应如何调整（不强行提升到可点击祖先、不触发 `clickCenter` 改写或不可点击惩罚），同时保证特征足够窄以防误触正常页面？
2. **滑动预设场景与防狂滑默认值**：
   - 应新增哪些开箱即用的滑动预设场景（例如「信息流/短视频划走」「卡片/横幅侧滑关闭」「开屏滑一滑跳过」等）？
   - 各自默认的 `actionCd`、`actionMaximum`、`resetMatch`、`matchTime`、`actionDelay` 和滑动 `duration` 如何设定，防止特征未及时消失时连续狂滑？
3. **风险提示与自然语言摘要**：
   - 哪些滑动配置应触发明确的风险提示（例如未限制 `activityIds`、无冷却/次数保护、轨迹起点落在屏幕边缘手势区、起终点距离过短或重合、时长极端）？
   - 规则摘要如何用普通用户一眼能懂的中文表述一条滑动规则？

## 解决结论

已完成本地生成、场景预设与防误滑护栏的 3 项核心决策：

1. **触发节点本地策略与点击偏向豁免**：
   - 滑动模式下优先精确命中用户选定的**触发节点**本身，屏蔽 `clickableAncestorFallback` 等强抬升可点击祖先的策略，且不让同框可点击节点压过用户选中的特征标签；所有本地滑动候选默认附加 **`[visibleToUser=true]`**，规避 `ViewPager` 离屏节点残留引发反复狂滑。
   - 豁免 `actionPlan.ts` 与 `riskScoring.ts` 对 `clickable=false` 的降权与 `clickCenter` 改写/文案污染；豁免对广告热区与“下载/福利”等危险 CTA 词的点击误触重罚；大容器面积惩罚按坐标基准区分（**按节点滑动**允许卡片/列表项容器，仅在**按屏幕滑动**且选中无具体文本/ID 的泛化整屏容器时保留防误触警示），同时完整保留唯一命中与跨版本稳定性打分。
2. **开箱即用的 3 个滑动预设场景与模式联动**：
   - **短视频/信息流自动划走（默认）**：按屏幕·上滑（`screenHeight * 0.72 → 0.28`，`280ms`），锁定当前 `activityIds`、`actionDelay: 200`、`actionCd: 1200`，不设 `actionMaximum`/`matchTime`。
   - **卡片/横幅侧滑关闭**：按节点·右滑（`width * 0.18 → 0.82`，`200ms`，可一键改左/下滑），锁定当前 `activityIds`、`actionDelay: 300`、`actionCd: 1200`，不设 `actionMaximum`。
   - **开屏/引导页单次滑动**：按屏幕·上滑（`280ms`），`matchTime: 10000`、`actionMaximum: 1`、`actionCd: 1200`、`resetMatch: "app"`、不限 `activityIds`。
   - 「运行场景」下拉列表随顶部 `[点击 | 滑动]` 模式自动分组/过滤，切换模式时自动记忆各自上次所选场景，互不污染；自定义场景同步支持保存滑动参数。
3. **风险分级护栏与自然语言摘要**：
   - **硬阻断（拦截测试与导出）**：缺 `swipeArg`、缺正整数 `duration`、坐标表达式非法/缺轴/含 `null` 键、起终点在当前快照求值越出屏幕边界。
   - **软警示（扣分并给通俗改法，允许确认后测试）**：未限 `activityIds` 且无 `matchTime`；缺 `[visibleToUser=true]`；无 `actionMaximum` 且 `actionCd < 800ms`；起点落入系统边缘手势区（左右 10% / 顶底 8%）；起终点距离 `< 8%` 屏短边或重合；`duration < 100ms` 或 `> 500ms`；按节点滑动时触发节点尺寸过小（建议切按屏幕滑动）。
   - **自然语言摘要**：滑动规则下 `authoringPreview.ts` 与候选卡片统一将“点击目标”改标为“**触发节点**”，动作段直出方向/基准/时长（如 `滑动（按屏幕·上滑，280ms）` 或 `自定义轨迹`），并在待设备确认项中补充“滑动惯性、边缘手势拦截与切页效果需真机测试确认”。
