---
title: Android 版 GKD Rule Studio 点击偏移（position）一等能力规划地图
labels:
  - wayfinder:map
tracker: local-markdown
created: 2026-12-20
source_issue: https://github.com/jjjj31/gkd-rule-studio/issues/17
---

# Android 版 GKD Rule Studio 点击偏移（position）一等能力规划地图

## 目的地

产出 Android 版 GKD Rule Studio「点击偏移（GKD `position`）」一等能力的完整产品设计规格（目标落盘 `docs/specs/click-position-support-spec.md`），响应社区需求 [希望再加一个点击偏移](https://github.com/jjjj31/gkd-rule-studio/issues/17)：覆盖**容器内偏移**、**锚点外偏移**与**按屏幕比例定位**三种单击偏移场景，打通可视化选点/落点交互原型、跨分辨率坐标方案、本地候选与防误触护栏、内置/外部 AI 辅助生成与验靶、多步流程混排及存量 `position` 规则无损编辑闭环，在所有关键决策落定后交接进入实现。

## 笔记

- **领域与代码范围**：
  - **领域层（双端黄金契约同步）**：沿 `contracts/` 黄金样例保持 TypeScript（`src/lib/`、`src/types/`）与 Android Kotlin（`android/.../domain/`）100% 行为对齐；TS 领域产物仍需兼容 Chromium 74 基线（[ADR-0003](../../adr/0003-minimum-webview-chrome87-baseline.md)）。
  - **UI 层（原生优先）**：点击偏移的新交互 UI 仅在 Android 原生 Kotlin/Jetpack Compose（`android/.../nativeui/`）落地，过渡期 WebView（`src/components/`）仅维持数据兼容与无损透传，不再堆叠新前端 UI。
  - **非主应用不动**：不改动 `site/`、根目录 `admin/`、`server/feedback/`；坐标表达式与序列化严格对齐 GKD `v1.13+` 契约（见 [ADR-0005](../../adr/0005-swipe-rule-model-and-v113-coordinate-contract.md) 与 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)）。
- **每个会话应查阅的参考**：项目领域术语见 [CONTEXT.md](../../../CONTEXT.md)；跨端黄金契约规范见 [contracts/README.md](../../../contracts/README.md)；决策类 ticket 遵循 `grilling` + `domain-modeling` 技能，交互验证遵循 `prototype` 技能（提供多套可切换实景方案供对比），外部/代码调查遵循 `research` 技能，代码结构查询优先使用 `code-review-graph`。
- **本地 Markdown 跟踪器约定**：本仓库不使用 GitHub Issue 作为 Wayfinder 跟踪器，也不向远端推送临时研究分支。本目录下除本文件外，每个 `NN-*.md` 即为一个子 ticket，其状态、类型标签（`wayfinder:research` / `wayfinder:grilling` / `wayfinder:prototype` / `wayfinder:task`）、认领人（`assignee`）和阻塞关系（`blocked_by`）记录在 YAML frontmatter 中。
  - **前沿查询**：扫描本目录 `NN-*.md`，筛选 `status: open`、未认领（`assignee: null`）且 `blocked_by` 指向的 ticket 均已 `status: closed` 的项。
  - **研究产出**：AFK 研究报告归档于 `docs/research/`，并在对应 ticket 的「解决结论」中附上链接，再将一行摘要写入下方「已有决策」。
- **固定偏好**：
  - 面向不熟悉 GKD 选择器与 `position` 表达式语法的普通用户，降低理解门槛，重点解决“目标按钮无独立节点、只能选到外层大容器或邻近稳定节点”的痛点。
  - 越界护栏按**屏幕边界**硬校验，不拦截合法的节点外偏移。
  - 交互与视觉选型先出多套可切换实景原型再拍板。

## 已有决策

<!-- 索引——每个已关闭 ticket 一行：足以判断相关性，然后点击链接获取 ticket 中的详细内容 -->

- [调查 GKD 官方与社区的点击偏移（position）规范及实战最佳实践](01-gkd-position-spec-and-community-practices.md) — GKD v1.13.2 仅规则级支持 `position`（组级静默丢弃），须显式 `action: "clickCenter"` 防可点容器截胡；节点外偏移原生合法、屏幕越界中止不回退；社区 76.5% 纵轴采用 `width * k` 适配屏占比变化，居中弹窗优先锚定卡片容器。
- [梳理现有代码库中点击偏移（position）的可复用底座与扩展冲突点](02-codebase-position-extension-points.md) — 可直接复用 `swipeExpression.ts` 求值/解析器与去重指纹底座，但须补齐 `RuleSettings`/`RuleActionPlan` 建模、`gkdRuleValidation.ts` 动作联动与越界门禁、本地候选 `@` 抬升/大容器扣分分流、2.6× 相对位移放大镜落点精调与 AI 契约/仅调坐标反馈闭环。
- [确定点击偏移的领域术语、数据模型与跨分辨率坐标方案](03-domain-model-and-position-coordinates.md) — 领域层走 `contracts/` TS+Kotlin 双端对齐、新 UI 仅落原生 Compose；确立「锚点节点/偏移落点」术语、默认按节点 4 位小数智能公式（最近边+拉伸竖容器贴边用 `width`）、换锚点锁落点反算、显式规则级 `action: "clickCenter"` 及校验纠偏（见 [ADR-0007](../../adr/0007-click-position-model-and-adaptive-coordinate-contract.md)）。
- [设计点击偏移的创建入口与截图交互原型](04-click-offset-entry-and-canvas-prototype.md) — 选定融合定稿 D：顶栏维持「点击|滑动」两档，命中大容器一键转偏移保留落点，开启后画布右下角悬浮「改锚点|定偏移点」胶囊并用 2.6× 放大镜精调（锁锚点不误覆），底部紧凑条提供 `±2px` 微调、基准切换与折叠高级表达式（见[原型存档](../../research/click-position-interaction-prototype-2026-12-24.html)）。
- [设计本地点击偏移候选生成、锚点引导与防误触护栏策略](05-local-generation-and-offset-guardrails.md) — 锁定锚点跳 `@` 抬升、默认加 `[visibleToUser=true]`、危险 CTA 改查落点处控件；确立 4 项硬阻断 + 7 项软警示与多快照越界/漂移诊断、统一「锚点节点+偏移点击」人话摘要；复用 9 套点击预设并新增 `contracts/fixtures/08-click-position/` 双端黄金样例。
- [设计 AI 辅助的点击偏移生成、校验与失败反馈闭环](06-ai-position-generation-and-verification.md) — 按需注入规则级 `position` 契约并允许 AI 换更稳锚点、多模态截图画绿锚点框与红十字落点并补 Few-Shot；验靶改按落点欧氏偏差三档判定（≤4%/4%~8%/>8% 短边）并支持画布原地微调与一键恢复；分根因反馈允许坐标/时机类保留原锚点并回传 `position` 与 GKD 轨迹提示引导。
- [确定多步流程混排、条件编辑与存量点击偏移规则兼容边界](07-flow-mixing-and-existing-position-editing.md) — Flow 每步独立承载 `positionDraft`、三态徽章与双硬门禁，单步快照记忆缓存 `positionDraft`；存量复杂/跨轴/`random`/`longClickCenter` 规则无损回显仅拖调后转化，规则库标注含偏移坐标并对历史组级 `position` 给警告与下沉迁移，`conditionEditor` 只读透传并拦静默冲突 `action`。
- [汇总输出点击偏移（position）正式产品设计规格](08-compile-click-position-spec.md) — 已完成全部决策收敛并落盘正式产品设计规格 [click-position-support-spec.md](../../specs/click-position-support-spec.md)（附 M1–M4 研发切片、双端验收门禁与 Issue #17 社区回复草稿），整张规划地图 8/8 全部关闭并抵达目的地，可交接进入实现。

## 尚未明确

<!-- 战争迷雾：范围内的未探索区域，尚不能精确写为 ticket，随前沿推进逐步升级 -->

_迷雾已全部清零，所有 8 张 ticket 均已关闭，已抵达目的地（`docs/specs/click-position-support-spec.md`）。_

## 范围外

<!-- 目的地之外排除的工作；永不毕业 -->

- **长按偏移（`longClickCenter`）专有交互模式**：底层与存量规则导入保持兼容解析与无损预览，但本期不单独设计长按偏移的一等编辑界面。
- **随机防风控微抖动（`random`）可视化配置**：底层表达式求值与校验兼容 `random`，但本期不提供一键随机抖动参数 UI。
- **基于图像识别/OCR 的自动定位关闭按钮**：超出 GKD 静态快照与节点/坐标规则能力边界。
- **多点连点宏或组合手势**：不在单次点击偏移能力范围内。
- **过渡期 WebView 端的新增点击偏移交互 UI**：新 UI 仅在 Android 原生 Kotlin/Compose（`android/.../nativeui/`）落地，WebView（`src/components/`）仅维持数据兼容、只读保护与无损透传。
- **非 Android 主应用模块改动**：`site/`、根目录 `admin/`、`server/feedback/`。
