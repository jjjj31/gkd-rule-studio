package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.getNodeSelectionOptions
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickExistingNode
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.flow.parseCustomScenario
import com.gkdrulebuilder.android.domain.flow.resolveCustomScenarioSettings
import com.gkdrulebuilder.android.domain.flow.toJsonObject as scenarioToJsonObject
import com.gkdrulebuilder.android.domain.flow.toScenarioSettingsJsonObject
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateEnv
import com.gkdrulebuilder.android.domain.swipe.round6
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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.floor

private val CONTRACT_JSON = Json {
    isLenient = false
    ignoreUnknownKeys = true
}
private val FIXTURE_DIR: File by lazy(::locateClickPositionFixtureDir)

private fun locateClickPositionFixtureDir(): File {
    var current: File? = File(".").absoluteFile.normalize()
    while (current != null) {
        val candidate = File(current, "contracts/fixtures/08-click-position")
        if (candidate.isDirectory) return candidate
        current = current.parentFile
    }
    error("无法从 ${File(".").absolutePath} 向上定位 contracts/fixtures/08-click-position")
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

private fun JsonElement?.asIntOrNull(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.intOrNull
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

private fun parseEnv(obj: JsonObject): SwipeCoordinateEnv = SwipeCoordinateEnv(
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

private fun parsePoint(obj: JsonObject): PositionPixelPoint = PositionPixelPoint(
    x = obj.requiredDouble("x"),
    y = obj.requiredDouble("y"),
)

private fun buildSnapshotFromFixture(input: JsonObject): NormalizedSnapshot {
    val raw = CONTRACT_JSON.decodeFromJsonElement(
        RawGkdSnapshot.serializer(),
        input.getValue("snapshot"),
    )
    return normalizeSnapshot(raw, "contracts-fixture")
}

private fun putSortedErrors(
    builder: kotlinx.serialization.json.JsonObjectBuilder,
    errors: Map<String, String>,
) {
    val sortedKeys = errors.keys.sorted()
    builder.putJsonArray("errorFields") {
        sortedKeys.forEach { add(JsonPrimitive(it)) }
    }
    builder.put(
        "errors",
        buildJsonObject {
            sortedKeys.forEach { key -> put(key, errors.getValue(key)) }
        },
    )
}

private fun runClickPositionAdaptive(input: JsonObject): JsonObject = buildJsonObject {
    put(
        "formatRatioResults",
        buildJsonArray {
            for (item in input.getValue("formatRatioCases") as JsonArray) {
                val case = item as JsonObject
                val id = case.requiredString("id")
                val ratio = case.requiredDouble("ratio")
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ratio", case.getValue("ratio"))
                        put("formatted", formatPositionRatio(ratio))
                    },
                )
            }
        },
    )
    put(
        "adaptiveResults",
        buildJsonArray {
            for (item in input.getValue("adaptiveCases") as JsonArray) {
                val case = item as JsonObject
                val id = case.requiredString("id")
                val anchor = ClickPositionAnchor.fromWire(case.requiredString("anchor"))
                    ?: error("adaptive case $id unknown anchor")
                val point = parsePoint(case.getValue("point") as JsonObject)
                val env = parseEnv(case.getValue("env") as JsonObject)
                val res = pixelToAdaptivePosition(point, anchor, env)
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ok", res.ok)
                        if (res.ok) {
                            put("anchor", res.anchor!!.wire)
                            put("position", res.position!!.toJsonObject())
                        } else {
                            putSortedErrors(this, res.errors)
                        }
                    },
                )
            }
        },
    )
    put(
        "detectAnchorResults",
        buildJsonArray {
            for (item in input.getValue("detectAnchorCases") as JsonArray) {
                val case = item as JsonObject
                val id = case.requiredString("id")
                val position = GkdPosition.fromJsonObject(case.getValue("position") as JsonObject)
                add(
                    buildJsonObject {
                        put("id", id)
                        put("anchor", detectPositionAnchor(position).wire)
                    },
                )
            }
        },
    )
    put(
        "switchAnchorResults",
        buildJsonArray {
            for (item in input.getValue("switchAnchorCases") as JsonArray) {
                val case = item as JsonObject
                val id = case.requiredString("id")
                val draft = ClickPositionDraftConfig.fromJsonObject(
                    case.getValue("draft") as JsonObject,
                ) ?: error("switch case $id invalid draft")
                val nextAnchor = ClickPositionAnchor.fromWire(case.requiredString("nextAnchor"))
                    ?: error("switch case $id unknown nextAnchor")
                val env = parseEnv(case.getValue("env") as JsonObject)
                val fallback = (case["fallbackPixel"] as? JsonObject)?.let(::parsePoint)
                val res = switchPositionDraftAnchor(draft, nextAnchor, env, fallback)
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ok", res.ok)
                        put("draft", res.draft.toJsonObject())
                        if (res.ok) {
                            put(
                                "pixel",
                                buildJsonObject {
                                    put("x", testNumberJson(round6(res.pixel!!.x)))
                                    put("y", testNumberJson(round6(res.pixel.y)))
                                },
                            )
                        } else {
                            putSortedErrors(this, res.errors)
                        }
                    },
                )
            }
        },
    )
    put(
        "reanchorResults",
        buildJsonArray {
            for (item in input.getValue("reanchorCases") as JsonArray) {
                val case = item as JsonObject
                val id = case.requiredString("id")
                val draft = ClickPositionDraftConfig.fromJsonObject(
                    case.getValue("draft") as JsonObject,
                ) ?: error("reanchor case $id invalid draft")
                val oldEnv = parseEnv(case.getValue("oldEnv") as JsonObject)
                val newEnv = parseEnv(case.getValue("newEnv") as JsonObject)
                val fallback = (case["fallbackPixel"] as? JsonObject)?.let(::parsePoint)
                val res = reanchorPositionDraft(draft, oldEnv, newEnv, fallback)
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ok", res.ok)
                        put("draft", res.draft.toJsonObject())
                        if (res.ok) {
                            put(
                                "pixel",
                                buildJsonObject {
                                    put("x", testNumberJson(round6(res.pixel!!.x)))
                                    put("y", testNumberJson(round6(res.pixel.y)))
                                },
                            )
                        } else {
                            putSortedErrors(this, res.errors)
                        }
                    },
                )
            }
        },
    )
    put(
        "resolveDraftResults",
        buildJsonArray {
            for (item in input.getValue("resolveDraftCases") as JsonArray) {
                val case = item as JsonObject
                val id = case.requiredString("id")
                val draft = ClickPositionDraftConfig.fromJsonObject(
                    case.getValue("draft") as JsonObject,
                )
                val res = resolvePositionDraft(draft)
                add(
                    buildJsonObject {
                        put("id", id)
                        put("ok", res.ok)
                        if (res.ok) {
                            put("position", res.position!!.toJsonObject())
                        } else {
                            putSortedErrors(this, res.errors)
                        }
                    },
                )
            }
        },
    )
}

private fun runClickPositionGuardrails(input: JsonObject): JsonObject {
    val snapshot = buildSnapshotFromFixture(input)
    return buildJsonObject {
        put(
            "guardrailResults",
            buildJsonArray {
                for (item in input.getValue("guardrailCases") as JsonArray) {
                    val case = item as JsonObject
                    val id = case.requiredString("id")
                    val anchorNodeId = case["anchorNodeId"].asIntOrNull()
                    val anchorNode = anchorNodeId?.let(snapshot.nodeById::get)
                    val position = GkdPosition.fromJsonObject(case.getValue("position") as JsonObject)
                    val rule = (case["rule"] as? JsonObject)?.let(PositionRuleContext::fromJsonObject)
                    val group = (case["group"] as? JsonObject)?.let(PositionRuleContext::fromJsonObject)
                    val report = evaluatePositionGuardrails(
                        position = position,
                        snapshot = snapshot,
                        anchorNode = anchorNode,
                        rule = rule,
                        group = group,
                    )
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("anchor", report.anchor.wire)
                            put(
                                "evaluation",
                                report.evaluation?.let { eval ->
                                    buildJsonObject {
                                        put("x", testNumberJson(round6(eval.x)))
                                        put("y", testNumberJson(round6(eval.y)))
                                        put("inBounds", eval.inBounds)
                                    }
                                } ?: JsonNull,
                            )
                            put(
                                "evaluatedTargetNodeId",
                                report.evaluatedTargetNodeId?.let(::JsonPrimitive) ?: JsonNull,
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
            },
        )
        put(
            "summaryResults",
            buildJsonArray {
                for (item in input.getValue("summaryCases") as JsonArray) {
                    val case = item as JsonObject
                    val id = case.requiredString("id")
                    val anchorNodeId = case["anchorNodeId"].asIntOrNull()
                    val anchorNode = anchorNodeId?.let(snapshot.nodeById::get)
                    val position = GkdPosition.fromJsonObject(case.getValue("position") as JsonObject)
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("summary", formatPositionSummary(position, snapshot, anchorNode))
                        },
                    )
                }
            },
        )
    }
}

private fun runClickPositionValidation(input: JsonObject): JsonObject {
    val snapshot = buildSnapshotFromFixture(input)
    val anchorNode = input["anchorNodeId"].asIntOrNull()?.let(snapshot.nodeById::get)
    return buildJsonObject {
        put(
            "strictResults",
            buildJsonArray {
                for (item in input.getValue("strictCases") as JsonArray) {
                    val case = item as JsonObject
                    val id = case.requiredString("id")
                    val appDraft = case.getValue("appDraft")
                    val validation = validateAppRuleDraftJson(appDraft, strict = true)
                    val hardErrors = collectAppDraftPositionHardErrors(
                        app = appDraft,
                        snapshot = snapshot,
                        anchorNode = anchorNode,
                    )
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("valid", validation.valid)
                            putJsonArray("issues") {
                                for (issue in validation.issues) {
                                    add(
                                        buildJsonObject {
                                            put("path", issue.path)
                                            put("code", issue.code.wire)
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
            },
        )
        put(
            "nonStrictResults",
            buildJsonArray {
                for (item in input.getValue("nonStrictCases") as JsonArray) {
                    val case = item as JsonObject
                    val id = case.requiredString("id")
                    val appDraft = case.getValue("appDraft")
                    val validation = validateAppRuleDraftJson(appDraft, strict = false)
                    add(
                        buildJsonObject {
                            put("id", id)
                            put("valid", validation.valid)
                            putJsonArray("issues") {
                                for (issue in validation.issues) {
                                    add(
                                        buildJsonObject {
                                            put("path", issue.path)
                                            put("code", issue.code.wire)
                                            put("message", issue.message)
                                        },
                                    )
                                }
                            }
                            putJsonArray("warnings") {
                                for (warning in validation.warnings) {
                                    add(
                                        buildJsonObject {
                                            put("path", warning.path)
                                            put("code", warning.code.wire)
                                            put("message", warning.message)
                                        },
                                    )
                                }
                            }
                        },
                    )
                }
            },
        )
    }
}

private fun parseRuleSettingsWithPosition(element: JsonElement): RuleSettings {
    val obj = element.jsonObject
    fun optionalString(key: String): String? =
        obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    fun optionalInt(key: String): Int? =
        obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull

    fun optionalBool(key: String): Boolean? =
        obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull

    val positionDraft = (obj["positionDraft"] as? JsonObject)
        ?.let(ClickPositionDraftConfig::fromJsonObject)
    return RuleSettings(
        groupName = optionalString("groupName") ?: "开屏广告",
        activityIds = optionalString("activityIds") ?: "",
        matchTime = optionalInt("matchTime"),
        actionMaximum = optionalInt("actionMaximum"),
        actionCd = optionalInt("actionCd"),
        resetMatch = optionalString("resetMatch") ?: "",
        action = optionalString("action"),
        actionDelay = optionalInt("actionDelay"),
        forcedTime = optionalInt("forcedTime"),
        matchRoot = optionalBool("matchRoot"),
        positionDraft = positionDraft,
    )
}

private fun projectOffsetCandidate(
    candidate: SelectorCandidate,
    index: Int,
): JsonObject {
    val guidance = getCandidateGuidance(candidate, index)
    return buildJsonObject {
        put("rank", index + 1)
        put("strategyName", candidate.strategyName.wire)
        putJsonArray("matches") {
            candidate.rule.matches.forEach { add(JsonPrimitive(it)) }
        }
        put("action", candidate.rule.action?.let(::JsonPrimitive) ?: JsonNull)
        put("position", candidate.rule.position?.toJsonObject() ?: JsonNull)
        put("riskLevel", candidate.risk.level.wire)
        put("finalScore", candidate.risk.finalScore)
        put("rankAdjustment", candidate.actionPlan.rankAdjustment)
        put("rankPenalty", candidate.rankPenalty)
        put(
            "validationStatus",
            (candidate.validation.status ?: SelectorValidationStatus.SATISFIED).wire,
        )
        put("hitCount", candidate.validation.hitCount)
        putJsonArray("clickNodeIds") {
            candidate.validation.clickNodes.map { it.id }.sorted().forEach { add(JsonPrimitive(it)) }
        }
        putJsonArray("supportNodeIds") {
            candidate.validation.supportNodes.map { it.id }.sorted().forEach { add(JsonPrimitive(it)) }
        }
        putJsonArray("riskItems") {
            for (item in candidate.risk.items) {
                add(
                    buildJsonObject {
                        put("label", item.label)
                        put("value", item.value)
                        put("reason", item.reason)
                    },
                )
            }
        }
        putJsonArray("riskNotes") {
            candidate.riskNotes.forEach { add(JsonPrimitive(it)) }
        }
        put(
            "guidance",
            buildJsonObject {
                put("tone", guidance.tone.wire)
                put("label", guidance.label)
                put("reason", guidance.reason)
            },
        )
    }
}

private data class GeneratedOffsetCase(
    val snapshot: NormalizedSnapshot,
    val pick: com.gkdrulebuilder.android.domain.core.NodePickResult,
    val ruleSettings: RuleSettings,
    val candidates: List<SelectorCandidate>,
)

private fun runClickPositionLocalCandidates(input: JsonObject): JsonObject {
    val defaultSnapshot = buildSnapshotFromFixture(input)
    val generatedByCaseId = LinkedHashMap<String, GeneratedOffsetCase>()

    val candidateResults = buildJsonArray {
        for (item in input.getValue("candidateCases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val snapshot = (case["snapshot"] as? JsonObject)?.let { rawObj ->
                val raw = CONTRACT_JSON.decodeFromJsonElement(
                    RawGkdSnapshot.serializer(),
                    rawObj,
                )
                normalizeSnapshot(raw, "contracts-fixture")
            } ?: defaultSnapshot
            val anchorNodeId = case.requiredInt("anchorNodeId")
            val anchorNode = snapshot.nodeById[anchorNodeId]
                ?: error("candidate case $id missing anchor node #$anchorNodeId")
            val pick = pickExistingNode(snapshot, anchorNode)
            val ruleSettings = parseRuleSettingsWithPosition(case.getValue("ruleSettings"))
            val candidates = generateRegionSelectorCandidates(
                snapshot = snapshot,
                ruleSettings = ruleSettings,
                pickResult = pick,
            )
            check(candidates.isNotEmpty()) { "candidate case $id produced no candidates" }
            generatedByCaseId[id] = GeneratedOffsetCase(
                snapshot = snapshot,
                pick = pick,
                ruleSettings = ruleSettings,
                candidates = candidates,
            )
            val topCount = case["topCandidateCount"].asIntOrNull() ?: 3
            val ruleDraft = createAppRuleDraft(snapshot, candidates[0], candidates)
            val strictValid = validateAppRuleDraft(ruleDraft, strict = true).valid
            add(
                buildJsonObject {
                    put("id", id)
                    put("anchorNodeId", anchorNodeId)
                    put("candidateCount", candidates.size)
                    putJsonArray("topCandidates") {
                        candidates.take(topCount).forEachIndexed { idx, candidate ->
                            add(projectOffsetCandidate(candidate, idx))
                        }
                    }
                    put("ruleDraft", ruleDraft.toJsonObject())
                    put("strictValid", strictValid)
                },
            )
        }
    }

    val reapplyResults = buildJsonArray {
        for (item in input.getValue("reapplyCases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val baseCaseId = case.requiredString("baseCaseId")
            val base = generatedByCaseId[baseCaseId]
                ?: error("reapply case $id unknown baseCaseId $baseCaseId")
            val nextDraft = ClickPositionDraftConfig.fromJsonObject(
                case.getValue("nextPositionDraft") as JsonObject,
            ) ?: error("reapply case $id invalid nextPositionDraft")
            val nextSettings = base.ruleSettings.copy(positionDraft = nextDraft)
            val reapplied = reapplyPositionDraftToCandidates(
                candidates = base.candidates,
                snapshot = base.snapshot,
                ruleSettings = nextSettings,
            )
            val fresh = generateRegionSelectorCandidates(
                snapshot = base.snapshot,
                ruleSettings = nextSettings,
                pickResult = base.pick,
            )
            val freshById = fresh.associateBy { it.id }
            val matchesFresh = reapplied.size == fresh.size &&
                reapplied.all { patched ->
                    val counterpart = freshById[patched.id] ?: return@all false
                    patched.rule == counterpart.rule &&
                        patched.actionPlan == counterpart.actionPlan &&
                        patched.risk == counterpart.risk &&
                        patched.riskNotes == counterpart.riskNotes
                }
            add(
                buildJsonObject {
                    put("id", id)
                    put("matchesFreshRegeneration", matchesFresh)
                    put("topCandidate", projectOffsetCandidate(reapplied[0], 0))
                },
            )
        }
    }

    val selectionOptionResults = buildJsonArray {
        for (item in input.getValue("selectionOptionCases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val pointObj = case.getValue("point") as JsonObject
            val pick = pickNodeAtPoint(
                defaultSnapshot,
                NodePoint(pointObj.requiredInt("x"), pointObj.requiredInt("y")),
            ) ?: error("selectionOption case $id no hit")
            add(
                buildJsonObject {
                    put("id", id)
                    put("pickedNodeId", pick.pickedNode.id)
                    putJsonArray("defaultOptionNodeIds") {
                        getNodeSelectionOptions(defaultSnapshot, pick).forEach {
                            add(JsonPrimitive(it.node.id))
                        }
                    }
                    putJsonArray("offsetOptionNodeIds") {
                        getNodeSelectionOptions(
                            defaultSnapshot,
                            pick,
                            includeFullscreenContainers = true,
                        ).forEach {
                            add(JsonPrimitive(it.node.id))
                        }
                    }
                },
            )
        }
    }

    val customScenarioResults = buildJsonArray {
        for (item in input.getValue("customScenarioCases") as JsonArray) {
            val case = item as JsonObject
            val id = case.requiredString("id")
            val fallbackName = case.requiredString("fallbackName")
            val scenarioInput = case.requiredString("input")
            val resolveActivityId = (case["resolveActivityId"] as? JsonPrimitive)
                ?.takeIf { it !is JsonNull && it.isString }
                ?.content
            val scenario = parseCustomScenario(
                input = scenarioInput,
                snapshot = null,
                fallbackName = fallbackName,
                nowMs = 1_700_000_000_000L,
            )
            add(
                buildJsonObject {
                    put("id", id)
                    put("scenario", scenario.scenarioToJsonObject(includeId = false))
                    put(
                        "resolvedSettings",
                        resolveCustomScenarioSettings(scenario, resolveActivityId)
                            .toScenarioSettingsJsonObject(),
                    )
                },
            )
        }
    }

    return buildJsonObject {
        put("candidateResults", candidateResults)
        put("reapplyResults", reapplyResults)
        put("selectionOptionResults", selectionOptionResults)
        put("customScenarioResults", customScenarioResults)
    }
}

private fun assertClickPositionFixture(stem: String, expectedOperation: String) {
    val inputFile = File(FIXTURE_DIR, "$stem.input.json")
    val expectedFile = File(FIXTURE_DIR, "$stem.expected.json")
    assertTrue("缺少输入夹具 ${inputFile.path}", inputFile.isFile)
    assertTrue("缺少期望夹具 ${expectedFile.path}", expectedFile.isFile)

    val input = readJsonObject(inputFile)
    val expected = readJsonObject(expectedFile)
    assertEquals("input schemaVersion", 1, input.requiredInt("schemaVersion"))
    assertEquals("expected schemaVersion", 1, expected.requiredInt("schemaVersion"))
    assertEquals("operation", expectedOperation, input.requiredString("operation"))

    val actualResult = when (expectedOperation) {
        "click-position-adaptive" -> runClickPositionAdaptive(input)
        "click-position-guardrails" -> runClickPositionGuardrails(input)
        "click-position-validation" -> runClickPositionValidation(input)
        "click-position-local-candidates" -> runClickPositionLocalCandidates(input)
        else -> error("unknown click-position operation: $expectedOperation")
    }
    val expectedResult = expected.getValue("result")
    assertEquals("$stem 黄金样例不一致", expectedResult, actualResult)
}

class ClickPositionContractsTest {
    @Test
    fun coversAllFourClickPositionGoldenFixtures() {
        val inputFiles = FIXTURE_DIR.listFiles { file ->
            file.isFile && file.name.endsWith(".input.json")
        }?.sortedBy { it.name }
            ?: error("无法读取夹具目录 ${FIXTURE_DIR.path}")
        assertEquals(
            listOf(
                "adaptive-coordinates",
                "local-offset-candidates",
                "position-guardrails",
                "strict-validation-and-hard-errors",
            ),
            inputFiles.map { it.name.removeSuffix(".input.json") },
        )
    }

    @Test
    fun adaptiveCoordinatesMatchesGoldenFixture() {
        assertClickPositionFixture("adaptive-coordinates", "click-position-adaptive")
    }

    @Test
    fun localOffsetCandidatesMatchesGoldenFixture() {
        assertClickPositionFixture(
            "local-offset-candidates",
            "click-position-local-candidates",
        )
    }

    @Test
    fun positionGuardrailsMatchesGoldenFixture() {
        assertClickPositionFixture("position-guardrails", "click-position-guardrails")
    }

    @Test
    fun strictValidationAndHardErrorsMatchesGoldenFixture() {
        assertClickPositionFixture(
            "strict-validation-and-hard-errors",
            "click-position-validation",
        )
    }

    @Test
    fun convergedPositionTypesAndRuleModelsWorkSeamlessly() {
        val pos: com.gkdrulebuilder.android.domain.rules.GkdPosition =
            com.gkdrulebuilder.android.domain.swipe.GkdPosition(
                right = GkdCoordValue.Text("-width * 0.0563"),
                top = GkdCoordValue.Text("-height * 0.0571"),
            )
        assertSame(
            com.gkdrulebuilder.android.domain.swipe.GkdPosition::class.java,
            GkdPosition::class.java,
        )
        assertSame(
            com.gkdrulebuilder.android.domain.swipe.GkdCoordValue::class.java,
            GkdCoordValue::class.java,
        )
        val draft = ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.NODE,
            position = pos,
        )
        val settings = RuleSettings(positionDraft = draft)
        val actionPlan = RuleActionPlan(action = "clickCenter", position = pos)
        assertEquals(draft, settings.positionDraft)
        assertEquals(pos, actionPlan.position)
        val app = AppRuleDraft(
            id = "com.demo.modal",
            name = "Demo",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "弹窗关闭",
                    rules = listOf(
                        RuleDraft(
                            key = 0,
                            matches = listOf("[text=\"关闭\"][visibleToUser=true]"),
                            action = "clickCenter",
                            position = pos,
                        ),
                    ),
                ),
            ),
        )
        assertTrue(validateAppRuleDraft(app, strict = true).valid)
        assertEquals(emptyList<String>(), collectAppDraftPositionHardErrors(app))
    }
}
