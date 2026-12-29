package com.gkdrulebuilder.android.nativeui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdDangerButton
import com.gkdrulebuilder.android.nativeui.design.GkdDashedEmptyState
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import com.gkdrulebuilder.android.domain.flow.InlineAiMode
import com.gkdrulebuilder.android.domain.flow.InlineAiSession
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestItem
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestingState
import com.gkdrulebuilder.android.domain.flow.InlineTestSource
import com.gkdrulebuilder.android.domain.flow.InlineTestStatus
import com.gkdrulebuilder.android.domain.flow.createEmptyInlineRuleTestingState
import com.gkdrulebuilder.android.domain.flow.prunePersistentInlineRuleTestingState
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val INLINE_TESTING_PREFS_KEY = "gkd-rule-studio-inline-testing"

private val INLINE_TESTING_JSON = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

data class InlineTestingSections(
    val active: List<InlineRuleTestItem>,
    val finished: List<InlineRuleTestItem>,
)

fun inlineStatusLabel(status: InlineTestStatus): String = when (status) {
    InlineTestStatus.TESTING -> "测试中"
    InlineTestStatus.VALID -> "已生效"
    InlineTestStatus.INVALID,
    InlineTestStatus.MISTOUCH,
    InlineTestStatus.OTHER,
    -> "无效"

    InlineTestStatus.TESTED,
    InlineTestStatus.ENDED,
    InlineTestStatus.IDLE,
    -> "已结束"
}

fun inlineSourceLabel(item: InlineRuleTestItem): String = when (item.source) {
    InlineTestSource.AI_CANDIDATE -> {
        val round = item.generation ?: 0
        if (round > 0) "AI 候选 · 第 $round 轮" else "AI 候选"
    }

    InlineTestSource.FLOW -> "多步流程"
    InlineTestSource.OFFLINE_SELECTOR -> {
        val index = item.selectorIndex?.let(::jsonElementText)
        if (index.isNullOrEmpty()) "本地候选" else "本地候选 #$index"
    }
}

fun splitInlineTestingItems(items: List<InlineRuleTestItem>): InlineTestingSections {
    val sorted = items.sortedByDescending { it.updatedAt }
    return InlineTestingSections(
        active = sorted.filter { it.status == InlineTestStatus.TESTING },
        finished = sorted.filter { it.status != InlineTestStatus.TESTING },
    )
}

fun inlineTestItemHasPosition(item: InlineRuleTestItem): Boolean =
    item.app.groups.any { group ->
        val groupPos = group.position
        (groupPos != null && !groupPos.isEmpty()) ||
            group.rules.any { rule ->
                val pos = rule.position
                pos != null && !pos.isEmpty()
            }
    }

fun inlineTestItemPositionSummary(item: InlineRuleTestItem): String? {
    for (group in item.app.groups) {
        for (rule in group.rules) {
            val pos = rule.position
            if (pos != null && !pos.isEmpty()) {
                return formatPositionSummary(pos)
            }
        }
    }
    for (group in item.app.groups) {
        val groupPos = group.position
        if (groupPos != null && !groupPos.isEmpty()) {
            return "${formatPositionSummary(groupPos)}（组级遗留，GKD 已忽略，请迁移）"
        }
    }
    return null
}

fun decodeInlineTestingState(raw: String?): InlineRuleTestingState {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return createEmptyInlineRuleTestingState()
    val root = try {
        INLINE_TESTING_JSON.parseToJsonElement(text) as? JsonObject
    } catch (_: Exception) {
        null
    } ?: return createEmptyInlineRuleTestingState()
    val version = root.intOrNull("version") ?: return createEmptyInlineRuleTestingState()
    if (version != 1) return createEmptyInlineRuleTestingState()
    val itemsArray = root["items"] as? JsonArray ?: return createEmptyInlineRuleTestingState()
    val items = itemsArray.mapNotNull { element ->
        (element as? JsonObject)?.let(::parseInlineTestItem)
    }
    val sessionsArray = root["aiSessions"] as? JsonArray
    val sessions = sessionsArray?.mapNotNull { element ->
        (element as? JsonObject)?.let(::parseInlineAiSession)
    }.orEmpty()
    return prunePersistentInlineRuleTestingState(
        InlineRuleTestingState(
            version = 1,
            items = items,
            aiSessions = sessions,
            updatedAt = root.longOrNull("updatedAt"),
        ),
    )
}

fun encodeInlineTestingState(state: InlineRuleTestingState): String {
    val pruned = prunePersistentInlineRuleTestingState(state)
    return buildJsonObject {
        put("version", 1)
        put(
            "items",
            buildJsonArray {
                pruned.items.forEach { add(it.toPersistJson()) }
            },
        )
        put(
            "aiSessions",
            buildJsonArray {
                pruned.aiSessions.forEach { add(it.toPersistJson()) }
            },
        )
        pruned.updatedAt?.let { put("updatedAt", it) }
    }.toString()
}

private fun InlineRuleTestItem.toPersistJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("source", source.wire)
    put("mode", mode.wire)
    put("sourceKey", sourceKey)
    put("title", title)
    put("summary", summary)
    put("app", app.toJsonObject())
    put("status", status.wire)
    put("canImport", canImport)
    put("createdAt", createdAt)
    put("updatedAt", updatedAt)
    snapshotId?.takeUnless { it is JsonNull }?.let { put("snapshotId", it) }
    controlKey?.let { put("controlKey", it) }
    appName?.let { put("appName", it) }
    nodeId?.takeUnless { it is JsonNull }?.let { put("nodeId", it) }
    selectorIndex?.takeUnless { it is JsonNull }?.let { put("selectorIndex", it) }
    thumbnailUrl?.let { put("thumbnailUrl", it) }
    aiSessionId?.let { put("aiSessionId", it) }
    generation?.let { put("generation", it) }
    importedAt?.let { put("importedAt", it) }
    note?.let { put("note", it) }
}

private fun InlineAiSession.toPersistJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("mode", mode.wire)
    put("title", title)
    put("originalPrompt", originalPrompt)
    put("contextSummary", contextSummary)
    put("generation", generation)
    put(
        "candidateIds",
        buildJsonArray {
            candidateIds.forEach { add(JsonPrimitive(it)) }
        },
    )
    put("candidates", JsonArray(candidates))
    put("feedbackHistory", JsonArray(feedbackHistory))
    source?.let { put("source", it) }
    snapshotId?.takeUnless { it is JsonNull }?.let { put("snapshotId", it) }
    controlKey?.let { put("controlKey", it) }
    appName?.let { put("appName", it) }
    nodeId?.takeUnless { it is JsonNull }?.let { put("nodeId", it) }
    selectorIndex?.takeUnless { it is JsonNull }?.let { put("selectorIndex", it) }
    thumbnailUrl?.let { put("thumbnailUrl", it) }
    put("createdAt", createdAt)
    put("updatedAt", updatedAt)
}

private fun parseInlineTestItem(obj: JsonObject): InlineRuleTestItem? {
    val id = obj.stringOrNull("id") ?: return null
    val source = InlineTestSource.fromWire(obj.stringOrNull("source").orEmpty()) ?: return null
    val mode = InlineAiMode.fromWire(obj.stringOrNull("mode").orEmpty()) ?: return null
    val status = InlineTestStatus.fromWire(obj.stringOrNull("status").orEmpty()) ?: return null
    val app = (obj["app"] as? JsonObject)?.let(::parseAppRuleDraft) ?: return null
    return InlineRuleTestItem(
        id = id,
        source = source,
        mode = mode,
        sourceKey = obj.stringOrNull("sourceKey").orEmpty(),
        title = obj.stringOrNull("title").orEmpty(),
        summary = obj.stringOrNull("summary").orEmpty(),
        app = app,
        status = status,
        canImport = obj.boolOrNull("canImport") ?: false,
        createdAt = obj.longOrNull("createdAt") ?: 0L,
        updatedAt = obj.longOrNull("updatedAt") ?: 0L,
        snapshotId = obj.rawOrNull("snapshotId"),
        controlKey = obj.stringOrNull("controlKey"),
        appName = obj.stringOrNull("appName"),
        nodeId = obj.rawOrNull("nodeId"),
        selectorIndex = obj.rawOrNull("selectorIndex"),
        thumbnailUrl = obj.stringOrNull("thumbnailUrl"),
        aiSessionId = obj.stringOrNull("aiSessionId"),
        generation = obj.intOrNull("generation"),
        importedAt = obj.longOrNull("importedAt"),
        note = obj.stringOrNull("note"),
    )
}

private fun parseInlineAiSession(obj: JsonObject): InlineAiSession? {
    val id = obj.stringOrNull("id") ?: return null
    val mode = InlineAiMode.fromWire(obj.stringOrNull("mode").orEmpty()) ?: return null
    val title = obj.stringOrNull("title").orEmpty()
    val source = obj.stringOrNull("source")
        ?: if (title.startsWith("外部 AI /")) "external" else null
    return InlineAiSession(
        id = id,
        mode = mode,
        title = title,
        originalPrompt = obj.stringOrNull("originalPrompt").orEmpty(),
        contextSummary = obj.stringOrNull("contextSummary").orEmpty(),
        generation = obj.intOrNull("generation") ?: 0,
        candidateIds = obj.stringListOrNull("candidateIds").orEmpty(),
        candidates = (obj["candidates"] as? JsonArray)?.toList().orEmpty(),
        feedbackHistory = (obj["feedbackHistory"] as? JsonArray)?.toList().orEmpty(),
        source = source,
        snapshotId = obj.rawOrNull("snapshotId"),
        controlKey = obj.stringOrNull("controlKey"),
        appName = obj.stringOrNull("appName"),
        nodeId = obj.rawOrNull("nodeId"),
        selectorIndex = obj.rawOrNull("selectorIndex"),
        thumbnailUrl = obj.stringOrNull("thumbnailUrl"),
        createdAt = obj.longOrNull("createdAt") ?: 0L,
        updatedAt = obj.longOrNull("updatedAt") ?: 0L,
    )
}

private fun parseAppRuleDraft(obj: JsonObject): AppRuleDraft? {
    val id = obj.stringOrNull("id") ?: return null
    val groups = (obj["groups"] as? JsonArray)?.mapNotNull { element ->
        (element as? JsonObject)?.let(::parseAppRuleGroupDraft)
    }.orEmpty()
    return AppRuleDraft(
        id = id,
        name = obj.stringOrNull("name"),
        groups = groups,
    )
}

private fun parseAppRuleGroupDraft(obj: JsonObject): AppRuleGroupDraft = AppRuleGroupDraft(
    key = obj.intOrNull("key") ?: 0,
    name = obj.stringOrNull("name").orEmpty(),
    desc = obj.stringOrNull("desc"),
    fastQuery = obj.boolOrNull("fastQuery"),
    enable = obj.boolOrNull("enable"),
    activityIds = obj.stringOrListOrNull("activityIds"),
    excludeActivityIds = obj.stringOrListOrNull("excludeActivityIds"),
    versionCodes = obj.intListOrNull("versionCodes"),
    excludeVersionCodes = obj.intListOrNull("excludeVersionCodes"),
    versionNames = obj.stringListOrNull("versionNames"),
    excludeVersionNames = obj.stringListOrNull("excludeVersionNames"),
    versionCode = obj.rawOrNull("versionCode"),
    versionName = obj.rawOrNull("versionName"),
    matchTime = obj.intOrNull("matchTime"),
    actionMaximum = obj.intOrNull("actionMaximum"),
    actionCd = obj.intOrNull("actionCd"),
    cd = obj.intOrNull("cd"),
    actionDelay = obj.intOrNull("actionDelay"),
    delay = obj.intOrNull("delay"),
    matchDelay = obj.doubleOrNull("matchDelay"),
    forcedTime = obj.intOrNull("forcedTime"),
    matchRoot = obj.boolOrNull("matchRoot"),
    resetMatch = obj.stringOrNull("resetMatch"),
    actionCdKey = obj.stringOrNull("actionCdKey"),
    actionMaximumKey = obj.stringOrNull("actionMaximumKey"),
    order = obj.intOrNull("order"),
    snapshotUrls = obj.stringListOrNull("snapshotUrls"),
    excludeSnapshotUrls = obj.stringListOrNull("excludeSnapshotUrls"),
    exampleUrls = obj.stringListOrNull("exampleUrls"),
    priorityTime = obj.intOrNull("priorityTime"),
    priorityActionMaximum = obj.intOrNull("priorityActionMaximum"),
    scopeKeys = obj.intListOrNull("scopeKeys"),
    ignoreGlobalGroupMatch = obj.boolOrNull("ignoreGlobalGroupMatch"),
    action = obj.stringOrNull("action"),
    swipeArg = (obj["swipeArg"] as? JsonObject)?.let(::parseGkdSwipeArg),
    position = (obj["position"] as? JsonObject)?.let(::parseGkdPosition),
    rules = (obj["rules"] as? JsonArray)?.mapNotNull { element ->
        (element as? JsonObject)?.let(::parseRuleDraft)
    }.orEmpty(),
)

private fun parseRuleDraft(obj: JsonObject): RuleDraft = RuleDraft(
    key = obj.intOrNull("key"),
    matches = obj.stringListLenient("matches"),
    name = obj.stringOrNull("name"),
    preKeys = obj.intListOrNull("preKeys"),
    activityIds = obj.stringOrListOrNull("activityIds"),
    excludeActivityIds = obj.stringOrListOrNull("excludeActivityIds"),
    anyMatches = obj.stringListOrNull("anyMatches"),
    excludeMatches = obj.stringListOrNull("excludeMatches"),
    excludeAllMatches = obj.stringListOrNull("excludeAllMatches"),
    enable = obj.boolOrNull("enable"),
    versionCodes = obj.intListOrNull("versionCodes"),
    excludeVersionCodes = obj.intListOrNull("excludeVersionCodes"),
    versionNames = obj.stringListOrNull("versionNames"),
    excludeVersionNames = obj.stringListOrNull("excludeVersionNames"),
    versionCode = obj.rawOrNull("versionCode"),
    versionName = obj.rawOrNull("versionName"),
    fastQuery = obj.boolOrNull("fastQuery"),
    action = obj.stringOrNull("action"),
    actionDelay = obj.intOrNull("actionDelay"),
    matchTime = obj.intOrNull("matchTime"),
    actionMaximum = obj.intOrNull("actionMaximum"),
    actionCd = obj.intOrNull("actionCd"),
    cd = obj.intOrNull("cd"),
    delay = obj.intOrNull("delay"),
    matchDelay = obj.doubleOrNull("matchDelay"),
    forcedTime = obj.intOrNull("forcedTime"),
    matchRoot = obj.boolOrNull("matchRoot"),
    resetMatch = obj.stringOrNull("resetMatch"),
    actionCdKey = obj.stringOrNull("actionCdKey"),
    actionMaximumKey = obj.stringOrNull("actionMaximumKey"),
    order = obj.intOrNull("order"),
    priorityTime = obj.intOrNull("priorityTime"),
    priorityActionMaximum = obj.intOrNull("priorityActionMaximum"),
    snapshotUrls = obj.stringListOrNull("snapshotUrls"),
    excludeSnapshotUrls = obj.stringListOrNull("excludeSnapshotUrls"),
    exampleUrls = obj.stringListOrNull("exampleUrls"),
    swipeArg = (obj["swipeArg"] as? JsonObject)?.let(::parseGkdSwipeArg),
    position = (obj["position"] as? JsonObject)?.let(::parseGkdPosition),
)

private fun parseGkdSwipeArg(obj: JsonObject): GkdSwipeArg? {
    val start = (obj["start"] as? JsonObject)?.let(::parseGkdPosition) ?: return null
    val duration = obj.longOrNull("duration") ?: return null
    return GkdSwipeArg(
        start = start,
        end = (obj["end"] as? JsonObject)?.let(::parseGkdPosition),
        duration = duration,
    )
}

private fun parseGkdPosition(obj: JsonObject): GkdPosition {
    fun read(key: String): GkdCoordValue? {
        val primitive = obj[key] as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        if (primitive.isString) return GkdCoordValue.Text(primitive.content)
        val number = primitive.content.toDoubleOrNull() ?: return null
        return GkdCoordValue.Number(number)
    }
    return GkdPosition(
        left = read("left"),
        top = read("top"),
        right = read("right"),
        bottom = read("bottom"),
        x = read("x"),
        y = read("y"),
    )
}

private fun JsonObject.rawOrNull(key: String): JsonElement? {
    val element = this[key] ?: return null
    return if (element is JsonNull) null else element
}

private fun JsonObject.stringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

private fun JsonObject.intOrNull(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toIntOrNull()
}

private fun JsonObject.longOrNull(key: String): Long? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toLongOrNull() ?: primitive.content.toDoubleOrNull()?.toLong()
}

private fun JsonObject.doubleOrNull(key: String): Double? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toDoubleOrNull()
}

private fun JsonObject.boolOrNull(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toBooleanStrictOrNull()
}

private fun JsonObject.stringListOrNull(key: String): List<String>? {
    val element = rawOrNull(key) ?: return null
    return when (element) {
        is JsonArray -> element.stringItems()
        is JsonPrimitive -> if (element.isString) listOf(element.content) else null
        else -> null
    }
}

private fun JsonObject.stringListLenient(key: String): List<String> =
    stringListOrNull(key).orEmpty()

private fun JsonObject.intListOrNull(key: String): List<Int>? {
    val array = this[key] as? JsonArray ?: return null
    return array.mapNotNull { element ->
        val primitive = element as? JsonPrimitive ?: return@mapNotNull null
        if (primitive is JsonNull || primitive.isString) return@mapNotNull null
        primitive.content.toIntOrNull()
    }
}

private fun JsonObject.stringOrListOrNull(key: String): StringOrList? {
    val element = rawOrNull(key) ?: return null
    return when (element) {
        is JsonArray -> StringOrList.Multiple(element.stringItems())
        is JsonPrimitive -> if (element.isString) StringOrList.Single(element.content) else null
        else -> null
    }
}

private fun JsonArray.stringItems(): List<String> = mapNotNull { element ->
    val primitive = element as? JsonPrimitive ?: return@mapNotNull null
    if (primitive is JsonNull || !primitive.isString) return@mapNotNull null
    primitive.content
}

private fun jsonElementText(element: JsonElement): String? = when (element) {
    is JsonPrimitive -> if (element is JsonNull) null else element.content
    else -> element.toString()
}

@Composable
fun TestsScreen(
    controller: StudioAppController,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    val state = controller.inlineTestingState
    val sections = splitInlineTestingItems(state.items)
    val syncError = controller.inlineSyncError
    val isSyncing = controller.isSyncingTests
    val importingItemIds = controller.importingItemIds
    val connected = controller.connectionState is StudioConnectionState.Connected
    val importableCount = state.items.count { it.canImport && it.importedAt == null }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "当前测试",
                        color = tokens.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = tokens.fontFamily,
                    )
                    Text(
                        text = "正在测试 ${sections.active.size} 条 / 已完成 ${sections.finished.size} 条 / 可导入 $importableCount 条" +
                            if (isSyncing) " · 正在同步到 GKD…" else "",
                        color = tokens.muted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
                if (state.items.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GkdTonalButton(
                            text = "全部结束",
                            onClick = { controller.endAllInlineTests() },
                            enabled = sections.active.isNotEmpty(),
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                        GkdTonalButton(
                            text = "清空已完成",
                            onClick = { controller.clearFinishedInlineTests() },
                            enabled = sections.finished.isNotEmpty(),
                            compact = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        if (!connected) {
            item {
                TestsInfoCard(text = "当前未连接 GKD。测试记录仍会保存在本机，连接后可点击「重试同步」下发测试订阅。")
            }
        }

        if (syncError != null) {
            item {
                SyncErrorBanner(
                    message = syncError,
                    isSyncing = isSyncing,
                    onRetry = { controller.syncInlineTestsToGkd() },
                )
            }
        }

        if (state.items.isEmpty()) {
            item {
                GkdDashedEmptyState(
                    icon = GkdLucideIcons.ListChecks,
                    title = "暂无测试记录",
                    subtitle = "在规则库或工作区将规则加入测试后，可在此标记有效/无效并导入到 GKD",
                )
            }
        }

        if (sections.active.isNotEmpty()) {
            item { TestsSectionTitle(title = "进行中", count = sections.active.size) }
            items(items = sections.active, key = { "active-${it.id}" }) { item ->
                InlineTestCard(
                    item = item,
                    syncError = syncError,
                    isImporting = item.id in importingItemIds,
                    onMark = { status -> controller.markInlineTestResult(item.id, status) },
                    onEnd = { controller.endInlineTest(item.id) },
                    onRestart = { controller.restartInlineTest(item.id) },
                    onImport = { controller.importInlineTestItemToGkd(item) },
                    onDelete = { controller.deleteInlineTest(item.id) },
                )
            }
        }

        if (sections.finished.isNotEmpty()) {
            item { TestsSectionTitle(title = "已完成", count = sections.finished.size) }
            items(items = sections.finished, key = { "finished-${it.id}" }) { item ->
                InlineTestCard(
                    item = item,
                    syncError = syncError,
                    isImporting = item.id in importingItemIds,
                    onMark = { status -> controller.markInlineTestResult(item.id, status) },
                    onEnd = { controller.endInlineTest(item.id) },
                    onRestart = { controller.restartInlineTest(item.id) },
                    onImport = { controller.importInlineTestItemToGkd(item) },
                    onDelete = { controller.deleteInlineTest(item.id) },
                )
            }
        }
    }
}

@Composable
private fun TestsSectionTitle(title: String, count: Int) {
    val tokens = GkdTheme.tokens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = tokens.fontFamily,
            modifier = Modifier.weight(1f),
        )
        GkdStatusPill(text = "$count 条", tone = GkdPillTone.NEUTRAL)
    }
}

@Composable
private fun TestsInfoCard(text: String) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.surface2,
        border = BorderStroke(1.dp, tokens.border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = GkdLucideIcons.WifiOff,
                contentDescription = null,
                tint = tokens.muted,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = text,
                color = tokens.text2,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = tokens.fontFamily,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SyncErrorBanner(
    message: String,
    isSyncing: Boolean,
    onRetry: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.dangerSoft,
        contentColor = tokens.danger,
        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = GkdLucideIcons.AlertTriangle,
                    contentDescription = null,
                    tint = tokens.danger,
                    modifier = Modifier.size(16.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "同步失败",
                        color = tokens.danger,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                    )
                    Text(
                        text = message,
                        color = tokens.danger,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
            }
            GkdPrimaryButton(
                text = if (isSyncing) "正在同步…" else "重试同步",
                onClick = onRetry,
                icon = if (isSyncing) GkdLucideIcons.Loader2 else GkdLucideIcons.RefreshCw,
                enabled = !isSyncing,
                compact = true,
            )
        }
    }
}

@Composable
private fun InlineTestCard(
    item: InlineRuleTestItem,
    syncError: String?,
    isImporting: Boolean,
    onMark: (InlineTestStatus) -> Unit,
    onEnd: () -> Unit,
    onRestart: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val testing = item.status == InlineTestStatus.TESTING
    val imported = item.importedAt != null
    GkdCard(padding = PaddingValues(14.dp)) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title.ifBlank { "未命名测试规则" },
                        color = tokens.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${item.appName ?: item.app.name ?: item.app.id} · ${inlineSourceLabel(item)}",
                        color = tokens.muted,
                        fontSize = 11.5.sp,
                        fontFamily = tokens.fontFamily,
                    )
                }
                InlineStatusPill(item.status)
            }

            if (item.summary.isNotBlank()) {
                Text(
                    text = item.summary,
                    color = tokens.text2,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontFamily = tokens.fontFamily,
                )
            }

            val positionSummary = inlineTestItemPositionSummary(item)
            if ((syncError != null && testing) || imported || positionSummary != null) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (positionSummary != null) {
                        GkdStatusPill(
                            text = "偏移 · $positionSummary",
                            tone = if (positionSummary.contains("组级遗留")) {
                                GkdPillTone.WARN
                            } else {
                                GkdPillTone.PRIMARY
                            },
                        )
                    }
                    if (syncError != null && testing) {
                        GkdStatusPill(text = "待同步 GKD", tone = GkdPillTone.WARN)
                    }
                    if (imported) {
                        GkdStatusPill(text = "已写入 GKD 本地规则", tone = GkdPillTone.SUCCESS)
                    }
                }
            }
            if (positionSummary != null && testing) {
                Text(
                    text = "建议开启 GKD「轨迹提示」，真机一眼确认点击红点是否落在关闭按钮上。",
                    color = tokens.muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontFamily = tokens.fontFamily,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (testing) {
                    GkdPrimaryButton(
                        text = "有效",
                        onClick = { onMark(InlineTestStatus.VALID) },
                        icon = GkdLucideIcons.Check,
                        compact = true,
                    )
                    GkdDangerButton(
                        text = "无效",
                        onClick = { onMark(InlineTestStatus.INVALID) },
                        compact = true,
                    )
                    GkdTonalButton(
                        text = "结束",
                        onClick = onEnd,
                        compact = true,
                    )
                } else {
                    GkdTonalButton(
                        text = "重新测试",
                        onClick = onRestart,
                        icon = GkdLucideIcons.RotateCcw,
                        compact = true,
                    )
                    if (item.status != InlineTestStatus.VALID) {
                        GkdTonalButton(
                            text = "标为有效",
                            onClick = { onMark(InlineTestStatus.VALID) },
                            icon = GkdLucideIcons.Check,
                            compact = true,
                        )
                    }
                    if (item.status != InlineTestStatus.INVALID && item.status != InlineTestStatus.MISTOUCH) {
                        GkdDangerButton(
                            text = "标为无效",
                            onClick = { onMark(InlineTestStatus.INVALID) },
                            compact = true,
                        )
                    }
                    GkdPrimaryButton(
                        text = when {
                            imported -> "已写入 GKD"
                            isImporting -> "写入中…"
                            else -> "写入 GKD 本地规则"
                        },
                        onClick = onImport,
                        icon = if (isImporting) GkdLucideIcons.Loader2 else GkdLucideIcons.Download,
                        enabled = item.canImport && !imported && !isImporting,
                        compact = true,
                    )
                }
                GkdDangerButton(
                    text = "删除",
                    onClick = onDelete,
                    icon = GkdLucideIcons.Trash2,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun InlineStatusPill(status: InlineTestStatus) {
    val tone = when (status) {
        InlineTestStatus.TESTING -> GkdPillTone.PRIMARY
        InlineTestStatus.VALID -> GkdPillTone.SUCCESS
        InlineTestStatus.INVALID,
        InlineTestStatus.MISTOUCH,
        InlineTestStatus.OTHER,
        -> GkdPillTone.DANGER

        InlineTestStatus.TESTED,
        InlineTestStatus.ENDED,
        InlineTestStatus.IDLE,
        -> GkdPillTone.NEUTRAL
    }
    GkdStatusPill(text = inlineStatusLabel(status), tone = tone)
}
