# Compose 界面 1:1 复刻 WebView + 点击偏移视觉精修计划

> **状态**：已与用户通过 `/grill-me` 全部拍板定稿，待云端 Antigravity（优先使用 Gemini Helium / Codex 风格高效执行）直接在 `feat/click-position-support` 分支全自动完成开发、单测与构建，并提交推送回远端分支。

## 1. 背景与真机实测暴露的问题

点击偏移（GitHub Issue #17）的领域逻辑、AI 验靶与 Compose 功能接线已完成（T01–T06 已提交到 `feat/click-position-support`）。但在一加 Ace 5（约 `360–411dp` 逻辑宽度）真机安装体验 Compose 原生版后，与 WebView 版对照暴露出严重的排版与复刻偏差：

1. **工作区上下硬劈双分屏，把画布压成一条窄缝（最致命）**
   - 现状：`WorkspaceScreen.kt` 用 `weight(1f)`（上半区：顶栏 + 模式栏 + 画布 + 偏移栏）和 `weight(0.62f)`（下半区：Tab 内容卡）硬劈屏幕；开启 `ClickPositionBar` 后画布被压缩到仅约 `120–140dp` 高度，完全无法正常看图与拖选。
   - WebView 基准（[AndroidLiteApp.tsx](../../src/components/AndroidLiteApp.tsx#L4583-L4760)、[workspace-google.css](../../src/styles/workspace-google.css#L128-L131)）：整页单流式垂直滚动，截图舞台固定 `height: min(58vh, 690px); min-height: 390px;`（`touch-action: none` 锁定画布手势不抢滚动），下方自然排布特征条/偏移栏 → 工作区子标签栏 → Tab 内容卡。
2. **工作区顶栏 5 个元素硬塞 1 行，标题被挤成 `网...`**
   - 现状：`WorkspaceMetaRow` 把 `<` + 应用名 + `当前测试` + `单步|多步` + 调色板图标硬挤在一行，`WorkspaceActionModeRow` 又在右侧塞了长串 `activity.MainActivity · 1264×2780`。
   - WebView 基准：第 1 行 `<` + 完整应用名（如 `网易云音乐`）；第 2 行 `当前测试` + `单步 | 多步`；第 3 行 `点击 | 滑动`；无调色板图标、无挤占空间的 Activity 文本。
3. **点击偏移画布内浮层严重挡屏且底部撞车**
   - 现状：`ScreenshotMagnifierCanvas.kt` 顶部画了一块占画面上半截的大黑多行提示框（`"定偏移点：拖动红环放大镜精调落点（锚点已锁定）"`）；底部左下角图例（`锚点`、`偏移落点`）与右下角胶囊（`◎ 改锚点 | ⊕ 定偏移点`）在手机窄屏横向直接重叠撞车。
4. **`ClickPositionBar` 3 行文字全面省略号截断**
   - 现状：窄屏下 `锚点：smallAlbum...`、`按节点 · 右 5.2%, 上 16....`、`(1096...` 全部被右侧宽按钮挤成 `...`，看不到完整坐标和锚点名。
5. **首页（`HomeScreen.kt` + `GkdTopAppBar`）存在 2 处挤压截断**
   - 顶部标题 `GKD Rule Studio` 被右侧 `GKD 1.13.2` 绿胶囊与公告图标挤成 `GKD Rule Stu...`；
   - 底部多选悬浮条 `SnapshotSelectionBar` 第 1 行横向硬塞 `打开工作区（单步）` + `重命名` + `打码`，导致 `打码` 贴边差点被裁切，两行排版失衡。

---

## 2. 已拍板的设计决策（直接执行，无需再向用户提问）

1. **修复范围**：工作区 + 首页彻底 1:1 复刻 WebView；顺带巡检 `LibraryScreen.kt`、`LibraryAppDetailScreen.kt`、`TestsScreen.kt`、`SettingsScreen.kt`，修复明显的窄屏截断、按钮挤压或嵌套滚动问题。
2. **工作区布局架构**：完全复刻 WebView **单流式整页垂直滚动**：
   - 外层整页单 `verticalScroll`，移除上下 `weight(1f)` / `weight(0.62f)` 硬劈分屏，移除底部 Tab 内容卡片内部重复的 `verticalScroll`（防止嵌套滚动冲突）；
   - 画布使用按窗口高度计算的固定大舞台高度：`coerceIn(390.dp, 640.dp)`（目标约屏幕高度的 `56%–58%`，可用 `LocalConfiguration.current.screenHeightDp` 或 `BoxWithConstraints` 计算）；
   - 画布 `pointerInput` 在拖动放大镜、拖动滑动起终点、拖动偏移十字准星时正确消费触摸事件，**严禁被外层 `verticalScroll` 抢走手势**；在画布外上下滑时可顺畅滚动整页浏览下方偏移栏、Tab 栏与内容卡。
3. **工作区顶栏**：严格 1:1 对齐 WebView：
   - 第 1 行：`<` 返回圆按钮 + 完整应用名（占满剩余宽度，不截断）；
   - 第 2 行：`当前测试` 按钮 + `单步 | 多步` 分段器；
   - 第 3 行：`点击 | 滑动` 分段器；
   - 去掉工作区顶栏的调色板按钮与长串 `activity.xxx · W×H` 后缀。
4. **点击偏移画布内浮层**：
   - **彻底删除**画布顶部那块黑色多行提示浮层；
   - 偏移模式下**收起画布左下角图例**（下方偏移栏已有明确信息），画布右下角仅保留紧凑的 `◎ 改锚点 | ⊕ 定偏移点` 悬浮胶囊，彻底消除撞车与挡屏；
   - 普通点击/滑动模式保持原有左下角图例（`选点 / 命中 / 支持` 及滑动起终点图例）。
5. **`ClickPositionBar` 零截断排版**：
   - 在 `360dp` 窄屏宽度下，保证**锚点名称**、**人话坐标摘要**（如 `按节点 · 右 5.2%, 上 16.4%`）和**实时像素读数**（如 `(1096, 1255)`）完整展示，不出现关键信息省略号；
   - 优化按钮横向内边距与紧凑排版（必要时将「人话摘要」单独成行或与紧凑分段器合理分配，或将微调键与像素/高级表达式拆成清晰不拥挤的紧凑子行），保留全部既有功能：`+ 加特征`、`关闭偏移`（保留草稿）、`按节点 | 按屏幕`、`← ↑ ↓ →`（`±2px`）、折叠式高级表达式编辑区与字段级错误/焦点跳转（遵循 `AGENTS.md`）。
6. **首页顶栏与多选条修复**：
   - [GkdPrimitives.kt](../../android/app/src/main/java/com/gkdrulebuilder/android/nativeui/design/GkdPrimitives.kt#L157) `GkdTopAppBar`：优化标题字号、右侧状态胶囊内边距与间距，保证 `360dp` 屏宽下 `GKD Rule Studio` 完整显示不被截成 `GKD Rule Stu...`；
   - [HomeScreen.kt](../../android/app/src/main/java/com/gkdrulebuilder/android/nativeui/HomeScreen.kt#L465-L530) `SnapshotSelectionBar`：改为规整无裁切的两行布局（第 1 行主按钮 `打开工作区（单步/N 步）` 占满或突出展示；第 2 行均匀放置 `重命名`（单选时）、`打码`（单选时）、`删除`、`取消`，零裁切、不依赖隐藏横向滚动）。

---

## 3. 涉及文件清单与红线约束

### 重点修改文件（仅限 Android 原生 Compose UI 与配套单测）
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/workspace/WorkspaceScreen.kt`
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/workspace/ScreenshotMagnifierCanvas.kt`
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/workspace/ClickPositionBar.kt`
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/design/GkdPrimitives.kt`
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/HomeScreen.kt`
- 巡检并按需修复窄屏挤压：`LibraryScreen.kt`、`LibraryAppDetailScreen.kt`、`TestsScreen.kt`、`SettingsScreen.kt`
- 配套单测：`CanvasCoordinateMathTest.kt`、`WorkspaceClickPositionTest.kt`、`HomeAndTestsStateTest.kt`（如有纯布局计算辅助函数，补写单测验证高度钳制、浮层显隐规则等）

### 严格红线
- **严禁触碰**：`index.html`、`src/main.tsx`、`src/app/`、`docs/adr/0006-webview-bootstrap-and-feature-boundaries.md`、`src/components/`、`site/`、`admin/`、`server/feedback/`。
- **严禁破坏既有行为**：不得回退 T01–T06 的任何点击偏移领域逻辑、AI 验靶、Flow 三态混排或单测。
- **表单与错误提示规范**：遵守仓库 `AGENTS.md`（保留用户输入、字段旁明确修正提示、首错聚焦、修正清除）。

---

## 4. 云端自动化验证与交付要求

> 注：云端 Linux 环境无本地真机 ADB，请完成全部自动化构建与单测验证后提交并推送到 `origin/feat/click-position-support`；真机安装与 `adb screencap` 截图对比将在用户本地开机后接续执行。

### 云端必跑验证命令（Linux 环境，无需 Windows 脚本）
1. **Android 单元单测（全量）**：
   ```bash
   cd android && ./gradlew testDebugUnitTest --console=plain --no-daemon
   ```
   要求：全部测试套件 100% 通过（当前基线 30 suites / 328 tests，0 失败、0 跳过）。
2. **Android Debug APK 全量编译**：
   ```bash
   cd android && ./gradlew assembleDebug --console=plain --no-daemon
   ```
   要求：`BUILD SUCCESSFUL`，Compose UI 与资源零编译错误。
3. **Web/TS 护栏与单测回归确认**（确保未误伤其他文件）：
   ```bash
   pnpm run check:ui && pnpm run typecheck && TZ=Asia/Shanghai pnpm run test
   ```
4. **提交与推送**：
   - 将所有改动以清晰 commit message 提交到 `feat/click-position-support` 分支，并 `git push origin feat/click-position-support`；
   - 在回复中汇总改动文件、每个问题的具体修复点与实测命令结果，说明哪些项待用户本地连手机真机截图核验。
