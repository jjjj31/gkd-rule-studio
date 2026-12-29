package com.gkdrulebuilder.android.domain.swipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.floor

private val CONTRACT_JSON = Json { isLenient = false }
private val FIXTURE_DIR: File by lazy(::locateSwipeFixtureDir)

private fun locateSwipeFixtureDir(): File {
    var current: File? = File(".").absoluteFile.normalize()
    while (current != null) {
        val candidate = File(current, "contracts/fixtures/05-swipe-and-guardrails")
        if (candidate.isDirectory) return candidate
        current = current.parentFile
    }
    error("无法从 ${File(".").absolutePath} 向上定位 contracts/fixtures/05-swipe-and-guardrails")
}

private fun readJsonObject(file: File): JsonObject =
    CONTRACT_JSON.parseToJsonElement(file.readText(Charsets.UTF_8)) as JsonObject

private fun JsonObject.requiredString(key: String): String =
    getValue(key).jsonPrimitive.content

private fun JsonObject.requiredDouble(key: String): Double =
    getValue(key).jsonPrimitive.content.toDouble()

private fun JsonObject.requiredInt(key: String): Int =
    getValue(key).jsonPrimitive.int

private fun JsonElement?.asDoubleOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.doubleOrNull
}

private fun JsonElement?.asLongOrNull(): Long? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.longOrNull
}

private fun JsonElement?.asBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.booleanOrNull
}

private fun testNumberJson(value: Double): JsonElement {
    if (!value.isFinite()) return JsonPrimitive(value)
    val normalized = if (value == 0.0) 0.0 else value
    return if (
        normalized == floor(normalized) &&
        abs(normalized) <= 9_007_199_254_740_991.0
    ) {
        JsonPrimitive(normalized.toLong())
    } else {
        JsonPrimitive(normalized)
    }
}

private fun projectEvaluation(evaluation: SwipeEvaluationResult.Success): JsonObject = buildJsonObject {
    put("startX", testNumberJson(round6(evaluation.startX)))
    put("startY", testNumberJson(round6(evaluation.startY)))
    put("endX", testNumberJson(round6(evaluation.endX)))
    put("endY", testNumberJson(round6(evaluation.endY)))
    put("startInBounds", evaluation.startInBounds)
    put("endInBounds", evaluation.endInBounds)
    put("inBounds", evaluation.inBounds)
    put("distancePx", testNumberJson(round6(evaluation.distancePx)))
    put("direction", evaluation.direction.wire)
    put("isPressOnly", evaluation.isPressOnly)
}

private fun parseScreenSize(snapshot: JsonObject): SwipeScreenSize = SwipeScreenSize(
    screenWidth = snapshot.requiredInt("screenWidth"),
    screenHeight = snapshot.requiredInt("screenHeight"),
)

private fun findTriggerBounds(snapshot: JsonObject, triggerNodeId: Long?): SwipeTriggerBounds? {
    if (triggerNodeId == null) return null
    val nodes = snapshot["nodes"] as? JsonArray ?: return null
    val node = nodes.mapNotNull { it as? JsonObject }.firstOrNull { node ->
        node["id"].asLongOrNull() == triggerNodeId
    } ?: return null
    val attr = node["attr"] as? JsonObject ?: return null
    return SwipeTriggerBounds.fromAttrJson(attr)
}

private fun parseCoordinateEnv(obj: JsonObject): SwipeCoordinateEnv = SwipeCoordinateEnv(
    left = obj.requiredDouble("left"),
    top = obj.requiredDouble("top"),
    right = obj.requiredDouble("right"),
    bottom = obj.requiredDouble("bottom"),
    width = obj.requiredDouble("width"),
    height = obj.requiredDouble("height"),
    screenWidth = obj.requiredDouble("screenWidth"),
    screenHeight = obj.requiredDouble("screenHeight"),
    random = obj["random"].asDoubleOrNull() ?: 0.5,
)

private fun coordValueFromJson(element: JsonElement): GkdCoordValue {
    val primitive = element as JsonPrimitive
    return if (primitive.isString) {
        GkdCoordValue.Text(primitive.content)
    } else {
        GkdCoordValue.Number(primitive.content.toDouble())
    }
}

private fun runSwipePresets(input: JsonObject): JsonObject {
    val snapshot = input.getValue("snapshot") as JsonObject
    val screenSize = parseScreenSize(snapshot)
    val triggerBounds = findTriggerBounds(snapshot, input["triggerNodeId"].asLongOrNull())
    val results = buildJsonArray {
        for (item in input.getValue("presets") as JsonArray) {
            val preset = item as JsonObject
            val id = preset.requiredString("id")
            val direction = SwipeDirectionPreset.fromWire(preset.requiredString("direction"))
                ?: error("preset $id 缺少合法 direction")
            val anchor = SwipeCoordinateAnchor.fromWire(preset.requiredString("anchor"))
                ?: error("preset $id 缺少合法 anchor")
            val draft = buildPresetSwipeDraft(direction, anchor, preset["duration"].asLongOrNull())
            val resolved = resolveSwipeDraftToArg(draft)
            assertTrue("preset $id resolve errors: ${resolved.errors}", resolved.ok)
            val swipeArg = resolved.swipeArg ?: error("preset $id 缺少 swipeArg")
            val detectedAnchor = detectSwipeAnchor(swipeArg)
            val evaluation = evaluateGkdSwipeArg(
                swipeArg,
                buildCoordinateEnv(screenSize, triggerBounds),
            )
            assertTrue(
                "preset $id evaluation failed: ${(evaluation as? SwipeEvaluationResult.Failure)?.error}",
                evaluation is SwipeEvaluationResult.Success,
            )
            val success = evaluation as SwipeEvaluationResult.Success
            add(
                buildJsonObject {
                    put("id", id)
                    put("draft", draft.toJsonObject())
                    put("swipeArg", swipeArg.toJsonObject())
                    put("anchor", detectedAnchor.wire)
                    put("summary", formatSwipeSummary(swipeArg, screenSize, triggerBounds))
                    put("evaluation", projectEvaluation(success))
                },
            )
        }
    }
    return buildJsonObject { put("results", results) }
}

private fun runSwipeExpression(input: JsonObject): JsonObject {
    val env = parseCoordinateEnv(input.getValue("env") as JsonObject)
    val results = buildJsonArray {
        for (item in input.getValue("cases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val expressionElement = case.getValue("expression")
            val expression = coordValueFromJson(expressionElement)
            val compiled = validateGkdCoordinateExpression(expression)
            if (!compiled.ok) {
                add(
                    buildJsonObject {
                        put("id", id)
                        put("expression", expressionElement)
                        put("compileOk", false)
                    },
                )
                continue
            }
            val evaluated = evaluateGkdCoordinateExpression(expression, env)
            if (evaluated.ok) {
                add(
                    buildJsonObject {
                        put("id", id)
                        put("expression", expressionElement)
                        put("compileOk", true)
                        put("evalOk", true)
                        put("value", testNumberJson(round6(evaluated.value!!)))
                    },
                )
            } else {
                add(
                    buildJsonObject {
                        put("id", id)
                        put("expression", expressionElement)
                        put("compileOk", true)
                        put("evalOk", false)
                        put("errorCode", evaluated.code!!)
                    },
                )
            }
        }
    }
    return buildJsonObject { put("results", results) }
}

private fun runSwipeDraftValidation(input: JsonObject): JsonObject {
    val results = buildJsonArray {
        for (item in input.getValue("cases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val draft = SwipeDraftConfig.fromJsonObject(case.getValue("draft") as JsonObject)
                ?: error("case $id draft 解析失败")
            val resolved = resolveSwipeDraftToArg(draft)
            if (resolved.ok) {
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ok", true)
                        put("swipeArg", resolved.swipeArg!!.toJsonObject())
                    },
                )
            } else {
                val sortedKeys = resolved.errors.keys.sorted()
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ok", false)
                        putJsonArray("errorFields") {
                            sortedKeys.forEach { add(JsonPrimitive(it)) }
                        }
                        put(
                            "errors",
                            buildJsonObject {
                                sortedKeys.forEach { key ->
                                    put(key, resolved.errors.getValue(key))
                                }
                            },
                        )
                    },
                )
            }
        }
    }
    return buildJsonObject { put("results", results) }
}

private fun runSwipeGuardrails(input: JsonObject): JsonObject {
    val snapshot = input.getValue("snapshot") as JsonObject
    val screenSize = parseScreenSize(snapshot)
    val results = buildJsonArray {
        for (item in input.getValue("cases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val triggerBounds = findTriggerBounds(snapshot, case["triggerNodeId"].asLongOrNull())
            val swipeArg = GkdSwipeArg.fromJsonObject(case.getValue("swipeArg") as JsonObject)
                ?: error("case $id swipeArg 解析失败")
            val rule = (case["rule"] as? JsonObject)?.let(SwipeRuleContext::fromJsonObject)
            val group = (case["group"] as? JsonObject)?.let(SwipeRuleContext::fromJsonObject)
            val report = evaluateSwipeGuardrails(
                swipeArg = swipeArg,
                screenSize = screenSize,
                triggerBounds = triggerBounds,
                rule = rule,
                group = group,
            )
            add(
                buildJsonObject {
                    put("id", id)
                    put("anchor", report.anchor.wire)
                    put(
                        "evaluation",
                        report.evaluation?.let(::projectEvaluation) ?: JsonNull,
                    )
                    putJsonArray("hardErrors") {
                        report.hardErrors.forEach { add(JsonPrimitive(it)) }
                    }
                    putJsonArray("softWarnings") {
                        for (warning in report.softWarnings) {
                            add(
                                buildJsonObject {
                                    put("code", warning.code)
                                    put("penalty", warning.penalty)
                                    put("label", warning.label)
                                    put("reason", warning.reason)
                                },
                            )
                        }
                    }
                },
            )
        }
    }
    return buildJsonObject { put("results", results) }
}

private fun runSwipeAppDraft(input: JsonObject): JsonObject {
    val snapshot = input.getValue("snapshot") as JsonObject
    val screenSize = parseScreenSize(snapshot)
    val triggerBounds = findTriggerBounds(snapshot, input["triggerNodeId"].asLongOrNull())
    val results = buildJsonArray {
        for (item in input.getValue("cases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val appDraft = case.getValue("appDraft")
            val validation = validateSwipeAppDraftStrict(appDraft)
            val hardErrors = collectAppDraftSwipeHardErrors(appDraft, screenSize, triggerBounds)
            add(
                buildJsonObject {
                    put("id", id)
                    put("valid", validation.valid)
                    putJsonArray("issues") {
                        for (issue in validation.issues) {
                            add(
                                buildJsonObject {
                                    put("path", issue.path)
                                    put("code", issue.code)
                                    put("message", issue.message)
                                },
                            )
                        }
                    }
                    putJsonArray("hardErrors") {
                        hardErrors.forEach { add(JsonPrimitive(it)) }
                    }
                },
            )
        }
    }
    return buildJsonObject { put("results", results) }
}

private fun runSwipeOperation(operation: String, input: JsonObject): JsonObject = when (operation) {
    "swipe-presets" -> runSwipePresets(input)
    "swipe-expression" -> runSwipeExpression(input)
    "swipe-draft-validation" -> runSwipeDraftValidation(input)
    "swipe-guardrails" -> runSwipeGuardrails(input)
    "swipe-app-draft" -> runSwipeAppDraft(input)
    else -> error("unknown swipe contract operation: $operation")
}

private fun assertContractFixture(stem: String, expectedOperation: String) {
    val inputFile = File(FIXTURE_DIR, "$stem.input.json")
    val expectedFile = File(FIXTURE_DIR, "$stem.expected.json")
    assertTrue("缺少输入夹具 ${inputFile.path}", inputFile.isFile)
    assertTrue("缺少期望夹具 ${expectedFile.path}", expectedFile.isFile)

    val input = readJsonObject(inputFile)
    val expected = readJsonObject(expectedFile)
    assertEquals("input schemaVersion", 1, input.requiredInt("schemaVersion"))
    assertEquals("expected schemaVersion", 1, expected.requiredInt("schemaVersion"))
    assertEquals("operation", expectedOperation, input.requiredString("operation"))

    val actualResult = runSwipeOperation(expectedOperation, input)
    val expectedResult = expected.getValue("result")
    assertEquals("$stem 黄金样例不一致", expectedResult, actualResult)
}

class SwipeContractsTest {
    @Test
    fun coversAllFiveGoldenFixtures() {
        val inputFiles = FIXTURE_DIR.listFiles { file -> file.isFile && file.name.endsWith(".input.json") }
            ?.sortedBy { it.name }
            ?: error("无法读取夹具目录 ${FIXTURE_DIR.path}")
        assertEquals(
            listOf(
                "app-draft-swipe-errors",
                "draft-duration-validation",
                "expression-random-const",
                "guardrail-hard-and-soft",
                "screen-and-node-presets",
            ),
            inputFiles.map { it.name.removeSuffix(".input.json") },
        )
        assertEquals(
            setOf(
                "swipe-presets",
                "swipe-expression",
                "swipe-draft-validation",
                "swipe-guardrails",
                "swipe-app-draft",
            ),
            inputFiles.map { readJsonObject(it).requiredString("operation") }.toSet(),
        )
    }

    @Test
    fun screenAndNodePresetsMatchesGoldenFixture() {
        assertContractFixture("screen-and-node-presets", "swipe-presets")
    }

    @Test
    fun expressionRandomConstMatchesGoldenFixture() {
        assertContractFixture("expression-random-const", "swipe-expression")
    }

    @Test
    fun draftDurationValidationMatchesGoldenFixture() {
        assertContractFixture("draft-duration-validation", "swipe-draft-validation")
    }

    @Test
    fun guardrailHardAndSoftMatchesGoldenFixture() {
        assertContractFixture("guardrail-hard-and-soft", "swipe-guardrails")
    }

    @Test
    fun appDraftSwipeErrorsMatchesGoldenFixture() {
        assertContractFixture("app-draft-swipe-errors", "swipe-app-draft")
    }

    @Test
    fun expressionGrammarAndEvaluationMatchTs() {
        val env = SwipeCoordinateEnv(
            left = 10.0,
            top = 20.0,
            right = 110.0,
            bottom = 220.0,
            width = 100.0,
            height = 200.0,
            screenWidth = 1080.0,
            screenHeight = 1920.0,
            random = 0.42,
        )
        val values = mapOf(
            "left" to 10.0,
            "top" to 20.0,
            "right" to 110.0,
            "bottom" to 220.0,
            "width" to 100.0,
            "height" to 200.0,
            "screenWidth" to 1080.0,
            "screenHeight" to 1920.0,
            "random" to 0.42,
        )
        assertEquals(9, ALLOWED_GKD_EXPRESSION_VARS.size)
        for ((name, expected) in values) {
            assertTrue("validate $name", validateGkdCoordinateExpression(name).ok)
            assertEquals(name, expected, evaluateGkdCoordinateExpression(name, env).value!!, 0.0)
        }
        assertEquals(7.0, evaluateGkdCoordinateExpression("1 + 2 * 3", env).value!!, 0.0)
        assertEquals(9.0, evaluateGkdCoordinateExpression("(1 + 2) * 3", env).value!!, 0.0)
        assertEquals(-3.5, evaluateGkdCoordinateExpression("-7 / 2", env).value!!, 0.0)
        assertEquals(-1.0, evaluateGkdCoordinateExpression("-7 % 3", env).value!!, 0.0)
        assertEquals(1.0, evaluateGkdCoordinateExpression("7 % -3", env).value!!, 0.0)
        assertEquals(5.0, evaluateGkdCoordinateExpression("+5", env).value!!, 0.0)
        assertEquals(-5.0, evaluateGkdCoordinateExpression("-(2 + 3)", env).value!!, 0.0)
        assertEquals(0.001, evaluateGkdCoordinateExpression("1e-3", env).value!!, 0.0)
        assertEquals(100.0, evaluateGkdCoordinateExpression("1E+2", env).value!!, 0.0)
        assertEquals(150.0, evaluateGkdCoordinateExpression("1.5e2", env).value!!, 0.0)
        assertEquals(0.0, evaluateGkdCoordinateExpression("random - random", env).value!!, 0.0)
        assertEquals(0.9, evaluateGkdCoordinateExpression("random", env.copy(random = 0.9)).value!!, 0.0)

        val invalidExpressions = listOf(
            "2 ^ 3",
            "2 ** 3",
            "min(1,2)",
            "max(width,100)",
            "round(width*0.5)",
            ".5",
            "2.",
            "1.e2",
            "2width",
            "2(width+1)",
            "(width)2",
            "--2",
            "+-1",
            "++1",
            "pi",
            "NaN",
            "Infinity",
            "1 = 2",
            "[1]",
            "1\u3000+ 2",
            "1\u00A0+ 2",
        )
        for (expression in invalidExpressions) {
            assertFalse(expression, validateGkdCoordinateExpression(expression).ok)
        }
        val deep = "(".repeat(200) + "1" + ")".repeat(200)
        assertFalse(validateGkdCoordinateExpression(deep).ok)
        assertFalse(validateGkdCoordinateExpression("1".repeat(16385)).ok)
        assertTrue(validateGkdCoordinateExpression("100 / width").ok)

        val divisionByZero = evaluateGkdCoordinateExpression("100 / (width - width)", env)
        assertFalse(divisionByZero.ok)
        assertEquals("division-by-zero", divisionByZero.code)
        val moduloByZero = evaluateGkdCoordinateExpression("5 % 0", env)
        assertFalse(moduloByZero.ok)
        assertEquals("division-by-zero", moduloByZero.code)
        val overflow = evaluateGkdCoordinateExpression("1e308 * 10", env)
        assertFalse(overflow.ok)
        assertEquals("non-finite", overflow.code)
        val nanInput = evaluateGkdCoordinateExpression(GkdCoordValue.Number(Double.NaN), env)
        assertFalse(nanInput.ok)
        assertEquals("non-finite", nanInput.code)
        val infinityInput = evaluateGkdCoordinateExpression(GkdCoordValue.Number(Double.POSITIVE_INFINITY), env)
        assertFalse(infinityInput.ok)
        assertEquals("non-finite", infinityInput.code)
    }

    @Test
    fun positionAndSwipeEvaluationMatchTs() {
        val env = SwipeCoordinateEnv(
            left = 10.0,
            top = 20.0,
            right = 110.0,
            bottom = 220.0,
            width = 100.0,
            height = 200.0,
            screenWidth = 1080.0,
            screenHeight = 1920.0,
            random = 0.5,
        )
        val leftTop = evaluateGkdPosition(
            GkdPosition(
                left = GkdCoordValue.Number(5.0),
                top = GkdCoordValue.Number(5.0),
            ),
            env,
        )
        assertTrue(leftTop.ok)
        assertEquals(15.0, leftTop.x!!, 0.0)
        assertEquals(25.0, leftTop.y!!, 0.0)

        val rightBottom = evaluateGkdPosition(
            GkdPosition(
                right = GkdCoordValue.Number(10.0),
                bottom = GkdCoordValue.Number(20.0),
            ),
            env,
        )
        assertTrue(rightBottom.ok)
        assertEquals(100.0, rightBottom.x!!, 0.0)
        assertEquals(200.0, rightBottom.y!!, 0.0)

        val priority = evaluateGkdPosition(
            GkdPosition(
                left = GkdCoordValue.Number(1.0),
                right = GkdCoordValue.Number(2.0),
                x = GkdCoordValue.Number(3.0),
                top = GkdCoordValue.Number(1.0),
                bottom = GkdCoordValue.Number(2.0),
                y = GkdCoordValue.Number(3.0),
            ),
            env,
        )
        assertTrue(priority.ok)
        assertEquals(11.0, priority.x!!, 0.0)
        assertEquals(21.0, priority.y!!, 0.0)

        val shadowedInvalid = evaluateGkdPosition(
            GkdPosition(
                left = GkdCoordValue.Number(5.0),
                right = GkdCoordValue.Text("1 ** 2"),
                top = GkdCoordValue.Number(5.0),
            ),
            env,
        )
        assertFalse(shadowedInvalid.ok)
        assertEquals("right", shadowedInvalid.field)

        val crossAxis = evaluateGkdPosition(
            GkdPosition(
                x = GkdCoordValue.Text("100"),
                top = GkdCoordValue.Text("50"),
            ),
            env,
        )
        assertTrue(crossAxis.ok)
        assertEquals(100.0, crossAxis.x!!, 0.0)
        assertEquals(70.0, crossAxis.y!!, 0.0)

        val inBounds = evaluateGkdPosition(
            GkdPosition(
                x = GkdCoordValue.Number(1080.0),
                y = GkdCoordValue.Number(1920.0),
            ),
            env,
        )
        assertTrue(inBounds.inBounds!!)
        val outside = evaluateGkdPosition(
            GkdPosition(
                x = GkdCoordValue.Text("-1"),
                y = GkdCoordValue.Number(0.0),
            ),
            env,
        )
        assertFalse(outside.inBounds!!)

        val swipe = GkdSwipeArg(
            start = GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.72"),
            ),
            end = GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.28"),
            ),
            duration = 280L,
        )
        val normal = evaluateGkdSwipeArg(swipe, env) as SwipeEvaluationResult.Success
        assertEquals(540.0, normal.startX, 1e-9)
        assertEquals(1382.4, normal.startY, 1e-9)
        assertEquals(540.0, normal.endX, 1e-9)
        assertEquals(537.6, normal.endY, 1e-9)
        assertEquals(844.8, normal.distancePx, 1e-9)
        assertEquals(SwipeDirection.UP, normal.direction)
        assertTrue(normal.inBounds)
        assertFalse(normal.isPressOnly)

        val pressOnly = evaluateGkdSwipeArg(
            GkdSwipeArg(
                start = GkdPosition(
                    x = GkdCoordValue.Number(100.0),
                    y = GkdCoordValue.Number(200.0),
                ),
                duration = 100L,
            ),
            env,
        ) as SwipeEvaluationResult.Success
        assertTrue(pressOnly.isPressOnly)
        assertEquals(100.0, pressOnly.startX, 0.0)
        assertEquals(100.0, pressOnly.endX, 0.0)
        assertEquals(200.0, pressOnly.endY, 0.0)
        assertEquals(0.0, pressOnly.distancePx, 0.0)
        assertEquals(SwipeDirection.CUSTOM, pressOnly.direction)

        val failedEnd = evaluateGkdSwipeArg(
            GkdSwipeArg(
                start = GkdPosition(
                    x = GkdCoordValue.Text("100"),
                    y = GkdCoordValue.Text("100"),
                ),
                end = GkdPosition(
                    x = GkdCoordValue.Text("100 / 0"),
                    y = GkdCoordValue.Text("100"),
                ),
                duration = 280L,
            ),
            env,
        )
        assertFalse(failedEnd.ok)

        val diagonal = evaluateGkdSwipeArg(
            GkdSwipeArg(
                start = GkdPosition(
                    x = GkdCoordValue.Number(100.0),
                    y = GkdCoordValue.Number(200.0),
                ),
                end = GkdPosition(
                    x = GkdCoordValue.Number(600.0),
                    y = GkdCoordValue.Number(600.0),
                ),
                duration = 280L,
            ),
            env,
        ) as SwipeEvaluationResult.Success
        assertEquals(SwipeDirection.CUSTOM, diagonal.direction)

        val slightSkew = evaluateGkdSwipeArg(
            GkdSwipeArg(
                start = GkdPosition(
                    x = GkdCoordValue.Number(100.0),
                    y = GkdCoordValue.Number(500.0),
                ),
                end = GkdPosition(
                    x = GkdCoordValue.Number(600.0),
                    y = GkdCoordValue.Number(600.0),
                ),
                duration = 280L,
            ),
            env,
        ) as SwipeEvaluationResult.Success
        assertEquals(SwipeDirection.RIGHT, slightSkew.direction)
    }

    @Test
    fun presetPixelsAnchorAndNormalizeMatchTs() {
        val env = SwipeCoordinateEnv(
            left = 10.0,
            top = 20.0,
            right = 110.0,
            bottom = 220.0,
            width = 100.0,
            height = 200.0,
            screenWidth = 1080.0,
            screenHeight = 1920.0,
            random = 0.5,
        )
        assertEquals("0.5", formatRatioNumber(0.5))
        assertEquals("0.72", formatRatioNumber(0.72))
        assertEquals("0.18", formatRatioNumber(0.18))
        assertEquals("0", formatRatioNumber(0.0))
        assertEquals("1", formatRatioNumber(1.0))
        assertEquals("0.33", formatRatioNumber(0.333))

        val screenUp = buildPresetSwipeDraft(SwipeDirection.UP, SwipeCoordinateAnchor.SCREEN)
        assertEquals(SwipeDirection.UP, screenUp.direction)
        assertEquals(GkdCoordValue.Number(280.0), screenUp.duration)
        assertEquals(
            GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.72"),
            ),
            screenUp.start,
        )
        assertEquals(
            GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.28"),
            ),
            screenUp.end,
        )

        val nodeRight = buildPresetSwipeDraft(SwipeDirection.RIGHT, SwipeCoordinateAnchor.NODE)
        assertEquals(GkdCoordValue.Number(200.0), nodeRight.duration)
        assertEquals(
            GkdPosition(
                left = GkdCoordValue.Text("width * 0.18"),
                top = GkdCoordValue.Text("height * 0.5"),
            ),
            nodeRight.start,
        )
        assertEquals(
            GkdPosition(
                left = GkdCoordValue.Text("width * 0.82"),
                top = GkdCoordValue.Text("height * 0.5"),
            ),
            nodeRight.end,
        )

        val screenPixels = pixelsToSwipeArg(
            SwipePixelPoints(startX = 540.0, startY = 1382.4, endX = 540.0, endY = 537.6),
            SwipeCoordinateAnchor.SCREEN,
            env,
            280L,
        )
        assertEquals(
            GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.72"),
            ),
            screenPixels.start,
        )
        assertEquals(
            GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.28"),
            ),
            screenPixels.end,
        )

        val nodePixels = pixelsToSwipeArg(
            SwipePixelPoints(startX = 150.0, startY = 250.0, endX = 250.0, endY = 250.0),
            SwipeCoordinateAnchor.NODE,
            env.copy(left = 100.0, top = 200.0, width = 200.0, height = 100.0),
            100L,
        )
        assertEquals(
            GkdPosition(
                left = GkdCoordValue.Text("width * 0.25"),
                top = GkdCoordValue.Text("height * 0.5"),
            ),
            nodePixels.start,
        )
        assertEquals(
            GkdPosition(
                left = GkdCoordValue.Text("width * 0.75"),
                top = GkdCoordValue.Text("height * 0.5"),
            ),
            nodePixels.end,
        )

        assertEquals(SwipeCoordinateAnchor.SCREEN, detectSwipeAnchor(screenPixels))
        assertEquals(SwipeCoordinateAnchor.NODE, detectSwipeAnchor(nodePixels))
        assertEquals(
            SwipeCoordinateAnchor.CUSTOM,
            detectSwipeAnchor(
                GkdSwipeArg(
                    start = GkdPosition(
                        right = GkdCoordValue.Text("width * 0.1"),
                        top = GkdCoordValue.Text("height * 0.5"),
                    ),
                    end = GkdPosition(
                        right = GkdCoordValue.Text("width * 0.1"),
                        bottom = GkdCoordValue.Text("height * 0.5"),
                    ),
                    duration = 100L,
                ),
            ),
        )
        assertEquals(
            SwipeCoordinateAnchor.CUSTOM,
            detectSwipeAnchor(
                GkdSwipeArg(
                    start = GkdPosition(
                        x = GkdCoordValue.Text("width * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    duration = 100L,
                ),
            ),
        )

        val normalized = normalizeSwipeArgForCompare(
            GkdSwipeArg(
                start = GkdPosition(
                    y = GkdCoordValue.Text(" screenHeight * 0.5 "),
                    x = GkdCoordValue.Text("screenWidth*0.5"),
                ),
                duration = 280L,
            ),
        )
        assertEquals(
            """{"duration":280,"start":{"x":"screenWidth*0.5","y":"screenHeight * 0.5"}}""",
            normalized.toString(),
        )
    }

    @Test
    fun draftResolutionAndGuardrailsMatchTs() {
        val preset = buildPresetSwipeDraft(SwipeDirection.UP, SwipeCoordinateAnchor.SCREEN, 280L)
        val valid = resolveSwipeDraftToArg(preset)
        assertTrue(valid.ok)
        val validSwipeArg = valid.swipeArg ?: error("valid preset must resolve")
        assertEquals(280L, validSwipeArg.duration)

        for (bad in listOf<GkdCoordValue>(
            GkdCoordValue.Number(0.0),
            GkdCoordValue.Number(-5.0),
            GkdCoordValue.Text("0"),
            GkdCoordValue.Text("abc"),
            GkdCoordValue.Text("12.5"),
            GkdCoordValue.Number(1.5),
        )) {
            val result = resolveSwipeDraftToArg(preset.copy(duration = bad))
            assertFalse("duration=$bad", result.ok)
            assertNotNull(result.errors["duration"])
        }

        val missingVertical = resolveSwipeDraftToArg(
            preset.copy(start = GkdPosition(x = GkdCoordValue.Text("screenWidth * 0.5"))),
        )
        assertFalse(missingVertical.ok)
        assertNotNull(missingVertical.errors["start.y"])

        val illegal = resolveSwipeDraftToArg(
            preset.copy(
                start = GkdPosition(
                    x = GkdCoordValue.Text("min(1, 2)"),
                    y = GkdCoordValue.Text("screenHeight * 0.8"),
                ),
            ),
        )
        assertFalse(illegal.ok)
        assertTrue(illegal.errors.getValue("start.x").contains("min"))
        assertFalse(illegal.errors.getValue("start.x").contains("缺少水平坐标"))

        val illegalCaret = resolveSwipeDraftToArg(
            preset.copy(
                start = GkdPosition(
                    x = GkdCoordValue.Text("screenWidth ^ 2"),
                    y = GkdCoordValue.Text("screenHeight * 0.72"),
                ),
            ),
        )
        assertFalse(illegalCaret.ok)
        assertTrue(illegalCaret.errors.getValue("start.x").contains("^"))

        assertEquals("按屏幕·上滑，280ms", formatSwipeSummary(validSwipeArg))
        assertEquals(
            "按节点·右滑，200ms",
            formatSwipeSummary(
                resolveSwipeDraftToArg(
                    buildPresetSwipeDraft(SwipeDirection.RIGHT, SwipeCoordinateAnchor.NODE),
                ).swipeArg!!,
            ),
        )
        assertEquals(
            "原地按压，300ms",
            formatSwipeSummary(
                GkdSwipeArg(
                    start = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    duration = 300L,
                ),
            ),
        )
        assertEquals(
            "自定义轨迹，300ms",
            formatSwipeSummary(
                GkdSwipeArg(
                    start = GkdPosition(
                        left = GkdCoordValue.Text("width * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    end = GkdPosition(
                        left = GkdCoordValue.Text("width * 0.8"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    duration = 300L,
                ),
            ),
        )

        val screenSize = SwipeScreenSize(1080, 2400)
        val triggerBounds = SwipeTriggerBounds(
            left = 100,
            top = 200,
            right = 700,
            bottom = 1000,
            width = 600,
            height = 800,
        )
        val cleanRule = SwipeRuleContext(
            matches = listOf("[text=\"广告\"][visibleToUser=true]"),
            activityIds = listOf("com.demo.feed.MainActivity"),
            actionCd = 1200L,
        )
        val clean = evaluateSwipeGuardrails(validSwipeArg, screenSize, triggerBounds, cleanRule)
        assertTrue(clean.hardErrors.isEmpty())
        assertTrue(clean.softWarnings.isEmpty())
        assertEquals(SwipeCoordinateAnchor.SCREEN, clean.anchor)

        val noScope = evaluateSwipeGuardrails(
            validSwipeArg,
            screenSize,
            triggerBounds,
            SwipeRuleContext(matches = listOf("[text=\"广告\"]")),
        )
        assertEquals(
            listOf("missing-scope", "missing-visible-to-user"),
            noScope.softWarnings.map { it.code },
        )

        val outOfBounds = evaluateSwipeGuardrails(
            GkdSwipeArg(
                start = GkdPosition(
                    x = GkdCoordValue.Text("screenWidth * 0.5"),
                    y = GkdCoordValue.Text("screenHeight * 0.5"),
                ),
                end = GkdPosition(
                    x = GkdCoordValue.Text("screenWidth * 1.2"),
                    y = GkdCoordValue.Text("screenHeight * 0.5"),
                ),
                duration = 300L,
            ),
            screenSize,
            triggerBounds,
            cleanRule,
        )
        assertEquals(
            listOf("滑动轨迹越界：起点/终点超出屏幕 [0,1080] × [0,2400]"),
            outOfBounds.hardErrors,
        )
    }

    @Test
    fun strictAppDraftValidationCoversSwipeRules() {
        val validSwipeArg = buildJsonObject {
            put(
                "start",
                buildJsonObject {
                    put("x", "screenWidth * 0.5")
                    put("y", "screenHeight * 0.72")
                },
            )
            put(
                "end",
                buildJsonObject {
                    put("x", "screenWidth * 0.5")
                    put("y", "screenHeight * 0.28")
                },
            )
            put("duration", 280)
        }

        fun appWithRule(rule: JsonObject, groupExtra: JsonObject = buildJsonObject {}): JsonObject =
            buildJsonObject {
                put("id", "com.demo")
                put("name", "Demo")
                putJsonArray("groups") {
                    add(
                        buildJsonObject {
                            put("key", 0)
                            put("name", "g")
                            groupExtra.forEach { (key, value) -> put(key, value) }
                            putJsonArray("rules") {
                                add(
                                    buildJsonObject {
                                        put("key", 0)
                                        put("matches", buildJsonArray {
                                            add(JsonPrimitive("[vid=\"skip\"]"))
                                        })
                                        rule.forEach { (key, value) -> put(key, value) }
                                    },
                                )
                            }
                        },
                    )
                }
            }

        fun hasIssue(
            result: SwipeRuleValidationResult,
            path: String,
            code: String? = null,
        ): Boolean = result.issues.any { it.path == path && (code == null || it.code == code) }

        val valid = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put("swipeArg", validSwipeArg)
                },
            ),
        )
        assertTrue(valid.valid)

        val missingSwipeArg = validateSwipeAppDraftStrict(
            appWithRule(buildJsonObject { put("action", "swipe") }),
        )
        assertFalse(missingSwipeArg.valid)
        assertTrue(
            hasIssue(missingSwipeArg, "app.groups[0].rules[0].swipeArg", "missing"),
        )

        val missingEnd = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put(
                        "swipeArg",
                        buildJsonObject {
                            put(
                                "start",
                                buildJsonObject {
                                    put("x", "100")
                                    put("y", "100")
                                },
                            )
                            put("duration", 280)
                        },
                    )
                },
            ),
        )
        assertTrue(hasIssue(missingEnd, "app.groups[0].rules[0].swipeArg.end", "missing"))

        val nullEnd = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put(
                        "swipeArg",
                        buildJsonObject {
                            put(
                                "start",
                                buildJsonObject {
                                    put("x", "100")
                                    put("y", "100")
                                },
                            )
                            put("end", JsonNull)
                            put("duration", 280)
                        },
                    )
                },
            ),
        )
        assertTrue(hasIssue(nullEnd, "app.groups[0].rules[0].swipeArg.end", "value"))

        val nullCoordinate = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put(
                        "swipeArg",
                        buildJsonObject {
                            put(
                                "start",
                                buildJsonObject {
                                    put("left", JsonNull)
                                    put("top", "5")
                                },
                            )
                            put(
                                "end",
                                buildJsonObject {
                                    put("x", "1")
                                    put("y", "1")
                                },
                            )
                            put("duration", 280)
                        },
                    )
                },
            ),
        )
        assertTrue(
            hasIssue(nullCoordinate, "app.groups[0].rules[0].swipeArg.start.left", "value"),
        )

        for (duration in listOf(0, -100)) {
            val zeroDuration = validateSwipeAppDraftStrict(
                appWithRule(
                    buildJsonObject {
                        put("action", "swipe")
                        put(
                            "swipeArg",
                            buildJsonObject {
                                put(
                                    "start",
                                    buildJsonObject {
                                        put("x", "1")
                                        put("y", "1")
                                    },
                                )
                                put(
                                    "end",
                                    buildJsonObject {
                                        put("x", "2")
                                        put("y", "2")
                                    },
                                )
                                put("duration", duration)
                            },
                        )
                    },
                ),
            )
            assertTrue(
                hasIssue(zeroDuration, "app.groups[0].rules[0].swipeArg.duration", "value"),
            )
        }

        val missingAxis = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put(
                        "swipeArg",
                        buildJsonObject {
                            put("start", buildJsonObject { put("x", "100") })
                            put(
                                "end",
                                buildJsonObject {
                                    put("x", "1")
                                    put("y", "1")
                                },
                            )
                            put("duration", 280)
                        },
                    )
                },
            ),
        )
        assertTrue(hasIssue(missingAxis, "app.groups[0].rules[0].swipeArg.start", "missing"))

        val positionConflict = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put("swipeArg", validSwipeArg)
                    put(
                        "position",
                        buildJsonObject {
                            put("x", "1")
                            put("y", "1")
                        },
                    )
                },
            ),
        )
        assertTrue(hasIssue(positionConflict, "app.groups[0].rules[0].position", "value"))

        val groupActionConflict = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("swipeArg", validSwipeArg)
                    put(
                        "position",
                        buildJsonObject {
                            put("x", "1")
                            put("y", "1")
                        },
                    )
                },
                buildJsonObject { put("action", "swipe") },
            ),
        )
        assertTrue(hasIssue(groupActionConflict, "app.groups[0].action", "value"))
        assertTrue(hasIssue(groupActionConflict, "app.groups[0].rules[0].action", "value"))
        assertTrue(hasIssue(groupActionConflict, "app.groups[0].rules[0].position", "value"))

        val implicitSwipe = validateSwipeAppDraftStrict(
            appWithRule(buildJsonObject { put("swipeArg", validSwipeArg) }),
        )
        assertTrue(hasIssue(implicitSwipe, "app.groups[0].rules[0].action", "value"))

        val badExpressions = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put(
                        "swipeArg",
                        buildJsonObject {
                            put(
                                "start",
                                buildJsonObject {
                                    put("x", "100 ^ 2")
                                    put("y", "100")
                                },
                            )
                            put(
                                "end",
                                buildJsonObject {
                                    put("x", "min(1,2)")
                                    put("y", "1")
                                },
                            )
                            put("duration", 280)
                        },
                    )
                },
            ),
        )
        assertTrue(
            hasIssue(badExpressions, "app.groups[0].rules[0].swipeArg.start.x", "value"),
        )
        assertTrue(
            hasIssue(badExpressions, "app.groups[0].rules[0].swipeArg.end.x", "value"),
        )

        val unknownSubkey = validateSwipeAppDraftStrict(
            appWithRule(
                buildJsonObject {
                    put("action", "swipe")
                    put(
                        "swipeArg",
                        validSwipeArg.toMutableMap().also { it["startX"] = JsonPrimitive(5) }
                            .let(::JsonObject),
                    )
                },
            ),
        )
        assertTrue(
            hasIssue(unknownSubkey, "app.groups[0].rules[0].swipeArg.startX", "unknown-field"),
        )
    }

    @Test
    fun guardrailsHandleAllSoftWarningCodes() {
        val screenSize = SwipeScreenSize(1000, 2000)
        val triggerBounds = SwipeTriggerBounds(
            left = 400,
            top = 800,
            right = 490,
            bottom = 900,
            width = 90,
            height = 100,
        )
        val cleanArg = GkdSwipeArg(
            start = GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.72"),
            ),
            end = GkdPosition(
                x = GkdCoordValue.Text("screenWidth * 0.5"),
                y = GkdCoordValue.Text("screenHeight * 0.28"),
            ),
            duration = 280L,
        )
        val baseRule = SwipeRuleContext(
            matches = listOf("[text=\"广告\"][visibleToUser=true]"),
            activityIds = listOf("com.demo.MainActivity"),
            actionCd = 1200L,
        )
        fun codes(arg: GkdSwipeArg, rule: SwipeRuleContext = baseRule): List<String> =
            evaluateSwipeGuardrails(arg, screenSize, triggerBounds, rule).softWarnings.map { it.code }

        assertTrue(codes(cleanArg).isEmpty())
        assertTrue(codes(cleanArg, baseRule.copy(activityIds = null)).contains("missing-scope"))
        assertTrue(
            codes(cleanArg, baseRule.copy(matches = listOf("[text=\"广告\"]")))
                .contains("missing-visible-to-user"),
        )
        assertTrue(
            codes(cleanArg, baseRule.copy(actionCd = 500L)).contains("low-action-cd"),
        )
        assertTrue(
            codes(
                cleanArg.copy(
                    start = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.05"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    end = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                ),
            ).contains("edge-gesture-zone"),
        )
        assertTrue(
            codes(
                cleanArg.copy(
                    start = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    end = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.52"),
                    ),
                ),
            ).contains("short-distance"),
        )
        assertTrue(codes(cleanArg.copy(duration = 80L)).contains("extreme-duration"))
        assertTrue(codes(cleanArg.copy(duration = 600L)).contains("extreme-duration"))
        assertTrue(
            codes(
                GkdSwipeArg(
                    start = GkdPosition(
                        left = GkdCoordValue.Text("width * 0.18"),
                        top = GkdCoordValue.Text("height * 0.5"),
                    ),
                    end = GkdPosition(
                        left = GkdCoordValue.Text("width * 0.82"),
                        top = GkdCoordValue.Text("height * 0.5"),
                    ),
                    duration = 200L,
                ),
            ).contains("small-node-anchor"),
        )
        assertTrue(
            codes(
                GkdSwipeArg(
                    start = GkdPosition(
                        x = GkdCoordValue.Number(540.0),
                        y = GkdCoordValue.Number(960.0),
                    ),
                    end = GkdPosition(
                        x = GkdCoordValue.Number(540.0),
                        y = GkdCoordValue.Number(200.0),
                    ),
                    duration = 280L,
                ),
            ).contains("hardcoded-pixel-coords"),
        )
    }
}
