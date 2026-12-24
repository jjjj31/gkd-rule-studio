---
title: GKD Rule Studio 现有功能保留矩阵
labels:
  - wayfinder:baseline
status: active
parent: GKD Rule Studio 原生架构重构路线图
updated: 2026-12-20
---

# GKD Rule Studio 现有功能保留矩阵

本清单基于对当前主线代码（`index.html`、`src/`、`android/`）的逐项盘点整理而成，用于作为 **Android Jetpack Compose 原生重构** 与 **网页版持续保留** 的范围基线。

核心原则：
- **不删功能**：现有面向用户的能力全部保留，只是按波次迁移到 Android 原生界面；未迁移前由现有 WebView 兜底。
- **双端同契约**：纯规则、选点、校验、流程、AI 解析等逻辑抽成共享契约与跨端回归样例，网页端继续运行 TypeScript，Android 端逐步移植 Kotlin。
- **区分现状与规划**：以下「现状」均已核对代码实测；标为「待验证」的项（如 Kotlin 端选择器引擎选型）将在后续决策票据中实测敲定。

---

## 一、迁移波次定义（Wave 0 – Wave 4）

| 波次 | 定位 | 达成标志 |
| --- | --- | --- |
| **Wave 0** | 原生底座与共存壳 | Android 工程可编译运行 Compose；五套视觉预设与动态壁纸色落地；无缝读取现有 `SharedPreferences` 镜像配置；支持按入口在 Compose 与 WebView 间安全切换与回退。 |
| **Wave 1** | 第一条原生验证链路 | 首页连接 GKD（默认 `127.0.0.1:8888`，支持局域网地址）→ 快照列表与读取 → 截图拖拽放大镜选点 → 场景与本地点击候选生成/验证 → 复制 JSON5 / 写入 GKD 本地规则。 |
| **Wave 2** | 工作区完整化 + 真机测试闭环 | 滑动规则一等能力、多特征联合约束（`+ 加特征`）、多步骤流程模式、真机内联测试全闭环、首页快照管理（备注、导出、打码、批量删除）。 |
| **Wave 3** | AI 完整闭环 + 订阅规则库 | 内置 AI 模型配置/生成/静态校验与自动修复循环/多轮会话反馈、外部 AI 提示词与粘贴解析、订阅规则库多源管理与试跑导入。 |
| **Wave 4** | 外围闭环、原生自更新与 WebView 退场评估 | 设置页全功能、GKD 能力速查、公告、调试日志、意见反馈（含打码与诊断）、原生自更新；全部能力验收通过后评估移除 WebView 壳。 |

---

## 二、核心功能保留矩阵（共 10 大域、41 项能力）

> 说明：「**领域依赖**」指背后可跨端共享契约的纯逻辑模块；「**原生映射**」指 Android 原生端应落地的实现形式；「**网页保留要求**」指网页端继续维护时的最低兼容标准。

### 1. 设备连接与快照管理（入口：底部「快照」Tab / 顶栏连接胶囊）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-01** | GKD HTTP 服务连接与版本校验 | 输入/记忆设备地址（支持 `127.0.0.1:8888` 与局域网地址），校验官方 GKD `>= 1.13.0`；顶栏胶囊显示连接态与版本号，支持展开重连/切换 | `deviceApi.ts`、`gkdTarget.ts`、`nativePrefs.ts` | **Wave 1**：Compose 首页连接条 + 原生 HTTP 客户端；默认填 `127.0.0.1:8888`，保留局域网切换与可操作错误提示 | 保留现有地址表单、记忆与兼容校验（浏览器直连 + 扩展通道回退） | 连接本机/局域网成功、低版本 GKD 拦截、断网/超时给出修正提示 |
| **F-02** | 快照列表拉取、刷新与勾选进入工作区 | 展示设备快照列表；单选进入单步工作区、多选进入多步流程模式；底部弹出 `SnapshotSelectionBar` | `deviceApi.ts`、`androidLiteFlow.ts`、`SnapshotSelectionBar.tsx` | **Wave 1**：Compose 快照列表 + 底部选择操作条；Wave 1 先打通单选进入单步，Wave 2 打通多选进入多步 | 保留现有列表与单选/多选进入逻辑 | 列表加载、刷新、空列表态、单选/多选进入工作区均通过单测与真机验证 |
| **F-03** | 快照自定义备注名（重命名） | 单选快照可编辑备注名，持久化至 `gkd-rule-studio-snapshot-names`（已双写原生镜像） | `snapshotNames.ts`、`nativePrefs.ts` | **Wave 2**：Compose 重命名弹窗，直接读写同名 `SharedPreferences` 键保持旧数据不丢 | 保留重命名与本地持久化 | 重命名后冷启动保留、删除快照后同步清理备注 |
| **F-04** | 快照批量永久删除 | 支持批量删除 GKD 端快照，含二次确认清单弹窗与不可恢复警示，仅同步清理成功删除项的本地备注 | `deviceApi.ts` (`deleteSnapshot`)、`snapshotNames.ts` | **Wave 2**：Compose 确认弹窗 + 逐项删除与部分失败提示 | 保留现有删除确认与回滚语义 | 单删、批删、部分失败时备注与列表状态一致 |
| **F-05** | 快照本地导出（Markdown + 截图） | 将单条快照导出为「基本信息 + 缩进节点树」`.md` 与原格式 `.png`/`.webp` 截图；Android 经 `saveFile` 存下载目录，网页走 `<a download>` | `snapshotExport.ts`、`screenshotFormat.ts`、`MainActivity.saveFile` | **Wave 2**：Kotlin 移植 Markdown 拼装逻辑，原生 `MediaStore` / 下载目录直接落盘，不再走 Base64 桥 | 保留 `<a download>` 双文件导出 | 跨端样例比对 `.md` 文本一致；Android 下载目录可打开预览 |
| **F-06** | 截图本地打码导出 | 单选快照进入全屏打码弹窗：原图画布拖拽框选涂黑、撤销、重置、仅导出本地 PNG（不回写 GKD） | `ScreenshotRedactDialog.tsx`、`useRedactionCanvas.ts` | **Wave 2**：Compose Canvas 原图坐标打码编辑器 + 原生 PNG 导出 | 保留现有 Canvas 打码与下载 | 框选坐标按原图等比映射、撤销/重置正常、不污染 GKD 原快照 |

> **现状边界说明（已实测）**：当前主线首页只从 GKD HTTP 服务拉取快照，**尚未提供**本地 `.zip` 快照文件导入 UI，也未在首页放出单独的 `captureSnapshot`（远程触发抓拍）按钮（仅 `deviceApi.ts` 定义了方法）。两者均不属于「已有界面功能」，若后续需要新增，单独立项评估。

---

### 2. 截图选点与画布交互（入口：工作区顶部画布区）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-07** | 截图展示与拖拽放大镜选点 | `ScreenshotCanvas` 支持 `dragMagnifier` 拖拽放大镜，避免手指遮挡落点；展示「选点 / 命中（或触发节点）/ 支持」图例与高亮框 | `ScreenshotCanvas.tsx`、`dragMagnifier.ts` | **Wave 1**：Compose Canvas + 原生手势放大镜（避免 WebView 触摸延迟与掉帧） | 保留现有 Canvas 与拖拽放大镜 | 真机选点坐标误差 `<= 1px`，长按/拖拽流畅无误触 |
| **F-08** | 落点命中与视觉摞（Visual Stack）解析 | 根据选点坐标在归一化节点树中定位主目标节点与视觉摞、收集祖先/兄弟/邻近上下文 | `snapshotNormalize.ts`、`nodePicker.ts`、`visualTarget.ts` | **Wave 1**：Kotlin 移植纯逻辑，使用跨端回归样例验证命中节点 ID 与上下文一致 | 保留现有 TypeScript 实现 | 跨端回归样例 100% 命中同一 `pickedNode.id` 与视觉摞集合 |
| **F-09** | 主目标 + 补充联合特征（`+ 加特征`） | 点击与滑动模式均支持追加最多 4 个补充特征节点（AND 联合约束），以芯片展示并可单独移除 | `AndroidLiteApp.tsx`、`SwipeTrajectoryBar.tsx`、`regionCandidates.ts`、`selectorStrategies.ts` | **Wave 2**：Compose 特征芯片条 + 画布加特征选点态 | 保留点击/滑动双模式的加特征能力 | 追加/移除特征后候选实时重算，联合选择器与网页端一致 |
| **F-10** | 工作区多快照切换与单快照选点记忆 | 多选快照或流程模式支持顶部左右切换快照；切换或重进时恢复该快照上次选点与候选（`gkd-rule-studio-snapshot-memory`） | `AndroidFlowCanvasNav`、`AndroidLiteApp.tsx` | **Wave 2**：Compose 顶部快照切换栏 + 本地选点记忆存储 | 保留现有切换与 `localStorage` 记忆 | 切换快照后原选点、高亮与选中候选准确还原 |

---

### 3. 规则生成、场景与候选验证（入口：工作区「场景」Tab、「候选」Tab、全部候选抽屉）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-11** | 动作模式切换（点击 / 滑动） | 工作区顶部切换「点击」「滑动」，自动记忆并切换各自最近使用的场景预设 | `ruleSettings.ts`、`AndroidLiteApp.tsx` | **Wave 1** 先落地「点击」模式；**Wave 2** 落地「滑动」模式与双模式切换 | 保留双模式与场景记忆 | 模式切换不丢失已选节点，预设场景正确过滤 |
| **F-12** | 预设场景与自定义场景管理 | 按动作模式提供预设场景；支持复制自定义场景求助提示词、粘贴导入自定义场景 JSON、删除并双写镜像持久化 | `ruleSettings.ts`、`customScenario.ts`、`nativePrefs.ts` | **Wave 1** 落地预设场景；**Wave 2** 落地自定义场景导入/删除（复用 `gkd-rule-studio-custom-scenarios`） | 保留预设与自定义场景全流程 | 自定义场景导入校验、字段错误提示与持久化跨重启一致 |
| **F-13** | 本地多策略选择器候选生成与风险排序 | 结合资源 ID 语义、广告 SDK 特征、倒计时文本变量化、层级/兄弟上下文生成多条候选，计算风险评分、首选排序与引导说明 | `regionCandidates.ts`、`selectorStrategies.ts`、`adSdkSignatures.ts`、`riskWords.ts`、`countdownText.ts`、`textVariableSelector.ts`、`riskScoring.ts`、`rankFeatures.ts`、`candidateFilter.ts`、`candidateGuidance.ts`、`selectorSerialize.ts`、`actionPlan.ts` | **Wave 1**（点击核心策略）→ **Wave 2**（滑动/联合特征策略全量对齐）：Kotlin 按跨端契约逐步移植 | 保留现有 TypeScript 引擎及 `bench:heuristic` / `bench:rank` / `bench:cross-version` 基准 | 跨端基准快照集上，候选集合、首选排序与风险标签与 TS 基准一致 |
| **F-14** | 官方 GKD 选择器语法校验与反向命中验证 | 基于 `@gkd-kit/selector` 0.6.1 编译、类型检查、判定 `fastQuery` 资格，并在节点树上反向匹配得出 `clickIds` / `supportIds` | `selectorAdapter.ts`、`selectorMatcher.ts`、`gkdRuleValidation.ts` | **Wave 1**：Android 端接入原生 Kotlin 选择器引擎（是否直接依赖上游 `gkd-selector` Kotlin 库**待验证**，在领域契约票据敲定） | 保留 `@gkd-kit/selector` 0.6.1 及其 WASM 内联构建 | 同一批选择器与快照下，`clickIds`、`supportIds`、`canFastQuery` 与语法报错和网页端完全一致 |
| **F-15** | 候选卡片摘要与全部候选抽屉 | 「候选」Tab 展示首选及候选摘要、风险说明、测试/复制/导入操作；支持打开 `CandidateDrawer` 查看全部候选并点击预览定位画布 | `CandidateSummary`、`CandidateDrawer.tsx`、`candidateIdentity.ts` | **Wave 1**：Compose 候选列表 + `ModalBottomSheet` 全部候选抽屉 | 保留现有列表与底部抽屉 | 切换候选实时刷新画布高亮与导出草稿 |
| **F-16** | 滑动轨迹编辑、双坐标基准与护栏校验 | `SwipeTrajectoryBar` 提供 ↑↓←→ 预设、按屏幕/按节点两种坐标基准、时长、折叠高级表达式表单、画布拖拽起终点、重选触发节点、护栏硬错误拦截与软提示、只读兼容原地按压规则、恢复 AI 原始滑动参数 | `SwipeTrajectoryBar.tsx`、`swipeExpression.ts`、`swipeGuardrails.ts` | **Wave 2**：Compose 轨迹条 + 画布可拖拽起终点手柄 + Kotlin 坐标表达式与护栏逻辑 | 保留完整滑动编辑与护栏单测 | 坐标换算、表达式求值、硬错误拦截与聚焦首个错误字段均与网页端一致 |

---

### 4. 多步骤流程规则（入口：工作区「多步」模式 + 步骤轨 + 「步骤」Tab）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-17** | 单步 / 多步模式切换与步骤轨管理 | 支持多快照一键进多步，或在工作区切到多步；顶部步骤芯片支持新增当前快照、点击切换、拖拽重排（`@dnd-kit`）、删除步骤 | `androidLiteFlow.ts`、`flowSteps.ts`、`AndroidFlowStepRail` | **Wave 2**：Compose 顶部步骤轨 + 原生拖拽排序 | 保留 `@dnd-kit` 拖拽与步骤切换 | 增删改序后 `preKeys` / 步骤顺序与画布快照同步无错乱 |
| **F-18** | 流程规则装配、单步场景覆盖与预览导出 | 编辑流程名称/描述、覆盖单步场景、实时装配多步 `AppRuleDraft` 并输出 JSON5；支持加入测试区、复制 JSON5、导入 GKD | `flowDraft.ts`、`ruleDraft.ts`、`AndroidFlowEditor` | **Wave 2**：Compose 「步骤」Tab + Kotlin `FlowDraft` 装配器 | 保留现有流程编辑与预览 | 同一多步输入在两端生成的 JSON5 结构（含 `key` / `preKeys` / 动作参数）一致 |

---

### 5. AI 辅助规则生成（入口：设置中模型配置、工作区「AI」Tab、工作区「Prompt」Tab、AI 会话管理）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-19** | 内置 AI 多模型配置管理 | 支持多套 `AiModelProfile` 增删改切、清空当前；BaseURL 规范化、API Key 显隐与脱敏、拉取远端 `/models` 并带搜索选择器、温度/超时/多模态截图开关、思考档位（跟随默认/关闭/低/中/高）、连通性测试与错误诊断、自适应输出上限调优记忆 | `AndroidAiConfigDialog.tsx`、`aiModel.ts`、`secretRedaction.ts`、`nativePrefs.ts` | **Wave 3**：Compose 配置弹窗/页，直接复用 `gkd-rule-studio-ai-profiles` 与 `gkd-rule-studio-ai-config` 镜像数据；原生 HTTP 直连 OpenAI 兼容接口 | 保留多配置弹窗与表单字段校验 | 旧配置无缝继承、拉模型列表/搜模型/测连通/拒收思考参数自动降级均通过验收 |
| **F-20** | 内置 AI 规则生成（单步 + 流程、多模态降级与端侧 Few-Shot） | 组装提示词 + 端侧蒸馏 Few-Shot 检索（`distilledFewShot.json`）+ 可选截图多模态发送；若模型不支持图片自动剥离图片降级纯文本重试；支持 JSON5 容错修复解析 | `aiModel.ts`、`helpPrompt.ts`、`flowDraft.ts`、`fewShotRetrieval.ts`、`distilledFewShot.json` | **Wave 3**：Kotlin 移植提示词/Few-Shot 检索/JSON5 容错解析 + 原生网络请求与取消控制 | 保留内置 AI 生成与 `bench:rag` / `bench:llm` | 相同快照与配置下可稳定解析候选；多模态报错自动回退纯文本 |
| **F-21** | AI 候选静态验证、确定性修复、风险重排与自动修复循环 | 解析出 AI 候选后自动在快照上静态校验、尝试确定性选择器修复与重排，必要时触发 `runAiAutoRepairLoop` 自动追问修正 | `aiCandidateVerification.ts`、`selectorMatcher.ts`、`aiRuleContract.ts` | **Wave 3**：Kotlin 移植验证、修复与重排契约 | 保留完整验证与自动修复单测 | 跨端样例验证静态报错诊断、修复产出与重排顺序一致 |
| **F-22** | AI 多轮会话管理与批量测试反馈迭代 | 维护多会话历史（新建、切换、列表查看、删除）；把候选的真机测试结论（有效/无效/偏滑等滑动专项反馈）批量回传 AI 做下一轮修正 | `AndroidAiPanel.tsx`、`AndroidAiSessionManagerPage`、`inlineRuleTesting.ts`、`authoringFeedback.ts` | **Wave 3**：Compose 「AI」Tab + 会话管理页 + 批量反馈面板 | 保留会话持久化与批量反馈 | 多轮会话不串上下文，冷启动可恢复会话与测试关联 |
| **F-23** | 外部 AI（免配置求助提示词与回复粘贴） | 复制单步/流程求助提示词到外部对话窗口；粘贴回复提取候选并静态校验；静态校验失败时生成可复制的失败诊断提示词；支持复制外部反馈提示词继续迭代 | `AndroidPromptPanel`、`helpPrompt.ts`、`aiModel.ts`、`aiCandidateVerification.ts` | **Wave 3**：Compose 「Prompt」Tab（复用同一套提示词拼装与解析契约） | 保留免配置外部 AI 完整闭环 | 复制提示词、粘贴解析、静态失败诊断提示词、外部反馈提示词均可用 |

---

### 6. 真机内联测试、规则导出与交付（入口：候选/步骤/AI 卡片动作、底部「测试」Tab、工作区测试浮层）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-24** | 规则 JSON5 复制导出 | 离线候选、AI 候选、多步流程均可一键复制格式化 JSON5 规则（滑动模式复制前执行护栏校验拦截硬错误） | `ruleDraft.ts`、`flowDraft.ts`、`clipboard.ts`、`swipeGuardrails.ts` | **Wave 1**（点击单步）→ **Wave 2**（滑动与多步）：原生 `ClipboardManager` 直接复制 | 保留浏览器剪贴板复制与回退 | 复制文本可被 GKD 直接粘贴导入；非法滑动草稿被拦并提示修正 |
| **F-25** | 直写 GKD 本地规则（自动去重规则组名） | 调用 GKD 本地规则 API 直接追加规则；遇同名冲突自动重命名避免覆盖，返回重命名结果提示 | `deviceApi.ts` (`appendLocalRulesWithUniqueNames`)、`testSubscription.ts` | **Wave 1**：原生 HTTP 直接调用 GKD 本地规则接口并执行同名去重 | 保留现有直写逻辑 | 首次写入成功、同名重复写入自动编号不报错、未连 GKD 时降级提示复制 |
| **F-26** | 真机内联测试集合与实时同步到 GKD | 把离线候选、AI 候选、流程规则、订阅库规则加入当前测试集合，动态合成测试订阅并推送到 GKD（`updateSubscription`）；底部「测试」Tab 显示测试中徽标数 | `inlineRuleTesting.ts`、`testSubscription.ts`、`subscriptionTesting.ts`、`deviceApi.ts` | **Wave 2**：Compose 「测试」Tab + 工作区测试弹层；复用 `gkd-rule-studio-inline-testing` 持久化 | 保留完整内联测试与同步重试 | 加入测试 → GKD 立即生效 → 结束测试自动从 GKD 测试订阅撤下 |
| **F-27** | 测试状态流转与故障回流 | 支持标记有效/无效、结束单条、结束全部、重新开始测试、清空已完成、删除记录、同步失败一键重试，以及从测试项直接带规则与状态跳转意见反馈 | `AndroidTestPage`、`AndroidInlineActions.tsx` | **Wave 2**（状态流转与导入）→ **Wave 4**（跳转原生反馈） | 保留全部测试管理操作 | 状态机流转无脏数据，冷启动自动裁剪过期记录后正确恢复 |

---

### 7. 订阅规则库（入口：底部「规则库」Tab）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-28** | 远程订阅源管理（添加/刷新/删除/缓存） | 校验并归一化订阅链接，拉取并解析 JSON5 订阅，本地缓存订阅列表；支持单源刷新与删除 | `SubscriptionLibrary.tsx`、`subscriptionLibrary.ts` | **Wave 3**：Compose 「规则库」Tab + 原生 HTTP 拉取（无 CORS 限制） | 保留多源管理与缓存 | 添加合法/非法链接校验、离线读缓存、刷新更新规则数 |
| **F-29** | 订阅应用/规则组搜索、试跑与一键导入 | 按应用名或包名搜索，进详情页按规则组名筛选与校验；支持复制单组 JSON5、加入真机测试集合试跑、一键导入 GKD 本地规则并留存导入记录 | `SubscriptionLibrary.tsx`、`subscriptionLibrary.ts`、`subscriptionTesting.ts` | **Wave 3**：Compose 列表/详情双层级页面 + 返回键逐层退回 | 保留现有列表、详情与浏览器 history 返回 | 搜索准确、试跑同步到测试集合、导入后写入导入历史记录 |

---

### 8. 外观、设置、帮助与反馈（入口：底部「设置」Tab + 各弹层）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-30** | 五套视觉预设、三档明暗模式与两档字号 | 内置「Material 3 晴空 / Google Workspace / Google AI Studio / Material You 动态壁纸色 / 经典赛博」五套预设全部可一键切换；浅色/深色/跟随系统（经典赛博锁深色）；标准/大号字号；Android 12+ 动态壁纸取色 + 系统栏反色同步 | `appearance.ts`、`AppearanceSheet.tsx`、`tokens.css`、`ThemeBridgeHelper.java` | **Wave 0**：Compose 完整实现五套视觉预设 ColorScheme（全部保留，不二选一）+ Android 12+ `dynamicLightColorScheme`/`dynamicDarkColorScheme` + 字号缩放 + `EdgeToEdge` 系统栏适配 | 保留五套 CSS 预设、三档明暗与两档字号 | 五套预设 × 深浅模式 × 字号真机截图验收，冷启动无闪白/闪黑 |
| **F-31** | GKD 支持能力速查 | 展示 GKD 1.13+ 支持的 9 种动作、6 种文本匹配形式（标注 `fastQuery` 资格）、14 个属性操作符 | `GkdCapabilitiesSheet.tsx`、`gkdCapabilities.ts` | **Wave 4**：Compose 底部抽屉，读取同一份结构化速查数据 | 保留现有抽屉与单测 | 9 动作 / 6 文本形式 / 14 操作符展示完整无截断 |
| **F-32** | 软件公告（多源拉取、缓存与强提醒） | 启动 2.5s 非阻塞竞速拉取（GitHub/双镜像/自有反馈后端），离线缓存、未读红点、普通通知与 `forced` 强提醒、更新型公告可直达更新 | `announcement.ts`、`AnnouncementModal.tsx` | **Wave 4**：Compose 公告弹窗 + 原生异步拉取与本地已读状态 | 保留非阻塞公告拉取与弹窗 | 断网不阻塞启动、新公告亮红点、强提醒每次弹出 |
| **F-33** | 调试日志与脱敏导出 | 查看全局调试报告与 AI 请求日志、一键复制（自动脱敏所有已配置的 API Key）、清空日志、支持 ADB 辅助落盘 | `debugLog.ts`、`secretRedaction.ts`、`AndroidLogPage` | **Wave 4**：Compose 日志页 + 原生内存/文件环形日志缓冲 + 严格密钥脱敏 | 保留现有日志页与脱敏规则 | 复制文本中绝不出现明文 API Key；清空后归零 |
| **F-34** | 意见反馈（隐私打码、草稿恢复与诊断上报） | 支持规则/工具分类反馈、必填校验、关联快照与截图手动框选打码、节点隐藏与敏感词脱敏、附带规则文本/GKD 诊断 ZIP、本地草稿保存恢复、发送前载荷预览、提交至反馈后端并展示回执 | `UserFeedbackPanel.tsx`、`userFeedback.ts`、`userFeedbackDiagnostics.ts`、`userFeedbackDraftStore.ts`、`userFeedbackRedaction.ts`、`FeedbackDiagnostics.java` | **Wave 4**：Compose 反馈页 + 原生系统诊断采集 + 截图/节点脱敏 + 草稿持久化 | 保留现有反馈表单、IndexedDB 草稿与脱敏预览 | 必填校验与焦点跳转、打码后预览与实际上传一致、提交成功返回回执号 |
| **F-35** | 支持作者与关于信息 | 展示软件版本、官方包名（`com.gkdrulebuilder.android`）、SATA 开源协议；提供 GitHub 外链、拉起抖音搜索（失败或网页端退回复制抖音号） | `SettingsTabView.tsx`、`AndroidLiteApp.tsx`、`MainActivity.openExternalUrl`/`openDouyinSearch` | **Wave 4**：Compose 设置「关于」卡片与「支持作者」弹窗，原生 Intent 拉起外链/抖音 | 保留设置页关于卡片与支持弹窗 | 外链可打开、未装抖音时优雅降级复制抖音号 |

---

### 9. Android 平台专属能力与运行时护栏（入口：`android/` 原生壳 + `index.html` + `src/main.tsx`）

| 编号 | 功能能力 | 现状（已实测） | 核心源码 / 领域依赖 | 原生迁移目标与波次 | 网页保留要求 | 验收方式 |
| --- | --- | --- | --- | --- | --- | --- |
| **F-36** | 应用内自更新（检查/下载/校验/安装） | 检查更新清单、显示版本对比与日志、进度条下载 APK + SHA-256 校验 + 国内镜像回退、检查并引导开启「未知来源安装」权限、经 `ApkFileProvider` 调起安装器 | `AndroidUpdatePanel.tsx`、`androidUpdater.ts`、`MainActivity.java`、`ApkFileProvider.java` | **Wave 4**：直接升级为纯 Kotlin/Compose 更新页，复用 `ApkFileProvider` 并去掉 JS 桥接回调 | 网页端无 APK 安装能力，保留优雅提示/外链下载页 | 新版检测、断点/失败镜像回退、SHA-256 校验、权限引导与拉起安装全通过 |
| **F-37** | 配置跨重启镜像持久化 | 6 项核心应用配置 + 6 项外观键双写 `SharedPreferences`，防 WebView 数据清空与冷启动闪烁 | `nativePrefs.ts`、`appearance.ts`、`MainActivity.java` | **Wave 0**：原生优先直接读写同一组 `SharedPreferences` 键（迁移期与 WebView 共享状态） | 网页端继续使用 `localStorage` | 从旧版 APK 覆盖升级后，设备地址、AI 配置、自定义场景、快照备注、外观偏好全部保留 |
| **F-38** | 无 CORS 原生 HTTP 通道与看门狗重试 | `BridgeHttpHelper` 提供 `getJson`/`postJson`、超时上限钳制、断链自动重试一次与 watchdog 清理 | `BridgeHttpHelper.java`、`MainActivity.java` | **Wave 0**：升级为原生统一网络客户端（供 GKD 服务、AI、订阅源、公告、更新、反馈共用） | 网页端保留 `fetch` + `networkExtension.ts`（油猴回退） | 超时必终止、断链重试一次、取消请求不泄漏连接 |
| **F-39** | Android 物理返回键分层栈 | 按「最顶层浮层/picker → 抽屉/弹窗 → 工作区 → 首页」逐层收起，避免误退出应用 | `androidOverlayBack.ts`、`MainActivity.setBackVisible` | **Wave 0**：Compose `BackHandler` + 导航栈分层管理 | 网页端保留浏览器 `popstate` 与 `Escape` 快捷键 | 任意弹层/抽屉/详情页按系统返回键均只退一层 |
| **F-40** | WebView 启动看门狗、错误边界与渲染进程重建 | `index.html` 8s 看门狗 + Chromium 74 基线检测 + `AppErrorBoundary` 动态错误页 + `MainActivity.onRenderProcessGone` 自动重建一次 | `index.html`、`src/main.tsx`、`AppErrorBoundary.tsx`、`WebViewCompatHelper.java`、`MainActivity.java`（见 ADR-0006） | **Wave 0 – Wave 3 完整保留**，保护未迁移的 WebView 页面；**Wave 4** 全部原生化且决定退出 WebView 后，原生层改由全局异常捕获与崩溃诊断接管 | 网页端继续保留 `AppErrorBoundary` 与 Chromium 74 兼容构建检查 | 迁移期内 WebView 页仍通过 `check:compat` 与断渲染恢复验证 |
| **F-41** | 原生选择器弹层托管（`SheetSelectHost`）与基础体验 | 拦截移动端原生 `<select>` 弹出不统一问题，统一渲染主题一致的底部选择单；全局可关闭浮动提示气泡（不推挤布局） | `SheetSelectHost.tsx`、`AndroidLiteApp.tsx` | **Wave 0**：Compose 原生 `ModalBottomSheet` 选择器 + `SnackbarHost` 浮动提示 | 网页端保留 `SheetSelectHost` 与浮动提示 | 选项切换清晰、气泡可手动关闭且不引发布局抖动 |

---

## 三、已下架但保留代码/测试的模块（显式单列，防误删或盲目迁移）

以下模块经代码实测**当前未在发行版主界面挂载**，暂不排入 Wave 0 – Wave 4 必迁范围；重构期间保留其源码与单元测试在仓库中，只有后续明确决定重新上架时再单独验收迁移：

| 模块 | 当前代码位置 | 现状（已实测） | 处理策略 |
| --- | --- | --- | --- |
| **可视化条件编辑器** | `ConditionEditor.tsx`、`conditionEditor.ts` | 受 `ARCHIVED_RELEASE_UI.locatorEditor = false` 控制（2026-11-03 发行版隐藏），单测仍在跑 | 暂不迁入 Compose；保留源码与测试，待是否恢复上架再决策 |
| **节点树选择面板** | `NodeSelectionPanel.tsx` | 受 `ARCHIVED_RELEASE_UI.nodeSelectionPanel = false` 控制，发行版隐藏 | 暂不迁入 Compose；保留源码 |
| **规则快照预览面板** | `RulePreviewPanel.tsx` | 受 `ARCHIVED_RELEASE_UI.ruleSnapshotPanel = false` 控制，发行版隐藏 | 暂不迁入 Compose；保留源码 |
| **多快照联合验证面板** | `MultiSnapshotValidationPanel.tsx`、`multiSnapshotValidation.ts` | 未挂载到 `AndroidLiteApp.tsx`，但纯逻辑库和单测完整 | 暂不迁入 Compose UI；领域契约评估时记录其接口，保留单测 |
| **独立失败反馈面板** | `FailureFeedbackPanel.tsx` | 未直接挂载到 `AndroidLiteApp.tsx`（AI 批量反馈已由 `AndroidAiPanel.tsx` 承载，但部分转换函数被测试引用） | 暂不单独迁 UI；保留其数据结构与测试兼容性 |
| **油猴扩展网络通道** | `networkExtension.ts` | 为网页端绕过浏览器 CORS 预留的 `GM_xmlhttpRequest` 回退 | **仅网页端保留**，Android 原生网络层不需要 |

---

## 四、持久化数据继承清单（覆盖安装不丢用户数据）

从当前 WebView 版升级到 Compose 共存/主版本时，下列数据必须做到 **无缝继承，不得让用户重新配置**：

1. **已原生镜像（Android `SharedPreferences` 已存在，Wave 0 可直接读取）**：
   - `gkd-rule-studio-ai-profiles`（多模型配置列表与自适应调优记忆）
   - `gkd-rule-studio-ai-config`（当前生效模型配置）
   - `gkd-rule-builder-device-url`（上次连接的 GKD 设备地址）
   - `gkd-rule-studio-snapshot-names`（快照自定义备注名）
   - `gkd-rule-studio-custom-scenarios`（自定义场景列表）
   - `gkd-rule-studio-inline-testing`（内联测试记录与 AI 会话状态）
   - 外观键：`gkd_appearance_preset`、`gkd_appearance_mode`、`gkd_appearance_font`、`gkd_appearance_surface_bg`、`gkd_appearance_nav_bg`、`gkd_appearance_light_icons`
2. **当前仅在浏览器存储（迁移对应波次前需一次性导迁或双读）**：
   - `localStorage`：订阅规则库源与导入记录（`subscriptionLibrary.ts`）、单快照选点记忆（`gkd-rule-studio-snapshot-memory`）、公告已读与缓存（`gkd_last_read_announcement_id` / `gkd_cached_announcement`）、AI 连通态缓存、调试日志
   - `IndexedDB`：意见反馈未提交草稿（`userFeedbackDraftStore.ts`）

---

## 五、对下游决策票据的直接输入

本矩阵完成后，以下三张阻塞中的票据现已解除前置阻塞：
1. **[定义网页与 Android 共用的领域契约边界](tickets/domain-contract-boundary.md)**：优先围绕 Wave 1（`F-01/02/07/08/11/12/13/14/24/25`）与 Wave 2（`F-09/16/17/18/26`）的纯逻辑模块划定 JSON 契约与跨端样例。
2. **[确定 Compose 工作台的页面与状态边界](tickets/compose-workbench-state-boundary.md)**（仍需待 `compose-build-foundation` 就绪后落原型）：按 4 个主导航 Tab + 工作区 5 Tab + 持久化数据归属设计状态边界。
3. **[确定 WebView 与 Compose 的共存迁移策略](tickets/webview-compose-migration.md)**（仍需等工作台状态边界）：基于本矩阵的 Wave 0–Wave 4 边界与「持久化数据继承清单」设计双壳共存与退出条件。
