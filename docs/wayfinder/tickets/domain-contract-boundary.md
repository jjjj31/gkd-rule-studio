---
title: 定义网页与 Android 共用的领域契约边界
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by:
  - 建立现有功能保留矩阵
---

## 问题

根据功能保留矩阵，确定快照、节点、选点、候选、验证结果、规则、流程、订阅和导出结果哪些属于跨端领域模型，哪些属于平台适配层，哪些属于界面状态。为每个跨端对象定义 JSON 契约、版本策略、错误模型和不可变数据边界，避免把 React 状态或 Android View 状态直接当成领域数据。

## 结论

已完成跨端领域契约边界定义，完整规范见 [网页与 Android 共用的领域契约边界](../domain-contract-boundary.md)。

- **三层切分**：明确跨端领域层（不可变纯函数）、平台适配层（网络/图片/存储/文件/系统桥接）、界面状态层（弹窗/Tab/加载态/表单草稿报错）的边界，并标出现有代码中的 4 处漏水点（`screenshotUrl`、节点对象直接嵌套、`FlowRuleStep` 过重、`thumbnailUrl`）。
- **选择器引擎已锁定**：实测确认 `@gkd-kit/selector@0.6.1` 为 37 个纯 Kotlin 源码文件（仅 1 个正则 `expect` 函数）；已与用户确认 Android 端建立本地 `:gkd-selector` 子模块复用同源官方 Kotlin 源码，与网页端 100% 零漂移（同步记录 `GPL-3.0-only` 许可义务与版本同步锁定）。
- **版本与错误模型**：对外 GKD 产物严守 GKD `>= 1.13.0` 纯净格式（零私有字段、零 `null` 键）；内部持久化与 `contracts/fixtures/` 黄金样例采用显式整数 `schemaVersion` 与结构化 `DomainError`（`code`/`severity`/`field`/`message`/`hint`）。
- 已解除下游票据 [确定 Kotlin 规则逻辑移植顺序与一致性验证](kotlin-port-order-and-parity.md) 的前置阻塞。


