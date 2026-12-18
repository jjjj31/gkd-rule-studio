---
title: Android 版 GKD Rule Studio 滑动规则一等能力规划地图
labels:
  - wayfinder:map
tracker: local-markdown
created: 2026-12-15
---

# Android 版 GKD Rule Studio 滑动规则一等能力规划地图

## 目的地

产出 Android 版 GKD Rule Studio「滑动规则」一等能力的完整产品设计规格（目标落盘 `docs/specs/swipe-rule-support-spec.md`）：覆盖单指线性滑动的两大主流模式（**认特征滑屏**、**认节点滑节点**）及现有「流程（Flow）」内步骤混排；采用「快捷方向预设 + 截图拖拽微调」双轨交互，打通本地生成、内置/外部 AI 辅助生成、轨迹预览、防误滑护栏与测试导出闭环，在所有关键决策落定后交接进入实现。

## 笔记

- **领域与代码范围**：默认仅限 Android 版 GKD Rule Studio（`src/`、`android/`、`index.html` 与配套文档/测试），不改动 `site/`、根目录 `admin/`、`server/feedback/`；前端产物需满足 Chromium 74 基线（[ADR-0003](../../adr/0003-minimum-webview-chrome87-baseline.md)）。
- **每个会话应查阅的参考**：项目领域术语见 [CONTEXT.md](../../../CONTEXT.md)；决策类 ticket 遵循 `grilling` + `domain-modeling` 技能，交互验证遵循 `prototype` 技能，外部/代码调查遵循 `research` 技能。
- **本地 Markdown 跟踪器约定**：本仓库不使用 GitHub Issue，也不向远端推送临时研究分支。本目录下除本文件外，每个 `NN-*.md` 即为一个子 ticket，其状态、类型标签（`wayfinder:research` / `wayfinder:grilling` / `wayfinder:prototype` / `wayfinder:task`）、认领人（`assignee`）和阻塞关系（`blocked_by`）记录在 YAML frontmatter 中。
  - **前沿查询**：扫描本目录 `NN-*.md`，筛选 `status: open`、未认领（`assignee: null`）且 `blocked_by` 指向的 ticket 均已 `status: closed` 的项。
  - **研究产出**：AFK 研究报告归档于 `docs/research/`，并在对应 ticket 的解决评论中附上链接，再将一行摘要写入下方「已有决策」。
- **固定偏好**：面向不熟悉 GKD 选择器与 `swipeArg` 语法的普通用户，降低理解门槛，强调防误滑/防狂滑护栏。

## 已有决策

<!-- 索引——每个已关闭 ticket 一行：足以判断相关性，然后点击链接获取 ticket 中的详细内容 -->

- [调查 GKD 官方与社区的滑动规则规范及实战坑点](01-gkd-swipe-spec-and-community-practices.md) — GKD v1.13+ 滑动强制正整数 duration、双轴无 null 键 Position 及 9 变量纯四则表达式，须显式 action:"swipe"。
- [梳理现有代码库中滑动规则的扩展点与假设冲突](02-codebase-swipe-extension-points.md) — 代码库仅弱兼容 swipe 枚举与透传，缺 swipeArg 类型与严格校验，本地评分、条件编辑、画布触控及 AI 提示词/去重均隐含“规则=点击”冲突。
- [确定滑动规则的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-coordinates.md) — 固化触发节点/滑动轨迹/两档坐标基准术语，采用草稿与规则级产物分层、内置 GKD v1.13+ 纯四则求值校验器且不走 /api/execSelector（见 [ADR-0005](../../adr/0005-swipe-rule-model-and-v113-coordinate-contract.md)）。
- [设计滑动规则的创建入口与截图双轨交互原型](04-swipe-authoring-and-canvas-prototype.md) — 选定改进版变体 A：顶部分段「点击|滑动」+ 未选特征先引导不画箭头 + 选完同屏展开轨迹条与独立隔离拖拽圆点 + 边缘手势警示带（见[原型存档](../../research/swipe-interaction-prototype-2026-12-16.html)）。
- [设计本地滑动候选生成、预设场景与防误滑护栏策略](05-local-generation-presets-and-guardrails.md) — 滑动候选豁免点击偏向并默认加 `[visibleToUser=true]`，新增 3 套按模式过滤的滑动预设与防狂滑默认值，明确硬阻断/软警示分级及人话轨迹摘要。
- [设计 AI 辅助的滑动生成、校验与失败反馈闭环](06-ai-swipe-generation-and-verification.md) — 按模式分流注入 v1.13+ 滑动契约与参考轨迹，修指纹去重、支持画布原地微调 AI 轨迹，分根因放宽禁重 selector 并内嵌 GKD「轨迹提示」轻引导。
- [确定多步流程混排与存量滑动规则二次编辑边界](07-flow-mixing-and-existing-swipe-editing.md) — Flow 每步独立承载滑动与跨分辨率多快照验界，导入去重纳入 action/swipeArg，条件编辑器对 swipeArg 只读透传且无损回显外部存量规则。
- [汇总输出滑动规则正式产品设计规格](08-compile-swipe-rule-spec.md) — 已完成全部决策收敛并落盘正式产品设计规格 [swipe-rule-support-spec.md](../../specs/swipe-rule-support-spec.md)，整张规划地图抵达目的地，可交接进入实现。

## 尚未明确

<!-- 战争迷雾：范围内的未探索区域，尚不能精确写为 ticket，随前沿推进逐步升级 -->

_迷雾已全部清零，所有 8 张 ticket 均已关闭，已抵达目的地（`docs/specs/swipe-rule-support-spec.md`）。_

## 范围外

<!-- 目的地之外排除的工作；永不毕业 -->

- **验证码/拼图缺口滑块识别**：涉及实时图像识别与动态距离计算，超出 GKD 静态规则能力边界。
- **无界面特征节点的纯定时盲滑**：缺乏稳定触发节点，不属于本工具「快照 + 节点匹配」的规则范式。
- **曲线手势、多指手势与多段折线滑动**：GKD 原生仅支持单指两点线性滑动（`start` → `end`）。
- **自定义点击坐标（`position`）独立能力规划**：虽与 `swipeArg` 共用 GKD 的 `Position` 坐标体系，本次不扩张规划范围。
- **非 Android 主应用模块改动**：`site/`、根目录 `admin/`、`server/feedback/`。
