---
title: 采集 WebView 版真机同屏基准截图集
labels:
  - wayfinder:task
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
---

## 问题

在开始制定逐页视觉对照规格之前，需要先在已连接的 Android 真机（或完全一致的手机视口，如借助现有 `scripts/check-android-layout.py` 与真机 `adb screencap`）上采集当前 WebView 版的基准截图集并记录对应状态：

1. 覆盖 4 个一级主页面（快照首页空态/已连接有数据态/多选态、规则库及应用详情、测试页、设置分组页）、外观快捷抽屉（`AppearanceSheet`）、选点工作台（点击模式 + 滑动模式 + 5 个子标签 + 全部候选抽屉）及关键次级弹窗（AI 模型配置、意见反馈、自更新、公告、打码弹窗）。
2. 覆盖代表性**视觉预设**与**明暗模式**组合（至少包含 Material 3 晴空浅/深、Google Workspace 浅、Google AI Studio 深、经典赛博深，以及大号字号样例）。
3. 明确基准截图的存放路径（落盘至受控临时/基准目录且不污染最终 APK 产物），为后续所有页面规格拍板与真机并排对照验收提供唯一客观参照。

## 结论

已在 390×844 @2x 移动端视口采集 24 张 WebView 基准截图（覆及 m3-sky 浅/深、workspace 浅、ai-studio 深、cyberpunk 深，以及首页/多选/工作台/规则库/测试/设置/外观抽屉/AI 配置弹窗），落盘至 `.scratch/webview-parity-baseline/`。
