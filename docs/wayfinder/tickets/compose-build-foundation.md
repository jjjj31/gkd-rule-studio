---
title: 验证 Compose 原生工程基础
labels:
  - wayfinder:task
status: closed
parent: GKD Rule Studio 原生架构重构路线图
blocked_by: []
---

## 问题

在当前 Android 工程中建立最小 Compose 编译和测试基础，确认 Kotlin、Compose 编译插件、Material 依赖、主题、资源和现有 Java 桥接可以共存。只验证空白原生页面和测试运行，不迁移业务功能。

## 结论（已实测）

已在现有 Android 工程中打通最小 Kotlin + Jetpack Compose 编译与单测基础，现有 `MainActivity` 默认入口与全部 Java 桥接单测零回归。

### 实测通过的版本组合
- Gradle `8.10.2` / AGP `8.7.3` / `compileSdk 35` / `minSdk 23` / JVM Target `17`
- Kotlin `2.0.21`（`org.jetbrains.kotlin.android` + `org.jetbrains.kotlin.plugin.compose`）
- Compose BOM `androidx.compose:compose-bom:2025.02.00` + Material 3 + `androidx.activity:activity-compose:1.10.1`
- `android.useAndroidX=true`、`kotlin.code.style=official`

### 新增共存验证文件（不含业务逻辑）
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/GkdStudioTheme.kt` — 直接调用现有 Java `ThemeBridgeHelper.resolveColdStartAppearance` 解析 5 套视觉预设与明暗模式，并在 Android 12+ 编译接入 `dynamicLightColorScheme`/`dynamicDarkColorScheme`。
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/ComposeFoundationScreen.kt` — 极简空白占位页，验证 Material 3 组件与 `@string/app_name` / `@string/compose_foundation_subtitle` 资源读取。
- `android/app/src/main/java/com/gkdrulebuilder/android/nativeui/ComposeFoundationActivity.kt` — 继承 `ComponentActivity`，在 `AndroidManifest.xml` 中以 `android:exported="false"` 声明，不替代默认 `MainActivity`。
- `android/app/src/test/java/com/gkdrulebuilder/android/nativeui/ComposeFoundationSmokeTest.kt` — Kotlin JUnit 4 单元测试，验证 Kotlin ↔ Java 桥接互通与主题色彩令牌映射。

### 实测验收结果
- `.\scripts\windows-pnpm.ps1 run package:full`：构建通过（`testDebugUnitTest` + `assembleDebug`）。
- 单元测试总计 **30 / 30 通过**（现有 4 组 Java 测试 27 条 + 新增 Kotlin 测试 3 条，0 失败）。
- `.\scripts\windows-pnpm.ps1 run check:compat`：Chromium 74 兼容性检查 0 违规。
- 体积记录：未混淆 `app-debug.apk` 由约 `1.49 MiB`（`1,560,751 B`）增至约 `9.97 MiB`（`10,450,234 B`，含 `debugImplementation` 的 `ui-tooling` 与未裁剪 Compose/Kotlin 库；后续发版构建需配合 R8 裁剪评估正式包体积）。
- 已解除下游票据 [确定 Compose 工作台的页面与状态边界](compose-workbench-state-boundary.md) 的前置阻塞。


