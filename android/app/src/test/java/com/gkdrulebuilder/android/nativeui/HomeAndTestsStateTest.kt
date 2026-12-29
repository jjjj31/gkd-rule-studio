package com.gkdrulebuilder.android.nativeui

import com.gkdrulebuilder.android.domain.flow.InlineAiMode
import com.gkdrulebuilder.android.domain.flow.InlineAiSession
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestItem
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestingState
import com.gkdrulebuilder.android.domain.flow.InlineTestSource
import com.gkdrulebuilder.android.domain.flow.InlineTestStatus
import com.gkdrulebuilder.android.domain.flow.StartOfflineCandidateInput
import com.gkdrulebuilder.android.domain.flow.buildActiveTestSubscription
import com.gkdrulebuilder.android.domain.flow.clearFinishedInlineTestItems
import com.gkdrulebuilder.android.domain.flow.createEmptyInlineRuleTestingState
import com.gkdrulebuilder.android.domain.flow.deleteInlineTestItem
import com.gkdrulebuilder.android.domain.flow.endAllInlineTests
import com.gkdrulebuilder.android.domain.flow.exportRawSubscriptionJson
import com.gkdrulebuilder.android.domain.flow.markInlineTestItemResult
import com.gkdrulebuilder.android.domain.flow.restartInlineTestItem
import com.gkdrulebuilder.android.domain.flow.startOfflineCandidateTest
import com.gkdrulebuilder.android.domain.flow.summarizeTestSubscription
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdSwipeArg
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.StringOrList
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAndTestsStateTest {

    @Test
    fun redactRectNormalizationHandlesAnyDragDirection() {
        val expected = RedactRect(x = 10f, y = 20f, width = 40f, height = 60f)

        assertEquals(expected, normalizeRedactRect(10f, 20f, 50f, 80f))
        assertEquals(expected, normalizeRedactRect(50f, 80f, 10f, 20f))
        assertEquals(expected, normalizeRedactRect(50f, 20f, 10f, 80f))
        assertEquals(expected, normalizeRedactRect(10f, 80f, 50f, 20f))
    }

    @Test
    fun redactRectFilterRejectsTinySelections() {
        assertNull(filterRedactRect(RedactRect(0f, 0f, 3.99f, 10f)))
        assertNull(filterRedactRect(RedactRect(0f, 0f, 10f, 3.99f)))
        assertNull(filterRedactRect(RedactRect(0f, 0f, 4f, 3.99f)))
        assertNull(filterRedactRect(RedactRect(0f, 0f, 0f, 0f)))

        val exactBoundary = RedactRect(2f, 3f, 4f, 4f)
        assertEquals(exactBoundary, filterRedactRect(exactBoundary))

        val larger = RedactRect(0f, 0f, 6f, 6f)
        assertEquals(larger, filterRedactRect(larger, minSize = 6f))
        assertNull(filterRedactRect(larger, minSize = 6.01f))
    }

    @Test
    fun redactImageBoundsFitAndLetterboxBothOrientations() {
        assertEquals(
            RedactRect(0f, 100f, 200f, 200f),
            fitRedactImageBounds(200f, 400f, 100f, 100f),
        )
        assertEquals(
            RedactRect(100f, 0f, 200f, 200f),
            fitRedactImageBounds(400f, 200f, 100f, 100f),
        )
        assertEquals(
            RedactRect(0f, 50f, 300f, 100f),
            fitRedactImageBounds(300f, 200f, 300f, 100f),
        )
        assertNull(fitRedactImageBounds(0f, 100f, 100f, 100f))
        assertNull(fitRedactImageBounds(100f, 100f, 0f, 100f))
    }

    @Test
    fun redactCanvasPointMapsToImageCoordinatesAndClamps() {
        val center = canvasPointToImagePoint(
            canvasX = 100f,
            canvasY = 200f,
            canvasWidth = 200f,
            canvasHeight = 400f,
            imageWidth = 100f,
            imageHeight = 100f,
        )
        assertNotNull(center)
        assertEquals(50f, center!!.x, 0.001f)
        assertEquals(50f, center.y, 0.001f)

        val topLeft = canvasPointToImagePoint(0f, 100f, 200f, 400f, 100f, 100f)!!
        assertEquals(0f, topLeft.x, 0.001f)
        assertEquals(0f, topLeft.y, 0.001f)

        val bottomRight = canvasPointToImagePoint(200f, 300f, 200f, 400f, 100f, 100f)!!
        assertEquals(100f, bottomRight.x, 0.001f)
        assertEquals(100f, bottomRight.y, 0.001f)

        val aboveLetterbox = canvasPointToImagePoint(100f, 20f, 200f, 400f, 100f, 100f)!!
        assertEquals(50f, aboveLetterbox.x, 0.001f)
        assertEquals(0f, aboveLetterbox.y, 0.001f)

        val outsideLeft = canvasPointToImagePoint(-80f, 200f, 200f, 400f, 100f, 100f)!!
        assertEquals(0f, outsideLeft.x, 0.001f)
        assertEquals(50f, outsideLeft.y, 0.001f)

        assertNull(canvasPointToImagePoint(10f, 10f, 0f, 100f, 100f, 100f))
        assertNull(canvasPointToImagePoint(10f, 10f, 100f, 100f, 0f, 100f))
    }

    @Test
    fun redactImageRectMapsBackToCanvasAndRoundTrips() {
        val mapped = imageRectToCanvasRect(
            rect = RedactRect(25f, 25f, 50f, 50f),
            canvasWidth = 200f,
            canvasHeight = 400f,
            imageWidth = 100f,
            imageHeight = 100f,
        )!!
        assertEquals(50f, mapped.x, 0.001f)
        assertEquals(150f, mapped.y, 0.001f)
        assertEquals(100f, mapped.width, 0.001f)
        assertEquals(100f, mapped.height, 0.001f)

        val clamped = imageRectToCanvasRect(
            rect = RedactRect(90f, 90f, 50f, 50f),
            canvasWidth = 200f,
            canvasHeight = 400f,
            imageWidth = 100f,
            imageHeight = 100f,
        )!!
        assertEquals(180f, clamped.x, 0.001f)
        assertEquals(280f, clamped.y, 0.001f)
        assertEquals(20f, clamped.width, 0.001f)
        assertEquals(20f, clamped.height, 0.001f)

        val pointOnCanvas = canvasPointToImagePoint(50f, 250f, 200f, 400f, 100f, 100f)!!
        assertEquals(25f, pointOnCanvas.x, 0.001f)
        assertEquals(75f, pointOnCanvas.y, 0.001f)
        val backToCanvas = imageRectToCanvasRect(
            RedactRect(pointOnCanvas.x, pointOnCanvas.y, 0f, 0f),
            200f,
            400f,
            100f,
            100f,
        )!!
        assertEquals(50f, backToCanvas.x, 0.001f)
        assertEquals(250f, backToCanvas.y, 0.001f)
        assertNull(imageRectToCanvasRect(RedactRect(0f, 0f, 1f, 1f), 0f, 100f, 100f, 100f))
    }

    @Test
    fun redactPixelBoundsRoundOutwardAndClampToImage() {
        assertEquals(
            RedactPixelRect(left = 10, top = 20, right = 41, bottom = 61),
            redactRectToPixelBounds(RedactRect(10.2f, 20.7f, 30.2f, 40.1f), 100, 100),
        )
        assertEquals(
            RedactPixelRect(left = 90, top = 90, right = 100, bottom = 100),
            redactRectToPixelBounds(RedactRect(90f, 90f, 30f, 30f), 100, 100),
        )
        assertNull(redactRectToPixelBounds(RedactRect(120f, 120f, 10f, 10f), 100, 100))
        assertNull(redactRectToPixelBounds(RedactRect(0f, 0f, 10f, 10f), 0, 100))
    }

    @Test
    fun redactHistorySupportsCommitUndoAndReset() {
        val first = RedactRect(0f, 0f, 10f, 10f)
        val second = RedactRect(20f, 20f, 5f, 5f)

        var history = RedactHistoryState()
        history = history.commit(first).commit(second)
        assertEquals(listOf(first, second), history.rects)
        assertEquals(listOf(emptyList<RedactRect>(), listOf(first)), history.past)

        history = history.undo()
        assertEquals(listOf(first), history.rects)
        assertEquals(listOf(emptyList<RedactRect>()), history.past)

        history = history.undo()
        assertEquals(emptyList<RedactRect>(), history.rects)
        assertTrue(history.past.isEmpty())
        assertEquals(history, history.undo())
        assertEquals(resetRedactHistory(), history)
    }

    @Test
    fun inlineTestingJsonRoundTripsComplexState() {
        val swipeArg = GkdSwipeArg(
            start = GkdPosition(
                left = GkdCoordValue.Text("0.5"),
                top = GkdCoordValue.Number(120.0),
                x = GkdCoordValue.Number(0.25),
                y = GkdCoordValue.Text("50%"),
            ),
            end = GkdPosition(
                x = GkdCoordValue.Number(0.5),
                y = GkdCoordValue.Number(0.9),
            ),
            duration = 360L,
        )
        val position = GkdPosition(
            left = GkdCoordValue.Number(10.0),
            top = GkdCoordValue.Number(20.0),
            right = GkdCoordValue.Number(30.0),
            bottom = GkdCoordValue.Number(40.0),
        )
        val rule = RuleDraft(
            key = 0,
            matches = listOf("@ImageView[vid=\"ad\"]", "TextView[text*=\"跳过\"]"),
            name = "规则一",
            preKeys = listOf(-1, 0),
            activityIds = StringOrList.Multiple(listOf("a.Main", "a.Splash")),
            excludeActivityIds = StringOrList.Single("a.Settings"),
            anyMatches = listOf("TextView[text=\"X\"]"),
            excludeMatches = listOf("TextView[text=\"关闭\"]"),
            excludeAllMatches = listOf("TextView[text=\"取消\"]"),
            enable = true,
            versionCodes = listOf(100, 101),
            excludeVersionCodes = listOf(99),
            versionNames = listOf("1.0.0"),
            excludeVersionNames = listOf("0.9.0"),
            versionCode = JsonPrimitive(123),
            versionName = JsonPrimitive("1.2.3"),
            fastQuery = true,
            action = "clickCenter",
            actionDelay = 200,
            matchTime = 30000,
            actionMaximum = 1,
            actionCd = 500,
            cd = 600,
            delay = 50,
            matchDelay = 10.5,
            forcedTime = 1000,
            matchRoot = true,
            resetMatch = "app",
            actionCdKey = "cdKey",
            actionMaximumKey = "maxKey",
            order = 2,
            priorityTime = 3,
            priorityActionMaximum = 4,
            snapshotUrls = listOf("https://example.com/a.png"),
            excludeSnapshotUrls = listOf("https://example.com/b.png"),
            exampleUrls = listOf("https://example.com/c.png"),
            swipeArg = swipeArg,
            position = position,
        )
        val group = AppRuleGroupDraft(
            key = 0,
            name = "开屏广告",
            desc = "跳过开屏广告",
            fastQuery = true,
            enable = true,
            activityIds = StringOrList.Multiple(listOf("a.Main", "a.Splash")),
            excludeActivityIds = StringOrList.Single("a.Settings"),
            versionCodes = listOf(100),
            excludeVersionCodes = listOf(99),
            versionNames = listOf("1.0.0"),
            excludeVersionNames = listOf("0.9.0"),
            versionCode = JsonPrimitive(5),
            versionName = JsonPrimitive("5.0"),
            matchTime = 30000,
            actionMaximum = 1,
            actionCd = 500,
            cd = 600,
            actionDelay = 200,
            delay = 50,
            matchDelay = 10.5,
            forcedTime = 1000,
            matchRoot = true,
            resetMatch = "app",
            actionCdKey = "cdKey",
            actionMaximumKey = "maxKey",
            order = 2,
            snapshotUrls = listOf("https://example.com/s.png"),
            excludeSnapshotUrls = listOf("https://example.com/es.png"),
            exampleUrls = listOf("https://example.com/e.png"),
            priorityTime = 3,
            priorityActionMaximum = 4,
            scopeKeys = listOf(1, 2),
            ignoreGlobalGroupMatch = false,
            action = "clickCenter",
            swipeArg = swipeArg,
            position = position,
            rules = listOf(
                rule,
                RuleDraft(key = 1, matches = listOf("TextView[id=\"skip\"]"), action = "click"),
            ),
        )
        val app = AppRuleDraft(
            id = "com.example.app",
            name = "示例应用",
            groups = listOf(group),
        )
        val session = InlineAiSession(
            id = "ai-session-1",
            mode = InlineAiMode.SINGLE,
            title = "AI 会话",
            originalPrompt = "找出跳过按钮",
            contextSummary = "快照上下文",
            generation = 1,
            candidateIds = listOf("cand-1"),
            candidates = listOf(
                JsonPrimitive("raw-candidate"),
                JsonObject(mapOf("id" to JsonPrimitive("cand-1"))),
            ),
            feedbackHistory = listOf(JsonObject(mapOf("at" to JsonPrimitive(1)))),
            source = "builtin",
            snapshotId = JsonPrimitive(123),
            controlKey = "control-key",
            appName = "示例应用",
            nodeId = JsonPrimitive(7),
            selectorIndex = JsonPrimitive(0),
            thumbnailUrl = "data:image/png;base64,abc",
            createdAt = 1000L,
            updatedAt = 2000L,
        )
        val offlineItem = InlineRuleTestItem(
            id = "offline-1",
            source = InlineTestSource.OFFLINE_SELECTOR,
            mode = InlineAiMode.SINGLE,
            sourceKey = "source-key",
            title = "stableResourceSemantic",
            summary = "候选摘要",
            app = app,
            status = InlineTestStatus.TESTING,
            canImport = false,
            createdAt = 100L,
            updatedAt = 200L,
            snapshotId = JsonPrimitive(123),
            controlKey = "control-1",
            appName = "示例应用",
            nodeId = JsonPrimitive(7),
            selectorIndex = JsonPrimitive(2),
            thumbnailUrl = "data:image/png;base64,thumb",
            generation = 1,
            importedAt = 300L,
            note = "备注",
        )
        val aiItem = InlineRuleTestItem(
            id = "ai-1",
            source = InlineTestSource.AI_CANDIDATE,
            mode = InlineAiMode.SINGLE,
            sourceKey = "ai-session-1:cand-1:1",
            title = "AI 候选",
            summary = "AI 摘要",
            app = app.copy(id = "com.example.ai"),
            status = InlineTestStatus.VALID,
            canImport = true,
            createdAt = 400L,
            updatedAt = 500L,
            snapshotId = JsonPrimitive("snap-str"),
            aiSessionId = "ai-session-1",
            generation = 1,
        )
        val state = InlineRuleTestingState(
            version = 1,
            items = listOf(offlineItem, aiItem),
            aiSessions = listOf(session),
            updatedAt = 999L,
        )

        val encoded = encodeInlineTestingState(state)
        val decoded = decodeInlineTestingState(encoded)

        assertEquals(state, decoded)
        assertEquals(app, decoded.items.first().app)
        assertEquals(session, decoded.aiSessions.single())
        assertTrue(encoded.contains("\"version\":1"))
    }

    @Test
    fun inlineTestingDecodeToleratesCorruptAndUnknownData() {
        val empty = createEmptyInlineRuleTestingState()
        assertEquals(empty, decodeInlineTestingState(null))
        assertEquals(empty, decodeInlineTestingState(""))
        assertEquals(empty, decodeInlineTestingState("   "))
        assertEquals(empty, decodeInlineTestingState("not json"))
        assertEquals(empty, decodeInlineTestingState("[]"))
        assertEquals(empty, decodeInlineTestingState("{\"version\":2,\"items\":[]}"))
        assertEquals(empty, decodeInlineTestingState("{\"version\":1}"))

        val raw = """
            {
              "version": 1,
              "updatedAt": 321,
              "unknownTopLevel": true,
              "items": [
                {"id":"bad-missing-app","source":"offline-selector","mode":"single","status":"testing"},
                {"id":"bad-status","source":"offline-selector","mode":"single","status":"bogus","app":{"id":"a","groups":[]}},
                {"id":"bad-source","source":"unknown","mode":"single","status":"testing","app":{"id":"a","groups":[]}},
                {
                  "id":"ok","source":"offline-selector","mode":"flow","sourceKey":"k","title":"t","summary":"s",
                  "app":{"id":"com.x","groups":[{"key":0,"name":"g","rules":[{"matches":"TextView[text=\"a\"]"}]}]},
                  "status":"tested","canImport":true,"createdAt":1,"updatedAt":2,"snapshotId":"snap-1",
                  "unknownField":123
                }
              ],
              "aiSessions": [
                {"id":"s1","mode":"single","title":"外部 AI / 测试","unknown":1}
              ]
            }
        """.trimIndent()

        val decoded = decodeInlineTestingState(raw)
        assertEquals(321L, decoded.updatedAt)
        assertEquals(1, decoded.items.size)
        val item = decoded.items.single()
        assertEquals("ok", item.id)
        assertEquals(InlineTestSource.OFFLINE_SELECTOR, item.source)
        assertEquals(InlineAiMode.FLOW, item.mode)
        assertEquals(InlineTestStatus.TESTED, item.status)
        assertTrue(item.canImport)
        assertEquals(JsonPrimitive("snap-1"), item.snapshotId)
        assertEquals(listOf("TextView[text=\"a\"]"), item.app.groups.single().rules.single().matches)

        val session = decoded.aiSessions.single()
        assertEquals("s1", session.id)
        assertEquals("external", session.source)
        assertEquals(0, session.generation)
        assertEquals(emptyList<Any>(), session.candidates)
    }

    @Test
    fun inlineTestingPersistenceDropsFlowAndUnlinkedAiItems() {
        val app = AppRuleDraft(
            id = "com.example.app",
            name = "示例应用",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "开屏广告",
                    rules = listOf(RuleDraft(key = 0, matches = listOf("TextView[id=\"skip\"]"))),
                ),
            ),
        )
        fun item(id: String, source: InlineTestSource, aiSessionId: String? = null) = InlineRuleTestItem(
            id = id,
            source = source,
            mode = InlineAiMode.SINGLE,
            sourceKey = "source-$id",
            title = id,
            summary = "",
            app = app,
            status = InlineTestStatus.TESTING,
            canImport = false,
            createdAt = 1L,
            updatedAt = 2L,
            aiSessionId = aiSessionId,
        )
        val session = InlineAiSession(
            id = "session-1",
            mode = InlineAiMode.SINGLE,
            title = "会话",
            originalPrompt = "",
            contextSummary = "",
        )
        val state = InlineRuleTestingState(
            version = 1,
            items = listOf(
                item("offline", InlineTestSource.OFFLINE_SELECTOR),
                item("linked", InlineTestSource.AI_CANDIDATE, "session-1"),
                item("orphan", InlineTestSource.AI_CANDIDATE, "missing-session"),
                item("flow", InlineTestSource.FLOW),
            ),
            aiSessions = listOf(session),
        )

        val decoded = decodeInlineTestingState(encodeInlineTestingState(state))
        assertEquals(listOf("offline", "linked"), decoded.items.map { it.id })
        assertEquals(listOf("session-1"), decoded.aiSessions.map { it.id })
    }

    @Test
    fun inlineStatusLabelsAndSectionsMatchNativeBadges() {
        assertEquals("测试中", inlineStatusLabel(InlineTestStatus.TESTING))
        assertEquals("已生效", inlineStatusLabel(InlineTestStatus.VALID))
        assertEquals("无效", inlineStatusLabel(InlineTestStatus.INVALID))
        assertEquals("无效", inlineStatusLabel(InlineTestStatus.MISTOUCH))
        assertEquals("无效", inlineStatusLabel(InlineTestStatus.OTHER))
        assertEquals("已结束", inlineStatusLabel(InlineTestStatus.TESTED))
        assertEquals("已结束", inlineStatusLabel(InlineTestStatus.ENDED))
        assertEquals("已结束", inlineStatusLabel(InlineTestStatus.IDLE))

        val app = AppRuleDraft(id = "com.example.app")
        fun item(id: String, status: InlineTestStatus, updatedAt: Long) = InlineRuleTestItem(
            id = id,
            source = InlineTestSource.OFFLINE_SELECTOR,
            mode = InlineAiMode.SINGLE,
            sourceKey = "source-$id",
            title = id,
            summary = "",
            app = app,
            status = status,
            canImport = status == InlineTestStatus.VALID || status == InlineTestStatus.TESTED,
            createdAt = 1L,
            updatedAt = updatedAt,
        )
        val sections = splitInlineTestingItems(
            listOf(
                item("old-active", InlineTestStatus.TESTING, 10L),
                item("finished-old", InlineTestStatus.ENDED, 20L),
                item("new-active", InlineTestStatus.TESTING, 30L),
                item("finished-new", InlineTestStatus.VALID, 40L),
            ),
        )
        assertEquals(listOf("new-active", "old-active"), sections.active.map { it.id })
        assertEquals(listOf("finished-new", "finished-old"), sections.finished.map { it.id })
    }

    @Test
    fun inlineTestingStateTransitionsAndSubscriptionFollowDomainRules() {
        val app = AppRuleDraft(
            id = "com.example.app",
            name = "示例应用",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "开屏广告",
                    action = "click",
                    rules = listOf(RuleDraft(key = 0, matches = listOf("TextView[id=\"skip\"]"), action = "click")),
                ),
            ),
        )
        fun input(sourceKey: String, controlKey: String, summary: String) = StartOfflineCandidateInput(
            mode = InlineAiMode.SINGLE,
            sourceKey = sourceKey,
            title = "候选",
            summary = summary,
            app = app,
            snapshotId = JsonPrimitive(42),
            controlKey = controlKey,
            appName = "示例应用",
            nodeId = JsonPrimitive(7),
            selectorIndex = JsonPrimitive(0),
        )

        var state = startOfflineCandidateTest(createEmptyInlineRuleTestingState(), input("src-a", "ctrl", "A"))
        val first = state.items.single()
        assertEquals("offline-selector|single|42|ctrl|src-a", first.id)
        assertEquals(InlineTestStatus.TESTING, first.status)
        assertFalse(first.canImport)

        val draft = buildActiveTestSubscription(state)
        assertEquals(1, draft.apps.size)
        assertEquals(1, summarizeTestSubscription(draft).groupCount)
        assertEquals(1, summarizeTestSubscription(draft).ruleCount)
        val payload = exportRawSubscriptionJson(draft)
        assertTrue(payload.contains("GKD Rule Studio 测试订阅"))
        assertTrue(payload.contains("com.example.app"))

        state = markInlineTestItemResult(state, first.id, InlineTestStatus.VALID)
        assertEquals(InlineTestStatus.VALID, state.items.single().status)
        assertTrue(state.items.single().canImport)
        assertEquals(0, buildActiveTestSubscription(state).apps.size)

        state = restartInlineTestItem(state, first.id)
        assertEquals(InlineTestStatus.TESTING, state.items.single().status)
        assertFalse(state.items.single().canImport)
        assertEquals(1, buildActiveTestSubscription(state).apps.size)

        state = startOfflineCandidateTest(state, input("src-b", "ctrl", "B"))
        assertEquals(2, state.items.size)
        val superseded = state.items.first { it.sourceKey == "src-a" }
        val active = state.items.first { it.sourceKey == "src-b" }
        assertEquals(InlineTestStatus.TESTED, superseded.status)
        assertTrue(superseded.canImport)
        assertEquals(InlineTestStatus.TESTING, active.status)
        assertEquals(1, buildActiveTestSubscription(state).apps.size)

        state = endAllInlineTests(state)
        assertTrue(state.items.all { it.status == InlineTestStatus.TESTED && it.canImport })
        assertEquals(0, buildActiveTestSubscription(state).apps.size)

        state = restartInlineTestItem(state, active.id)
        state = clearFinishedInlineTestItems(state)
        assertEquals(listOf(active.id), state.items.map { it.id })
        assertEquals(InlineTestStatus.TESTING, state.items.single().status)

        state = deleteInlineTestItem(state, active.id, now = 5000L)
        assertTrue(state.items.isEmpty())
        assertEquals(5000L, state.updatedAt)
        val unchangedItems = deleteInlineTestItem(state, "missing-id", now = 6000L)
        assertTrue(unchangedItems.items.isEmpty())
        assertEquals(6000L, unchangedItems.updatedAt)
    }

    @Test
    fun snapshotNameHelpersRenameClearAndRemoveOnlyDeletedIds() {
        val names = mapOf(1L to "旧名", 2L to "保留")

        val renamed = applySnapshotRename(names, 1L, "  新名  ")
        assertEquals(mapOf(1L to "新名", 2L to "保留"), renamed)

        val cleared = applySnapshotRename(renamed, 1L, "   ")
        assertEquals(mapOf(2L to "保留"), cleared)
        assertEquals(emptyMap<Long, String>(), applySnapshotRename(emptyMap(), 9L, ""))

        assertEquals(mapOf(1L to "新名"), removeSnapshotNames(renamed, setOf(2L)))
        assertSame(renamed, removeSnapshotNames(renamed, emptySet()))
        assertEquals(renamed, removeSnapshotNames(renamed, setOf(99L)))
    }
}
