# GKD 官方与社区滑动规则规范及实战坑点调研

- **核实日期**：2026-12-15
- **关联 Ticket**：[01-gkd-swipe-spec-and-community-practices.md](../tickets/swipe-rule-support/01-gkd-swipe-spec-and-community-practices.md)
- **一手核实对象**：
  - GKD 官方仓库 [`gkd-kit/gkd`](https://github.com/gkd-kit/gkd)（对比 `v1.12.0` 与最新稳定版 `v1.13.2` / `main` 源码与单元测试）
  - GKD 官方类型与文档 [`gkd-kit/docs`](https://github.com/gkd-kit/docs)（`gkd-api/src/index.ts`、`gkd-docs/guide/example.md`）
  - 开源社区订阅与 Issue：[`AIsouler/gkd-subscription`](https://github.com/AIsouler/gkd-subscription)、[`Lin-arm/GKD_subscription`](https://github.com/Lin-arm/GKD_subscription)、[`Lin-arm/gkd-Rules`](https://github.com/Lin-arm/gkd-Rules)、[`iz123456/hongguo-manhua-ad-skip`](https://github.com/iz123456/hongguo-manhua-ad-skip)、[`azad4ever2nd/subscription`](https://github.com/azad4ever2nd/subscription)、`gkd-kit/gkd` Issues `#1329` / `#1334` / `#1552` / `#733`
- **对照项目基线**：本仓库当前目标 GKD 最低版本为 `1.13.0`（[src/lib/gkdTarget.ts](../../src/lib/gkdTarget.ts)），并已核对 [src/lib/gkdRuleValidation.ts](../../src/lib/gkdRuleValidation.ts)、[src/types/ruleDraft.ts](../../src/types/ruleDraft.ts)、[src/lib/deviceApi.ts](../../src/lib/deviceApi.ts)。

> **证据分级说明**：下文每条结论均标注为 **[源码/文档已证实]**、**[社区一手规则证实]** 或 **[待设备实测]**，避免把二手猜测或单机型经验当作官方规范。

---

## 一、版本与运行边界

### 1.1 最低支持版本与版本演进（源码/Release 已证实）

| GKD 版本 | 发布日期 | 与滑动规则相关的关键变更 | 一手出处 |
|---|---|---|---|
| `v1.12.0-beta.1` | 2026-04-05 | 首次引入滑动操作（`action: "swipe"` + `swipeArg`）、`Position.x/y`、`screenWidth/screenHeight`、触发位置轨迹显示 | [Release v1.12.0-beta.1](https://github.com/gkd-kit/gkd/releases/tag/v1.12.0-beta.1) |
| `v1.12.0-beta.2` | 2026-04-14 | 修复 `screenWidth/screenHeight` 未预填充导致报错（Issue `#1334`）、优化 `Position` 组合、修复滑动触发异常与滑动状态异常重置 | [Release v1.12.0-beta.2](https://github.com/gkd-kit/gkd/releases/tag/v1.12.0-beta.2)、[Issue #1334](https://github.com/gkd-kit/gkd/issues/1334) |
| **`v1.12.0`（正式版）** | 2026-05-15 | **首个支持 `action: "swipe"` 与 `swipeArg` 的正式版**；当时使用 `exp4j` 算式求值，无障碍手势走单段不可取消 `dispatchGesture` + `delay(duration)`，Shizuku 走 `InputShellCommand.runSwipe`（120Hz 线性插值） | [Release v1.12.0](https://github.com/gkd-kit/gkd/releases/tag/v1.12.0)、[v1.12.0 GkdAction.kt](https://github.com/gkd-kit/gkd/blob/v1.12.0/app/src/main/kotlin/li/songe/gkd/data/GkdAction.kt) |
| `v1.13.0-beta-3` | 2026-10-30 | 支持中断正在执行的滑动（100ms 分段持续手势 `ContinuousSwipe`，页面切换或规则失效时主动抬手释放） | [Release v1.13.0-beta-3](https://github.com/gkd-kit/gkd/releases/tag/v1.13.0-beta-3)、[ContinuousSwipe.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/action/ContinuousSwipe.kt) |
| **`v1.13.0`（正式版）** | 2026-11-06 | 重做特权服务（支持 Root/ADB/Shizuku/手动启动）并新增「触摸优化」特权滑动（`priv-kit-input:0.21.0`）；坐标表达式迁移至 `li.songe.expression:expression:0.1.2` 并引入**规则组编译期静态校验**（`RulePositionCompilation` / `RuleGroupCompilation`） | [Release v1.13.0](https://github.com/gkd-kit/gkd/releases/tag/v1.13.0)、[docs/rule-expressions.md](https://github.com/gkd-kit/gkd/blob/main/docs/rule-expressions.md) |
| `v1.13.2`（最新稳定版） | 2026-11-13 | 与当前 `main` 分支完全一致（`ahead_by=0`），上述 `v1.13.0` 滑动与坐标表达式契约全部在线生效 | [Release v1.13.2](https://github.com/gkd-kit/gkd/releases/tag/v1.13.2) |

**对本项目的直接意义**：本仓库 [gkdTarget.ts](../../src/lib/gkdTarget.ts) 已将连接门槛定为 `MIN_SUPPORTED_GKD_VERSION = "1.13.0"`，天然覆盖 `swipe` 全量能力，但**所有规则生成与校验必须遵循 `v1.13.0+` 更严格的 `li.songe.expression` 契约**，而不能沿用 `v1.12.x`（`exp4j`）或已过时的 `gkd-api` JSDoc 写法。

### 1.2 正式版 vs Beta/Debug 版差异（源码已证实）

- **滑动功能无渠道差异**：`ActionPerformer.Swipe`、`RawSubscriptionParser.getSwipeArg`、`RulePositionCompilation` 与 `DebugService`（HTTP 调试服务）在正式版（Release）、Beta 与 Debug 构建中**逻辑完全一致**，不存在“仅 Debug/Beta 支持 `swipe`”的开关（[gkd-android/build.gradle.kts](https://github.com/gkd-kit/gkd/blob/main/gkd-android/build.gradle.kts)、[DebugService.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/service/DebugService.kt)）。
- **Debug 构建仅有三项运维差异**：① 包名带 `.debug` 后缀（`applicationIdSuffix = ".debug"`，而本项目 `gkdTarget.ts` 仅允许正式包名 `li.songe.gkd`）；② 启用 `AndroidServerDiagnostics` 内部诊断路由；③ 外部 Intent 启动 `DebugService` 时免 `token` 校验（正式版需匹配 `ExternalCalls.accepts(token)`）。
- **运行时权限模式差异（正式版内均存在）**：在 `ActionPerformer.Swipe.performAction`（[ActionPerformer.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt)）中，GKD 优先尝试特权服务 `privilege.swipe(...)`（`shell = true`）；若未连接特权服务或未授予输入注入权限，则回退到无障碍服务 `a11yGestureFallback()?.awaitSwipe(...)`（前提是设置开启 `useA11y` 且无障碍服务具备 `CAPABILITY_CAN_PERFORM_GESTURES` 能力，否则直接返回 `result = false`，见 [A11yGestures.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/A11yGestures.kt)、[A11yGesturesTest.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidHostTest/kotlin/li/gkd/app/matching/action/A11yGesturesTest.kt)）。

### 1.3 本地规则下发 / 调试 HTTP API 边界与隐藏坑点（源码已证实）

GKD HTTP 服务（[InspectionServer.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/InspectionServer.kt)、[SubscriptionRoutes.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/SubscriptionRoutes.kt)、[ManualAction.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ManualAction.kt)）暴露三个与规则/动作直接相关的端点，三者对 `swipeArg` / `Position` 的解析严格度**并不相同**：

| 端点 | 解析器 | `swipeArg` / `Position` 兼容性与关键坑点 |
|---|---|---|
| `POST /api/updateSubscription`（本项目内存测试同步用） | `RawSubscriptionParser.parse(source, json5 = false)` | 仅接受**严格 JSON**（不接受 JSON5）；支持数字或字符串坐标，但**禁止**把未填的 `end` 或未填的 `Position` 键序列化为 `null`（原因见 §2.2）；写入本地内存订阅（`subsId = -1`），不会像 `/appendRules` 那样在导入期因坐标表达式报错直接拒绝，但无效规则组会被 `RuleGroupCompilation` 标记为不可用并阻止匹配。 |
| `POST /api/appendRules`（本项目写入本地订阅用） | `SubscriptionInputParser.parse(source)` → `RawSubscriptionParser` + `RuleGroupCompilation.compile` | 支持 JSON5；**导入期即执行 `RuleGroupCompilation` 静态校验**，若 `position` 或 `swipeArg.start` / `swipeArg.end` 存在语法/变量/缺轴错误，接口直接返回业务拒绝 `RuleInvalidPosition`（含精确 `errorPath`，如 `rules[0].swipeArg.end.y`），整批导入失败（见 [PositionValidationTest.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/PositionValidationTest.kt)）。 |
| `POST /api/execSelector`（单步远程试运行） | Ktor `call.receive<GkdAction>()`，使用 `JsonUtils.keepingNulls`（`explicitNulls = true`, `isLenient = false`） | **三大强坑**：① `ManualAction.kt` 对省略的 `action` 默认走 `ActionPerformer.None`（`"none"`）而非 `"swipe"`，**必须显式传 `action: "swipe"`**；② `RawSubscription.Position` 6 个字段均无 Kotlin 默认值，在 `explicitNulls = true` 下若只传 `{ x, y }` 会触发 `kotlinx.serialization` `MissingFieldException`，必须补齐未用键为 `null`（且 `end` 无默认值也需传或为 `null`）；③ `isLenient = false` 且 Kotlin 字段为 `String?`，坐标值必须传 JSON 字符串而非数字。 |

---

## 二、`swipeArg` 与 `Position` 的精确契约

### 2.1 `action` 缺省推导优先级（源码已证实）

- **自动规则匹配**（[AndroidMatchHost.kt L137-L146](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/AndroidMatchHost.kt)）：
  ```kotlin
  ActionPerformer.getAction(
      rule.parameters.action
          ?: rule.parameters.position?.let { ActionPerformer.ClickCenter.action }
          ?: rule.parameters.swipeArg?.let { ActionPerformer.Swipe.action }
  )
  ```
  - 当 `action` 省略且只有 `swipeArg` 时，默认执行 `swipe`（与 `gkd-api` 文档一致）。
  - **关键偏差**：如果规则上**同时**存在 `position` 和 `swipeArg` 且省略 `action`，GKD 会先命中 `position` 执行 `clickCenter`，**不会执行滑动**！
  - 因此本工具生成滑动规则时，**应当始终显式输出 `action: "swipe"`，且不要在滑动规则中混带 `position` 字段**。
- **反方向**：如果写了 `action: "swipe"` 但未提供 `swipeArg`（或 `swipeArg` 为 `null`），`ActionPerformer.Swipe` 直接返回 `ActionResult(action = "swipe", result = false)`，不会回退到任何默认滑动轨迹。

### 2.2 `SwipeArg` 字段契约与 `null` 序列化陷阱（源码已证实）

源码定义（[RawSubscription.kt L229-L233](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscription.kt)、[RawSubscriptionParser.kt L132-L148](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscriptionParser.kt)）：

```kotlin
@Serializable
data class SwipeArg(
    val start: Position,
    val end: Position?,
    val duration: Long,
)
```

| 字段 | 必填性 | 默认值 | 解析/编译校验 | 运行时取值边界与异常行为 |
|---|---|---|---|---|
| `start` | **必填**（JSON Object） | 无 | 缺失或非对象直接抛 `SubscriptionParseException`（`Required field is missing` / `Expected an object`）；随后经 `RulePositionCompilation` 静态编译校验 | 运行时计算为 `(startX, startY)`；计算失败或超出屏幕闭区间 `[0, screenWidth] × [0, screenHeight]` 时，立即返回 `ActionResult(result = false, coordinateError = ...)`，**不注入任何手势、不回退中心点**。 |
| `end` | 可选（JSON Object） | 省略时运行时回退为 `startP`（原地按压 `duration` 毫秒，可用于自定义时长点击/长按） | **陷阱**：`RawSubscriptionParser.kt` 写的是 `element["end"]?.let { readPosition(requireObject(it)) }`，在 Kotlin 中 `JsonNull` **不是** `null`，若序列化成 `"end": null` 会触发 `Expected an object` 解析失败！因此未填时**必须省略键**。若已填写则同样参与静态编译校验。 | 若已配置 `end` 但运行时求值失败（如除零），**不会回退到 `startP` 变成原地点击**，而是直接中止并返回 `coordinateError`（见 [CoordinateActionFailureTest.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidHostTest/kotlin/li/gkd/app/subscription/CoordinateActionFailureTest.kt)）。`endP` 同样必须落在屏幕闭区间内。 |
| `duration` | **必填**（整数 `Long`，单位 ms；解析器支持 JSON 数字或整数字符串如 `'500'`） | **无默认值** | 缺失、为 `null` 或非整数直接抛 `SubscriptionParseException`（[RawSubscriptionParseTest.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/RawSubscriptionParseTest.kt) 专有测试 `swipeArg:{start:{x:0,y:0}}` 报错 `swipeArg.duration`）。**注意**：GKD 解析期与编译期目前**未校验** `duration <= 0` 或上限。 | ① 无障碍路径经 `ContinuousSwipe.kt` 执行 `require(durationMillis > 0 && segmentMillis > 0)`，因此 `duration <= 0` 会在运行时抛 `IllegalArgumentException` 导致动作失败；② 无障碍单次 `GestureDescription.StrokeDescription` 底层受 Android 系统 `GestureDescription.getMaxGestureDuration()`（60,000 ms）限制，尽管 `ContinuousSwipe` 按 100 ms 分段续接（`continueStroke`），总连续手势仍不应超过合理交互时长；③ 滑动轨迹在无障碍与特权模式均为**匀速线性插值**（`ContinuousSwipe` 按时间比例线性插值并 `roundToInt()` 取整像素；`v1.12.0` Shizuku 按 120Hz `lerp` 线性插值；`v1.13.x` 特权路径委托 `io.github.priv-kit:priv-input:0.21.0`）。 |

### 2.3 `Position` 字段语义、优先级与组合规则（源码已证实）

源码定义与编译实现（[RawSubscription.kt L183-L206](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscription.kt)、[RulePositionCompilation.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RulePositionCompilation.kt)）：

- **支持的全部 6 个键**：水平轴 3 个（`left`、`right`、`x`），垂直轴 3 个（`top`、`bottom`、`y`）。值类型为字符串或数字（数字在解析期转成等价字符串，例如 `2.5` → `"2.5"`）。
- **语义与计算公式**（设目标节点屏幕矩形为 `bounds`，表达式求值结果为 `value`）：
  - **水平轴**：
    - `left`：`bounds.left + value`（距目标节点左边界向右偏移，负数可指节点外部左侧）
    - `right`：`bounds.right - value`（距目标节点右边界**向左**偏移，正数指向节点内部，负数指向节点右侧外部）
    - `x`：`value`（相对**整个物理屏幕左侧**的绝对像素坐标；在小窗/分屏模式下可能落在应用窗口外）
  - **垂直轴**：
    - `top`：`bounds.top + value`（距目标节点上边界向下偏移）
    - `bottom`：`bounds.bottom - value`（距目标节点下边界**向上**偏移）
    - `y`：`value`（相对**整个物理屏幕顶部**的绝对像素坐标）
- **组合完备性（横纵各至少一个）**：
  - 合法组合为 `{left | right | x} × {top | bottom | y}`（共 9 种跨轴组合，**允许混搭**，例如 `x: 'screenWidth * 0.85', top: 'height / 2'` 或 `left: 'width * 0.2', y: 'screenHeight * 0.5'`）。
  - **仅填单轴无效**：缺少水平键报 `MISSING_HORIZONTAL_COORDINATE`（`field = "x"`），缺少垂直键报 `MISSING_VERTICAL_COORDINATE`（`field = "y"`），整个规则组编译失败不可匹配。
- **同轴多键非互斥，但有固定优先级且全部参与静态校验**：
  - 实际求值时只选同轴优先级最高的键：**水平 `left > right > x`，垂直 `top > bottom > y`**。
  - **v1.13.0+ 严格点**：`RulePositionCompilation` 会先编译**所有已填写的字段**（包括被高优先级遮盖的字段，如同时写了 `left: '0'` 和 `x: 'width + )'`），只要任一字段表达式非法，整个规则组仍被判为无效（[PositionValidationTest.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/PositionValidationTest.kt) 专测此条）。
- **`null` 键序列化陷阱**：`RawSubscriptionParser.getPositionValue` 执行 `(value as? JsonPrimitive)?.content`，而在 `kotlinx.serialization` 中 `JsonNull` 是 `JsonPrimitive` 子类且 `.content == "null"`！若将未用键输出为 `left: null`，会被当作表达式 `"null"` 编译并报未知变量错误。因此 JSON/JSON5 规则中**严禁在 `Position` 里写出值为 `null` 的键**（只有 `/api/execSelector` 端点例外，见 §1.3）。

### 2.4 坐标表达式白名单、语法与校验规则（源码/官方文档已证实）

以下契约来自 GKD `v1.13.0+` 内置的 [`docs/rule-expressions.md`](https://github.com/gkd-kit/gkd/blob/main/docs/rule-expressions.md)、[`RuleExpression.kt`](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RuleExpression.kt) 与 [`RuleExpressionCompatibilityTest.kt`](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription/RuleExpressionCompatibilityTest.kt)（依赖 `li.songe.expression:expression:0.1.2`）：

1. **变量白名单（9 个，严格区分大小写）**：
   - 节点矩形属性（来自命中目标节点 `boundsInScreen`）：`left`、`top`、`right`、`bottom`、`width`（`right - left`）、`height`（`bottom - top`）
   - 实时屏幕尺寸（横竖屏旋转实时更新，来自 `ScreenUtils.getSize()`）：`screenWidth`、`screenHeight`
   - 随机数：`random`（范围 `[0.0, 1.0)`；**同一表达式内多次出现使用同一次采样**，如 `random - random == 0`；不同坐标字段或下一次求值重新采样）
2. **字面量与运算符**：
   - 数字：整数、`0.5` 这类完整小数、科学计数法（`1e-3`、`1E+2`）；**拒绝 `.5`、`2.`、`1.e2`**。
   - 运算符：二元 `+`、`-`、`*`、`/`、`%`，单个前缀 `+`/`-`，圆括号 `(...)`。优先级：单前缀正负号 > `* / %` > `+ -`，同级左结合；`%` 为向零截断除法余数（如 `-7 % 3 == -1`）。
   - 空白：仅允许 ASCII 空格、Tab、CR、LF；拒绝其他 Unicode 空白。
3. **编译期明确拒绝的语法（重要！与旧版 `exp4j` 及过时文档不同）**：
   - **幂运算 `^` 与 `**`**（注：截至 2026-12-15，[`gkd-kit/docs` `gkd-api/src/index.ts`](https://github.com/gkd-kit/docs/blob/main/gkd-api/src/index.ts) 的 `Position.left` JSDoc 示例仍残留旧版 `'2.5 + 1 - 2 * 3 / 4 ^ 5 % 6' // ✅`，在 GKD `v1.13.0+` 中**实际会被编译期拒绝**！）
   - **所有函数调用**：`min()`、`max()`、`clamp()`、`pow()`、`abs()`、`round()`、`floor()`、`ceil()`、`sin()` 等全部拒绝（报 `UNKNOWN_FUNCTION`）。
   - **数学常量与特殊字面量**：`pi`、`π`、`e`、`NaN`、`Infinity` 均拒绝。
   - **隐式乘法、连续前缀符号、非圆括号与赋值**：`2width`、`2(width+1)`、`--2`、`[2+3]`、`{2+3}`、`width=1` 均拒绝。
   - **长度与深度上限**：源码最长 `16,384` 个 UTF-16 单元，解析嵌套深度与 AST 深度上限各 `128`。
4. **运行时求值错误与越界判定**：
   - 除零/取余零保留 `DIVISION_BY_ZERO`（静态校验不因 `100/width` 拒绝保存，但在节点 `width == 0` 运行时报错）；结果转 `Float` 后若为 `NaN` / `Infinity` 报 `NON_FINITE_COORDINATE`。
   - 屏幕边界判定为闭区间 `0 <= x && 0 <= y && x <= size.width && y <= size.height`（[ScreenUtils.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/util/ScreenUtils.kt)），越界报 `COORDINATE_OUT_OF_BOUNDS`（携带字段名 `swipeArg.start` 或 `swipeArg.end`）。
   - 任何坐标错误都会在手势注入前终止，不推进规则成功触发状态（不消耗 `actionMaximum` / 不记成功触发）。

---

## 三、社区真实滑动规则案例与参数组合

### 3.1 五类典型真实案例（社区一手规则证实）

| 场景类别 | 代表应用与一手来源 | 核心匹配与 `swipeArg` 写法 | 坐标策略与设计亮点 |
|---|---|---|---|
| **1. 短视频/信息流推广与直播划走** | 抖音（[`AIsouler/gkd-subscription` `com.ss.android.ugc.aweme.ts`](https://github.com/AIsouler/gkd-subscription/blob/main/src/apps/com.ss.android.ugc.aweme.ts)、[`Lin-arm/GKD_subscription` `com.ss.android.ugc.aweme.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.ss.android.ugc.aweme.ts)）、快手极速版（[`com.kuaishou.nebula.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.kuaishou.nebula.ts)）、拼多多视频（[`com.xunmeng.pinduoduo.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.xunmeng.pinduoduo.ts)）、YouTube Shorts（[`com.google.android.youtube.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.google.android.youtube.ts)） | 屏幕中轴竖直上滑：`start: { x: 'screenWidth/2', y: 'screenHeight * 0.6' ~ '0.7' }` → `end: { x: 'screenWidth/2', y: 'screenHeight * 0.3' }`，`duration: 200 ~ 300`（YouTube Shorts 用相对节点 `left: 'width * 0.5', top: 'width * 1.5'` → `left: 'width * 0.6', top: 'width * 1.0'`, `duration: 114`） | 全屏信息流几乎清一色采用 **`screenWidth / screenHeight` 屏幕比例坐标**（中轴 `x = 0.5`、纵跨 `0.6~0.7 → 0.3`），因为命中的广告标签节点往往很小（如左下角 `[vid="desc"]`），不能直接相对小节点滑。 |
| **2. 短剧/漫剧集间倒计时广告结束后上滑** | 红果免费短剧（[`AIsouler/gkd-subscription` `com.phoenix.read.oversea.gp.ts`](https://github.com/AIsouler/gkd-subscription/blob/main/src/apps/com.phoenix.read.oversea.gp.ts)、[`Lin-arm/GKD_subscription` `com.phoenix.read.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.phoenix.read.ts)）、红果免费漫剧（[`iz123456/hongguo-manhua-ad-skip` `gkd.json5`](https://github.com/iz123456/hongguo-manhua-ad-skip/blob/main/gkd.json5)） | 匹配 `[text^="上滑继续"][visibleToUser=true]` 或 `[vid="ad_source"][visibleToUser=true]`，`0.7 → 0.3` 屏高，`duration: 200 ~ 300`；规则 ② 在无选集按钮时 `excludeMatches` 配合 `actionCd: 4000` + `actionDelay: 1000` 兜底每 5 秒试滑一次 | 用精确前缀 `text^="上滑继续"` 天然区分倒计时态（`"Ns后可继续上滑..."`）与可滑态，避免倒计时未结束时无效狂滑；注释明确提示 **`duration` 过短可能无效**（AIsouler 取 `300ms`）。 |
| **3. 列表项/广告卡片/系统通知侧滑关闭** | Gmail 顶部广告邮件（[`Lin-arm/GKD_subscription` `com.google.android.gm.ts`](https://github.com/Lin-arm/GKD_subscription/blob/main/src/apps/com.google.android.gm.ts)）、MIUI 通知栏录音通知（[`Lin-arm/gkd-Rules` `com.android.systemui.ts`](https://github.com/Lin-arm/gkd-Rules/blob/main/src/apps/com.android.systemui.ts)） | 命中条目容器节点后用**节点相对坐标**横向右滑：Gmail `left: 'width * 0.15' → 'width * 0.64'`，`top: 'width * 0.08'`，`duration: 114`；通知栏 `left: 'width * 0.2' → 'width * 0.8'`，`top: 'height * 0.5'`，`duration: 200`，配 `actionDelay: 1000`、`actionMaximum: 2`、`resetMatch: 'app'` | 局部卡片/列表项必须使用**相对目标节点坐标（`left`/`top` + `width`/`height`）**，才能准确落在目标卡片行内，且起点从 `0.15~0.2 * width` 开始避开系统左边缘返回手势。 |
| **4. 弹窗/底部浮层横向滚行找按钮（多步链路）** | TikTok 分享面板横向滚动再点 `More`（[`gkd-kit/gkd` Issue #1552](https://github.com/gkd-kit/gkd/issues/1552)） | 命中行内节点 `[text="Copy link"][visibleToUser=true]`，用**混合坐标**：`start: { x: 'screenWidth*0.85', y: 'top+height/2' }` → `end: { x: 'screenWidth*0.05', y: 'top+height/2' }`，`duration: 300` | 典型**跨轴混搭**：水平按屏幕宽度比例从右向左大幅滑动，垂直按目标节点的 `top + height / 2` 精准锁定当前行中心，避免偏移到上一行或背景区。 |
| **5. 滑块验证/横条拖曳（长时长慢滑）** | 阿里巴巴 / 闲鱼安全滑块（[`azad4ever2nd/subscription` `com.alibaba.wireless.ts`](https://github.com/azad4ever2nd/subscription/blob/main/src/apps/com.alibaba.wireless.ts)、[`com.taobao.idlefish.ts`](https://github.com/azad4ever2nd/subscription/blob/main/src/apps/com.taobao.idlefish.ts)） | 命中滑道节点后：`start: { x: 'left+18', y: 'top+height/2' }` → `end: { x: 'right', y: 'top+height/2' }`，`duration: 1000`，配 `resetMatch: 'match'` | 拖拽滑块不需要甩动惯性，需要较慢的匀速拖曳（`duration: 1000`）；同时可见其使用 `x: 'left+18'`（把 `left` 变量写进 `x`）——按 GKD 规范这等价于 `left: 18`，但写法更绕。 |

> **关于开屏上滑 / 弹窗下拉**：在当前公开社区订阅中，开屏广告仍以点击跳过为主（偶见“上滑查看详情”多为诱骗广告而非跳过入口），仅在少数引导页/全屏浮层或特定 App 才需上滑/下拉关闭；若用户确有开屏滑动需求，应复用「开屏点击」的强时间窗约束（`matchTime: 10000`、`actionMaximum: 1`、`resetMatch: 'app'`）。另在本次检索中未发现大规模社区订阅使用「省略 `end` 作自定义时长点击」的公开规则，但该能力已在 `gkd-api` 与 `ActionPerformer.kt` 源码中被正式支持。

### 3.2 高频防连滑 / 防误滑参数组合（源码默认值 + 社区实战证实）

GKD 运行时默认值已由 [RuleExecutionParameters.kt](https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/rule/RuleExecutionParameters.kt) 证实：`actionCd = 1000L`、`actionDelay = 0L`、`matchDelay = 0L`、`forcedTime = 0L`、`fastQuery = false`、`matchRoot = false`、`resetMatch = "activity"`、`actionMaximum = null`（不限次数）、`matchTime = null`（不限时）。

| 滑动场景 | 推荐参数组合 | 作用与依据 |
|---|---|---|
| **短视频/信息流持续划走**（抖音/快手/小红书等，同一 Activity 内会反复遇到广告） | `fastQuery: true` + 选择器必带 `[visibleToUser=true]` + `actionDelay: 200` + `actionCd: 1200 ~ 1500` + 严格 `activityIds`（**不设** `actionMaximum: 1`） | `Lin-arm` 实测注释明确指出：`actionDelay: 200` 等下一个视频完整渲染再滑，`actionCd: 1200` 防止自动化模式下单条广告连滑两次误跳下一条正常视频；信息流不能设 `actionMaximum: 1`，否则划走一条后同页面后续广告永久失效。 |
| **集间倒计时广告上滑**（短剧/漫剧） | `fastQuery: true` + `[visibleToUser=true]` + `actionDelay: 500 ~ 1000` + `actionCd: 1000 ~ 2000`（若需轮询兜底可配 `excludeMatches` + `actionCd: 4000`） | 留足切集过渡动画时间，若一次未划动则在 1~2 秒后重试，提示消失即停。 |
| **一次性场景：开屏/引导页/单次浮层或卡片侧滑** | `fastQuery: true` + `[visibleToUser=true]` + `actionMaximum: 1 ~ 2` + `matchTime: 10000`（开屏）+ `resetMatch: "app"`（开屏）或 `"activity"`（页内）+ 按需 `actionDelay: 300 ~ 1000` | 防止开屏后误匹配正文页节点，或页面未稳定时提前滑动落空。 |
| **同一 Activity 内反复弹出的浮层滑动**（如分享面板） | 依赖 `actionCd` + `excludeMatches` / 精确状态条件，**慎用** `actionMaximum` | **[源码+Issue #1552 已证实]** GKD 现有三种 `resetMatch`（`app`/`activity`/`match`）均只在 Activity 切换时触发重置，同 Activity 内浮层关了再开不会重置 `actionMaximum`，配小上限会导致后续永久静默。 |
| **需要倒计时结束后再触发的静态页面** | 若页面倒计时结束时不发无障碍事件，按需配 `forcedTime`（如 `5000 ~ 10000`）或结合倒计时文案变化 | **[待设备实测]** 部分 App 广告读秒结束后仅更新文本不触发常规窗口事件，需视具体 App 行为决定是否加 `forcedTime`。 |

---

## 四、真机实战常见坑点清单

| 坑点 | 证据级别 | 根因与规避建议 |
|---|---|---|
| **1. 特征节点离屏残留（ViewPager 预加载/缓存）导致反复狂滑或切回后台自动滑** | **社区+Issue #1329 已证实** | 短视频/短剧容器（`ViewPager`）常在节点树中保留上一条/下一条广告的隐藏节点，且拉通知栏或前后台切换会重新触发匹配（[Issue #1329](https://github.com/gkd-kit/gkd/issues/1329)）。**规避**：选择器**必须带 `[visibleToUser=true]`**，并配合 `actionDelay`（200~500ms）与 `actionCd`（≥1200ms）。 |
| **2. 自动化模式（特权服务）下 `actionCd` 过短触发“连滑两屏”** | **社区一手证实** | 特权滑动响应比无障碍更快，若上一条广告刚滑走但视图动画尚未完全卸载节点，默认 `actionCd: 1000` 或更短的 `300` 可能在动画中途再次命中，直接把下一条正常视频也划走（见 `Lin-arm` 抖音规则注释 `actionCd: 1200`）。**规避**：信息流滑动建议默认 `actionCd >= 1200` + `actionDelay >= 200`。 |
| **3. 边缘系统手势拦截（全面屏左右返回 / 底部 Home 上滑 / 顶部状态栏下拉）** | **待设备实测**（Android 系统级手势机制） | Android 全面屏手势在屏幕左右边缘（通常 0~8% 宽度，部分厂商高达 10%）、底部边缘（约 90%~100% 高度）与顶部状态栏区（约 0~8% 高度）会被系统 `SystemUI` 截获为返回/多任务/通知栏，导致滑动被吞或误退页面。**规避**：全屏屏幕坐标安全区默认约束在 `x ∈ [0.15, 0.85] * screenWidth`、`y ∈ [0.15, 0.85] * screenHeight`（除非用户刻意操作边缘或局部卡片相对坐标）。 |
| **4. `duration` 过短无惯性 / 过长变长按或慢拖不翻页** | **社区部分证实 + 待设备实测** | AIsouler 规则注释明确写出 `duration: 300 // 时间过短可能无效`；且 GKD 滑动为匀速直线（无末端加速曲线），`duration < 80~100ms` 在部分机型/120Hz 屏上采样点太少易被识别为无效点击或缺少足够位移，而 `duration >= 500ms` 接近 Android `ViewConfiguration.getLongPressTimeout()`（通常 400~500ms），在起点移动缓慢或距离过短时易误触发长按菜单，长距离慢滑在 `ViewPager` 翻页场景则因速度低于 `minimumFlingVelocity` 回弹。**经验区间（待按具体 App 实测微调）**：翻页/划走 `180 ~ 350ms`、卡片侧滑 `120 ~ 250ms`、滑块拖曳 `600 ~ 1000ms`。 |
| **5. 跨分辨率、折叠屏、横竖屏与小窗/分屏坐标失效** | **源码已证实** | 写死像素常量（如 `x: 540, y: 1600`）在不同分辨率或横竖屏切换后会偏离甚至触发 `COORDINATE_OUT_OF_BOUNDS` 失败；而在小窗/分屏模式下 `x/y` 相对整个物理屏幕，极易滑到应用窗口外部（`gkd-api` 源码注释专门警示此点）。**规避**：优先输出比例表达式（全屏用 `screenWidth`/`screenHeight`，局部容器用目标节点 `left`/`top` + `width`/`height`），严禁默认生成绝对像素常量。 |
| **6. `preKeys` 链式规则中冷却/延迟异常** | **Issue #733 已证实**（注：v1.13 重写调度后需复测） | 历史版本中带 `preKeys` 的后续规则容易绕过部分 `actionCd`/`actionDelay` 约束，多步「先滑后点」或「先点后滑」规则需特别留意防连触与实机验证。 |
| **7. 坐标表达式用了 `v1.12`/旧文档语法导致整组规则在 `v1.13+` 直接报废** | **源码已证实** | 表达式内出现 `^`、`**`、`min/max/clamp`、`.5`、`2.`、隐式乘法或 `Position` 里写了 `null` 键，在 `v1.13.0+` 会触发 `RuleGroupCompilation` 失败，**整个规则组所有规则全部不可匹配**且 `/api/appendRules` 直接拒收。 |

---

## 五、与当前代码库现状的偏差对照（供后续设计与实现票参考）

逐项核对本仓库现有代码后，发现 **5 处必须修正的偏差**：

1. **[src/lib/gkdRuleValidation.ts](../../src/lib/gkdRuleValidation.ts)（L658-L677）把 `swipeArg.duration` 错校验为可选，且未限制正整数**：当前调用 `checkOptionalInteger(value.duration, ...)`，既允许省略 `duration` 也允许 `0` 或负数；而 GKD 源码要求 `duration` **必填**且运行时 `ContinuousSwipe` 要求 `> 0`。
2. **[src/lib/gkdRuleValidation.ts](../../src/lib/gkdRuleValidation.ts)（L635-L656）对 `Position` 校验过于宽松**：
   - 未校验「水平轴（`left`/`right`/`x`）与垂直轴（`top`/`bottom`/`y`）各至少填一个」；
   - 未拒绝 `null` 值写入 `Position` 或 `swipeArg.end`（在 GKD `RawSubscriptionParser` 中会导致解析报错或 `"null"` 未知变量报错）；
   - 未校验坐标表达式语法、变量白名单与禁止函数/运算符（如 `^`、`min()`、`.5`），导致前端放行但 `/api/appendRules` 被 GKD 拒收；
   - 未拦截 `action: "swipe"` 缺失 `swipeArg`，也未提醒同时存在 `position` + `swipeArg` 而无 `action` 时的静默优先级陷阱。
3. **[src/types/ruleDraft.ts](../../src/types/ruleDraft.ts)（L112-L156）尚未声明 `position` 与 `swipeArg` 类型**：当前仅在 `testSubscription.ts` 中通过 `Record<string, unknown>` 透传，规则草稿与动作计划（`RuleDraft` / `RuleActionPlan`）缺少强类型建模。
4. **[src/lib/testSubscription.ts](../../src/lib/testSubscription.ts) 序列化风险**：`ruleFingerprint` 里使用 `?? null` 仅用于指纹对比尚可，但后续若将 `swipeArg` / `Position` 序列化发往 `/api/updateSubscription` 或导出 JSON5，**务必剥离所有 `undefined`/`null` 键**（尤其是 `swipeArg.end` 与 `Position` 未用键），避免踩中 GKD `JsonNull` 陷阱。
5. **AI Prompt 与文档护栏**：若后续引入 AI 生成滑动规则，提示词必须明确禁令——禁止 `^`/`**`/`min`/`max`/`clamp`/`.5`，强制输出 `action: "swipe"` + 必填正整数 `duration` + 完整双轴 `start`（与可选非空 `end`）+ `[visibleToUser=true]`。

---

## 六、参考来源索引

1. GKD `v1.12.0-beta.1` / `v1.12.0-beta.2` / `v1.12.0` / `v1.13.0` / `v1.13.2` Releases：<https://github.com/gkd-kit/gkd/releases>
2. GKD 官方规则坐标表达式规范（`docs/rule-expressions.md`）：<https://github.com/gkd-kit/gkd/blob/main/docs/rule-expressions.md>
3. GKD 源码 — `RawSubscription.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscription.kt>
4. GKD 源码 — `RawSubscriptionParser.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RawSubscriptionParser.kt>
5. GKD 源码 — `RulePositionCompilation.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RulePositionCompilation.kt>
6. GKD 源码 — `RuleExpression.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RuleExpression.kt>
7. GKD 源码 — `RuleGroupCompilation.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/subscription/RuleGroupCompilation.kt>
8. GKD 源码 — `ActionPerformer.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/ActionPerformer.kt>
9. GKD 源码 — `ContinuousSwipe.kt` / `A11yGestures.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/matching/action/ContinuousSwipe.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/action/A11yGestures.kt>
10. GKD 源码 — `AndroidMatchHost.kt` / `RuleExecutionParameters.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/matching/AndroidMatchHost.kt>、<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/rule/RuleExecutionParameters.kt>
11. GKD 源码 — `InspectionServer.kt` / `SubscriptionRoutes.kt` / `ManualAction.kt` / `DebugService.kt` / `JsonUtils.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/commonMain/kotlin/li/gkd/app/network/inspection/InspectionServer.kt>
12. GKD 源码 — `ScreenUtils.kt`：<https://github.com/gkd-kit/gkd/blob/main/gkd-app/src/androidMain/kotlin/li/gkd/app/util/ScreenUtils.kt>
13. GKD 测试 — `PositionValidationTest.kt` / `CoordinateActionFailureTest.kt` / `RawSubscriptionParseTest.kt` / `RuleExpressionCompatibilityTest.kt`：<https://github.com/gkd-kit/gkd/tree/main/gkd-app/src/jvmTest/kotlin/li/gkd/app/subscription>
14. GKD API 类型定义（`gkd-kit/docs`）：<https://github.com/gkd-kit/docs/blob/main/gkd-api/src/index.ts>
15. GKD Issues：`#1329` (<https://github.com/gkd-kit/gkd/issues/1329>)、`#1334` (<https://github.com/gkd-kit/gkd/issues/1334>)、`#1552` (<https://github.com/gkd-kit/gkd/issues/1552>)、`#733` (<https://github.com/gkd-kit/gkd/issues/733>)
16. 社区订阅一手规则：`AIsouler/gkd-subscription` (<https://github.com/AIsouler/gkd-subscription>)、`Lin-arm/GKD_subscription` (<https://github.com/Lin-arm/GKD_subscription>)、`Lin-arm/gkd-Rules` (<https://github.com/Lin-arm/gkd-Rules>)、`iz123456/hongguo-manhua-ad-skip` (<https://github.com/iz123456/hongguo-manhua-ad-skip>)、`azad4ever2nd/subscription` (<https://github.com/azad4ever2nd/subscription>)
