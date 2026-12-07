# 代码评审规范（仅评审阶段读取）

> 机械性规则（禁 `color-mix()`、禁叠加 `env(safe-area-inset-top)`、禁逗号合写 `:has()`、禁外链字体、禁本机路径、`src/main.tsx` 全局样式先于 `App` 导入、`index.html` 内联脚本 ES5）由 `pnpm run check:ui` 与 `pnpm run check:compat` 确定性拦截，不在此重复。本文件只保留需要评审者结合上下文判断的红线。

## 1. Android 原生桥与返回键闭环

- 新增任何弹窗、底部抽屉或二级视图时，核对是否已接入 `AndroidLiteApp` 的返回键与 `popstate` 闭环（`hasOverlay` / `backHome()` / `MainActivity.onBackPressed()`），确保按系统返回手势逐层关闭弹层而非直接退出 App。
- 调用 `window.GkdAndroidBridge` 上的 `@JavascriptInterface` 方法时，必须保持 `bridge.method()` 接收者绑定，禁止解构或赋值给裸函数后调用。
- 涉及系统深浅色、动态壁纸色或系统栏配色时，核对 `onConfigurationChanged` 与 `onResume` 同步链，以及 `cyberpunk` 预设锁定深色时不得覆写用户持久化的 `colorMode`。

## 2. 移动端窄屏弹性与内嵌高度语义

- 复用原本跑在全屏固定定位容器（`position: fixed; inset: 0`）内的列表/表单组件到普通文档流（如底栏 Tab）时，核对子项是否存在 `flex: 1 1 0` + `overflow: hidden/auto` 导致在 `height: auto` 父容器中纵向塌陷截断。
- 单列 CSS Grid 容器与展示长无空格文本（`activityId`、包名、GKD selector、URL）的节点，核对 `grid-template-columns: minmax(0, 1fr)`、`min-width: 0` 与 `overflow-wrap: anywhere`，避免在 `320dp–360dp` 窄屏撑破移动端 `layout viewport`。
- 含文本输入的弹窗内浮动提示优先锚定顶部并在输入框聚焦时自动消隐非错误提示，避免软键盘弹起后遮挡表单；打开底部选择/搜索浮层前先使当前焦点元素 `blur()` 收起软键盘。

## 3. 多预设视觉隔离与文案克制

- 5 套视觉预设共享同一套 `--gkd-*` 语义 Token；Google 预设规则使用 `html:not([data-preset="cyberpunk"])` 隔离，禁止污染经典赛博预设，也禁止把赛博斜切角或暗色硬编码漏进浅色预设。
- 按钮内嵌套 `<span>` 或图标时，核对父级容器旧选择器（如 `.android-workspace-meta span`）不会覆盖主色按钮文字对比度。
- 界面默认克制精简：非校验报错、非真实状态数据的长句操作说明尽量不写，不把次级设置入口重复铺到多个顶栏。

## 4. 变更与发版边界

- 改动 Android 端代码时核对 `git status`，禁止顺带修改或提交无关目录（如未提交的 `site/` 官网改动或本地 `.scratch/`）。
- 扩展 `server/feedback` 嵌套字段或契约时，核对写路径白名单与严格类型校验、读路径反序列化（`_context_from_db` 不得对嵌套对象做 `str()` 强转）、旧客户端缺省兼容，以及「先部署并验证后端、再发新版 APK」的上线顺序。
- 发版改动必须保持 `package.json` 版本号、`android/app/build.gradle` 自动派生的 `versionCode`、`announcement.json` 与线上 `update.json` 一致。
