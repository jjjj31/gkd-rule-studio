---
title: 梳理现有代码库中点击偏移（position）的可复用底座与扩展冲突点
status: closed
labels:
  - wayfinder:research
mode: AFK
assignee: codebase-position-auditor
blocked_by: []
---

# 梳理现有代码库中点击偏移（position）的可复用底座与扩展冲突点

## 问题

在设计点击偏移的数据模型、画布交互、本地生成、AI 辅助与多步流程前，需要基于代码库现状（优先使用 `code-review-graph` 追踪调用链与影响面）全面盘点已有基础设施与隐含假设冲突：

1. **已有坐标/校验/序列化底座的可复用度**：
   - `src/types/ruleDraft.ts`（`GkdPosition`、`RuleSettings`、`RuleDraft`、`RuleActionPlan`）、`src/lib/swipeExpression.ts`、`src/lib/gkdRuleValidation.ts`、`src/lib/actionPlan.ts`、`src/lib/testSubscription.ts`、`src/lib/customScenario.ts` 目前对 `position` 已经做到什么程度？
   - 哪些函数已通用化，哪些命名或实现仍强耦合 `swipe`（如 `normalizeSwipeArgForCompare`、`swipeGuardrails.ts`、`swipeTrajectory.ts`）？
   - `gkdRuleValidation.ts` 当前对 `clickNode` + `position`、`longClickCenter` + `position`、`position` 落点越界等是否有校验缺口？
2. **画布、选点与放大镜交互现状**：
   - `src/components/AndroidLiteApp.tsx` 及画布组件中，截图点击、放大镜选点、命中绿框/支持橙框叠加、滑动拖拽手柄（`SwipeTrajectoryBar.tsx` 及画布覆盖层）是如何分层处理触控事件的？
   - 点击偏移新增「锚点节点框 + 落点十字准星/连线 + 拖拽/放大镜定落点」时，有哪些触控冲突、性能风险或 Chromium 74 兼容约束需要注意？
3. **本地候选生成、排序与场景预设冲突点**：
   - `selectorGenerator.ts`、`riskScore.ts`、`actionPlan.ts` 中有哪些逻辑默认“最终点击节点必须可点击 / 不可点击扣分 / 优先找可点击祖先”？在点击偏移模式下（锚点可能是不可点击的 `TextView` 或外层 `ViewGroup`），哪些地方需要像滑动模式一样分流或重构？
   - 多快照验证（`multiSnapshotValidation.ts`）目前是否支持对 `position` 做跨快照求值与越界检查？
4. **AI 链路与存量规则编辑现状**：
   - `helpPrompt.ts`、`aiRuleContract.ts`、`aiModel.ts`、`aiCandidateVerification.ts`、`AndroidAiPanel.tsx`、`AndroidAiShared.ts` 当前如何对待 `position`（提示词是否允许、AI 输出后是否会被覆盖/剥离、去重指纹与验靶如何处理）？
   - 多步流程（Flow）、条件编辑器（`ConditionEditor.tsx` 目前标为“自定义坐标（只读）”）和订阅规则库导入回显（`SubscriptionLibrary`）对存量 `position` 规则有哪些截断、丢失或只读限制？

## 解决结论

已完成基于 `code-review-graph`（提交 `2238edc51092`）与逐行源码核验的全量代码库审计，详细报告见：[gkd-click-position-codebase-audit-2026-12-20.md](../../research/gkd-click-position-codebase-audit-2026-12-20.md)。

核心结论：
- **底座可复用度高但未接通点击偏移**：`swipeExpression.ts` 的 `evaluateGkdPosition`、`normalizeSwipeArgForCompare` 与 `testSubscription.ts` / `aiCandidateVerification.ts`（含 `candidateCoreFingerprint`）均已兼容 `position`，但 `RuleSettings`、`RuleActionPlan`、`customScenario.ts`、运行期越界门禁及 `multiSnapshotValidation.ts` 仅接通 `swipeArg` 而未覆盖 `position`。
- **校验与门禁缺口**：`gkdRuleValidation.ts` 仅拦截 `swipe + position`，完全放行 `clickNode`/`longClickNode`/`back`/`none` 混带 `position`，且缺乏运行期落点越界/除零门禁。
- **本地引擎与画布冲突**：非 `swipe` 模式下 `selectorStrategies.ts`（`@` 抬升）、`regionCandidates.ts`（`visualTargetRank`）、`actionPlan.ts`（`-12/-60`）、`riskScoring.ts`（`-8/-22` 不可点、`-18/-35/-60` 大容器、`-90` 遮罩/CTA）均默认命中节点即最终可点小按钮，会破坏锚点坐标基准或误杀大容器锚点；画布侧需复用 `canvasPickIntent` 锁定锚点并用 2.6× 相对位移放大镜精调落点（避免手柄绝对拖拽手指遮挡）。
- **AI 与存量编辑**：`aiModel.ts` 解析与 `repairAiCandidate` / `subscriptionLibrary.ts` / `conditionEditor.ts` 均无损保留 `position`，但 `aiRuleContract.ts` / `helpPrompt.ts` 未开放 `position` 契约且反馈历史会强制禁复现失败 selector，需参照滑动模式补齐按需契约注入、验靶门禁与“仅调 `position`”反馈类。

