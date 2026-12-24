---
title: Compose 工作台的页面与状态边界设计
labels:
  - wayfinder:decision
status: active
parent: GKD Rule Studio 原生架构重构路线图
updated: 2026-12-20
---

# Compose 工作台的页面与状态边界设计

本文档基于 [现有功能保留矩阵](feature-preservation-matrix.md)、[领域契约边界](domain-contract-boundary.md) 与 [Android 设备服务接入契约](device-service-contract.md)，结合对现有 [AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx) 和 [androidOverlayBack.ts](../../src/components/androidOverlayBack.ts) 的源码实测，确定 Android Compose 原生端的页面导航结构、控制器状态归属、单向通信约定、硬件返回键分层栈与快照恢复机制。

核心目标：**彻底拆解现有 7,700+ 行单文件 60+ 状态的大杂烩，避免把旧的跨页状态耦合搬进 Compose**，同时保持用户熟悉的全部交互路径。

---

## 一、两层页面骨架与路由图

```mermaid
flowchart TD
    Shell["主壳层（显示底部 4 Tab 导航）"]
    Home["Home · 快照\n连接 GKD / 快照列表 / 勾选操作条"]
    LibRoot["Library · 规则库列表\n多源管理 / 应用搜索"]
    LibDetail["LibraryAppDetail · 应用规则组\n组搜索 / 试跑 / 一键导入"]
    Tests["Tests · 测试管理\n测试中徽标 / 状态流转 / 同步重试"]
    Settings["Settings · 设置\n外观 / AI配置 / 能力速查 / 公告 / 日志 / 更新 / 反馈"]

    WS["Workspace · 全屏工作区（隐藏主底栏）\n顶部画布 + 动作模式 + 5 Tab（场景/候选/Prompt/步骤/AI）"]
    Overlays["全局显式模态浮层栈（List&lt;StudioOverlay&gt;）\n按打开先后入栈，返回键只弹出栈顶一层"]

    Shell --> Home
    Shell --> LibRoot
    LibRoot --> LibDetail
    Shell --> Tests
    Shell --> Settings

    Home -- "单选进单步 / 多选进多步" --> WS
    WS -. "压栈浮层（候选抽屉/测试弹层/AI会话/选择单）" .-> Overlays
    Home -. "压栈浮层（打码导出/删除确认）" .-> Overlays
    Settings -. "压栈浮层（外观/AI配置/模型选择/公告/日志/更新/反馈）" .-> Overlays
```

- **默认启动入口**：进入主壳层 `Home`（快照 Tab）。
- **工作区 5 Tab 边界**：`scene`（场景）、`candidates`（候选）、`prompt`（外部 AI）、`steps`（步骤，仅 `flow` 多步模式可见；切回 `single` 时若正停在 `steps` 自动回落到 `prompt`）、`ai`（内置 AI）。
- **全功能入口一次占位（渐进点亮）**：Wave 1 先把 `Home -> Workspace(点击单步 + 场景 + 候选 + 导出)` 跑通，底部 4 Tab 和工作区其余 Tab 在对应波次前可按共存策略桥接到现有 WebView 页（具体切换规则由 [WebView 与 Compose 共存迁移策略](tickets/webview-compose-migration.md) 定稿）。

---

## 二、状态归属切分（谁持有、谁只读）

彻底禁止任意页面互相修改对方状态。全部状态严格归属到三类控制器：

### 1. `AppController`（应用级单实例，进程生命周期）
只持有**真正跨页面共享**的数据与服务句柄：
- **设备连接状态**：`deviceUrl`、`connectionState`（未连接 / 连接中 / 已连接 / 失败带 `DeviceServiceError`）、`serverInfo`、`GkdDeviceService` 活跃会话。
- **快照摘要与热缓存**：`snapshots: List<DeviceSnapshotSummary>`、`snapshotNames: Map<Long, String>`、LRU 内存缓存（按 `snapshotId` 缓存已拉取的 `NormalizedSnapshot` 与 `ScreenshotBytes`，避免重复走网络）。
- **跨页共享业务状态**：
  - `inlineTesting: InlineRuleTestingState`（工作区、测试 Tab、规则库共同读写，单一真相源）
  - `aiProfileStore: AiModelProfileStore` + `aiConnectionStatus`（设置页配置、工作区 AI 使用）
  - `customScenarios: List<CustomScenario>`（双写持久化）
  - `appearance: GkdNativeThemeState` + `fontScale`（全局主题与系统状态栏/导航栏同步）
  - `announcementState`（非阻塞拉取结果、未读红点与强提醒状态）
- **全局浮层栈与非阻断提示**：`overlayStack: List<StudioOverlay>`、可关闭浮动提示通道（`SnackbarEffect`，不占布局空间、不推挤页面）。

### 2. 主壳页面控制器（各 Tab 独立持有，互不引用）
- **`HomeController`**：设备地址输入草稿与字段校验错误、重连表单折叠态、`selectedSnapshotIds` 勾选集合、重命名草稿、批量删除进行中状态 `deletingSnapshots`。
- **`LibraryController`**：订阅源列表、应用搜索词 `query`、详情 `appId`、`groupQuery`、导入历史与页面提示。
- **`TestsController`**：导入中项集合 `importingItemIds`、`syncError`；列表数据直接订阅 `AppController.inlineTesting`。
- **`SettingsController`**：无重状态，纯聚合展示 + 向 `AppController` 派发打开各设置弹层的命令。

### 3. `WorkspaceController`（工作区作用域：进工作区创建，退回首页保留轻量记忆后释放重内存）
内部显式拆成 4 个互不纠缠的状态切片（直接对应 ADR-0006 与功能矩阵）：

| 切片 | 持有状态 | 领域依赖 |
| --- | --- | --- |
| **`StageSlice`（画布与选点）** | `workspaceMode`（`single`/`flow`）、`actionMode`（`click`/`swipe`）、`activeSnapshotId`、`selectedSnapshotIds`、`pickResult`、`extraFeatureNodeIds`（最多 4 个）、`canvasPickIntent`（`normal`/`repick`/`addFeature`） | `snapshotNormalize`、`nodePicker`、`visualTarget` |
| **`AuthoringSlice`（场景、候选与滑动）** | `scenarioId`（分别记忆最近点击/滑动场景）、`ruleSettings`（含 `swipeDraft`）、`candidates`、`selectedCandidateId`、`swipeFieldErrors`、`focusErrorTick` | `regionCandidates`、`selectorStrategies`、`:gkd-selector`、`swipeExpression`、`swipeGuardrails` |
| **`FlowSlice`（多步骤流程）** | `flowName`、`flowDesc`、`steps: List<FlowStepContract>`、`activeStepId`、`flowDraft` | `flowDraft`、`flowSteps`、`androidLiteFlow` |
| **`AiSlice`（内置与外部 AI）** | `activeSessionId`、`externalPasteText`、`aiLoading`、`aiOperation`、`aiElapsedSeconds`、`aiSwipeOverride`、`aiMessage`、`staticFailurePrompt` | `aiModel`、`aiCandidateVerification`、`fewShotRetrieval`、`helpPrompt` |

---

## 三、单向通信约定（`UiState` + `Command` + `Effect`）

1. **界面只读状态，只发命令**：
   - 每个页面/面板 Composable 只接收不可变 `UiState` 和 `onCommand: (Command) -> Unit` 回调。
   - **禁止**在 Composable 内部直接调用 `SharedPreferences`、`GkdDeviceService`、选择器引擎或拼装规则 JSON5。
2. **跨控制器通过窄命令通信**：
   - 工作区与规则库向测试集合提交规则、同步 GKD、或携带上下文跳转意见反馈时，统一调用 `AppController` 的窄命令（例如 `AppCommand.StartInlineTest(...)`、`AppCommand.ImportRuleToGkd(...)`、`AppCommand.OpenFeedback(context)`），绝不直接改其他页面的状态流。
3. **一次性副作用走独立 `Effect` 流**：
   - 剪贴板复制结果提示、可关闭浮动气泡、表单校验失败时**将焦点移至首个错误字段**、滚动画布预览命中框、调起系统外链/安装器，一律走一次性 `Effect` 通道，避免配置变更或重组时重复触发。

---

## 四、硬件返回键与手势返回分层栈

用显式 `overlayStack: List<StudioOverlay>` 彻底取代现有 `androidOverlayBack.ts` 中 16 个手动维护的布尔开关，保证“每次返回只退一层”且不会因新增弹窗漏接返回键：

| 优先级（从高到低） | 当前所处状态 | 返回键行为 |
| --- | --- | --- |
| **1（最高）** | 不可中断阻塞任务（如 `deletingSnapshots == true` 正在向 GKD 永久删除快照） | **消费并拦截返回**（与现有 `deleteConfirmOpen && !deletingSnapshots` 一致，防误退造成列表状态不明） |
| **2** | 可取消加载遮罩（如正在拉取打码原图 `redactLoading`） | 取消该协程请求并关闭遮罩 |
| **3** | `overlayStack` 非空（例如 `SheetSelect` 压在表单上、`AiModelPicker` 压在 `AiConfigDialog` 上，或 `CandidateDrawer` / `WorkspaceTestSheet` / `ScreenshotRedact` / `UserFeedback` / `Announcement` 等） | 仅弹出栈顶 1 个浮层（`overlayStack.dropLast(1)`） |
| **4** | 工作区画布处于特殊选点态（`canvasPickIntent == addFeature` 或 `repick`） | 先取消特殊选点态回到 `normal`，避免误退出整个工作区 |
| **5** | 处于 `Workspace` 全屏工作区 | 保存当前快照轻记忆后退出工作区，回到 `Home`（保留首页快照勾选态） |
| **6** | 处于 `LibraryAppDetail` 子页面 | 退回 `LibraryRoot` |
| **7** | 处于 `LibraryRoot` / `Tests` / `Settings` | 退回主入口 `Home` |
| **8（最低）** | 处于 `Home` 且 `overlayStack` 为空 | 不消费，交还 Android 系统退回桌面 |

---

## 五、快照恢复与生命周期（三层防丢、绝不撑爆 Bundle）

Android 的 `SavedStateHandle` / `Bundle` 有约 1 MB 的 Binder 事务上限，**严禁把整张快照节点树或截图 Bitmap 塞进 `SavedStateHandle`**。采用三层恢复机制：

1. **第 1 层：单快照轻记忆（持久化存储，对应现有 `gkd-rule-studio-snapshot-memory`）**
   - 仅存小体积 JSON 索引：`snapshotId -> { point, pickedNodeId, extraFeatureNodeIds, selectedMatchesKey, actionMode, scenarioId }`（LRU 保留最近 50 条快照记忆，防存储无限膨胀）。
   - 切换或重进同一快照时：优先按 `pickedNodeId` 恢复选点（节点不存在则退回按 `point` 坐标重选）→ 重算候选 → 按 `selectedMatchesKey` 保持上次选中的候选（沿用现有 `AndroidLiteApp.tsx` 的保选逻辑）。
2. **第 2 层：应用内 LRU 热缓存（`AppController` 内存）**
   - 缓存最近访问的若干张 `NormalizedSnapshot`（节点树）与已解码截图；工作区左右切换快照或从工作区退回首页再进同一快照时毫秒级零网络恢复。
3. **第 3 层：系统后台回收后的进程重建（`SavedStateHandle` 仅存轻 ID）**
   - `SavedStateHandle` 只保存当前路由、选中快照 ID 列表、`activeSnapshotId`、`workspaceMode`、`activeTab`、`activeStepId`（总计 < 4 KB）。
   - 进程重建回到 `Workspace` 时：自动用已记忆的设备地址静默重连 → 按 `activeSnapshotId` 重拉快照与截图 → 叠加第 1 层轻记忆恢复选点与候选；若 GKD 服务已断开，则在工作区顶部显示可操作的重连提示或优雅退回首页，绝不闪退或黑屏。

---

## 六、对下游票据的直接输入

本设计完成后，最后一张阻塞中的票据 [确定 WebView 与 Compose 的共存迁移策略](tickets/webview-compose-migration.md) 已正式解除前置阻塞，可直接基于本设计中的主壳 4 Tab、全屏工作区、显式浮层栈和共享 `AppController` 持久化键规划双壳共存与退场方案。
