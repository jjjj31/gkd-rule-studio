package com.gkdrulebuilder.android.domain.rules

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.matchGkdSelectorString
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File

private val FIXTURE_JSON = Json {
    ignoreUnknownKeys = true
}

private const val FIXTURE_DIRECTORY = "04-click-candidates"

private val FORBIDDEN_EXPORTED_DRAFT_KEYS = setOf(
    "schemaVersion",
    "contractVersion",
    "strategyName",
    "plan",
    "actionPlan",
    "validation",
    "risk",
    "riskNotes",
    "debugAdvice",
    "debugReasons",
    "baseScore",
    "rankPenalty",
    "pickedNodeId",
    "snapshotId",
    "clickNodes",
    "supportNodes",
    "candidateCount",
    "topCandidates",
)

data class ClickCandidateFixture(
    val stem: String,
    val inputFile: File,
    val expectedFile: File,
) {
    override fun toString(): String = "$FIXTURE_DIRECTORY/$stem"
}

private fun findRepoRoot(): File {
    var current = File(".").absoluteFile.normalize()
    while (true) {
        if (File(current, "contracts/fixtures").isDirectory) {
            return current
        }
        current = current.parentFile
            ?: error(
                "Unable to locate repository root containing contracts/fixtures from ${File(".").absolutePath}",
            )
    }
}

private fun listClickCandidateFixtures(): List<ClickCandidateFixture> {
    val dir = File(File(findRepoRoot(), "contracts/fixtures"), FIXTURE_DIRECTORY)
    check(dir.isDirectory) { "Missing contract fixture directory: $dir" }
    val files = dir.listFiles()
        ?.filter { it.isFile }
        ?.sortedBy { it.name }
        .orEmpty()
    val inputFiles = files.filter { it.name.endsWith(".input.json") }
    val expectedFiles = files.filter { it.name.endsWith(".expected.json") }
    val inputStems = inputFiles.map { it.name.removeSuffix(".input.json") }.toSet()
    val expectedStems = expectedFiles.map { it.name.removeSuffix(".expected.json") }.toSet()
    check(inputStems == expectedStems) {
        "Unpaired fixture files in $FIXTURE_DIRECTORY: input=$inputStems expected=$expectedStems"
    }
    return inputFiles.map { inputFile ->
        val stem = inputFile.name.removeSuffix(".input.json")
        ClickCandidateFixture(
            stem = stem,
            inputFile = inputFile,
            expectedFile = File(dir, "$stem.expected.json"),
        )
    }
}

private fun readJsonObject(file: File): JsonObject =
    FIXTURE_JSON.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject

private fun parseRuleSettings(element: JsonElement): RuleSettings {
    val obj = element.jsonObject
    fun optionalString(key: String): String? =
        obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    fun optionalInt(key: String): Int? =
        obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.intOrNull

    fun optionalBool(key: String): Boolean? =
        obj[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.booleanOrNull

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
    )
}

private fun sortedIntArray(ids: Iterable<Int>): JsonArray =
    buildJsonArray {
        ids.map { it }.sorted().forEach { add(JsonPrimitive(it)) }
    }

private fun runClickCandidatesFixture(input: JsonObject): JsonObject {
    val snapshot = FIXTURE_JSON.decodeFromJsonElement<RawGkdSnapshot>(
        input.getValue("snapshot"),
    ).let { normalizeSnapshot(it, "contracts-fixture") }
    val ruleSettings = parseRuleSettings(input.getValue("ruleSettings"))
    val point = FIXTURE_JSON.decodeFromJsonElement<NodePoint>(input.getValue("point"))
    val pick = pickNodeAtPoint(snapshot, point)
    checkNotNull(pick) { "Fixture point did not hit any node" }
    val candidates = generateRegionSelectorCandidates(
        snapshot = snapshot,
        ruleSettings = ruleSettings,
        pickResult = pick,
    )
    check(candidates.isNotEmpty()) { "Fixture produced no candidates" }
    val topCount = input["topCandidateCount"]?.jsonPrimitive?.intOrNull ?: 6
    val topCandidates = buildJsonArray {
        candidates.take(topCount).forEachIndexed { index, candidate ->
            add(
                buildJsonObject {
                    put("rank", index + 1)
                    put("strategyName", candidate.strategyName.wire)
                    put(
                        "matches",
                        buildJsonArray {
                            candidate.rule.matches.forEach { add(JsonPrimitive(it)) }
                        },
                    )
                    put("riskLevel", candidate.risk.level.wire)
                    put("finalScore", candidate.risk.finalScore)
                    put("rankPenalty", candidate.rankPenalty)
                    put(
                        "validationStatus",
                        (candidate.validation.status ?: SelectorValidationStatus.SATISFIED).wire,
                    )
                    put("hitCount", candidate.validation.hitCount)
                    put(
                        "clickNodeIds",
                        sortedIntArray(candidate.validation.clickNodes.map { it.id }),
                    )
                    put(
                        "supportNodeIds",
                        sortedIntArray(candidate.validation.supportNodes.map { it.id }),
                    )
                },
            )
        }
    }
    val ruleDraft = createAppRuleDraft(snapshot, candidates[0], candidates)
    return buildJsonObject {
        put("pickedNodeId", pick.pickedNode.id)
        put(
            "clickableAncestorId",
            pick.clickableAncestor?.let { JsonPrimitive(it.id) } ?: JsonNull,
        )
        put("candidateCount", candidates.size)
        put("topCandidates", topCandidates)
        put("ruleDraft", ruleDraft.toJsonObject())
    }
}

private fun collectNullPaths(value: JsonElement, path: String, out: MutableList<String>) {
    when (value) {
        is JsonObject -> value.forEach { (key, item) ->
            val nextPath = "$path.$key"
            if (item is JsonNull) {
                out.add(nextPath)
            } else {
                collectNullPaths(item, nextPath, out)
            }
        }

        is JsonArray -> value.forEachIndexed { index, item ->
            collectNullPaths(item, "$path[$index]", out)
        }

        else -> Unit
    }
}

private fun collectForbiddenKeys(value: JsonElement, path: String, out: MutableList<String>) {
    when (value) {
        is JsonObject -> value.forEach { (key, item) ->
            val nextPath = "$path.$key"
            if (key in FORBIDDEN_EXPORTED_DRAFT_KEYS) {
                out.add(nextPath)
            }
            collectForbiddenKeys(item, nextPath, out)
        }

        is JsonArray -> value.forEachIndexed { index, item ->
            collectForbiddenKeys(item, "$path[$index]", out)
        }

        else -> Unit
    }
}

@RunWith(Parameterized::class)
class ClickCandidatesContractsTest(
    private val fixture: ClickCandidateFixture,
) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun fixtures(): List<Array<Any>> =
            listClickCandidateFixtures().map { arrayOf<Any>(it) }
    }

    @Test
    fun matchesGoldenClickCandidatesExactly() {
        val input = readJsonObject(fixture.inputFile)
        val expectedEnvelope = readJsonObject(fixture.expectedFile)
        assertEquals("input.schemaVersion", 1, input.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals(
            "expected.schemaVersion",
            1,
            expectedEnvelope.getValue("schemaVersion").jsonPrimitive.int,
        )
        assertEquals(
            "operation",
            "click-candidates",
            input.getValue("operation").jsonPrimitive.content,
        )

        val actual = runClickCandidatesFixture(input)
        val expected = expectedEnvelope.getValue("result").jsonObject

        assertEquals(fixture.toString(), expected, actual)

        assertEquals(
            "${fixture.stem} pickedNodeId",
            expected.getValue("pickedNodeId"),
            actual.getValue("pickedNodeId"),
        )
        assertEquals(
            "${fixture.stem} clickableAncestorId",
            expected.getValue("clickableAncestorId"),
            actual.getValue("clickableAncestorId"),
        )
        assertEquals(
            "${fixture.stem} candidateCount",
            expected.getValue("candidateCount"),
            actual.getValue("candidateCount"),
        )

        val expectedTop = expected.getValue("topCandidates").jsonArray
        val actualTop = actual.getValue("topCandidates").jsonArray
        assertEquals("${fixture.stem} topCandidates size", expectedTop.size, actualTop.size)
        for (index in expectedTop.indices) {
            val expectedItem = expectedTop[index].jsonObject
            val actualItem = actualTop[index].jsonObject
            for (key in listOf(
                "rank",
                "strategyName",
                "matches",
                "riskLevel",
                "finalScore",
                "rankPenalty",
                "validationStatus",
                "hitCount",
                "clickNodeIds",
                "supportNodeIds",
            )) {
                assertEquals(
                    "${fixture.stem} topCandidates[$index].$key",
                    expectedItem[key],
                    actualItem[key],
                )
            }
        }

        val expectedDraft = expected.getValue("ruleDraft")
        val actualDraft = actual.getValue("ruleDraft")
        assertEquals("${fixture.stem} ruleDraft", expectedDraft, actualDraft)

        val nullPaths = mutableListOf<String>()
        collectNullPaths(actualDraft, "ruleDraft", nullPaths)
        assertEquals("${fixture.stem} ruleDraft null keys", emptyList<String>(), nullPaths)

        val forbiddenKeys = mutableListOf<String>()
        collectForbiddenKeys(actualDraft, "ruleDraft", forbiddenKeys)
        assertEquals(
            "${fixture.stem} ruleDraft private fields",
            emptyList<String>(),
            forbiddenKeys,
        )

        val draft = createAppRuleDraftFromResult(
            input = input,
            actual = actual,
        )
        val validation = validateAppRuleDraft(draft, strict = true, validateSelectors = true)
        assertTrue(
            "${fixture.stem} strict validation failed: ${formatGkdRuleValidationIssues(validation)}",
            validation.valid,
        )

        val entity = FIXTURE_JSON.parseToJsonElement(
            stringifyRuleDraft(draft),
        )
        assertNotNull(entity)
        val serializedNullPaths = mutableListOf<String>()
        collectNullPaths(entity, "stringified", serializedNullPaths)
        assertEquals(
            "${fixture.stem} stringified null keys",
            emptyList<String>(),
            serializedNullPaths,
        )
        val serializedForbidden = mutableListOf<String>()
        collectForbiddenKeys(entity, "stringified", serializedForbidden)
        assertEquals(
            "${fixture.stem} stringified private fields",
            emptyList<String>(),
            serializedForbidden,
        )
        val serializedValidation = validateAppRuleDraftJson(
            entity,
            strict = true,
            validateSelectors = true,
        )
        assertTrue(
            "${fixture.stem} stringified validation failed: ${formatGkdRuleValidationIssues(serializedValidation)}",
            serializedValidation.valid,
        )
    }
}

private fun createAppRuleDraftFromResult(
    input: JsonObject,
    actual: JsonObject,
): AppRuleDraft {
    val snapshot = FIXTURE_JSON.decodeFromJsonElement<RawGkdSnapshot>(
        input.getValue("snapshot"),
    ).let { normalizeSnapshot(it, "contracts-fixture") }
    val ruleSettings = parseRuleSettings(input.getValue("ruleSettings"))
    val point = FIXTURE_JSON.decodeFromJsonElement<NodePoint>(input.getValue("point"))
    val pick = checkNotNull(pickNodeAtPoint(snapshot, point))
    val candidates = generateRegionSelectorCandidates(snapshot, ruleSettings, pick)
    check(candidates.isNotEmpty()) { "Fixture produced no candidates" }
    val draft = createAppRuleDraft(snapshot, candidates[0], candidates)
    assertEquals(actual.getValue("ruleDraft"), draft.toJsonObject())
    return draft
}

class ClickCandidatesContractsCoverageTest {
    @Test
    fun fixtureDirectoryContainsBothGoldenPairs() {
        val fixtures = listClickCandidateFixtures()
        val stems = fixtures.map { it.stem }
        assertTrue(stems.contains("modal-close-vid"))
        assertTrue(stems.contains("splash-skip-countdown"))
        assertTrue(fixtures.all { it.expectedFile.isFile })
    }

    @Test
    fun ruleDraftSerializationRoundTripsWithoutNullsOrPrivateFields() {
        val fixtures = listClickCandidateFixtures()
        for (fixture in fixtures) {
            val input = readJsonObject(fixture.inputFile)
            val snapshot = FIXTURE_JSON.decodeFromJsonElement<RawGkdSnapshot>(
                input.getValue("snapshot"),
            ).let { normalizeSnapshot(it, "contracts-fixture") }
            val ruleSettings = parseRuleSettings(input.getValue("ruleSettings"))
            val point = FIXTURE_JSON.decodeFromJsonElement<NodePoint>(
                input.getValue("point"),
            )
            val pick = checkNotNull(pickNodeAtPoint(snapshot, point))
            val candidates = generateRegionSelectorCandidates(snapshot, ruleSettings, pick)
            val draft = createAppRuleDraft(snapshot, ruleSettings, candidates.first())
            val json5 = stringifyRuleDraft(draft)
            assertTrue("${fixture.stem} stringifyRuleDraft must not be blank", json5.isNotBlank())
            val parsed = FIXTURE_JSON.parseToJsonElement(json5)
            val nullPaths = mutableListOf<String>()
            collectNullPaths(parsed, "ruleDraft", nullPaths)
            assertEquals("${fixture.stem} null keys", emptyList<String>(), nullPaths)
            val forbidden = mutableListOf<String>()
            collectForbiddenKeys(parsed, "ruleDraft", forbidden)
            assertEquals("${fixture.stem} private fields", emptyList<String>(), forbidden)
            val validation = validateAppRuleDraftJson(parsed, strict = true)
            assertTrue(
                "${fixture.stem} serialized invalid: ${formatGkdRuleValidationIssues(validation)}",
                validation.valid,
            )
        }
    }
}
