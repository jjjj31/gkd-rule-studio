package com.gkdrulebuilder.android.domain.ai

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.round6
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.math.floor

private val FIXTURE_JSON = Json {
    ignoreUnknownKeys = true
}

private const val FIXTURE_DIRECTORY = "07-ai-parse-and-verify"

private val EXPECTED_FIXTURE_STEMS = listOf(
    "ai-parse-and-repair",
    "ai-verify-and-rerank",
    "ai-thinking-and-fewshot",
)

private val EXPECTED_FIXTURE_OPERATIONS = setOf(
    "ai-parse-and-repair",
    "ai-verify-and-rerank",
    "ai-thinking-and-fewshot",
)

private fun findRepoRoot(): File {
    var current = File(".").absoluteFile.normalize()
    while (true) {
        if (File(current, "contracts/fixtures").isDirectory) {
            return current
        }
        current = current.parentFile
            ?: error(
                "无法从 ${File(".").absolutePath} 向上定位仓库根目录 contracts/fixtures",
            )
    }
}

private fun fixtureDir(): File {
    val dir = File(findRepoRoot(), "contracts/fixtures/$FIXTURE_DIRECTORY")
    check(dir.isDirectory) { "缺少夹具目录 ${dir.path}" }
    return dir
}

private fun readJsonObject(file: File): JsonObject =
    FIXTURE_JSON.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject

private fun JsonObject.requiredString(key: String): String =
    getValue(key).jsonPrimitive.content

private fun JsonObject.requiredInt(key: String): Int =
    getValue(key).jsonPrimitive.int

private fun List<String>.toJsonStringArray(): JsonArray =
    buildJsonArray { forEach { add(JsonPrimitive(it)) } }

private fun List<Int>.toJsonIntArray(): JsonArray =
    buildJsonArray { forEach { add(JsonPrimitive(it)) } }

private fun jsonNumber(value: Double): JsonElement {
    if (!value.isFinite()) return JsonPrimitive(value)
    val normalized = if (value == 0.0) 0.0 else value
    return if (
        normalized == floor(normalized) &&
        normalized >= Long.MIN_VALUE.toDouble() &&
        normalized <= Long.MAX_VALUE.toDouble()
    ) {
        JsonPrimitive(normalized.toLong())
    } else {
        JsonPrimitive(normalized)
    }
}

private fun firstJsonDifference(
    expected: JsonElement,
    actual: JsonElement,
    path: String,
): String? {
    if (expected is JsonObject && actual is JsonObject) {
        val missing = expected.keys - actual.keys
        if (missing.isNotEmpty()) {
            return "$path 缺少字段 ${missing.sorted()}"
        }
        val extra = actual.keys - expected.keys
        if (extra.isNotEmpty()) {
            return "$path 多出字段 ${extra.sorted()}"
        }
        for (key in expected.keys) {
            val diff = firstJsonDifference(
                expected.getValue(key),
                actual.getValue(key),
                "$path.$key",
            )
            if (diff != null) return diff
        }
        return null
    }
    if (expected is JsonArray && actual is JsonArray) {
        if (expected.size != actual.size) {
            return "$path 长度不一致：expected=${expected.size}, actual=${actual.size}"
        }
        for (index in expected.indices) {
            val diff = firstJsonDifference(
                expected[index],
                actual[index],
                "$path[$index]",
            )
            if (diff != null) return diff
        }
        return null
    }
    if (expected is JsonPrimitive && actual is JsonPrimitive) {
        if (expected is JsonNull && actual is JsonNull) return null
        if (expected.isString != actual.isString) {
            return "$path 类型不一致：expected=${expected}, actual=${actual}"
        }
        if (expected.content != actual.content) {
            return "$path 值不一致：expected=${expected.content}, actual=${actual.content}"
        }
        return null
    }
    if (expected is JsonNull && actual is JsonNull) return null
    return "$path 节点类型不一致：expected=$expected, actual=$actual"
}

private fun assertJsonEquals(expected: JsonElement, actual: JsonElement, label: String) {
    val diff = firstJsonDifference(expected, actual, "$")
    if (diff != null) {
        fail("$label 存在差异：$diff")
    }
    assertEquals(label, expected, actual)
}

private fun decodeSnapshot(element: JsonElement, fixtureId: String) =
    normalizeSnapshot(
        FIXTURE_JSON.decodeFromJsonElement<RawGkdSnapshot>(element),
        "contracts-fixture-$fixtureId",
    )

private fun projectAiCandidate(candidate: AiRuleCandidate): JsonObject = buildJsonObject {
    put("id", candidate.id)
    put("title", candidate.title)
    put("summary", candidate.summary)
    put("risk", candidate.risk)
    put("app", candidate.app.toJsonObject())
}

private fun runAiParseAndRepair(input: JsonObject): JsonObject {
    val cases = input.getValue("cases").jsonArray
    val results = buildJsonArray {
        for (element in cases) {
            val item = element.jsonObject
            val source = item.requiredString("source")
            val candidates = parseAiCandidates(source)
            add(
                buildJsonObject {
                    put("id", item.requiredString("id"))
                    put("repairedSource", tryRepairJson5(source))
                    put("candidateCount", candidates.size)
                    put(
                        "candidates",
                        JsonArray(candidates.map(::projectAiCandidate)),
                    )
                },
            )
        }
    }
    return buildJsonObject {
        put("results", results)
    }
}

private fun projectAiRuleVerification(rule: AiRuleVerification): JsonObject = buildJsonObject {
    put("groupIndex", rule.groupIndex)
    put("ruleIndex", rule.ruleIndex)
    put("matches", rule.matches.toJsonStringArray())
    if (!rule.anyMatches.isNullOrEmpty()) {
        put("anyMatches", rule.anyMatches.toJsonStringArray())
    }
    put("status", rule.status.wire)
    put("hitCount", rule.hitCount)
    put("hitNodeIds", rule.hitNodeIds.sorted().toJsonIntArray())
    put("extraNodeIds", rule.extraNodeIds.sorted().toJsonIntArray())
    put("hitPickedNode", rule.hitPickedNode)
    put(
        "failureCodes",
        rule.failureCodes.map { it.wire }.toJsonStringArray(),
    )
    put("diagnostics", rule.diagnostics.toJsonStringArray())
}

private fun projectAiCandidateVerification(
    verification: AiCandidateVerification,
): JsonObject = buildJsonObject {
    put("candidateId", verification.candidateId)
    put("title", verification.title)
    put("status", verification.status.wire)
    put("allRulesPass", verification.allRulesPass)
    put(
        "rules",
        JsonArray(verification.rules.map(::projectAiRuleVerification)),
    )
    put("matchedNodeIds", verification.matchedNodeIds.sorted().toJsonIntArray())
    put("extraNodeIds", verification.extraNodeIds.sorted().toJsonIntArray())
    put("hitPickedNode", verification.hitPickedNode)
    put(
        "failureCodes",
        verification.failureCodes.map { it.wire }.toJsonStringArray(),
    )
    put("diagnostics", verification.diagnostics.toJsonStringArray())
}

private fun projectAiRepair(
    candidate: AiRuleCandidate,
    result: AiRepairResult,
): JsonObject = buildJsonObject {
    put("candidateId", candidate.id)
    put("repaired", result.repaired)
    put("changes", result.changes.toJsonStringArray())
    put("candidate", projectAiCandidate(result.candidate))
}

private fun runAiVerifyAndRerank(input: JsonObject, fixtureId: String): JsonObject {
    val snapshot = decodeSnapshot(input.getValue("snapshot"), fixtureId)
    val point = input.getValue("point").jsonObject
    val pick = pickNodeAtPoint(
        snapshot = snapshot,
        point = NodePoint(
            x = point.requiredInt("x"),
            y = point.requiredInt("y"),
        ),
    ) ?: error("fixture point did not hit any node")
    val pickedNode = pick.pickedNode
    val candidates = input.getValue("candidates").jsonArray.mapIndexed { index, element ->
        decodeAiRuleCandidateElement(element, index, validateApp = false)
    }
    val verifications = verifyAiCandidates(snapshot, candidates, pickedNode)
    val repairs = candidates.map { candidate ->
        val result = repairAiCandidate(candidate, snapshot, pickedNode)
        projectAiRepair(candidate, result)
    }
    val candidateById = candidates.associateBy { it.id }
    val assessmentCases = (input["assessmentCases"] as? JsonArray).orEmpty()
    val cases = assessmentCases.map { element ->
        val item = element.jsonObject
        val subset = item.getValue("candidateIds").jsonArray.map { idElement ->
            val candidateId = idElement.jsonPrimitive.content
            candidateById[candidateId]
                ?: error("unknown assessment candidate: $candidateId")
        }
        val reranked = rerankAiCandidates(snapshot, subset, pickedNode)
        val assessment = assessAiAutoRepairNeed(snapshot, reranked, pickedNode)
        buildJsonObject {
            put("id", item.requiredString("id"))
            put(
                "reranked",
                buildJsonObject {
                    put(
                        "rankedCandidateIds",
                        reranked.rankedCandidates.map { it.id }.toJsonStringArray(),
                    )
                    put("bestPassed", reranked.bestPassed)
                    put("repairedCount", reranked.repairedCount)
                    put(
                        "verifications",
                        JsonArray(
                            reranked.verifications.map(::projectAiCandidateVerification),
                        ),
                    )
                },
            )
            put(
                "assessment",
                buildJsonObject {
                    put("needsRepair", assessment.needsRepair)
                    put("reasons", assessment.reasons.toJsonStringArray())
                },
            )
        }
    }
    return buildJsonObject {
        put("pickedNodeId", pickedNode.id)
        put(
            "verifications",
            JsonArray(verifications.map(::projectAiCandidateVerification)),
        )
        put("repairs", JsonArray(repairs))
        put("cases", JsonArray(cases))
    }
}

private fun resolveFixtureThinkingLevel(label: String): AiThinkingLevel = when (label) {
    "default", "none" -> AiThinkingLevel.NONE
    "off" -> AiThinkingLevel.OFF
    "low" -> AiThinkingLevel.LOW
    "medium" -> AiThinkingLevel.MEDIUM
    "high" -> AiThinkingLevel.HIGH
    else -> error("unknown thinking level: $label")
}

private fun resolveFixtureMaxTokensField(value: String): AiMaxTokensField = when (value) {
    "auto" -> AiMaxTokensField.AUTO
    "max_tokens" -> AiMaxTokensField.MAX_TOKENS
    "max_completion_tokens" -> AiMaxTokensField.MAX_COMPLETION_TOKENS
    else -> error("unknown maxTokensField: $value")
}

private fun runAiThinkingAndFewShot(input: JsonObject, fixtureId: String): JsonObject {
    val thinkingModels = input.getValue("thinkingModels").jsonArray
    val thinkingLevels = input.getValue("thinkingLevels").jsonArray.map {
        it.jsonPrimitive.content
    }
    val maxTokensFieldCases = input.getValue("maxTokensFieldCases").jsonArray

    val snapshot = decodeSnapshot(input.getValue("snapshot"), fixtureId)
    val point = input.getValue("point").jsonObject
    val pickResult = pickNodeAtPoint(
        snapshot = snapshot,
        point = NodePoint(
            x = point.requiredInt("x"),
            y = point.requiredInt("y"),
        ),
    ) ?: error("fixture point did not hit any node")
    val topK = input["fewShotTopK"]?.jsonPrimitive?.int ?: 3
    val hits = retrieveOnDeviceFewShot(snapshot, pickResult, topK)
    val query = buildQueryFromSnapshot(
        snapshot,
        pickResult.pickedNode,
        pickResult.ancestors,
        pickResult.siblings,
    )

    return buildJsonObject {
        put(
            "thinkingModels",
            JsonArray(
                thinkingModels.map { element ->
                    val item = element.jsonObject
                    val id = item.requiredString("id")
                    val model = item.requiredString("model")
                    buildJsonObject {
                        put("id", id)
                        put("model", model)
                        put("family", detectAiThinkingFamily(model).wire)
                        put(
                            "levels",
                            JsonArray(
                                thinkingLevels.map { levelLabel ->
                                    buildJsonObject {
                                        put("level", levelLabel)
                                        put(
                                            "thinkingParams",
                                            buildAiThinkingParams(
                                                model,
                                                resolveFixtureThinkingLevel(levelLabel),
                                            ),
                                        )
                                    }
                                },
                            ),
                        )
                    }
                },
            ),
        )
        put(
            "maxTokensFields",
            JsonArray(
                maxTokensFieldCases.map { element ->
                    val item = element.jsonObject
                    val configured = resolveFixtureMaxTokensField(
                        item.requiredString("maxTokensField"),
                    )
                    val config = normalizeAiConfig(
                        AiModelConfig(
                            model = item.requiredString("model"),
                            maxTokensField = configured,
                        ),
                    )
                    buildJsonObject {
                        put("id", item.requiredString("id"))
                        put("model", item.requiredString("model"))
                        put("configured", configured.wire)
                        put("resolved", resolveAiMaxTokensField(config).wire)
                    }
                },
            ),
        )
        put(
            "fewShot",
            buildJsonObject {
                put("pickedNodeId", pickResult.pickedNode.id)
                put("topK", topK)
                put(
                    "query",
                    buildJsonObject {
                        put("targetPath", query.context.targetPath)
                        put("features", query.features.toJsonStringArray())
                        put(
                            "anchorIds",
                            query.context.anchors.map { it.id }.sorted().toJsonIntArray(),
                        )
                    },
                )
                put(
                    "hits",
                    JsonArray(
                        hits.map { hit ->
                            buildJsonObject {
                                put("recordId", hit.record.id)
                                put("selector", hit.record.selector)
                                put("kind", hit.record.selectorShape.kind)
                                put("score", jsonNumber(round6(hit.score)))
                            }
                        },
                    ),
                )
            },
        )
    }
}

private fun assertFixturePair(
    stem: String,
    expectedOperation: String,
    run: (JsonObject, String) -> JsonObject,
) {
    val dir = fixtureDir()
    val inputFile = File(dir, "$stem.input.json")
    val expectedFile = File(dir, "$stem.expected.json")
    check(inputFile.isFile) { "缺少黄金输入夹具 ${inputFile.path}" }
    check(expectedFile.isFile) { "缺少黄金期望夹具 ${expectedFile.path}" }

    val input = readJsonObject(inputFile)
    val expected = readJsonObject(expectedFile)
    assertEquals("$stem input schemaVersion", 1, input.requiredInt("schemaVersion"))
    assertEquals("$stem expected schemaVersion", 1, expected.requiredInt("schemaVersion"))
    assertEquals(
        "$stem operation",
        expectedOperation,
        input.requiredString("operation"),
    )

    val actual = run(input, stem)
    assertJsonEquals(
        expected.getValue("result"),
        actual,
        "$FIXTURE_DIRECTORY/$stem",
    )
}

class AiContractsTest {
    @Test
    fun fixtureDirectoryHasAllExpectedPairs() {
        val dir = fixtureDir()
        val stems = dir.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(".input.json") }
            .map { it.name.removeSuffix(".input.json") }
            .sorted()
        assertEquals(EXPECTED_FIXTURE_STEMS.sorted(), stems)
        for (stem in stems) {
            assertNotNull("缺少 $stem.expected.json", File(dir, "$stem.expected.json").takeIf { it.isFile })
        }
    }

    @Test
    fun aiParseAndRepair() {
        assertFixturePair("ai-parse-and-repair", "ai-parse-and-repair") { input, _ ->
            runAiParseAndRepair(input)
        }
    }

    @Test
    fun aiVerifyAndRerank() {
        assertFixturePair("ai-verify-and-rerank", "ai-verify-and-rerank") { input, fixtureId ->
            runAiVerifyAndRerank(input, fixtureId)
        }
    }

    @Test
    fun aiThinkingAndFewShot() {
        assertFixturePair("ai-thinking-and-fewshot", "ai-thinking-and-fewshot") { input, fixtureId ->
            runAiThinkingAndFewShot(input, fixtureId)
        }
    }

    @Test
    fun fixtureOperationsAreCovered() {
        assertEquals(EXPECTED_FIXTURE_STEMS.toSet(), EXPECTED_FIXTURE_OPERATIONS)
    }
}
