---
title: GKD Rule Studio 原生架构重构路线图
labels:
  - wayfinder:map
status: ready-for-execution
tracker: local-markdown
---

## 目的地

GKD Rule Studio 继续作为独立软件，Android 以 Jetpack Compose 原生界面作为主版本，网页版本继续可用。网页端与 Android 端共享稳定的领域模型、JSON 契约和跨端回归样例，Android 逐步移植现有规则生成能力，最终保留现有功能并降低 WebView 黑屏对 Android 主体验的影响。

## 笔记

- 当前仓库是独立的 GKD Rule Studio，不并入 GKD 主仓库。
- 第一条原生验证链路是首页、获取快照、截图选点、生成候选和导出规则。它是迁移入口，不是功能删减清单。
- Android 端默认连接本机 GKD 的 `127.0.0.1:8888`，同时允许改成局域网地址。
- 网页端继续保留，Android 与网页端通过领域契约和回归样例保持行为一致。
- 现有 AI、测试、流程、订阅、反馈、设置、导入导出和设备能力都进入功能保留矩阵，迁移顺序尚未决定。
- 当前代码图谱显示 `AndroidLiteApp` 有 7,729 行，主函数约 4,967 行，`aiModel.ts` 有 3,566 行，`aiCandidateVerification.ts` 有 2,347 行，`selectorStrategies.ts` 有 2,075 行。重构需要同时处理界面状态、领域逻辑和设备边界。
- 当前 Android 工程只有 Java WebView 壳，还没有 Compose 依赖。Compose 最小构建基础需要先验证。
- 当前环境没有可用的 GitHub、Linear 或其他 Issue 跟踪器，因此本地图使用 `docs/wayfinder/` 下的 Markdown 文件模拟地图、子票据和阻塞关系。
- 本轮规划范围包括 `src/`、`android/`、`index.html`、共享构建护栏、领域契约和 ADR。`site/`、根目录 `admin/`、`server/feedback/` 不在范围内，除非后续决策明确需要调整接口契约。

## 已有决策

- [GKD Rule Studio 的独立 Compose 迁移边界](decisions/native-standalone-compose-scope.md) — 保持独立软件，Android 采用 Compose 主界面，网页版本继续保留并保留现有能力。
- [跨端规则逻辑的契约复用策略](decisions/cross-platform-domain-contract.md) — 共享领域模型、JSON 契约和回归样例，Android 逐步用 Kotlin 移植纯规则逻辑。
- [Android 设备服务的默认连接边界](decisions/android-device-service-boundary.md) — 默认连接本机 `127.0.0.1:8888`，并允许切换局域网地址。
- [原生迁移的第一条验证链路](decisions/first-native-vertical-slice.md) — 先验证快照、选点、候选和导出组成的完整链路，同时不删减其他现有功能。
- [现有功能保留矩阵](feature-preservation-matrix.md)（票据：[feature-preservation-matrix.md](tickets/feature-preservation-matrix.md) 已关闭）— 按代码实测盘点 41 项活跃能力、6 项下架/未挂载模块、Wave 0–Wave 4 迁移波次与持久化数据继承清单，作为后续拆分与共存迁移的范围基线。
- [Compose 原生工程基础验证](tickets/compose-build-foundation.md)（已关闭）— 实测打通 AGP 8.7.3 + Kotlin 2.0.21 + Compose BOM 2025.02.00 + Material 3 与现有 Java `ThemeBridgeHelper`/WebView 壳共存编译；30/30 Android 单测（Java + Kotlin）和 `assembleDebug` 全部通过。
- [网页与 Android 共用的领域契约边界](domain-contract-boundary.md)（票据：[domain-contract-boundary.md](tickets/domain-contract-boundary.md) 已关闭）— 划定九大对象的三层边界与跨端 JSON 契约、双轨版本策略与统一 `DomainError` 模型；确认 Android 端复用同源官方 Kotlin `gkd-selector`（0.6.1）以保证与网页端零漂移。
- [Android 设备服务接入契约](device-service-contract.md)（票据：[device-service-contract.md](tickets/device-service-contract.md) 已关闭）— 收敛 9 个 `POST /api/<name>` 接口、二进制截图与 HTTP 200 RPC 错误处理、分层超时与非幂等防重红线，以及 10 类带修正指引的结构化 `DeviceServiceError`。
- [Compose 工作台的页面与状态边界](compose-workbench-state-boundary.md)（票据：[compose-workbench-state-boundary.md](tickets/compose-workbench-state-boundary.md) 已关闭）— 确定主壳 4 Tab + 全屏工作区 + 显式模态浮层栈、三类控制器与工作区 4 切片归属、`UiState/Command/Effect` 通信、8 级返回栈和三层快照恢复边界。
- [WebView 与 Compose 的共存迁移策略](webview-compose-migration.md)（票据：[webview-compose-migration.md](tickets/webview-compose-migration.md) 已关闭）— 确定双 Activity 并行托管、Wave 0–4 分阶段切流与应急回退/启动熔断、数据镜像与导迁、ADR-0006 黑屏防护延续，以及移除 WebView 的 6 条硬门槛。
- [Kotlin 规则逻辑移植顺序与一致性验证](kotlin-port-order-and-parity.md)（票据：[kotlin-port-order-and-parity.md](tickets/kotlin-port-order-and-parity.md) 已关闭）— 确定 Stage 0–7 移植顺序、7 组 `contracts/fixtures/` 跨端黄金夹具、5 大跨端漂移防线与单阶段验收标准。

## 尚未明确

- 无（规划阶段全部 7 张票据与 4 项初始决策已全部关闭，迷雾清零，可按 Wave 0/1 与 Stage 0–3 启动原生实施）。

## 范围外

- 把 GKD Rule Studio 并入 GKD 主应用或改造成 GKD 的内部功能。
- 立即删除网页版本或立即删除现有 WebView 实现。
- 一次性重写所有领域逻辑，或只按文件大小机械拆分组件。
- 本轮直接修改 `site/`、根目录 `admin/` 或 `server/feedback/`。

