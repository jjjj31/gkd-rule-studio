package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.ai.AiCandidateVerification
import com.gkdrulebuilder.android.domain.ai.AiCandidateVerificationOptions
import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiRuleVerification
import com.gkdrulebuilder.android.domain.ai.AiVerificationFailureCode
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.ai.analyzeRuleClickPosition
import com.gkdrulebuilder.android.domain.ai.assessAiAutoRepairNeed
import com.gkdrulebuilder.android.domain.ai.decodeAiRuleCandidateElement
import com.gkdrulebuilder.android.domain.ai.overrideAiCandidatePosition
import com.gkdrulebuilder.android.domain.ai.parseAiCandidates
import com.gkdrulebuilder.android.domain.ai.rerankAiCandidates
import com.gkdrulebuilder.android.domain.ai.restoreAiCandidatePosition
import com.gkdrulebuilder.android.domain.ai.retrieveOnDeviceFewShot
import com.gkdrulebuilder.android.domain.ai.verifyAiCandidates
import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.getNodeSelectionOptions
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickExistingNode
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.flow.FlowDraftInput
import com.gkdrulebuilder.android.domain.flow.FlowStepInput
import com.gkdrulebuilder.android.domain.flow.addAppDraftToTestSubscription
import com.gkdrulebuilder.android.domain.flow.canMergeGroups
import com.gkdrulebuilder.android.domain.flow.collectFlowDraftHardErrors
import com.gkdrulebuilder.android.domain.flow.collectFlowStepTransitionHints
import com.gkdrulebuilder.android.domain.flow.createEmptyTestSubscription
import com.gkdrulebuilder.android.domain.flow.createFlowAppRuleDraft
import com.gkdrulebuilder.android.domain.flow.formatFlowStepActionBadge
import com.gkdrulebuilder.android.domain.flow.importedRuleKeyJson
import com.gkdrulebuilder.android.domain.flow.markImportedAndClearBuffer
import com.gkdrulebuilder.android.domain.flow.parseCustomScenario
import com.gkdrulebuilder.android.domain.flow.resolveCustomScenarioSettings
import com.gkdrulebuilder.android.domain.flow.stringifyFlowRuleDraft
import com.gkdrulebuilder.android.domain.flow.toJsonObject as scenarioToJsonObject
import com.gkdrulebuilder.android.domain.flow.toScenarioSettingsJsonObject
import com.gkdrulebuilder.android.domain.flow.wasSelectorImportedJson
import com.gkdrulebuilder.android.domain.library.inspectLibraryGroup
import com.gkdrulebuilder.android.domain.library.migrateLegacyGroupCoordsToRules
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    val swipeDraft = (obj["swipeDraft"] as? JsonObject)?.let { s ->
        val start = (s["start"] as? JsonObject)?.let(GkdPosition::fromJsonObject)
        val end = (s["end"] as? JsonObject)?.let(GkdPosition::fromJsonObject)
        val duration = s["duration"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull
        if (start != null && end != null && duration != null) {
            SwipeDraftConfig(
                anchor = s["anchor"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content ?: "screen",
                direction = s["direction"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content ?: "up",
                start = start,
                end = end,
                duration = duration,
            )
        } else {
            null
        }
    }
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
        swipeDraft = swipeDraft,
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

private fun parseStringOrList(element: JsonElement?): StringOrList? {
    if (element == null || element is JsonNull) return null
    return when (element) {
        is JsonPrimitive -> if (element.isString) StringOrList.Single(element.content) else null
        is JsonArray -> StringOrList.from(
            element.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content },
        )
        else -> null
    }
}

private fun parseSwipeArgJson(element: JsonElement?): GkdSwipeArg? {
    val obj = element as? JsonObject ?: return null
    val start = (obj["start"] as? JsonObject)?.let(GkdPosition::fromJsonObject) ?: return null
    val end = (obj["end"] as? JsonObject)?.let(GkdPosition::fromJsonObject)
    val duration = obj["duration"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.longOrNull ?: return null
    return GkdSwipeArg(start = start, end = end, duration = duration)
}

private fun parseRuleDraftJson(obj: JsonObject): RuleDraft {
    fun optStr(key: String): String? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    fun optInt(key: String): Int? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
    fun optBool(key: String): Boolean? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
    val matches = (obj["matches"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
    return RuleDraft(
        key = optInt("key") ?: 0,
        matches = matches,
        name = optStr("name"),
        preKeys = (obj["preKeys"] as? JsonArray)?.map { it.jsonPrimitive.int },
        activityIds = parseStringOrList(obj["activityIds"]),
        fastQuery = optBool("fastQuery"),
        action = optStr("action"),
        actionDelay = optInt("actionDelay"),
        matchTime = optInt("matchTime"),
        actionMaximum = optInt("actionMaximum"),
        actionCd = optInt("actionCd"),
        forcedTime = optInt("forcedTime"),
        matchRoot = optBool("matchRoot"),
        resetMatch = optStr("resetMatch"),
        swipeArg = parseSwipeArgJson(obj["swipeArg"]),
        position = (obj["position"] as? JsonObject)?.let(GkdPosition::fromJsonObject),
    )
}

private fun parseGroupDraftJson(obj: JsonObject): AppRuleGroupDraft {
    fun optStr(key: String): String? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    fun optInt(key: String): Int? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull
    fun optBool(key: String): Boolean? = obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull
    return AppRuleGroupDraft(
        key = optInt("key") ?: 0,
        name = optStr("name") ?: "",
        desc = optStr("desc"),
        fastQuery = optBool("fastQuery"),
        enable = optBool("enable"),
        activityIds = parseStringOrList(obj["activityIds"]),
        matchTime = optInt("matchTime"),
        actionMaximum = optInt("actionMaximum"),
        actionCd = optInt("actionCd"),
        actionDelay = optInt("actionDelay"),
        forcedTime = optInt("forcedTime"),
        matchRoot = optBool("matchRoot"),
        resetMatch = optStr("resetMatch"),
        action = optStr("action"),
        swipeArg = parseSwipeArgJson(obj["swipeArg"]),
        position = (obj["position"] as? JsonObject)?.let(GkdPosition::fromJsonObject),
        rules = (obj["rules"] as? JsonArray)?.map { parseRuleDraftJson(it.jsonObject) } ?: emptyList(),
    )
}

private fun parseAppDraftJson(obj: JsonObject): AppRuleDraft = AppRuleDraft(
    id = obj.requiredString("id"),
    name = obj["name"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content,
    groups = (obj["groups"] as? JsonArray)?.map { parseGroupDraftJson(it.jsonObject) } ?: emptyList(),
)

private fun runClickPositionFlowAndLibrary(input: JsonObject): JsonObject {
    val mixedFlowObj = input.getValue("mixedFlow").jsonObject
    val rawSteps = mixedFlowObj.getValue("steps").jsonArray
    val steps = rawSteps.map { stepEl ->
        val rawStep = stepEl.jsonObject
        val id = rawStep.requiredString("id")
        val rawSnapshot = CONTRACT_JSON.decodeFromJsonElement(
            RawGkdSnapshot.serializer(),
            rawStep.getValue("snapshot"),
        )
        val snapshot = normalizeSnapshot(rawSnapshot, "contracts-fixture-$id")
        val targetNodeId = rawStep.requiredInt("targetNodeId")
        val targetNode = snapshot.nodeById[targetNodeId]
            ?: error("mixed flow step $id missing targetNodeId #$targetNodeId")
        val pickResult = pickExistingNode(snapshot, targetNode)
        val ruleSettings = parseRuleSettingsWithPosition(rawStep.getValue("ruleSettings"))
        val candidates = generateRegionSelectorCandidates(
            snapshot = snapshot,
            ruleSettings = ruleSettings,
            pickResult = pickResult,
        )
        check(candidates.isNotEmpty()) { "mixed flow step $id produced no candidates" }
        val selectedIndex = rawStep["selectedCandidateIndex"].asIntOrNull() ?: 0
        val selectedCandidate = candidates.getOrNull(selectedIndex)
            ?: error("mixed flow step $id selectedCandidateIndex out of range")
        FlowStepInput(
            id = id,
            title = rawStep.requiredString("title"),
            note = rawStep["note"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content ?: "",
            delayNote = rawStep["delayNote"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content ?: "",
            preKeys = (rawStep["preKeys"] as? JsonArray)?.map { it.jsonPrimitive.int },
            ruleSettings = ruleSettings,
            scenarioId = rawStep["scenarioId"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content ?: "custom",
            snapshot = snapshot,
            pickResult = pickResult,
            candidates = candidates,
            selectedCandidate = selectedCandidate,
        )
    }
    val flowDraft = createFlowAppRuleDraft(
        FlowDraftInput(
            flowName = mixedFlowObj.requiredString("flowName"),
            flowDesc = mixedFlowObj["flowDesc"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content,
            groupKey = mixedFlowObj["groupKey"].asIntOrNull() ?: 0,
            steps = steps,
        ),
    ) ?: error("mixedFlow fixture produced no draft")
    val flowStrictValid = validateAppRuleDraft(flowDraft, strict = true).valid
    val flowHardErrors = collectFlowDraftHardErrors(steps, flowDraft)

    val libraryResults = buildJsonArray {
        for (itemEl in input.getValue("libraryCases").jsonArray) {
            val item = itemEl.jsonObject
            val id = item.requiredString("id")
            val shouldMigrate = item["migrate"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull == true
            val inspected = inspectLibraryGroup(item.getValue("rawGroup"))
            val migrated = if (shouldMigrate && inspected.group != null) {
                migrateLegacyGroupCoordsToRules(inspected.group)
            } else {
                null
            }
            val afterMigrate = migrated?.let { inspectLibraryGroup(it.raw) }
            add(
                buildJsonObject {
                    put("id", id)
                    put("name", inspected.name)
                    put("hasPosition", inspected.hasPosition)
                    putJsonArray("legacyGroupLevelCoordFields") {
                        inspected.legacyGroupLevelCoordFields.forEach { add(JsonPrimitive(it)) }
                    }
                    putJsonArray("compatibilityWarnings") {
                        inspected.compatibilityWarnings.forEach { add(JsonPrimitive(it)) }
                    }
                    if (migrated != null && afterMigrate != null) {
                        put("migratedGroup", migrated.raw)
                        put(
                            "afterMigrate",
                            buildJsonObject {
                                put("hasPosition", afterMigrate.hasPosition)
                                putJsonArray("legacyGroupLevelCoordFields") {
                                    afterMigrate.legacyGroupLevelCoordFields.forEach { add(JsonPrimitive(it)) }
                                }
                                putJsonArray("compatibilityWarnings") {
                                    afterMigrate.compatibilityWarnings.forEach { add(JsonPrimitive(it)) }
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    val importDedupObj = input.getValue("importDedup").jsonObject
    val importedAt = importDedupObj.getValue("importedAt").jsonPrimitive.long
    var sub = createEmptyTestSubscription()
    for (appEl in importDedupObj.getValue("importedApps").jsonArray) {
        sub = addAppDraftToTestSubscription(sub, parseAppDraftJson(appEl.jsonObject))
    }
    val imported = markImportedAndClearBuffer(sub, importedAt)

    return buildJsonObject {
        put(
            "mixedFlow",
            buildJsonObject {
                put("ruleDraft", flowDraft.toJsonObject())
                put("ruleDraftJson5", stringifyFlowRuleDraft(flowDraft))
                put("strictValid", flowStrictValid)
                putJsonArray("hardErrors") {
                    flowHardErrors.forEach { add(JsonPrimitive(it)) }
                }
                putJsonArray("stepBadges") {
                    for (step in steps) {
                        val badge = formatFlowStepActionBadge(step)
                        add(
                            buildJsonObject {
                                put("stepId", step.id)
                                put("kind", badge.kind.wire)
                                put("label", badge.label)
                                put("isSwipe", badge.isSwipe)
                                put("isPosition", badge.isPosition)
                            },
                        )
                    }
                }
                putJsonArray("transitionHints") {
                    for (hint in collectFlowStepTransitionHints(steps)) {
                        add(
                            buildJsonObject {
                                put("stepId", hint.stepId)
                                put("stepIndex", hint.stepIndex)
                                put("previousStepId", hint.previousStepId)
                                put("previousStepIndex", hint.previousStepIndex)
                                put("previousActionKind", hint.previousActionKind.wire)
                                put(
                                    "currentActionDelay",
                                    hint.currentActionDelay?.let(::JsonPrimitive) ?: JsonNull,
                                )
                                put("recommendedActionDelayMs", hint.recommendedActionDelayMs)
                                put("message", hint.message)
                            },
                        )
                    }
                }
            },
        )
        put("libraryResults", libraryResults)
        put(
            "importDedup",
            buildJsonObject {
                putJsonArray("importedSelectors") {
                    imported.importedSelectors.forEach { add(JsonPrimitive(it)) }
                }
                putJsonArray("queryResults") {
                    for (qEl in importDedupObj.getValue("queries").jsonArray) {
                        val q = qEl.jsonObject
                        val matches = q.getValue("matches").jsonArray.map { it.jsonPrimitive.content }
                        val action = q["action"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
                        val swipeArg = q["swipeArg"]?.takeIf { it !is JsonNull }
                        val position = q["position"]?.takeIf { it !is JsonNull }
                        add(
                            buildJsonObject {
                                put("id", q.requiredString("id"))
                                put(
                                    "imported",
                                    wasSelectorImportedJson(
                                        draft = imported,
                                        matches = matches,
                                        action = action,
                                        swipeArg = swipeArg,
                                        position = position,
                                    ),
                                )
                                put(
                                    "ruleKey",
                                    importedRuleKeyJson(
                                        matches = matches,
                                        action = action,
                                        swipeArg = swipeArg,
                                        position = position,
                                    ),
                                )
                            },
                        )
                    }
                }
                putJsonArray("mergeResults") {
                    for (mEl in importDedupObj.getValue("mergeCases").jsonArray) {
                        val m = mEl.jsonObject
                        add(
                            buildJsonObject {
                                put("id", m.requiredString("id"))
                                put(
                                    "canMerge",
                                    canMergeGroups(
                                        existing = parseGroupDraftJson(m.getValue("existing").jsonObject),
                                        incoming = parseGroupDraftJson(m.getValue("incoming").jsonObject),
                                    ),
                                )
                            },
                        )
                    }
                }
            },
        )
    }
}

private fun projectAiPositionRuleVerification(rule: AiRuleVerification): JsonObject =
    buildJsonObject {
        put("groupIndex", rule.groupIndex)
        put("ruleIndex", rule.ruleIndex)
        putJsonArray("matches") { rule.matches.forEach { add(JsonPrimitive(it)) } }
        if (!rule.anyMatches.isNullOrEmpty()) {
            putJsonArray("anyMatches") { rule.anyMatches.forEach { add(JsonPrimitive(it)) } }
        }
        put("status", rule.status.wire)
        put("hitCount", rule.hitCount)
        putJsonArray("hitNodeIds") { rule.hitNodeIds.sorted().forEach { add(JsonPrimitive(it)) } }
        putJsonArray("extraNodeIds") { rule.extraNodeIds.sorted().forEach { add(JsonPrimitive(it)) } }
        put("hitPickedNode", rule.hitPickedNode)
        putJsonArray("failureCodes") { rule.failureCodes.forEach { add(JsonPrimitive(it.wire)) } }
        putJsonArray("diagnostics") { rule.diagnostics.forEach { add(JsonPrimitive(it)) } }
    }

private fun projectAiPositionCandidateVerification(
    verification: AiCandidateVerification,
): JsonObject = buildJsonObject {
    put("candidateId", verification.candidateId)
    put("title", verification.title)
    put("status", verification.status.wire)
    put("allRulesPass", verification.allRulesPass)
    putJsonArray("rules") {
        verification.rules.forEach { add(projectAiPositionRuleVerification(it)) }
    }
    putJsonArray("matchedNodeIds") {
        verification.matchedNodeIds.sorted().forEach { add(JsonPrimitive(it)) }
    }
    putJsonArray("extraNodeIds") {
        verification.extraNodeIds.sorted().forEach { add(JsonPrimitive(it)) }
    }
    put("hitPickedNode", verification.hitPickedNode)
    putJsonArray("failureCodes") {
        verification.failureCodes.forEach { add(JsonPrimitive(it.wire)) }
    }
    putJsonArray("diagnostics") {
        verification.diagnostics.forEach { add(JsonPrimitive(it)) }
    }
}

private fun runClickPositionAiVerify(input: JsonObject): JsonObject {
    val snapshot = buildSnapshotFromFixture(input)
    val pickedNodeId = input.requiredInt("pickedNodeId")
    val pickedNode = snapshot.nodeById[pickedNodeId]
        ?: error("ai-position-verify: missing pickedNodeId #$pickedNodeId")
    val desiredObj = input.getValue("desiredOffsetPoint").jsonObject
    val defaultDesired = PositionPixelPoint(
        x = desiredObj.requiredDouble("x"),
        y = desiredObj.requiredDouble("y"),
    )
    val defaultOpts = AiCandidateVerificationOptions(
        desiredOffsetPoint = defaultDesired,
        isClickPositionMode = true,
    )
    val candidates = input.getValue("candidates").jsonArray.mapIndexed { index, element ->
        decodeAiRuleCandidateElement(element, index, validateApp = false)
    }
    val verifications = verifyAiCandidates(snapshot, candidates, pickedNode, defaultOpts)
    val candidateById = candidates.associateBy { it.id }

    val cases = buildJsonArray {
        for (caseEl in input.getValue("assessmentCases").jsonArray) {
            val item = caseEl.jsonObject
            val subset = item.getValue("candidateIds").jsonArray.map { idEl ->
                val cid = idEl.jsonPrimitive.content
                candidateById[cid] ?: error("unknown ai-position candidate: $cid")
            }
            val caseDesired = (item["desiredOffsetPoint"] as? JsonObject)?.let { pt ->
                PositionPixelPoint(
                    x = pt.requiredDouble("x"),
                    y = pt.requiredDouble("y"),
                )
            } ?: defaultDesired
            val opts = AiCandidateVerificationOptions(
                desiredOffsetPoint = caseDesired,
                isClickPositionMode = true,
            )
            val reranked = rerankAiCandidates(snapshot, subset, pickedNode, opts)
            val assessment = assessAiAutoRepairNeed(snapshot, reranked, pickedNode, opts)
            add(
                buildJsonObject {
                    put("id", item.requiredString("id"))
                    put(
                        "reranked",
                        buildJsonObject {
                            putJsonArray("rankedCandidateIds") {
                                reranked.rankedCandidates.forEach { add(JsonPrimitive(it.id)) }
                            }
                            put("bestPassed", reranked.bestPassed)
                            put("repairedCount", reranked.repairedCount)
                            putJsonArray("verifications") {
                                reranked.verifications.forEach {
                                    add(projectAiPositionCandidateVerification(it))
                                }
                            }
                        },
                    )
                    put(
                        "assessment",
                        buildJsonObject {
                            put("needsRepair", assessment.needsRepair)
                            putJsonArray("reasons") {
                                assessment.reasons.forEach { add(JsonPrimitive(it)) }
                            }
                        },
                    )
                },
            )
        }
    }

    val overrideRestoreResults = buildJsonArray {
        for (caseEl in input.getValue("overrideRestoreCases").jsonArray) {
            val item = caseEl.jsonObject
            val cid = item.requiredString("candidateId")
            val base = candidateById[cid] ?: error("unknown override candidate: $cid")
            var current = base
            for (posEl in item.getValue("overrides").jsonArray) {
                current = overrideAiCandidatePosition(
                    current,
                    GkdPosition.fromJsonObject(posEl.jsonObject),
                )
            }
            val restored = restoreAiCandidatePosition(current)
            val overriddenRule = current.app.groups[0].rules[0]
            val restoredRule = restored.app.groups[0].rules[0]
            add(
                buildJsonObject {
                    put("id", item.requiredString("id"))
                    put(
                        "overriddenAction",
                        overriddenRule.action?.let(::JsonPrimitive) ?: JsonNull,
                    )
                    put(
                        "overriddenPosition",
                        overriddenRule.position?.toJsonObject() ?: JsonNull,
                    )
                    put(
                        "originalPosition",
                        current.originalPosition?.toJsonObject() ?: JsonNull,
                    )
                    put("overriddenHasSwipeArg", overriddenRule.swipeArg != null)
                    putJsonArray("overriddenMatches") {
                        overriddenRule.matches.forEach { add(JsonPrimitive(it)) }
                    }
                    put(
                        "restoredAction",
                        restoredRule.action?.let(::JsonPrimitive) ?: JsonNull,
                    )
                    put(
                        "restoredPosition",
                        restoredRule.position?.toJsonObject() ?: JsonNull,
                    )
                    putJsonArray("restoredMatches") {
                        restoredRule.matches.forEach { add(JsonPrimitive(it)) }
                    }
                },
            )
        }
    }

    val fewShotObj = input.getValue("fewShotCase").jsonObject
    val anchorNodeId = fewShotObj.requiredInt("anchorNodeId")
    val topK = fewShotObj.requiredInt("topK")
    val anchorNode = snapshot.nodeById[anchorNodeId]
        ?: error("missing fewShot anchor #$anchorNodeId")
    val fewShotPick = pickExistingNode(snapshot, anchorNode)
    val defaultHits = retrieveOnDeviceFewShot(snapshot, fewShotPick, k = topK)
    val positionHits = retrieveOnDeviceFewShot(
        snapshot = snapshot,
        pickResult = fewShotPick,
        k = topK,
        includePosition = true,
    )
    fun projectHit(hit: com.gkdrulebuilder.android.domain.ai.FewShotHit): JsonObject =
        buildJsonObject {
            put("recordId", hit.record.id)
            put("selector", hit.record.selector)
            put("kind", hit.record.selectorShape.kind)
            put("score", testNumberJson(round6(hit.score)))
            if (hit.record.position != null) {
                put("action", hit.record.action ?: "clickCenter")
                put("position", hit.record.position.toJsonObject())
            }
        }

    return buildJsonObject {
        put("pickedNodeId", pickedNodeId)
        putJsonArray("verifications") {
            verifications.forEach { add(projectAiPositionCandidateVerification(it)) }
        }
        put("cases", cases)
        put("overrideRestoreResults", overrideRestoreResults)
        put(
            "fewShot",
            buildJsonObject {
                put("anchorNodeId", anchorNodeId)
                put("topK", topK)
                put(
                    "defaultHasPositionExample",
                    defaultHits.any { it.record.selectorShape.kind == "click_position" },
                )
                putJsonArray("defaultHits") { defaultHits.forEach { add(projectHit(it)) } }
                putJsonArray("positionHits") { positionHits.forEach { add(projectHit(it)) } }
            },
        )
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
        "click-position-flow-and-library" -> runClickPositionFlowAndLibrary(input)
        "click-position-ai-verify" -> runClickPositionAiVerify(input)
        else -> error("unknown click-position operation: $expectedOperation")
    }
    val expectedResult = expected.getValue("result")
    assertEquals("$stem 黄金样例不一致", expectedResult, actualResult)
}

class ClickPositionContractsTest {
    @Test
    fun coversAllSixClickPositionGoldenFixtures() {
        val inputFiles = FIXTURE_DIR.listFiles { file ->
            file.isFile && file.name.endsWith(".input.json")
        }?.sortedBy { it.name }
            ?: error("无法读取夹具目录 ${FIXTURE_DIR.path}")
        assertEquals(
            listOf(
                "adaptive-coordinates",
                "ai-position-verify",
                "flow-and-library-compat",
                "local-offset-candidates",
                "position-guardrails",
                "strict-validation-and-hard-errors",
            ),
            inputFiles.map { it.name.removeSuffix(".input.json") },
        )
    }

    @Test
    fun aiPositionVerifyMatchesGoldenFixture() {
        assertClickPositionFixture("ai-position-verify", "click-position-ai-verify")
    }

    @Test
    fun adaptiveCoordinatesMatchesGoldenFixture() {
        assertClickPositionFixture("adaptive-coordinates", "click-position-adaptive")
    }

    @Test
    fun flowAndLibraryCompatMatchesGoldenFixture() {
        assertClickPositionFixture(
            "flow-and-library-compat",
            "click-position-flow-and-library",
        )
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

    @Test
    fun missingPositionInClickPositionModeFailsVerificationAndTriggersAutoRepair() {
        val snapshot = normalizeSnapshot(
            RawGkdSnapshot(
                id = 9101L,
                appId = "com.demo.offset",
                activityId = "com.demo.offset.MainActivity",
                screenWidth = 1080,
                screenHeight = 2400,
                isLandscape = false,
                nodes = listOf(
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 0,
                        pid = -1,
                        idQf = false,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.widget.FrameLayout",
                            left = 0,
                            top = 0,
                            right = 1080,
                            bottom = 2400,
                            width = 1080,
                            height = 2400,
                            childCount = 1,
                            index = 0,
                            depth = 0,
                            visibleToUser = true,
                        ),
                    ),
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 1,
                        pid = 0,
                        idQf = true,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.view.ViewGroup",
                            id = "com.demo.offset:id/ad_card",
                            vid = "ad_card",
                            left = 100,
                            top = 400,
                            right = 980,
                            bottom = 1600,
                            width = 880,
                            height = 1200,
                            childCount = 0,
                            index = 0,
                            depth = 1,
                            clickable = true,
                            visibleToUser = true,
                        ),
                    ),
                ),
            ),
            "missing-position-regression",
        )
        val anchor = snapshot.nodeById.getValue(1)
        val desiredFar = PositionPixelPoint(940.0, 440.0)
        val desiredNearCenter = PositionPixelPoint(540.0, 1000.0)

        val missingPosCandidate = AiRuleCandidate(
            id = "missing-pos",
            title = "缺 position 候选",
            summary = "",
            risk = "",
            app = AppRuleDraft(
                id = snapshot.appId,
                name = "Demo",
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "弹窗",
                        rules = listOf(
                            RuleDraft(
                                key = 0,
                                matches = listOf("[vid=\"ad_card\"][visibleToUser=true]"),
                                activityIds = StringOrList.Single("com.demo.offset.MainActivity"),
                                action = "clickCenter",
                            ),
                        ),
                    ),
                ),
            ),
        )

        val farOpts = AiCandidateVerificationOptions(
            desiredOffsetPoint = desiredFar,
            isClickPositionMode = true,
        )
        val farVerifications = verifyAiCandidates(snapshot, listOf(missingPosCandidate), anchor, farOpts)
        assertEquals(AiVerificationStatus.FAIL, farVerifications.single().status)
        assertTrue(farVerifications.single().failureCodes.contains(AiVerificationFailureCode.WRONG_POSITION))
        assertTrue(farVerifications.single().diagnostics.any { it.contains("缺少 position") })

        val reranked = rerankAiCandidates(snapshot, listOf(missingPosCandidate), anchor, farOpts)
        val repair = assessAiAutoRepairNeed(snapshot, reranked, anchor, farOpts)
        assertTrue("缺少 position 应触发自动修复", repair.needsRepair)

        val nearOpts = AiCandidateVerificationOptions(
            desiredOffsetPoint = desiredNearCenter,
            isClickPositionMode = true,
        )
        val nearAnalysis = analyzeRuleClickPosition(
            snapshot = snapshot,
            group = missingPosCandidate.app.groups[0],
            rule = missingPosCandidate.app.groups[0].rules[0],
            hitNodes = listOf(anchor),
            options = nearOpts,
        )
        assertTrue(nearAnalysis.isPositionRule)
        assertTrue(nearAnalysis.failureCodes.contains(AiVerificationFailureCode.INVALID_POSITION))

        // back / none / swipe 豁免
        val backRule = missingPosCandidate.app.groups[0].rules[0].copy(action = "back")
        val backAnalysis = analyzeRuleClickPosition(
            snapshot = snapshot,
            group = missingPosCandidate.app.groups[0],
            rule = backRule,
            hitNodes = listOf(anchor),
            options = farOpts,
        )
        assertFalse(backAnalysis.isPositionRule)
        assertTrue(backAnalysis.failureCodes.isEmpty())
    }

    @Test
    fun parseAiCandidatesRejectsInvalidPositionAndSwipeArgNullUnknownAndWrongTypes() {
        val invalidPayloads = listOf(
            // position null key
            """{ candidates: [{ id: "c1", title: "A", app: { id: "com.demo", groups: [{ key: 0, name: "g", rules: [{ key: 0, matches: "[text='X']", action: "clickCenter", position: { left: null, right: "width * 0.2", top: "height * 0.5" } }] }] } }] }""",
            // position unknown key
            """{ candidates: [{ id: "c2", title: "A", app: { id: "com.demo", groups: [{ key: 0, name: "g", rules: [{ key: 0, matches: "[text='X']", action: "clickCenter", position: { unknownKey: 1, left: "width * 0.5", top: "height * 0.5" } }] }] } }] }""",
            // position non-object string
            """{ candidates: [{ id: "c3", title: "A", app: { id: "com.demo", groups: [{ key: 0, name: "g", rules: [{ key: 0, matches: "[text='X']", action: "clickCenter", position: "width * 0.5" }] }] } }] }""",
            // position boolean value
            """{ candidates: [{ id: "c4", title: "A", app: { id: "com.demo", groups: [{ key: 0, name: "g", rules: [{ key: 0, matches: "[text='X']", action: "clickCenter", position: { left: true, top: "height * 0.5" } }] }] } }] }""",
            // explicit position: null
            """{ candidates: [{ id: "c5", title: "A", app: { id: "com.demo", groups: [{ key: 0, name: "g", rules: [{ key: 0, matches: "[text='X']", action: "clickCenter", position: null }] }] } }] }""",
            // swipeArg.end: null
            """{ candidates: [{ id: "c6", title: "A", app: { id: "com.demo", groups: [{ key: 0, name: "g", rules: [{ key: 0, matches: "[text='X']", action: "swipe", swipeArg: { start: { x: "screenWidth * 0.5", y: "screenHeight * 0.8" }, end: null, duration: 280 } }] }] } }] }""",
        )

        for ((idx, raw) in invalidPayloads.withIndex()) {
            var threw = false
            try {
                parseAiCandidates(raw)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("非法载荷 #$idx 应被 parseAiCandidates 严格拦截：$raw", threw)
        }
    }

    @Test
    fun collectAppDraftPositionHardErrorsBlocksExplicitNullPosition() {
        val ruleNullJson = CONTRACT_JSON.parseToJsonElement(
            """{"id":"com.demo","name":"Demo","groups":[{"key":0,"name":"g","rules":[{"key":0,"matches":["[text=\"关闭\"]"],"position":null}]}]}""",
        )
        val ruleErrors = collectAppDraftPositionHardErrors(ruleNullJson)
        assertTrue("显式 rule.position=null 应被硬错误拦截", ruleErrors.any { it.contains("null") })

        val groupNullJson = CONTRACT_JSON.parseToJsonElement(
            """{"id":"com.demo","name":"Demo","groups":[{"key":0,"name":"g","position":null,"rules":[{"key":0,"matches":["[text=\"关闭\"]"]}]}]}""",
        )
        val groupErrors = collectAppDraftPositionHardErrors(groupNullJson)
        assertTrue("显式 group.position=null 应被硬错误拦截", groupErrors.any { it.contains("null") })
    }

    @Test
    fun extraFeatureClearsBareLargeContainerRiskNoteAndRestoresWhenCleared() {
        val snapshot = normalizeSnapshot(
            RawGkdSnapshot(
                id = 9102L,
                appId = "com.demo.bare",
                activityId = "com.demo.bare.HomeActivity",
                screenWidth = 1080,
                screenHeight = 2400,
                isLandscape = false,
                nodes = listOf(
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 0,
                        pid = -1,
                        idQf = false,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.widget.FrameLayout",
                            left = 0,
                            top = 0,
                            right = 1080,
                            bottom = 2400,
                            width = 1080,
                            height = 2400,
                            childCount = 1,
                            index = 0,
                            depth = 0,
                            visibleToUser = true,
                        ),
                    ),
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 1,
                        pid = 0,
                        idQf = false,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.view.ViewGroup",
                            left = 0,
                            top = 0,
                            right = 1080,
                            bottom = 2400,
                            width = 1080,
                            height = 2400,
                            childCount = 1,
                            index = 0,
                            depth = 1,
                            visibleToUser = true,
                        ),
                    ),
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 2,
                        pid = 1,
                        idQf = false,
                        textQf = true,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.widget.TextView",
                            text = "限时福利弹窗",
                            left = 200,
                            top = 800,
                            right = 880,
                            bottom = 900,
                            width = 680,
                            height = 100,
                            childCount = 0,
                            index = 0,
                            depth = 2,
                            visibleToUser = true,
                        ),
                    ),
                ),
            ),
            "bare-container-extra-feature",
        )
        val bareNode = snapshot.nodeById.getValue(1)
        val featureNode = snapshot.nodeById.getValue(2)
        val pick = pickExistingNode(snapshot, bareNode)
        val settings = RuleSettings(
            groupName = "弹窗",
            activityIds = "com.demo.bare.HomeActivity",
            positionDraft = ClickPositionDraftConfig(
                enabled = true,
                anchor = ClickPositionAnchor.NODE,
                position = GkdPosition(
                    right = GkdCoordValue.Text("width * 0.1"),
                    top = GkdCoordValue.Text("width * 0.12"),
                ),
            ),
        )

        val bareCandidates = generateRegionSelectorCandidates(snapshot, settings, pick, emptyList())
        assertTrue(bareCandidates.isNotEmpty())
        assertTrue(
            "裸大容器未加特征时应有裸大容器提示",
            bareCandidates.first().riskNotes.any { it.contains("裸大容器锚点") },
        )

        val withFeature = generateRegionSelectorCandidates(snapshot, settings, pick, listOf(featureNode))
        assertTrue(withFeature.isNotEmpty())
        assertFalse(
            "补充语义特征后不应残留裸大容器提示",
            withFeature.first().riskNotes.any { it.contains("裸大容器锚点") },
        )
        assertFalse(
            withFeature.first().actionPlan.riskNotes.any { it.contains("裸大容器锚点") },
        )

        val clearedAgain = generateRegionSelectorCandidates(snapshot, settings, pick, emptyList())
        assertTrue(
            "清空特征后应重新出现裸大容器提示",
            clearedAgain.first().riskNotes.any { it.contains("裸大容器锚点") },
        )
    }

    @Test
    fun createFlowAppRuleDraftPrefersFreshPositionDraftOverStaleCandidatePosition() {
        val snapshot = normalizeSnapshot(
            RawGkdSnapshot(
                id = 9103L,
                appId = "com.demo.flowpos",
                activityId = "com.demo.flowpos.MainActivity",
                screenWidth = 1080,
                screenHeight = 2400,
                isLandscape = false,
                nodes = listOf(
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 0,
                        pid = -1,
                        idQf = false,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.widget.FrameLayout",
                            left = 0,
                            top = 0,
                            right = 1080,
                            bottom = 2400,
                            width = 1080,
                            height = 2400,
                            childCount = 1,
                            index = 0,
                            depth = 0,
                            visibleToUser = true,
                        ),
                    ),
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 1,
                        pid = 0,
                        idQf = true,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.view.ViewGroup",
                            vid = "card_box",
                            left = 100,
                            top = 600,
                            right = 980,
                            bottom = 1600,
                            width = 880,
                            height = 1000,
                            childCount = 0,
                            index = 0,
                            depth = 1,
                            visibleToUser = true,
                        ),
                    ),
                ),
            ),
            "flow-fresh-position",
        )
        val pick = pickExistingNode(snapshot, snapshot.nodeById.getValue(1))
        val oldPos = GkdPosition(
            left = GkdCoordValue.Text("width * 0.2"),
            top = GkdCoordValue.Text("height * 0.2"),
        )
        val freshPos = GkdPosition(
            right = GkdCoordValue.Text("width * 0.1"),
            top = GkdCoordValue.Text("height * 0.15"),
        )
        val oldSettings = RuleSettings(
            groupName = "流程",
            positionDraft = ClickPositionDraftConfig(
                enabled = true,
                anchor = ClickPositionAnchor.NODE,
                position = oldPos,
            ),
        )
        val staleCandidate = generateRegionSelectorCandidates(snapshot, oldSettings, pick).first()
        assertEquals(oldPos, staleCandidate.rule.position)

        val freshSettings = oldSettings.copy(
            positionDraft = ClickPositionDraftConfig(
                enabled = true,
                anchor = ClickPositionAnchor.NODE,
                position = freshPos,
            ),
        )
        val flowDraft = createFlowAppRuleDraft(
            FlowDraftInput(
                flowName = "新鲜坐标流程",
                steps = listOf(
                    FlowStepInput(
                        id = "s1",
                        title = "偏移点击",
                        ruleSettings = freshSettings,
                        snapshot = snapshot,
                        pickResult = pick,
                        candidates = listOf(staleCandidate),
                        selectedCandidate = staleCandidate,
                    ),
                ),
            ),
        )
        assertEquals(freshPos, flowDraft!!.groups[0].rules[0].position)
    }

    @Test
    fun formatPositionSummaryUsesRealAnchorNodeDimensionsWhenSnapshotIsNull() {
        val snapshot = normalizeSnapshot(
            RawGkdSnapshot(
                id = 9104L,
                appId = "com.demo.summary",
                screenWidth = 1080,
                screenHeight = 2400,
                isLandscape = false,
                nodes = listOf(
                    com.gkdrulebuilder.android.domain.core.SnapshotNode(
                        id = 0,
                        pid = -1,
                        idQf = false,
                        textQf = false,
                        attr = com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr(
                            name = "android.view.ViewGroup",
                            left = 100,
                            top = 200,
                            right = 500,
                            bottom = 400,
                            width = 400,
                            height = 200,
                            childCount = 0,
                            index = 0,
                            depth = 0,
                            visibleToUser = true,
                        ),
                    ),
                ),
            ),
            "summary-null-snapshot",
        )
        val realAnchor = snapshot.nodeById.getValue(0)
        val pos = GkdPosition(
            left = GkdCoordValue.Number(40.0),
            top = GkdCoordValue.Number(20.0),
        )
        assertEquals(
            "按节点 · 左 10%, 上 10%",
            formatPositionSummary(pos, snapshot = null, anchorNode = realAnchor),
        )
    }
}
