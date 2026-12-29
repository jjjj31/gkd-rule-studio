package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.ai.AiAutoTuneApplyResult
import com.gkdrulebuilder.android.ai.AiAutoTunePatch
import com.gkdrulebuilder.android.ai.AiChatCompletionResult
import com.gkdrulebuilder.android.ai.AiChatMessage
import com.gkdrulebuilder.android.ai.AiHttpService
import com.gkdrulebuilder.android.ai.AiModelProfileStore
import com.gkdrulebuilder.android.ai.AiProfileStore
import com.gkdrulebuilder.android.ai.applyAutoTunePatch
import com.gkdrulebuilder.android.ai.getActiveAiProfile
import com.gkdrulebuilder.android.ai.normalizeAiProfileStore
import com.gkdrulebuilder.android.ai.redactSecrets
import com.gkdrulebuilder.android.domain.ai.AiAutoRepairAssessment
import com.gkdrulebuilder.android.domain.ai.AiCandidateVerification
import com.gkdrulebuilder.android.domain.ai.AiCandidateVerificationOptions
import com.gkdrulebuilder.android.domain.ai.AiMaxTokensField
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiRepairResult
import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.ai.RerankedAiCandidatesResult
import com.gkdrulebuilder.android.domain.ai.assessAiAutoRepairNeed
import com.gkdrulebuilder.android.domain.ai.buildAiThinkingParams
import com.gkdrulebuilder.android.domain.ai.deduplicateCandidatesByRule
import com.gkdrulebuilder.android.domain.ai.normalizeAiConfig
import com.gkdrulebuilder.android.domain.ai.parseAiCandidates
import com.gkdrulebuilder.android.domain.ai.repairAiCandidate
import com.gkdrulebuilder.android.domain.ai.rerankAiCandidates
import com.gkdrulebuilder.android.domain.ai.resolveAiMaxTokensField
import com.gkdrulebuilder.android.domain.ai.verifyAiCandidates
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import com.gkdrulebuilder.android.domain.rules.validateAppRuleAgainstSnapshot
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

const val WORKSPACE_UI_PREFS = "gkd_ui_prefs"
const val WORKSPACE_AI_PROFILES_KEY = "gkd-rule-studio-ai-profiles"
const val WORKSPACE_AI_CONFIG_KEY = "gkd-rule-studio-ai-config"

private val workspaceAiJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

data class WorkspaceAiConfigSnapshot(
    val config: AiModelConfig = AiModelConfig(),
    val profileName: String = "",
    val profileCount: Int = 0,
    val isConfigured: Boolean = false,
)

fun parseWorkspaceAiConfig(
    rawProfiles: String?,
    rawConfig: String?,
): WorkspaceAiConfigSnapshot {
    val profilesText = rawProfiles?.trim().orEmpty()
    if (profilesText.isNotEmpty()) {
        val root = runCatching { workspaceAiJson.parseToJsonElement(profilesText) }
            .getOrNull() as? JsonObject
        if (root != null) {
            val profiles = (root["profiles"] as? JsonArray)
                ?.mapNotNull { element ->
                    val obj = element as? JsonObject ?: return@mapNotNull null
                    val id = obj.workspaceString("id").orEmpty().trim()
                    val name = obj.workspaceString("name").orEmpty().trim()
                    val config = parseWorkspaceAiConfigObject(obj["config"] as? JsonObject)
                    id to (name to config)
                }
                .orEmpty()
            if (profiles.isNotEmpty()) {
                val activeId = root.workspaceString("activeId").orEmpty().trim()
                val active = profiles.firstOrNull { it.first == activeId } ?: profiles.first()
                val config = normalizeAiConfig(active.second.second)
                return WorkspaceAiConfigSnapshot(
                    config = config,
                    profileName = active.second.first,
                    profileCount = profiles.size,
                    isConfigured = isWorkspaceAiConfigured(config),
                )
            }
        }
    }

    val legacyText = rawConfig?.trim().orEmpty()
    if (legacyText.isNotEmpty()) {
        val obj = runCatching { workspaceAiJson.parseToJsonElement(legacyText) }
            .getOrNull() as? JsonObject
        if (obj != null) {
            val config = normalizeAiConfig(parseWorkspaceAiConfigObject(obj))
            return WorkspaceAiConfigSnapshot(
                config = config,
                profileName = "",
                profileCount = 1,
                isConfigured = isWorkspaceAiConfigured(config),
            )
        }
    }

    val fallback = normalizeAiConfig(AiModelConfig())
    return WorkspaceAiConfigSnapshot(
        config = fallback,
        profileName = "",
        profileCount = 0,
        isConfigured = false,
    )
}

fun isWorkspaceAiConfigured(config: AiModelConfig): Boolean =
    config.baseURL.isNotBlank() &&
        config.apiKey.isNotBlank() &&
        config.model.isNotBlank()

fun workspaceAiConfigSnapshot(store: AiModelProfileStore): WorkspaceAiConfigSnapshot {
    val normalized = normalizeAiProfileStore(store)
    val active = getActiveAiProfile(normalized)
    val config = normalizeAiConfig(active?.config ?: AiModelConfig())
    return WorkspaceAiConfigSnapshot(
        config = config,
        profileName = active?.name.orEmpty(),
        profileCount = normalized.profiles.size,
        isConfigured = isWorkspaceAiConfigured(config),
    )
}

fun applyAiAutoTunePatchToConfig(
    config: AiModelConfig,
    patch: AiAutoTunePatch,
): AiModelConfig {
    if (patch.isEmpty) return normalizeAiConfig(config)
    return normalizeAiConfig(
        config.copy(
            maxTokens = patch.maxTokens ?: config.maxTokens,
            maxTokensCeiling = patch.maxTokensCeiling ?: config.maxTokensCeiling,
            maxTokensField = patch.maxTokensField ?: config.maxTokensField,
            thinkingUnsupported = patch.thinkingUnsupported ?: config.thinkingUnsupported,
        ),
    )
}

data class WorkspaceAiProfileSelection(
    val profileId: String?,
    val profileName: String,
    val config: AiModelConfig,
    val profileCount: Int,
)

interface WorkspaceAiProfileGateway {
    fun loadSnapshot(): WorkspaceAiConfigSnapshot
    fun loadSelection(): WorkspaceAiProfileSelection?
    fun applyAutoTune(
        originConfig: AiModelConfig,
        patch: AiAutoTunePatch,
    ): AiAutoTuneApplyResult
}

object UnconfiguredWorkspaceAiProfileGateway : WorkspaceAiProfileGateway {
    private val snapshot = WorkspaceAiConfigSnapshot()

    override fun loadSnapshot(): WorkspaceAiConfigSnapshot = snapshot

    override fun loadSelection(): WorkspaceAiProfileSelection? = null

    override fun applyAutoTune(
        originConfig: AiModelConfig,
        patch: AiAutoTunePatch,
    ): AiAutoTuneApplyResult = AiAutoTuneApplyResult(
        store = normalizeAiProfileStore(AiModelProfileStore(activeId = "", profiles = emptyList())),
        updatedProfile = null,
        skippedReason = "profile-missing",
    )
}

class StoreWorkspaceAiProfileGateway(
    private val store: AiProfileStore,
) : WorkspaceAiProfileGateway {
    override fun loadSnapshot(): WorkspaceAiConfigSnapshot =
        workspaceAiConfigSnapshot(store.loadStore())

    override fun loadSelection(): WorkspaceAiProfileSelection? {
        val state = store.loadStore()
        val active = getActiveAiProfile(state) ?: return null
        return WorkspaceAiProfileSelection(
            profileId = active.id,
            profileName = active.name,
            config = normalizeAiConfig(active.config),
            profileCount = state.profiles.size,
        )
    }

    override fun applyAutoTune(
        originConfig: AiModelConfig,
        patch: AiAutoTunePatch,
    ): AiAutoTuneApplyResult {
        val state = store.loadStore()
        val active = getActiveAiProfile(state)
            ?: return AiAutoTuneApplyResult(state, null, "profile-missing")
        return applyAutoTunePatch(state, active.id, originConfig, patch).also { result ->
            if (result.updatedProfile != null) {
                store.saveStore(result.store)
            }
        }
    }
}

fun interface WorkspaceAiImageEncoder {
    fun encode(
        snapshot: NormalizedSnapshot,
        highlightNode: NormalizedSnapshotNode?,
        screenshotBytes: ByteArray,
        mimeType: String,
    ): String?

    fun encodeWithOffset(
        snapshot: NormalizedSnapshot,
        highlightNode: NormalizedSnapshotNode?,
        offsetPoint: PositionPixelPoint?,
        screenshotBytes: ByteArray,
        mimeType: String,
    ): String? = encode(snapshot, highlightNode, screenshotBytes, mimeType)
}

private fun parseWorkspaceAiConfigObject(obj: JsonObject?): AiModelConfig {
    val defaults = AiModelConfig()
    if (obj == null) return defaults
    return AiModelConfig(
        baseURL = obj.workspaceString("baseURL") ?: defaults.baseURL,
        apiKey = obj.workspaceString("apiKey") ?: defaults.apiKey,
        model = obj.workspaceString("model") ?: defaults.model,
        temperature = obj.workspaceDouble("temperature") ?: defaults.temperature,
        timeoutMs = obj.workspaceDouble("timeoutMs")?.roundToInt() ?: defaults.timeoutMs,
        supportsMultimodal = obj.workspaceBoolean("supportsMultimodal") ?: false,
        thinkingLevel = obj.workspaceString("thinkingLevel")
            ?.let(AiThinkingLevel::fromWire)
            ?: defaults.thinkingLevel,
        maxTokens = obj.workspaceDouble("maxTokens")?.roundToInt() ?: defaults.maxTokens,
        maxTokensCeiling = obj.workspaceDouble("maxTokensCeiling")?.roundToInt() ?: 0,
        maxTokensField = obj.workspaceString("maxTokensField")
            ?.let(AiMaxTokensField::fromWire)
            ?: AiMaxTokensField.AUTO,
        thinkingUnsupported = obj.workspaceBoolean("thinkingUnsupported") ?: false,
    )
}

private fun JsonObject.workspaceString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return if (primitive.isString) primitive.content else null
}

private fun JsonObject.workspaceDouble(key: String): Double? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.content.toDoubleOrNull()
}

private fun JsonObject.workspaceBoolean(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return when (primitive.content.trim().lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

data class WorkspaceAiMessage(
    val role: String,
    val content: String,
)

data class AiGenerateRequest(
    val config: AiModelConfig,
    val systemPrompt: String,
    val userPrompt: String,
    val mode: WorkspaceMode = WorkspaceMode.SINGLE,
    val history: List<WorkspaceAiMessage> = emptyList(),
    val imageUrl: String? = null,
    val onConfigAdjusted: (AiAutoTunePatch) -> Unit = {},
    val onCompletion: (AiChatCompletionResult) -> Unit = {},
)

fun interface WorkspaceAiRequestBridge {
    suspend fun generate(request: AiGenerateRequest): String
}

/**
 * 正式接入 W17 [AiHttpService] 的 OpenAI 兼容请求桥：
 * 统一复用多模态降级、思考档位降级、max_tokens 自愈与脱敏错误信息；
 * 同时把服务端接受的 `autoTunePatch` 回调给工作区控制器写回配置。
 */
class WorkspaceHttpAiRequestBridge(
    private val httpService: AiHttpService = AiHttpService(),
) : WorkspaceAiRequestBridge {
    override suspend fun generate(request: AiGenerateRequest): String =
        withContext(Dispatchers.IO) {
            val config = normalizeAiConfig(request.config)
            val messages = buildWorkspaceAiChatMessages(request)
            val result = httpService.requestChatCompletion(
                config = config,
                messages = messages,
                onConfigAdjusted = request.onConfigAdjusted,
            )
            request.onCompletion(result)
            result.content
        }
}

fun buildWorkspaceAiGenerateUserText(
    mode: WorkspaceMode,
    prompt: String,
    hasImage: Boolean,
): String = buildString {
    append(if (mode == WorkspaceMode.FLOW) "请生成多步骤流程规则候选。" else "请生成单步规则候选。")
    appendLine()
    appendLine("候选必须按诊断矩阵覆盖不同失败原因，不要只改标题或重复同一种 selector。")
    if (hasImage) {
        appendLine("已附带当前快照截图，请结合截图视觉位置、节点树和候选 selector 判断真实按钮层。")
    }
    appendLine("下面是工具生成的关键上下文 prompt：")
    appendLine()
    append(prompt)
}

fun buildWorkspaceAiAutoRepairUserText(
    originalPrompt: String,
    failurePrompt: String,
    hasImage: Boolean,
): String = buildString {
    appendLine("上一轮候选未能直接通过本地静态快照验靶或稳定性检查，请严格对照下面的失败诊断直接修正并重新返回 2-3 个候选。")
    if (hasImage) {
        appendLine("已附带当前快照截图，请结合视觉布局和同屏文案锚点修正。")
    }
    appendLine()
    appendLine(failurePrompt)
    appendLine()
    appendLine("原始快照上下文参考：")
    appendLine(originalPrompt)
    appendLine()
    append("重要：只返回一个单一 JSON5 对象，将修正后的所有候选放入同一个 candidates 数组：{ candidates: [...] }。不要返回 Markdown 解释或测试反馈格式。")
}

fun buildWorkspaceAiFeedbackUserText(
    mode: WorkspaceMode,
    feedbackPrompt: String,
    hasImage: Boolean,
): String = buildString {
    appendLine(
        if (mode == WorkspaceMode.FLOW) {
            "用户测试了一个流程规则候选，请根据反馈修正并重新给出 1-3 个候选。"
        } else {
            "用户测试了一个单步规则候选，请根据反馈修正并重新给出 1-3 个候选。"
        },
    )
    if (hasImage) {
        appendLine("已附带当前会话截图，请结合截图和测试反馈修正规则。")
    }
    appendLine()
    appendLine(feedbackPrompt)
}

fun buildWorkspaceAiChatMessages(request: AiGenerateRequest): List<AiChatMessage> {
    val messages = mutableListOf<AiChatMessage>()
    if (request.systemPrompt.isNotBlank()) {
        messages.add(AiChatMessage.text("system", request.systemPrompt))
    }
    request.history.forEach { message ->
        if (message.content.isNotBlank()) {
            messages.add(AiChatMessage.text(message.role, message.content))
        }
    }
    val imageUrl = request.imageUrl
        ?.takeIf { it.isNotBlank() && request.config.supportsMultimodal }
    messages.add(AiChatMessage.user(request.userPrompt, imageUrl))
    return messages
}

internal fun buildWorkspaceAiRequestBody(
    config: AiModelConfig,
    request: AiGenerateRequest,
): JsonObject {
    val messages = buildJsonArray {
        if (request.systemPrompt.isNotBlank()) {
            add(
                buildJsonObject {
                    put("role", "system")
                    put("content", request.systemPrompt)
                },
            )
        }
        request.history.forEach { message ->
            if (message.content.isNotBlank()) {
                add(
                    buildJsonObject {
                        put("role", message.role)
                        put("content", message.content)
                    },
                )
            }
        }
        val imageUrl = request.imageUrl
            ?.takeIf { it.isNotBlank() && config.supportsMultimodal }
        if (imageUrl == null) {
            add(
                buildJsonObject {
                    put("role", "user")
                    put("content", request.userPrompt)
                },
            )
        } else {
            add(
                buildJsonObject {
                    put("role", "user")
                    put(
                        "content",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", request.userPrompt)
                                },
                            )
                            add(
                                buildJsonObject {
                                    put("type", "image_url")
                                    put(
                                        "image_url",
                                        buildJsonObject { put("url", imageUrl) },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }
    }
    val maxTokens = if (config.maxTokensCeiling > 0) {
        minOf(config.maxTokens, config.maxTokensCeiling)
    } else {
        config.maxTokens
    }
    return buildJsonObject {
        put("model", config.model)
        put("temperature", config.temperature)
        put("messages", messages)
        val maxTokensField = resolveAiMaxTokensField(config)
        if (maxTokensField != AiMaxTokensField.AUTO) {
            put(maxTokensField.wire, maxTokens)
        }
        if (!config.thinkingUnsupported) {
            val thinking = buildAiThinkingParams(config.model, config.thinkingLevel)
            thinking.forEach { (key, value) -> put(key, value) }
        }
    }
}

fun summarizeWorkspaceAiTextForLog(text: String, maxChars: Int = 600): String {
    val compact = text.replace(Regex("\\s+"), " ").trim()
    if (compact.isEmpty()) return "<empty>"
    if (compact.length <= maxChars) return compact
    val head = (maxChars * 2) / 3
    val tail = (maxChars - head - 5).coerceAtLeast(0)
    return compact.take(head) + " ... " + compact.takeLast(tail)
}

fun redactWorkspaceAiSecret(text: String, apiKey: String): String {
    val trimmedKey = apiKey.trim()
    val secrets = if (trimmedKey.isEmpty()) emptyList() else listOf(trimmedKey)
    var result = redactSecrets(text, secrets, "***")
    result = result.replace(Regex("""sk-[A-Za-z0-9_-]{6,}"""), "***")
    result = result.replace(Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]+""")) { match ->
        "${match.groupValues[1]}***"
    }
    return result
}

data class WorkspaceAiFeedbackRound(
    val generation: Int,
    val summary: String,
    val createdAt: Long,
)

data class WorkspaceAiCandidateResult(
    val candidate: AiRuleCandidate,
    val verification: AiCandidateVerification? = null,
    val repaired: Boolean = false,
    val repairChanges: List<String> = emptyList(),
    val hitNodeIds: List<Int> = emptyList(),
    val supportNodeIds: List<Int> = emptyList(),
)

data class WorkspaceAiSession(
    val id: String,
    val mode: WorkspaceMode,
    val snapshotId: Long?,
    val controlKey: String?,
    val title: String,
    val contextSummary: String,
    val originalPrompt: String,
    val appName: String? = null,
    val nodeId: Int? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val generation: Int = 0,
    val results: List<WorkspaceAiCandidateResult> = emptyList(),
    val selectedCandidateId: String? = null,
    val feedbackHistory: List<WorkspaceAiFeedbackRound> = emptyList(),
    val lastRawResponse: String? = null,
    val staticFailurePrompt: String? = null,
    val desiredOffsetPoint: PositionPixelPoint? = null,
    val isClickPositionMode: Boolean = false,
) {
    val candidates: List<AiRuleCandidate> get() = results.map { it.candidate }

    val selectedResult: WorkspaceAiCandidateResult?
        get() = results.firstOrNull { it.candidate.id == selectedCandidateId } ?: results.firstOrNull()
}

data class WorkspaceAiSessionStore(
    val sessions: List<WorkspaceAiSession> = emptyList(),
    val activeSessionId: String? = null,
    val nextId: Int = 1,
) {
    val activeSession: WorkspaceAiSession?
        get() = sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()

    fun createSession(
        mode: WorkspaceMode,
        snapshotId: Long?,
        controlKey: String?,
        contextSummary: String,
        originalPrompt: String,
        title: String = "",
        appName: String? = null,
        nodeId: Int? = null,
        desiredOffsetPoint: PositionPixelPoint? = null,
        isClickPositionMode: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): WorkspaceAiSessionStore {
        var sequence = nextId.coerceAtLeast(1)
        var id = "ai-session-$sequence"
        while (sessions.any { it.id == id }) {
            sequence += 1
            id = "ai-session-$sequence"
        }
        val resolvedTitle = title.trim().ifEmpty { "AI 会话 $sequence" }
        val session = WorkspaceAiSession(
            id = id,
            mode = mode,
            snapshotId = snapshotId,
            controlKey = controlKey,
            title = resolvedTitle,
            contextSummary = contextSummary,
            originalPrompt = originalPrompt,
            appName = appName,
            nodeId = nodeId,
            createdAt = now,
            updatedAt = now,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        )
        return copy(
            sessions = sessions + session,
            activeSessionId = id,
            nextId = sequence + 1,
        )
    }

    fun selectSession(sessionId: String): WorkspaceAiSessionStore {
        if (sessions.none { it.id == sessionId }) return this
        if (activeSessionId == sessionId) return this
        return copy(activeSessionId = sessionId)
    }

    fun deleteSession(sessionId: String): WorkspaceAiSessionStore {
        val index = sessions.indexOfFirst { it.id == sessionId }
        if (index < 0) return this
        val remaining = sessions.filterNot { it.id == sessionId }
        val nextActive = when {
            remaining.isEmpty() -> null
            activeSessionId == sessionId -> {
                val neighbour = remaining[index.coerceIn(0, remaining.lastIndex)]
                neighbour.id
            }
            remaining.any { it.id == activeSessionId } -> activeSessionId
            else -> remaining.first().id
        }
        return copy(sessions = remaining, activeSessionId = nextActive)
    }

    fun updateSession(
        sessionId: String,
        transform: (WorkspaceAiSession) -> WorkspaceAiSession,
    ): WorkspaceAiSessionStore {
        if (sessions.none { it.id == sessionId }) return this
        return copy(
            sessions = sessions.map { session ->
                if (session.id == sessionId) transform(session) else session
            },
        )
    }

    fun setResults(
        sessionId: String,
        results: List<WorkspaceAiCandidateResult>,
        rawResponse: String?,
        staticFailurePrompt: String?,
        now: Long = System.currentTimeMillis(),
    ): WorkspaceAiSessionStore = updateSession(sessionId) { session ->
        session.copy(
            generation = session.generation + 1,
            results = results,
            selectedCandidateId = results.firstOrNull()?.candidate?.id,
            lastRawResponse = rawResponse,
            staticFailurePrompt = staticFailurePrompt,
            updatedAt = now,
        )
    }

    fun setGeneration(
        sessionId: String,
        generation: Int,
        results: List<WorkspaceAiCandidateResult>,
        rawResponse: String?,
        staticFailurePrompt: String? = null,
        now: Long = System.currentTimeMillis(),
    ): WorkspaceAiSessionStore = updateSession(sessionId) { session ->
        session.copy(
            generation = generation,
            results = results,
            selectedCandidateId = results.firstOrNull()?.candidate?.id,
            lastRawResponse = rawResponse,
            staticFailurePrompt = staticFailurePrompt,
            updatedAt = now,
        )
    }

    fun selectCandidate(
        sessionId: String,
        candidateId: String,
    ): WorkspaceAiSessionStore = updateSession(sessionId) { session ->
        if (session.results.none { it.candidate.id == candidateId }) {
            session
        } else {
            session.copy(selectedCandidateId = candidateId)
        }
    }

    fun updateResultsInPlace(
        sessionId: String,
        results: List<WorkspaceAiCandidateResult>,
        now: Long = System.currentTimeMillis(),
    ): WorkspaceAiSessionStore = updateSession(sessionId) { session ->
        val keepSelected = session.selectedCandidateId
            ?.takeIf { selected -> results.any { it.candidate.id == selected } }
            ?: results.firstOrNull()?.candidate?.id
        session.copy(
            results = results,
            selectedCandidateId = keepSelected,
            updatedAt = now,
        )
    }

    fun appendFeedback(
        sessionId: String,
        round: WorkspaceAiFeedbackRound,
    ): WorkspaceAiSessionStore = updateSession(sessionId) { session ->
        session.copy(
            feedbackHistory = session.feedbackHistory + round,
            updatedAt = round.createdAt,
        )
    }
}

data class WorkspaceAiAnalyzeResult(
    val results: List<WorkspaceAiCandidateResult>,
    val bestPassed: Boolean,
    val repairedCount: Int,
    val hasStaticFailure: Boolean,
    val staticFailurePrompt: String?,
    val reranked: RerankedAiCandidatesResult? = null,
    val verificationByCandidateId: Map<String, AiCandidateVerification> = emptyMap(),
)

object WorkspaceAiCandidateAnalyzer {
    fun analyzeRawReply(
        snapshot: NormalizedSnapshot,
        pickedNode: NormalizedSnapshotNode?,
        rawReply: String,
        allowActionDelay: Boolean = false,
        desiredOffsetPoint: PositionPixelPoint? = null,
        isClickPositionMode: Boolean = false,
    ): WorkspaceAiAnalyzeResult {
        val trimmed = rawReply.trim()
        require(trimmed.isNotEmpty()) { "请先粘贴外部 AI 回复（包含 JSON5 代码块或 { candidates: [...] }）" }
        val parsed = try {
            parseAiCandidates(trimmed)
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: "JSON5 解析失败"
            throw IllegalArgumentException("解析外部 AI 回复失败：$detail。请确认回复包含完整的 { candidates: [...] } JSON5 代码块。")
        }
        require(parsed.isNotEmpty()) {
            "未从回复中解析出任何候选规则，请确认回复包含完整的 ```json5 { candidates: [...] } 代码块"
        }
        return analyzeCandidates(
            snapshot = snapshot,
            pickedNode = pickedNode,
            rawCandidates = parsed,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        )
    }

    fun analyzeCandidates(
        snapshot: NormalizedSnapshot,
        pickedNode: NormalizedSnapshotNode?,
        rawCandidates: List<AiRuleCandidate>,
        allowActionDelay: Boolean = false,
        desiredOffsetPoint: PositionPixelPoint? = null,
        isClickPositionMode: Boolean = false,
    ): WorkspaceAiAnalyzeResult {
        val repairs: List<AiRepairResult> = rawCandidates.map { candidate ->
            repairAiCandidate(candidate, snapshot, pickedNode)
        }
        val repairedCandidates = repairs.map { it.candidate }
        val repairMetadata = repairs.associate { repair ->
            repair.candidate.id to (repair.repaired to repair.changes)
        }
        return analyzePreparedCandidates(
            snapshot = snapshot,
            pickedNode = pickedNode,
            candidates = repairedCandidates,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
            repairMetadata = repairMetadata,
        )
    }

    fun analyzePreparedCandidates(
        snapshot: NormalizedSnapshot,
        pickedNode: NormalizedSnapshotNode?,
        candidates: List<AiRuleCandidate>,
        allowActionDelay: Boolean = false,
        desiredOffsetPoint: PositionPixelPoint? = null,
        isClickPositionMode: Boolean = false,
        repairMetadata: Map<String, Pair<Boolean, List<String>>> = emptyMap(),
    ): WorkspaceAiAnalyzeResult {
        val options = AiCandidateVerificationOptions(
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        )
        val repairedCandidates = candidates
        val explicitVerifications = verifyAiCandidates(
            snapshot = snapshot,
            candidates = repairedCandidates,
            pickedNode = pickedNode,
            options = options,
        )
        val reranked = rerankAiCandidates(
            snapshot = snapshot,
            candidates = repairedCandidates,
            pickedNode = pickedNode,
            options = options,
        )
        val explicitById = explicitVerifications.associateBy { it.candidateId }
        val rerankVerificationById = reranked.verifications.associateBy { it.candidateId }
        val supportById = repairedCandidates.associate { candidate ->
            val supportIds = validateAppRuleAgainstSnapshot(snapshot, candidate.app)
                .flatMap { validation -> validation.supportNodes }
                .map { node -> node.id }
                .distinct()
            candidate.id to supportIds
        }

        val results = reranked.rankedCandidates.map { candidate ->
            val repair = repairMetadata[candidate.id]
            val verification = rerankVerificationById[candidate.id] ?: explicitById[candidate.id]
            val hitIds = verification?.matchedNodeIds.orEmpty().distinct()
            val supportIds = supportById[candidate.id].orEmpty().filter { it !in hitIds }
            WorkspaceAiCandidateResult(
                candidate = candidate,
                verification = verification,
                repaired = repair?.first == true,
                repairChanges = repair?.second.orEmpty(),
                hitNodeIds = hitIds,
                supportNodeIds = supportIds,
            )
        }
        val hasStaticFailure = results.any { result ->
            val verification = result.verification
            verification == null ||
                verification.status != AiVerificationStatus.PASS ||
                !verification.allRulesPass
        }
        val staticFailurePrompt = if (hasStaticFailure && results.isNotEmpty()) {
            buildExternalStaticFailurePrompt(
                candidates = results.map { it.candidate },
                verifications = results.mapNotNull { it.verification },
                snapshot = snapshot,
                pickedNode = pickedNode,
                options = options,
            )
        } else {
            null
        }
        return WorkspaceAiAnalyzeResult(
            results = results,
            bestPassed = reranked.bestPassed,
            repairedCount = repairMetadata.values.count { it.first },
            hasStaticFailure = hasStaticFailure,
            staticFailurePrompt = staticFailurePrompt,
            reranked = reranked,
            verificationByCandidateId = explicitById,
        )
    }
}

data class WorkspaceAiAutoRepairRound(
    val triggered: Boolean,
    val succeeded: Boolean,
    val reasons: List<String>,
    val addedCandidateCount: Int = 0,
)

data class WorkspaceAiRunResult(
    val analyzed: WorkspaceAiAnalyzeResult,
    val rawResponse: String,
    val autoRepair: WorkspaceAiAutoRepairRound = WorkspaceAiAutoRepairRound(
        triggered = false,
        succeeded = false,
        reasons = emptyList(),
    ),
    val adjustmentApplied: Boolean = false,
)

fun assessAnalyzedAutoRepairNeed(
    snapshot: NormalizedSnapshot,
    analyzed: WorkspaceAiAnalyzeResult,
    pickedNode: NormalizedSnapshotNode?,
    allowActionDelay: Boolean = false,
    desiredOffsetPoint: PositionPixelPoint? = null,
    isClickPositionMode: Boolean = false,
): AiAutoRepairAssessment? {
    val reranked = analyzed.reranked ?: return null
    return assessAiAutoRepairNeed(
        snapshot = snapshot,
        reranked = reranked,
        pickedNode = pickedNode,
        options = AiCandidateVerificationOptions(
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        ),
    )
}

fun buildWorkspaceAiRepairPrompt(
    analyzed: WorkspaceAiAnalyzeResult,
    reasons: List<String>,
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    allowActionDelay: Boolean = false,
    desiredOffsetPoint: PositionPixelPoint? = null,
    isClickPositionMode: Boolean = false,
): String {
    val options = AiCandidateVerificationOptions(
        allowActionDelay = allowActionDelay,
        desiredOffsetPoint = desiredOffsetPoint,
        isClickPositionMode = isClickPositionMode,
    )
    val basePrompt = analyzed.staticFailurePrompt?.takeIf { it.isNotBlank() }
        ?: buildExternalStaticFailurePrompt(
            candidates = analyzed.results.map { it.candidate },
            verifications = analyzed.results.mapNotNull { it.verification },
            snapshot = snapshot,
            pickedNode = pickedNode,
            options = options,
        )
    if (reasons.isEmpty()) return basePrompt
    return buildString {
        appendLine(basePrompt)
        appendLine()
        appendLine("额外稳定性体检问题（请一并修正）：")
        reasons.forEach { reason -> appendLine("- $reason") }
    }.trim()
}

fun normalizeWorkspaceAiRepairCandidates(
    candidates: List<AiRuleCandidate>,
    usedIds: Set<String>,
    round: Int,
): List<AiRuleCandidate> {
    val taken = usedIds.toMutableSet()
    return candidates.mapIndexed { index, candidate ->
        val baseId = candidate.id.trim().ifEmpty { "ai-repair-r$round-${index + 1}" }
        var nextId = baseId
        if (!taken.add(nextId)) {
            var suffix = 1
            while (true) {
                val candidateId = "$baseId-r$round-$suffix"
                if (taken.add(candidateId)) {
                    nextId = candidateId
                    break
                }
                suffix += 1
            }
        }
        if (nextId == candidate.id) candidate else candidate.copy(id = nextId)
    }
}

/**
 * 静默自动修复闭环：首轮本地验靶/稳定性体检发现问题时，最多再发起 [maxRepairRounds] 轮
 * （工作区默认 1 轮）靶向返修，返修候选与首轮候选按规则核心指纹合并去重后重新排序。
 */
suspend fun executeWorkspaceAiWithAutoRepair(
    snapshot: NormalizedSnapshot,
    pickedNode: NormalizedSnapshotNode?,
    mode: WorkspaceMode,
    systemPrompt: String,
    originalPrompt: String,
    initialUserPrompt: String,
    initialConfig: AiModelConfig,
    bridge: WorkspaceAiRequestBridge,
    history: List<WorkspaceAiMessage> = emptyList(),
    allowActionDelay: Boolean = false,
    desiredOffsetPoint: PositionPixelPoint? = null,
    isClickPositionMode: Boolean = false,
    imageUrl: String? = null,
    maxRepairRounds: Int = 1,
    onAutoTunePatch: (AiAutoTunePatch) -> Unit = {},
    onLog: (String) -> Unit = {},
): WorkspaceAiRunResult {
    var activeConfig = normalizeAiConfig(initialConfig)
    var adjustmentApplied = false
    var lastCompletion: AiChatCompletionResult? = null
    val handleConfigAdjusted: (AiAutoTunePatch) -> Unit = { patch ->
        if (!patch.isEmpty) {
            adjustmentApplied = true
            activeConfig = applyAiAutoTunePatchToConfig(activeConfig, patch)
            onLog("config:adjusted ${patch.toJsonString()}")
            onAutoTunePatch(patch)
        }
    }
    val handleCompletion: (AiChatCompletionResult) -> Unit = { completion ->
        lastCompletion = completion
    }
    val hasImage = !imageUrl.isNullOrBlank() && activeConfig.supportsMultimodal

    val initialRequest = AiGenerateRequest(
        config = activeConfig,
        systemPrompt = systemPrompt,
        userPrompt = initialUserPrompt,
        mode = mode,
        history = history,
        imageUrl = imageUrl,
        onConfigAdjusted = handleConfigAdjusted,
        onCompletion = handleCompletion,
    )
    onLog(
        "request:start mode=${mode.name.lowercase()} messages=${1 + history.size + 1} " +
            "chars=${systemPrompt.length + initialUserPrompt.length} multimodal=${hasImage && activeConfig.supportsMultimodal}",
    )
    val firstReply = bridge.generate(initialRequest)
    lastCompletion?.let { completion ->
        onLog(
            "request:done status=${completion.httpStatus} finish=${completion.finishReason} " +
                "elapsedMs=${completion.elapsedMs} chars=${completion.content.length} " +
                "thinkingDowngraded=${completion.thinkingDowngraded} " +
                "multimodalDowngraded=${completion.multimodalDowngraded}",
        )
    } ?: onLog("request:done chars=${firstReply.length}")
    onLog("response:summary ${summarizeWorkspaceAiTextForLog(firstReply)}")

    val initialAnalyzed = WorkspaceAiCandidateAnalyzer.analyzeRawReply(
        snapshot = snapshot,
        pickedNode = pickedNode,
        rawReply = firstReply,
        allowActionDelay = allowActionDelay,
        desiredOffsetPoint = desiredOffsetPoint,
        isClickPositionMode = isClickPositionMode,
    )
    val maxRounds = maxRepairRounds.coerceAtLeast(0)
    val initialAssessment = assessAnalyzedAutoRepairNeed(
        snapshot = snapshot,
        analyzed = initialAnalyzed,
        pickedNode = pickedNode,
        allowActionDelay = allowActionDelay,
        desiredOffsetPoint = desiredOffsetPoint,
        isClickPositionMode = isClickPositionMode,
    )
    if (maxRounds == 0 || initialAssessment == null || !initialAssessment.needsRepair) {
        return WorkspaceAiRunResult(
            analyzed = initialAnalyzed,
            rawResponse = firstReply,
            adjustmentApplied = adjustmentApplied,
        )
    }

    var currentAnalyzed = initialAnalyzed
    var currentRaw = firstReply
    var latestNeedsRepair = true
    val initialReasons = initialAssessment.reasons
    var addedCandidateCount = 0
    var repairTriggered = false

    for (round in 1..maxRounds) {
        if (!latestNeedsRepair) break
        val assessment = assessAnalyzedAutoRepairNeed(
            snapshot = snapshot,
            analyzed = currentAnalyzed,
            pickedNode = pickedNode,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        ) ?: break
        if (!assessment.needsRepair) break
        repairTriggered = true
        val repairPrompt = buildWorkspaceAiRepairPrompt(
            analyzed = currentAnalyzed,
            reasons = assessment.reasons,
            snapshot = snapshot,
            pickedNode = pickedNode,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        )
        val repairReply = try {
            onLog("auto-repair:start round=$round reasons=${assessment.reasons.size}")
            val repairImage = imageUrl?.takeIf { activeConfig.supportsMultimodal }
            val reply = bridge.generate(
                AiGenerateRequest(
                    config = activeConfig,
                    systemPrompt = systemPrompt,
                    userPrompt = buildWorkspaceAiAutoRepairUserText(
                        originalPrompt = originalPrompt,
                        failurePrompt = repairPrompt,
                        hasImage = !repairImage.isNullOrBlank(),
                    ),
                    mode = mode,
                    imageUrl = repairImage,
                    onConfigAdjusted = handleConfigAdjusted,
                    onCompletion = handleCompletion,
                ),
            )
            onLog("auto-repair:response chars=${reply.length}")
            onLog("response:summary ${summarizeWorkspaceAiTextForLog(reply)}")
            reply
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            onLog("auto-repair:skipped reason=${error.message ?: "request-failed"}")
            break
        }
        val parsedRepair = try {
            parseAiCandidates(repairReply.trim())
        } catch (error: Throwable) {
            onLog("auto-repair:skipped reason=parse-failed")
            break
        }
        if (parsedRepair.isEmpty()) {
            onLog("auto-repair:skipped reason=empty-candidates")
            break
        }

        val usedIds = currentAnalyzed.results.map { it.candidate.id }.toMutableSet()
        val uniqueRepairCandidates = normalizeWorkspaceAiRepairCandidates(
            candidates = parsedRepair,
            usedIds = usedIds,
            round = round,
        )
        val repairedMetadata = linkedMapOf<String, Pair<Boolean, List<String>>>()
        val repairedCandidates = uniqueRepairCandidates.map { candidate ->
            val repaired = repairAiCandidate(candidate, snapshot, pickedNode)
            repairedMetadata[repaired.candidate.id] = repaired.repaired to repaired.changes
            repaired.candidate
        }
        val initialMetadata = currentAnalyzed.results.associate { result ->
            result.candidate.id to (result.repaired to result.repairChanges)
        }
        val mergedCandidates = deduplicateCandidatesByRule(
            repairedCandidates + currentAnalyzed.results.map { it.candidate },
        ).take(4)
        val mergedMetadata = linkedMapOf<String, Pair<Boolean, List<String>>>()
        mergedCandidates.forEach { candidate ->
            val metadata = repairedMetadata[candidate.id] ?: initialMetadata[candidate.id]
            if (metadata != null) {
                mergedMetadata[candidate.id] = metadata
            }
        }
        addedCandidateCount += mergedCandidates.count { candidate ->
            currentAnalyzed.results.none { it.candidate.id == candidate.id } &&
                repairedMetadata.containsKey(candidate.id)
        }
        currentAnalyzed = WorkspaceAiCandidateAnalyzer.analyzePreparedCandidates(
            snapshot = snapshot,
            pickedNode = pickedNode,
            candidates = mergedCandidates,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
            repairMetadata = mergedMetadata,
        )
        currentRaw = repairReply
        val latestAssessment = assessAnalyzedAutoRepairNeed(
            snapshot = snapshot,
            analyzed = currentAnalyzed,
            pickedNode = pickedNode,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
        )
        latestNeedsRepair = latestAssessment?.needsRepair ?: false
        onLog(
            "auto-repair:done round=$round improved=${!latestNeedsRepair || currentAnalyzed.bestPassed} " +
                "candidates=${currentAnalyzed.results.size}",
        )
    }

    val succeeded = repairTriggered && (currentAnalyzed.bestPassed || !latestNeedsRepair)
    return WorkspaceAiRunResult(
        analyzed = currentAnalyzed,
        rawResponse = currentRaw,
        autoRepair = WorkspaceAiAutoRepairRound(
            triggered = repairTriggered,
            succeeded = succeeded,
            reasons = initialReasons,
            addedCandidateCount = addedCandidateCount,
        ),
        adjustmentApplied = adjustmentApplied,
    )
}

fun buildWorkspaceAiSystemPrompt(
    includeSwipe: Boolean = false,
    flowMode: Boolean = false,
    includePosition: Boolean = false,
): String = buildString {
    appendLine("你是 GKD 规则专家，负责根据用户给出的快照、选点、参考案例与历史测试反馈生成或修正 GKD 规则测试版。")
    appendLine("只输出唯一一个 ```json5 代码块，块内格式为 { candidates: [{ id, title, summary, risk, app }] }，candidates 数量 2-4 个。")
    appendLine("禁止输出节点树复述、无关解释或第二个代码块；接近长度限制时优先保证 JSON 完整闭合。")
    appendLine()
    appendLine(getAiRuleOutputContract(includeSwipe = includeSwipe, includePosition = includePosition))
    appendLine()
    when {
        includeSwipe && includePosition -> {
            appendLine("滑动与点击偏移规则 JSON5 示例（只学习字段结构，不要照抄 appId/selector）：")
            appendLine(AI_SWIPE_RULE_EXAMPLE)
            appendLine()
            appendLine(AI_POSITION_RULE_EXAMPLE)
        }

        includeSwipe -> {
            appendLine("滑动规则 JSON5 示例（只学习字段结构，不要照抄 appId/selector）：")
            appendLine(AI_SWIPE_RULE_EXAMPLE)
        }

        includePosition -> {
            appendLine("点击偏移规则 JSON5 示例（只学习字段结构，不要照抄 appId/selector）：")
            appendLine(AI_POSITION_RULE_EXAMPLE)
        }

        else -> {
            appendLine("完整 JSON5 示例（只学习字段结构，不要照抄 appId/selector）：")
            appendLine(AI_RULE_OUTPUT_EXAMPLE)
        }
    }
    if (includePosition) {
        appendLine()
        appendLine("本次包含点击偏移任务：必须在规则级显式写 action: \"clickCenter\" 与相对 position（严禁写到规则组级、严禁 null 键、严禁与 swipeArg 混用）；锚点节点不需要 clickable=true，严禁强行 @ 抬升破坏锚点边界，允许改选同弹窗内更稳的锚点节点并重算相对 position 命中用户期望落点。")
    }
    if (flowMode) {
        appendLine()
        appendLine("多步流程用 rules[].preKeys 表达先后依赖，不要编造 workflow 或 GKD 不支持的字段。")
    }
    appendLine()
    appendLine(
        if (includePosition) {
            "修正轮次要求：基于对话中已给出的上一轮测试版与用户测试反馈修正；触发/锚点类失败严禁重复失败 selector；坐标/时机类失败允许保留已验证命中的原锚点 matches，集中调整 position 或 actionDelay/actionCd/matchRoot；每轮都重新输出完整 candidates。"
        } else {
            "修正轮次要求：基于对话中已给出的上一轮测试版与用户测试反馈修正，严禁重复已被证实失败的 selector；每轮都重新输出完整 candidates。"
        },
    )
}

