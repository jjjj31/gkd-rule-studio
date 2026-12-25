# GKD 官方与社区点击偏移（`position`）规范及实战最佳实践调研

- **核实日期**：2026-12-20
- **关联 Ticket**：[01-gkd-position-spec-and-community-practices.md](../tickets/click-position-support/01-gkd-position-spec-and-community-practices.md)
- **前序基础调研（不重复赘述）**：[gkd-swipe-spec-and-community-2026-12-15.md](gkd-swipe-spec-and-community-2026-12-15.md)（已核实 `GkdPosition` 6 键语义、同轴优先级 `left > right > x` 与 `top > bottom > y`、`v1.13+` `li.songe.expression` 9 变量白名单、禁止运算符/函数清单及 `JsonNull` 陷阱；本文聚焦**点击语境下 `position` 的增量源码契约与社区实战**）
- **一手核实对象**：
  - GKD 官方仓库 [`gkd-kit/gkd`](https://github.com/gkd-kit/gkd) 最新稳定版 `v1.13.2`（`main` HEAD `301e7e0a`，2026-11-13）源码与单测
  - GKD 官方类型文档 [`gkd-kit/docs`](https://github.com/gkd-kit/docs)（`gkd-api/src/index.ts`）与官方网页审查工具 [`gkd-kit/inspect`](https://github.com/gkd-kit/inspect)（`rule_composer.ts`、`snapshot.ts`）
  - 两大头部开源社区订阅全量规则统计：[`AIsouler/GKD_subscription`](https://github.com/AIsouler/GKD_subscription)（12.3k stars，`dist/AIsouler_gkd.json5`，3,217 条规则）与 [`Lin-arm/GKD_subscription`](https://github.com/Lin-arm/GKD_subscription)（8.4k stars，`dist/gkd.json5`，4,090 条规则）
  - 补充社区订阅与 Issue：[`Lin-arm/gkd-Rules`](https://github.com/Lin-arm/gkd-Rules)、[`AIsouler/gkd-subscription`](https://github.com/AIsouler/gkd-subscription)、[`yandongxu0821/gkd_subscription_rules`](https://github.com/yandongxu0821/gkd_subscription_rules)、[`664873568/gkd-subscription`](https://github.com/664873568/gkd-subscription)、[`JesseSenior/gkd-subscription`](https://github.com/JesseSenior/gkd-subscription)、`Lin-arm/GKD_subscription` `#430` / `#348`、`AIsouler/GKD_subscription` `#1538`、`jjjj31/gkd-rule-studio` `#17`（含原图）

> **证据分级说明**：下文每条关键结论均标注 **[已证实]**（来自 GKD `v1.13.2` 一手源码/单测或公开社区一手规则全量统计）、**[推演]**（基于 Android 布局几何与源码行为推导的工程建议）或 **[待验证]**（依赖多机型真机实测确认）。

---

## 一、`position` 与 `action` 的精确联动契约（GKD `v1.13.2` 源码）

### 1.1 省略 `action` 时的默认行为与显式 `clickCenter` 的差异 **[已证实]**

在自动规则匹配引擎 [`AndroidMatchHost.kt` L271-L291](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/AndroidMatchHost.kt) 中，动作解析优先级如下：

```kotlin
ActionPerformer.getAction(
    rule.parameters.action
        ?: rule.parameters.position?.let { ActionPerformer.ClickCenter.action }
        ?: rule.parameters.swipeArg?.let { ActionPerformer.Swipe.action },
)
```

1. **省略 `action` 且配置了 `position`**：自动匹配引擎默认解析为 `ActionPerformer.ClickCenter`（即 `"clickCenter"`），不会走普通无障碍节点点击 `clickNode`。
2. **显式写 `action: "clickCenter"` vs 省略 `action`**：
   - 在**自动规则匹配**（本地订阅 / 内存订阅）且规则仅含 `position`（不含 `swipeArg`）时，两者运行时**完全等价**。
   - 但在以下 **3 个边界场景**下存在实质差异：
     - **`POST /api/execSelector` 单步远程试运行**（[`ManualAction.kt` L64](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ManualAction.kt)）：写死为 `ActionPerformer.getAction(gkdAction.action ?: ActionPerformer.None.action)`，**省略 `action` 会默认走 `none` 什么都不点**！远程试跑带 `position` 的规则必须显式传 `action: "clickCenter"`（或 `"longClickCenter"`）。
     - **规则同时写了 `position` 与 `swipeArg` 且省略 `action`**：因 `?:` 短路，会优先执行 `clickCenter` 并忽略 `swipeArg`。
     - **显式写成 `action: "click"`（高频误区！）**：虽然无 `position` 时省略 `action` 等价于 `"click"`，但**有 `position` 时写 `action: "click"` 绝不等价于省略 `action`**！`ActionPerformer.Click`（[`ActionPerformer.kt` L246-L272](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt)）会先判断 `if (node.isClickable)`，若目标节点（如弹窗大容器 `ViewGroup`）本身可点击且 `ACTION_CLICK` 返回 `true`，会**直接执行节点点击并静默忽略 `position`**！

> **工具输出建议 [推演]**：与 `gkd-kit/inspect` 的 [`rule_composer.ts` L46-L54](https://github.com/gkd-kit/inspect/blob/main/gkd-inspect/src/features/snapshot-inspector/rule_composer.ts) 一致，GKD Rule Studio 生成带 `position` 的规则时，建议**显式输出 `action: "clickCenter"`（或 `"longClickCenter"`）**，并在用户选定偏移点击后自动将原有的 `click`/`clickNode` 切换为 `clickCenter`（`longClick`/`longClickNode` 切换为 `longClickCenter`），彻底规避 `action: "click"` 截胡与 `/api/execSelector` 默认 `none` 两个坑。

---

### 1.2 全量 `action` 携带 `position` 时的编译期与运行期行为矩阵 **[已证实]**

- **编译期统一规则**（[`RuleGroupCompilation.kt` L149-L157](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RuleGroupCompilation.kt)）：
  无论 `rule.action` 取何值，只要 `rule.position != null`，`RuleGroupCompilation.compile` 都会**无条件编译校验 `rule.position`**，且**不校验 `action` 与 `position` 是否语义匹配**。
  - 若 `position` 语法合法：即使 `action` 为 `clickNode` / `back` / `none` / `swipe`，编译期也**不会报错**。
  - 若 `position` 语法非法（缺轴、未知变量、禁止函数、`null` 键等）：即使 `action` 为 `clickNode` / `back` / `none` / `swipe`（运行期根本不会读取 `position`），**整个规则组仍会编译失败不可匹配**，且 `/api/appendRules` 直接报 `RuleInvalidPosition` 拒收。
- **运行期行为对照**（[`ActionPerformer.kt` L136-L581](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt)）：

| `rule.action` | 编译期（若带 `position`） | 运行期对 `position` 的行为 | 底层注入细节与注意点 |
|---|---|---|---|
| **省略**（且无 `swipeArg`） | 校验 `position` 合法性 | **生效**（自动匹配按 `clickCenter` 执行；`/api/execSelector` 走 `none`！） | 特权 `privilege.tap(x, y, tapTimeout)` 优先，失败/未连接则回退无障碍 `GestureDescription` 单点点击 |
| `"clickCenter"` | 校验 `position` 合法性 | **生效** | 同上，推荐作为点击偏移的显式默认动作 |
| `"longClickCenter"` | 校验 `position` 合法性 | **生效** | 时长固定 `LONG_DURATION = 500L` ms（[`ActionPerformer.kt` L319](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt)，注：`gkd-api/src/index.ts` L495 文档过时写着 400ms）；特权 `tap(x, y, 500)` 优先，回退无障碍原地 `awaitSwipe(x, y, x, y, 500)` |
| `"click"` | 校验 `position` 合法性 | **条件生效（危险！）** | 若 `node.isClickable == true` 且 `ACTION_CLICK` 返回 `true`，**静默忽略 `position`**；仅在不可点击或 `ACTION_CLICK` 失败时回退 `clickCenter` 才使用 `position` |
| `"longClick"` | 校验 `position` 合法性 | **条件生效（危险！）** | 若 `node.isLongClickable == true` 且 `ACTION_LONG_CLICK` 返回 `true`，**静默忽略 `position`**；否则回退 `longClickCenter` |
| `"clickNode"` | 校验 `position` 合法性 | **完全静默忽略** | 直接调用 `node.performAction(ACTION_CLICK)`，不计算 `position` |
| `"longClickNode"` | 校验 `position` 合法性 | **完全静默忽略** | 直接调用 `node.performAction(ACTION_LONG_CLICK)`（成功后 `delay(500ms)`），不计算 `position` |
| `"back"` | 校验 `position` 合法性 | **完全静默忽略** | 执行系统返回 `performActionBack()` |
| `"none"` | 校验 `position` 合法性 | **完全静默忽略** | 仅标记匹配成功（`result = true`），不弹 Toast |
| `"swipe"` | 校验 `position` 合法性 | **完全静默忽略** | 仅读取 `swipeArg.start` / `swipeArg.end` |
| **未知拼写**（如 `"clickcenter"`） | 校验 `position` 合法性 | **回退为 `"click"`（危险！）** | `ActionPerformer.getAction` 找不到时默认返回 `Click`（非 `ClickCenter`），节点可点击时 `position` 会静默失效 |

---

### 1.3 规则组级 `position` 不存在继承机制 **[已证实]**

核对 [`RawSubscription.kt` L208-L283](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscription.kt)、[`RawSubscriptionParser.kt` L329-L362 & L430-L469](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscriptionParser.kt)、[`RuleExecutionParameters.kt` L84-L88](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/rule/RuleExecutionParameters.kt) 与 [`gkd-api/src/index.ts` L234-L607](https://github.com/gkd-kit/docs/blob/main/gkd-api/src/index.ts)：

1. **GKD 根本不支持规则组级（`RawAppGroup` / `RawGlobalGroup`）的 `position`、`action` 与 `swipeArg`**。
   - `position` 与 `swipeArg` 定义在 `LocationProps` 接口中，仅由 `RawRuleProps`（单条规则）实现，**不在 `RawCommonProps` 或 `RawGroupProps` 中**。
   - `RawSubscriptionParser.jsonToGroupRaw` 和 `jsonToGlobalGroup` 完全不读取组对象上的 `position` / `action` / `swipeArg` 键——若在规则组级填写，会被解析器**静默丢弃**（不报错、不校验、也不下传给任何子规则）。
   - `RuleExecutionParameters.resolve` 直接读取 `action = rule.action`、`position = rule.position`、`swipeArg = rule.swipeArg`，无组级回退逻辑。
2. 因此**不存在**“规则组级 `position` 继承”或“规则级清空组级 `position`”的语义；每条需要偏移点击的规则必须在自身规则对象内独立声明 `position`。

---

### 1.4 负数/节点外偏移 vs 屏幕越界与运行期求值异常的精确行为 **[已证实]**

1. **负数与超出目标节点矩形（节点外偏移）——完全合法、原生支持**：
   - `RulePositionCompilation.calculate`（[`RulePositionCompilation.kt` L165-L178](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RulePositionCompilation.kt)）按公式求值：
     - `left` → `bounds.left + value`；`right` → `bounds.right - value`
     - `top` → `bounds.top + value`；`bottom` → `bounds.bottom - value`
     - `x` / `y` → `value`
   - **全程不检查结果是否落在目标节点 `bounds` 矩形内部**。无论是给 `left`/`top`/`right`/`bottom` 写负值（如 `top: "height * -0.0569"`），还是写超过 `1.0 * width` 的倍乘（如 `left: "width * 1.0557"`），只要最终屏幕坐标 `(x, y)` 为有限浮点数且位于屏幕物理边界内，就会正常触发点击。
2. **超出屏幕物理边界（`COORDINATE_OUT_OF_BOUNDS`）**：
   - 判定条件由 `ScreenUtils.contains(x, y)` 决定，即闭区间 `0 <= x <= screenWidth && 0 <= y <= screenHeight`（[`ActionPerformer.kt` L603-L626](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt)）。
   - 若越界，直接返回 `ActionResult(action, result = false, position = x to y, coordinateError = PositionError("position", "COORDINATE_OUT_OF_BOUNDS"))`。
3. **运行期表达式异常（`DIVISION_BY_ZERO` / `NON_FINITE_COORDINATE`）**：
   - 编译期放行但运行时因节点 `width == 0` 除零或溢出成 `Infinity`/`NaN` 时，抛 `PositionCalculationException` 并被 `ActionPerformer.perform` 捕获，返回 `ActionResult(action, result = false, position = null, coordinateError = PositionError("position.<key>", code, source, startIndex, endIndex, detail, inputs))`（`inputs` 仅在诊断模式开启时捕获，见 [`PositionValidationTest.kt` L74-L134](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/PositionValidationTest.kt)）。
4. **失败后的副作用与日志行为**（[`CoordinateActionFailureTest.kt` L39-L51](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidHostTest/kotlin/li/gkd/app/subscription/CoordinateActionFailureTest.kt)、[`RuleQuery.kt` L129-L139](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/query/RuleQuery.kt)、[`AndroidMatchHost.kt` L1012-L1026](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/AndroidMatchHost.kt)）：
   - **绝不回退到节点中心点点击**，且不注入任何触摸事件、不向 `TrackService` 绘制红点。
   - 因为 `result.result == false`，`RuleQuery.kt` L139 **不调用 `completed(rule, target, result)`**：
     - 不调用 `rule.trigger()`（**不消耗 `actionMaximum`、不进入 `actionCd`、不激活下游 `preKeys`**）；
     - 不弹触发 Toast；
     - **不写入普通用户「触发记录」（`addActionLog`）**（即界面表现“当作未匹配”）；
     - 仅向诊断追踪器写入 `MatchStage.Action` 事件，`outcomeReason = "coordinate_calculation_failed"`（携带完整 `coordinateError`）。

---

### 1.5 HTTP 接口校验边界与错误码对照 **[已证实]**

GKD HTTP 服务（[`RpcPlugin.kt`](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/RpcPlugin.kt)、[`InspectionServer.kt`](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/InspectionServer.kt)、[`SubscriptionRoutes.kt`](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/SubscriptionRoutes.kt)、[`SubscriptionInputParser.kt`](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/SubscriptionInputParser.kt)）所有业务失败均返回 **HTTP 200** + Header `GKD-RPC-Status: error` + JSON `{ code, message, stackTrace, path }`：

| 接口端点 | 输入格式 | `position` 静态编译校验 | 典型报错 `code` 与 `path` | 特殊陷阱 |
|---|---|---|---|---|
| `POST /api/updateSubscription`（内存订阅 `subsId = -1`） | 严格 JSON（`json5 = false`） | **不阻断保存！** 仅做结构解析；非法表达式或 `null` 键会**返回 `ok` 入库**，随后该规则组被 `RuleGroupPolicy` 静默标记 `valid = false` 不可执行（[`SubscriptionRoutesTest.kt` L301-L331](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/network/inspection/SubscriptionRoutesTest.kt)） | 仅当 `position.<key>` 为对象/数组等非原始类型时抛 `INVALID_SUBSCRIPTION`（`path: "$.apps[i].groups[j].rules[k].position.<key>"`） | ① 若 `position` 本身是 `null` 或字符串（非 `JsonObject`），`getPosition` 直接 `return null` **静默丢弃**；② 若内部某键为 `null`，转成字符串 `"null"` 入库后整组静默报废！**因此客户端必须在调用前完成本地 `v1.13+` 表达式与非空校验**。 |
| `POST /api/appendRules` / `POST /api/replaceRuleGroup`（本地订阅 `subsId = -2`） | JSON5 | **导入期强制 `RuleGroupCompilation.compile` 拦截**，失败时整批原子回滚、不改动 `-2.json` | ① JSON5/类型错：`code: "INVALID_SUBSCRIPTION"`，`path: "$.rules[0]..."`；② 缺轴/语法错/未知变量/函数/`null` 键：`code: "RuleInvalidPosition"`，`path: "rules[0].position.<key>"`（缺轴为 `.x` 或 `.y`），`message` 含 `MISSING_VERTICAL_COORDINATE` / `UNKNOWN_FUNCTION` 等细节与字符偏移区间 | 同轴被遮盖的冗余键也会参与编译，任一非法即拒收；运行期错误（如 `100/width`）编译期放行。 |
| `POST /api/execSelector`（单步远程试运行） | 严格 JSON（`explicitNulls = true`, `isLenient = false`） | 运行时计算，失败返回 `ActionResult(result = false, coordinateError = ...)` | 缺字段直接抛 Ktor `INVALID_REQUEST`；坐标错返回 `ActionResult.coordinateError` | 必须① 显式传 `action: "clickCenter"`（否则默认 `none`）；② `position` 补齐 6 个键（未用键填 `null`）；③ 已用键必须为 JSON 字符串而非数字。 |

---

## 二、社区主流订阅的真实 `position` 最佳实践

### 2.1 两大头部订阅全量定量统计 **[已证实]**

对 `AIsouler/GKD_subscription`（`dist/AIsouler_gkd.json5`）与 `Lin-arm/GKD_subscription`（`dist/gkd.json5`）共 **4,663 个规则组、7,307 条规则** 进行全量脚本扫描，共检出 **115 条** `position` 规则（占比 **1.57%**——说明社区总体遵循“能选到控件就不走坐标偏移”的克制原则）：

| 统计维度 | `AIsouler/GKD_subscription`（44 / 3,217 = 1.37%） | `Lin-arm/GKD_subscription`（71 / 4,090 = 1.74%） | 合计（115 条）与关键解读 |
|---|---|---|---|
| **坐标键组合** | `left+top`: **43** (97.7%)；`left+bottom`: **1** (2.3%)；`right+top`: 0；`x+y`: 0 | `left+top`: **66** (93.0%)；`left+bottom`: **4** (5.6%)；`right+top`: **1** (1.4%)；`x+y`: 0 | `left+top` 占 **94.8%**（109/115），其次 `left+bottom`（4.3%）、`right+top`（0.9%）；同轴多键 0 条。 |
| **`action` 写法** | 省略: **44** (100%) | 省略: **70** (98.6%)；显式 `clickCenter`: **1** (1.4%) | 社区人工手写倾向省略 `action` 省字节；但自动化生成工具显式写 `clickCenter` 更安全。 |
| **水平轴引用变量** | `width`: **44** (100%) | `width`: **71** (100%) | **100%** 全部基于节点 `width` 比例，0 条写死绝对像素常量。 |
| **垂直轴引用变量** | **`width`: 36 (81.8%)**；`height`: 8 (18.2%) | **`width`: 52 (73.2%)**；`height`: 19 (26.8%) | **76.5%（88/115）的纵轴偏移量使用 `width * 比例` 而非 `height * 比例`！** |
| **锚点外偏移（负数或 >1 倍）** | **8** 条（含 4 条负系数） | **11** 条（含 6 条负系数） | 占 **16.5%**（19/115），用于识别稳定节点去点其外部关闭钮或相邻按钮。 |
| **全屏 `x/y` 与跨轴混搭** | 0 条 | 0 条 | 头部大订阅因兼容 `v1.12` 以下存量旧版 GKD 用户而极少用 `x/y`/`screenWidth`；但在面向新版的规则仓（如 `Lin-arm/gkd-Rules`）已出现。 |
| **`visibleToUser=true`** | 17 / 44 (38.6%) | 35 / 71 (49.3%) | 新规则（尤其 `Lin-arm` 近半年新增）几乎必带 `[visibleToUser=true]`，老规则有历史遗留。 |
| **常用护栏参数（含组继承）** | `fastQuery`: 33 (75%)；`resetMatch`: 25；`matchTime`: 24；`actionMaximum`: 23；`actionDelay`: 3；`matchRoot`: 1；`actionCd`: 0 | `fastQuery`: 59 (83%)；`actionMaximum`: 34；`resetMatch`: 26；`matchTime`: 25；`preKeys`: 12；`actionDelay`: 8；`matchRoot`: 6；`actionCd`: 2 | 护栏按场景强分化：开屏几乎全套配 `matchTime: 10000` + `actionMaximum: 1` + `resetMatch: "app"`；页内常驻弹窗/信息流慎用 `actionMaximum`。 |

---

### 2.2 四类典型写法深度解析（附真实社区案例）

#### 模式 A：容器内偏移 —— 为何社区高频写 `left+top` + `top: "width * k"`，以及何时该用四角锚定 / `height`？

1. **为什么 95% 都是 `left+top`？**[已证实]
   - 历史工具惯性：GKD 网页审查工具（[`gkd-kit/inspect` `rule_composer.ts` L103-L106](https://github.com/gkd-kit/inspect/blob/main/gkd-inspect/src/features/snapshot-inspector/rule_composer.ts)）与旧版放大镜默认以左上角原点计算并展示 `left`、`top` 比例，社区贡献者习惯直接换算填入（因而常见 4 位小数如 `0.9009`、`0.1352`）。
   - **但数学上，贴近右/下边缘的角标用 `right`/`bottom` 往往更稳** **[推演 + 社区案例证实]**：
     - 当目标按钮固定贴在容器右下角或底部居中（如弹窗底部 `×`、行末开关）而容器**自身宽高会随屏幕拉长或内容行数变化**时，用 `bottom` / `right` 锚定最近边，可以消除容器总高/总宽变化带来的误差累积。
     - 真实案例：
       - 番茄小说弹窗底部关闭钮（`AIsouler` / `Lin-arm` `com.dragon.read`）：`{ left: "width * 0.5", bottom: "width * 0.3182" }`、`{ left: "width * 0.5", bottom: "height * 0.0469" }`
       - 微信免密支付行末开关（`Lin-arm` `com.tencent.mm`）：`{ right: "width * 0.1", top: "height/2" }`（距右侧 10%、行高居中）
       - 云闪付/QQ 关闭按钮（`yandongxu0821/gkd_subscription_rules` `com.unionpay.ts` / `com.tencent.mobileqq.ts`）：`{ right: "width*0.2031", bottom: "height*0.2770" }`、`{ right: "width*0.1094", top: "height*0.2626" }`
       - 官方文档 `gkd-api/src/index.ts` L805 示例也明确推荐右上角关闭钮写 `{ right: "width*0.1352", top: "width*0.0852" }`。
     - **几何等价性提示**：对于全宽容器上的右上角点，`left: "width * 0.87"` 与 `right: "width * 0.13"` 在同一节点上数学完全等价（`left + 0.87w == right - 0.13w`）；**真正拉开差距的是“距哪条边更近 + 纵轴乘 `width` 还是 `height`”**，以及按钮距某条边为固定 dp 占比时的误差敏感度（按钮靠左用 `left`，靠右用 `right`，靠上用 `top`，靠下用 `bottom`）。

2. **核心秘诀：为什么 76.5% 的社区规则纵轴也写 `top: "width * k"`（或 `bottom: "width * k"`），而非 `height * k`？**[已证实 + 推演]
   - **当目标节点是「全屏容器 / 随屏幕纵横比拉伸的容器」（如开屏 `ad_view`、`android:id/content`、长弹窗容器）且要点的关闭按钮贴近顶部或底部边缘时 → 必须用 `width * k`！**
     - **原理**：手机屏幕长宽比跨度极大（16:9 → 19.5:9 → 20:9 → 21:9），同样 `1080px` 宽的手机，高度可从 `1920px` 变到 `2520px`（差 31%），但 Android UI 的 `dp` 缩放基准绝大多数按屏幕宽度（`smallestScreenWidthDp` ≈ 360~411dp）等比缩放。因此，右上角关闭钮距容器顶部的物理像素距离近似正比于 `width`（约 `0.06~0.16 * width`），几乎**不随容器总 `height` 变长而同比下移**！
     - 反例：若对全屏开屏容器写 `top: "height * 0.08"`，在 16:9（高 1920）落点 `y = 154px`，到了 21:9（高 2520）落点直接漂到 `y = 202px`（偏离近 50px，直接点空或误点广告素材！）。
     - 真实案例：`com.myzaker.ZAKER_Phone` `{ left: "width * 0.9009", top: "width * 0.075" }`、`com.qihoo.smart` `{ left: "width * 0.9402", top: "width * 0.0590" }`、`com.zlfcapp.batterymanager` `{ left: "width * 0.9245", top: "width * 0.0401" }`、`com.dragon.read` `{ left: "width * 0.5", bottom: "width * 0.3182" }`。
   - **什么时候用 `height * k` 更合适？**[已证实]
     1. **行内/按钮内垂直居中或按行高定位**（最常见，占 `height` 用例的绝大多数）：目标节点本身是一行文字、一个按钮或一个固定行高的横条，点击同一水平高度的左侧/右侧位置，写 `top: "height * 0.5"`（或 `top: "height/2"`）。
        - 真实案例：微信朋友圈广告 `{ left: "width * 0.9223", top: "height * 0.5" }`、小红书自动翻译 `{ left: "width * 0.9", top: "height * 0.5" }`、系统安装器点「取消」右侧的「安装」`{ left: "width * 1.5394", top: "height * 0.5" }`。
     2. **固定宽高比的弹窗主体卡片 / 图片容器内部偏移**（尤其是按钮位于卡片垂直中部偏下位置，如 `0.6 ~ 0.85 * height`）：当弹窗卡片自身是居中自适应内容高度的容器，关闭钮/确认钮在卡片高度的固定比例处（或贴在卡片上下外沿如 `top: "height * -0.0569"`）。
        - 真实案例：花小猪打车弹窗 `{ left: "width/2", top: "height*0.794" }`、OPPO 安装弹窗 `{ left: "width * 0.6078", top: "height * 0.7742" }`、快手极速版弹窗卡片外右上角 `{ left: "width * 1.0557", top: "height * -0.0569" }`。

#### 模式 B：锚点外偏移（负数与超界表达）**[已证实]**

当关闭按钮本身不在无障碍节点树里（自绘 Canvas / WebView / 透明遮罩），但附近存在稳定节点（卡片主体、文字标题、兄弟按钮）时，社区有两类成熟写法：

1. **短距离微超界（推荐，跨机型最稳）**：偏移量控制在锚点自身尺寸的 **0.05 ~ 0.6 倍** 以内。
   - **快手极速版弹窗卡片右上角外悬浮 `×`**（[`Lin-arm/GKD_subscription` `com.kuaishou.nebula.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.kuaishou.nebula.ts)）：
     ```json5
     {
       position: { left: 'width * 1.0557', top: 'height * -0.0569' },
       matches: '[height=0] < @ViewGroup[childCount=4] >3 [text="口令已复制"][visibleToUser=true]',
     }
     ```
     *注*：`left: "width * 1.0557"` 等价于 `right: "width * -0.0557"`，从卡片外沿只跨出 ~5.6%，即便换不同分辨率/宽高比手机，误差也只有几个像素！
   - **百度一刻相册顶部外沿关闭钮**（`664873568/gkd-subscription` `com.baidu.youavideo.ts`）：`{ left: "width * 0.86", top: "height * -0.05" }`。
   - **系统安装器借「取消」按钮点右侧相邻「安装」按钮**（`AIsouler` / `Lin-arm` `com.android.packageinstaller`）：`{ left: "width * 1.5394", top: "height * 0.5" }`（等宽并排双按钮，右侧按钮中心正好在左侧按钮宽度约 1.5 倍处）。
2. **大倍率远距离外推（高风险反模式，极易漂移！）**：
   - 如 `com.luna.music`（汽水音乐广告）以极小的 `[text="广告"]` 标签为锚点向右推 7.45 倍：`{ left: "width * 7.45", top: "height * 0.5" }`；`com.hexin.plat.android`（同花顺开屏）以小标题向上推 6.9 倍：`{ left: "width * 3.7", top: "width * -6.9281" }`（被迫拆分 `[width<150]` 和 `[width>=150]` 两条规则打补丁！）；`com.wish.ycj` 向左推 `-3.068` 倍。
   - **踩坑教训**：小锚点受系统字体大小（大号字体/老人模式）、DPI、文案长度微调影响极大，**乘以 3~7 倍后微小误差会被线性放大 3~7 倍**，极易点偏甚至误点广告！**原则：若锚点外推倍率 `|k| > 1.5`（尤其小文字节点），优先向上寻找更大且边界贴合的容器节点（如弹窗卡片本体），而非拿小文字暴力倍乘。**

> **表达风格提示**：负数外偏移在 GKD `v1.13+` 中写成 `top: "-height * 0.06"` 与 `top: "height * -0.06"` 语法均合法（`li.songe.expression` 支持单前缀 `-` 且单前缀优先级高于 `*`，但禁止 `--`）。使用 `right` / `bottom` 锚定右侧/底部外偏移时注意符号方向：**正数向节点内部偏移，负数向节点外部偏移**（如卡片右侧外 5% 可写 `right: "-width * 0.05"` 或 `left: "width * 1.05"`）。

#### 模式 C：屏幕比例定位（`x`/`y`）与跨轴混搭 **[已证实 + 推演]**

1. **纯屏幕比例（`x` + `y`）**：
   - 真实案例：[`Lin-arm/gkd-Rules` `com.baidu.tieba.ts`](https://github.com/Lin-arm/gkd-Rules/blob/main/src/apps/com.baidu.tieba.ts) 在看图页触发长按屏幕中心保存原图：
     ```json5
     {
       action: 'longClick', // 注：更稳妥应写 longClickCenter
       position: { x: 'screenWidth/2', y: 'screenHeight/2' },
       matches: '@[id="android:id/content"] >n [text="回复"][visibleToUser=true]',
     }
     ```
   - **适用场景**：目标点击位置纯粹相对整个物理屏幕（例如全屏手势区/屏幕正中/全屏视频点击空白处），且**命中节点本身与目标位置无几何关联**（例如只是匹配页面里某个存在性特征文字来确认弹窗出现了）。
   - **风险提示（[`gkd-api/src/index.ts` L861](https://github.com/gkd-kit/docs/blob/main/gkd-api/src/index.ts) 官方明文警示）**：小窗模式、分屏模式或折叠屏多窗口下，`x`/`y` 始终相对**整个物理屏幕**，不会随 App 窗口偏移，极易点到窗口外部；因此只要存在包裹当前窗口的稳定容器节点（如 `[id="android:id/content"]` 或弹窗卡片 `ViewGroup`），**优先用节点相对坐标而非 `x`/`y`**。
2. **跨轴混搭（如 `x` + `top` / `left` + `y`）** **[源码已证实合法；点击场景社区罕见，用途为推演]**：
   - GKD `v1.13+` 源码支持全部 9 种 `{left|right|x} × {top|bottom|y}` 组合。在滑动规则中已有真实案例（如 TikTok 分享行 `x: 'screenWidth*0.85', y: 'top+height/2'`），而在点击规则的头部订阅中本次统计为 0 条。
   - **典型合理用法 [推演]**：当列表/弹窗中只能稳定匹配某一行的**左侧动态长度文本节点**（宽度随字数变化），而关闭钮/操作钮固定贴在**屏幕最右侧同一水平行**时，用 `{ x: "screenWidth * 0.92", top: "height * 0.5" }` 可同时做到“纵轴死锁当前行中心、横轴不受左侧文本字数影响”（前提为非分屏/小窗场景）。

---

## 三、跨分辨率 / 宽高比漂移与防误触实战坑点

### 3.1 多形态屏幕（16:9 / 20:9 / 平板 / 折叠屏 / 刘海屏）漂移规律 **[已证实 + 推演]**

| 屏幕与布局变化因素 | 最容易点偏的写法 | 最稳的写法 | 真实社区印证 |
|---|---|---|---|
| **全面屏长宽比差异**（16:9 vs 19.5:9 vs 20:9 vs 21:9） | ① 全屏容器顶部/底部按钮用 `top: "height * k"` 或 `y: "screenHeight * k"`；② 写死像素常量（如 `left: 950, top: 150`） | ① **优先锚定局部弹窗卡片/紧邻容器**（不锚定全屏根节点）；② 若必须锚定全屏容器且点顶部/底部按钮，用 `right`/`left` + `top`/`bottom: "width * k"` | 两大订阅 76.5% 规则纵轴改用 `width * k` |
| **系统状态栏 / 挖孔屏 / 刘海高度差异**（不同 ROM 状态栏 24dp~48dp 不等） | 全屏沉浸式容器（`top == 0` 覆盖状态栏）顶部按钮，单一固定 `top: "width * 0.13"` 在高挖孔屏（如荣耀/小米大挖孔）可能偏上、低状态栏屏偏下 | ① 优先找**已避开状态栏的内容区容器**（`bounds.top > 0`）或按钮所在弹窗卡片作为锚点；② 极端无解的开屏全屏广告，社区不得已才按 `preKeys` 串行多点探测 | **`Lin-arm` `com.douban.frodo.ts` & `#430`、`AIsouler` `#1538` 实证**：豆瓣开屏无独立跳过节点，在不同分辨率/挖孔机型的 `top` 区间横跨 `(0.08~0.22) * width`，社区只能串行 4 步 `top: width * 0.10 → 0.135 → 0.17 → 0.20` 兜底 |
| **平板 / 折叠屏展开态（宽屏）** | ① 全屏容器用 `left: "width * 0.87"` 点居中弹窗的右上角（平板上居中弹窗左右留白极宽，全屏 0.87 早已落在黑遮罩外！）；② `top: "width * k"` 在横屏宽平板上 `width` 暴涨导致纵坐标严重下漂 | **居中弹窗必须锚定“弹窗卡片容器本身”或“卡片内稳定节点”**，绝不要锚定全屏遮罩！若卡片本身固定宽度，卡片坐标在手机/平板/折叠屏下均可命中 | **[推演 + 待设备实测]** 居中弹窗在宽屏下通常设 `maxWidth` 居中显示，卡片自身宽高比恒定，唯独全屏遮罩比例剧变 |
| **系统字体放大 / 老人模式** | 用单个文字 `TextView` 作为锚点并做大倍率外推（如 `width * 5`、`height * -4`） | 锚定包含文字的固定比例父容器（如 `@ViewGroup >n [text="..."]`），只做容器内偏移或 `< 0.5x` 微外偏移 | `com.hexin.plat.android` 被迫按 `[width<150]` / `[width>=150]` 拆分两条规则 |
| **小窗 / 分屏模式** | `x`/`y` + `screenWidth`/`screenHeight` | 节点相对坐标（`left`/`right`/`top`/`bottom` + `width`/`height`） | `gkd-api/src/index.ts` L861 官方警示 |

---

### 3.2 Issue #17 快手极速版弹窗场景实战拆解（锚点选择 + 护栏参数建议）

结合 [Issue #17](https://github.com/jjjj31/gkd-rule-studio/issues/17) 提供的真实截图（快手极速版「任务中心」居中红包弹窗「限时邀1位好友立得」「去微信邀请好友」，右上角灰色圆形 `×` 无法单独选中，放大镜选中整屏 `android.view.ViewGroup`）以及 `Lin-arm/GKD_subscription` 中快手极速版同类规则（[`com.kuaishou.nebula.ts` L72-L82](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.kuaishou.nebula.ts)）：

#### 1. 锚点节点选择的三级优先级 **[已证实 + 推演]**

| 优先级 | 锚点节点类型 | 典型选择器思路 | 优缺点与坐标写法建议 |
|---|---|---|---|
| **首选（最稳）** | **弹窗卡片主体容器**（借助内部稳定文字反查父/祖先容器） | `@ViewGroup[...] >n [text="去微信邀请好友"][visibleToUser=true]`（对照 `Lin-arm` 快手实测：`[height=0] < @ViewGroup[childCount=4] >3 [text="口令已复制"][visibleToUser=true]`） | **最抗跨分辨率与平板漂移！** 卡片尺寸与 `×` 强绑定；即使 `×` 半悬在卡片右上角外，也只需极短距离微偏移（如 `right: "-width * 0.05"` 或 `left: "width * 1.05"`、`top: "-height * 0.06"`），换机型误差极小；同时内部 `[text="..."]` 天然保证**只有该弹窗出现时才触发**，不会误点任务中心底页。 |
| **次选** | **弹窗内尺寸稳定的横向大按钮 / 标题行**（当无独立卡片容器、直接挂在全屏 `ViewGroup` 下时） | `[text="去微信邀请好友"][visibleToUser=true]` 或其直接父按钮容器 | 只要能确认 `×` 距该按钮的偏移倍率不太大（建议横向/纵向倍率尽量控制在 `≤ 2x`，且基准选不易随文字换行的固定宽度按钮），跨长宽比仍优于全屏遮罩；**切忌**拿极小文字（如 `4元`、`14元`）做 5~10 倍暴力外推。 |
| **兜底（慎用）** | **全屏弹窗 `ViewGroup`（必须绑定内部特征子节点）** | `@ViewGroup >n [text="去微信邀请好友"][visibleToUser=true]`（绝不能裸写 `ViewGroup`！） | 若弹窗底层是 WebView/RN/自绘，整张弹窗只有一个全屏 `ViewGroup` 节点（或只能通过同级/子节点文字判定弹窗出现）：① 选择器**必须关联弹窗独有特征**（文案/子结构 + `activityIds`），绝不可裸选 `ViewGroup`；② 居中弹窗在全屏容器上极易受 16:9 / 20:9 影响（纵轴居中 `y ≈ 0.5*height - offset`，而顶部关闭钮距顶距离既不是纯 `height` 比例也不是纯 `width` 比例），在当前单机有效但**跨长宽比/平板易漂移**，UI 上应明确提示用户“当前锚点为全屏容器，跨屏幕比例可能点偏，建议优先选弹窗卡片容器”。 |

#### 2. 配套护栏参数建议（按场景对照）**[已证实 + 推演]**

| 参数 | 推荐配置（快手任务中心弹窗 / 一般页内弹窗） | 推荐配置（全屏开屏广告坐标跳过） | 依据与避坑点 |
|---|---|---|---|
| **`visibleToUser=true`** | **强烈建议必加**（挂在特征节点上） | **强烈建议必加** | 防止 ViewPager/任务页隐藏残留节点在后台或切屏时触发盲点（`Lin-arm` 实测经验 + 滑动调研实证）。 |
| **`activityIds`** | **必加**（精确限定到当前弹窗所在 Activity） | 按需限定（如 `.activity.SplashActivity`） | 偏移点击最怕“盲点到别的页面正常按钮”，限定 Activity 是第一道防误触防线。 |
| **`fastQuery`** | 能用即开 `true`（末段/锚点带 `text`/`vid`/`id` 时） | 开屏必开 `true` | `AIsouler` 75%、`Lin-arm` 83% 的 `position` 规则开启 `fastQuery: true` 提速降耗；但若选择器末段是纯 `ViewGroup` 且无快捷查询属性，开了也不会命中快查（需注意 GKD 规则结构）。 |
| **`matchRoot`** | 默认 `false`；仅当锚点节点不在变化事件子树内（如局部倒计时刷新但弹窗容器是祖先/兄弟）时开 `true` | 若倒计时文本触发事件而锚点是外层广告容器，建议开 `true` | `gkd-api/src/index.ts` L262-L285 说明：事件节点是子孙倒计时文字（如图中 `距结束 23:07:34` 每秒刷新！）时，若选择器末端选的是外层 `ViewGroup` 卡片而非该倒计时节点，默认 `matchRoot: false` 会只扫倒计时节点子树而漏匹配！**对含倒计时的弹窗，设 `matchRoot: true` 或以倒计时/内部稳定文本为查询入口非常关键** **[推演，待验证]**。 |
| **`actionDelay`** | 弹窗动画期建议 `200 ~ 500` ms（可选，默认 `0`） | 默认 `0`（开屏抢速度） | 弹窗入场缩放/位移动画期间，`bounds` 尚未稳定到最终位置，立刻算 `position` 容易点在半透明过渡态或动画偏移处落空；`actionDelay: 200~300` 等渲染稳定再二次查询定位更稳。 |
| **`actionCd`** | 建议 `1000 ~ 2000` ms（默认 `1000`） | 默认 `1000` | 避免一次点击后弹窗关闭动画尚未结束就二次点击穿透到底层「任务中心」的正常按钮！ |
| **`actionMaximum` + `resetMatch`** | **慎设 `1`！** 同一 Activity 内可能反复弹出多个红包弹窗，若设 `actionMaximum: 1` 且 `resetMatch: "activity"`，关掉第一个后同页再弹将永久静默；仅一次性弹窗可配 `actionMaximum: 1` | **必配**：`matchTime: 10000` + `actionMaximum: 1` + `resetMatch: "app"` | 见 `Lin-arm` `#430` 实证：豆瓣开屏原本 `actionMaximum: 5` 导致进主页后重复误点，改为 `actionMaximum: 1` 后消除多余点击；而同页可复现弹窗则相反，不能乱锁次数。 |
| **`action`** | 显式 `"clickCenter"`（长按偏移用 `"longClickCenter"`） | 显式 `"clickCenter"` | 避免误写 `"click"` 被可点击父容器截胡，且保证 `/api/execSelector` 单步试跑可直接执行。 |

---

## 四、与当前代码库现状的偏差对照（供后续设计与实现票参考）

快速只读核对本仓库 [src/lib/gkdRuleValidation.ts](../../src/lib/gkdRuleValidation.ts) 后，发现 **2 处与 GKD `v1.13.2` 源码不一致的关键偏差**，后续点击偏移功能设计与实现时需一并修正：

1. **误将 `action` / `position` / `swipeArg` 当作支持规则组级继承**（[gkdRuleValidation.ts L201-L205, L284-L302, L437-L466](../../src/lib/gkdRuleValidation.ts#L201-L205)）：
   - 当前代码定义了 `GroupInheritedFields { action, swipeArg, position }`，并在 `validateGroup` 中允许并校验组级 `action` / `position` / `swipeArg`，再向下合成到 `validateRule`。
   - **源码铁证**：GKD `v1.13.2` 的 `RawAppGroup` 与 `RawGlobalGroup` **完全不解析也不继承**这三个字段（写了会被静默丢弃）。strict 模式下应禁止在规则组级输出 `action` / `position` / `swipeArg`，必须全部落在规则级（`rules[i]`）。
2. **`validateActionSwipeLinkage` 缺少对「点击偏移 `position` 与 `action` 联动」的严格护栏**（[gkdRuleValidation.ts L437-L466](../../src/lib/gkdRuleValidation.ts#L437-L466)）：
   - 当前仅拦截了 `action: "swipe"` 混带 `position`，但**未拦截** `position` 与 `clickNode` / `longClickNode` / `back` / `none`（运行期静默忽略 `position`）以及 `click` / `longClick`（节点可点击/可长按时静默忽略 `position`）的组合。
   - 在本工具 strict 校验（规则生成/AI 产草稿）中，若规则携带 `position`，应强制 `action` 只能是 `"clickCenter"`、`"longClickCenter"` 或省略（且本工具自身生成时推荐显式输出 `"clickCenter"` / `"longClickCenter"`）。

---

## 五、参考来源索引

1. GKD `v1.13.2` 源码 — `ActionPerformer.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt>
2. GKD `v1.13.2` 源码 — `AndroidMatchHost.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/AndroidMatchHost.kt>
3. GKD `v1.13.2` 源码 — `RuleExecutionParameters.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/rule/RuleExecutionParameters.kt>
4. GKD `v1.13.2` 源码 — `RawSubscription.kt` / `RawSubscriptionParser.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscription.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscriptionParser.kt>
5. GKD `v1.13.2` 源码 — `RuleGroupCompilation.kt` / `RulePositionCompilation.kt` / `PositionError.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RuleGroupCompilation.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RulePositionCompilation.kt>
6. GKD `v1.13.2` 源码 — `RuleQuery.kt` / `ManualAction.kt` / `GkdAction.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/query/RuleQuery.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ManualAction.kt>
7. GKD `v1.13.2` 源码 — `InspectionServer.kt` / `SubscriptionRoutes.kt` / `SubscriptionInputParser.kt` / `RpcPlugin.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/InspectionServer.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/SubscriptionRoutes.kt>
8. GKD `v1.13.2` 测试 — `PositionValidationTest.kt` / `CoordinateActionFailureTest.kt` / `SubscriptionRoutesTest.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/PositionValidationTest.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidHostTest/kotlin/li/gkd/app/subscription/CoordinateActionFailureTest.kt>
9. GKD 官方类型与审查工具：`gkd-kit/docs` (`gkd-api/src/index.ts`) <https://github.com/gkd-kit/docs/blob/main/gkd-api/src/index.ts>、`gkd-kit/inspect` (`rule_composer.ts`) <https://github.com/gkd-kit/inspect/blob/main/gkd-inspect/src/features/snapshot-inspector/rule_composer.ts>
10. 社区订阅一手规则与 Issue：
    - `AIsouler/GKD_subscription`：<https://github.com/AIsouler/GKD_subscription>（含 `#1538`）
    - `Lin-arm/GKD_subscription`：<https://github.com/Lin-arm/GKD_subscription>（含 `com.kuaishou.nebula.ts`、`com.douban.frodo.ts`、`#430`、`#348`）
    - `Lin-arm/gkd-Rules`：<https://github.com/Lin-arm/gkd-Rules>（`com.baidu.tieba.ts`、`com.tencent.mm.ts`、`com.ss.android.ugc.aweme.lite.ts`）
    - `yandongxu0821/gkd_subscription_rules`（`com.unionpay.ts`、`com.tencent.mobileqq.ts`）、`664873568/gkd-subscription`（`com.baidu.youavideo.ts`）
    - 本项目用户需求 Issue #17：<https://github.com/jjjj31/gkd-rule-studio/issues/17>
