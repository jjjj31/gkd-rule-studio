---
title: WebView 与 Compose 的共存迁移策略
labels:
  - wayfinder:decision
status: active
parent: GKD Rule Studio 原生架构重构路线图
updated: 2026-12-20
---

# WebView 与 Compose 的共存迁移策略

本文档基于 [现有功能保留矩阵](feature-preservation-matrix.md) 与 [Compose 工作台页面与状态边界](compose-workbench-state-boundary.md)，结合对现有 [MainActivity.java](../../android/app/src/main/java/com/gkdrulebuilder/android/MainActivity.java) 和 [ADR-0006](../adr/0006-webview-bootstrap-and-feature-boundaries.md) 的代码实测，确定 Android 原生 Compose 界面与现有 WebView 壳在迁移期如何安全共存、按波次切流、保留回退与黑屏防护，以及最终移除 WebView 的验收门槛。

---

## 一、共存形态：双 Activity 并行托管（不做页面内半截嵌套）

### 为什么不推荐在 Compose Tab 内嵌 `AndroidView(WebView)`
- 把 WebView 硬塞进 Compose 页面内部，极易引发输入法/WindowInsets 重复消费、手势焦点抢占、硬件返回键双层劫持，以及切 Tab 重建 WebView 丢状态等问题。

### 选定方案：双 Activity 并行 + 共享本地配置 + 轻量路由
- **现有 WebView 壳（`MainActivity`）原样保留**：继续承载完整的 WebView 前端、`GkdAndroidBridge` 与全部防黑屏护栏。
- **新原生主壳（`NativeStudioActivity`）**：继承 `ComponentActivity`，承载 Compose 主导航、工作区、`AppController` 与原生设备/规则能力。
- **共享启动路由开关**：通过 `SharedPreferences` 键 `gkd_ui_runtime_engine`（`"compose"` | `"webview"`）控制默认入口，并支持按参数跳转指定页面（例如从 Compose 跳入 WebView 兼容页时传 `initialTab` / `returnToNative=true`）。

---

## 二、按波次切流与回退策略（Wave 0 – Wave 4）

| 迁移阶段 | 默认启动入口 | 未迁移功能如何访问 | 用户回退方式 |
| --- | --- | --- | --- |
| **Wave 0 – Wave 1**（底座与第一条原生链路验证期） | **WebView（`MainActivity`）为主** | 全功能仍在 WebView 正常可用 | 设置页提供「体验原生工作台（实验）」按钮进入 Compose，点返回即回 WebView，零风险 |
| **Wave 2 完成后**（首页 + 点击/滑动 + 多步流程 + 真机测试全原生化） | **切换为 Compose（`NativeStudioActivity`）默认启动**，彻底避开旧 WebView 首屏黑屏 | 尚未原生化的 Wave 3/4 入口（如内置 AI、订阅规则库、反馈/更新）点击时平滑拉起 `MainActivity` 对应 Tab（带「返回原生界面」顶栏），不让任何功能失效 | 设置页保留「切回经典 WebView 模式」应急开关；另设**启动崩溃熔断器**（Compose 30 秒内连续启动崩溃 2 次自动切回 WebView 并记录诊断日志） |
| **Wave 3 – Wave 4 完成后**（AI、规则库、设置、反馈、自更新全部原生化） | **Compose 为唯一日常入口** | 所有 41 项活跃功能均已原生运行，不再自动跳 WebView | 过渡版本（至少 1 个正式版本）内仍在设置页保留隐藏/高级回退开关，确认线上稳定后再进退场阶段 |

---

## 三、共存期数据同步规则（防双壳互相覆盖）

1. **已原生镜像的 12 项键（天然互通，即时生效）**：
   - `gkd-rule-studio-ai-profiles`、`gkd-rule-studio-ai-config`、`gkd-rule-builder-device-url`、`gkd-rule-studio-snapshot-names`、`gkd-rule-studio-custom-scenarios`、`gkd-rule-studio-inline-testing` 及 6 项外观键均存于 `gkd_ui_prefs`。
   - **同步铁律**：Compose 每次 `onResume` 从 WebView 返回时，主动重载镜像键刷新 `AppController`；Compose 跳往 WebView 兼容页前确保当前内存变更已落盘至 `SharedPreferences`。
2. **仅存浏览器存储的 4 项数据（按波次做一次性导迁）**：
   - 订阅规则库（`subscriptionLibrary`）、单快照选点记忆（`gkd-rule-studio-snapshot-memory`）、公告已读缓存、意见反馈 IndexedDB 草稿。
   - 在对应波次上线前，在 WebView 侧加一次性静默导出钩子（写入原生 `SharedPreferences` / 应用私有目录并打上 `migrated_v1` 标记），确保用户从旧版覆盖安装后 0 数据丢失。

---

## 四、黑屏与稳定性防护如何延续

| 防护层 | 迁移期（Wave 0 – Wave 3） | WebView 退场后（纯 Compose） |
| --- | --- | --- |
| `index.html` 8 秒启动看门狗 + `data-gkd-mounted="1"` | **完整保留**（保护所有仍走 WebView 的页面与回退入口） | 随 Android 内嵌 WebView 一并退场；网页版继续保留 `AppErrorBoundary` |
| Chromium 74 兼容构建护栏（`check:compat` + `WebViewCompatHelper`） | **完整保留** | Android APK 不再依赖 WebView 内核版本；网页版构建按需继续保留兼容护栏 |
| `MainActivity.onRenderProcessGone` 自动重建一次 | **完整保留** | 不再存在 WebView 渲染进程；由原生全局异常捕获与冷启动兜底页承接 |
| `FeedbackDiagnostics` 原生诊断采集 | **双壳共用**（`MainActivity` 与 `NativeStudioActivity` 均安装） | **永久保留**并扩展 Compose 路由与异常上下文采集 |
| 冷启动配色防闪白/闪黑（`ThemeBridgeHelper`） | **双壳共用**同一冷启动外观解析 | **永久保留**（由 `GkdStudioTheme` 与 `EdgeToEdge` 原生承接） |

---

## 五、移除 Android WebView 的 6 条硬门槛

**只有同时满足以下全部 6 条验收条件**，才允许把 WebView 壳与 `android/app/src/main/assets/` 从 Android APK 中移除：

1. **功能全量达标**：[功能保留矩阵](feature-preservation-matrix.md) 中 Wave 0 – Wave 4 全部 **41 项活跃能力** 在 Compose 端逐项验收通过（含 5 套视觉预设与 Android 12+ 动态壁纸色）。
2. **跨端逻辑 100% 对齐**：`contracts/fixtures/` 下全部跨端黄金样例在 Web `vitest` 与 Android `JUnit` 同时通过。
3. **覆盖升级无损验证**：用当前 WebView 正式版 APK 造齐真实配置与记录，直接覆盖安装纯 Compose APK 后，AI 多配置、设备地址、快照备注、自定义场景、内联测试、订阅源与外观偏好全部完整继承。
4. **多机型真机验证通过**：覆盖低版本 Android（如 Android 6–9）、Android 12+ 动态壁纸色、挖孔屏/三键与手势导航栏、深浅模式与大号字号，无截断、闪退或触摸延迟。
5. **过渡版本稳定观察**：至少经历 1 个默认启用 Compose 的正式版本，未出现必须依赖「切回经典 WebView 模式」才能绕过的阻断问题。
6. **网页版本独立常青**：移除的仅是 Android APK 内的 WebView 容器与内嵌静态资源；仓库根目录 `src/` 网页版本、`pnpm run build`、全套 TypeScript 单元测试与跨端契约测试**继续保留与维护**。
