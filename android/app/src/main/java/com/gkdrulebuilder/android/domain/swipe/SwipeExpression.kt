package com.gkdrulebuilder.android.domain.swipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

val ALLOWED_GKD_EXPRESSION_VARS: List<String> = listOf(
    "left",
    "top",
    "right",
    "bottom",
    "width",
    "height",
    "screenWidth",
    "screenHeight",
    "random",
)

private val ALLOWED_GKD_EXPRESSION_VAR_SET: Set<String> = ALLOWED_GKD_EXPRESSION_VARS.toSet()
private const val MAX_SOURCE_LENGTH = 16384
private const val MAX_NESTING_DEPTH = 128
private val NUMBER_PATTERN = Regex("^[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?$")
private val POSITION_KEYS = listOf("left", "top", "right", "bottom", "x", "y")
private val SCREEN_AXIS_KEYS = setOf("x", "y")
private val NODE_AXIS_KEYS = setOf("left", "top")
private val REVERSE_AXIS_KEYS = setOf("right", "bottom")
private val SCREEN_VARIABLES = setOf("screenWidth", "screenHeight")
private val NODE_VARIABLES = setOf("width", "height", "left", "top", "right", "bottom")
private val CARDINAL_AXIS_TAN = sqrt(2.0) - 1.0

private fun isAsciiWhitespace(code: Int): Boolean =
    code == 32 || code == 9 || code == 10 || code == 13 || code == 12 || code == 11

private fun isDigit(code: Int): Boolean = code in 48..57

private fun isIdentifierStart(code: Int): Boolean =
    code in 65..90 || code in 97..122 || code == 95

private fun isIdentifierPart(code: Int): Boolean = isIdentifierStart(code) || isDigit(code)

private class ExpressionParseException(message: String) : RuntimeException(message)

private class GkdExpressionParser(private val source: String) {
    private val length = source.length
    private var index = 0
    private var depth = 0

    fun parse(): SwipeExpressionCompileResult {
        return try {
            val ast = parseExpression()
            skipWhitespace()
            if (index < length) {
                SwipeExpressionCompileResult(
                    ok = false,
                    error = "存在无法解析的字符 \"${source[index]}\"",
                )
            } else {
                SwipeExpressionCompileResult(ok = true, ast = ast)
            }
        } catch (error: ExpressionParseException) {
            SwipeExpressionCompileResult(ok = false, error = error.message)
        } catch (_: Exception) {
            SwipeExpressionCompileResult(ok = false, error = "表达式解析失败")
        }
    }

    private fun enter() {
        depth += 1
        if (depth > MAX_NESTING_DEPTH) {
            throw ExpressionParseException("嵌套深度超过上限 $MAX_NESTING_DEPTH")
        }
    }

    private fun leave() {
        depth -= 1
    }

    private fun skipWhitespace() {
        while (index < length && isAsciiWhitespace(source[index].code)) {
            index += 1
        }
    }

    private fun peekChar(): Char? {
        skipWhitespace()
        return if (index < length) source[index] else null
    }

    private fun parseExpression(): SwipeExpressionAst {
        enter()
        try {
            var left = parseTerm()
            while (true) {
                val ch = peekChar()
                if (ch == '+' || ch == '-') {
                    index += 1
                    val right = parseTerm()
                    left = SwipeExpressionAst.Binary(ch.toString(), left, right)
                } else {
                    break
                }
            }
            return left
        } finally {
            leave()
        }
    }

    private fun parseTerm(): SwipeExpressionAst {
        var left = parseUnary()
        while (true) {
            val ch = peekChar()
            if (ch == '*' || ch == '/' || ch == '%') {
                index += 1
                val right = parseUnary()
                left = SwipeExpressionAst.Binary(ch.toString(), left, right)
            } else {
                break
            }
        }
        return left
    }

    private fun parseUnary(): SwipeExpressionAst {
        val ch = peekChar()
        if (ch == '+' || ch == '-') {
            index += 1
            enter()
            try {
                val operand = parsePrimary()
                return SwipeExpressionAst.Unary(ch.toString(), operand)
            } finally {
                leave()
            }
        }
        return parsePrimary()
    }

    private fun parsePrimary(): SwipeExpressionAst {
        val ch = peekChar() ?: throw ExpressionParseException("表达式意外结束")
        if (ch == '(') {
            index += 1
            val inner = parseExpression()
            val close = peekChar()
            if (close != ')') {
                throw ExpressionParseException("括号不匹配，缺少 )")
            }
            index += 1
            return inner
        }
        val code = source[index].code
        if (isDigit(code)) {
            return parseNumber()
        }
        if (isIdentifierStart(code)) {
            return parseVariable()
        }
        throw ExpressionParseException("出现不支持的字符 \"$ch\"")
    }

    private fun parseNumber(): SwipeExpressionAst.Number {
        val start = index
        while (index < length && isDigit(source[index].code)) {
            index += 1
        }
        if (index < length && source[index] == '.') {
            index += 1
            if (!(index < length && isDigit(source[index].code))) {
                throw ExpressionParseException("小数格式不完整（小数点后必须有数字）")
            }
            while (index < length && isDigit(source[index].code)) {
                index += 1
            }
        }
        if (index < length) {
            val exponent = source[index]
            if (exponent == 'e' || exponent == 'E') {
                index += 1
                if (index < length) {
                    val sign = source[index]
                    if (sign == '+' || sign == '-') {
                        index += 1
                    }
                }
                if (!(index < length && isDigit(source[index].code))) {
                    throw ExpressionParseException("科学计数法指数部分不完整")
                }
                while (index < length && isDigit(source[index].code)) {
                    index += 1
                }
            }
        }
        val text = source.substring(start, index)
        if (!NUMBER_PATTERN.matches(text)) {
            throw ExpressionParseException("非法数字 \"$text\"")
        }
        val value = text.toDoubleOrNull()
        if (value == null || !value.isFinite()) {
            throw ExpressionParseException("数字不是有限值 \"$text\"")
        }
        return SwipeExpressionAst.Number(value)
    }

    private fun parseVariable(): SwipeExpressionAst.Variable {
        val start = index
        index += 1
        while (index < length && isIdentifierPart(source[index].code)) {
            index += 1
        }
        val name = source.substring(start, index)
        if (name !in ALLOWED_GKD_EXPRESSION_VAR_SET) {
            throw ExpressionParseException("不支持的变量或标识符 \"$name\"")
        }
        return SwipeExpressionAst.Variable(name)
    }
}

fun compileGkdCoordinateExpression(raw: GkdCoordValue): SwipeExpressionCompileResult {
    return when (raw) {
        is GkdCoordValue.Number -> {
            if (!raw.value.isFinite()) {
                SwipeExpressionCompileResult(
                    ok = false,
                    error = "数字必须是有限数（不能是 NaN 或 Infinity）",
                )
            } else {
                SwipeExpressionCompileResult(
                    ok = true,
                    ast = SwipeExpressionAst.Number(raw.value),
                )
            }
        }
        is GkdCoordValue.Text -> {
            if (raw.value.length > MAX_SOURCE_LENGTH) {
                SwipeExpressionCompileResult(
                    ok = false,
                    error = "表达式长度超过上限 $MAX_SOURCE_LENGTH",
                )
            } else {
                GkdExpressionParser(raw.value).parse()
            }
        }
    }
}

fun compileGkdCoordinateExpression(raw: String): SwipeExpressionCompileResult =
    compileGkdCoordinateExpression(GkdCoordValue.Text(raw))

fun compileGkdCoordinateExpression(raw: Number): SwipeExpressionCompileResult =
    compileGkdCoordinateExpression(GkdCoordValue.Number(raw.toDouble()))

fun validateGkdCoordinateExpression(raw: GkdCoordValue): SwipeExpressionValidationResult {
    val compiled = compileGkdCoordinateExpression(raw)
    return if (compiled.ok) {
        SwipeExpressionValidationResult(ok = true)
    } else {
        SwipeExpressionValidationResult(ok = false, error = compiled.error)
    }
}

fun validateGkdCoordinateExpression(raw: String): SwipeExpressionValidationResult =
    validateGkdCoordinateExpression(GkdCoordValue.Text(raw))

fun validateGkdCoordinateExpression(raw: Number): SwipeExpressionValidationResult =
    validateGkdCoordinateExpression(GkdCoordValue.Number(raw.toDouble()))

private sealed class AstEvaluation {
    data class Success(val value: Double) : AstEvaluation()

    data class Failure(val error: String, val code: String) : AstEvaluation()
}

private fun readVariable(name: String, env: SwipeCoordinateEnv): Double = when (name) {
    "left" -> env.left
    "top" -> env.top
    "right" -> env.right
    "bottom" -> env.bottom
    "width" -> env.width
    "height" -> env.height
    "screenWidth" -> env.screenWidth
    "screenHeight" -> env.screenHeight
    "random" -> env.random
    else -> Double.NaN
}

private fun evaluateAst(node: SwipeExpressionAst, env: SwipeCoordinateEnv): AstEvaluation {
    return when (node) {
        is SwipeExpressionAst.Number -> {
            if (!node.value.isFinite()) {
                AstEvaluation.Failure("数字不是有限值", "non-finite")
            } else {
                AstEvaluation.Success(node.value)
            }
        }
        is SwipeExpressionAst.Variable -> {
            val value = readVariable(node.name, env)
            if (!value.isFinite()) {
                AstEvaluation.Failure("变量 \"${node.name}\" 取值非法", "non-finite")
            } else {
                AstEvaluation.Success(value)
            }
        }
        is SwipeExpressionAst.Unary -> {
            val operand = evaluateAst(node.operand, env)
            if (operand is AstEvaluation.Failure) return operand
            val operandValue = (operand as AstEvaluation.Success).value
            val value = if (node.op == "-") -operandValue else operandValue
            if (!value.isFinite()) {
                AstEvaluation.Failure("计算结果不是有限数", "non-finite")
            } else {
                AstEvaluation.Success(value)
            }
        }
        is SwipeExpressionAst.Binary -> {
            val left = evaluateAst(node.left, env)
            if (left is AstEvaluation.Failure) return left
            val right = evaluateAst(node.right, env)
            if (right is AstEvaluation.Failure) return right
            val leftValue = (left as AstEvaluation.Success).value
            val rightValue = (right as AstEvaluation.Success).value
            val value = when (node.op) {
                "+" -> leftValue + rightValue
                "-" -> leftValue - rightValue
                "*" -> leftValue * rightValue
                "/" -> {
                    if (rightValue == 0.0) {
                        return AstEvaluation.Failure("除数不能为 0", "division-by-zero")
                    }
                    leftValue / rightValue
                }
                else -> {
                    if (rightValue == 0.0) {
                        return AstEvaluation.Failure("取余的除数不能为 0", "division-by-zero")
                    }
                    leftValue % rightValue
                }
            }
            if (!value.isFinite()) {
                AstEvaluation.Failure("计算结果不是有限数", "non-finite")
            } else {
                AstEvaluation.Success(value)
            }
        }
    }
}

fun evaluateGkdCoordinateExpression(
    raw: GkdCoordValue,
    env: SwipeCoordinateEnv,
): SwipeExpressionEvaluationResult {
    if (raw is GkdCoordValue.Number && !raw.value.isFinite()) {
        return SwipeExpressionEvaluationResult(
            ok = false,
            error = "数字必须是有限数（不能是 NaN 或 Infinity）",
            code = "non-finite",
        )
    }
    val compiled = compileGkdCoordinateExpression(raw)
    if (!compiled.ok || compiled.ast == null) {
        return SwipeExpressionEvaluationResult(
            ok = false,
            error = compiled.error,
            code = "syntax",
        )
    }
    return when (val evaluated = evaluateAst(compiled.ast, env)) {
        is AstEvaluation.Success -> SwipeExpressionEvaluationResult(
            ok = true,
            value = evaluated.value,
        )
        is AstEvaluation.Failure -> SwipeExpressionEvaluationResult(
            ok = false,
            error = evaluated.error,
            code = evaluated.code,
        )
    }
}

fun evaluateGkdCoordinateExpression(
    raw: String,
    env: SwipeCoordinateEnv,
): SwipeExpressionEvaluationResult =
    evaluateGkdCoordinateExpression(GkdCoordValue.Text(raw), env)

fun evaluateGkdCoordinateExpression(
    raw: Number,
    env: SwipeCoordinateEnv,
): SwipeExpressionEvaluationResult =
    evaluateGkdCoordinateExpression(GkdCoordValue.Number(raw.toDouble()), env)

fun evaluateGkdPosition(
    position: GkdPosition,
    env: SwipeCoordinateEnv,
): SwipePositionEvaluationResult {
    for (key in POSITION_KEYS) {
        val value = position.value(key) ?: continue
        val compiled = validateGkdCoordinateExpression(value)
        if (!compiled.ok) {
            return SwipePositionEvaluationResult(
                ok = false,
                error = "${key} 坐标表达式不合法：${compiled.error}",
                field = key,
            )
        }
    }

    val horizontalKey = when {
        position.left != null -> "left"
        position.right != null -> "right"
        position.x != null -> "x"
        else -> null
    } ?: return SwipePositionEvaluationResult(
        ok = false,
        error = "缺少水平坐标（left/right/x 至少一项）",
        field = "x",
    )

    val verticalKey = when {
        position.top != null -> "top"
        position.bottom != null -> "bottom"
        position.y != null -> "y"
        else -> null
    } ?: return SwipePositionEvaluationResult(
        ok = false,
        error = "缺少垂直坐标（top/bottom/y 至少一项）",
        field = "y",
    )

    val horizontal = evaluateGkdCoordinateExpression(position.value(horizontalKey)!!, env)
    if (!horizontal.ok || horizontal.value == null) {
        return SwipePositionEvaluationResult(
            ok = false,
            error = "${horizontalKey}：${horizontal.error}",
            field = horizontalKey,
        )
    }
    val vertical = evaluateGkdCoordinateExpression(position.value(verticalKey)!!, env)
    if (!vertical.ok || vertical.value == null) {
        return SwipePositionEvaluationResult(
            ok = false,
            error = "${verticalKey}：${vertical.error}",
            field = verticalKey,
        )
    }

    val x = when (horizontalKey) {
        "left" -> env.left + horizontal.value
        "right" -> env.right - horizontal.value
        else -> horizontal.value
    }
    val y = when (verticalKey) {
        "top" -> env.top + vertical.value
        "bottom" -> env.bottom - vertical.value
        else -> vertical.value
    }
    if (!x.isFinite() || !y.isFinite()) {
        return SwipePositionEvaluationResult(
            ok = false,
            error = "坐标计算结果不是有限数",
            field = horizontalKey,
        )
    }
    val inBounds = x >= 0.0 && y >= 0.0 && x <= env.screenWidth && y <= env.screenHeight
    return SwipePositionEvaluationResult(
        ok = true,
        x = x,
        y = y,
        inBounds = inBounds,
    )
}

fun isSwipePointInSystemEdgeZone(
    x: Double,
    y: Double,
    screenWidth: Double,
    screenHeight: Double,
): Boolean {
    val edgeX = screenWidth * 0.1
    val edgeY = screenHeight * 0.08
    return x < edgeX ||
        x > screenWidth - edgeX ||
        y < edgeY ||
        y > screenHeight - edgeY
}

private fun computeDirection(dx: Double, dy: Double): SwipeDirection {
    val absX = abs(dx)
    val absY = abs(dy)
    if (absX == 0.0 && absY == 0.0) return SwipeDirection.CUSTOM
    if (absX > absY) {
        if (absY > absX * CARDINAL_AXIS_TAN) return SwipeDirection.CUSTOM
        return if (dx > 0.0) SwipeDirection.RIGHT else SwipeDirection.LEFT
    }
    if (absY > absX) {
        if (absX > absY * CARDINAL_AXIS_TAN) return SwipeDirection.CUSTOM
        return if (dy > 0.0) SwipeDirection.DOWN else SwipeDirection.UP
    }
    return SwipeDirection.CUSTOM
}

fun evaluateGkdSwipeArg(
    swipeArg: GkdSwipeArg,
    env: SwipeCoordinateEnv,
): SwipeEvaluationResult {
    if (swipeArg.duration <= 0L || swipeArg.duration > SWIPE_MAX_SAFE_INTEGER) {
        return SwipeEvaluationResult.Failure(
            error = "duration 必须是正整数（> 0）",
            field = "duration",
        )
    }

    val start = evaluateGkdPosition(swipeArg.start, env)
    if (!start.ok || start.x == null || start.y == null || start.inBounds == null) {
        return SwipeEvaluationResult.Failure(
            error = "起点不合法：${start.error}",
            field = "start.${start.field}",
        )
    }

    val isPressOnly = swipeArg.end == null
    var endX = start.x
    var endY = start.y
    var endInBounds = start.inBounds
    if (!isPressOnly) {
        val end = evaluateGkdPosition(swipeArg.end!!, env)
        if (!end.ok || end.x == null || end.y == null || end.inBounds == null) {
            return SwipeEvaluationResult.Failure(
                error = "终点不合法：${end.error}",
                field = "end.${end.field}",
            )
        }
        endX = end.x
        endY = end.y
        endInBounds = end.inBounds
    }

    val dx = endX - start.x
    val dy = endY - start.y
    val distancePx = sqrt(dx * dx + dy * dy)
    return SwipeEvaluationResult.Success(
        startX = start.x,
        startY = start.y,
        endX = endX,
        endY = endY,
        startInBounds = start.inBounds,
        endInBounds = endInBounds,
        inBounds = start.inBounds && endInBounds,
        distancePx = distancePx,
        direction = computeDirection(dx, dy),
        isPressOnly = isPressOnly,
    )
}

fun formatRatioNumber(ratio: Double): String {
    if (!ratio.isFinite()) return ratio.toString()
    if (ratio == 0.0) return "0"
    val scaled = BigDecimal(ratio).setScale(2, RoundingMode.HALF_UP)
    val normalized = scaled.stripTrailingZeros()
    if (normalized.compareTo(BigDecimal.ZERO) == 0) return "0"
    return normalized.toPlainString()
}

private fun ratioExpression(base: String, ratio: Double): String =
    "$base * ${formatRatioNumber(ratio)}"

fun buildPresetSwipeDraft(
    direction: SwipeDirectionPreset,
    anchor: SwipeCoordinateAnchor,
    duration: Long? = null,
): SwipeDraftConfig {
    val isScreen = anchor == SwipeCoordinateAnchor.SCREEN
    val resolvedDuration = duration ?: if (isScreen) 280L else 200L
    val horizontalBase = if (isScreen) "screenWidth" else "width"
    val verticalBase = if (isScreen) "screenHeight" else "height"

    val startHorizontal: Double
    val startVertical: Double
    val endHorizontal: Double
    val endVertical: Double
    if (isScreen) {
        when (direction) {
            SwipeDirectionPreset.UP -> {
                startHorizontal = 0.5
                startVertical = 0.72
                endHorizontal = 0.5
                endVertical = 0.28
            }
            SwipeDirectionPreset.DOWN -> {
                startHorizontal = 0.5
                startVertical = 0.28
                endHorizontal = 0.5
                endVertical = 0.72
            }
            SwipeDirectionPreset.LEFT -> {
                startHorizontal = 0.82
                startVertical = 0.5
                endHorizontal = 0.18
                endVertical = 0.5
            }
            else -> {
                startHorizontal = 0.18
                startVertical = 0.5
                endHorizontal = 0.82
                endVertical = 0.5
            }
        }
    } else {
        when (direction) {
            SwipeDirectionPreset.UP -> {
                startHorizontal = 0.5
                startVertical = 0.82
                endHorizontal = 0.5
                endVertical = 0.18
            }
            SwipeDirectionPreset.DOWN -> {
                startHorizontal = 0.5
                startVertical = 0.18
                endHorizontal = 0.5
                endVertical = 0.82
            }
            SwipeDirectionPreset.LEFT -> {
                startHorizontal = 0.82
                startVertical = 0.5
                endHorizontal = 0.18
                endVertical = 0.5
            }
            else -> {
                startHorizontal = 0.18
                startVertical = 0.5
                endHorizontal = 0.82
                endVertical = 0.5
            }
        }
    }

    val startHorizontalExpr = GkdCoordValue.Text(ratioExpression(horizontalBase, startHorizontal))
    val startVerticalExpr = GkdCoordValue.Text(ratioExpression(verticalBase, startVertical))
    val endHorizontalExpr = GkdCoordValue.Text(ratioExpression(horizontalBase, endHorizontal))
    val endVerticalExpr = GkdCoordValue.Text(ratioExpression(verticalBase, endVertical))

    val start = if (isScreen) {
        GkdPosition(x = startHorizontalExpr, y = startVerticalExpr)
    } else {
        GkdPosition(left = startHorizontalExpr, top = startVerticalExpr)
    }
    val end = if (isScreen) {
        GkdPosition(x = endHorizontalExpr, y = endVerticalExpr)
    } else {
        GkdPosition(left = endHorizontalExpr, top = endVerticalExpr)
    }
    return SwipeDraftConfig(
        anchor = anchor,
        direction = direction,
        start = start,
        end = end,
        duration = GkdCoordValue.Number(resolvedDuration.toDouble()),
    )
}

fun pixelsToSwipeArg(
    points: SwipePixelPoints,
    anchor: SwipeCoordinateAnchor,
    env: SwipeCoordinateEnv,
    duration: Long,
): GkdSwipeArg {
    fun toExpression(pixel: Double, axis: String): String {
        if (anchor == SwipeCoordinateAnchor.SCREEN) {
            val size = if (axis == "x") env.screenWidth else env.screenHeight
            val base = if (axis == "x") "screenWidth" else "screenHeight"
            val ratio = if (size == 0.0) 0.0 else pixel / size
            return ratioExpression(base, ratio)
        }
        val origin = if (axis == "x") env.left else env.top
        val size = if (axis == "x") env.width else env.height
        val base = if (axis == "x") "width" else "height"
        val ratio = if (size == 0.0) 0.0 else (pixel - origin) / size
        return ratioExpression(base, ratio)
    }

    val startXExpr = toExpression(points.startX, "x")
    val startYExpr = toExpression(points.startY, "y")
    val endXExpr = toExpression(points.endX, "x")
    val endYExpr = toExpression(points.endY, "y")
    return if (anchor == SwipeCoordinateAnchor.SCREEN) {
        GkdSwipeArg(
            start = GkdPosition(x = GkdCoordValue.Text(startXExpr), y = GkdCoordValue.Text(startYExpr)),
            end = GkdPosition(x = GkdCoordValue.Text(endXExpr), y = GkdCoordValue.Text(endYExpr)),
            duration = duration,
        )
    } else {
        GkdSwipeArg(
            start = GkdPosition(left = GkdCoordValue.Text(startXExpr), top = GkdCoordValue.Text(startYExpr)),
            end = GkdPosition(left = GkdCoordValue.Text(endXExpr), top = GkdCoordValue.Text(endYExpr)),
            duration = duration,
        )
    }
}

fun pixelsToSwipeArg(
    startX: Double,
    startY: Double,
    endX: Double,
    endY: Double,
    anchor: SwipeCoordinateAnchor,
    env: SwipeCoordinateEnv,
    duration: Long,
): GkdSwipeArg = pixelsToSwipeArg(
    points = SwipePixelPoints(startX = startX, startY = startY, endX = endX, endY = endY),
    anchor = anchor,
    env = env,
    duration = duration,
)

private fun extractExpressionVariables(raw: GkdCoordValue): List<String> {
    val source = raw.asStringOrNull() ?: return emptyList()
    val names = ArrayList<String>()
    var index = 0
    while (index < source.length) {
        val code = source[index].code
        if (isIdentifierStart(code)) {
            val start = index
            index += 1
            while (index < source.length && isIdentifierPart(source[index].code)) {
                index += 1
            }
            names.add(source.substring(start, index))
        } else {
            index += 1
        }
    }
    return names
}

fun detectSwipeAnchor(swipeArg: GkdSwipeArg): SwipeCoordinateAnchor {
    val positions = ArrayList<GkdPosition>(2)
    positions.add(swipeArg.start)
    swipeArg.end?.let(positions::add)

    var hasScreenAxis = false
    var hasNodeAxis = false
    var hasReverseAxis = false
    var usesScreenVar = false
    var usesNodeVar = false

    for (position in positions) {
        for (key in POSITION_KEYS) {
            val value = position.value(key) ?: continue
            when (key) {
                in SCREEN_AXIS_KEYS -> hasScreenAxis = true
                in NODE_AXIS_KEYS -> hasNodeAxis = true
                in REVERSE_AXIS_KEYS -> hasReverseAxis = true
            }
            for (name in extractExpressionVariables(value)) {
                if (name in SCREEN_VARIABLES) {
                    usesScreenVar = true
                } else if (name in NODE_VARIABLES) {
                    usesNodeVar = true
                }
            }
        }
    }

    if (hasReverseAxis) return SwipeCoordinateAnchor.CUSTOM
    if (hasScreenAxis && hasNodeAxis) return SwipeCoordinateAnchor.CUSTOM
    if (usesScreenVar && usesNodeVar) return SwipeCoordinateAnchor.CUSTOM
    if (hasScreenAxis) {
        return if (usesNodeVar) SwipeCoordinateAnchor.CUSTOM else SwipeCoordinateAnchor.SCREEN
    }
    if (hasNodeAxis) {
        return if (usesScreenVar) SwipeCoordinateAnchor.CUSTOM else SwipeCoordinateAnchor.NODE
    }
    return SwipeCoordinateAnchor.CUSTOM
}

private fun normalizeJsonValue(value: JsonElement): JsonElement {
    return when (value) {
        is JsonNull -> JsonNull
        is JsonArray -> JsonArray(value.map(::normalizeJsonValue))
        is JsonObject -> {
            val result = LinkedHashMap<String, JsonElement>()
            value.keys.sorted().forEach { key ->
                result[key] = normalizeJsonValue(value.getValue(key))
            }
            JsonObject(result)
        }
        is JsonPrimitive -> {
            if (value.isString) {
                JsonPrimitive(value.content.trim())
            } else if (value.content == "true" || value.content == "false") {
                value
            } else {
                val number = value.content.toDoubleOrNull()
                if (number == null || !number.isFinite()) {
                    value
                } else if (number == 0.0) {
                    JsonPrimitive(0)
                } else {
                    jsonNumberElement(number)
                }
            }
        }
    }
}

fun normalizeSwipeArgForCompare(swipeArg: GkdSwipeArg): JsonElement =
    normalizeJsonValue(swipeArg.toJsonObject())

fun normalizeSwipeArgForCompare(swipeArg: JsonElement): JsonElement =
    normalizeJsonValue(swipeArg)

fun round6(value: Double): Double {
    if (!value.isFinite()) return value
    val rounded = floor(value * 1_000_000.0 + 0.5) / 1_000_000.0
    return if (rounded == 0.0) 0.0 else rounded
}
