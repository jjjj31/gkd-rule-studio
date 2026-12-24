package com.gkdrulebuilder.android.nativeui.extras

import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL

const val ANNOUNCEMENT_TYPE_NOTICE = "notice"
const val ANNOUNCEMENT_TYPE_UPDATE = "update"

const val ANNOUNCEMENT_STORAGE_KEY_LAST_READ = "gkd_last_read_announcement_id"
const val ANNOUNCEMENT_STORAGE_KEY_CACHED = "gkd_cached_announcement"

/** 默认拉取超时时间（毫秒）。严格限制在 2.5 秒内，绝不阻塞用户启动。 */
const val ANNOUNCEMENT_DEFAULT_TIMEOUT_MS = 2500L

/** 单个公告源的独立超时时间（毫秒）。 */
const val ANNOUNCEMENT_ENDPOINT_TIMEOUT_MS = 1200L

/** 默认公告拉取地址（主站及备用源），与 `src/lib/announcement.ts` 保持一致。 */
val DEFAULT_ANNOUNCEMENT_ENDPOINTS: List<String> = listOf(
    "https://raw.githubusercontent.com/jjjj31/gkd-rule-studio/main/announcement.json",
    "https://ghproxy.net/https://raw.githubusercontent.com/jjjj31/gkd-rule-studio/main/announcement.json",
    "https://ghfast.top/https://raw.githubusercontent.com/jjjj31/gkd-rule-studio/main/announcement.json",
    "https://feedback.kmttjnm.me/api/announcement",
)

private val announcementJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

private val ANNOUNCEMENT_URL_REGEX = Regex("""(https?://[^\s]+)""")

data class Announcement(
    val id: String,
    val enabled: Boolean = true,
    val title: String = "",
    val content: String = "",
    val type: String = ANNOUNCEMENT_TYPE_NOTICE,
    val forced: Boolean = false,
    val updatedAt: String? = null,
    val versionName: String? = null,
    val versionCode: Int? = null,
    val apkUrl: String? = null,
    val mirrors: List<String>? = null,
    val sha256: String? = null,
    val actionUrl: String? = null,
    val actionText: String? = null,
) {
    val isUpdate: Boolean get() = type == ANNOUNCEMENT_TYPE_UPDATE
}

data class AnnouncementTextToken(
    val text: String,
    val url: String? = null,
)

data class AnnouncementUpdateManifest(
    val versionCode: Int = 0,
    val versionName: String = "",
    val forced: Boolean = false,
    val apkUrl: String = "",
    val mirrors: List<String>? = null,
    val sha256: String? = null,
    val notes: String = "",
)

/** 校验公告对象是否满足展示所需的核心结构。 */
fun validateAnnouncement(announcement: Announcement?): Boolean {
    if (announcement == null) return false
    if (announcement.id.isBlank()) return false
    if (announcement.type != ANNOUNCEMENT_TYPE_NOTICE && announcement.type != ANNOUNCEMENT_TYPE_UPDATE) {
        return false
    }
    return true
}

/** 解析并校验公告 JSON；结构不合法时返回 null（静默丢弃脏数据）。 */
fun parseAnnouncement(raw: String?): Announcement? {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return null
    val obj = runCatching { announcementJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
        ?: return null
    val id = obj.strictString("id") ?: return null
    if (id.isBlank()) return null
    val enabled = obj.strictBoolean("enabled") ?: return null
    val title = obj.strictString("title") ?: return null
    val content = obj.strictString("content") ?: return null
    val type = obj.strictString("type") ?: return null
    if (type != ANNOUNCEMENT_TYPE_NOTICE && type != ANNOUNCEMENT_TYPE_UPDATE) return null
    val mirrors = (obj["mirrors"] as? JsonArray)
        ?.mapNotNull { element ->
            val primitive = element as? JsonPrimitive ?: return@mapNotNull null
            if (primitive.isString) primitive.content else null
        }
    return Announcement(
        id = id,
        enabled = enabled,
        title = title,
        content = content,
        type = type,
        forced = obj.strictBoolean("forced") ?: false,
        updatedAt = obj.strictString("updatedAt"),
        versionName = obj.strictString("versionName"),
        versionCode = obj["versionCode"]?.let { element ->
            val primitive = element as? JsonPrimitive ?: return@let null
            if (primitive.isString) null else primitive.doubleOrNull?.toInt()
        },
        apkUrl = obj.strictString("apkUrl"),
        mirrors = mirrors,
        sha256 = obj.strictString("sha256"),
        actionUrl = obj.strictString("actionUrl"),
        actionText = obj.strictString("actionText"),
    ).takeIf(::validateAnnouncement)
}

fun encodeAnnouncement(announcement: Announcement): String = buildJsonObject {
    put("id", announcement.id)
    put("enabled", announcement.enabled)
    put("title", announcement.title)
    put("content", announcement.content)
    put("type", announcement.type)
    put("forced", announcement.forced)
    announcement.updatedAt?.let { put("updatedAt", it) }
    announcement.versionName?.let { put("versionName", it) }
    announcement.versionCode?.let { put("versionCode", it) }
    announcement.apkUrl?.let { put("apkUrl", it) }
    announcement.mirrors?.let { mirrors ->
        put(
            "mirrors",
            buildJsonArray {
                mirrors.forEach { mirror -> add(JsonPrimitive(mirror)) }
            },
        )
    }
    announcement.sha256?.let { put("sha256", it) }
    announcement.actionUrl?.let { put("actionUrl", it) }
    announcement.actionText?.let { put("actionText", it) }
}.toString()

private fun JsonObject.strictString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
}

private fun JsonObject.strictBoolean(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.booleanOrNull
}

class AnnouncementStore(private val prefs: SharedPreferences) {
    fun getStoredLastReadId(): String? = runCatching {
        prefs.getString(ANNOUNCEMENT_STORAGE_KEY_LAST_READ, null)
    }.getOrNull()

    fun setStoredLastReadId(id: String) {
        runCatching {
            prefs.edit().putString(ANNOUNCEMENT_STORAGE_KEY_LAST_READ, id).apply()
        }
    }

    fun getCachedAnnouncement(): Announcement? = runCatching {
        parseAnnouncement(prefs.getString(ANNOUNCEMENT_STORAGE_KEY_CACHED, null))
    }.getOrNull()

    fun setCachedAnnouncement(data: Announcement) {
        runCatching {
            prefs.edit()
                .putString(ANNOUNCEMENT_STORAGE_KEY_CACHED, encodeAnnouncement(data))
                .apply()
        }
    }
}

/**
 * 判断是否需要在进入软件时主动弹出该公告：
 * 1. `enabled=false` 永不弹出；
 * 2. `forced=true` 每次进入均弹出；
 * 3. 当前公告 ID 与本地已读 ID 相同则不重复弹出。
 */
fun shouldShowAnnouncement(
    announcement: Announcement?,
    lastReadId: String?,
): Boolean {
    if (announcement == null || !announcement.enabled) return false
    if (announcement.forced) return true
    return announcement.id != lastReadId
}

/** 判断是否存在未读公告（用于红点标记）。 */
fun hasUnreadAnnouncement(
    announcement: Announcement?,
    lastReadId: String?,
): Boolean {
    if (announcement == null || !announcement.enabled) return false
    return announcement.id != lastReadId
}

/** 将正文按 http/https 链接拆分为文本片段与可点击 URL 片段。 */
fun parseTextWithLinks(content: String): List<AnnouncementTextToken> {
    if (content.isEmpty()) return emptyList()
    val tokens = mutableListOf<AnnouncementTextToken>()
    var lastIndex = 0
    ANNOUNCEMENT_URL_REGEX.findAll(content).forEach { match ->
        if (match.range.first > lastIndex) {
            tokens.add(AnnouncementTextToken(content.substring(lastIndex, match.range.first)))
        }
        val url = match.value
        tokens.add(AnnouncementTextToken(text = url, url = url))
        lastIndex = match.range.last + 1
    }
    if (lastIndex < content.length) {
        tokens.add(AnnouncementTextToken(content.substring(lastIndex)))
    }
    return tokens
}

fun announcementToUpdateManifest(announcement: Announcement): AnnouncementUpdateManifest =
    AnnouncementUpdateManifest(
        versionCode = announcement.versionCode ?: 0,
        versionName = announcement.versionName.orEmpty(),
        forced = announcement.forced,
        apkUrl = announcement.apkUrl.orEmpty(),
        mirrors = announcement.mirrors?.takeIf { it.isNotEmpty() },
        sha256 = announcement.sha256,
        notes = announcement.content,
    )

interface AnnouncementFetcher {
    suspend fun fetch(url: String, timeoutMs: Long): String?
}

class HttpUrlConnectionAnnouncementFetcher : AnnouncementFetcher {
    override suspend fun fetch(url: String, timeoutMs: Long): String? =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(url).openConnection() as? HttpURLConnection)
                    ?: return@withContext null
                connection.requestMethod = "GET"
                connection.connectTimeout = timeoutMs.toInt().coerceAtLeast(1)
                connection.readTimeout = timeoutMs.toInt().coerceAtLeast(1)
                connection.useCaches = false
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Cache-Control", "no-cache")
                val code = connection.responseCode
                if (code !in 200..299) return@withContext null
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                connection?.disconnect()
            }
        }
}

/**
 * 公告拉取服务：多源 2.5 秒内非阻塞竞速，任一源返回合法公告即获胜并写入离线缓存；
 * 全部失败或超时时静默降级为本地缓存，绝不弹出网络错误。
 */
class AnnouncementService(
    private val store: AnnouncementStore,
    private val endpoints: List<String> = DEFAULT_ANNOUNCEMENT_ENDPOINTS,
    private val fetcher: AnnouncementFetcher = HttpUrlConnectionAnnouncementFetcher(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun fetchAnnouncement(
        timeoutMs: Long = ANNOUNCEMENT_DEFAULT_TIMEOUT_MS,
    ): Announcement? {
        val urls = endpoints.filter { it.isNotBlank() }
        val fetched = withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
            raceEndpoints(urls)
        }
        if (fetched != null && validateAnnouncement(fetched)) {
            store.setCachedAnnouncement(fetched)
            return fetched
        }
        return store.getCachedAnnouncement()
    }

    private suspend fun raceEndpoints(urls: List<String>): Announcement? = coroutineScope {
        if (urls.isEmpty()) return@coroutineScope null
        val results = Channel<Announcement?>(Channel.UNLIMITED)
        val jobs = urls.map { url ->
            launch {
                val raw = runCatching {
                    fetcher.fetch(
                        appendCacheBuster(url, clock()),
                        ANNOUNCEMENT_ENDPOINT_TIMEOUT_MS,
                    )
                }.getOrNull()
                val parsed = raw?.let(::parseAnnouncement)
                results.send(parsed?.takeIf(::validateAnnouncement))
            }
        }
        var winner: Announcement? = null
        for (index in urls.indices) {
            val candidate = results.receive()
            if (candidate != null) {
                winner = candidate
                jobs.forEach { it.cancel() }
                break
            }
        }
        winner
    }
}

private fun appendCacheBuster(url: String, now: Long): String =
    if (url.contains("?")) "$url&_t=$now" else "$url?_t=$now"
