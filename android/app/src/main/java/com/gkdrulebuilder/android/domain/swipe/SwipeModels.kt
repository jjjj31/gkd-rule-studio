package com.gkdrulebuilder.android.domain.swipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.floor

internal const val SWIPE_MAX_SAFE_INTEGER = 9_007_199_254_740_991L

internal fun jsonNumberElement(value: Double): JsonElement {
    if (!value.isFinite()) return JsonPrimitive(value)
    if (value == 0.0) return JsonPrimitive(0)
    if (value == floor(value) && abs(value) <= SWIPE_MAX_SAFE_INTEGER.toDouble()) {
        return JsonPrimitive(value.toLong())
    }
    return JsonPrimitive(value)
}

internal fun JsonElement?.toCoordValueOrNull(): GkdCoordValue? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.isString) return GkdCoordValue.Text(primitive.content)
    val number = primitive.content.toDoubleOrNull() ?: return null
    return GkdCoordValue.Number(number)
}

internal fun isSafeIntegerValue(value: Double): Boolean =
    value.isFinite() &&
        value == floor(value) &&
        abs(value) <= SWIPE_MAX_SAFE_INTEGER.toDouble()

internal fun JsonElement?.toSafeLongOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    if (!isSafeIntegerValue(number)) return null
    return number.toLong()
}

internal fun JsonElement?.toFiniteNumberOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    return if (number.isFinite()) number else null
}

internal fun JsonElement?.toStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content
}

sealed class GkdCoordValue {
    data class Number(val value: Double) : GkdCoordValue()

    data class Text(val value: String) : GkdCoordValue()

    fun toJsonElement(): JsonElement = when (this) {
        is Number -> jsonNumberElement(value)
        is Text -> JsonPrimitive(value)
    }

    fun asNumberOrNull(): Double? = (this as? Number)?.value

    fun asStringOrNull(): String? = (this as? Text)?.value

    companion object {
        fun of(value: String): GkdCoordValue = Text(value)

        fun of(value: kotlin.Number): GkdCoordValue = Number(value.toDouble())
    }
}

data class GkdPosition(
    val left: GkdCoordValue? = null,
    val top: GkdCoordValue? = null,
    val right: GkdCoordValue? = null,
    val bottom: GkdCoordValue? = null,
    val x: GkdCoordValue? = null,
    val y: GkdCoordValue? = null,
) {
    fun value(key: String): GkdCoordValue? = when (key) {
        "left" -> left
        "top" -> top
        "right" -> right
        "bottom" -> bottom
        "x" -> x
        "y" -> y
        else -> null
    }

    fun entries(): List<Pair<String, GkdCoordValue>> = buildList {
        left?.let { add("left" to it) }
        top?.let { add("top" to it) }
        right?.let { add("right" to it) }
        bottom?.let { add("bottom" to it) }
        x?.let { add("x" to it) }
        y?.let { add("y" to it) }
    }

    fun isEmpty(): Boolean = entries().isEmpty()

    fun toJsonObject(): JsonObject {
        val result = LinkedHashMap<String, JsonElement>()
        entries().forEach { (key, value) -> result[key] = value.toJsonElement() }
        return JsonObject(result)
    }

    companion object {
        fun fromJsonObject(json: JsonObject): GkdPosition = GkdPosition(
            left = json["left"].toCoordValueOrNull(),
            top = json["top"].toCoordValueOrNull(),
            right = json["right"].toCoordValueOrNull(),
            bottom = json["bottom"].toCoordValueOrNull(),
            x = json["x"].toCoordValueOrNull(),
            y = json["y"].toCoordValueOrNull(),
        )
    }
}

data class GkdSwipeArg(
    val start: GkdPosition,
    val end: GkdPosition? = null,
    val duration: Long,
) {
    fun toJsonObject(): JsonObject {
        val result = LinkedHashMap<String, JsonElement>()
        result["start"] = start.toJsonObject()
        end?.let { result["end"] = it.toJsonObject() }
        result["duration"] = JsonPrimitive(duration)
        return JsonObject(result)
    }

    companion object {
        fun fromJsonObject(json: JsonObject): GkdSwipeArg? {
            val start = (json["start"] as? JsonObject)?.let(GkdPosition::fromJsonObject) ?: return null
            val end = (json["end"] as? JsonObject)?.let(GkdPosition::fromJsonObject)
            val duration = json["duration"].toSafeLongOrNull() ?: return null
            return GkdSwipeArg(start = start, end = end, duration = duration)
        }
    }
}

enum class SwipeCoordinateAnchor(val wire: String) {
    SCREEN("screen"),
    NODE("node"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromWire(value: String): SwipeCoordinateAnchor? = entries.firstOrNull { it.wire == value }
    }
}

enum class SwipeDirectionPreset(val wire: String) {
    UP("up"),
    DOWN("down"),
    LEFT("left"),
    RIGHT("right"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromWire(value: String): SwipeDirectionPreset? = entries.firstOrNull { it.wire == value }
    }
}

typealias SwipeDirection = SwipeDirectionPreset

data class SwipeDraftConfig(
    val anchor: SwipeCoordinateAnchor,
    val direction: SwipeDirectionPreset,
    val start: GkdPosition = GkdPosition(),
    val end: GkdPosition = GkdPosition(),
    val duration: GkdCoordValue? = null,
) {
    fun toJsonObject(): JsonObject {
        val result = LinkedHashMap<String, JsonElement>()
        result["anchor"] = JsonPrimitive(anchor.wire)
        result["direction"] = JsonPrimitive(direction.wire)
        result["start"] = start.toJsonObject()
        result["end"] = end.toJsonObject()
        duration?.let { result["duration"] = it.toJsonElement() }
        return JsonObject(result)
    }

    companion object {
        fun fromJsonObject(json: JsonObject): SwipeDraftConfig? {
            val anchor = json["anchor"].toStringOrNull()?.let(SwipeCoordinateAnchor::fromWire) ?: return null
            val direction = json["direction"].toStringOrNull()?.let(SwipeDirectionPreset::fromWire) ?: return null
            val start = (json["start"] as? JsonObject)?.let(GkdPosition::fromJsonObject) ?: GkdPosition()
            val end = (json["end"] as? JsonObject)?.let(GkdPosition::fromJsonObject) ?: GkdPosition()
            val duration = json["duration"].toCoordValueOrNull()
            return SwipeDraftConfig(
                anchor = anchor,
                direction = direction,
                start = start,
                end = end,
                duration = duration,
            )
        }
    }
}

data class SwipeCoordinateEnv(
    val left: Double = 0.0,
    val top: Double = 0.0,
    val right: Double = 0.0,
    val bottom: Double = 0.0,
    val width: Double = 0.0,
    val height: Double = 0.0,
    val screenWidth: Double = 0.0,
    val screenHeight: Double = 0.0,
    val random: Double = 0.5,
)

data class SwipeScreenSize(
    val screenWidth: Int,
    val screenHeight: Int,
) {
    val width: Int get() = screenWidth

    val height: Int get() = screenHeight
}

data class SwipeTriggerBounds(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
) {
    companion object {
        fun fromAttrJson(json: JsonObject): SwipeTriggerBounds = SwipeTriggerBounds(
            left = json["left"]?.let { it.toStringOrNull()?.toIntOrNull() ?: it.toFiniteNumberOrNull()?.toInt() } ?: 0,
            top = json["top"]?.let { it.toStringOrNull()?.toIntOrNull() ?: it.toFiniteNumberOrNull()?.toInt() } ?: 0,
            right = json["right"]?.let { it.toStringOrNull()?.toIntOrNull() ?: it.toFiniteNumberOrNull()?.toInt() } ?: 0,
            bottom = json["bottom"]?.let { it.toStringOrNull()?.toIntOrNull() ?: it.toFiniteNumberOrNull()?.toInt() } ?: 0,
            width = json["width"]?.let { it.toStringOrNull()?.toIntOrNull() ?: it.toFiniteNumberOrNull()?.toInt() } ?: 0,
            height = json["height"]?.let { it.toStringOrNull()?.toIntOrNull() ?: it.toFiniteNumberOrNull()?.toInt() } ?: 0,
        )
    }
}

data class SwipeRuleContext(
    val activityIds: List<String>? = null,
    val matchTime: Long? = null,
    val actionMaximum: Long? = null,
    val actionCd: Long? = null,
    val matches: List<String> = emptyList(),
    val anyMatches: List<String> = emptyList(),
) {
    companion object {
        fun fromJsonObject(json: JsonObject): SwipeRuleContext = SwipeRuleContext(
            activityIds = json["activityIds"].toStringListOrNull(),
            matchTime = json["matchTime"].toLongValueOrNull(),
            actionMaximum = json["actionMaximum"].toLongValueOrNull(),
            actionCd = json["actionCd"].toLongValueOrNull(),
            matches = (json["matches"] as? JsonArray)?.mapNotNull { it.toStringOrNull() } ?: emptyList(),
            anyMatches = (json["anyMatches"] as? JsonArray)?.mapNotNull { it.toStringOrNull() } ?: emptyList(),
        )
    }
}

internal fun JsonElement?.toStringListOrNull(): List<String>? {
    val value = this ?: return null
    if (value is JsonPrimitive && value !is JsonNull && value.isString) {
        return listOf(value.content)
    }
    if (value is JsonArray) {
        val result = ArrayList<String>(value.size)
        for (item in value) {
            val text = item.toStringOrNull() ?: return null
            result.add(text)
        }
        return result
    }
    return null
}

internal fun JsonElement?.toLongValueOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    val number = primitive.content.toDoubleOrNull() ?: return null
    if (!number.isFinite()) return null
    return number.toLong()
}

data class SwipePixelPoints(
    val startX: Double,
    val startY: Double,
    val endX: Double,
    val endY: Double,
)

sealed class SwipeExpressionAst {
    data class Number(val value: Double) : SwipeExpressionAst()

    data class Variable(val name: String) : SwipeExpressionAst()

    data class Unary(val op: String, val operand: SwipeExpressionAst) : SwipeExpressionAst()

    data class Binary(
        val op: String,
        val left: SwipeExpressionAst,
        val right: SwipeExpressionAst,
    ) : SwipeExpressionAst()
}

data class SwipeExpressionCompileResult(
    val ok: Boolean,
    val ast: SwipeExpressionAst? = null,
    val error: String? = null,
)

data class SwipeExpressionValidationResult(
    val ok: Boolean,
    val error: String? = null,
)

data class SwipeExpressionEvaluationResult(
    val ok: Boolean,
    val value: Double? = null,
    val error: String? = null,
    val code: String? = null,
)

data class SwipePositionEvaluationResult(
    val ok: Boolean,
    val x: Double? = null,
    val y: Double? = null,
    val inBounds: Boolean? = null,
    val error: String? = null,
    val field: String? = null,
)

sealed class SwipeEvaluationResult {
    abstract val ok: Boolean
    abstract val startX: Double?
    abstract val startY: Double?
    abstract val endX: Double?
    abstract val endY: Double?
    abstract val startInBounds: Boolean?
    abstract val endInBounds: Boolean?
    abstract val inBounds: Boolean?
    abstract val distancePx: Double?
    abstract val direction: SwipeDirection?
    abstract val isPressOnly: Boolean?
    abstract val error: String?
    abstract val field: String?

    data class Success(
        override val startX: Double,
        override val startY: Double,
        override val endX: Double,
        override val endY: Double,
        override val startInBounds: Boolean,
        override val endInBounds: Boolean,
        override val inBounds: Boolean,
        override val distancePx: Double,
        override val direction: SwipeDirection,
        override val isPressOnly: Boolean,
    ) : SwipeEvaluationResult() {
        override val ok: Boolean get() = true
        override val error: String? get() = null
        override val field: String? get() = null
    }

    data class Failure(
        override val error: String,
        override val field: String? = null,
    ) : SwipeEvaluationResult() {
        override val ok: Boolean get() = false
        override val startX: Double? get() = null
        override val startY: Double? get() = null
        override val endX: Double? get() = null
        override val endY: Double? get() = null
        override val startInBounds: Boolean? get() = null
        override val endInBounds: Boolean? get() = null
        override val inBounds: Boolean? get() = null
        override val distancePx: Double? get() = null
        override val direction: SwipeDirection? get() = null
        override val isPressOnly: Boolean? get() = null
    }
}

data class SwipeSoftWarning(
    val code: String,
    val penalty: Int,
    val label: String,
    val reason: String,
)

data class SwipeGuardrailResult(
    val anchor: SwipeCoordinateAnchor,
    val evaluation: SwipeEvaluationResult.Success?,
    val hardErrors: List<String>,
    val softWarnings: List<SwipeSoftWarning>,
)

data class SwipeGuardrailInput(
    val swipeArg: GkdSwipeArg,
    val screenSize: SwipeScreenSize,
    val triggerBounds: SwipeTriggerBounds? = null,
    val rule: SwipeRuleContext? = null,
    val group: SwipeRuleContext? = null,
)

data class SwipeDraftValidationResult(
    val ok: Boolean,
    val swipeArg: GkdSwipeArg? = null,
    val errors: Map<String, String> = emptyMap(),
) {
    val errorFields: List<String> get() = errors.keys.sorted()
}

data class SwipeRuleValidationIssue(
    val path: String,
    val message: String,
    val code: String,
)

data class SwipeRuleValidationResult(
    val valid: Boolean,
    val issues: List<SwipeRuleValidationIssue>,
)
