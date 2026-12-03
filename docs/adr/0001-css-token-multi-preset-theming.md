---
status: accepted
---

# 采用零重型框架的语义化 CSS Design Token 多预设主题架构

GKD Rule Studio 的 Android 端需要同时承载 5 套差异较大的视觉预设（4 套支持浅/深/跟随系统的 Google 风格预设 + 1 套固定深色的经典赛博预设），且运行在全离线、支持 `minSdk 23` 旧版 Android WebView 的壳内。我们决定不引入 `@mui/material`、Emotion、Tailwind CSS v4 或 Framer Motion 等重型前端样式/组件框架，而是通过统一的语义化 CSS Design Token 层配合根节点 `data-preset` / `data-mode` 属性驱动全站（含 `src/styles.css` 与全部 7 个组件 CSS）换肤，并移除 `index.html` 的 `fonts.googleapis.com` 外链与未启用的 `src/ui-polish.css`。

## Considered Options

- **Tailwind CSS v4**：虽然能加快新界面编写，但默认输出依赖 `@layer`、`oklch()` 与 `color-mix()` 等现代 CSS 特性，在低版本 Android System WebView 存在兼容性风险（`v0.2.6` 刚修复过旧版 WebView 黑屏问题），且与现有 3700+ 行手写 CSS 并存会加重迁移包袱。
- **`@mui/material` + `@emotion/react`**（旧文档 `ui-demos/README.md` 曾提议）：会显著增大离线 APK 体积并带来运行时 CSS-in-JS 开销，同时 MUI 强绑定 Material DOM 结构，导致切回「经典赛博」或「Google Workspace / AI Studio」高密度工具风格时样式对抗严重。

## Consequences

- `src/styles.css` 与全部 7 个子模块 CSS 必须消费统一的语义 Token（表面色阶、描边、圆角、阴影、语义状态色与字体栈），禁止再散落硬编码的 `--cp-*` 或深色写死色值，防止跨页面设计语言割裂。
- 「Material You 动态壁纸色」在 Android 12+ 获取的系统色板可直接以 CSS 自定义属性注入根节点，5 套预设与浅/深模式切换均为纯变量热更新、零重新挂载开销。
- 工作区截图画布（`.screenshot-stage`）独立采用柔和暗灰舞台衬底与双层高对比节点描边，不受浅色页面背景影响。
- 字体栈全部改为 Android 原生 `Roboto` + 本机中文无衬线 + 等宽字体，离线环境不再因外链字体超时阻塞渲染。
