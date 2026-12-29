package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class SnapshotSelectionMemory(
    val point: NodePoint? = null,
    val nodeId: Int? = null,
    val selectedCandidateMatchesKey: String? = null,
    val scenarioId: String? = null,
    val positionDraft: ClickPositionDraftConfig? = null,
)

/**
 * 单快照选点记忆：按访问顺序保留最近使用的最多 [MAX_ENTRIES] 条记录。
 * 纯 Kotlin 实现，便于在 JVM 单测中验证 JSON 序列化、LRU 裁剪与损坏数据回落。
 */
class WorkspaceSnapshotMemory(
    initial: Map<Long, SnapshotSelectionMemory> = emptyMap(),
    private val maxEntries: Int = MAX_ENTRIES,
) {
    private val entries = LinkedHashMap<Long, SnapshotSelectionMemory>(16, 0.75f, true)

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        initial.forEach { (snapshotId, memory) ->
            entries[snapshotId] = memory
        }
        trimToLimit()
    }

    val size: Int get() = entries.size

    operator fun get(snapshotId: Long): SnapshotSelectionMemory? = entries[snapshotId]

    fun put(
        snapshotId: Long,
        memory: SnapshotSelectionMemory,
    ) {
        entries[snapshotId] = memory
        trimToLimit()
    }

    fun snapshot(): Map<Long, SnapshotSelectionMemory> = LinkedHashMap(entries)

    fun serialize(): String = buildJsonObject {
        entries.forEach { (snapshotId, memory) ->
            put(snapshotId.toString(), memory.toJsonObject())
        }
    }.toString()

    private fun trimToLimit() {
        while (entries.size > maxEntries) {
            val eldestKey = entries.keys.firstOrNull() ?: break
            entries.remove(eldestKey)
        }
    }

    companion object {
        const val PREFS_KEY = "gkd-rule-studio-snapshot-memory"
        const val MAX_ENTRIES = 50

        private val MEMORY_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        fun parse(raw: String?): WorkspaceSnapshotMemory {
            val text = raw?.trim().orEmpty()
            if (text.isEmpty()) return WorkspaceSnapshotMemory()
            val root = try {
                MEMORY_JSON.parseToJsonElement(text) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return WorkspaceSnapshotMemory()

            val memory = WorkspaceSnapshotMemory()
            root.forEach { (key, value) ->
                val snapshotId = key.trim().toLongOrNull() ?: return@forEach
                val item = value as? JsonObject ?: return@forEach
                memory.put(snapshotId, item.toSelectionMemory())
            }
            return memory
        }
    }
}

private fun SnapshotSelectionMemory.toJsonObject(): JsonObject = buildJsonObject {
    point?.let { pickedPoint ->
        put(
            "point",
            buildJsonObject {
                put("x", pickedPoint.x)
                put("y", pickedPoint.y)
            },
        )
    }
    nodeId?.let { put("nodeId", it) }
    selectedCandidateMatchesKey
        ?.takeIf { it.isNotEmpty() }
        ?.let { put("selectedCandidateMatchesKey", it) }
    scenarioId
        ?.takeIf { it.isNotEmpty() }
        ?.let { put("scenarioId", it) }
    positionDraft?.let { put("positionDraft", it.toJsonObject()) }
}

private fun JsonObject.toSelectionMemory(): SnapshotSelectionMemory {
    val pointObject = this["point"] as? JsonObject
    val point = pointObject?.let { item ->
        val x = item.nonStringIntOrNull("x")
        val y = item.nonStringIntOrNull("y")
        if (x != null && y != null) NodePoint(x, y) else null
    }
    val positionDraft = (this["positionDraft"] as? JsonObject)?.let {
        ClickPositionDraftConfig.fromJsonObject(it)
    }
    return SnapshotSelectionMemory(
        point = point,
        nodeId = nonStringIntOrNull("nodeId"),
        selectedCandidateMatchesKey = stringOrNull("selectedCandidateMatchesKey"),
        scenarioId = stringOrNull("scenarioId"),
        positionDraft = positionDraft,
    )
}

private fun JsonObject.nonStringIntOrNull(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toIntOrNull()
}

private fun JsonObject.stringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content.takeIf { it.isNotEmpty() }
}
