---
title: 梳理现有代码库中滑动规则的扩展点与假设冲突
status: closed
labels:
  - wayfinder:research
mode: AFK
assignee: codebase-swipe-auditor
blocked_by: []
---

# 梳理现有代码库中滑动规则的扩展点与假设冲突

## 问题

当前 GKD Rule Studio 主要围绕「选点（Pick）→ 命中可点击节点 → 生成点击规则」构建。在设计滑动规则的数据结构与交互前，需要系统盘点当前 `src/` 代码库里哪些模块已经兼容 `swipe`/`swipeArg`，哪些地方隐含了“规则即点击”的假设，以便后续决策不遗漏关键改造面：

1. **类型与草稿模型**：`RuleDraft`、`RuleSettings`、`RuleActionPlan`、`FlowStep`、订阅库读写与 JSON5 序列化/反序列化，目前在哪些节点会丢失或忽略 `swipeArg`？
2. **校验与测试层**：`gkdRuleValidation.ts`（特别是 `checkOptionalPosition` / `checkOptionalSwipeArg`）、`testSubscription.ts`、规则静态验证（`clickNodes` 语义）当前如何处理 `action: "swipe"`？
3. **本地生成与评分层**：候选生成策略、`actionPlan.ts`、`ruleSettings.ts` 预设、风险评分与规则摘要（`authoringPreview.ts` 等），哪些逻辑会把 `clickable=false` 或非点击目标当成缺陷或强行改写为 `clickCenter`？
4. **工作区交互与截图叠加层**：截图选点、拖拽放大镜、重叠节点消歧、候选卡片、条件编辑器，在触控事件和叠加绘制上有哪些已有机制可复用或可能与滑动轨迹拖拽冲突？
5. **AI 辅助链路**：`aiRuleContract.ts`、求助提示词构建、候选提取与 `aiCandidateVerification.ts` 校验、多轮失败反馈表单，目前对 `swipe` / `swipeArg` 支持到哪一步？

## 解决结论

已完成 `src/` 全链路审计，详见完整报告：[gkd-swipe-codebase-audit-2026-12-15.md](../../research/gkd-swipe-codebase-audit-2026-12-15.md)。

- **类型与序列化**：订阅库（`subscriptionLibrary.ts`）、测试订阅（`testSubscription.ts`）、AI 规则归一化与设备下发（`deviceApi.ts`）因对象展开已可透传运行时 `swipeArg`，但 `RuleSettings`、`RuleDraft`、`RuleActionPlan`、`FlowRuleStep` 及 `createRuleDraft` / `applyActionPlanToRule` / `parseCustomScenario` 均未建模 `swipeArg`；此外 `wasSelectorImported` 只按 `matches` 判重，同一选择器配不同 `action`/`swipeArg` 会误报已导入。
- **校验层**：`gkdRuleValidation.ts` 虽允许 `swipe` 与 `swipeArg`，但 `checkOptionalSwipeArg` 将 `end` 视为可选、允许 `duration <= 0`、不做 `action` 与 `swipeArg` 联动校验，且 `strict` 模式未穿透 `swipeArg`/`position` 内部未知键。
- **本地生成与评分**：`actionPlan.ts` 会先写入 `clickCenter` 风险说明并对非可点击目标扣分；`riskScoring.ts` 未对 `swipe` 豁免 `clickable=false`（`-22`）和大容器/广告容器惩罚（`-35 ~ -90`）；`conditionEditor.ts` 的 `RULE_FIELDS` 白名单会直接拒绝任何含 `swipeArg` 的候选。
- **画布与工作区**：`ScreenshotCanvas.tsx` 可复用 `ImageBox`、双向坐标换算与放大镜，但叠加起终点手柄拖拽必须隔离舞台级 `setPointerCapture`、2 秒空闲滚动放行（`nextTouchIsScrollRef`）、相对位移拖拽语义以及桌面 `click` 冒泡；工作区当前缺少 `action`/`swipeArg` 编辑与摘要展示。
- **AI 链路**：`aiCandidateVerification.ts` 已在 `NON_CLICK_ACTIONS` 中豁免了 `swipe` 的点击类惩罚，但 `aiRuleContract.ts` 未文档化 `swipeArg`，`helpPrompt.ts`/`flowDraft.ts` 会对 `clickable=false` 无条件注入 `clickCenter` 警示，且 `candidateCoreFingerprint` 遗漏 `swipeArg` 会导致同选择器不同滑动参数的候选在去重时被静默丢弃；多轮反馈历史亦未携带 `swipeArg` 且“禁重 selector”与滑动调参冲突。
