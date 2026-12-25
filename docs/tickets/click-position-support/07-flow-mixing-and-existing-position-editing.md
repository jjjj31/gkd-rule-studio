---
title: 确定多步流程混排、条件编辑与存量点击偏移规则兼容边界
status: closed
labels:
  - wayfinder:grilling
mode: HITL
assignee: wayfinder-session
blocked_by:
  - 03-domain-model-and-position-coordinates.md
  - 04-click-offset-entry-and-canvas-prototype.md
---

# 确定多步流程混排、条件编辑与存量点击偏移规则兼容边界

## 问题

基于 [确定点击偏移的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-position-coordinates.md)、[设计点击偏移的创建入口与截图交互原型](04-click-offset-entry-and-canvas-prototype.md) 与 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)，面向双端领域层（`FlowDraftAssembler.kt` / `TestSubscriptionState.kt` / `SubscriptionLibraryLogic.kt` 及 TS 镜像）与原生 Compose 工作区（`FlowStepsPanel.kt` / `WorkspaceSwipeFlowLogic.kt` / `LibraryScreen.kt`），拍板多步流程与存量规则编辑边界：

1. **多步流程（Flow）混排**：
   - 同一流程中混排「普通点击」「点击偏移」「滑动」步骤时，各步骤的 `positionDraft`、规则级产物 `position`、导入去重键、测试写入与多快照跨分辨率验界如何彻底隔离且互不覆盖？
2. **条件编辑与动作切换边界**：
   - 用户微调锚点选择器或修改 `action`（例如从 `clickCenter` 改成 `clickNode`、`click` 或 `swipe`）时，已配置的 `position` 应如何保留草稿、阻断静默失效组合或允许一键清除？WebView 过渡壳中的 `ConditionEditor` 如何保持只读无损透传？
3. **存量 `position` 规则导入与二次编辑**：
   - 从订阅规则库导入带 `position` 的存量规则（包含历史误写的组级 `position`、`right`/`bottom`、`x`/`y` 跨轴混搭、`random`、复杂四则表达式、以及 `longClickCenter` + `position`）时，如何识别 GKD `v1.13.2` 会静默丢弃的组级 `position` 并提示/迁移至规则级，如何在原生 Compose 画布无损回显预览落点，用户拖动微调后再转回 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md) 的标准智能表达式？

## 解决结论

已完成多步流程三态混排、单步记忆与存量规则编辑兼容的 2 组边界决策：

1. **多步流程（Flow）三态混排、双门禁与单步快照记忆**：
   - 每个 `FlowRuleStep` 独立承载 `positionDraft`（与 `swipeDraft` 平行互不串扰）；原生 Compose 步骤条卡片徽章扩展为三态（`点击` / `偏移 · 右外 5.6%, 上外 5.7%` / `滑动 · 上滑 280ms`），切换步骤时画布绿锚点框、珊瑚红落点准星与 `ClickPositionBar` 自动同步。
   - 流程装配严格遵循 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)：`action: "clickCenter"` 与 `position` 仅落各自规则级并串联 `preKeys`；前一步为滑动或偏移且后一步依赖界面变化时给轻提示提醒留出 `actionDelay`；多步 Prompt 按步注入对应契约（不再对偏移步骤输出 `@` 抬升警示）。
   - 复制/加入测试/写入 GKD 前统一过双硬门禁（滑动步走 `collectAppDraftSwipeHardErrors`，偏移步走 `collectAppDraftPositionHardErrors`）；已导入判重继续使用 `matches + action + 规范化 swipeArg/position`（并按 ADR-0007 仅以规则级为准）。
   - 单步工作区的快照记忆 `WorkspaceSnapshotMemory` 同步在内存中缓存各快照上次编辑的 `positionDraft`，切回同一快照时不丢刚调好的偏移落点。
2. **存量 `position` 规则无损回显、历史组级迁移与条件编辑边界**：
   - **复杂表达式与 `longClickCenter` 无损回显**：经外部 AI 粘贴或存量草稿进入原生 Compose 画布的 `right`/`bottom`、跨轴混搭（如 `x + top`）、含 `random`（画布预览固定 `random = 0.5` 求值，不改写原式）或复杂四则表达式，统一标为 `anchor = "custom"` 照常渲染锚点框与落点红准星；仅当用户主动拖 2.6× 放大镜或点 `±2px` 微调后，才转为当前基准的 ADR-0007 标准智能公式。存量 `longClickCenter + position` 画布照常预览、导出保留 `action: "longClickCenter"`。
   - **订阅规则库与历史组级 `position` 处理**：订阅规则库对含 `position` 规则组挂 `含偏移坐标` 轻徽章并 100% 无损透传；检测到历史误写在规则组级的 `position` / `action` / `swipeArg` 时标出兼容警告（提示 GKD `v1.13.2` 会静默丢弃），载入编辑或修复时自动下沉迁移至各未显式覆盖的子规则级。
   - **动作切换与条件编辑边界**：从点击偏移切去「滑动」模式保留 `positionDraft` 但不输出 `position`；在 `conditionEditor.ts` 中将 `"position"` 补齐进 `RULE_CONTENT_FIELDS`、`ACTION_PLAN_FIELDS`、`actionPlanFromRule` 与 `preservedRuleFields`，在过渡壳 WebView 中维持只读无损透传与人话摘要（引导回原生画布微调）；当用户将带 `position` 规则的 `action` 改成了 `click` / `clickNode` / `longClick` / `longClickNode` / `back` / `none` 等静默失效组合时，字段旁报错并提供「切回 `clickCenter` / 清除偏移坐标」一键修正。
