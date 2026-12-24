---
title: 确定次级弹窗与全屏浮层的统一还原规格
labels:
  - wayfinder:grilling
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
blocked_by:
  - 确定 Compose 语义设计令牌层与经典赛博特效的精确规格
---

## 问题

对照 WebView 基准截图与组件样式（`SheetSelectHost.css`、`AnnouncementModal.css`、`ScreenshotRedactDialog.css`、`UserFeedbackPanel.css`、`submodules-google.css` 等），拍板所有次级弹窗与全屏抽屉的统一还原规格：

1. 通用选择抽屉（`SheetSelect`）与全部全屏/底部抽屉的圆角、顶栏关闭区、安全区留白、背景遮罩与 5 套预设自适应样式。
2. 高复杂度业务浮层的排版与交互对照：内置 AI 模型配置弹窗（多配置切换、表单必填校验旁注、思考档位、模型搜索拉取、连通状态胶囊）、截图打码弹窗、意见反馈（预览确认 + 回执）、应用内自更新（进度条 + SHA-256 校验态）、软件公告、脱敏调试日志、GKD 支持能力速查与支持作者弹窗。
3. 明确所有表单类浮层的字段错误旁注、焦点跳转首个错误项与系统返回键关闭的一致性基线。

## 结论

已定稿 `GkdModalDialogShell` / `GkdBottomSheetShell` / `GkdFilledTextField` 统一弹窗与浮层还原规格，见 [webview-parity-spec.md](../webview-parity-spec.md)。
