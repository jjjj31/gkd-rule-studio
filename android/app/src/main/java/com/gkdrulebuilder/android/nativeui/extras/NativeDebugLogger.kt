package com.gkdrulebuilder.android.nativeui.extras

import android.content.SharedPreferences
import com.gkdrulebuilder.android.ai.AI_CONFIG_STORAGE_KEY
import com.gkdrulebuilder.android.ai.AI_PROFILES_STORAGE_KEY
import com.gkdrulebuilder.android.ai.redactSecrets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale

private const val DEBUG_LOG_MIN_LITERAL_SECRET_LENGTH = 8

private val API_KEY_FIELD_RE = Regex(
    """"apiKey"\s*:\s*"((?:\\.|[^"\\])*)"""",
)

val NATIVE_DEBUG_CATEGORY_LABELS: Map<String, String> = linkedMapOf(
    "snapshot" to "快照加载",
    "pick" to "节点选择",
    "candidate" to "候选生成",
    "ai" to "AI 请求",
    "sync" to "GKD 同步",
    "error" to "错误",
    "lifecycle" to "生命周期",
    "network" to "网络",
)

data class NativeDebugLogEntry(
    val timestamp: Long,
    val category: String,
    val action: String,
    val detail: String? = null,
)

data class NativeAiDebugLogEntry(
    val timestamp: Long,
    val line: String,
)

/**
 * 从 `gkd_ui_prefs` 中提取所有已保存的 API Key（多套配置与旧版单配置字段），
 * 用于调试日志导出前的强制脱敏。
 */
fun collectSavedApiKeys(prefs: SharedPreferences?): List<String> {
    if (prefs == null) return emptyList()
    val candidates = LinkedHashSet<String>()
    fun addCandidate(raw: String?) {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length >= DEBUG_LOG_MIN_LITERAL_SECRET_LENGTH) {
            candidates.add(trimmed)
        }
    }

    fun collectFromJsonText(raw: String?) {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return
        API_KEY_FIELD_RE.findAll(text).forEach { match ->
            addCandidate(match.groupValues.getOrNull(1))
        }
    }

    val directProfiles = runCatching { prefs.getString(AI_PROFILES_STORAGE_KEY, null) }.getOrNull()
    val directConfig = runCatching { prefs.getString(AI_CONFIG_STORAGE_KEY, null) }.getOrNull()
    collectFromJsonText(directProfiles)
    collectFromJsonText(directConfig)

    val allValues = runCatching { prefs.all?.values?.toList().orEmpty() }.getOrDefault(emptyList())
    allValues.filterIsInstance<String>().forEach(::collectFromJsonText)
    return candidates.toList()
}

/**
 * 线程安全的内存环形日志缓冲：
 * - 全局运行日志最多 [MAX_GLOBAL_ENTRIES] 条；
 * - AI 请求日志最多 [MAX_AI_ENTRIES] 条；
 * - 导出时强制经 [redactSecrets] 脱敏所有已保存 API Key 与常见密钥模式。
 */
object NativeDebugLogger {
    const val MAX_GLOBAL_ENTRIES = 300
    const val MAX_AI_ENTRIES = 100

    private val lock = Any()
    private val globalEntries = ArrayDeque<NativeDebugLogEntry>()
    private val aiEntries = ArrayDeque<NativeAiDebugLogEntry>()

    @Volatile
    private var secretProvider: (() -> List<String>)? = null

    fun registerSecretProvider(provider: (() -> List<String>)?) {
        secretProvider = provider
    }

    private fun providerSecrets(): List<String> =
        runCatching { secretProvider?.invoke().orEmpty() }.getOrDefault(emptyList())

    fun log(
        category: String,
        action: String,
        detail: String? = null,
        secrets: List<String> = emptyList(),
    ) {
        val allSecrets = secrets + providerSecrets()
        val entry = NativeDebugLogEntry(
            timestamp = System.currentTimeMillis(),
            category = category,
            action = redactSecrets(action, allSecrets),
            detail = detail?.let { redactSecrets(it, allSecrets) },
        )
        synchronized(lock) {
            globalEntries.addLast(entry)
            while (globalEntries.size > MAX_GLOBAL_ENTRIES) {
                globalEntries.removeFirst()
            }
        }
    }

    fun logAi(line: String, secrets: List<String> = emptyList()) {
        val allSecrets = secrets + providerSecrets()
        val entry = NativeAiDebugLogEntry(
            timestamp = System.currentTimeMillis(),
            line = redactSecrets(line, allSecrets),
        )
        synchronized(lock) {
            aiEntries.addLast(entry)
            while (aiEntries.size > MAX_AI_ENTRIES) {
                aiEntries.removeFirst()
            }
        }
    }

    fun globalSnapshot(): List<NativeDebugLogEntry> =
        synchronized(lock) { globalEntries.toList() }

    fun aiSnapshot(): List<NativeAiDebugLogEntry> =
        synchronized(lock) { aiEntries.toList() }

    fun globalCount(): Int = synchronized(lock) { globalEntries.size }

    fun aiCount(): Int = synchronized(lock) { aiEntries.size }

    fun clearGlobal() {
        synchronized(lock) { globalEntries.clear() }
    }

    fun clearAi() {
        synchronized(lock) { aiEntries.clear() }
    }

    fun clearAll() {
        synchronized(lock) {
            globalEntries.clear()
            aiEntries.clear()
        }
    }

    fun exportReport(secrets: List<String> = emptyList()): String {
        val allSecrets = (secrets + providerSecrets()).distinct()
        val entries = globalSnapshot()
        val aiLines = aiSnapshot()
        val byCategory = LinkedHashMap<String, MutableList<NativeDebugLogEntry>>()
        entries.forEach { entry ->
            byCategory.getOrPut(entry.category) { mutableListOf() }.add(entry)
        }

        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val generatedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
            .format(Date())
        val md = StringBuilder()
        md.appendLine("# GKD Rule Studio Debug Report")
        md.appendLine()
        md.appendLine("Generated: $generatedAt")
        md.appendLine("Total entries: ${entries.size}")
        md.appendLine()

        for ((category, categoryEntries) in byCategory) {
            val label = NATIVE_DEBUG_CATEGORY_LABELS[category] ?: category
            md.appendLine("## $label — ${categoryEntries.size} 条")
            md.appendLine()
            categoryEntries.takeLast(80).forEach { entry ->
                val time = timeFormat.format(Date(entry.timestamp))
                md.append("- **$time** | ${entry.action}")
                entry.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                    md.append(" — ${detail.replace("\n", " ")}")
                }
                md.appendLine()
            }
            md.appendLine()
        }

        if (aiLines.isNotEmpty()) {
            md.appendLine("## AI 请求日志 — ${aiLines.size} 条")
            md.appendLine()
            aiLines.forEach { entry ->
                val time = timeFormat.format(Date(entry.timestamp))
                md.appendLine("- **$time** | ${entry.line.replace("\n", " ")}")
            }
            md.appendLine()
        }
        return redactSecrets(md.toString(), allSecrets)
    }

    fun exportAiLog(secrets: List<String> = emptyList()): String {
        val allSecrets = (secrets + providerSecrets()).distinct()
        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val text = aiSnapshot().joinToString("\n") { entry ->
            "${timeFormat.format(Date(entry.timestamp))} ${entry.line}"
        }
        return redactSecrets(text, allSecrets)
    }
}
