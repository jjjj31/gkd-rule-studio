package com.gkdrulebuilder.android.nativeui.extras

/**
 * 面向官方 GKD 1.13+ 与 `@gkd-kit/selector 0.6.1` 的结构化支持能力速查数据。
 * 精确对齐 `src/lib/gkdCapabilities.ts`，供「GKD 支持能力速查」抽屉渲染与单元测试校验。
 */

data class GkdCapabilitiesMeta(
    val gkdVersion: String,
    val selectorVersion: String,
)

data class GkdActionCapability(
    val key: String,
    val label: String,
)

data class GkdTextMatchCapability(
    val operator: String,
    val label: String,
    val fastQuerySupported: Boolean,
)

data class GkdAttributeOperatorCapability(
    val operator: String,
    val label: String,
)

val GKD_CAPABILITIES_META = GkdCapabilitiesMeta(
    gkdVersion = "1.13+",
    selectorVersion = "0.6.1",
)

/** 官方 GKD 1.13+ 支持的 9 种规则动作 */
val GKD_ACTIONS: List<GkdActionCapability> = listOf(
    GkdActionCapability("click", "点击"),
    GkdActionCapability("clickNode", "点击节点"),
    GkdActionCapability("clickCenter", "点击中心坐标"),
    GkdActionCapability("longClick", "长按"),
    GkdActionCapability("longClickNode", "长按节点"),
    GkdActionCapability("longClickCenter", "长按中心坐标"),
    GkdActionCapability("back", "返回"),
    GkdActionCapability("swipe", "滑动"),
    GkdActionCapability("none", "仅匹配（不动作）"),
)

/** `@gkd-kit/selector 0.6.1` 选择器文本匹配形式（6 种） */
val GKD_TEXT_MATCH_FORMS: List<GkdTextMatchCapability> = listOf(
    GkdTextMatchCapability("=", "完整", true),
    GkdTextMatchCapability("^=", "仅开头", true),
    GkdTextMatchCapability("$=", "仅结尾", true),
    GkdTextMatchCapability("^= + $=", "前后缀组合", true),
    GkdTextMatchCapability("*=", "包含", true),
    GkdTextMatchCapability("~=", "正则（不支持 fastQuery）", false),
)

/** `@gkd-kit/selector 0.6.1` 属性操作符（14 个） */
val GKD_ATTRIBUTE_OPERATORS: List<GkdAttributeOperatorCapability> = listOf(
    GkdAttributeOperatorCapability("=", "等于"),
    GkdAttributeOperatorCapability("!=", "不等于"),
    GkdAttributeOperatorCapability(">", "大于"),
    GkdAttributeOperatorCapability(">=", "大于等于"),
    GkdAttributeOperatorCapability("<", "小于"),
    GkdAttributeOperatorCapability("<=", "小于等于"),
    GkdAttributeOperatorCapability("^=", "以…开头"),
    GkdAttributeOperatorCapability("!^=", "不以…开头"),
    GkdAttributeOperatorCapability("*=", "包含…"),
    GkdAttributeOperatorCapability("!*=", "不包含…"),
    GkdAttributeOperatorCapability("$=", "以…结尾"),
    GkdAttributeOperatorCapability("!$=", "不以…结尾"),
    GkdAttributeOperatorCapability("~=", "正则匹配"),
    GkdAttributeOperatorCapability("!~=", "不匹配正则"),
)

object GkdCapabilitiesData {
    val meta: GkdCapabilitiesMeta get() = GKD_CAPABILITIES_META
    val actions: List<GkdActionCapability> get() = GKD_ACTIONS
    val textMatchForms: List<GkdTextMatchCapability> get() = GKD_TEXT_MATCH_FORMS
    val attributeOperators: List<GkdAttributeOperatorCapability> get() = GKD_ATTRIBUTE_OPERATORS
}
