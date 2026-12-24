---
title: 原生界面 1:1 还原 WebView 视觉系统路线图
labels:
  - wayfinder:map
status: ready-for-execution
tracker: local-markdown
---

## 目的地

将 GKD Rule Studio Android 原生 Jetpack Compose 界面全面对齐现有 WebView 版的 Google 多预设视觉设计系统：完整搬迁 5 套**视觉预设**（Material 3 晴空 / Google Workspace / Google AI Studio / Material You 动态壁纸色 / 经典赛博）× 浅/深**明暗模式** × 标准/大号两档字号的语义设计令牌与 46 个 Lucide 线性矢量图标，覆盖主壳 4 个一级页面、选点工作台与全部弹窗/抽屉；每个模块均通过「WebView vs Compose 真机同屏对照截图」验收，同时守住 R8 精简包体积红线、清理废弃的 4 套实验原型，并继续维持双壳安全共存。

## 笔记

- 领域术语严格遵循 [CONTEXT.md](../../../CONTEXT.md)（特别是**视觉预设**、**明暗模式**、**动态壁纸色**、**快照**、**选点**、**候选**、**触发节点**、**滑动轨迹**）。
- 权威视觉来源为仓库现有 WebView 样式与组件：[src/styles/tokens.css](../../../src/styles/tokens.css)（579 行，9 组语义令牌）、[src/styles/google-shell.css](../../../src/styles/google-shell.css)（1308 行）、[src/styles/workspace-google.css](../../../src/styles/workspace-google.css)（1622 行）、[src/styles/settings-google.css](../../../src/styles/settings-google.css)（456 行）、[src/styles/submodules-google.css](../../../src/styles/submodules-google.css)（189 行）及组件内 46 个 `lucide-react` 图标。
- 当前已接通 R8 代码混淆与资源裁剪（`package:release` 实测 2.46 MB，已装机零崩溃）；视觉还原全过程不得引入 `material-icons-extended` 等膨胀依赖。
- 本地 Markdown 跟踪器位于 `docs/wayfinder/webview-parity/`，与已关闭的上一阶段主架构重构地图 [gkd-rule-studio-native-rearchitecture.md](../gkd-rule-studio-native-rearchitecture.md) 独立维护。
- 每个会话按需查阅的技能：`wayfinder`、`grilling`、`domain-modeling`；本轮规划不修改 `site/`、根目录 `admin/`、`server/feedback/`，且规划阶段不改业务代码。

## 已有决策

- [原生界面还原 WebView 视觉的覆盖边界](decisions/parity-destination-scope.md) — 完整对齐 WebView 全部视觉系统（5 套预设 × 明暗双模式语义令牌、46 个 Lucide 图标、全部 4 个主页面、工作台与所有弹窗/抽屉）。
- [真机同屏对照与 R8 体积双红线验收机制](decisions/visual-verification-baseline.md) — 先采集 WebView 版各主页面与关键预设基准截图，每个模块改完均打 R8 精简包装机抓屏，与 WebView 原图同屏并排对比过关后再推进下一模块。
- [WebView 形态还原与原生交互的取舍原则](decisions/component-fidelity-principle.md) — 视觉严格贴近 WebView 形态（用自定义 Compose 语义令牌与基础组件 1:1 复刻，含经典赛博斜切角与扫描线），底层交互保留原生流畅滚动、2.6× 画布手势与系统返回。
- [双壳安全收口与废弃原型的清理边界](decisions/exit-criteria-and-cleanup.md) — 视觉全量对齐、同屏验收全过、清理废弃的 4 套实验原型（`nativeui/prototype/`）并守住 R8 精简包体积红线；默认启动引擎仍维持可手动切换，待真机日常用顺后再切默认。
- [采集 WebView 版真机同屏基准截图集](tickets/capture-webview-baseline.md)（已关闭）— 已在 `390×844 @2x` 视口采集 24 张覆盖 4 套代表预设、全部一级页面、选点工作台与关键弹窗的高清基准图（存 `.scratch/webview-parity-baseline/`）。
- [盘点 WebView 设计令牌与 46 个 Lucide 图标映射清单](tickets/inventory-tokens-and-lucide-icons.md)（已关闭）— 已机械提取 9 组预设 × 50 项语义令牌（450 条）与 46/46 个 Lucide 图标（148 个原语，0 遗漏），产出 [tokens-and-icons-manifest.json](tokens-and-icons-manifest.json) 与 [tokens-and-icons-inventory.md](tokens-and-icons-inventory.md)。
- [确定 Compose 语义设计令牌层与经典赛博特效的精确规格](tickets/compose-design-token-architecture.md)（已关闭）— 确定 `LocalGkdTokens` + 自动生成单文件 `GkdLucideIcons.kt` + 统一 `GkdPrimitives.kt` 原语层、Android 12+ `Material You` 派生映射、赛博切角/扫描线/顶边青光条实现与旧原型清理方案，详见 [webview-parity-spec.md](webview-parity-spec.md)。
- [确定主壳与四大一级页面的 WebView 1:1 结构对照规格](tickets/main-shell-and-tabs-parity-spec.md)（已关闭）— 确定统一 `GkdTopAppBar`、64×32 胶囊底栏、首页紧凑连接条与悬浮多选条、分组设置页（行内字号分段 + `AppearanceSheet` 2 列网格抽屉）、规则库与测试管理页结构规范。
- [确定工作台画布与五标签面板的 WebView 1:1 视觉规格](tickets/workspace-canvas-and-panels-parity-spec.md)（已关闭）— 确定顶部 meta 栏与单/多步及点击/滑动分段、暗灰舞台 `#1c1e22` + 双层节点框 + 左下胶囊图例、4/5 栏图标+中文子标签与全部候选抽屉规格。
- [确定次级弹窗与全屏浮层的统一还原规格](tickets/dialogs-and-sheets-parity-spec.md)（已关闭）— 确定 `GkdModalDialogShell` / `GkdBottomSheetShell` / `GkdFilledTextField` 统一规范，覆盖 AI 配置、打码、公告、反馈、自更新、调试日志、支持能力速查与支持作者。

## 尚未明确

- 无（规划阶段全部 6 张票据与 4 项初始决策已全部关闭，迷雾清零，已进入并发实施与真机同屏对照验收阶段）。

## 范围外

- 改动 WebView 版自身的视觉设计、CSS 令牌或业务交互（WebView 版在本路线中仅作为只读视觉基准）。
- 将 GKD Rule Studio 并入 GKD 主应用或改造为 GKD 内部页面。
- 直接修改 `site/`、根目录 `admin/` 或 `server/feedback/`。
- 在视觉验收完成前就强制把默认启动引擎切为 Compose 或删除经典 WebView 壳。
- 引入重型第三方图标库（如 `material-icons-extended`）或破坏 R8 精简包体积红线。
