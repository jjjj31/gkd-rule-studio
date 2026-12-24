---
title: 盘点 WebView 设计令牌与 46 个 Lucide 图标映射清单
labels:
  - wayfinder:task
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
---

## 问题

在设计 Compose 语义设计令牌层之前，需要从仓库现有前端源码中做一次无遗漏的机械盘点，产出可供后续决策直接引用的结构化对照清单：

1. 完整提取 [src/styles/tokens.css](../../../../src/styles/tokens.css) 全部 9 组（5 套**视觉预设** × 浅/深**明暗模式**，含经典赛博固定深色）的 35+ 个 `--gkd-*` 语义令牌精确取值，以及 [src/ui-motion.css](../../../../src/ui-motion.css) 中的动效时长与缓动曲线。
2. 梳理 [src/styles/google-shell.css](../../../../src/styles/google-shell.css)、[src/styles/workspace-google.css](../../../../src/styles/workspace-google.css)、[src/styles/settings-google.css](../../../../src/styles/settings-google.css) 与 [src/styles/submodules-google.css](../../../../src/styles/submodules-google.css) 中高频复用的间距、字号、边框、阴影和组件尺寸常量。
3. 列出全部 46 个 `lucide-react` 图标在 WebView 中的具体使用页面、语义用途与来自本地 `node_modules/lucide-react` 的原始 SVG path 数据来源，并评估转为 Compose `ImageVector` vs Android VectorDrawable XML 对 R8 体积和编译速度的差异。

## 结论

已提取 `tokens.css` 全部 9 组预设 × 50 项语义令牌（450 条）与 46/46 个 Lucide 图标（148 个基础原语），产出 [tokens-and-icons-manifest.json](../tokens-and-icons-manifest.json) 与 [tokens-and-icons-inventory.md](../tokens-and-icons-inventory.md)。确定以脚本生成单文件 `GkdLucideIcons.kt`（~15 KB）替代 XML。
