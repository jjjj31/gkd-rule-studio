package com.gkdrulebuilder.android.domain.library

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val LIBRARY_SOURCES_PARTIAL_ERROR = "部分来源缓存损坏，请重新添加；其他来源仍可使用"
const val LIBRARY_SOURCES_LOAD_ERROR = "读取本地订阅缓存失败，请检查存储权限或重新添加来源"
const val LIBRARY_SOURCES_SAVE_ERROR = "本地缓存保存失败，原缓存已保留；可删除不需要的来源后重试"
const val LIBRARY_IMPORTS_LOAD_ERROR = "读取固定副本记录失败，原记录未被覆盖；可先使用复制"
const val LIBRARY_IMPORTS_SAVE_ERROR = "GKD 已写入，但本地来源记录保存失败；请勿重复导入，可复制规则留存"

/** 规则库持久化读写的最小抽象：生产环境由 SharedPreferences 适配，单测直接注入内存 Map。 */
interface LibraryStorage {
    fun getItem(key: String): String?
    fun setItem(key: String, value: String)
}

data class LibrarySourcesLoadResult(
    val sources: List<LibrarySource>,
    val error: String? = null,
)

data class LibraryImportsLoadResult(
    val records: List<LibraryImportRecord>,
    val error: String? = null,
)

fun encodeLibrarySources(sources: List<LibrarySource>): String =
    buildJsonArray {
        sources.forEach { source ->
            add(
                buildJsonObject {
                    put("url", source.url)
                    put("refreshedAt", source.refreshedAt)
                    put("subscription", source.subscription.raw)
                    source.error?.let { put("error", it) }
                },
            )
        }
    }.toString()

fun decodeLibrarySources(raw: String?): LibrarySourcesLoadResult {
    if (raw.isNullOrEmpty()) return LibrarySourcesLoadResult(emptyList())
    return try {
        val array = Json.parseToJsonElement(raw) as? JsonArray
            ?: throw IllegalArgumentException("缓存结构错误")
        val sources = ArrayList<LibrarySource>()
        var error: String? = null
        for (item in array) {
            try {
                sources.add(decodeLibrarySource(item))
            } catch (_: Exception) {
                error = LIBRARY_SOURCES_PARTIAL_ERROR
            }
        }
        LibrarySourcesLoadResult(sources, error)
    } catch (_: Exception) {
        LibrarySourcesLoadResult(emptyList(), LIBRARY_SOURCES_LOAD_ERROR)
    }
}

private fun decodeLibrarySource(element: JsonElement): LibrarySource {
    val obj = element as? JsonObject ?: throw IllegalArgumentException("来源损坏")
    val url = obj.libraryString("url") ?: throw IllegalArgumentException("来源损坏")
    val refreshedAt = libraryFiniteNumberOrNull(obj["refreshedAt"])
        ?: throw IllegalArgumentException("来源损坏")
    val subscriptionElement = obj["subscription"] ?: throw IllegalArgumentException("来源损坏")
    val normalizedUrl = normalizeSubscriptionUrl(url)
    val subscription = validateLibrarySubscription(subscriptionElement)
    return LibrarySource(
        url = normalizedUrl,
        refreshedAt = refreshedAt.toLong(),
        subscription = subscription,
        error = obj.libraryString("error"),
    )
}

fun saveLibrarySources(sources: List<LibrarySource>, storage: LibraryStorage) {
    val payload = encodeLibrarySources(sources)
    try {
        storage.setItem(LIBRARY_SOURCES_KEY, payload)
    } catch (_: Exception) {
        throw IllegalArgumentException(LIBRARY_SOURCES_SAVE_ERROR)
    }
}

fun loadLibrarySources(storage: LibraryStorage): LibrarySourcesLoadResult =
    decodeLibrarySources(storage.getItem(LIBRARY_SOURCES_KEY))

fun encodeLibraryImports(records: List<LibraryImportRecord>): String =
    buildJsonArray {
        records.forEach { record ->
            add(
                buildJsonObject {
                    put("id", record.id)
                    put("sourceUrl", record.sourceUrl)
                    put("subscriptionId", record.subscriptionId)
                    put("subscriptionName", record.subscriptionName)
                    put("version", record.version)
                    put("app", record.app.raw)
                    record.complete?.let { put("complete", it) }
                    put("importedAt", record.importedAt)
                    put("deviceOrigin", record.deviceOrigin)
                    put("targetPackage", record.targetPackage)
                    put("submittedApp", record.submittedApp.raw)
                },
            )
        }
    }.toString()

fun decodeLibraryImports(raw: String?): LibraryImportsLoadResult {
    if (raw.isNullOrEmpty()) return LibraryImportsLoadResult(emptyList())
    return try {
        val array = Json.parseToJsonElement(raw) as? JsonArray
            ?: throw IllegalArgumentException("导入记录损坏")
        val records = array.map { item ->
            decodeLibraryImportRecord(item) ?: throw IllegalArgumentException("导入记录损坏")
        }
        LibraryImportsLoadResult(records)
    } catch (_: Exception) {
        LibraryImportsLoadResult(emptyList(), LIBRARY_IMPORTS_LOAD_ERROR)
    }
}

private fun decodeLibraryImportRecord(element: JsonElement): LibraryImportRecord? {
    val obj = element as? JsonObject ?: return null
    val id = obj.libraryString("id") ?: return null
    val sourceUrl = obj.libraryString("sourceUrl") ?: return null
    val subscriptionName = obj.libraryString("subscriptionName") ?: return null
    val subscriptionId = libraryIntegerLongOrNull(obj["subscriptionId"]) ?: return null
    val version = libraryIntegerLongOrNull(obj["version"]) ?: return null
    val deviceOrigin = obj.libraryString("deviceOrigin") ?: return null
    val targetPackage = obj.libraryString("targetPackage") ?: return null
    val complete = if (obj.containsKey("complete")) {
        libraryBooleanOrNull(obj["complete"]) ?: return null
    } else {
        null
    }
    val importedAt = libraryFiniteNumberOrNull(obj["importedAt"]) ?: return null
    val app = decodeImportedApp(obj["app"]) ?: return null
    val submittedApp = decodeImportedApp(obj["submittedApp"]) ?: return null
    return LibraryImportRecord(
        id = id,
        sourceUrl = sourceUrl,
        subscriptionId = subscriptionId,
        subscriptionName = subscriptionName,
        version = version,
        app = app,
        importedAt = importedAt.toLong(),
        deviceOrigin = deviceOrigin,
        targetPackage = targetPackage,
        submittedApp = submittedApp,
        complete = complete,
    )
}

private fun decodeImportedApp(element: JsonElement?): SubscriptionApp? {
    val obj = element as? JsonObject ?: return null
    val id = obj.libraryString("id")?.takeIf { it.isNotBlank() } ?: return null
    val name = obj.libraryString("name") ?: return null
    val groups = obj["groups"] as? JsonArray ?: return null
    if (groups.size != 1) return null
    val group = inspectLibraryGroup(groups[0]).group ?: return null
    return SubscriptionApp(
        id = id,
        name = name,
        groups = listOf(group),
        raw = obj,
    )
}

fun saveLibraryImports(records: List<LibraryImportRecord>, storage: LibraryStorage) {
    val payload = encodeLibraryImports(records)
    try {
        storage.setItem(LIBRARY_IMPORTS_KEY, payload)
    } catch (_: Exception) {
        throw IllegalArgumentException(LIBRARY_IMPORTS_SAVE_ERROR)
    }
}

fun loadLibraryImports(storage: LibraryStorage): LibraryImportsLoadResult =
    decodeLibraryImports(storage.getItem(LIBRARY_IMPORTS_KEY))
