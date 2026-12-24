---
title: 网页与 Android 共用的领域契约边界
labels:
  - wayfinder:decision
status: active
parent: GKD Rule Studio 原生架构重构路线图
updated: 2026-12-20
---

# 网页与 Android 共用的领域契约边界

本文档基于 [现有功能保留矩阵](feature-preservation-matrix.md) 与当前 `src/types/`、`src/lib/`、`android/` 源码实测整理，明确**跨端领域模型**、**平台适配层**与**界面状态层**的三层切分，以及跨端 JSON 契约、版本策略、错误模型、不可变约束和 Kotlin 选择器引擎方案。

> 本规范是后续 [Kotlin 规则逻辑移植顺序与一致性验证](tickets/kotlin-port-order-and-parity.md) 和 [Compose 工作台页面与状态边界](tickets/compose-workbench-state-boundary.md) 的直接前置约束。

---

## 一、三层架构边界与铁律

| 层级 | 职责 | 允许出现的内容 | 严禁出现的内容 |
| --- | --- | --- | --- |
| **1. 跨端领域层（Domain）** | 纯业务规则、节点树归一化、选点上下文、候选生成、选择器校验、风险打分、规则/流程装配、JSON5 序列化、提示词拼装与 AI 回复解析 | 不可变值对象（TS `readonly` / Kotlin `data class`）、纯函数、确定性算法、结构化 `DomainError` | `React`/`Compose` 状态、DOM/`blob:` URL、`Bitmap`/`Uri`/`Context`、`localStorage`/`SharedPreferences`、网络请求、直接调用 `Date.now()` / `System.currentTimeMillis()` / `Random` |
| **2. 平台适配层（Platform Adapter）** | 把领域层接到具体系统能力：GKD HTTP 通信、截图加载与缓存、剪贴板、文件导出、持久化读写、原生主题取色、AI HTTP 通道、系统安装器 | `DeviceApiClient`、`SharedPreferences`/`localStorage` 镜像、图片加载器（按 `snapshotId` 拿 `blob:` URL 或 `Bitmap`）、`MediaStore`/`<a download>`、网络看门狗与重试 | 偷偷修改规则语义、拼装选择器字符串、把浏览器/Android 私有对象塞回领域契约 |
| **3. 界面状态层（UI State）** | 驱动屏幕渲染与交互的瞬态：弹窗开关、Tab 索引、加载转圈、输入框草稿报错、焦点滚动、手势拖拽中坐标、Toast 提示 | `activeTab`、`candidateDrawerOpen`、`swipeErrorFocusTick`、`connectError`、`loading`、Compose `ViewModel` / `UiState` | 直接当作持久契约序列化；让领域层反向读取 UI 组件状态 |

### 已实测的现有代码「漏水点」（移植前需在契约边界切清）

1. `ParsedGkdSnapshot.screenshotUrl`（`src/types/gkdSnapshot.ts`）：当前挂着浏览器 `blob:` URL；**跨端领域模型只保留快照元信息与扁平节点数组**，截图资源改由平台层按 `snapshotId` 提供（Web 返 `blob:` URL，Android 返 `Bitmap`/`File`）。
2. `SelectorValidation.clickNodes` / `supportNodes` 与 `NodePickResult`：当前内存结构直接嵌套整份 `NormalizedSnapshotNode`；**跨端 JSON 契约统一传节点 ID 数组**（如 `clickNodeIds: number[]`），运行态再按 `nodeById` O(1) 还原对象，既避免序列化膨胀又保证比对确定。
3. `FlowRuleStep`（`src/types/flowDraft.ts`）：当前直接内嵌整张 `ParsedGkdSnapshot` 和 `candidates[]`；**跨端流程契约拆为轻量 `FlowStepContract`**（只存 `snapshotId`、`pickedNodeId`、`extraFeatureNodeIds`、`ruleSettings`、`selectedRule`），UI 层再按需关联快照与候选列表。
4. `InlineRuleTestItem.thumbnailUrl` / `InlineAiSession.thumbnailUrl`（`src/lib/inlineRuleTesting.ts`）：浏览器内存 `blob:` URL 重启即失效；持久化与跨端契约必须以 `snapshotId` 为主索引，忽略失效的 `blob:` 缩略图地址。

---

## 二、Android 端 GKD 选择器引擎决策（已确认）

- **现状实测**：网页端依赖的 `@gkd-kit/selector@0.6.1`（上游 `gkd-kit/gkd` 的 `gkd-selector` 模块）本身就是 **纯 Kotlin Multiplatform 源码**——`commonMain` 仅 37 个 `.kt` 文件、零第三方依赖，只有唯一一个平台 `expect` 函数 `RegexCompiler.kt:198`（`internal expect fun String.compilePlatformRegex()`，在 Android/JVM 上直接用标准 `Regex`/`Pattern` 实现即可），另有少量仅用于 JS 导出的 `kotlin.js.JsExport`/`JsStatic` 注解。上游未向 Maven Central 发布独立 JVM 包。
- **已定方案**：在 `android/` 工程中建立本地 `:gkd-selector` Gradle 子模块，**直接复用与网页端同版本（`0.6.1`）的官方 Kotlin `gkd-selector` 源码** + JVM 正则 `actual` 实现，保证两端在语法解析、类型检查、`fastQueryList` 判定与节点匹配结果上 **100% 零漂移**。
- **版本锁定与合规备注**：
  - 仓库内建立版本一致性检查：Android `:gkd-selector` 锁定版本必须与根目录 `package.json` 的 `@gkd-kit/selector` 版本号一致，升级时双端同步。
  - 上游 `gkd-selector` 协议为 **`GPL-3.0-only`**（网页端当前也已直接打包依赖）；后续发版与对外声明须遵守其 GPL-3.0 源码公开与许可声明要求。

---

## 三、九大核心对象归属与 JSON 契约定义

> 约定：跨端契约统一使用 UTF-8 JSON（对外交付 GKD 时由领域序列化器输出 GKD 兼容 JSON5）。**省略字段表示未设置，除非 GKD 官方协议明确允许（如 `activityId: null`、`attr.text: null`），严禁输出多余 `null` 键。**

| 领域对象 | 归属分层 | 核心跨端 JSON 契约字段 | 留在平台层 / 界面层的部分 |
| --- | --- | --- | --- |
| **1. 快照（Snapshot）** | 领域：`RawGkdSnapshot`、`DeviceSnapshotSummary`、`NormalizedSnapshot`（派生索引不落盘） | `id: int64`、`appId: string`、`activityId: string \| null`、`screenWidth/Height: int`、`isLandscape: bool`、`appInfo?`、`device?`、`gkdAppInfo?`、`nodes: SnapshotNode[]` | `screenshotUrl`（Web `blob:`）/ `Bitmap`（Android）、加载态 `openingId`、列表勾选集合 `selectedSnapshotIds`、自定义备注映射（持久化适配层） |
| **2. 节点（Node）** | 领域：`SnapshotNode`、`SnapshotNodeAttr`、`NormalizedSnapshotNode` | `id: int`、`pid: int`、`idQf: bool \| null`、`textQf: bool \| null`、`attr: { id, vid, name, text, desc, clickable, focusable, checkable, checked, editable, longClickable, visibleToUser, left, top, right, bottom, width, height, childCount, index, depth }`（`children: int[]` 由归一化纯函数派生） | `nodeById` 内存哈希索引、画布缩放后屏幕坐标 |
| **3. 选点（Pick）** | 领域：`PickInput`、`PickContextContract` | **输入**：`snapshotId`、`point: { x, y }`、`actionMode: "click" \| "swipe"`、`extraFeatureNodeIds?: int[]`<br>**输出**：`point`、`pickedNodeId: int`、`containingNodeIds: int[]`、`ancestorIds: int[]`、`siblingIds: int[]`、`clickableAncestorId: int \| null`、`nearbyTextNodeIds: int[]`、`visualStackIds: int[]` | 拖拽放大镜手势坐标、`canvasPickIntent`（`normal`/`repick`/`addFeature`）、画布滚动定位 |
| **4. 场景与参数（RuleSettings & CustomScenario）** | 领域：`RuleSettings`、`SwipeDraftConfig`、`CustomScenario` | `groupName`、`activityIds`、`matchTime`、`actionMaximum`、`actionCd`、`resetMatch`、`action?`、`actionDelay?`、`forcedTime?`、`matchRoot?`、`swipeDraft?: { anchor, direction, start, end, duration }`；`CustomScenario: { id, name, description?, ruleSettings }` | `customScenarioEditorOpen`、输入框草稿与临时报错文案、`swipeErrorFocusTick`、最近使用的点击/滑动场景 ID 记忆 |
| **5. 候选与验证（Candidate & Validation）** | 领域：`SelectorPlan`、`RuleDraft`、`RuleActionPlan`、`SelectorValidationContract`、`RiskBreakdown`、`SelectorCandidateContract` | `id`、`strategyName`、`title`、`plan`、`rule: RuleDraft`、`actionPlan`、`groupName`、`baseScore`、`rankPenalty?`、`validation: { hitCount, clickNodeIds, supportNodeIds, canFastQuery?, status?, diagnostics?, excludedMatches?, unparsedMatches? }`、`risk: { finalScore, level, items, positiveScore, cappedPositiveScore, penaltyScore }`、`riskNotes`、`debugAdvice` | 选中项 `selectedCandidateId`、抽屉开关 `candidateDrawerOpen`、卡片展开态 |
| **6. 规则与流程（AppRuleDraft & Flow）** | 领域：`AppRuleDraft`、`FlowStepContract`、`FlowAssemblyResult` | `AppRuleDraft: { id, name, groups: [{ key, name, desc?, fastQuery?, enable?, activityIds?, ..., swipeArg?, position?, rules: RuleDraft[] }] }`；`FlowStepContract: { id, title, note, delayNote, preKeys?, scenarioId, ruleSettings, snapshotId, pickedNodeId?, extraFeatureNodeIds?, selectedRule? }`；`FlowAssemblyResult: { appDraft, json5, errors }` | 拖拽排序中间态（`@dnd-kit` / Compose drag state）、当前激活步骤 `activeFlowStepId`、工作区单步/多步开关 |
| **7. 订阅与内联测试（Subscription & InlineTesting）** | 领域：`RawSubscriptionDraft`、`InlineRuleTestingState`（`version: 1`）、`LibrarySource`、`LibrarySelection`、`LibraryImportRecord` | `RawSubscriptionDraft: { id, name, version, author, apps: AppRuleDraft[] }`；`InlineRuleTestingState: { version: 1, items: InlineRuleTestItem[], aiSessions: InlineAiSession[], updatedAt? }`；`LibrarySource/Selection/ImportRecord`（对齐 `src/types/subscriptionLibrary.ts`） | `importingItemIds`、`syncError`、`loading`、测试管理弹窗开关、`thumbnailUrl`（按 `snapshotId` 平台按需取图） |
| **8. AI 契约与会话（AI Contract）** | 领域：`AiRuleOutputContract`、`AiRuleCandidate`、`AiCandidateVerification`、`AiCandidateFeedback`、`AiModelConfig`（纯数据结构） | `AiRuleCandidate: { id, title, summary, risk?, app: AppRuleDraft, originalSwipeArgs? }`；`AiRuleOutputContract` 硬约束与 `AI_SWIPE_RULE_CONTRACT`；提示词拼装与 JSON5 容错修复解析；`AiModelProfileStore` 持久化结构 | HTTP 流式/非流式请求发送、`aiLoading`、`aiElapsedSeconds`、密钥显隐开关 `showKey`、模型搜索框与浮层开关 |
| **9. 导出结果（ExportResult）** | 领域：`RuleExportArtifact`、`SnapshotExportTextArtifact` | `RuleExportArtifact: { format: "json5", content, appDraft, errors }`；`SnapshotExportTextArtifact: { stem, markdownName, markdownContent, screenshotName }` | 写入系统剪贴板、Android `MediaStore`/下载目录落盘、浏览器 `<a download>`、截图打码 PNG 像素渲染与导出 |

---

## 四、版本策略（对外产物与内部契约分离）

### 1. 对外 GKD 产物协议（零私有字段）
- 适用对象：`AppRuleDraft`、`RuleDraft`、`GkdSwipeArg`、`GkdPosition`、`RawSubscriptionDraft`。
- 规则：
  - 严格对齐官方 **GKD `>= 1.13.0`** 与 **`@gkd-kit/selector 0.6.1`** 规范（含 `swipeArg` 9 变量四则表达式、严禁 `null` 键、`action: "swipe"` 与 `position` 互斥、`duration` 必须为正整数）。
  - 严禁向 GKD 产物对象注入 `schemaVersion` 或任何工具私有字段，确保导出的 JSON5 可直接被官方 GKD 导入。

### 2. 内部持久化与跨端回归契约（显式 `schemaVersion`）
- 适用对象：`contracts/` 下的跨端测试夹具、`InlineRuleTestingState`（当前已有 `version: 1`）、`AiModelProfileStore`、`CustomScenario` 存储、以及后续新增的本地存储文件。
- 演进规则：
  - **小变动（向后兼容）**：只新增可选字段；读取端必须忽略未知字段（Kotlin `ignoreUnknownKeys = true`），缺失的新字段自动回落默认值。
  - **破坏性变更**：递增 `schemaVersion`（如 `1 -> 2`），且必须同时提供确定性迁移函数（`migrateV1ToV2`）与旧数据回归单测，确保旧版 APK 覆盖升级绝不丢用户数据。
  - **高版本降级保护**：若读到高于当前客户端支持的 `schemaVersion`，不得静默清空用户数据，返回结构化 `UNSUPPORTED_SCHEMA_VERSION` 错误并保留原始数据。

---

## 五、统一错误模型（`DomainError`）

跨端领域层所有校验、解析、护栏与装配失败统一返回结构化错误，不依赖字符串正则猜错因；界面层直接消费 `field`、`message` 和 `hint` 呈现字段旁错误与可关闭提示：

```json
{
  "code": "SWIPE_DURATION_INVALID",
  "severity": "hard",
  "field": "swipeDraft.duration",
  "message": "滑动持续时长必须是大于 0 的整数（毫秒）",
  "hint": "请填写正整数，例如翻页 180~350、卡片侧滑 120~250",
  "details": { "rawValue": "0" }
}
```

- **字段约束**：
  - `code`：稳定全大写错误码（跨端回归测试直接断言 `code` 与 `severity`，避免因文案微调误报失败）。
  - `severity`：`"hard"`（阻断复制/测试/导入等提交动作）或 `"soft"`（仅警示，不阻断操作，如可能连滑提醒）。
  - `field?`：对应表单字段路径（供 UI 精准在字段旁显示并聚焦首个错误字段，满足项目规则「字段错误不只靠颜色或浮动气泡表达」）。
  - `message`：给普通用户看懂的中文原因说明。
  - `hint`：明确告诉用户**怎么改**。
- **与平台/设备错误的分界**：
  - 纯领域错误码前缀：`SNAPSHOT_*`、`PICK_*`、`SELECTOR_*`、`SWIPE_*`、`RULE_*`、`FLOW_*`、`AI_PARSE_*`、`CONTRACT_*`。
  - 网络/设备/权限错误归属平台适配层（在 [Android 设备服务接入契约](tickets/device-service-contract.md) 中定义为 `DeviceServiceError`，如 `DEVICE_UNREACHABLE`、`DEVICE_TIMEOUT`、`GKD_VERSION_UNSUPPORTED`），不混入纯领域函数。

---

## 六、不可变数据边界与跨端一致性机制

1. **纯函数与确定性注入**：
   - 所有领域函数禁止内部直接读取时钟、随机数或全局存储；需要时间戳或 ID 时通过显式参数（如 `nowMs: number`、`idGenerator`）注入（默认实现留在入口薄壳），确保同一输入在 TypeScript 与 Kotlin 中输出逐字节一致。
   - 所有跨端数据结构在 TypeScript 中标记 `readonly` / 不原地修改入参，在 Kotlin 中采用 `data class` + 不可变 `List`/`Map`（修改一律返回新副本）。
2. **共享黄金样例目录约定（后续移植阶段落地）**：
   - 在仓库根目录建立 `contracts/`：
     - `contracts/README.md`：记录当前 `contractVersion` 与锁定引擎版本（`@gkd-kit/selector 0.6.1`）。
     - `contracts/fixtures/<domain>/`：存放成对的 `input.json` + `expected.json` 黄金样例（首期覆盖：`snapshot-normalize`、`node-pick`、`selector-validate`、`candidate-generate`、`swipe-expression-guardrails`、`rule-draft-export`、`flow-assembly`）。
   - **双端同测**：Web 端 `vitest` 与 Android 端 `JUnit 4`（通过 Gradle 读取同一目录）共同消费同一套 `contracts/fixtures/`，任一端逻辑偏离立即红灯拦截。

---

## 七、对下游票据的直接输入

本决策完成后，[确定 Kotlin 规则逻辑移植顺序与一致性验证](tickets/kotlin-port-order-and-parity.md) 已解除阻塞，可直接依据本文档的九大对象边界、`contracts/fixtures/` 机制与 `:gkd-selector` 方案排定具体移植顺序。
