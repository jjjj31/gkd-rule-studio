# 原生界面 1:1 还原 WebView 视觉系统施工规格

本规格整合 [tokens-and-icons-inventory.md](tokens-and-icons-inventory.md) 与 `.scratch/webview-parity-baseline/` 中的 24 张高清基准截图，作为 Android Compose 全面还原 WebView 界面的唯一实施准绳。

## 1. 语义设计令牌与基础原语层（`nativeui/design/`）

- **`GkdLucideIcons.kt`**：由 `tokens-and-icons-manifest.json` 确定性生成全部 **46 个** `lucide-react` 矢量图标（148 个基础原语，24×24 viewBox，2dp 描边圆头圆角，`by lazy` 惰性缓存），零新增第三方依赖。
- **`GkdDesignTokens.kt`**（通过 `LocalGkdTokens` 在 `GkdStudioTheme` 内提供）：
  - 完整复刻 `src/styles/tokens.css` 全部 **9 组预设 × 50 项令牌**：
    - `bg`、`surface`、`surface2`、`surface3`、`navBg`、`navIndicator`、`navIndicatorFg`、`stageBg`、`stageBorder`
    - `border`、`borderStrong`、`topbarBorder`、`navBorder`、`cardElevation`、`floatElevation`
    - `text`、`text2`、`muted`、`primary`、`onPrimary`、`primarySoft`、`onPrimarySoft`、`success`、`successSoft`、`warn`、`warnSoft`、`danger`、`dangerSoft`、`codeBg`、`codeFg`
    - `inputBg`、`inputBorder`、`brandBgColors`、`brandFg`、`brandRadius`
    - `radiusCard`、`radiusControl`、`radiusBtn`、`radiusChip`、`radiusSheet`、`cardGap`、`cardPad`、`navIndRadius`、`navIndW`、`navIndH`
    - 形态标志：`isCyberpunk`（启用右上斜切角 `CutCornerShape`、顶部青色微光短条 `topStripe`、微弱背景扫描线 `scanlineOpacity`、全局等宽字体 `FontFamily.Monospace`）、`isWorkspace`（Workspace 四色渐变描边品牌标 + 1px 发丝边界线）。
  - `material-you` 动态壁纸色在 Android 12+ 从 `dynamicLightColorScheme` / `dynamicDarkColorScheme` 自动派生 `bg`、`surface`、`surface2`、`primary`、`primarySoft`、`navBg`、`navIndicator` 等色阶，低版本自动回落 `tokens.css` 中的内置绿色系色板。
- **`GkdPrimitives.kt`**（统一组件原语，所有页面禁止裸堆粗边框 M3 默认控件）：
  - `GkdTopAppBar`：54dp 统一顶栏，左侧 `32dp` 品牌 `G` 图标块 + 粗体标题，右侧连接状态胶囊（`● Wifi GKD x.y.z` / `未连接`）+ 圆形公告小喇叭图标按钮（带未读红点）。
  - `GkdBottomNavBar`：4 项底栏（`Camera` 快照 / `BookOpen` 规则库 / `ListChecks` 测试 / `Settings` 设置），`navIndW × navIndH`（64×32dp）胶囊/切角选中指示器。
  - `GkdCard` / `GkdSubCard`：纯净单层主卡片（`surface` + `border` + 赛博顶边青光条与切角）与次表面子卡（`surface2`），消灭笨重套娃边框。
  - `GkdFilledTextField`：复刻 WebView 无框柔和填充输入框（`inputBg` + 聚焦/报错描边，替代土味高边框 `OutlinedTextField`）。
  - `GkdPrimaryButton` / `GkdTonalButton` / `GkdDangerButton` / `GkdCircleIconButton` / `GkdSegmentedControl` / `GkdDashedEmptyState` / `GkdFloatingToast` / `GkdBottomSheetShell` / `GkdModalDialogShell`。
- **清理旧原型**：删除被否决的一次性 `nativeui/prototype/` 目录与 `NativeStudioActivity` / `UiRuntimeRouter` 中的 `.uipreview` 原型挂钩。

## 2. 主壳与四大一级页面对照要点

- **快照首页 (`HomeScreen.kt`)**：
  - 已连接：单张顶部紧凑连接卡（左侧圆形浅蓝 `Smartphone` 图标 + 等宽地址与 `官方 GKD x.y.z · N 条快照` + 右侧胶囊 `重连/切换` 按钮）。未连接/切换时展开内联校验表单（无框柔和输入框 + 主色连接按钮 + 字段旁错误指引）。
  - 设备快照主卡：顶行「设备快照」+ 右侧胶囊 `刷新` 按钮；每条快照放在 `surface2` 圆角子卡内（左侧复选框 + 中间 `MM/dd HH:mm · 应用名/备注` + 右侧两个圆形图标按钮：`Pencil` 打码 + `Download` 导出；选中项亮起主色浅底+主色细边）。
  - 选中悬浮底栏（位于底栏上方、脱离文档流）：两行清爽胶囊操作按钮（主色 `打开工作区（单步/多步）`、`重命名`、`打码`、`危险红删除`、`取消`）。
- **设置分组页 (`SettingsScreen.kt`) & 外观快捷抽屉 (`AppearanceSheet`)**：
  - 组标题置于纯白卡片外部上方（主色小粗体：「外观与显示」「AI 助手」「设备连接」「运行模式」「帮助与反馈」「关于」）。
  - 每行 `GkdSettingsRow`：左侧 `38dp` 圆形 `primarySoft` 底 + 主色 Lucide 图标，中间标题/副标题，右侧值/色点/胶囊/分段开关/右箭头：
    - 「主题外观」右侧显示色圆点 + `预设名 · 浅色/深色 >`，点击弹出 1:1 WebView 风格 `AppearanceSheet` 底部抽屉（2 列 5 套预设胶囊网格 + 底部 3 段式「☀ 浅色 | 🌙 深色 | 🖥 跟随系统」分段开关）。
    - 「界面字号」右侧行内直接放置两档分段胶囊 `[ 标准 | 大号 ]`。
    - 「内置 AI 模型配置」右侧显示连通状态胶囊 + `>`；「GKD HTTP 服务连接」显示已连接/未连接状态胶囊 + `>`；「运行模式」提供行内双壳引擎分段 `[ 经典 WebView | Compose 原生 ]` 与切回按钮；「帮助与反馈」整齐收齐全部 6 项入口；「关于」静态信息行。
- **规则库 (`LibraryScreen.kt` / `LibraryAppDetailScreen.kt`) & 测试管理 (`TestsScreen.kt`)**：
  - 共用 `GkdTopAppBar`（标题「订阅规则库」/「测试管理」）。
  - 规则库：纯白搜索卡片（`Search` 图标 + 柔和填充搜索框 + `N 个来源 · M 个应用`）、可折叠「管理订阅来源」卡片（柔和填充链接输入框 + 胶囊 `+ 添加` 按钮）、虚线柔和空态卡 / 应用列表卡。
  - 测试管理：顶行「当前测试」+ 统计副标题、虚线空态卡 / 状态流转测试记录卡。

## 3. 全屏选点工作台 (`nativeui/workspace/`) 对照要点

- 顶部舞台大卡（`GkdCard`）：
  - Meta 栏：圆形 `<` 返回 + 省略标题 + 胶囊 `当前测试` + 两段胶囊 `[ 单步 | 多步 ]`（外加右侧快捷外观图标按钮）。
  - 动作模式栏：轻量两段胶囊 `[ 点击 | 滑动 ]`。
  - 暗灰舞台（`#1c1e22`，圆角 16dp，浅/深模式一致）：高对比双层描边节点框（白/暗外光晕 + 主色内框）、2.6× 放大镜双层外环准星、左下角半透明黑底胶囊图例 `● 选点  ● 命中  ● 支持`、滑动模式起终点手柄与边缘手势警示带。
  - 舞台下方主目标紧凑条 + 右侧胶囊 `+ 加特征` 按钮（滑动模式切换紧凑滑动轨迹条）。
- 舞台卡下方独立纯白圆角容器：**4/5 栏图标+中文子标签栏**（`SlidersHorizontal` 场景 / `Layers` 候选 / `FileText` Prompt / `ListOrdered` 步骤 / `Sparkles` AI，选中项用 `primarySoft` 圆角块高亮）。
- 下方独立纯白内容卡（识别方案/首选候选/场景参数/Prompt/AI 会话）与 5 套预设自适应的「查看全部候选」底部抽屉。

## 4. 次级弹窗与抽屉对照要点

- 统一使用 `GkdModalDialogShell`（`radiusSheet` 大圆角纯白卡片、右上圆形关闭 `×`、柔和无框输入控件、全宽胶囊主/次/危险按钮）与 `GkdBottomSheetShell`（顶部小抓手 + 标题 + 右上圆形 `×`），全面统一 AI 模型配置弹窗、截图打码弹窗、公告弹窗、意见反馈、自更新、调试日志、支持能力速查与支持作者弹窗。
