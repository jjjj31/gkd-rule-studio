package com.gkdrulebuilder.android.ai

import android.content.SharedPreferences
import com.gkdrulebuilder.android.domain.ai.AiMaxTokensField
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_MAX_TOKENS
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_TEMPERATURE
import com.gkdrulebuilder.android.domain.ai.DEFAULT_AI_TIMEOUT_MS
import com.gkdrulebuilder.android.domain.ai.normalizeAiConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.util.UUID
import kotlin.math.floor

const val AI_CONFIG_STORAGE_KEY = "gkd-rule-studio-ai-config"
const val AI_PROFILES_STORAGE_KEY = "gkd-rule-studio-ai-profiles"
const val AI_CONNECTION_STATUS_STORAGE_KEY = "gkd-rule-studio-ai-connection-status"

private const val AI_AUTO_TUNE_DEFAULT_MAX_TOKENS = DEFAULT_AI_MAX_TOKENS

private val profileJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

data class AiModelProfile(
    val id: String,
    val name: String,
    val config: AiModelConfig,
)

data class AiModelProfileStore(
    val activeId: String,
    val profiles: List<AiModelProfile>,
)

enum class AiConnectionState(val wire: String) {
    UNKNOWN("unknown"),
    TESTING("testing"),
    CONNECTED("connected"),
    FAILED("failed"),
    ;

    companion object {
        fun fromWire(value: String?): AiConnectionState =
            entries.firstOrNull { it.wire == value } ?: UNKNOWN
    }
}

data class AiConnectionStatus(
    val status: AiConnectionState = AiConnectionState.UNKNOWN,
    val message: String = "",
    val testedAt: Long = 0L,
)

/** 后台自愈可写回的字段集合；字段为 null 表示本次不修改该字段。 */
data class AiAutoTunePatch(
    val maxTokens: Int? = null,
    val maxTokensCeiling: Int? = null,
    val maxTokensField: AiMaxTokensField? = null,
    val thinkingUnsupported: Boolean? = null,
) {
    val isEmpty: Boolean
        get() = maxTokens == null &&
            maxTokensCeiling == null &&
            maxTokensField == null &&
            thinkingUnsupported == null

    fun toJsonString(): String = buildJsonObject {
        maxTokens?.let { put("maxTokens", it) }
        maxTokensCeiling?.let { put("maxTokensCeiling", it) }
        maxTokensField?.let { put("maxTokensField", it.wire) }
        thinkingUnsupported?.let { put("thinkingUnsupported", it) }
    }.toString()
}

data class AiAutoTuneApplyResult(
    val store: AiModelProfileStore,
    val updatedProfile: AiModelProfile?,
    val skippedReason: String? = null,
)

fun newAiProfileId(): String {
    val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
    return "ai-profile-${System.currentTimeMillis()}-$suffix"
}

fun normalizeAiProfileName(name: String?, config: AiModelConfig): String {
    val trimmed = name?.trim().orEmpty()
    if (trimmed.isNotEmpty()) return trimmed
    val host = profileHostOf(config.baseURL)
    return if (host.isNotEmpty()) {
        "${config.model} / $host"
    } else {
        "${config.model} / ${config.baseURL}"
    }
}

private fun profileHostOf(baseURL: String): String {
    if (baseURL.isBlank()) return ""
    return try {
        val uri = URI(baseURL)
        val rawHost = uri.host?.lowercase().orEmpty()
        if (rawHost.isEmpty()) return ""
        val scheme = uri.scheme?.lowercase().orEmpty()
        val port = uri.port
        val isDefaultPort =
            (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        if (port != -1 && !isDefaultPort) "$rawHost:$port" else rawHost
    } catch (_: Exception) {
        ""
    }
}

fun createAiProfile(
    config: AiModelConfig = AiModelConfig(),
    name: String? = null,
    id: String = newAiProfileId(),
): AiModelProfile {
    val normalized = normalizeAiConfig(config)
    val resolvedId = id.trim().ifEmpty { newAiProfileId() }
    return AiModelProfile(
        id = resolvedId,
        name = normalizeAiProfileName(name, normalized),
        config = normalized,
    )
}

fun createEmptyAiModelConfig(base: AiModelConfig? = null): AiModelConfig = AiModelConfig(
    baseURL = "",
    apiKey = "",
    model = "",
    temperature = base?.temperature ?: DEFAULT_AI_TEMPERATURE,
    timeoutMs = base?.timeoutMs ?: DEFAULT_AI_TIMEOUT_MS,
    supportsMultimodal = base?.supportsMultimodal ?: false,
    thinkingLevel = base?.thinkingLevel ?: AiThinkingLevel.NONE,
    maxTokens = AI_AUTO_TUNE_DEFAULT_MAX_TOKENS,
    maxTokensCeiling = 0,
    maxTokensField = AiMaxTokensField.AUTO,
    thinkingUnsupported = false,
)

private fun normalizeAiProfile(profile: AiModelProfile): AiModelProfile {
    val config = normalizeAiConfig(profile.config)
    val id = profile.id.trim().ifEmpty { newAiProfileId() }
    return AiModelProfile(
        id = id,
        name = normalizeAiProfileName(profile.name, config),
        config = config,
    )
}

fun normalizeAiProfileStore(store: AiModelProfileStore): AiModelProfileStore {
    val profiles = store.profiles.map(::normalizeAiProfile)
    val fallback = profiles.firstOrNull() ?: createAiProfile(AiModelConfig())
    val activeId = if (profiles.any { it.id == store.activeId }) {
        store.activeId
    } else {
        fallback.id
    }
    return AiModelProfileStore(
        activeId = activeId,
        profiles = if (profiles.isEmpty()) listOf(fallback) else profiles,
    )
}

fun getActiveAiProfile(store: AiModelProfileStore): AiModelProfile? =
    store.profiles.firstOrNull { it.id == store.activeId } ?: store.profiles.firstOrNull()

fun upsertAiProfile(
    store: AiModelProfileStore,
    profile: AiModelProfile,
    activate: Boolean = true,
): AiModelProfileStore {
    val normalizedProfile = normalizeAiProfile(profile)
    val exists = store.profiles.any { it.id == normalizedProfile.id }
    val nextProfiles = if (exists) {
        store.profiles.map { if (it.id == normalizedProfile.id) normalizedProfile else it }
    } else {
        store.profiles + normalizedProfile
    }
    val nextActiveId = if (activate) {
        normalizedProfile.id
    } else {
        store.activeId.ifEmpty { normalizedProfile.id }
    }
    return normalizeAiProfileStore(
        AiModelProfileStore(activeId = nextActiveId, profiles = nextProfiles),
    )
}

fun deleteAiProfile(store: AiModelProfileStore, profileId: String): AiModelProfileStore {
    val nextProfiles = store.profiles.filter { it.id != profileId }
    if (nextProfiles.isEmpty()) {
        val profile = createAiProfile(AiModelConfig())
        return AiModelProfileStore(activeId = profile.id, profiles = listOf(profile))
    }
    val activeId = if (store.activeId == profileId) {
        nextProfiles.first().id
    } else {
        store.activeId
    }
    return normalizeAiProfileStore(
        AiModelProfileStore(activeId = activeId, profiles = nextProfiles),
    )
}

fun setActiveAiProfile(store: AiModelProfileStore, profileId: String): AiModelProfileStore =
    normalizeAiProfileStore(store.copy(activeId = profileId))

fun clearCurrentProfile(store: AiModelProfileStore, profileId: String): AiModelProfileStore {
    val existing = store.profiles.firstOrNull { it.id == profileId } ?: return store
    val cleared = existing.copy(config = createEmptyAiModelConfig(existing.config))
    return upsertAiProfile(store, cleared, activate = true)
}

fun isSameAiModelTarget(a: AiModelConfig, b: AiModelConfig): Boolean {
    val normA = normalizeAiConfig(a)
    val normB = normalizeAiConfig(b)
    return normA.baseURL == normB.baseURL && normA.model == normB.model
}

fun withAiProfileModelChange(previous: AiModelConfig, next: AiModelConfig): AiModelConfig {
    val normalized = normalizeAiConfig(next)
    val before = normalizeAiConfig(previous)
    if (normalized.baseURL != before.baseURL || normalized.model != before.model) {
        return normalized.copy(
            maxTokens = AI_AUTO_TUNE_DEFAULT_MAX_TOKENS,
            maxTokensCeiling = 0,
            maxTokensField = AiMaxTokensField.AUTO,
            thinkingUnsupported = false,
        )
    }
    return normalized
}

fun mergeSavedAiProfileConfig(previous: AiModelConfig?, draft: AiModelConfig): AiModelConfig {
    if (previous == null) return normalizeAiConfig(draft)
    val prevNorm = normalizeAiConfig(previous)
    val next = withAiProfileModelChange(prevNorm, draft)
    if (next.baseURL != prevNorm.baseURL || next.model != prevNorm.model) {
        return next
    }
    return normalizeAiConfig(
        next.copy(
            maxTokens = prevNorm.maxTokens,
            maxTokensCeiling = prevNorm.maxTokensCeiling,
            maxTokensField = prevNorm.maxTokensField,
            thinkingUnsupported = if (next.thinkingLevel != prevNorm.thinkingLevel) {
                false
            } else {
                prevNorm.thinkingUnsupported
            },
        ),
    )
}

fun applyAutoTunePatch(
    store: AiModelProfileStore,
    targetProfileId: String,
    originConfig: AiModelConfig,
    patch: AiAutoTunePatch,
): AiAutoTuneApplyResult {
    if (patch.isEmpty) {
        return AiAutoTuneApplyResult(store, null, "empty-patch")
    }
    val targetProfile = store.profiles.firstOrNull { it.id == targetProfileId }
        ?: return AiAutoTuneApplyResult(store, null, "profile-missing")
    if (!isSameAiModelTarget(targetProfile.config, originConfig)) {
        return AiAutoTuneApplyResult(store, null, "target-changed")
    }
    val updatedProfile = targetProfile.copy(
        config = normalizeAiConfig(
            targetProfile.config.copy(
                maxTokens = patch.maxTokens ?: targetProfile.config.maxTokens,
                maxTokensCeiling = patch.maxTokensCeiling ?: targetProfile.config.maxTokensCeiling,
                maxTokensField = patch.maxTokensField ?: targetProfile.config.maxTokensField,
                thinkingUnsupported = patch.thinkingUnsupported
                    ?: targetProfile.config.thinkingUnsupported,
            ),
        ),
    )
    return AiAutoTuneApplyResult(
        store = upsertAiProfile(store, updatedProfile, activate = false),
        updatedProfile = updatedProfile,
    )
}

private fun buildAiConfigJson(config: AiModelConfig): JsonObject = buildJsonObject {
    put("baseURL", config.baseURL)
    put("apiKey", config.apiKey)
    put("model", config.model)
    put("temperature", config.temperature)
    put("timeoutMs", config.timeoutMs)
    put("supportsMultimodal", config.supportsMultimodal)
    put("thinkingLevel", config.thinkingLevel.wire)
    put("maxTokens", config.maxTokens)
    put("maxTokensCeiling", config.maxTokensCeiling)
    put("maxTokensField", config.maxTokensField.wire)
    put("thinkingUnsupported", config.thinkingUnsupported)
}

fun encodeAiConfig(config: AiModelConfig): String =
    buildAiConfigJson(normalizeAiConfig(config)).toString()

fun decodeAiConfig(raw: String?): AiModelConfig {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return AiModelConfig()
    val parsed = try {
        profileJson.parseToJsonElement(text)
    } catch (_: Exception) {
        return AiModelConfig()
    }
    return parseAiConfigObject(parsed as? JsonObject)
}

private fun parseAiConfigObject(obj: JsonObject?): AiModelConfig {
    val defaults = AiModelConfig()
    if (obj == null) return normalizeAiConfig(defaults)
    val raw = AiModelConfig(
        baseURL = obj.stringOrNull("baseURL") ?: defaults.baseURL,
        apiKey = obj.stringOrNull("apiKey") ?: defaults.apiKey,
        model = obj.stringOrNull("model") ?: defaults.model,
        temperature = obj.numberOrNull("temperature") ?: defaults.temperature,
        timeoutMs = obj.numberOrNull("timeoutMs")?.let { jsRound(it) } ?: defaults.timeoutMs,
        supportsMultimodal = obj.booleanOrNull("supportsMultimodal") == true,
        thinkingLevel = obj.stringOrNull("thinkingLevel")
            ?.let { AiThinkingLevel.fromWire(it) }
            ?: defaults.thinkingLevel,
        maxTokens = obj.numberOrNull("maxTokens")?.let { jsRound(it) } ?: defaults.maxTokens,
        maxTokensCeiling = obj.numberOrNull("maxTokensCeiling")?.let { jsRound(it) }
            ?: defaults.maxTokensCeiling,
        maxTokensField = obj.stringOrNull("maxTokensField")
            ?.let { AiMaxTokensField.fromWire(it) }
            ?: defaults.maxTokensField,
        thinkingUnsupported = obj.booleanOrNull("thinkingUnsupported") == true,
    )
    return normalizeAiConfig(raw)
}

private fun buildAiProfileJson(profile: AiModelProfile): JsonObject = buildJsonObject {
    put("id", profile.id)
    put("name", profile.name)
    put("config", buildAiConfigJson(normalizeAiConfig(profile.config)))
}

fun encodeAiProfileStore(store: AiModelProfileStore): String {
    val normalized = normalizeAiProfileStore(store)
    return buildJsonObject {
        put("activeId", normalized.activeId)
        put("profiles", JsonArray(normalized.profiles.map(::buildAiProfileJson)))
    }.toString()
}

fun decodeAiProfileStore(
    profilesRaw: String?,
    legacyConfigRaw: String?,
): AiModelProfileStore {
    val profileText = profilesRaw?.trim().orEmpty()
    if (profileText.isNotEmpty()) {
        val parsed = try {
            profileJson.parseToJsonElement(profileText)
        } catch (_: Exception) {
            null
        }
        if (parsed != null) {
            return normalizeProfileStoreElement(parsed as? JsonObject)
        }
    }

    val legacyText = legacyConfigRaw?.trim().orEmpty()
    if (legacyText.isNotEmpty()) {
        val config = decodeAiConfig(legacyText)
        val profile = createAiProfile(config)
        return AiModelProfileStore(activeId = profile.id, profiles = listOf(profile))
    }

    val profile = createAiProfile(AiModelConfig())
    return AiModelProfileStore(activeId = profile.id, profiles = listOf(profile))
}

private fun normalizeProfileStoreElement(obj: JsonObject?): AiModelProfileStore {
    val profileElements = obj?.get("profiles") as? JsonArray ?: JsonArray(emptyList())
    val profiles = profileElements.map(::normalizeProfileElement)
    if (profiles.isEmpty()) {
        val fallback = createAiProfile(AiModelConfig())
        return AiModelProfileStore(activeId = fallback.id, profiles = listOf(fallback))
    }
    val requestedActiveId = obj?.stringOrNull("activeId")
    val activeId = requestedActiveId?.takeIf { id -> profiles.any { it.id == id } }
        ?: profiles.first().id
    return AiModelProfileStore(activeId = activeId, profiles = profiles)
}

private fun normalizeProfileElement(element: JsonElement): AiModelProfile {
    val obj = element as? JsonObject ?: return createAiProfile(AiModelConfig())
    val config = parseAiConfigObject(obj["config"] as? JsonObject)
    val rawId = obj.stringOrNull("id")?.trim().orEmpty()
    val id = rawId.ifEmpty { newAiProfileId() }
    val rawName = obj.stringOrNull("name") ?: ""
    return AiModelProfile(
        id = id,
        name = normalizeAiProfileName(rawName, config),
        config = config,
    )
}

fun encodeAiConnectionStatus(status: AiConnectionStatus): String = buildJsonObject {
    put("status", status.status.wire)
    put("message", status.message)
    put("testedAt", status.testedAt)
}.toString()

fun decodeAiConnectionStatus(raw: String?): AiConnectionStatus {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return AiConnectionStatus()
    val obj = try {
        profileJson.parseToJsonElement(text) as? JsonObject
    } catch (_: Exception) {
        null
    } ?: return AiConnectionStatus()
    val status = AiConnectionState.fromWire(obj.stringOrNull("status"))
    val message = obj.stringOrNull("message") ?: ""
    val testedAt = obj.numberOrNull("testedAt")?.toLong() ?: 0L
    return AiConnectionStatus(status = status, message = message, testedAt = testedAt)
}

private fun JsonObject?.stringOrNull(key: String): String? {
    val primitive = this?.get(key) as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
}

private fun JsonObject.numberOrNull(key: String): Double? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.doubleOrNull
}

private fun JsonObject.booleanOrNull(key: String): Boolean? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive.isString) return null
    return primitive.booleanOrNull
}

private fun jsRound(value: Double): Int {
    if (!value.isFinite()) return if (value > 0) Int.MAX_VALUE else Int.MIN_VALUE
    return floor(value + 0.5).toInt()
}

/**
 * `gkd_ui_prefs` 读写层：键名与 WebView `aiModel.ts` / `nativePrefs.ts` 完全一致，
 * 双壳切换后配置与密钥无缝互通。
 */
class AiProfileStore(private val prefs: SharedPreferences) {
    fun loadStore(): AiModelProfileStore = decodeAiProfileStore(
        profilesRaw = prefs.getString(AI_PROFILES_STORAGE_KEY, null),
        legacyConfigRaw = prefs.getString(AI_CONFIG_STORAGE_KEY, null),
    )

    fun upsertProfile(
        profile: AiModelProfile,
        activate: Boolean = true,
    ): AiModelProfileStore = saveStore(upsertAiProfile(loadStore(), profile, activate))

    fun deleteProfile(profileId: String): AiModelProfileStore =
        saveStore(deleteAiProfile(loadStore(), profileId))

    fun setActiveProfile(profileId: String): AiModelProfileStore =
        saveStore(setActiveAiProfile(loadStore(), profileId))

    fun clearCurrentProfile(profileId: String): AiModelProfileStore =
        saveStore(clearCurrentProfile(loadStore(), profileId))

    fun applyAutoTunePatch(
        targetProfileId: String,
        originConfig: AiModelConfig,
        patch: AiAutoTunePatch,
    ): AiAutoTuneApplyResult {
        val result = applyAutoTunePatch(loadStore(), targetProfileId, originConfig, patch)
        if (result.updatedProfile != null) {
            saveStore(result.store)
        }
        return result
    }

    fun saveStore(store: AiModelProfileStore): AiModelProfileStore {
        val normalized = normalizeAiProfileStore(store)
        val editor = prefs.edit()
            .putString(AI_PROFILES_STORAGE_KEY, encodeAiProfileStore(normalized))
        getActiveAiProfile(normalized)?.let { active ->
            editor.putString(AI_CONFIG_STORAGE_KEY, encodeAiConfig(active.config))
        }
        editor.apply()
        return normalized
    }

    fun clearAll() {
        prefs.edit()
            .remove(AI_PROFILES_STORAGE_KEY)
            .remove(AI_CONFIG_STORAGE_KEY)
            .remove(AI_CONNECTION_STATUS_STORAGE_KEY)
            .apply()
    }

    fun loadConnectionStatus(): AiConnectionStatus = decodeAiConnectionStatus(
        prefs.getString(AI_CONNECTION_STATUS_STORAGE_KEY, null),
    )

    fun saveConnectionStatus(status: AiConnectionStatus) {
        prefs.edit()
            .putString(AI_CONNECTION_STATUS_STORAGE_KEY, encodeAiConnectionStatus(status))
            .apply()
    }
}
