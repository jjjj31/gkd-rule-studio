---
title: 确定 WebView 与 Compose 的共存迁移策略
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by:
  - 建立现有功能保留矩阵
  - 确定 Compose 工作台的页面与状态边界
---

## 问题

确定 Android 原生页面与现有 WebView 页面如何在迁移期共存，如何按功能切换，如何保留旧页面作为回退，哪些黑屏防护继续保留，以及达到什么条件后才能移除 WebView。迁移策略必须支持原生主版本逐步扩大，同时不让网页版本和未迁移功能失去可用性。

## 结论

已完成共存迁移与退场策略定稿，完整规范见 [WebView 与 Compose 的共存迁移策略](../webview-compose-migration.md)。

- **双 Activity 并行（不做 Tab 内嵌 WebView）**：保留 `MainActivity` 完整 WebView 壳与全部黑屏护栏；新建 `NativeStudioActivity` 承载 Compose 主壳；由 `SharedPreferences` 键 `gkd_ui_runtime_engine` 控制入口与回退。
- **按波次平滑切流**：Wave 0–1 默认仍走 WebView（设置页提供原生体验入口）；Wave 2 完成后切换为 Compose 默认启动，未原生化的 Wave 3/4 入口平滑跳入 `MainActivity` 对应 Tab 并保留「切回经典 WebView 模式」应急开关与 30 秒连续双崩溃自动熔断回落。
- **数据同步与黑屏防护延续**：12 项原生镜像键实时互通，4 项纯浏览器存储按波次做一次性静默导迁；迁移期内完整保留 ADR-0006 看门狗、Chromium 74 兼容检查和 `onRenderProcessGone` 重建机制。
- **6 条退场硬门槛**：41 项能力全量验收、双端黄金样例 100% 通过、旧版覆盖安装零丢数据、多机型真机验证、至少 1 个默认 Compose 稳定过渡版，且网页版 `src/` 永久独立保留。


