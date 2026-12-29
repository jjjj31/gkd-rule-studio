package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.SwipeDraftConfig as RuleSwipeDraft
import com.gkdrulebuilder.android.domain.rules.detectPositionAnchor
import com.gkdrulebuilder.android.domain.rules.isDynamicActivityId
import com.gkdrulebuilder.android.domain.rules.resolvePositionDraft
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue as SwipeCoordValue
import com.gkdrulebuilder.android.domain.swipe.GkdPosition as SwipePosition
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeDirectionPreset
import com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig as SwipeDraftState
import com.gkdrulebuilder.android.domain.swipe.detectSwipeAnchor
import com.gkdrulebuilder.android.domain.swipe.resolveSwipeDraftToArg
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.floor

enum class ActivityIdsMode(val wire: String) {
    CURRENT("current"),
    EMPTY("empty"),
    LITERAL("literal"),
    ;

    companion object {
        fun fromWire(value: String): ActivityIdsMode? = entries.firstOrNull { it.wire == value }
    }
}

data class CustomScenario(
    val id: String,
    val name: String,
    val description: String,
    val detail: String,
    val settings: RuleSettings,
    val activityIdsMode: ActivityIdsMode? = null,
)

private val VALID_ACTIONS = setOf(
    "click",
    "clickNode",
    "clickCenter",
    "longClick",
    "longClickNode",
    "longClickCenter",
    "back",
    "swipe",
    "none",
)

private val FENCED_CODE_BLOCK = Regex(
    "```(?:json5?|javascript|js)?\\s*([\\s\\S]*?)```",
    RegexOption.IGNORE_CASE,
)
private val POSITION_KEYS = listOf("left", "top", "right", "bottom", "x", "y")
private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0

private const val ERROR_MISSING_NAME = "自定义场景缺少 name，或你还没有填写场景名称。"
private const val ERROR_NO_JSON5_OBJECT = "没有找到 JSON5 对象，请粘贴 AI 返回的代码块。"

@Suppress("UNUSED_PARAMETER")
fun parseCustomScenario(
    input: String,
    snapshot: NormalizedSnapshot? = null,
    fallbackName: String = "",
    nowMs: Long = System.currentTimeMillis(),
): CustomScenario {
    val objectSource = extractObjectSource(input)
    val parsed = Json5Parser(objectSource).parse()
    val payload = parsed as? JsonObject ?: JsonObject(emptyMap())

    val name = readString(payload["name"], fallbackName).trim()
    val activityIdsMode = normalizeActivityIdsMode(payload["activityIds"])
    if (name.isEmpty()) {
        throw IllegalArgumentException(ERROR_MISSING_NAME)
    }

    val swipeDraft = normalizeSwipeDraftFromPayload(payload["swipeArg"])
    val positionDraft = normalizePositionDraftFromPayload(
        rawDraft = payload["positionDraft"],
        rawPosition = payload["position"],
    )
    val rawAction = normalizeAction(payload["action"])
    val resolvedAction = when {
        swipeDraft != null -> "swipe"
        positionDraft?.enabled == true ->
            if (rawAction == "longClickCenter") "longClickCenter" else "clickCenter"
        else -> rawAction
    }

    return CustomScenario(
        id = "custom-$nowMs",
        name = name,
        description = readString(payload["description"], "用户自定义场景"),
        detail = readString(payload["detail"], "由 AI 辅助生成，可继续手动调整参数。"),
        activityIdsMode = activityIdsMode,
        settings = RuleSettings(
            groupName = readString(payload["groupName"], name),
            activityIds = normalizeActivityIds(payload["activityIds"], activityIdsMode),
            matchTime = readOptionalNumber(payload["matchTime"]),
            actionMaximum = readOptionalNumber(payload["actionMaximum"]),
            actionCd = readOptionalNumber(payload["actionCd"]),
            resetMatch = normalizeResetMatch(payload["resetMatch"]),
            action = resolvedAction,
            actionDelay = readOptionalNumber(payload["actionDelay"]),
            forcedTime = readOptionalNumber(payload["forcedTime"]),
            matchRoot = readOptionalBoolean(payload["matchRoot"]),
            swipeDraft = swipeDraft,
            positionDraft = positionDraft,
        ),
    )
}

fun resolveCustomScenarioSettings(
    scenario: CustomScenario,
    snapshot: NormalizedSnapshot?,
): RuleSettings = resolveCustomScenarioSettings(scenario, snapshot?.activityId)

fun resolveCustomScenarioSettings(
    scenario: CustomScenario,
    snapshotActivityId: String?,
): RuleSettings = when (scenario.activityIdsMode) {
    ActivityIdsMode.CURRENT -> {
        val currentActivityId = snapshotActivityId.orEmpty()
        val resolvedActivityId = if (isDynamicActivityId(currentActivityId)) "" else currentActivityId
        scenario.settings.copy(activityIds = resolvedActivityId)
    }

    ActivityIdsMode.EMPTY -> scenario.settings.copy(activityIds = "")
    ActivityIdsMode.LITERAL, null -> scenario.settings
}

fun CustomScenario.toJsonObject(includeId: Boolean = true): JsonObject = buildJsonObject {
    if (includeId) put("id", id)
    put("name", name)
    put("description", description)
    put("detail", detail)
    activityIdsMode?.let { put("activityIdsMode", it.wire) }
    put("settings", settings.toScenarioSettingsJsonObject())
}

/**
 * 自定义场景 settings 的 JSON 形态：与网页端 JSON.stringify 一致，
 * 显式保留 null 字段，省略值为 undefined 的 action / swipeDraft。
 */
fun RuleSettings.toScenarioSettingsJsonObject(): JsonObject = buildJsonObject {
    put("groupName", groupName)
    put("activityIds", activityIds)
    put("matchTime", matchTime?.let { JsonPrimitive(it) } ?: JsonNull)
    put("actionMaximum", actionMaximum?.let { JsonPrimitive(it) } ?: JsonNull)
    put("actionCd", actionCd?.let { JsonPrimitive(it) } ?: JsonNull)
    put("resetMatch", resetMatch)
    action?.let { put("action", it) }
    put("actionDelay", actionDelay?.let { JsonPrimitive(it) } ?: JsonNull)
    put("forcedTime", forcedTime?.let { JsonPrimitive(it) } ?: JsonNull)
    put("matchRoot", matchRoot?.let { JsonPrimitive(it) } ?: JsonNull)
    swipeDraft?.let { draft ->
        put(
            "swipeDraft",
            buildJsonObject {
                put("anchor", draft.anchor)
                put("direction", draft.direction)
                put("start", draft.start.toJsonObject())
                put("end", draft.end.toJsonObject())
                put("duration", draft.duration)
            },
        )
    }
    positionDraft?.let { draft ->
        put("positionDraft", draft.toJsonObject())
    }
}

fun parseActivityIdsSetting(raw: String?): List<String> {
    if (raw.isNullOrEmpty()) return emptyList()
    return raw.split(Regex("""[,，\r\n]+"""))
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}

private fun extractObjectSource(input: String): String {
    val trimmed = input.trim()
    val fenced = FENCED_CODE_BLOCK.find(trimmed)
    val source = fenced?.groupValues?.getOrNull(1)?.trim() ?: trimmed
    val start = source.indexOf('{')
    val end = source.lastIndexOf('}')
    if (start < 0 || end <= start) {
        throw IllegalArgumentException(ERROR_NO_JSON5_OBJECT)
    }
    return source.substring(start, end + 1)
}

private fun readString(value: JsonElement?, fallback: String): String {
    val primitive = value as? JsonPrimitive ?: return fallback
    if (!primitive.isString) return fallback
    return primitive.content
}

private fun readOptionalNumber(value: JsonElement?): Int? {
    val parsed = jsNumber(value) ?: return null
    if (!parsed.isFinite()) return null
    return parsed.toInt()
}

private fun jsNumber(value: JsonElement?): Double? {
    when (value) {
        null, is JsonNull -> return null
        is JsonPrimitive -> {
            if (value.isString) {
                val content = value.content
                if (content.isEmpty()) return null
                return parseJsNumberString(content)
            }
            return when (value.content) {
                "true" -> 1.0
                "false" -> 0.0
                else -> value.content.toDoubleOrNull()?.takeIf { it.isFinite() }
            }
        }
        is JsonArray -> {
            if (value.isEmpty()) return 0.0
            if (value.size == 1) return jsNumber(value[0])
            return null
        }
        is JsonObject -> return null
    }
}

private fun parseJsNumberString(raw: String): Double? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0.0
    if (trimmed == "Infinity" || trimmed == "+Infinity") return Double.POSITIVE_INFINITY
    if (trimmed == "-Infinity") return Double.NEGATIVE_INFINITY
    val hex = when {
        trimmed.startsWith("0x") || trimmed.startsWith("0X") -> trimmed.substring(2)
        trimmed.startsWith("+0x") || trimmed.startsWith("+0X") -> trimmed.substring(3)
        trimmed.startsWith("-0x") || trimmed.startsWith("-0X") -> trimmed.substring(3)
        else -> null
    }
    if (hex != null) {
        val parsed = hex.toLongOrNull(16)?.toDouble() ?: return null
        return if (trimmed.startsWith("-")) -parsed else parsed
    }
    val parsed = trimmed.toDoubleOrNull() ?: return null
    return if (parsed.isFinite()) parsed else null
}

private fun normalizeActivityIdsMode(value: JsonElement?): ActivityIdsMode {
    if (value is JsonArray) {
        val items = value
            .mapNotNull { item ->
                val primitive = item as? JsonPrimitive ?: return@mapNotNull null
                if (!primitive.isString) return@mapNotNull null
                primitive.content.trim().takeIf { it.isNotEmpty() }
            }
        if (items.isEmpty()) return ActivityIdsMode.EMPTY
        if (items.size == 1) return normalizeActivityIdsMode(JsonPrimitive(items[0]))
        if (items.all { it == "empty" || it == "留空" }) return ActivityIdsMode.EMPTY
        return ActivityIdsMode.LITERAL
    }
    val primitive = value as? JsonPrimitive ?: return ActivityIdsMode.EMPTY
    if (!primitive.isString) return ActivityIdsMode.EMPTY
    val normalized = primitive.content.trim()
    if (normalized == "current" || normalized == "当前") return ActivityIdsMode.CURRENT
    if (normalized.isEmpty() || normalized == "empty" || normalized == "留空") return ActivityIdsMode.EMPTY
    return ActivityIdsMode.LITERAL
}

private fun normalizeActivityIds(value: JsonElement?, mode: ActivityIdsMode): String {
    if (mode != ActivityIdsMode.LITERAL) return ""
    if (value is JsonArray) {
        return value
            .mapNotNull { item ->
                val primitive = item as? JsonPrimitive ?: return@mapNotNull null
                if (!primitive.isString) return@mapNotNull null
                primitive.content.trim().takeIf {
                    it.isNotEmpty() && it != "empty" && it != "留空"
                }
            }
            .joinToString(", ")
    }
    val primitive = value as? JsonPrimitive ?: return ""
    if (!primitive.isString) return ""
    return primitive.content.trim()
}

private fun normalizeResetMatch(value: JsonElement?): String {
    val primitive = value as? JsonPrimitive ?: return ""
    if (!primitive.isString) return ""
    val normalized = primitive.content.trim()
    return if (normalized == "app" || normalized == "activity" || normalized == "match") normalized else ""
}

private fun normalizeAction(value: JsonElement?): String? {
    val primitive = value as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    val normalized = primitive.content.trim()
    if (normalized.isEmpty() || normalized == "empty" || normalized == "留空") return null
    if (normalized !in VALID_ACTIONS) return null
    return normalized
}

private fun readOptionalBoolean(value: JsonElement?): Boolean? {
    if (value == null || value is JsonNull) return null
    val primitive = value as? JsonPrimitive ?: return null
    if (primitive.isString) {
        val content = primitive.content
        if (content.isEmpty()) return null
        val normalized = content.trim().lowercase()
        if (normalized.isEmpty() || normalized == "empty" || normalized == "null") return null
        if (normalized == "true") return true
        if (normalized == "false") return false
        return null
    }
    return when (primitive.content) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

private fun coercePosition(value: JsonElement?): SwipePosition? {
    val obj = value as? JsonObject ?: return null
    val values = LinkedHashMap<String, SwipeCoordValue>()
    for (key in POSITION_KEYS) {
        val raw = obj[key] ?: continue
        if (raw is JsonNull) continue
        val primitive = raw as? JsonPrimitive ?: return null
        if (primitive.isString) {
            values[key] = SwipeCoordValue.Text(primitive.content)
        } else {
            val number = primitive.content.toDoubleOrNull() ?: return null
            values[key] = SwipeCoordValue.Number(number)
        }
    }
    return SwipePosition(
        left = values["left"],
        top = values["top"],
        right = values["right"],
        bottom = values["bottom"],
        x = values["x"],
        y = values["y"],
    )
}

private fun normalizeSwipeDraftFromPayload(value: JsonElement?): RuleSwipeDraft? {
    val obj = value as? JsonObject ?: return null
    val start = coercePosition(obj["start"]) ?: return null
    var end = SwipePosition()
    val rawEnd = obj["end"]
    if (rawEnd != null && rawEnd !is JsonNull) {
        end = coercePosition(rawEnd) ?: return null
    }
    val rawDuration = obj["duration"]
    val duration: SwipeCoordValue = when (rawDuration) {
        is JsonPrimitive -> {
            if (rawDuration.isString) {
                SwipeCoordValue.Text(rawDuration.content)
            } else {
                val number = rawDuration.content.toDoubleOrNull()
                SwipeCoordValue.Number(number ?: Double.NaN)
            }
        }
        else -> SwipeCoordValue.Number(Double.NaN)
    }
    val draft = SwipeDraftState(
        anchor = SwipeCoordinateAnchor.CUSTOM,
        direction = SwipeDirectionPreset.CUSTOM,
        start = start,
        end = end,
        duration = duration,
    )
    val resolved = resolveSwipeDraftToArg(draft)
    if (!resolved.ok) return null
    val swipeArg = resolved.swipeArg ?: return null
    val anchor = detectSwipeAnchor(swipeArg)
    val resolvedEnd = swipeArg.end ?: SwipePosition()
    return RuleSwipeDraft(
        anchor = anchor.wire,
        direction = SwipeDirectionPreset.CUSTOM.wire,
        start = swipeArg.start,
        end = resolvedEnd,
        duration = swipeArg.duration,
    )
}

private fun normalizePositionDraftFromPayload(
    rawDraft: JsonElement?,
    rawPosition: JsonElement?,
): ClickPositionDraftConfig? {
    val draftObj = rawDraft as? JsonObject
    val rawPos = if (draftObj != null) draftObj["position"] else rawPosition
    val coerced = coercePosition(rawPos) ?: return null

    val resolved = resolvePositionDraft(
        ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.CUSTOM,
            position = coerced,
        ),
    )
    if (!resolved.ok || resolved.position == null) return null

    val enabled = if (draftObj != null) {
        readOptionalBoolean(draftObj["enabled"]) ?: true
    } else {
        true
    }
    val detectedAnchor = detectPositionAnchor(resolved.position)
    val explicitAnchor = (draftObj?.get("anchor") as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.let(ClickPositionAnchor::fromWire)
    val anchor = if (explicitAnchor == ClickPositionAnchor.CUSTOM) {
        ClickPositionAnchor.CUSTOM
    } else {
        detectedAnchor
    }

    return ClickPositionDraftConfig(
        enabled = enabled,
        anchor = anchor,
        position = resolved.position,
    )
}

private class Json5Parser(private val source: String) {
    private var index = 0

    fun parse(): JsonElement {
        skipWhitespaceAndComments()
        if (index >= source.length) throw invalidEndOfInput()
        val value = parseValue()
        skipWhitespaceAndComments()
        if (index < source.length) throw invalidCharAt(index)
        return value
    }

    private fun parseValue(): JsonElement {
        skipWhitespaceAndComments()
        if (index >= source.length) throw invalidEndOfInput()
        val c = source[index]
        return when (c) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"', '\'' -> JsonPrimitive(parseString())
            else -> when {
                c == '+' || c == '-' || c == '.' || c in '0'..'9' -> parseNumber()
                c == 't' -> parseLiteral("true", JsonPrimitive(true))
                c == 'f' -> parseLiteral("false", JsonPrimitive(false))
                c == 'n' -> parseLiteral("null", JsonNull)
                c == 'I' -> parseLiteral("Infinity", JsonPrimitive(Double.POSITIVE_INFINITY))
                c == 'N' -> parseLiteral("NaN", JsonPrimitive(Double.NaN))
                else -> throw invalidCharAt(index)
            }
        }
    }

    private fun parseLiteral(word: String, value: JsonElement): JsonElement {
        if (!source.startsWith(word, index)) throw invalidCharAt(index)
        index += word.length
        if (index < source.length && isIdContinue(source[index])) throw invalidCharAt(index)
        return value
    }

    private fun parseObject(): JsonObject {
        index += 1
        val result = LinkedHashMap<String, JsonElement>()
        skipWhitespaceAndComments()
        if (index >= source.length) throw invalidEndOfInput()
        if (source[index] == '}') {
            index += 1
            return JsonObject(result)
        }
        while (true) {
            skipWhitespaceAndComments()
            if (index >= source.length) throw invalidEndOfInput()
            val key = when (source[index]) {
                '"', '\'' -> parseString()
                else -> parseIdentifier()
            }
            skipWhitespaceAndComments()
            if (index >= source.length) throw invalidEndOfInput()
            if (source[index] != ':') throw invalidCharAt(index)
            index += 1
            val value = parseValue()
            result[key] = value
            skipWhitespaceAndComments()
            if (index >= source.length) throw invalidEndOfInput()
            when (source[index]) {
                ',' -> {
                    index += 1
                    skipWhitespaceAndComments()
                    if (index >= source.length) throw invalidEndOfInput()
                    if (source[index] == '}') {
                        index += 1
                        return JsonObject(result)
                    }
                }
                '}' -> {
                    index += 1
                    return JsonObject(result)
                }
                else -> throw invalidCharAt(index)
            }
        }
    }

    private fun parseArray(): JsonArray {
        index += 1
        val result = ArrayList<JsonElement>()
        skipWhitespaceAndComments()
        if (index >= source.length) throw invalidEndOfInput()
        if (source[index] == ']') {
            index += 1
            return JsonArray(result)
        }
        while (true) {
            result.add(parseValue())
            skipWhitespaceAndComments()
            if (index >= source.length) throw invalidEndOfInput()
            when (source[index]) {
                ',' -> {
                    index += 1
                    skipWhitespaceAndComments()
                    if (index >= source.length) throw invalidEndOfInput()
                    if (source[index] == ']') {
                        index += 1
                        return JsonArray(result)
                    }
                }
                ']' -> {
                    index += 1
                    return JsonArray(result)
                }
                else -> throw invalidCharAt(index)
            }
        }
    }

    private fun parseIdentifier(): String {
        if (index >= source.length) throw invalidEndOfInput()
        if (!isIdStart(source[index]) && source[index] != '\\') throw invalidCharAt(index)
        val start = index
        while (index < source.length) {
            val c = source[index]
            if (c == '\\') {
                if (index + 1 >= source.length || source[index + 1] != 'u') {
                    throw invalidCharAt(index)
                }
                if (index + 6 > source.length) throw invalidEndOfInput()
                val hex = source.substring(index + 2, index + 6)
                if (!hex.all(::isHexDigit)) throw invalidCharAt(index)
                index += 6
                continue
            }
            if (!isIdContinue(c)) break
            index += 1
        }
        val raw = source.substring(start, index)
        if (raw.isEmpty()) throw invalidCharAt(start)
        return decodeIdentifierEscapes(raw)
    }

    private fun decodeIdentifierEscapes(raw: String): String {
        if (!raw.contains('\\')) return raw
        val builder = StringBuilder()
        var cursor = 0
        while (cursor < raw.length) {
            val c = raw[cursor]
            if (c == '\\' && cursor + 1 < raw.length && raw[cursor + 1] == 'u') {
                val hex = raw.substring(cursor + 2, cursor + 6)
                builder.append(hex.toInt(16).toChar())
                cursor += 6
            } else {
                builder.append(c)
                cursor += 1
            }
        }
        return builder.toString()
    }

    private fun parseString(): String {
        val quote = source[index]
        index += 1
        val builder = StringBuilder()
        while (true) {
            if (index >= source.length) throw invalidEndOfInput()
            val c = source[index]
            if (c == quote) {
                index += 1
                return builder.toString()
            }
            if (c == '\n' || c == '\r') throw invalidCharAt(index)
            if (c != '\\') {
                builder.append(c)
                index += 1
                continue
            }
            index += 1
            if (index >= source.length) throw invalidEndOfInput()
            val escape = source[index]
            index += 1
            when (escape) {
                '\'' -> builder.append('\'')
                '"' -> builder.append('"')
                '\\' -> builder.append('\\')
                '/' -> builder.append('/')
                'b' -> builder.append('\b')
                'f' -> builder.append('\u000C')
                'n' -> builder.append('\n')
                'r' -> builder.append('\r')
                't' -> builder.append('\t')
                'v' -> builder.append('\u000B')
                '0' -> builder.append('\u0000')
                '\n' -> Unit
                '\r' -> {
                    if (index < source.length && source[index] == '\n') index += 1
                }
                'x' -> {
                    val hex = readHexDigits(2)
                    builder.append(hex.toInt(16).toChar())
                }
                'u' -> {
                    val hex = readHexDigits(4)
                    builder.append(hex.toInt(16).toChar())
                }
                else -> builder.append(escape)
            }
        }
    }

    private fun readHexDigits(count: Int): String {
        if (index + count > source.length) throw invalidEndOfInput()
        val hex = source.substring(index, index + count)
        if (!hex.all(::isHexDigit)) throw invalidCharAt(index)
        index += count
        return hex
    }

    private fun parseNumber(): JsonElement {
        val start = index
        var sign = 1.0
        if (index < source.length && (source[index] == '+' || source[index] == '-')) {
            if (source[index] == '-') sign = -1.0
            index += 1
        }
        if (index >= source.length) throw invalidCharAt(start)
        if (source.startsWith("Infinity", index)) {
            index += "Infinity".length
            return JsonPrimitive(sign * Double.POSITIVE_INFINITY)
        }
        if (source.startsWith("NaN", index)) {
            index += "NaN".length
            return JsonPrimitive(Double.NaN)
        }
        if (
            index + 1 < source.length &&
            source[index] == '0' &&
            (source[index + 1] == 'x' || source[index + 1] == 'X')
        ) {
            index += 2
            val hexStart = index
            while (index < source.length && isHexDigit(source[index])) index += 1
            if (index == hexStart) throw invalidCharAt(start)
            val parsed = source.substring(hexStart, index).toLongOrNull(16) ?: throw invalidCharAt(start)
            return numberElement(sign * parsed.toDouble())
        }
        var sawDigit = false
        while (index < source.length && source[index] in '0'..'9') {
            sawDigit = true
            index += 1
        }
        if (index < source.length && source[index] == '.') {
            index += 1
            while (index < source.length && source[index] in '0'..'9') {
                sawDigit = true
                index += 1
            }
        }
        if (!sawDigit) throw invalidCharAt(start)
        if (index < source.length && (source[index] == 'e' || source[index] == 'E')) {
            index += 1
            if (index < source.length && (source[index] == '+' || source[index] == '-')) index += 1
            val expStart = index
            while (index < source.length && source[index] in '0'..'9') index += 1
            if (index == expStart) throw invalidCharAt(start)
        }
        val text = source.substring(start, index)
        val parsed = text.toDoubleOrNull() ?: throw invalidCharAt(start)
        return numberElement(parsed)
    }

    private fun numberElement(value: Double): JsonElement {
        if (
            value.isFinite() &&
            value == floor(value) &&
            abs(value) <= MAX_SAFE_INTEGER
        ) {
            return JsonPrimitive(value.toLong())
        }
        return JsonPrimitive(value)
    }

    private fun skipWhitespaceAndComments() {
        while (index < source.length) {
            val c = source[index]
            if (isJson5Whitespace(c)) {
                index += 1
                continue
            }
            if (c == '/' && index + 1 < source.length) {
                val next = source[index + 1]
                if (next == '/') {
                    index += 2
                    while (index < source.length && source[index] != '\n' && source[index] != '\r') {
                        index += 1
                    }
                    continue
                }
                if (next == '*') {
                    index += 2
                    var closed = false
                    while (index + 1 < source.length) {
                        if (source[index] == '*' && source[index + 1] == '/') {
                            index += 2
                            closed = true
                            break
                        }
                        index += 1
                    }
                    if (!closed) throw invalidEndOfInput()
                    continue
                }
            }
            break
        }
    }

    private fun invalidCharAt(position: Int): IllegalArgumentException {
        val (line, column) = lineAndColumn(position)
        val c = if (position < source.length) source[position] else null
        if (c == null) {
            return IllegalArgumentException("JSON5: invalid end of input at $line:$column")
        }
        return IllegalArgumentException("JSON5: invalid character '${formatChar(c)}' at $line:$column")
    }

    private fun invalidEndOfInput(): IllegalArgumentException {
        val (line, column) = lineAndColumn(source.length)
        return IllegalArgumentException("JSON5: invalid end of input at $line:$column")
    }

    private fun lineAndColumn(position: Int): Pair<Int, Int> {
        var line = 1
        var column = 0
        val limit = position.coerceAtMost(source.length)
        for (i in 0 until limit) {
            if (source[i] == '\n') {
                line += 1
                column = 0
            } else {
                column += 1
            }
        }
        if (position >= source.length) {
            return line to (column + 1)
        }
        return line to (column + 1)
    }

    private fun formatChar(c: Char): String = when (c) {
        '\'' -> "\\'"
        '"' -> "\\\""
        '\\' -> "\\\\"
        '\b' -> "\\b"
        '\u000C' -> "\\f"
        '\n' -> "\\n"
        '\r' -> "\\r"
        '\t' -> "\\t"
        '\u000B' -> "\\v"
        '\u0000' -> "\\0"
        '\u2028' -> "\\u2028"
        '\u2029' -> "\\u2029"
        else -> if (c < ' ') "\\x" + c.code.toString(16).padStart(2, '0') else c.toString()
    }

    private fun isJson5Whitespace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C' ||
            c == '\u00A0' || c == '\uFEFF' || Character.isSpaceChar(c)

    private fun isIdStart(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c == '$' || c == '_' || Character.isLetter(c)

    private fun isIdContinue(c: Char): Boolean =
        isIdStart(c) || c in '0'..'9' || c == '\u200C' || c == '\u200D'

    private fun isHexDigit(c: Char): Boolean =
        c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}

internal fun parseJson5Value(source: String): JsonElement = Json5Parser(source).parse()
