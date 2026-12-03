# GKD Rule Studio · Android 端 Google 风格多预设 UI 改版验收报告

- **日期**：2026-12-03（北京时间）
- **对应规范**：[docs/specs/google-ui-redesign.md](../specs/google-ui-redesign.md)
- **对应架构决策**：
  - [ADR-0001 语义化 CSS Design Token 多预设主题架构](../adr/0001-css-token-multi-preset-theming.md)
  - [ADR-0002 Android 原生暗色检测、多预设系统栏桥接与单源 Insets 约定](../adr/0002-native-android-theme-and-insets-bridge.md)
- **领域术语表**：[CONTEXT.md](../../CONTEXT.md)（「界面外观」小节）

---

## 一、交付总览（7/7 Ticket 全部完成并经异构审查收口）

| Ticket | 交付内容 | 状态 |
| --- | --- | --- |
| T01 | Android 原生主题桥（`isSystemDarkMode`、`getDynamicColors`、`setSystemBarAppearance`、`get/set/removeNativeUiPref`）、`uiMode` 运行期与 `onResume` 动态色推送、冷启动防闪屏、物理返回键 JS 门控与 JUnit 单测 | 已完成并实测 |
| T02 | 语义化 CSS Token 底座（`src/styles/tokens.css`）、默认 `m3-sky` 的 5 预设外观控制器（`src/lib/appearance.ts`）、离线本机字体栈与首帧防闪脚本（`index.html`） | 已完成并实测 |
| T03 | Google 顶栏、4 项底栏导航（快照 / 规则库 / 测试角标 / 设置）、首页去重与紧凑连接条、`SnapshotSelectionBar` 多选浮层与 PR 插槽、单源顶部 Insets，主题外观入口按真机体验统一收拢在设置页并精简小字说明 | 已完成并实测 |
| T04 | 工作区独立柔和暗灰截图舞台、高对比双层描边节点框、图标+中文子标签与「查看全部候选」4 维筛选抽屉（`CandidateDrawer` + `candidateFilter.ts`） | 已完成并实测 |
| T05 | 5 组 Google 分组设置页（`SettingsTabView`）、标准/大号两档字号全站联动与「GKD 支持能力速查」抽屉（`GkdCapabilitiesSheet` + `gkdCapabilities.ts`） | 已完成并实测 |
| T06 | 7 个子模块 CSS 全量迁移至语义 Token、`submodules-google.css` 统一弹窗与测试管理样式、移除未启用的 `src/ui-polish.css` 与旧 WebView 不兼容的 `color-mix()` | 已完成并实测 |
| T07 | Codex 异构只读代码审查（0 P0 / 3 P1 / 9 P2 全部集中修复并新增回归单测）、真实 `dist/` 412×915 双模式全页实景截图核查与完整 APK 打包 | 已完成并实测 |

---

## 二、已实际验证结果

运行目录：仓库根目录；Shell：PowerShell。

1. **TypeScript 类型检查**：
   - `.\scripts\windows-pnpm.ps1 run typecheck` → **退出码 0**（0 error）。
2. **前端自动化单元测试（Vitest）**：
   - `.\scripts\windows-pnpm.ps1 test` → **46 个测试文件、457 条测试全部通过**（含新增 `appearance.test.ts` 10 条、`candidateFilter.test.ts` 4 条、`gkdCapabilities.test.ts` 4 条；覆盖经典赛博锁定深色不改写原浅色偏好、严格 `this === bridge` 接收者约束、原生 `uiMode` 推送与动态壁纸色回落）。
3. **Android 原生单测（JUnit 4）**：
   - `.\scripts\windows-pnpm.ps1 run test:android` → **BUILD SUCCESSFUL**（`ThemeBridgeHelperTest` 7/7 + `FeedbackDiagnosticsTest` 5/5 全部通过）。
4. **Android APK 完整打包（v0.2.7）**：
   - `.\scripts\windows-pnpm.ps1 run package:full` → **BUILD SUCCESSFUL**（`versionName = 0.2.7`, `versionCode = 207`）。
5. **真实构建产物多尺寸手机视口（412×915 @2x 与 OnePlus PKG110 实机 361×794 @3.5x）Playwright 实景验收与真机反馈修复**：
   - 覆盖 5 套视觉预设 × 浅/深模式、标准/大号两档字号共 36 项自动布局与裁切断言全部通过（0 横向溢出、0 列表塌陷截断、0 赛博切角泄漏）；
   - 真机实测并修复了两处窄屏布局问题：底栏内嵌测试页 `.inline-test-list.manager` 塌陷至 20px 截断，以及长 `activityId` 撑破单列 Grid 导致候选抽屉及退出后视口变宽可横滑；
   - 按真机手感将主题切换入口统一收拢至设置页，并去除主题抽屉、设置外观行、首页快照列表及候选抽屉中的多余小字说明。
6. **边界隔离核对**：
   - 未触碰 `site/`（保留原有未提交官网改动）与 `admin/`；未改动选点算法、启发式策略、AI Prompt 合约；未重复实现留给社区 PR 的 `/api/deleteSnapshot` 快照删除、本地打码导出或文本中间变量选择器。

---

## 三、待真机验收清单（安装上述 APK 后核对）

以下项目依赖真实 Android 系统环境，本机离线构建无法替代真机验证：

- [ ] **Android 12+ 动态壁纸色实机联动**：切换到「Material You 动态色」预设，更换手机壁纸后切回应用，核对 `onResume` 是否实时刷新主色与柔和表面色。
- [ ] **全面屏挖孔屏单源 Insets**：核对状态栏下方无双重空白带、顶栏不被挖孔屏遮挡，且状态栏与系统底部导航栏底色/图标明暗随 5 套预设和浅/深模式准确同步。
- [ ] **运行期系统暗色切换不丢进度**：打开工作区选点后，下拉系统控制中心切换深色/浅色，核对界面即时切换且不重建 Activity、不丢失已选快照/候选/AI 会话。
- [ ] **冷启动防闪屏与物理返回键**：浅色模式下杀掉进程冷启动无明显黑屏闪烁；打开外观抽屉、候选抽屉、能力速查、反馈弹窗时按系统返回键逐层关闭弹层而非直接退出应用。
- [ ] **低版本 WebView 机型（如有 Android 10–11）**：核对页面正常渲染、快照多选高亮与弹窗遮罩正常。

---

## 四、发版更新日志致谢清单

- **致谢 GitHub Issue #14 贡献者 [`@1414230610`](https://github.com/jjjj31/gkd-rule-studio/issues/14)**：提前在国产 ROM 真机上验证并分享了 Android WebView `prefers-color-scheme` 不跟随系统的实际问题，启发本次改版采用原生 `Configuration.UI_MODE_NIGHT` 检测 + `uiMode` 运行期推送与 `SharedPreferences` 防闪屏方案，同时参考了其分组设置页、全部候选筛选抽屉与 GKD 支持能力速查思路；并为其后续独立 PR 预留了快照多选浮层扩展插槽与显式 `SharedPreferences` 主题键值接口。
