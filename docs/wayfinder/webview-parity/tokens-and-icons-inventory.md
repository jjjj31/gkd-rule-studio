# WebView 设计令牌与 46 个 Lucide 图标盘点清单

- **数据源**：`src/styles/tokens.css`（9 组预设 × 50 个语义令牌 = 450 条）与 `lucide-react@1.16.0`（46 个唯一图标，148 个 SVG 原语，0 遗漏）。
- **机器可读完整清单**：[tokens-and-icons-manifest.json](tokens-and-icons-manifest.json)

## 一、9 组视觉预设核心令牌对照

| 预设 × 模式 | 背景 (`--gkd-bg`) | 主面 (`--gkd-surface`) | 次面 (`--gkd-surface-2`) | 主色 (`--gkd-primary`) | 卡片圆角 | 按钮圆角 | 底栏指示器 | 特殊形态 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `m3-sky` (light) | `#f7f9fc` | `#ffffff` | `#edf2fa` | `#0b57d0` | `20px` | `999px` | `#c2e7ff` | 柔和无边界层级 |
| `m3-sky` (dark) | `#111318` | `#1b1e24` | `#242933` | `#a8c7fa` | `20px` | `999px` | `#004a77` | 柔和无边界层级 |
| `workspace` (light) | `#f8f9fa` | `#ffffff` | `#f1f3f4` | `#1a73e8` | `12px` | `8px` | `#e8f0fe` | 1px 发丝边界线 |
| `workspace` (dark) | `#17181a` | `#202124` | `#292a2d` | `#8ab4f8` | `12px` | `8px` | `rgba(138, 180, 248, 0.18)` | 1px 发丝边界线 |
| `ai-studio` (light) | `#fafafa` | `#ffffff` | `#f3f4f6` | `#18191b` | `14px` | `10px` | `#eceef1` | 1px 发丝边界线 |
| `ai-studio` (dark) | `#131314` | `#1b1c1f` | `#24262a` | `#eceff4` | `14px` | `10px` | `#2b2e34` | 1px 发丝边界线 |
| `material-you` (light) | `var(--gkd-my-bg, #f4faf6)` | `var(--gkd-my-surface, #fbfefc)` | `var(--gkd-my-surface-2, #e8f3ec)` | `var(--gkd-my-primary, #256a4d)` | `24px` | `999px` | `var(--gkd-my-nav-indicator, #bcecd2)` | 柔和无边界层级 |
| `material-you` (dark) | `var(--gkd-my-bg, #0f1512)` | `var(--gkd-my-surface, #171f1b)` | `var(--gkd-my-surface-2, #202a25)` | `var(--gkd-my-primary, #8cd6b4)` | `24px` | `999px` | `var(--gkd-my-nav-indicator, #1c4e38)` | 柔和无边界层级 |
| `cyberpunk` (dark) | `#070a10` | `#0d121a` | `#121a24` | `#00f0ff` | `2px` | `2px` | `rgba(0, 240, 255, 0.16)` | 斜切角 + 扫描线(1) |

## 二、全量 50 个语义令牌分组

- **表面与层级 (8)**：`--gkd-bg`, `--gkd-surface`, `--gkd-surface-2`, `--gkd-surface-3`, `--gkd-nav-bg`, `--gkd-nav-indicator`, `--gkd-nav-indicator-fg`, `--gkd-stage-bg`
- **边框与阴影 (6)**：`--gkd-border`, `--gkd-border-strong`, `--gkd-topbar-border`, `--gkd-nav-border`, `--gkd-stage-border`, `--gkd-shadow-card`, `--gkd-shadow-float`
- **文本与状态语义 (15)**：`--gkd-text`, `--gkd-text-2`, `--gkd-muted`, `--gkd-status-fg`, `--gkd-primary`, `--gkd-on-primary`, `--gkd-primary-soft`, `--gkd-on-primary-soft`, `--gkd-success`, `--gkd-success-soft`, `--gkd-warn`, `--gkd-warn-soft`, `--gkd-danger`, `--gkd-danger-soft`, `--gkd-code-bg`, `--gkd-code-fg`
- **表单与品牌 (5)**：`--gkd-input-bg`, `--gkd-input-border`, `--gkd-brand-bg`, `--gkd-brand-fg`, `--gkd-brand-radius`
- **圆角、间距与导航几何 (10)**：`--gkd-radius-card`, `--gkd-radius-control`, `--gkd-radius-btn`, `--gkd-radius-chip`, `--gkd-radius-sheet`, `--gkd-card-gap`, `--gkd-card-pad`, `--gkd-nav-ind-radius`, `--gkd-nav-ind-w`, `--gkd-nav-ind-h`
- **经典赛博特效 (4)**：`--gkd-card-clip`, `--gkd-btn-clip`, `--gkd-top-stripe`, `--gkd-scanline-opacity`
- 实际提取总数：每组 **50** 项。

## 三、46 个 Lucide 线性图标与落地方案评估

- **统计**：46 个图标共 148 个基础几何原语（`path`: 129、`circle`: 12、`rect`: 5、`line`: 2），全部使用 24×24 viewBox、2dp 描边圆头圆角。
- **落地方案结论（已验证最优）**：由脚本从 `tokens-and-icons-manifest.json` 确定性生成单个 Kotlin 文件 `GkdLucideIcons.kt`（通过 Compose `ImageVector.Builder` + `PathParser` 直接构造，惰性缓存 `by lazy`）。相比 46 个 Android XML VectorDrawable，不膨胀 `resources.arsc`、R8 压缩后增量约 ~15 KB，并支持动态着色与精确笔触一致性。

| 图标名 | 源文件 | 原语数 | 使用位置 |
| --- | --- | --- | --- |
| `AlertTriangle` | `triangle-alert.mjs` | 3 | `AndroidUpdatePanel.tsx`, `AnnouncementModal.tsx` |
| `ArrowUpRight` | `arrow-up-right.mjs` | 2 | `AnnouncementModal.tsx` |
| `BookOpen` | `book-open.mjs` | 2 | `AndroidLiteApp.tsx`, `SubscriptionLibrary.tsx` |
| `Bot` | `bot.mjs` | 6 | `AndroidAiPanel.tsx`, `AndroidLiteApp.tsx`, `SettingsTabView.tsx` |
| `Camera` | `camera.mjs` | 2 | `AndroidLiteApp.tsx` |
| `Check` | `check.mjs` | 1 | `AndroidAiConfigDialog.tsx`, `AndroidLiteApp.tsx`, `AppearanceSheet.tsx`, `CandidateDrawer.tsx`, `SheetSelectHost.tsx`, `UserFeedbackPanel.tsx` |
| `ChevronLeft` | `chevron-left.mjs` | 1 | `AndroidLiteApp.tsx`, `ScreenshotRedactDialog.tsx`, `SubscriptionLibrary.tsx` |
| `ChevronRight` | `chevron-right.mjs` | 1 | `AndroidLiteApp.tsx`, `SettingsTabView.tsx` |
| `ClipboardCopy` | `clipboard-copy.mjs` | 5 | `AndroidAiPanel.tsx`, `AndroidLiteApp.tsx`, `SubscriptionLibrary.tsx` |
| `Copy` | `copy.mjs` | 2 | `AndroidAiConfigDialog.tsx`, `AndroidAiPanel.tsx`, `AndroidLiteApp.tsx` |
| `Download` | `download.mjs` | 3 | `AndroidLiteApp.tsx`, `AndroidUpdatePanel.tsx`, `AnnouncementModal.tsx`, `ScreenshotRedactDialog.tsx`, `SettingsTabView.tsx`, `SubscriptionLibrary.tsx` |
| `Eye` | `eye.mjs` | 2 | `AndroidAiConfigDialog.tsx`, `CandidateDrawer.tsx` |
| `EyeOff` | `eye-off.mjs` | 4 | `AndroidAiConfigDialog.tsx` |
| `FileText` | `file-text.mjs` | 5 | `AndroidLiteApp.tsx` |
| `KeyRound` | `key-round.mjs` | 2 | `AndroidAiConfigDialog.tsx` |
| `Layers` | `layers.mjs` | 3 | `AndroidLiteApp.tsx` |
| `ListChecks` | `list-checks.mjs` | 5 | `AndroidAiConfigDialog.tsx`, `AndroidAiPanel.tsx`, `AndroidLiteApp.tsx`, `SnapshotSelectionBar.tsx` |
| `ListOrdered` | `list-ordered.mjs` | 6 | `AndroidLiteApp.tsx` |
| `Loader2` | `loader-circle.mjs` | 1 | `AndroidLiteApp.tsx`, `SubscriptionLibrary.tsx` |
| `Megaphone` | `megaphone.mjs` | 3 | `AndroidLiteApp.tsx`, `AnnouncementModal.tsx`, `SettingsTabView.tsx` |
| `MessageSquareWarning` | `message-square-warning.mjs` | 3 | `SettingsTabView.tsx`, `UserFeedbackPanel.tsx` |
| `Monitor` | `monitor.mjs` | 3 | `AppearanceSheet.tsx`, `SettingsTabView.tsx` |
| `Moon` | `moon.mjs` | 1 | `AppearanceSheet.tsx` |
| `Music2` | `music-2.mjs` | 2 | `AndroidLiteApp.tsx` |
| `Palette` | `palette.mjs` | 5 | `SettingsTabView.tsx` |
| `Pencil` | `pencil.mjs` | 2 | `AndroidLiteApp.tsx`, `SnapshotSelectionBar.tsx` |
| `Plus` | `plus.mjs` | 2 | `AndroidAiPanel.tsx`, `AndroidLiteApp.tsx`, `SubscriptionLibrary.tsx` |
| `RefreshCw` | `refresh-cw.mjs` | 4 | `AndroidAiConfigDialog.tsx`, `AndroidAiPanel.tsx`, `AndroidLiteApp.tsx`, `SubscriptionLibrary.tsx` |
| `RotateCcw` | `rotate-ccw.mjs` | 2 | `ScreenshotRedactDialog.tsx` |
| `ScanLine` | `scan-line.mjs` | 5 | `AndroidLiteApp.tsx` |
| `ScrollText` | `scroll-text.mjs` | 4 | `SettingsTabView.tsx` |
| `Search` | `search.mjs` | 2 | `SubscriptionLibrary.tsx` |
| `Settings` | `settings.mjs` | 2 | `AndroidLiteApp.tsx` |
| `Shield` | `shield.mjs` | 1 | `SettingsTabView.tsx` |
| `ShieldAlert` | `shield-alert.mjs` | 3 | `AndroidUpdatePanel.tsx` |
| `SlidersHorizontal` | `sliders-horizontal.mjs` | 9 | `AndroidLiteApp.tsx` |
| `Smartphone` | `smartphone.mjs` | 2 | `AndroidLiteApp.tsx`, `SettingsTabView.tsx` |
| `Sparkles` | `sparkles.mjs` | 4 | `AndroidLiteApp.tsx`, `AnnouncementModal.tsx` |
| `Star` | `star.mjs` | 1 | `AndroidLiteApp.tsx`, `SettingsTabView.tsx` |
| `Sun` | `sun.mjs` | 9 | `AppearanceSheet.tsx` |
| `Trash2` | `trash-2.mjs` | 5 | `AndroidAiConfigDialog.tsx`, `AndroidLiteApp.tsx`, `SubscriptionLibrary.tsx`, `UserFeedbackPanel.tsx` |
| `Type` | `type.mjs` | 3 | `SettingsTabView.tsx` |
| `Undo2` | `undo-2.mjs` | 2 | `ScreenshotRedactDialog.tsx`, `UserFeedbackPanel.tsx` |
| `Wifi` | `wifi.mjs` | 4 | `AndroidLiteApp.tsx` |
| `WifiOff` | `wifi-off.mjs` | 7 | `AndroidLiteApp.tsx` |
| `X` | `x.mjs` | 2 | `AndroidAiConfigDialog.tsx`, `AndroidLiteApp.tsx`, `AndroidUpdatePanel.tsx`, `AnnouncementModal.tsx`, `AppearanceSheet.tsx`, `CandidateDrawer.tsx`, `GkdCapabilitiesSheet.tsx`, `ScreenshotRedactDialog.tsx`, `SheetSelectHost.tsx`, `SnapshotSelectionBar.tsx`, `SubscriptionLibrary.tsx`, `UserFeedbackPanel.tsx` |
