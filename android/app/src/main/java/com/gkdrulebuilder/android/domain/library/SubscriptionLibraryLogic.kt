package com.gkdrulebuilder.android.domain.library

import com.gkdrulebuilder.android.domain.flow.parseJson5Value
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.StringOrList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.IDN
import java.net.URI
import java.text.Collator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
private val HTML_PREFIX = Regex("^\\s*<")
private val LEGACY_GROUP_COORD_FIELDS = listOf("action", "position", "swipeArg")
private val HORIZONTAL_POSITION_KEYS = listOf("left", "right", "x")
private val VERTICAL_POSITION_KEYS = listOf("top", "bottom", "y")

private val URL_INVALID_MESSAGE = "请输入完整的 HTTP(S) 订阅文件链接"
private val URL_CREDENTIAL_MESSAGE = "请使用不含登录凭据的 HTTP(S) 订阅文件链接"
private val GITHUB_PAGE_MESSAGE = "这是 GitHub 网页，请提供订阅 JSON/JSON5 文件的原始链接"
private const val SUBSCRIPTION_FIELDS_MESSAGE = "订阅需要有效的 id、name 和 version"
private const val SUBSCRIPTION_APP_MESSAGE = "应用规则需要包名 id 和 groups 数组"
private const val RULE_REFERENCE_TYPE_MESSAGE = "规则引用必须是整数或整数数组"

/**
 * 校验并规范化订阅链接：仅允许不含登录凭据的 HTTP(S) 链接，拒绝 GitHub 网页地址，
 * 去掉 hash 并归一化协议、主机名与默认端口。
 */
fun normalizeSubscriptionUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) throw IllegalArgumentException(URL_INVALID_MESSAGE)
    val uri = try {
        URI(trimmed)
    } catch (_: Exception) {
        throw IllegalArgumentException(URL_INVALID_MESSAGE)
    }
    val rawScheme = uri.scheme ?: throw IllegalArgumentException(URL_INVALID_MESSAGE)
    val scheme = rawScheme.lowercase(Locale.ROOT)
    if (
        (scheme != "http" && scheme != "https") ||
        !uri.rawUserInfo.isNullOrEmpty()
    ) {
        throw IllegalArgumentException(URL_CREDENTIAL_MESSAGE)
    }
    val rawAuthority = uri.rawAuthority ?: throw IllegalArgumentException(URL_INVALID_MESSAGE)
    if (uri.rawUserInfo.isNullOrEmpty() && rawAuthority.substringBefore('@', "").isNotEmpty()) {
        throw IllegalArgumentException(URL_CREDENTIAL_MESSAGE)
    }

    val uriHost = uri.host
    val hostRaw: String
    var port: Int? = null
    if (!uriHost.isNullOrEmpty()) {
        hostRaw = uriHost
        port = uri.port.takeIf { it >= 0 }
    } else {
        val authority = rawAuthority.substringAfterLast('@')
        val (parsedHost, parsedPort) = splitAuthorityHostAndPort(authority)
        hostRaw = parsedHost
        port = parsedPort
    }
    if (hostRaw.isEmpty()) throw IllegalArgumentException(URL_INVALID_MESSAGE)
    if (port != null && port !in 0..65535) throw IllegalArgumentException(URL_INVALID_MESSAGE)

    val host = if (hostRaw.startsWith("[")) {
        hostRaw.lowercase(Locale.ROOT)
    } else {
        val ascii = runCatching { IDN.toASCII(hostRaw) }.getOrDefault(hostRaw)
        ascii.lowercase(Locale.ROOT)
    }
    val isDefaultPort = (scheme == "https" && port == 443) || (scheme == "http" && port == 80)
    val portPart = if (port != null && !isDefaultPort) ":$port" else ""
    val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    val normalized = "$scheme://$host$portPart$path$query"

    if (host == "github.com" && !path.contains("/raw/")) {
        throw IllegalArgumentException(GITHUB_PAGE_MESSAGE)
    }
    return normalized
}

private fun splitAuthorityHostAndPort(authority: String): Pair<String, Int?> {
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        if (close < 0) throw IllegalArgumentException(URL_INVALID_MESSAGE)
        val host = authority.substring(0, close + 1)
        val rest = authority.substring(close + 1)
        if (rest.isEmpty()) return host to null
        if (!rest.startsWith(":")) throw IllegalArgumentException(URL_INVALID_MESSAGE)
        val portText = rest.substring(1)
        if (portText.isEmpty()) return host to null
        val port = portText.toIntOrNull() ?: throw IllegalArgumentException(URL_INVALID_MESSAGE)
        return host to port
    }
    val colon = authority.indexOf(':')
    if (colon < 0) return authority to null
    val host = authority.substring(0, colon)
    val portText = authority.substring(colon + 1)
    if (portText.isEmpty()) return host to null
    val port = portText.toIntOrNull() ?: throw IllegalArgumentException(URL_INVALID_MESSAGE)
    return host to port
}

/** 解析 JSON / JSON5 订阅源，校验顶层字段与每个应用的包名、规则组结构。 */
fun parseLibrarySubscription(text: String): LibrarySubscription {
    if (HTML_PREFIX.containsMatchIn(text)) {
        throw IllegalArgumentException("收到的是网页，请提供订阅 JSON/JSON5 文件链接")
    }
    val value = try {
        parseJson5Value(text)
    } catch (_: Exception) {
        throw IllegalArgumentException("订阅不是有效的 JSON/JSON5，请检查文件链接")
    }
    return validateLibrarySubscription(value)
}

internal fun validateLibrarySubscription(value: JsonElement): LibrarySubscription {
    val obj = value as? JsonObject
        ?: throw IllegalArgumentException(SUBSCRIPTION_FIELDS_MESSAGE)
    val id = libraryIntegerLongOrNull(obj["id"])?.takeIf { it >= 0 }
        ?: throw IllegalArgumentException(SUBSCRIPTION_FIELDS_MESSAGE)
    val name = obj.libraryString("name")?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException(SUBSCRIPTION_FIELDS_MESSAGE)
    val version = libraryIntegerLongOrNull(obj["version"])
        ?: throw IllegalArgumentException(SUBSCRIPTION_FIELDS_MESSAGE)

    val appsElement = obj["apps"]
    if (appsElement != null && appsElement !is JsonArray) {
        throw IllegalArgumentException("订阅的 apps 必须是数组")
    }
    if (obj.containsKey("author") && obj.libraryString("author") == null) {
        throw IllegalArgumentException("订阅的 author 必须是文字")
    }

    val seenIds = HashSet<String>()
    val apps = ArrayList<LibraryApp>()
    if (appsElement is JsonArray) {
        for (element in appsElement) {
            val appObj = element as? JsonObject
                ?: throw IllegalArgumentException(SUBSCRIPTION_APP_MESSAGE)
            val appId = appObj.libraryString("id")?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException(SUBSCRIPTION_APP_MESSAGE)
            val groups = appObj["groups"] as? JsonArray
                ?: throw IllegalArgumentException(SUBSCRIPTION_APP_MESSAGE)
            if (appObj.containsKey("name") && appObj.libraryString("name") == null) {
                throw IllegalArgumentException("应用 $appId 的 name 必须是文字")
            }
            if (!seenIds.add(appId)) {
                throw IllegalArgumentException("订阅中存在重复应用包名：$appId")
            }
            apps.add(
                LibraryApp(
                    id = appId,
                    name = appObj.libraryString("name"),
                    groups = groups.toList(),
                    raw = appObj,
                ),
            )
        }
    }
    assertFiniteJson(obj)
    val raw = LinkedHashMap(obj).apply {
        put("apps", JsonArray(apps.map { it.raw }))
    }
    return LibrarySubscription(
        id = id,
        name = name,
        version = version,
        author = obj.libraryString("author"),
        apps = apps,
        raw = JsonObject(raw),
    )
}

private fun assertFiniteJson(value: JsonElement?) {
    when (value) {
        is JsonObject -> value.values.forEach(::assertFiniteJson)
        is JsonArray -> value.forEach(::assertFiniteJson)
        is JsonPrimitive -> {
            if (value is JsonNull || value.isString) return
            val text = value.content
            if (text == "true" || text == "false") return
            val number = text.toDoubleOrNull() ?: return
            if (!number.isFinite()) {
                throw IllegalArgumentException("订阅包含无法传给 GKD 的非有限数值")
            }
        }
        null -> Unit
    }
}

/**
 * 按包名聚合并搜索应用：应用名与包名都参与子串匹配，忽略大小写和首尾空白。
 * 原文精确匹配名称的条目优先，其次按中文名称排序。
 */
fun searchLibraryApps(sources: List<LibrarySource>, input: String): List<LibraryAppSummary> {
    val rawQuery = input.trim()
    val query = rawQuery.lowercase(Locale.ROOT)

    class Aggregate(
        val id: String,
        var name: String,
        val names: LinkedHashSet<String>,
        var sourceCount: Int,
        var groupCount: Int,
    )

    val byId = LinkedHashMap<String, Aggregate>()
    for (source in sources) {
        for (app in source.subscription.apps) {
            val name = app.name?.takeIf { it.isNotEmpty() } ?: app.id
            val item = byId.getOrPut(app.id) {
                Aggregate(
                    id = app.id,
                    name = name,
                    names = LinkedHashSet(),
                    sourceCount = 0,
                    groupCount = 0,
                )
            }
            item.names.add(name)
            item.sourceCount += 1
            item.groupCount += app.groups.size
        }
    }

    val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
    return byId.values
        .filter { item ->
            item.id.lowercase(Locale.ROOT).contains(query) ||
                item.names.any { it.lowercase(Locale.ROOT).contains(query) }
        }
        .sortedWith { a, b ->
            val aExact = rawQuery in a.names
            val bExact = rawQuery in b.names
            when {
                aExact && !bExact -> -1
                !aExact && bExact -> 1
                else -> collator.compare(a.name, b.name)
            }
        }
        .map { item ->
            LibraryAppSummary(
                id = item.id,
                name = item.name,
                names = item.names.toSet(),
                sourceCount = item.sourceCount,
                groupCount = item.groupCount,
            )
        }
}

/**
 * 校验单个规则组是否可独立交付：
 * 结构、选择器、key 引用必须完整；跨组依赖与重复 key 会被拒绝并给出可读原因。
 */
fun inspectLibraryGroup(raw: JsonElement?): LibraryGroupInspected {
    val fallbackName = (raw as? JsonObject)?.libraryString("name") ?: "无法识别的规则组"
    return try {
        val obj = raw as? JsonObject
            ?: throw IllegalArgumentException("规则组缺少有效的 key 或名称")
        val key = libraryIntOrNullValue(obj["key"])
        val name = obj.libraryString("name")
        if (key == null || name == null || name.isBlank()) {
            throw IllegalArgumentException("规则组缺少有效的 key 或名称")
        }
        if (obj.containsKey("enable") && libraryBooleanOrNull(obj["enable"]) == null) {
            throw IllegalArgumentException("enable 必须是布尔值")
        }
        if (obj.containsKey("desc") && obj.libraryString("desc") == null) {
            throw IllegalArgumentException("desc 必须是文字")
        }
        val rulesElement = obj["rules"] ?: throw IllegalArgumentException("规则组缺少 rules")
        val rawRules: List<JsonElement> = when (rulesElement) {
            is JsonArray -> rulesElement.toList()
            else -> listOf(rulesElement)
        }
        val normalizedRules = rawRules.map(::normalizeLibraryRule)
        if (normalizedRules.isEmpty()) {
            throw IllegalArgumentException("规则组没有规则")
        }

        val ruleKeys = HashSet<Int>()
        for (rule in normalizedRules) {
            if (!rule.containsKey("key")) continue
            val ruleKey = libraryIntOrNullValue(rule["key"])
                ?: throw IllegalArgumentException("规则 key 必须是整数")
            if (!ruleKeys.add(ruleKey)) {
                throw IllegalArgumentException("规则 key 重复：$ruleKey")
            }
        }

        if (obj.containsKey("scopeKeys")) {
            val externalKeys = integerArray(obj["scopeKeys"]).filter { it != key }
            if (externalKeys.isNotEmpty()) {
                throw IllegalArgumentException(
                    "依赖其他规则组（key：${externalKeys.joinToString("、")}），第一版仅支持独立规则组",
                )
            }
        }

        val propsList = ArrayList<JsonObject>(normalizedRules.size + 1)
        propsList.add(obj)
        propsList.addAll(normalizedRules)
        for (props in propsList) {
            for (field in listOf("actionCdKey", "actionMaximumKey")) {
                if (props.containsKey(field) && libraryIntOrNullValue(props[field]) == null) {
                    throw IllegalArgumentException("$field 必须是整数")
                }
            }
            val references = ArrayList<Int>()
            if (props.containsKey("preKeys")) references.addAll(integerArray(props["preKeys"]))
            if (props.containsKey("actionCdKey")) references.addAll(integerArray(props["actionCdKey"]))
            if (props.containsKey("actionMaximumKey")) references.addAll(integerArray(props["actionMaximumKey"]))
            val missing = LinkedHashSet<Int>()
            for (reference in references) {
                if (reference !in ruleKeys) missing.add(reference)
            }
            if (missing.isNotEmpty()) {
                throw IllegalArgumentException(
                    "规则引用缺失（key：${missing.joinToString("、")}），无法独立交付",
                )
            }
        }

        val normalizedRaw = LinkedHashMap(obj).apply {
            put("key", JsonPrimitive(key))
            put("name", JsonPrimitive(name))
            put("rules", JsonArray(normalizedRules))
        }
        val normalizedObject = JsonObject(normalizedRaw)
        val legacyGroupLevelCoordFields = LEGACY_GROUP_COORD_FIELDS.filter { field ->
            val value = obj[field]
            value != null && value !is JsonNull
        }
        val compatibilityWarnings = if (legacyGroupLevelCoordFields.isNotEmpty()) {
            listOf(
                "规则组级包含历史字段（${legacyGroupLevelCoordFields.joinToString("、")}）：" +
                    "GKD v1.13.2 会静默丢弃规则组级该字段，载入编辑或修复时建议下沉迁移至各子规则级。",
            )
        } else {
            emptyList()
        }
        val hasPosition = hasValidPositionValue(obj["position"]) ||
            normalizedRules.any { ruleObj -> hasValidPositionValue(ruleObj["position"]) }
        LibraryGroupInspected(
            name = name,
            group = SubscriptionGroup(
                key = key,
                name = name,
                desc = obj.libraryString("desc"),
                enable = libraryBooleanOrNull(obj["enable"]),
                rules = normalizedRules.map { SubscriptionRule(it) },
                raw = normalizedObject,
            ),
            hasPosition = hasPosition,
            legacyGroupLevelCoordFields = legacyGroupLevelCoordFields,
            compatibilityWarnings = compatibilityWarnings,
        )
    } catch (e: Exception) {
        LibraryGroupInspected(
            name = fallbackName,
            error = e.message?.takeIf { it.isNotBlank() } ?: "规则组结构不支持",
            hasPosition = false,
            legacyGroupLevelCoordFields = emptyList(),
            compatibilityWarnings = emptyList(),
        )
    }
}

/**
 * 纯函数迁移工具：无损将规则组级历史 `action` / `position` / `swipeArg` 下沉到每条
 * 未显式声明对应字段的子规则中，并删除组级上的这三个键；不修改原对象。
 * 保持规则库原始缓存与只读预览原样透传，仅在载入编辑或显式修复时调用。
 */
fun migrateLegacyGroupCoordsToRules(group: SubscriptionGroup): SubscriptionGroup {
    val rawGroup = group.raw
    val groupAction = rawGroup["action"]?.takeUnless { it is JsonNull }
    val groupPosition = rawGroup["position"]?.takeUnless { it is JsonNull }
    val groupSwipeArg = rawGroup["swipeArg"]?.takeUnless { it is JsonNull }

    val migratedRuleObjects = group.rules.map { rule ->
        val nextRule = LinkedHashMap<String, JsonElement>(rule.raw)
        val hasOwnAction = nextRule["action"] != null && nextRule["action"] !is JsonNull
        val hasOwnPosition = nextRule["position"] != null && nextRule["position"] !is JsonNull
        val hasOwnSwipeArg = nextRule["swipeArg"] != null && nextRule["swipeArg"] !is JsonNull

        if (!hasOwnAction && groupAction != null) {
            nextRule["action"] = groupAction
        }

        val effectiveAction = (nextRule["action"] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull && it.isString }
            ?.content
        if (
            !hasOwnPosition &&
            groupPosition != null &&
            !hasOwnSwipeArg &&
            effectiveAction != "swipe"
        ) {
            nextRule["position"] = groupPosition
        }

        val hasPositionAfterSink =
            nextRule["position"] != null && nextRule["position"] !is JsonNull
        if (
            !hasOwnSwipeArg &&
            groupSwipeArg != null &&
            !hasPositionAfterSink &&
            effectiveAction == "swipe"
        ) {
            nextRule["swipeArg"] = groupSwipeArg
        }

        JsonObject(nextRule)
    }

    val nextGroupRaw = LinkedHashMap<String, JsonElement>(rawGroup).apply {
        remove("action")
        remove("position")
        remove("swipeArg")
        put("rules", JsonArray(migratedRuleObjects))
    }

    return group.copy(
        rules = migratedRuleObjects.map { SubscriptionRule(it) },
        raw = JsonObject(nextGroupRaw),
    )
}

private fun hasValidPositionCoord(element: JsonElement?): Boolean {
    val primitive = element as? JsonPrimitive ?: return false
    if (primitive is JsonNull) return false
    if (primitive.isString) return primitive.content.isNotBlank()
    if (primitive.content == "true" || primitive.content == "false") return false
    val number = primitive.content.toDoubleOrNull() ?: return false
    return number.isFinite()
}

private fun hasValidPositionValue(element: JsonElement?): Boolean {
    val obj = element as? JsonObject ?: return false
    val hasHorizontal = HORIZONTAL_POSITION_KEYS.any { key -> hasValidPositionCoord(obj[key]) }
    val hasVertical = VERTICAL_POSITION_KEYS.any { key -> hasValidPositionCoord(obj[key]) }
    return hasHorizontal && hasVertical
}

private fun normalizeLibraryRule(value: JsonElement?): JsonObject {
    val rule: JsonObject = when {
        value is JsonPrimitive && value !is JsonNull && value.isString ->
            JsonObject(linkedMapOf("matches" to JsonPrimitive(value.content)))

        value is JsonObject -> JsonObject(LinkedHashMap(value))
        else -> JsonObject(emptyMap())
    }
    if (rule.containsKey("key") && libraryIntOrNullValue(rule["key"]) == null) {
        throw IllegalArgumentException("规则 key 必须是整数")
    }
    for (field in listOf("matches", "anyMatches", "excludeMatches", "excludeAllMatches")) {
        if (!rule.containsKey(field)) continue
        val selectors = rule[field]
        val valid = (
            selectors is JsonPrimitive && selectors !is JsonNull && selectors.isString &&
                selectors.content.isNotBlank()
            ) || (
            selectors is JsonArray && selectors.all { element ->
                element is JsonPrimitive && element !is JsonNull &&
                    element.isString && element.content.isNotBlank()
            }
            )
        if (!valid) throw IllegalArgumentException("$field 必须是选择器文字或数组")
    }
    if (!rule.containsKey("matches") && !rule.containsKey("anyMatches")) {
        throw IllegalArgumentException("规则缺少 matches 或 anyMatches")
    }
    for (field in listOf("preKeys", "actionCdKey", "actionMaximumKey")) {
        if (rule.containsKey(field)) integerArray(rule[field])
    }
    return rule
}

private fun integerArray(value: JsonElement?): List<Int> {
    val values = if (value is JsonArray) value.toList() else listOf(value)
    val result = ArrayList<Int>(values.size)
    for (element in values) {
        val parsed = libraryIntOrNullValue(element)
            ?: throw IllegalArgumentException(RULE_REFERENCE_TYPE_MESSAGE)
        result.add(parsed)
    }
    return result
}

/** 从来源中选择一个完整规则组，生成不可变的交付片段（不修改原缓存）。 */
fun selectLibraryGroup(source: LibrarySource, app: LibraryApp, index: Int): LibrarySelection {
    val inspected = inspectLibraryGroup(app.groups.getOrNull(index))
    val group = inspected.group
        ?: throw IllegalArgumentException(inspected.error ?: "规则组结构不支持")
    val duplicateKey = app.groups.withIndex().any { (groupIndex, raw) ->
        groupIndex != index &&
            raw is JsonObject &&
            libraryIntOrNullValue(raw["key"]) == group.key
    }
    if (duplicateKey) {
        throw IllegalArgumentException("同一应用中的规则组 key 重复：${group.key}")
    }
    val id = JsonArray(
        listOf(
            JsonPrimitive(source.url),
            JsonPrimitive(app.id),
            JsonPrimitive(group.key),
        ),
    ).toString()
    val resolvedName = app.name?.takeIf { it.isNotEmpty() } ?: app.id
    val selectedRaw = LinkedHashMap(app.raw).apply {
        put("name", JsonPrimitive(resolvedName))
        put("groups", JsonArray(listOf(group.raw)))
    }
    val selectedApp = SubscriptionApp(
        id = app.id,
        name = resolvedName,
        groups = listOf(group),
        raw = JsonObject(selectedRaw),
    )
    return LibrarySelection(
        id = id,
        sourceUrl = source.url,
        subscriptionId = source.subscription.id,
        subscriptionName = source.subscription.name,
        version = source.subscription.version,
        app = selectedApp,
    )
}

/** 复制时保持选择结果不可变；返回同一份应用片段。 */
fun prepareLibraryAppend(selection: LibrarySelection): SubscriptionApp = selection.app

/** 生成可粘贴到 GKD 的 JSON5 文本：首行为来源注释，正文保留全部原始字段。 */
fun stringifyLibrarySelection(selection: LibrarySelection): String {
    val attribution = JsonObject(
        linkedMapOf(
            "来源" to JsonPrimitive(selection.subscriptionName),
            "版本" to JsonPrimitive(selection.version),
            "链接" to JsonPrimitive(selection.sourceUrl),
        ),
    )
    return "// ${stringifyJson5(attribution, pretty = false)}\n" +
        stringifyJson5(selection.app.raw, pretty = true)
}

/** 格式化任意规则库 JSON（用于详情页“查看规则原文”）。 */
fun stringifyLibraryJson(value: JsonElement): String = stringifyJson5(value, pretty = true)

/** 内容去重标识：来源/应用/组标识 + 稳定排序后的完整应用内容。 */
fun libraryContentKey(selection: LibrarySelection): String =
    libraryContentKey(selection.id, selection.app)

fun libraryContentKey(record: LibraryImportRecord): String =
    libraryContentKey(record.id, record.app)

fun libraryContentKey(id: String, app: SubscriptionApp): String =
    "$id\n${stringifyJson5(app.raw, pretty = false, sortKeys = true)}"

/** 把完整规则组转换为原生规则草稿，供 GKD 本地规则导入与临时测试共用。 */
fun prepareLibraryAppRuleDraft(selection: LibrarySelection): AppRuleDraft {
    val app = selection.app
    return AppRuleDraft(
        id = app.id,
        name = app.name,
        groups = app.groups.map(::toAppRuleGroupDraft),
    )
}

/** 合并一次成功刷新：同一链接保留原位置并替换内容，新链接追加；订阅 id 变化会被拒绝。 */
fun mergeRefreshedLibrarySource(
    sources: List<LibrarySource>,
    url: String,
    subscription: LibrarySubscription,
    refreshedAt: Long,
): List<LibrarySource> {
    val previous = sources.firstOrNull { it.url == url }
    if (previous != null && previous.subscription.id != subscription.id) {
        throw IllegalArgumentException("刷新返回了不同的订阅 id，已保留原数据；请作为新来源添加")
    }
    val next = LibrarySource(
        url = url,
        refreshedAt = refreshedAt,
        subscription = subscription,
        error = null,
    )
    return if (previous != null) {
        sources.map { source -> if (source.url == url) next else source }
    } else {
        sources + next
    }
}

/** 刷新失败时只给对应来源记录错误，保留原有订阅内容与版本。 */
fun withSourceError(sources: List<LibrarySource>, url: String, error: String?): List<LibrarySource> =
    sources.map { source ->
        if (source.url == url) source.copy(error = error) else source
    }

private fun toAppRuleGroupDraft(group: SubscriptionGroup): AppRuleGroupDraft {
    val raw = group.raw
    return AppRuleGroupDraft(
        key = group.key,
        name = group.name,
        desc = raw.libraryString("desc"),
        fastQuery = raw.libraryBool("fastQuery"),
        enable = raw.libraryBool("enable"),
        activityIds = raw.libraryStringOrList("activityIds"),
        excludeActivityIds = raw.libraryStringOrList("excludeActivityIds"),
        versionCodes = raw.libraryIntList("versionCodes"),
        excludeVersionCodes = raw.libraryIntList("excludeVersionCodes"),
        versionNames = raw.libraryStringList("versionNames"),
        excludeVersionNames = raw.libraryStringList("excludeVersionNames"),
        versionCode = raw.libraryRawOrNull("versionCode"),
        versionName = raw.libraryRawOrNull("versionName"),
        matchTime = raw.libraryInt("matchTime"),
        actionMaximum = raw.libraryInt("actionMaximum"),
        actionCd = raw.libraryInt("actionCd"),
        cd = raw.libraryInt("cd"),
        actionDelay = raw.libraryInt("actionDelay"),
        delay = raw.libraryInt("delay"),
        matchDelay = raw.libraryDouble("matchDelay"),
        forcedTime = raw.libraryInt("forcedTime"),
        matchRoot = raw.libraryBool("matchRoot"),
        resetMatch = raw.libraryString("resetMatch"),
        actionCdKey = raw.keyReferenceString("actionCdKey"),
        actionMaximumKey = raw.keyReferenceString("actionMaximumKey"),
        order = raw.libraryInt("order"),
        snapshotUrls = raw.libraryStringList("snapshotUrls"),
        excludeSnapshotUrls = raw.libraryStringList("excludeSnapshotUrls"),
        exampleUrls = raw.libraryStringList("exampleUrls"),
        priorityTime = raw.libraryInt("priorityTime"),
        priorityActionMaximum = raw.libraryInt("priorityActionMaximum"),
        scopeKeys = raw.libraryIntList("scopeKeys"),
        ignoreGlobalGroupMatch = raw.libraryBool("ignoreGlobalGroupMatch"),
        action = raw.libraryString("action"),
        swipeArg = (raw["swipeArg"] as? JsonObject)?.let(::parseGkdSwipeArg),
        position = (raw["position"] as? JsonObject)?.let(::parseGkdPosition),
        rules = group.rules.map { toRuleDraft(it.raw) },
    )
}

private fun toRuleDraft(raw: JsonObject): RuleDraft = RuleDraft(
    key = raw.libraryInt("key"),
    matches = raw.libraryStringList("matches").orEmpty(),
    name = raw.libraryString("name"),
    preKeys = raw.libraryIntList("preKeys"),
    activityIds = raw.libraryStringOrList("activityIds"),
    excludeActivityIds = raw.libraryStringOrList("excludeActivityIds"),
    anyMatches = raw.libraryStringList("anyMatches"),
    excludeMatches = raw.libraryStringList("excludeMatches"),
    excludeAllMatches = raw.libraryStringList("excludeAllMatches"),
    enable = raw.libraryBool("enable"),
    versionCodes = raw.libraryIntList("versionCodes"),
    excludeVersionCodes = raw.libraryIntList("excludeVersionCodes"),
    versionNames = raw.libraryStringList("versionNames"),
    excludeVersionNames = raw.libraryStringList("excludeVersionNames"),
    versionCode = raw.libraryRawOrNull("versionCode"),
    versionName = raw.libraryRawOrNull("versionName"),
    fastQuery = raw.libraryBool("fastQuery"),
    action = raw.libraryString("action"),
    actionDelay = raw.libraryInt("actionDelay"),
    matchTime = raw.libraryInt("matchTime"),
    actionMaximum = raw.libraryInt("actionMaximum"),
    actionCd = raw.libraryInt("actionCd"),
    cd = raw.libraryInt("cd"),
    delay = raw.libraryInt("delay"),
    matchDelay = raw.libraryDouble("matchDelay"),
    forcedTime = raw.libraryInt("forcedTime"),
    matchRoot = raw.libraryBool("matchRoot"),
    resetMatch = raw.libraryString("resetMatch"),
    actionCdKey = raw.keyReferenceString("actionCdKey"),
    actionMaximumKey = raw.keyReferenceString("actionMaximumKey"),
    order = raw.libraryInt("order"),
    priorityTime = raw.libraryInt("priorityTime"),
    priorityActionMaximum = raw.libraryInt("priorityActionMaximum"),
    snapshotUrls = raw.libraryStringList("snapshotUrls"),
    excludeSnapshotUrls = raw.libraryStringList("excludeSnapshotUrls"),
    exampleUrls = raw.libraryStringList("exampleUrls"),
    swipeArg = (raw["swipeArg"] as? JsonObject)?.let(::parseGkdSwipeArg),
    position = (raw["position"] as? JsonObject)?.let(::parseGkdPosition),
)

private fun parseGkdPosition(obj: JsonObject): GkdPosition {
    fun coordinate(key: String): GkdCoordValue? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        if (primitive.isString) return GkdCoordValue.Text(primitive.content)
        val number = primitive.content.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        return GkdCoordValue.Number(number)
    }
    return GkdPosition(
        left = coordinate("left"),
        top = coordinate("top"),
        right = coordinate("right"),
        bottom = coordinate("bottom"),
        x = coordinate("x"),
        y = coordinate("y"),
    )
}

private fun parseGkdSwipeArg(obj: JsonObject): GkdSwipeArg? {
    val start = (obj["start"] as? JsonObject) ?: return null
    val durationPrimitive = obj["duration"] as? JsonPrimitive ?: return null
    if (durationPrimitive is JsonNull || durationPrimitive.isString) return null
    val duration = durationPrimitive.content.toLongOrNull()
        ?: durationPrimitive.content.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
        ?: return null
    return GkdSwipeArg(
        start = parseGkdPosition(start),
        end = (obj["end"] as? JsonObject)?.let(::parseGkdPosition),
        duration = duration,
    )
}

private fun JsonObject.keyReferenceString(key: String): String? =
    libraryIntOrNullValue(this[key])?.toString()

internal fun libraryIntOrNullValue(element: JsonElement?): Int? {
    val value = libraryIntegerLongOrNull(element) ?: return null
    if (value < Int.MIN_VALUE || value > Int.MAX_VALUE) return null
    return value.toInt()
}

internal fun libraryIntegerLongOrNull(element: JsonElement?): Long? {
    if (element !is JsonPrimitive || element is JsonNull || element.isString) return null
    val content = element.content
    content.toLongOrNull()?.let { value ->
        return if (value >= -MAX_SAFE_INTEGER && value <= MAX_SAFE_INTEGER) value else null
    }
    val number = content.toDoubleOrNull() ?: return null
    if (!number.isFinite() || number != floor(number) || abs(number) > MAX_SAFE_INTEGER.toDouble()) {
        return null
    }
    return number.toLong()
}

internal fun libraryBooleanOrNull(element: JsonElement?): Boolean? {
    if (element !is JsonPrimitive || element is JsonNull || element.isString) return null
    return when (element.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

internal fun libraryFiniteNumberOrNull(element: JsonElement?): Double? {
    if (element !is JsonPrimitive || element is JsonNull || element.isString) return null
    val number = element.content.toDoubleOrNull() ?: return null
    return number.takeIf { it.isFinite() }
}

internal fun JsonObject.libraryString(key: String): String? {
    val element = this[key] ?: return null
    if (element !is JsonPrimitive || element is JsonNull || !element.isString) return null
    return element.content
}

internal fun JsonObject.libraryInt(key: String): Int? = libraryIntOrNullValue(this[key])

internal fun JsonObject.libraryBool(key: String): Boolean? = libraryBooleanOrNull(this[key])

internal fun JsonObject.libraryDouble(key: String): Double? = libraryFiniteNumberOrNull(this[key])

internal fun JsonObject.libraryRawOrNull(key: String): JsonElement? =
    this[key]?.takeUnless { it is JsonNull }

internal fun JsonObject.libraryStringList(key: String): List<String>? {
    val element = this[key] ?: return null
    if (element is JsonNull) return null
    return when (element) {
        is JsonArray -> element.mapNotNull { item ->
            val primitive = item as? JsonPrimitive ?: return@mapNotNull null
            if (primitive !is JsonNull && primitive.isString) primitive.content else null
        }
        is JsonPrimitive -> if (element.isString) listOf(element.content) else null
        else -> null
    }
}

internal fun JsonObject.libraryIntList(key: String): List<Int>? {
    val element = this[key] ?: return null
    if (element is JsonNull) return null
    return when (element) {
        is JsonArray -> {
            val values = ArrayList<Int>(element.size)
            for (item in element) {
                values.add(libraryIntOrNullValue(item) ?: return null)
            }
            values
        }
        else -> libraryIntOrNullValue(element)?.let { listOf(it) }
    }
}

internal fun JsonObject.libraryStringOrList(key: String): StringOrList? {
    val element = this[key] ?: return null
    if (element is JsonNull) return null
    return when (element) {
        is JsonArray -> {
            val values = element.mapNotNull { item ->
                val primitive = item as? JsonPrimitive ?: return@mapNotNull null
                if (primitive !is JsonNull && primitive.isString) primitive.content else null
            }
            StringOrList.from(values)
        }
        is JsonPrimitive -> if (element.isString) StringOrList.Single(element.content) else null
        else -> null
    }
}

private fun stringifyJson5(
    value: JsonElement,
    pretty: Boolean,
    sortKeys: Boolean = false,
): String {
    val builder = StringBuilder()
    appendJson5(builder, value, pretty, sortKeys, 0)
    return builder.toString()
}

private fun appendJson5(
    builder: StringBuilder,
    value: JsonElement,
    pretty: Boolean,
    sortKeys: Boolean,
    level: Int,
) {
    when (value) {
        is JsonNull -> builder.append("null")
        is JsonPrimitive -> {
            if (value.isString) {
                builder.append(quoteJsonString(value.content))
            } else {
                builder.append(value.content)
            }
        }
        is JsonArray -> {
            if (value.isEmpty()) {
                builder.append("[]")
                return
            }
            builder.append('[')
            value.forEachIndexed { index, item ->
                if (pretty) {
                    builder.append('\n')
                    appendIndent(builder, level + 1)
                }
                appendJson5(builder, item, pretty, sortKeys, level + 1)
                if (index < value.size - 1) builder.append(',')
            }
            if (pretty) {
                builder.append('\n')
                appendIndent(builder, level)
            }
            builder.append(']')
        }
        is JsonObject -> {
            if (value.isEmpty()) {
                builder.append("{}")
                return
            }
            val entries = if (sortKeys) value.entries.sortedBy { it.key } else value.entries.toList()
            builder.append('{')
            entries.forEachIndexed { index, (key, item) ->
                if (pretty) {
                    builder.append('\n')
                    appendIndent(builder, level + 1)
                }
                builder.append(quoteJsonString(key))
                builder.append(if (pretty) ": " else ":")
                appendJson5(builder, item, pretty, sortKeys, level + 1)
                if (index < entries.size - 1) builder.append(',')
            }
            if (pretty) {
                builder.append('\n')
                appendIndent(builder, level)
            }
            builder.append('}')
        }
    }
}

private fun appendIndent(builder: StringBuilder, level: Int) {
    repeat(level) { builder.append("  ") }
}

private fun quoteJsonString(value: String): String {
    val builder = StringBuilder(value.length + 2)
    builder.append('"')
    for (ch in value) {
        when (ch) {
            '"' -> builder.append("\\\"")
            '\\' -> builder.append("\\\\")
            '\b' -> builder.append("\\b")
            '\u000C' -> builder.append("\\f")
            '\n' -> builder.append("\\n")
            '\r' -> builder.append("\\r")
            '\t' -> builder.append("\\t")
            '\u2028' -> builder.append("\\u2028")
            '\u2029' -> builder.append("\\u2029")
            else -> {
                if (ch < ' ') {
                    builder.append("\\u")
                    builder.append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    builder.append(ch)
                }
            }
        }
    }
    builder.append('"')
    return builder.toString()
}
