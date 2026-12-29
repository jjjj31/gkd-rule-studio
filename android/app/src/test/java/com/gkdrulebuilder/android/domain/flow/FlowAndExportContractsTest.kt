package com.gkdrulebuilder.android.domain.flow

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.StringOrList
import com.gkdrulebuilder.android.domain.rules.generateRegionSelectorCandidates
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.rules.validateAppRuleDraft
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

private val FIXTURE_JSON = Json {
    ignoreUnknownKeys = true
}

private const val FIXTURE_DIRECTORY = "06-flow-and-export"

private val EXPECTED_FIXTURE_STEMS = listOf(
    "custom-scenario-parse",
    "multi-step-flow",
    "snapshot-markdown-export",
)

private val EXPECTED_FIXTURE_OPERATIONS = setOf(
    "flow-assembly",
    "snapshot-markdown-export",
    "custom-scenario-parse",
)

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

private fun JsonObject.optionalString(key: String): String? =
    this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

private fun JsonObject.optionalInt(key: String): Int? =
    this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.int

private fun JsonObject.optionalBool(key: String): Boolean? =
    this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.boolean

private fun parseRuleSettings(element: JsonElement): RuleSettings {
    val obj = element.jsonObject
    return RuleSettings(
        groupName = obj.optionalString("groupName") ?: "开屏广告",
        activityIds = obj.optionalString("activityIds") ?: "",
        matchTime = obj.optionalInt("matchTime"),
        actionMaximum = obj.optionalInt("actionMaximum"),
        actionCd = obj.optionalInt("actionCd"),
        resetMatch = obj.optionalString("resetMatch") ?: "",
        action = obj.optionalString("action"),
        actionDelay = obj.optionalInt("actionDelay"),
        forcedTime = obj.optionalInt("forcedTime"),
        matchRoot = obj.optionalBool("matchRoot"),
    )
}

private fun decodeSnapshot(element: JsonElement, fixtureId: String): NormalizedSnapshot {
    val raw = FIXTURE_JSON.decodeFromJsonElement<RawGkdSnapshot>(element)
    return normalizeSnapshot(raw, "contracts-fixture-$fixtureId")
}

private fun buildFlowDraft(input: JsonObject): AppRuleDraft {
    val rawSteps = input.getValue("steps") as JsonArray
    val steps = rawSteps.map { element ->
        val step = element as JsonObject
        val id = step.requiredString("id")
        val snapshot = decodeSnapshot(step.getValue("snapshot"), id)
        val point = step.getValue("point") as JsonObject
        val picked = pickNodeAtPoint(
            snapshot = snapshot,
            point = NodePoint(
                x = point.requiredInt("x"),
                y = point.requiredInt("y"),
            ),
        ) ?: error("flow step $id point did not hit any node")
        val ruleSettings = parseRuleSettings(step.getValue("ruleSettings"))
        val candidates = generateRegionSelectorCandidates(
            snapshot = snapshot,
            ruleSettings = ruleSettings,
            pickResult = picked,
        )
        check(candidates.isNotEmpty()) { "flow step $id produced no candidates" }
        val selectedIndex = step.optionalInt("selectedCandidateIndex") ?: 0
        val selectedCandidate = candidates.getOrNull(selectedIndex)
            ?: error(
                "flow step $id selectedCandidateIndex $selectedIndex out of range (${candidates.size})",
            )
        val preKeys = (step["preKeys"] as? JsonArray)?.map { it.jsonPrimitive.int }
        FlowStepInput(
            id = id,
            title = step.requiredString("title"),
            note = step.optionalString("note") ?: "",
            delayNote = step.optionalString("delayNote") ?: "",
            preKeys = preKeys,
            ruleSettings = ruleSettings,
            scenarioId = step.optionalString("scenarioId") ?: "custom",
            snapshot = snapshot,
            pickResult = picked,
            candidates = candidates,
            selectedCandidate = selectedCandidate,
        )
    }
    return createFlowAppRuleDraft(
        FlowDraftInput(
            flowName = input.optionalString("flowName") ?: "",
            flowDesc = input.optionalString("flowDesc"),
            groupKey = input.optionalInt("groupKey") ?: 0,
            steps = steps,
        ),
    ) ?: error("flow fixture produced no draft")
}

private fun runFlowAssembly(input: JsonObject): JsonObject {
    val draft = buildFlowDraft(input)
    return buildJsonObject {
        put("ruleDraft", draft.toJsonObject())
        put("ruleDraftJson5", stringifyFlowRuleDraft(draft))
    }
}

private fun runSnapshotMarkdownExport(input: JsonObject): JsonObject {
    val zoneId = ZoneId.of("Asia/Shanghai")
    val results = (input.getValue("cases") as JsonArray).map { element ->
        val case = element as JsonObject
        val id = case.requiredString("id")
        val snapshot = decodeSnapshot(case.getValue("snapshot"), id)
        val files = buildSnapshotExport(
            snapshot = snapshot,
            nowIso = case.requiredString("nowIso"),
            customName = case.optionalString("customName"),
            screenshotType = case.optionalString("screenshotType") ?: "image/png",
            zoneId = zoneId,
        )
        buildJsonObject {
            put("id", id)
            put("markdownName", files.markdownName)
            put("screenshotName", files.screenshotName)
            put("markdownContent", files.markdownContent)
        }
    }
    return buildJsonObject {
        put("results", JsonArray(results))
    }
}

private fun runCustomScenarioParse(input: JsonObject): JsonObject {
    val results = (input.getValue("cases") as JsonArray).map { element ->
        val case = element as JsonObject
        val id = case.requiredString("id")
        val scenario = try {
            parseCustomScenario(
                input = case.requiredString("input"),
                snapshot = null,
                fallbackName = case.optionalString("fallbackName") ?: "",
                nowMs = 1_700_000_000_000L,
            )
        } catch (error: Exception) {
            return@map buildJsonObject {
                put("id", id)
                put("ok", false)
                put("errorMessage", error.message ?: error.toString())
            }
        }

        val resolveSnapshots = (case["resolveSnapshots"] as? JsonArray) ?: JsonArray(emptyList())
        buildJsonObject {
            put("id", id)
            put("ok", true)
            put("generatedIdMatchesPattern", Regex("^custom-\\d+$").matches(scenario.id))
            put("scenario", scenario.toJsonObject(includeId = false))
            put(
                "resolved",
                buildJsonArray {
                    for (resolveElement in resolveSnapshots) {
                        val resolveItem = resolveElement as JsonObject
                        val activityElement = resolveItem["activityId"] ?: JsonNull
                        val activityId = (activityElement as? JsonPrimitive)
                            ?.takeIf { it.isString }
                            ?.content
                        add(
                            buildJsonObject {
                                put("id", resolveItem.requiredString("id"))
                                put("activityId", activityElement)
                                put(
                                    "settings",
                                    resolveCustomScenarioSettings(scenario, activityId)
                                        .toScenarioSettingsJsonObject(),
                                )
                            },
                        )
                    }
                },
            )
        }
    }
    return buildJsonObject {
        put("results", JsonArray(results))
    }
}

private fun runFlowOperation(operation: String, input: JsonObject): JsonObject = when (operation) {
    "flow-assembly" -> runFlowAssembly(input)
    "snapshot-markdown-export" -> runSnapshotMarkdownExport(input)
    "custom-scenario-parse" -> runCustomScenarioParse(input)
    else -> error("unknown flow contract operation: $operation")
}

private fun assertContractFixture(stem: String, expectedOperation: String): JsonObject {
    val dir = fixtureDir()
    val inputFile = File(dir, "$stem.input.json")
    val expectedFile = File(dir, "$stem.expected.json")
    assertTrue("缺少输入夹具 ${inputFile.path}", inputFile.isFile)
    assertTrue("缺少期望夹具 ${expectedFile.path}", expectedFile.isFile)

    val input = readJsonObject(inputFile)
    val expected = readJsonObject(expectedFile)
    assertEquals("input schemaVersion", 1, input.requiredInt("schemaVersion"))
    assertEquals("expected schemaVersion", 1, expected.requiredInt("schemaVersion"))
    assertEquals("operation", expectedOperation, input.requiredString("operation"))

    val actualResult = runFlowOperation(expectedOperation, input)
    val expectedResult = expected.getValue("result")
    assertEquals("$stem 黄金样例不一致", expectedResult, actualResult)
    return actualResult
}

private fun collectNullPaths(
    element: JsonElement,
    path: String,
    out: MutableList<String>,
) {
    when (element) {
        is JsonNull -> out.add(path)
        is JsonObject -> element.forEach { (key, value) ->
            collectNullPaths(value, "$path.$key", out)
        }
        is JsonArray -> element.forEachIndexed { index, value ->
            collectNullPaths(value, "$path[$index]", out)
        }
        is JsonPrimitive -> Unit
    }
}

private fun collectForbiddenKeys(
    element: JsonElement,
    path: String,
    out: MutableList<String>,
) {
    when (element) {
        is JsonObject -> element.forEach { (key, value) ->
            val childPath = "$path.$key"
            if (key in FORBIDDEN_EXPORTED_DRAFT_KEYS) {
                out.add(childPath)
            }
            collectForbiddenKeys(value, childPath, out)
        }
        is JsonArray -> element.forEachIndexed { index, value ->
            collectForbiddenKeys(value, "$path[$index]", out)
        }
        else -> Unit
    }
}

private fun testRule(
    key: Int = 0,
    matches: List<String> = listOf("[vid=\"skip\"]"),
    name: String? = "规则",
    preKeys: List<Int>? = null,
    actionCd: Int? = null,
    anyMatches: List<String>? = null,
    activityIds: StringOrList? = null,
): RuleDraft = RuleDraft(
    key = key,
    matches = matches,
    name = name,
    preKeys = preKeys,
    activityIds = activityIds,
    anyMatches = anyMatches,
    actionCd = actionCd,
)

private fun testGroup(
    name: String = "开屏广告",
    key: Int = 0,
    rules: List<RuleDraft> = listOf(testRule()),
    desc: String? = null,
    fastQuery: Boolean? = null,
    actionCd: Int? = null,
    action: String? = null,
): AppRuleGroupDraft = AppRuleGroupDraft(
    key = key,
    name = name,
    desc = desc,
    fastQuery = fastQuery,
    actionCd = actionCd,
    action = action,
    rules = rules,
)

private fun testApp(
    appId: String = "com.demo.test",
    appName: String? = "Demo Test",
    groups: List<AppRuleGroupDraft> = listOf(testGroup()),
): AppRuleDraft = AppRuleDraft(
    id = appId,
    name = appName,
    groups = groups,
)

private fun startOfflineItem(
    state: InlineRuleTestingState,
    sourceKey: String,
    app: AppRuleDraft,
    now: Long,
    controlKey: String? = null,
    snapshotId: JsonElement? = null,
    mode: InlineAiMode = InlineAiMode.SINGLE,
): InlineRuleTestingState = startOfflineCandidateTest(
    state = state,
    input = StartOfflineCandidateInput(
        mode = mode,
        sourceKey = sourceKey,
        title = "候选 $sourceKey",
        summary = "摘要 $sourceKey",
        app = app,
        snapshotId = snapshotId,
        controlKey = controlKey,
        appName = app.name,
        nodeId = JsonPrimitive(42),
    ),
    now = now,
)

class FlowAndExportContractsTest {
    @Test
    fun coversAllThreeGoldenFixtures() {
        val dir = fixtureDir()
        val files = dir.listFiles { file -> file.isFile }
            ?.sortedBy { it.name }
            ?: error("无法读取夹具目录 ${dir.path}")
        val inputFiles = files.filter { it.name.endsWith(".input.json") }
        val expectedFiles = files.filter { it.name.endsWith(".expected.json") }
        assertEquals(
            EXPECTED_FIXTURE_STEMS,
            inputFiles.map { it.name.removeSuffix(".input.json") },
        )
        assertEquals(
            EXPECTED_FIXTURE_STEMS.toSet(),
            expectedFiles.map { it.name.removeSuffix(".expected.json") }.toSet(),
        )
        assertEquals(
            EXPECTED_FIXTURE_OPERATIONS,
            inputFiles.map { readJsonObject(it).requiredString("operation") }.toSet(),
        )
    }

    @Test
    fun multiStepFlowMatchesGoldenFixture() {
        assertContractFixture("multi-step-flow", "flow-assembly")
    }

    @Test
    fun snapshotMarkdownExportMatchesGoldenFixture() {
        val actual = assertContractFixture(
            "snapshot-markdown-export",
            "snapshot-markdown-export",
        )
        val results = actual.getValue("results") as JsonArray
        assertTrue(results.size >= 2)
        for (element in results) {
            val result = element as JsonObject
            val markdownName = result.requiredString("markdownName")
            val screenshotName = result.requiredString("screenshotName")
            val markdownContent = result.requiredString("markdownContent")
            assertTrue(markdownName.isNotEmpty())
            assertTrue(screenshotName.isNotEmpty())
            assertTrue(markdownContent.isNotEmpty())
            assertEquals(
                markdownName,
                screenshotName.replace(Regex("\\.(?:png|webp)$"), "") + ".md",
            )
        }
    }

    @Test
    fun customScenarioParseMatchesGoldenFixture() {
        val actual = assertContractFixture(
            "custom-scenario-parse",
            "custom-scenario-parse",
        )
        val results = actual.getValue("results") as JsonArray
        assertTrue(results.isNotEmpty())
        for (element in results) {
            val result = element as JsonObject
            if (result.getValue("ok").jsonPrimitive.boolean) {
                assertTrue(result.getValue("generatedIdMatchesPattern").jsonPrimitive.boolean)
                assertFalse((result.getValue("scenario") as JsonObject).containsKey("id"))
            } else {
                assertTrue(result.requiredString("errorMessage").isNotEmpty())
            }
        }
    }

    @Test
    fun multiStepFlowDraftIsStrictValidNullFreeAndJson5RoundTrips() {
        val dir = fixtureDir()
        val input = readJsonObject(File(dir, "multi-step-flow.input.json"))
        val expected = readJsonObject(File(dir, "multi-step-flow.expected.json"))
        val draft = buildFlowDraft(input)
        val draftJson = draft.toJsonObject()

        val nullPaths = mutableListOf<String>()
        collectNullPaths(draftJson, "ruleDraft", nullPaths)
        assertEquals(emptyList<String>(), nullPaths)

        val forbidden = mutableListOf<String>()
        collectForbiddenKeys(draftJson, "ruleDraft", forbidden)
        assertEquals(emptyList<String>(), forbidden)

        val validation = validateAppRuleDraft(draft, strict = true)
        assertTrue("flow draft strict validation issues: ${validation.issues}", validation.valid)

        val expectedJson5 = (expected.getValue("result") as JsonObject)
            .requiredString("ruleDraftJson5")
        val actualJson5 = stringifyFlowRuleDraft(draft)
        assertEquals(expectedJson5, actualJson5)
        assertFalse(actualJson5.contains(": null"))
        assertEquals(draftJson, parseJson5Value(actualJson5))
    }

    @Test
    fun snapshotFileNameSanitizationAndFallbackMatchContract() {
        assertEquals(
            "首页 弹窗 第 1 步",
            sanitizeSnapshotFileName("  首页/弹窗:第 1 步?..  "),
        )
        assertEquals("", sanitizeSnapshotFileName(" . . "))
        assertEquals(60, sanitizeSnapshotFileName("a".repeat(80)).length)

        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals(
            "gkd-snapshot-20250815-223030-com.demo.reader",
            snapshotExportFileStem(
                snapshotId = 1755268230000L,
                appId = "com.demo.reader",
                customName = null,
                zoneId = zone,
            ),
        )
        assertEquals(
            "gkd-snapshot-123-com_demo_app",
            snapshotExportFileStem(
                snapshotId = 123L,
                appId = "com/demo app",
                customName = null,
                zoneId = zone,
            ),
        )
        assertEquals(
            "gkd-snapshot-123-unknown",
            snapshotExportFileStem(
                snapshotId = 123L,
                appId = "",
                customName = null,
                zoneId = zone,
            ),
        )
    }

    @Test
    fun testSubscriptionStartsEmptyAndExportsRawPayload() {
        val empty = createEmptyTestSubscription()
        assertTrue(empty.apps.isEmpty())
        assertFalse(empty.dirty)
        assertTrue(empty.importedSelectors.isEmpty())
        assertTrue(empty.importedRules.isEmpty())

        val app = testApp(
            groups = listOf(
                testGroup(
                    rules = listOf(testRule(matches = listOf("[vid=\"skip\"]"), name = "跳过")),
                    desc = "开屏",
                    actionCd = 300,
                ),
            ),
        )
        val sub = addAppDraftToTestSubscription(empty, app)
        assertTrue(sub.dirty)
        assertEquals(TestSubscriptionSummary(1, 1, 1), summarizeTestSubscription(sub))
        assertNotSame(app, sub.apps.single())
        assertNotSame(app.groups.single(), sub.apps.single().groups.single())

        val raw = exportRawSubscription(sub)
        assertEquals(0, raw.id)
        assertEquals("GKD Rule Studio 测试订阅", raw.name)
        assertEquals(1, raw.version)
        assertEquals("local", raw.author)
        assertEquals(1, raw.apps.size)
        assertNotSame(sub.apps.single(), raw.apps.single())

        val jsonText = exportRawSubscriptionJson(sub)
        assertFalse(jsonText.contains("null"))
        val json = FIXTURE_JSON.parseToJsonElement(jsonText) as JsonObject
        assertEquals(setOf("id", "name", "version", "author", "apps"), json.keys)
        val exportedRule = json.getValue("apps").jsonArray[0].jsonObject
            .getValue("groups").jsonArray[0].jsonObject
            .getValue("rules").jsonArray[0].jsonObject
        assertEquals(
            JsonArray(listOf(JsonPrimitive("[vid=\"skip\"]"))),
            exportedRule.getValue("matches"),
        )
        assertEquals("跳过", exportedRule.getValue("name").jsonPrimitive.content)
    }

    @Test
    fun testSubscriptionMergesSameAppAndDeduplicatesSelectors() {
        val selectorA = testRule(matches = listOf("[vid=\"skip\"]"), name = "跳过")
        val selectorASame = testRule(matches = listOf("[vid=\"skip\"]"), name = "换个名字")
        val selectorB = testRule(matches = listOf("[vid=\"close\"]"), name = "关闭")

        var draft = createEmptyTestSubscription()
        draft = addAppDraftToTestSubscription(
            draft,
            testApp(groups = listOf(testGroup(rules = listOf(selectorA)))),
        )
        draft = addAppDraftToTestSubscription(
            draft,
            testApp(groups = listOf(testGroup(rules = listOf(selectorASame)))),
        )
        assertEquals(TestSubscriptionSummary(1, 1, 1), summarizeTestSubscription(draft))

        val beforeMerge = draft
        draft = addAppDraftToTestSubscription(
            draft,
            testApp(groups = listOf(testGroup(rules = listOf(selectorB)))),
        )
        assertEquals(TestSubscriptionSummary(1, 1, 2), summarizeTestSubscription(draft))
        assertEquals(listOf(0, 1), draft.apps.single().groups.single().rules.map { it.key })
        assertEquals(TestSubscriptionSummary(1, 1, 1), summarizeTestSubscription(beforeMerge))

        val inMemory = draft
        draft = addAppDraftToTestSubscription(
            draft,
            testApp(
                groups = listOf(
                    testGroup(
                        name = "局部广告",
                        rules = listOf(testRule(matches = listOf("[vid=\"ad\"]"))),
                    ),
                ),
            ),
        )
        assertEquals(TestSubscriptionSummary(1, 2, 3), summarizeTestSubscription(draft))
        assertEquals(listOf(0, 1), draft.apps.single().groups.map { it.key })
        assertEquals(TestSubscriptionSummary(1, 1, 2), summarizeTestSubscription(inMemory))

        draft = addAppDraftToTestSubscription(
            draft,
            testApp(
                appId = "com.other.app",
                appName = "Other",
                groups = listOf(
                    testGroup(rules = listOf(testRule(matches = listOf("[vid=\"other\"]")))),
                ),
            ),
        )
        assertEquals(TestSubscriptionSummary(2, 3, 4), summarizeTestSubscription(draft))
        assertEquals(listOf("com.demo.test", "com.other.app"), draft.apps.map { it.id })
    }

    @Test
    fun testSubscriptionRespectsGroupRuntimeFieldsKeyReferencesAndRuleKeys() {
        val baseDraft = addAppDraftToTestSubscription(
            createEmptyTestSubscription(),
            testApp(
                groups = listOf(
                    testGroup(rules = listOf(testRule(matches = listOf("[vid=\"base\"]")))),
                ),
            ),
        )

        val withActionCd = addAppDraftToTestSubscription(
            baseDraft,
            testApp(
                groups = listOf(
                    testGroup(
                        actionCd = 500,
                        rules = listOf(testRule(matches = listOf("[vid=\"cd\"]"))),
                    ),
                ),
            ),
        )
        assertEquals(2, withActionCd.apps.single().groups.size)

        val withKeyRef = addAppDraftToTestSubscription(
            baseDraft,
            testApp(
                groups = listOf(
                    testGroup(
                        rules = listOf(
                            testRule(
                                matches = listOf("[vid=\"ref\"]"),
                                preKeys = listOf(0),
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertEquals(2, withKeyRef.apps.single().groups.size)

        val fresh = addAppDraftToTestSubscription(
            createEmptyTestSubscription(),
            testApp(
                groups = listOf(
                    testGroup(
                        key = 5,
                        name = "新组",
                        desc = "描述",
                        fastQuery = true,
                        actionCd = 200,
                        rules = listOf(
                            testRule(key = 7, matches = listOf("[vid=\"fresh\"]")),
                        ),
                    ),
                ),
            ),
        )
        val group = fresh.apps.single().groups.single()
        assertEquals(0, group.key)
        assertEquals("新组", group.name)
        assertEquals("描述", group.desc)
        assertEquals(true, group.fastQuery)
        assertEquals(200, group.actionCd)
        assertEquals(7, group.rules.single().key)
        assertEquals(TestSubscriptionSummary(1, 1, 1), summarizeTestSubscription(fresh))
    }

    @Test
    fun testSubscriptionExportsAnyMatchesOnlyRuleWithoutEmptyMatches() {
        val rule = testRule(
            matches = emptyList(),
            anyMatches = listOf("[vid=\"a\"]", "[vid=\"b\"]"),
        )
        val sub = addAppDraftToTestSubscription(
            createEmptyTestSubscription(),
            testApp(groups = listOf(testGroup(rules = listOf(rule)))),
        )
        val json = FIXTURE_JSON.parseToJsonElement(exportRawSubscriptionJson(sub)) as JsonObject
        val ruleJson = json.getValue("apps").jsonArray[0].jsonObject
            .getValue("groups").jsonArray[0].jsonObject
            .getValue("rules").jsonArray[0].jsonObject
        assertFalse(ruleJson.containsKey("matches"))
        assertEquals(
            JsonArray(
                listOf(
                    JsonPrimitive("[vid=\"a\"]"),
                    JsonPrimitive("[vid=\"b\"]"),
                ),
            ),
            ruleJson.getValue("anyMatches"),
        )
    }

    @Test
    fun inlineTestingStartsEmptyAndStartsOfflineCandidate() {
        val empty = createEmptyInlineRuleTestingState()
        assertEquals(1, empty.version)
        assertTrue(empty.items.isEmpty())
        assertTrue(empty.aiSessions.isEmpty())
        assertNull(empty.updatedAt)

        val app = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"one\"]")))),
            ),
        )
        val state = startOfflineItem(
            state = empty,
            sourceKey = "candidate-a",
            app = app,
            now = 1000L,
            controlKey = "ctrl-a",
            snapshotId = JsonPrimitive(601),
        )
        val item = state.items.single()
        assertEquals("offline-selector|single|601|ctrl-a|candidate-a", item.id)
        assertEquals(InlineTestSource.OFFLINE_SELECTOR, item.source)
        assertEquals(InlineAiMode.SINGLE, item.mode)
        assertEquals(InlineTestStatus.TESTING, item.status)
        assertFalse(item.canImport)
        assertEquals(1000L, item.createdAt)
        assertEquals(1000L, item.updatedAt)
        assertEquals(1000L, state.updatedAt)
        assertNotNull(
            findInlineTestItem(
                state = state,
                source = InlineTestSource.OFFLINE_SELECTOR,
                mode = InlineAiMode.SINGLE,
                snapshotId = JsonPrimitive(601),
                controlKey = "ctrl-a",
                sourceKey = "candidate-a",
            ),
        )
        assertNull(
            findInlineTestItem(
                state = state,
                source = InlineTestSource.OFFLINE_SELECTOR,
                mode = InlineAiMode.SINGLE,
                snapshotId = JsonPrimitive(601),
                controlKey = "ctrl-a",
                sourceKey = "missing",
            ),
        )

        val withoutControl = startOfflineItem(empty, "k", app, now = 1500L)
        assertEquals(
            "offline-selector|single|no-snapshot|no-control|k",
            withoutControl.items.single().id,
        )
        val nullSnapshot = startOfflineItem(
            empty,
            "k-null",
            app,
            now = 1600L,
            snapshotId = JsonNull,
        )
        assertEquals(
            "offline-selector|single|no-snapshot|no-control|k-null",
            nullSnapshot.items.single().id,
        )

        val replaced = startOfflineItem(
            state = state,
            sourceKey = "candidate-a",
            app = app,
            now = 2000L,
            controlKey = "ctrl-a",
            snapshotId = JsonPrimitive(601),
        )
        assertEquals(1, replaced.items.size)
        assertEquals(1000L, replaced.items.single().createdAt)
        assertEquals(2000L, replaced.items.single().updatedAt)
    }

    @Test
    fun inlineTestingBuildsActiveSubscriptionAndTracksValidInvalid() {
        val appA = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"one\"]"), name = "一"))),
            ),
        )
        val appB = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"two\"]"), name = "二"))),
            ),
        )
        var state = createEmptyInlineRuleTestingState()
        state = startOfflineItem(state, "a", appA, now = 1000L)
        state = startOfflineItem(state, "b", appB, now = 1001L)

        val activeBefore = buildActiveTestSubscription(state)
        assertEquals(1, activeBefore.apps.size)
        assertEquals(2, activeBefore.apps.single().groups.single().rules.size)
        assertEquals(
            listOf("[vid=\"one\"]", "[vid=\"two\"]"),
            activeBefore.apps.single().groups.single().rules.map { it.matches.single() },
        )

        val itemA = state.items.first { it.sourceKey == "a" }
        val itemB = state.items.first { it.sourceKey == "b" }
        state = markInlineTestItemResult(
            state = state,
            itemId = itemA.id,
            status = InlineTestStatus.VALID,
            now = 2000L,
            note = "有效",
        )
        val markedA = state.items.first { it.id == itemA.id }
        assertEquals(InlineTestStatus.VALID, markedA.status)
        assertTrue(markedA.canImport)
        assertEquals("有效", markedA.note)
        assertEquals(2000L, markedA.updatedAt)

        val activeAfterValid = buildActiveTestSubscription(state)
        assertEquals(1, activeAfterValid.apps.size)
        assertEquals(
            listOf("[vid=\"two\"]"),
            activeAfterValid.apps.single().groups.single().rules.map { it.matches.single() },
        )

        state = markInlineTestItemResult(
            state = state,
            itemId = itemB.id,
            status = InlineTestStatus.INVALID,
            now = 2001L,
        )
        val markedB = state.items.first { it.id == itemB.id }
        assertEquals(InlineTestStatus.INVALID, markedB.status)
        assertFalse(markedB.canImport)
        assertTrue(buildActiveTestSubscription(state).apps.isEmpty())

        state = restartInlineTestItem(state, itemB.id, now = 2002L)
        val restartedB = state.items.first { it.id == itemB.id }
        assertEquals(InlineTestStatus.TESTING, restartedB.status)
        assertFalse(restartedB.canImport)
        assertEquals(2002L, restartedB.updatedAt)
        assertEquals(1, buildActiveTestSubscription(state).apps.size)

        val ended = endAllInlineTests(state, now = 3000L)
        assertTrue(ended.items.all { it.status != InlineTestStatus.TESTING })
        val endedB = ended.items.first { it.id == itemB.id }
        assertEquals(InlineTestStatus.TESTED, endedB.status)
        assertTrue(endedB.canImport)
        assertEquals(3000L, endedB.updatedAt)
        assertEquals(InlineTestStatus.VALID, ended.items.first { it.id == itemA.id }.status)
        assertTrue(buildActiveTestSubscription(ended).apps.isEmpty())
        assertSame(ended, endAllInlineTests(ended, now = 3001L))

        val cleared = clearFinishedInlineTestItems(ended, now = 3002L)
        assertTrue(cleared.items.isEmpty())
        assertEquals(3002L, cleared.updatedAt)

        val onlyTesting = startOfflineItem(
            state = clearFinishedInlineTestItems(state, now = 3003L),
            sourceKey = "c",
            app = appA,
            now = 3004L,
        )
        assertSame(onlyTesting, clearFinishedInlineTestItems(onlyTesting, now = 3005L))
    }

    @Test
    fun inlineTestingDuplicateControlKeyEndsPreviousTestingItem() {
        val appA = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"one\"]")))),
            ),
        )
        val appB = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"two\"]")))),
            ),
        )
        var state = startOfflineItem(
            createEmptyInlineRuleTestingState(),
            "a",
            appA,
            now = 1000L,
            controlKey = "ctrl",
        )
        state = startOfflineItem(state, "b", appB, now = 1001L, controlKey = "ctrl")
        assertEquals(2, state.items.size)

        val itemA = state.items.first { it.sourceKey == "a" }
        val itemB = state.items.first { it.sourceKey == "b" }
        assertEquals(InlineTestStatus.TESTED, itemA.status)
        assertTrue(itemA.canImport)
        assertEquals(1001L, itemA.updatedAt)
        assertEquals(InlineTestStatus.TESTING, itemB.status)
        assertFalse(itemB.canImport)

        val active = buildActiveTestSubscription(state)
        assertEquals(1, active.apps.size)
        assertEquals(
            "[vid=\"two\"]",
            active.apps.single().groups.single().rules.single().matches.single(),
        )
    }

    @Test
    fun inlineTestingImportTimestampRestartAndDelete() {
        val app = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"one\"]")))),
            ),
        )
        var state = startOfflineItem(
            createEmptyInlineRuleTestingState(),
            "a",
            app,
            now = 1000L,
        )
        val id = state.items.single().id
        state = markInlineTestItemResult(state, id, InlineTestStatus.TESTED, now = 1100L)
        state = markInlineTestItemImported(state, id, now = 1200L)
        assertEquals(1200L, state.items.single().importedAt)
        assertEquals(1200L, state.items.single().updatedAt)

        state = restartInlineTestItem(state, id, now = 1300L)
        assertEquals(InlineTestStatus.TESTING, state.items.single().status)
        assertFalse(state.items.single().canImport)
        assertEquals(1200L, state.items.single().importedAt)

        state = markInlineTestItemImported(state, "missing", now = 1400L)
        assertEquals(1200L, state.items.single().importedAt)

        state = deleteInlineTestItem(state, id, now = 1500L)
        assertTrue(state.items.isEmpty())
        assertEquals(1500L, state.updatedAt)
    }

    @Test
    fun inlineTestingPrunesPersistentState() {
        val app = testApp(
            groups = listOf(
                testGroup(rules = listOf(testRule(matches = listOf("[vid=\"one\"]")))),
            ),
        )
        val base = startOfflineItem(
            createEmptyInlineRuleTestingState(),
            "offline",
            app,
            now = 1000L,
        )
        val offlineItem = base.items.single()
        val session = InlineAiSession(
            id = "session-1",
            mode = InlineAiMode.SINGLE,
            title = "AI 会话",
            originalPrompt = "prompt",
            contextSummary = "summary",
            generation = 1,
            createdAt = 1000L,
            updatedAt = 1000L,
        )
        fun aiItem(id: String, sessionId: String?): InlineRuleTestItem = InlineRuleTestItem(
            id = id,
            source = InlineTestSource.AI_CANDIDATE,
            mode = InlineAiMode.SINGLE,
            sourceKey = aiCandidateSourceKey(sessionId ?: "missing", "candidate", 1),
            title = "AI 候选",
            summary = "摘要",
            app = app,
            status = InlineTestStatus.TESTING,
            canImport = false,
            createdAt = 1000L,
            updatedAt = 1000L,
            aiSessionId = sessionId,
            generation = 1,
        )
        val linked = aiItem("ai-linked", "session-1")
        val orphan = aiItem("ai-orphan", "session-missing")
        val flowItem = offlineItem.copy(
            id = "flow-1",
            source = InlineTestSource.FLOW,
            sourceKey = "flow",
        )
        val state = base.copy(
            items = listOf(offlineItem, linked, orphan, flowItem),
            aiSessions = listOf(session),
        )

        val pruned = prunePersistentInlineRuleTestingState(state)
        assertEquals(listOf(offlineItem.id, linked.id), pruned.items.map { it.id })
        assertEquals(state.aiSessions, pruned.aiSessions)
        assertEquals(state.version, pruned.version)
        assertEquals(state.updatedAt, pruned.updatedAt)
    }

    @Test
    fun inlineTestingAiSourceKeyAndSnapshotScopedFind() {
        assertEquals("session-1:candidate-a:0", aiCandidateSourceKey("session-1", "candidate-a"))
        assertEquals(
            "session-1:candidate-a:2",
            aiCandidateSourceKey("session-1", "candidate-a", 2),
        )

        val state = startOfflineItem(
            state = createEmptyInlineRuleTestingState(),
            sourceKey = "k",
            app = testApp(),
            now = 1000L,
            controlKey = "ctrl",
            snapshotId = JsonPrimitive("snap-1"),
        )
        assertNotNull(
            findInlineTestItem(
                state,
                InlineTestSource.OFFLINE_SELECTOR,
                InlineAiMode.SINGLE,
                JsonPrimitive("snap-1"),
                "ctrl",
                "k",
            ),
        )
        assertNull(
            findInlineTestItem(
                state,
                InlineTestSource.OFFLINE_SELECTOR,
                InlineAiMode.SINGLE,
                JsonPrimitive("snap-2"),
                "ctrl",
                "k",
            ),
        )
    }

    @Test
    fun testSubscriptionRuleLevelImportDedupAndGroupMergeBoundariesWithPosition() {
        val posA = GkdPosition(
            right = GkdCoordValue.Text("-width * 0.0563"),
            top = GkdCoordValue.Text("-height * 0.0571"),
        )
        val posB = GkdPosition(
            left = GkdCoordValue.Text("width * 0.12"),
            bottom = GkdCoordValue.Text("height * 0.1"),
        )
        val matches = listOf("[vid=\"popup_card\"][visibleToUser=true]")

        val draftWithPosA = addAppDraftToTestSubscription(
            createEmptyTestSubscription(),
            testApp(
                groups = listOf(
                    testGroup(
                        name = "弹窗关闭",
                        rules = listOf(
                            RuleDraft(
                                key = 0,
                                matches = matches,
                                action = "clickCenter",
                                position = posA,
                            ),
                        ),
                    ),
                ),
            ),
        )
        val imported = markImportedAndClearBuffer(draftWithPosA, 1000L)
        assertTrue(wasSelectorImported(imported, matches, action = "clickCenter", position = posA))
        assertFalse(wasSelectorImported(imported, matches, action = "clickCenter", position = posB))
        assertFalse(wasSelectorImported(imported, matches))
        assertFalse(wasSelectorImported(imported, matches, action = "clickCenter"))

        // 历史组级 position 不得污染规则级判重（ADR-0007 无组级继承）
        val legacyGroupDraft = addAppDraftToTestSubscription(
            createEmptyTestSubscription(),
            testApp(
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "历史组级偏移",
                        action = "clickCenter",
                        position = posA,
                        rules = listOf(RuleDraft(key = 0, matches = matches)),
                    ),
                ),
            ),
        )
        val legacyImported = markImportedAndClearBuffer(legacyGroupDraft, 2000L)
        assertTrue(wasSelectorImported(legacyImported, matches))
        assertFalse(wasSelectorImported(legacyImported, matches, action = "clickCenter", position = posA))

        // canMergeGroups 不合并携带不同 position 或 action 的同名组
        val groupPosA = AppRuleGroupDraft(
            key = 0,
            name = "弹窗广告",
            position = posA,
            rules = listOf(RuleDraft(key = 0, matches = listOf("[vid=\"a\"]"))),
        )
        val groupPosB = AppRuleGroupDraft(
            key = 0,
            name = "弹窗广告",
            position = posB,
            rules = listOf(RuleDraft(key = 0, matches = listOf("[vid=\"b\"]"))),
        )
        val groupNoPos = AppRuleGroupDraft(
            key = 0,
            name = "弹窗广告",
            rules = listOf(RuleDraft(key = 0, matches = listOf("[vid=\"c\"]"))),
        )
        assertFalse(canMergeGroups(groupPosA, groupPosB))
        assertFalse(canMergeGroups(groupPosA, groupNoPos))
    }
}
