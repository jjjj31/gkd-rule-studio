---
title: Android 设备服务的默认连接边界
labels:
  - wayfinder:grilling
status: closed
parent: GKD Rule Studio 原生架构重构路线图
---

## 问题

确定独立 Android 版如何连接 GKD 设备服务，兼顾和同一台手机上的 GKD 通信以及局域网设备连接。

## 结论

Android 原生版默认连接本机 `127.0.0.1:8888`，同时允许用户改成局域网地址。第一阶段优先保证设备服务调用和错误恢复稳定，不把自动发现作为前置条件。

