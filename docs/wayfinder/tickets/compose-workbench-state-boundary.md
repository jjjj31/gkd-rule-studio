---
title: 确定 Compose 工作台的页面与状态边界
labels:
  - wayfinder:prototype
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by:
  - 建立现有功能保留矩阵
  - 验证 Compose 原生工程基础
---

## 问题

设计 Android 原生工作台的导航和状态边界，覆盖首页、快照获取、截图选点、候选、规则导出以及后续 AI、测试、流程和设置入口。确定哪些状态由应用控制器持有，哪些状态属于工作台，返回键如何处理，快照恢复如何工作，以及页面如何通过领域状态和操作命令通信。

## 结论

已完成 Compose 页面与状态边界设计，完整文档见 [Compose 工作台的页面与状态边界设计](../compose-workbench-state-boundary.md)。

- **两层骨架 + 显式浮层栈**：主壳底部 4 Tab（快照 / 规则库含详情子页 / 测试 / 设置）+ 全屏工作区（顶部画布 + 5 Tab）+ 显式 `List<StudioOverlay>` 浮层栈，取代现有 16 个零散布尔弹窗开关。
- **三类控制器状态切分**：`AppController` 持跨页共享连接/缓存/测试集/AI 配置/外观/公告；4 个主 Tab 控制器各自隔离局部交互态；`WorkspaceController` 内再拆 `StageSlice` / `AuthoringSlice` / `FlowSlice` / `AiSlice` 四切片，避免重演 7,700 行单组件耦合。
- **单向通信与 8 级返回栈**：UI 只读不可变 `UiState`、只发 `Command`、一次性副作用走 `Effect`；硬件返回按 8 级优先级逐层消费（保留删除进行中防误退，新增取消“加特征/重选触发节点”态保护）。
- **三层快照恢复**：`SavedStateHandle` 仅存轻 ID（防 Binder 溢出），配合内存 LRU 热缓存与轻量 `snapshot-memory` 持久化，实现切快照/进程重建无损恢复。
- 已解除下游票据 [确定 WebView 与 Compose 的共存迁移策略](webview-compose-migration.md) 的前置阻塞。


