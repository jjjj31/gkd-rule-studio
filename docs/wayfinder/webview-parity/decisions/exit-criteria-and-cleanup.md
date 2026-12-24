---
title: 双壳安全收口与废弃原型的清理边界
labels:
  - wayfinder:grilling
status: closed
parent: 原生界面 1:1 还原 WebView 视觉系统路线图
---

## 问题

全部界面按 WebView 1:1 还原并通过同屏对照验收后，如何收口默认启动引擎以及此前在 `nativeui/prototype/` 中编写的 4 套被否决一次性实验原型？

## 结论

采用**双壳安全收口**：

1. 全部界面视觉对齐并同屏验收过关后，清理此前被否决的一次性实验原型代码（`android/app/src/main/java/com/gkdrulebuilder/android/nativeui/prototype/` 及 `NativeStudioActivity` / `UiRuntimeRouter` 中的预览原型挂钩），保持正式代码干净。
2. 全程守住 R8 精简包体积红线（当前 2.46 MB 基线）。
3. 默认启动引擎暂维持双壳可手动切换（过渡期默认经典 WebView，设置页可一键切换默认直启 Compose 原生并带 30 秒双崩溃熔断保护），待真机日常使用确认完全顺手后再单独决定转正默认。
