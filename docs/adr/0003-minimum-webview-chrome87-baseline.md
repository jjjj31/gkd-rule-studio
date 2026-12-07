---
status: accepted
---

# 声明 Android WebView 最低支持基线为 Chromium 87 并对齐构建与静态护栏

`android/app/build.gradle` 声明 `minSdk 23`（Android 6.0），但项目此前从未显式声明最低支持的 Android System WebView（Chromium）版本，且 `vite.config.ts` 未配置 `build.target` / `build.cssTarget`，导致 Vite 8 默认按 `chrome111 / safari16.4` 输出产物。实际打包产物中包含 `?.`、`??=`、`.at(`（Chrome 92+）与 `Object.hasOwn`（Chrome 93+），CSS 中存在未加 `@supports` 或回退声明的 `overflow-x: clip`（Chrome 90+），在未升级 WebView 的老旧设备或冻结系统组件的国产 ROM 上会触发语法/运行期异常并表现为白屏/黑屏。我们决定将最低支持基线明确锚定为 **Chromium 87**，并使构建降级、源码与产物静态护栏、启动期版本检测及多尺寸布局回归全部对齐该基线。

## Considered Options

- **继续使用 Vite 默认目标（`chrome111`）**：与 `minSdk 23` 及部分 Android 6–11 机型可升级的 WebView 上限（如 Android 6 最高 106）严重脱节，且低版本加载失败时无任何诊断或升级指引。
- **降级到 ES5 / Chrome 50**：需引入重型 polyfill 与 `@vitejs/plugin-legacy`，大幅增加离线 APK 体积，且放弃 `CSS Grid`、`flex gap`（84）、`min()/clamp()`（79）、`inset`（87）等已广泛使用的现代布局能力。
- **锚定 Chromium 87（采用）**：覆盖全部可升级的 Android 7+ 及已升级的 Android 6 设备；原生支持 `flex gap`（84）、`min()/max()/clamp()`（79）、`inset`（87）、可选链 `?.`（80）、空值合并 `??`（80）、逻辑赋值 `??=/||=/&&=`（85）与 `String.prototype.replaceAll`（85）；同时也是 Playwright Android 的最低支持版本。

## Consequences

- **构建目标显式对齐**：`vite.config.ts` 固定 `build.target = ["chrome87"]` 与 `build.cssTarget = ["chrome87"]`，确保打包器按 Chromium 87 能力降级 JS 语法与可转换 CSS。
- **源码与产物双重静态护栏**：构建降级不能自动转换运行期 API（如 `.at()`、`Object.hasOwn`、`structuredClone`）或不可转换的 CSS 特性（如 `:has()`、`@container`、`color-mix()`、`dvh`、`overflow-x: clip`、`text-wrap`、`@starting-style`）。`scripts/check-ui-guardrails.mjs` 维护高于 Chromium 87 的 CSS 特性表与源码 API 表（高于 87 的 CSS 特性必须置于 `@supports` 块内或显式标注 `/* gkd-compat-allow: <id> */` 渐进增强白名单）；新增 `scripts/check-bundle-compat.mjs`（`pnpm run check:compat`）对构建产物做 AST 语法检查与运行期 API 扫描，覆盖第三方依赖。
- **低于基线不再静默黑屏**：`MainActivity` 在 `loadUrl()` 前检查 WebView Chromium 主版本，低于 87 时弹出原生升级/诊断对话框，并实现 `onRenderProcessGone` 渲染进程崩溃恢复；`index.html` 提供 ES5 启动看门狗与 `<script nomodule>` 纯 HTML 兜底页。
- **窄屏布局基线同步收紧**：`check:layout` 覆盖 `280 / 300 / 320 / 360 / 412 / 480 dp × 标准/大号字`，支持 `--only <group>` 单页聚焦与 `--dir` 产物隔离，并断言设置页等关键可见文本宽度 `> 0` 且不被截断成省略号。
- **可执行真机/模拟器验证入口**：新增 `scripts/check-webview-compat-device.py`（`pnpm run check:webview-device -- --preflight` 检查本机 `adb`/Android 模拟器/当前 WebView 版本；连接设备或 API 30 / WebView 87 模拟器后执行 `pnpm run check:webview-device -- --install`，自动采集 `dumpsys webviewupdate`、DevTools 挂载状态以及首页/设置页/主题外观实机截图）。

## 2026-12-06 修订：基线下调至 Chromium 74

Android 10（SDK 29）机型大量停留在出厂 **Chromium 74–83** 的系统 WebView（未升级或 ROM 冻结系统组件）。Chromium 87 基线仍会保留 `??`（Chrome 80+）与 `??=/||=/&&=`（Chrome 85+），使 Chromium 74–84 在解析主包首行即抛 `SyntaxError`，React 与 `RenderErrorBoundary` 都不执行，表现为 v0.2.6 漆黑、v0.2.7 空白。据此把 JS 语法、运行期 API 与启动拦截基线进一步下调到 **Chromium 74**：

- **构建目标**：`vite.config.ts` 的 `build.target` / `build.cssTarget` 改为 `["chrome74"]`；`src/build/inlineSelectorWasm.ts` 注入的延迟初始化代码不再使用 `??=`，改为 `if (!x) { x = ... }`。
- **静态与产物护栏**：`scripts/compat-rules.mjs` 的运行期 API 表补充 `String.prototype.replaceAll()`（85）与 `Promise.allSettled()`（76）；`scripts/check-bundle-compat.mjs` 新增解析期语法检查 `?.`（80）、`??`（80）、`??=/||=/&&=`（85）、数字分隔符 `1_000`（75），并保留原有 >87 语法检查（class static block、`#x in obj`、顶层 await、RegExp `d`/`v`、`using`、import attributes）。
- **启动拦截与诊断**：`WebViewCompatHelper.MIN_SUPPORTED_CHROMIUM_MAJOR`、`index.html` 的 `MIN_CHROME`、`scripts/check-webview-compat-device.py` 的 `MIN_CHROMIUM_MAJOR` 统一为 `74`；低于 74 才弹升级提示，74–83 直接放行。
- **取舍（渐进增强）**：`flex gap`（84）、`inset`（87）、`min()/max()/clamp()`（79）等 CSS 特性未逐条降级，在 Chromium 74–86 上仅单条声明失效、不会阻断启动；`scripts/check-ui-guardrails.mjs` 的 CSS 表继续只拦截 ≥88 且无法用 `@supports` 隔离的特性，避免全站布局被误报。代价是 74–83 设备可能出现少量间距/定位偏差，但不影响页面挂载与核心操作。
- **待验证**：`check:layout` 只在现代 Chromium 中渲染，Chromium 74–83 的真实布局与交互仍需 Android 10 真机/模拟器复验。
