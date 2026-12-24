package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

enum class InlineTestSource(val wire: String) {
    OFFLINE_SELECTOR("offline-selector"),
    AI_CANDIDATE("ai-candidate"),
    FLOW("flow"),
    ;

    companion object {
        fun fromWire(value: String): InlineTestSource? = entries.firstOrNull { it.wire == value }
    }
}

enum class InlineTestStatus(val wire: String) {
    IDLE("idle"),
    TESTING("testing"),
    TESTED("tested"),
    ENDED("ended"),
    VALID("valid"),
    INVALID("invalid"),
    MISTOUCH("mistouch"),
    OTHER("other"),
    ;

    companion object {
        fun fromWire(value: String): InlineTestStatus? = entries.firstOrNull { it.wire == value }
    }
}

enum class InlineAiMode(val wire: String) {
    SINGLE("single"),
    FLOW("flow"),
    ;

    companion object {
        fun fromWire(value: String): InlineAiMode? = entries.firstOrNull { it.wire == value }
    }
}

data class InlineRuleTestItem(
    val id: String,
    val source: InlineTestSource,
    val mode: InlineAiMode,
    val sourceKey: String,
    val title: String,
    val summary: String,
    val app: AppRuleDraft,
    val status: InlineTestStatus,
    val canImport: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val snapshotId: JsonElement? = null,
    val controlKey: String? = null,
    val appName: String? = null,
    val nodeId: JsonElement? = null,
    val selectorIndex: JsonElement? = null,
    val thumbnailUrl: String? = null,
    val aiSessionId: String? = null,
    val generation: Int? = null,
    val importedAt: Long? = null,
    val note: String? = null,
)

/**
 * 兼容现有 `gkd-rule-studio-inline-testing` JSON 的 AI 会话结构。
 * candidates / feedbackHistory 保留原始 JSON 元素，避免依赖尚未移植的 Stage 6 AI 模型。
 */
data class InlineAiSession(
    val id: String,
    val mode: InlineAiMode,
    val title: String,
    val originalPrompt: String,
    val contextSummary: String,
    val generation: Int = 0,
    val candidateIds: List<String> = emptyList(),
    val candidates: List<JsonElement> = emptyList(),
    val feedbackHistory: List<JsonElement> = emptyList(),
    val source: String? = null,
    val snapshotId: JsonElement? = null,
    val controlKey: String? = null,
    val appName: String? = null,
    val nodeId: JsonElement? = null,
    val selectorIndex: JsonElement? = null,
    val thumbnailUrl: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class InlineRuleTestingState(
    val version: Int = 1,
    val items: List<InlineRuleTestItem> = emptyList(),
    val aiSessions: List<InlineAiSession> = emptyList(),
    val updatedAt: Long? = null,
)

data class StartOfflineCandidateInput(
    val mode: InlineAiMode,
    val sourceKey: String,
    val title: String,
    val summary: String,
    val app: AppRuleDraft,
    val snapshotId: JsonElement? = null,
    val controlKey: String? = null,
    val appName: String? = null,
    val nodeId: JsonElement? = null,
    val selectorIndex: JsonElement? = null,
    val thumbnailUrl: String? = null,
)

/** 初始空状态，版本 1，空 items 和 sessions。 */
fun createEmptyInlineRuleTestingState(): InlineRuleTestingState = InlineRuleTestingState(
    version = 1,
    items = emptyList(),
    aiSessions = emptyList(),
)

/**
 * 把算法候选加入测试集合（脱机 selector）。相同 sourceKey 覆盖原有条目，
 * 同一 controlKey 只保留一条 testing，旧条目自动转为 tested。
 */
fun startOfflineCandidateTest(
    state: InlineRuleTestingState,
    input: StartOfflineCandidateInput,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState {
    val id = inlineItemId(
        source = InlineTestSource.OFFLINE_SELECTOR,
        mode = input.mode,
        snapshotId = input.snapshotId,
        controlKey = input.controlKey,
        sourceKey = input.sourceKey,
    )
    val existing = findItem(state, id)
    val item = InlineRuleTestItem(
        id = id,
        source = InlineTestSource.OFFLINE_SELECTOR,
        mode = input.mode,
        snapshotId = input.snapshotId,
        controlKey = input.controlKey,
        sourceKey = input.sourceKey,
        title = input.title,
        summary = input.summary,
        appName = input.appName,
        nodeId = input.nodeId,
        selectorIndex = input.selectorIndex,
        thumbnailUrl = input.thumbnailUrl,
        app = input.app,
        status = InlineTestStatus.TESTING,
        canImport = false,
        createdAt = existing?.createdAt ?: now,
        updatedAt = now,
        importedAt = existing?.importedAt,
    )
    return upsertInlineTestItem(state, item, now)
}

/** 结束单条正在进行的测试（状态置为 tested 并允许导入）。 */
fun removeInlineTestItem(
    state: InlineRuleTestingState,
    itemId: String,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState = markInlineTestItemResult(state, itemId, InlineTestStatus.TESTED, now)

fun deleteInlineTestItem(
    state: InlineRuleTestingState,
    itemId: String,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState = state.copy(
    items = state.items.filter { it.id != itemId },
    updatedAt = now,
)

fun markInlineTestItemResult(
    state: InlineRuleTestingState,
    itemId: String,
    status: InlineTestStatus,
    now: Long = System.currentTimeMillis(),
    note: String? = null,
): InlineRuleTestingState = state.copy(
    items = state.items.map { item ->
        if (item.id == itemId) {
            item.copy(
                status = status,
                canImport = status == InlineTestStatus.VALID || status == InlineTestStatus.TESTED,
                updatedAt = now,
                note = note,
            )
        } else {
            item
        }
    },
    updatedAt = now,
)

fun restartInlineTestItem(
    state: InlineRuleTestingState,
    itemId: String,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState {
    val existing = findItem(state, itemId) ?: return state
    val restarted = existing.copy(
        status = InlineTestStatus.TESTING,
        canImport = false,
        updatedAt = now,
    )
    return upsertInlineTestItem(state, restarted, now)
}

fun markInlineTestItemImported(
    state: InlineRuleTestingState,
    itemId: String,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState {
    if (state.items.none { it.id == itemId }) return state
    return state.copy(
        items = state.items.map { item ->
            if (item.id == itemId) {
                item.copy(importedAt = now, updatedAt = now)
            } else {
                item
            }
        },
        updatedAt = now,
    )
}

/** 结束全部进行中的测试，使其从活跃订阅移除但保留测试历史。 */
fun endAllInlineTests(
    state: InlineRuleTestingState,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState {
    if (state.items.none { it.status == InlineTestStatus.TESTING }) return state
    return state.copy(
        items = state.items.map { item ->
            if (item.status == InlineTestStatus.TESTING) {
                item.copy(
                    status = InlineTestStatus.TESTED,
                    canImport = true,
                    updatedAt = now,
                )
            } else {
                item
            }
        },
        updatedAt = now,
    )
}

/** 清理所有已完成条目，仅保留仍在 testing 的条目。 */
fun clearFinishedInlineTestItems(
    state: InlineRuleTestingState,
    now: Long = System.currentTimeMillis(),
): InlineRuleTestingState {
    val remaining = state.items.filter { it.status == InlineTestStatus.TESTING }
    if (remaining.size == state.items.size) return state
    return state.copy(items = remaining, updatedAt = now)
}

/** 只保留可持久化的条目：脱机 selector 与仍关联现存 AI session 的 AI 候选。 */
fun prunePersistentInlineRuleTestingState(
    state: InlineRuleTestingState,
): InlineRuleTestingState {
    val sessionIds = state.aiSessions.map { it.id }.toSet()
    return state.copy(
        items = state.items.filter { item ->
            when (item.source) {
                InlineTestSource.OFFLINE_SELECTOR -> true
                InlineTestSource.AI_CANDIDATE ->
                    !item.aiSessionId.isNullOrEmpty() && item.aiSessionId in sessionIds
                InlineTestSource.FLOW -> false
            }
        },
    )
}

/** 整合当前测试集合（items）→ 发给 GKD 的完整订阅 payload。 */
fun buildActiveTestSubscription(
    state: InlineRuleTestingState,
): TestSubscriptionDraft = state.items
    .filter { it.status == InlineTestStatus.TESTING }
    .fold(createEmptyTestSubscription()) { draft, item ->
        addAppDraftToTestSubscription(draft, item.app)
    }

fun findInlineTestItem(
    state: InlineRuleTestingState,
    source: InlineTestSource,
    mode: InlineAiMode,
    snapshotId: JsonElement?,
    controlKey: String?,
    sourceKey: String,
): InlineRuleTestItem? = findItem(
    state,
    inlineItemId(source, mode, snapshotId, controlKey, sourceKey),
)

fun aiCandidateSourceKey(
    aiSessionId: String,
    candidateId: String,
    generation: Int = 0,
): String = "$aiSessionId:$candidateId:$generation"

private fun upsertInlineTestItem(
    state: InlineRuleTestingState,
    item: InlineRuleTestItem,
    now: Long,
): InlineRuleTestingState {
    val exists = state.items.any { it.id == item.id }
    val items = state.items.map { current ->
        when {
            current.id == item.id -> item
            item.status == InlineTestStatus.TESTING &&
                !item.controlKey.isNullOrEmpty() &&
                current.controlKey == item.controlKey &&
                current.status == InlineTestStatus.TESTING ->
                current.copy(
                    status = InlineTestStatus.TESTED,
                    canImport = true,
                    updatedAt = now,
                )
            else -> current
        }
    }
    return state.copy(
        items = if (exists) items else items + item,
        updatedAt = now,
    )
}

private fun findItem(state: InlineRuleTestingState, itemId: String): InlineRuleTestItem? =
    state.items.firstOrNull { it.id == itemId }

private fun inlineItemId(
    source: InlineTestSource,
    mode: InlineAiMode,
    snapshotId: JsonElement?,
    controlKey: String?,
    sourceKey: String,
): String {
    val snapshotLabel = when (snapshotId) {
        null, is JsonNull -> "no-snapshot"
        else -> jsonScalarText(snapshotId)
    }
    return listOf(
        source.wire,
        mode.wire,
        snapshotLabel,
        controlKey ?: "no-control",
        sourceKey,
    ).joinToString("|")
}

private fun jsonScalarText(value: JsonElement): String = when (value) {
    is JsonPrimitive -> value.content
    else -> value.toString()
}
