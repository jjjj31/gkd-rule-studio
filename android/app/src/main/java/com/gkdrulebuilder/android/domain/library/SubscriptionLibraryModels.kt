package com.gkdrulebuilder.android.domain.library

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

const val LIBRARY_SOURCES_KEY = "gkd-rule-studio-library-sources"
const val LIBRARY_IMPORTS_KEY = "gkd-rule-studio-library-imports"
const val OFFICIAL_GKD_PACKAGE_ID = "li.songe.gkd"
const val LIBRARY_TEST_CONTROL_KEY = "library"

/** 新版官方包名与历史 stable / beta 记录都视为官方 GKD 导入目标。 */
fun isOfficialGkdImportTarget(targetPackage: String): Boolean =
    targetPackage == OFFICIAL_GKD_PACKAGE_ID ||
        targetPackage == "beta" ||
        targetPackage == "stable"

/** 订阅源中的应用条目：规则组保留原始 JSON，由 [inspectLibraryGroup] 按需校验和归一化。 */
data class LibraryApp(
    val id: String,
    val name: String? = null,
    val groups: List<JsonElement> = emptyList(),
    val raw: JsonObject,
)

/** 已通过 [parseLibrarySubscription] 校验的订阅数据（保留全部原始字段）。 */
data class LibrarySubscription(
    val id: Long,
    val name: String,
    val version: Long,
    val author: String? = null,
    val apps: List<LibraryApp> = emptyList(),
    val raw: JsonObject,
)

/** 本地缓存的订阅来源。 */
data class LibrarySource(
    val url: String,
    val refreshedAt: Long,
    val subscription: LibrarySubscription,
    val error: String? = null,
)

/** 应用搜索结果：同一包名跨来源合并统计，保留各来源提供的名称。 */
data class LibraryAppSummary(
    val id: String,
    val name: String,
    val names: Set<String> = emptySet(),
    val sourceCount: Int = 0,
    val groupCount: Int = 0,
)

/** 规则组校验结果：失败时 [group] 为空，[name] 仍尽量给出可读名称。 */
data class LibraryGroupInspected(
    val name: String,
    val group: SubscriptionGroup? = null,
    val error: String? = null,
    val hasPosition: Boolean = false,
    val legacyGroupLevelCoordFields: List<String> = emptyList(),
    val compatibilityWarnings: List<String> = emptyList(),
)

data class SubscriptionRule(
    val raw: JsonObject,
)

data class SubscriptionGroup(
    val key: Int,
    val name: String,
    val desc: String? = null,
    val enable: Boolean? = null,
    val rules: List<SubscriptionRule> = emptyList(),
    val raw: JsonObject,
)

/** 单个完整规则组对应的应用片段：只包含这一组，并保留未知扩展字段。 */
data class SubscriptionApp(
    val id: String,
    val name: String,
    val groups: List<SubscriptionGroup> = emptyList(),
    val raw: JsonObject,
) {
    fun toRawJson(): JsonObject = raw
}

/** 用户从某个订阅来源选中的一个独立规则组。 */
data class LibrarySelection(
    val id: String,
    val sourceUrl: String,
    val subscriptionId: Long,
    val subscriptionName: String,
    val version: Long,
    val app: SubscriptionApp,
)

/** 已写入 GKD 本地规则的固定副本记录。 */
data class LibraryImportRecord(
    val id: String,
    val sourceUrl: String,
    val subscriptionId: Long,
    val subscriptionName: String,
    val version: Long,
    val app: SubscriptionApp,
    val importedAt: Long,
    val deviceOrigin: String,
    val targetPackage: String,
    val submittedApp: SubscriptionApp,
    val complete: Boolean? = null,
)
