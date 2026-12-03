---
status: accepted
---

# Android 原生暗色检测、多预设系统栏桥接与单源 Insets 约定

部分国产 Android ROM 机型上的 WebView 中，CSS `@media (prefers-color-scheme: dark)` 不会可靠跟随系统深色模式（感谢 Issue #14 贡献者 `1414230610` 提前踩坑验证）；同时多套 Google 视觉预设拥有各自的表面底色与浅/深状态栏图标对比需求，且 `MainActivity.java` 已在原生 `rootContainer` 消费系统栏与挖孔屏 insets。我们决定将系统暗色检测、运行期变更推送、系统栏着色、动态壁纸取色与安全区 insets 统一收口到 Android 原生壳与扩展后的 `GkdAndroidBridge`。

## Considered Options

- **仅在前端用 `matchMedia("(prefers-color-scheme: dark)")` + CSS `env(safe-area-inset-*)`**：在部分国产 OEM WebView 下系统暗色跟随失效，且与 `MainActivity.rootContainer` 的原生 insets padding 叠加造成顶部双重留白。
- **原生桥只接收 `setSystemBarTheme(boolean dark)` 并硬编码两套 RGB**：无法匹配 5 套视觉预设各自的顶/底栏底色与 Android 12+ 动态壁纸色，且未在 `AndroidManifest.xml` 声明 `uiMode` 会导致系统切换深浅色时重建 Activity、丢失工作区已打开的快照与选点状态。

## Consequences

- **顶部/底部 Insets 单一来源**：系统栏、挖孔屏与输入法安全区继续只由 `MainActivity.rootContainer` 的 `OnApplyWindowInsetsListener` 消费，前端样式不得重复叠加顶部 `env(safe-area-inset-top)` 或大块空白顶边距。
- **多预设精确色值系统栏桥接**：`GkdAndroidBridge` 暴露 `isSystemDarkMode()`、`getDynamicColors()` 与 `setSystemBarAppearance(surfaceBgHex, navBarBgHex, lightStatusIcons, lightNavIcons)`；API 30+ 优先使用 `WindowInsetsController.setSystemBarsAppearance`，API 23–29 回退 `setSystemUiVisibility`。
- **运行期 `uiMode` 无损推送**：`AndroidManifest.xml` 的 `android:configChanges` 补充 `uiMode`，`MainActivity.onConfigurationChanged` 检测夜间模式或动态色板变化后主动向 WebView 推送事件，确保切换系统深浅色时不重建 Activity、不丢工作区进度。
- **冷启动防闪屏与配置镜像接缝**：`MainActivity.onCreate()` 在 `loadUrl()` 之前从轻量 `SharedPreferences` 主题键读取上次生效底色/模式并预设容器与导航栏底色；该存储层保持显式接口封装（不使用 `Storage.prototype` 补丁），便于后续与贡献者的配置镜像 PR 无缝对接。
