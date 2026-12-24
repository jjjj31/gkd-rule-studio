---
title: 原生界面还原 WebView 视觉的覆盖边界
labels:
  - wayfinder:grilling
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
---

## 问题

确定将 Android Compose 原生界面还原为 WebView 视觉系统的覆盖范围：是仅还原高频页面或单一预设，还是完整覆盖全部视觉体系。

## 结论

完整对齐 WebView 全部视觉系统：

1. 全量搬迁 [tokens.css](../../../../src/styles/tokens.css) 中的 **5 套视觉预设**（Material 3 晴空 / Google Workspace / Google AI Studio / Material You 动态壁纸色 / 经典赛博）× 浅/深**明暗模式** × 两档字号的完整语义令牌，所有预设一律保留为可切换项。
2. 补齐 WebView 实际使用的全部 **46 个 Lucide 线性矢量图标**。
3. 页面覆盖全部 **4 个一级页面**（快照首页 / 规则库及应用详情 / 测试 / 设置）、**全屏选点工作台**（画布 + 5 Tab）以及**全部弹窗与底部/全屏抽屉**。
