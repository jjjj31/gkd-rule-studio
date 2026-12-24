---
title: GKD Rule Studio 的独立 Compose 迁移边界
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
---

## 问题

确定原生重构的产品边界，避免把独立的 GKD Rule Studio 误解成 GKD 主应用的功能模块。

## 结论

GKD Rule Studio 继续作为独立软件。Android 采用 Jetpack Compose 作为主界面，网页版本继续保留。原生迁移必须覆盖并保留现有规则生成、AI、测试、流程、订阅、反馈、设置、导入导出和设备能力。

