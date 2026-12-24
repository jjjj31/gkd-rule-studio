---
title: 确定 Compose 语义设计令牌层与经典赛博特效的精确规格
labels:
  - wayfinder:grilling
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
blocked_by:
  - 盘点 WebView 设计令牌与 46 个 Lucide 图标映射清单
---

## 问题

基于盘点出的 `--gkd-*` 令牌与 46 个 Lucide 图标清单，确定 Android Compose 端视觉底座的架构与精确规格：

1. 决定自定义语义令牌体系（如 `LocalGkdTokens`：`colors` / `shapes` / `metrics` / `chrome`）与 Material 3 `ColorScheme` 的分层关系，避免再次受制于 Material 3 默认粗圆角和单一表面层级。
2. 确定 5 套**视觉预设**在 Compose 端的差异化形态表达，特别是 **Material You 动态壁纸色**（Android 12+ 动态取色与低版本回落）如何无缝映射到语义令牌，以及**经典赛博**预设的斜切角（`CutCornerShape`）、等宽字体、青/品红发光边框与背景扫描线的精确实现与性能红线。
3. 确定 46 个 Lucide 线性图标的落地方案（`ImageVector` vs VectorDrawable XML）与统一的基础原语组件清单（卡片、主/次/危险按钮、分段切换、芯片、输入框、气泡提示）。
4. 确定废弃一次性原型目录 `nativeui/prototype/` 及 `NativeStudioActivity` / `UiRuntimeRouter` 预览挂钩的精确清理时机与方式。

## 结论

已定稿 `LocalGkdTokens` + `GkdLucideIcons` + `GkdPrimitives` 底座规格与废弃原型清理计划，见 [webview-parity-spec.md](../webview-parity-spec.md)。
