package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.SnapshotAppInfo
import com.gkdrulebuilder.android.domain.core.SnapshotNode
import com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.createAppRuleDraft
import com.gkdrulebuilder.android.domain.rules.generateRegionSelectorCandidates
import com.gkdrulebuilder.android.domain.rules.stringifyRuleDraft
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceAuthoringTest {
    @Test
    fun snapshotMemoryRoundTripsSerialization() {
        val memory = WorkspaceSnapshotMemory()
        memory.put(
            401L,
            SnapshotSelectionMemory(
                point = NodePoint(1020, 120),
                nodeId = 2,
                selectedCandidateMatchesKey = "id = \"tv_ad_skip\" && text = \"跳过\"",
                scenarioId = "splash",
            ),
        )
        memory.put(
            402L,
            SnapshotSelectionMemory(
                nodeId = 7,
                scenarioId = "feed-ad",
            ),
        )

        val parsed = WorkspaceSnapshotMemory.parse(memory.serialize())

        assertEquals(2, parsed.size)
        assertEquals(
            SnapshotSelectionMemory(
                point = NodePoint(1020, 120),
                nodeId = 2,
                selectedCandidateMatchesKey = "id = \"tv_ad_skip\" && text = \"跳过\"",
                scenarioId = "splash",
            ),
            parsed[401L],
        )
        assertEquals(
            SnapshotSelectionMemory(nodeId = 7, scenarioId = "feed-ad"),
            parsed[402L],
        )
        assertEquals("gkd-rule-studio-snapshot-memory", WorkspaceSnapshotMemory.PREFS_KEY)
        assertEquals(50, WorkspaceSnapshotMemory.MAX_ENTRIES)
    }

    @Test
    fun snapshotMemoryEvictsLeastRecentlyUsedBeyondFiftyEntries() {
        val memory = WorkspaceSnapshotMemory()
        for (snapshotId in 1L..50L) {
            memory.put(snapshotId, SnapshotSelectionMemory(nodeId = snapshotId.toInt()))
        }

        assertNotNull(memory[1L])
        memory.put(51L, SnapshotSelectionMemory(nodeId = 51))

        assertEquals(50, memory.size)
        assertNull(memory[2L])
        assertNotNull(memory[1L])
        assertNotNull(memory[50L])
        assertNotNull(memory[51L])
        assertFalse(memory.snapshot().containsKey(2L))
    }

    @Test
    fun snapshotMemoryFallsBackGracefullyOnCorruptedJson() {
        assertEquals(0, WorkspaceSnapshotMemory.parse(null).size)
        assertEquals(0, WorkspaceSnapshotMemory.parse("").size)
        assertEquals(0, WorkspaceSnapshotMemory.parse("{not-json").size)
        assertEquals(0, WorkspaceSnapshotMemory.parse("[]").size)

        val parsed = WorkspaceSnapshotMemory.parse(
            """
            {
              "not-a-snapshot": {"nodeId": 1},
              "402": {
                "nodeId": "wrong",
                "point": {"x": "abc", "y": 2},
                "scenarioId": 7
              },
              "403": null
            }
            """.trimIndent(),
        )

        assertEquals(1, parsed.size)
        assertEquals(SnapshotSelectionMemory(), parsed[402L])
    }

    @Test
    fun selectPreservedCandidateKeepsSameMatchesKeyOrFallsBackToFirst() {
        val snapshot = buildDemoSnapshot()
        val settings = RuleSettings(
            groupName = "开屏广告",
            activityIds = "",
            matchTime = 30000,
            actionMaximum = 1,
            resetMatch = "app",
        )
        val pick = pickNodeAtPoint(snapshot, NodePoint(1020, 120))
        assertNotNull(pick)
        val candidates = generateRegionSelectorCandidates(snapshot, settings, pick!!)
        assertTrue(candidates.size >= 2)

        val preserved = candidates.last()
        val preservedKey = candidateMatchesKey(preserved)
        assertEquals(
            preserved.id,
            selectPreservedCandidate(candidates, preservedKey)?.id,
        )
        assertEquals(
            candidates.first().id,
            selectPreservedCandidate(candidates, "id = \"missing\"")?.id,
        )
        assertEquals(
            candidates.first().id,
            selectPreservedCandidate(candidates, null)?.id,
        )
        assertNull(selectPreservedCandidate(emptyList(), preservedKey))
    }

    @Test
    fun authoringPipelineProducesValidJson5WithoutNullValues() {
        val snapshot = buildDemoSnapshot()
        val settings = RuleSettings(
            groupName = "开屏广告",
            activityIds = "",
            matchTime = 30000,
            actionMaximum = 1,
            resetMatch = "app",
        )

        val pick = pickNodeAtPoint(snapshot, NodePoint(1020, 120))
        val hit = pick ?: error("选点应命中演示快照中的跳过按钮")
        assertEquals(4, hit.pickedNode.id)
        assertEquals("跳过3", hit.pickedNode.attr.text)
        assertNotNull(hit.clickableAncestor)

        val candidates = generateRegionSelectorCandidates(snapshot, settings, hit)
        assertTrue("真实规则引擎应生成至少一条候选", candidates.isNotEmpty())
        val selected = selectPreservedCandidate(
            candidates,
            buildExpectedMatchesKey(candidates),
        )
        val chosen = selected ?: error("应选出一条候选")
        assertEquals(candidates.first().id, chosen.id)
        assertTrue(chosen.validation.hitCount > 0)
        assertTrue(chosen.validation.clickNodes.isNotEmpty())

        val draft = createAppRuleDraft(snapshot, settings, chosen, candidates)
        val json5 = stringifyRuleDraft(draft)
        assertTrue(json5.isNotBlank())
        assertFalse("导出的 JSON5 不应包含 null 值", json5.contains(": null"))

        val root = Json.parseToJsonElement(json5)
        assertNoNullValues(root)
        val rootObject = root as? JsonObject ?: error("导出结果应为 JSON 对象")
        assertEquals("com.demo.splash", (rootObject["id"] as? JsonPrimitive)?.content)
        val groups = rootObject["groups"] as? JsonArray ?: error("缺少 groups")
        assertTrue(groups.isNotEmpty())
        val firstGroup = groups.first() as? JsonObject ?: error("rules group 应为对象")
        assertTrue((firstGroup["name"] as? JsonPrimitive)?.content?.isNotBlank() == true)
        val rules = firstGroup["rules"] as? JsonArray ?: error("缺少 rules")
        assertTrue(rules.isNotEmpty())
        val firstRule = rules.first() as? JsonObject ?: error("rule 应为对象")
        val matches = firstRule["matches"] ?: error("缺少 matches")
        when (matches) {
            is JsonArray -> assertTrue(matches.isNotEmpty())
            is JsonPrimitive -> assertTrue(matches.isString && matches.content.isNotBlank())
            else -> error("matches 格式不合法")
        }
    }

    private fun buildExpectedMatchesKey(candidates: List<SelectorCandidate>): String? =
        candidates.firstOrNull()?.let(::candidateMatchesKey)

    private fun assertNoNullValues(element: JsonElement, path: String = "$") {
        when (element) {
            JsonNull -> error("Unexpected null at $path")
            is JsonObject -> element.forEach { (key, value) ->
                assertNoNullValues(value, "$path.$key")
            }

            is JsonArray -> element.forEachIndexed { index, value ->
                assertNoNullValues(value, "$path[$index]")
            }

            is JsonPrimitive -> Unit
        }
    }
}

private fun buildDemoSnapshot() = normalizeSnapshot(
    RawGkdSnapshot(
        id = 401L,
        appId = "com.demo.splash",
        activityId = "com.demo.splash.ui.SplashActivity",
        appInfo = SnapshotAppInfo(id = "com.demo.splash", name = "Demo Splash"),
        screenWidth = 1080,
        screenHeight = 2400,
        isLandscape = false,
        nodes = listOf(
            demoNode(
                id = 0,
                pid = -1,
                name = "android.widget.FrameLayout",
                left = 0,
                top = 0,
                right = 1080,
                bottom = 2400,
                childCount = 3,
                depth = 0,
                index = 0,
            ),
            demoNode(
                id = 1,
                pid = 0,
                name = "android.widget.FrameLayout",
                left = 0,
                top = 0,
                right = 1080,
                bottom = 2400,
                childCount = 2,
                depth = 1,
                index = 0,
                nodeId = "com.demo.splash:id/splash_ad_layout",
                vid = "splash_ad_layout",
                clickable = true,
                idQf = true,
            ),
            demoNode(
                id = 2,
                pid = 0,
                name = "android.widget.TextView",
                left = 940,
                top = 54,
                right = 1046,
                bottom = 154,
                depth = 1,
                index = 1,
                nodeId = "com.demo.splash:id/tv_ad_skip",
                vid = "tv_ad_skip",
                text = "跳过",
                clickable = true,
                idQf = true,
                textQf = true,
            ),
            demoNode(
                id = 3,
                pid = 1,
                name = "android.webkit.WebView",
                left = 0,
                top = 0,
                right = 1080,
                bottom = 2400,
                childCount = 4,
                depth = 2,
                index = 0,
            ),
            demoNode(
                id = 4,
                pid = 3,
                name = "android.widget.TextView",
                left = 996,
                top = 94,
                right = 1066,
                bottom = 146,
                depth = 3,
                index = 0,
                text = "跳过3",
                textQf = true,
            ),
            demoNode(
                id = 5,
                pid = 3,
                name = "android.widget.TextView",
                left = 270,
                top = 2057,
                right = 810,
                bottom = 2160,
                depth = 3,
                index = 1,
                text = "点击跳转至详情页或第三方应用",
                clickable = true,
                textQf = true,
            ),
            demoNode(
                id = 6,
                pid = 3,
                name = "android.widget.TextView",
                left = 378,
                top = 1886,
                right = 702,
                bottom = 1971,
                depth = 3,
                index = 2,
                text = "摇动手机 了解更多",
                clickable = true,
                textQf = true,
            ),
            demoNode(
                id = 7,
                pid = 3,
                name = "android.widget.TextView",
                left = 378,
                top = 1757,
                right = 702,
                bottom = 1834,
                depth = 3,
                index = 3,
                text = "应用商店 >",
                clickable = true,
                textQf = true,
            ),
            demoNode(
                id = 8,
                pid = 1,
                name = "android.widget.FrameLayout",
                left = 0,
                top = 0,
                right = 1080,
                bottom = 2400,
                depth = 2,
                index = 1,
                nodeId = "com.demo.splash:id/splash_hot_area",
                vid = "splash_hot_area",
                clickable = true,
                idQf = true,
            ),
        ),
    ),
    "workspace-test",
)

private fun demoNode(
    id: Int,
    pid: Int,
    name: String,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
    childCount: Int = 0,
    depth: Int = 1,
    index: Int = 0,
    nodeId: String? = null,
    vid: String? = null,
    text: String? = null,
    desc: String? = null,
    clickable: Boolean = false,
    visibleToUser: Boolean = true,
    idQf: Boolean = false,
    textQf: Boolean = false,
): SnapshotNode = SnapshotNode(
    id = id,
    pid = pid,
    idQf = idQf,
    textQf = textQf,
    attr = SnapshotNodeAttr(
        name = name,
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        width = right - left,
        height = bottom - top,
        childCount = childCount,
        index = index,
        depth = depth,
        id = nodeId,
        vid = vid,
        text = text,
        desc = desc,
        clickable = clickable,
        visibleToUser = visibleToUser,
    ),
)
