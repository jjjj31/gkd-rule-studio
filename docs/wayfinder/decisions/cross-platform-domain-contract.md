---
title: 跨端规则逻辑的契约复用策略
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
---

## 问题

确定网页 TypeScript 逻辑与 Android Kotlin 逻辑如何保持一致，避免原生迁移产生两套互相漂移的规则生成行为。

## 结论

网页端和 Android 端共享领域模型、JSON 输入输出契约和跨端回归样例。网页端继续使用 TypeScript，Android 逐步用 Kotlin 移植纯规则逻辑。跨端样例作为行为标准，移植过程以结果一致为验收条件。

