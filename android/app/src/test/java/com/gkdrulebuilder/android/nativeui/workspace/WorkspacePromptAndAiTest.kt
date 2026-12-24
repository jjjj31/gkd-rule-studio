package com.gkdrulebuilder.android.nativeui.workspace

import android.content.SharedPreferences
import com.gkdrulebuilder.android.ai.AiAutoTunePatch
import com.gkdrulebuilder.android.ai.AiHttpRawResponse
import com.gkdrulebuilder.android.ai.AiHttpService
import com.gkdrulebuilder.android.ai.AiHttpTransport
import com.gkdrulebuilder.android.ai.AiProfileStore
import com.gkdrulebuilder.android.ai.createAiProfile
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiThinkingLevel
import com.gkdrulebuilder.android.domain.ai.AiVerificationFailureCode
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.ai.FewShotContext
import com.gkdrulebuilder.android.domain.ai.FewShotHit
import com.gkdrulebuilder.android.domain.ai.FewShotNodeBrief
import com.gkdrulebuilder.android.domain.ai.FewShotRecord
import com.gkdrulebuilder.android.domain.ai.FewShotSelectorShape
import com.gkdrulebuilder.android.domain.ai.FewShotTarget
import com.gkdrulebuilder.android.domain.ai.parseAiCandidates
import com.gkdrulebuilder.android.domain.ai.repairAiCandidate
import com.gkdrulebuilder.android.domain.ai.rerankAiCandidates
import com.gkdrulebuilder.android.domain.ai.verifyAiCandidates
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.SnapshotAppInfo
import com.gkdrulebuilder.android.domain.core.SnapshotNode
import com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickExistingNode
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspacePromptAndAiTest {
    @Test
    fun clickHelpPromptIncludesSnapshotContextAndClickContractWithoutSwipeContract() {
        val snapshot = promptTestSnapshot()
        val picked = snapshot.nodeById.getValue(2)
        val pick = pickExistingNode(snapshot, picked)
        val settings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot)
        val scenario = workspaceScenarioInfo(DEFAULT_CLICK_SCENE_PRESET.id)
        val extra = snapshot.nodeById.getValue(1)
        val fewShot = promptTestFewShotHit()

        val prompt = buildSingleHelpPrompt(
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = settings,
            extraFeatureNodes = listOf(extra),
            fewShotHits = listOf(fewShot),
            scenario = scenario,
        )

        assertTrue(prompt.contains("appId: com.demo.prompt"))
        assertTrue(prompt.contains("appName: Demo Prompt"))
        assertTrue(prompt.contains("activityId: com.demo.prompt.ui.SplashActivity"))
        assertTrue(prompt.contains("1080x2400"))
        assertTrue(prompt.contains("#2"))
        assertTrue(prompt.contains("跳过"))
        assertTrue(prompt.contains("tv_ad_skip"))
        assertTrue(prompt.contains("视觉摞"))
        assertTrue(prompt.contains("联合特征"))
        assertTrue(prompt.contains("会员限时特惠"))
        assertTrue(prompt.contains("相似历史案例"))
        assertTrue(prompt.contains("示例阅读"))
        assertTrue(prompt.contains("[vid=\"skip_btn\"][clickable=true]"))
        assertTrue(prompt.contains(AI_RULE_OUTPUT_CONTRACT))
        assertTrue(prompt.contains("字段类型硬约束"))
        assertFalse(prompt.contains(AI_SWIPE_RULE_CONTRACT))
        assertFalse(prompt.contains("GKD v1.13+ 滑动规则硬约束"))
        scenario?.let { assertTrue(prompt.contains(it.label)) }

        val withoutExplicitFewShot = buildSingleHelpPrompt(
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = settings,
            extraFeatureNodes = emptyList(),
            fewShotHits = null,
            scenario = scenario,
        )
        assertTrue(withoutExplicitFewShot.contains("appId: com.demo.prompt"))
        assertTrue(withoutExplicitFewShot.contains(AI_RULE_OUTPUT_CONTRACT))
        assertFalse(withoutExplicitFewShot.contains(AI_SWIPE_RULE_CONTRACT))
    }

    @Test
    fun swipeHelpPromptAutoInjectsSwipeContractTrajectoryAndFewShotLines() {
        val snapshot = promptTestSnapshot()
        val picked = snapshot.nodeById.getValue(2)
        val pick = pickExistingNode(snapshot, picked)
        val settings = DEFAULT_SWIPE_SCENE_PRESET.build(snapshot).copy(
            activityIds = snapshot.activityId.orEmpty(),
        )
        val scenario = workspaceScenarioInfo(DEFAULT_SWIPE_SCENE_PRESET.id)

        val prompt = buildSingleHelpPrompt(
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = settings,
            extraFeatureNodes = emptyList(),
            fewShotHits = null,
            scenario = scenario,
        )

        assertTrue(prompt.contains(AI_RULE_OUTPUT_CONTRACT))
        assertTrue(prompt.contains(AI_SWIPE_RULE_CONTRACT))
        assertTrue(prompt.contains("GKD v1.13+ 滑动规则硬约束"))
        assertTrue(prompt.contains("滑动历史范例") || prompt.contains("相似历史案例"))
        assertTrue(prompt.contains("用户当前滑动轨迹参考"))
        assertTrue(prompt.contains("基准"))
        assertTrue(prompt.contains("轨迹摘要"))
        assertTrue(prompt.contains("start:"))
        assertTrue(prompt.contains("duration:"))
        assertTrue(prompt.contains("swipeArg"))
        assertTrue(prompt.contains("visibleToUser=true"))
    }

    @Test
    fun flowHelpPromptIncludesAllStepsPreKeysScenarioAndSwipeContract() {
        val snapA = promptTestSnapshot(
            id = 501L,
            activityId = "com.demo.prompt.ui.SplashActivity",
        )
        val snapB = promptTestSnapshot(
            id = 502L,
            activityId = "com.demo.prompt.ui.FeedActivity",
        )
        val baseSteps = createFlowWorkspaceSteps(listOf(snapA, snapB))
        val steps = baseSteps.mapIndexed { index, base ->
            val snapshot = if (index == 0) snapA else snapB
            val pick = pickExistingNode(snapshot, snapshot.nodeById.getValue(2))
            val preset = if (index == 0) DEFAULT_CLICK_SCENE_PRESET else DEFAULT_SWIPE_SCENE_PRESET
            val prepared = applyStepScenarioPreset(
                base.copy(
                    snapshot = snapshot,
                    pickResult = pick,
                    title = if (index == 0) "第 1 步 跳过开屏" else "第 2 步 信息流上滑",
                    note = if (index == 0) "关闭开屏广告" else "上滑广告卡片",
                ),
                preset,
            )
            if (index == 0) prepared else prepared.copy(preKeys = listOf(1))
        }

        val prompt = buildFlowHelpPrompt(
            flowName = "两步跳过广告",
            flowDesc = "先关开屏再滑走信息流广告",
            steps = steps,
        )

        assertTrue(prompt.contains("flowName: 两步跳过广告"))
        assertTrue(prompt.contains("flowDesc: 先关开屏再滑走信息流广告"))
        assertTrue(prompt.contains("appIds: com.demo.prompt"))
        assertTrue(prompt.contains("stepCount: 2"))
        assertTrue(prompt.contains("步骤 1：第 1 步 跳过开屏"))
        assertTrue(prompt.contains("步骤 2：第 2 步 信息流上滑"))
        assertTrue(prompt.contains("note: 关闭开屏广告"))
        assertTrue(prompt.contains("note: 上滑广告卡片"))
        assertTrue(prompt.contains("preKeys: 无(第 1 步)"))
        assertTrue(prompt.contains("preKeys: [1]"))
        assertTrue(prompt.contains("com.demo.prompt.ui.FeedActivity"))
        assertTrue(prompt.contains("tv_ad_skip"))
        assertTrue(prompt.contains("当前步骤节点树摘要"))
        assertTrue(prompt.contains(AI_RULE_OUTPUT_CONTRACT))
        assertTrue(prompt.contains(AI_SWIPE_RULE_CONTRACT))
        assertTrue(prompt.contains("swipeArg"))
    }

    @Test
    fun externalAiReplyRunsParseRepairVerifyRerankClosureAndBuildsStaticDiagnostic() {
        val snapshot = promptTestSnapshot()
        val picked = snapshot.nodeById.getValue(2)
        val reply = """
            处理说明：下面给出 3 个测试版，请根据本地静态校验结果取舍。
            ```json5
            {
              // 外部 AI 回复：含注释、单引号、尾逗号
              candidates: [
                {
                  id: 'candidate-a',
                  title: '测试版 A',
                  summary: '业务文案锚点配合 vid 跳过按钮',
                  risk: '若弹窗文案变化可能失配',
                  app: {
                    id: 'com.demo.prompt',
                    name: 'Demo Prompt',
                    groups: [{
                      key: 0,
                      name: '开屏广告',
                      matchTime: 10000,
                      actionMaximum: 1,
                      resetMatch: 'app',
                      rules: [{
                        key: 0,
                        matches: ['[text="会员限时特惠"]', '[clickable=true][vid="tv_ad_skip"]'],
                        activityIds: ['com.demo.prompt.ui.SplashActivity'],
                        fastQuery: true,
                      }],
                    }],
                  },
                },
                {
                  id: 'candidate-b',
                  title: '测试版 B',
                  summary: '误把 vid 写进 id 属性',
                  risk: '若 id/vid 混淆会被修复',
                  app: {
                    id: 'com.demo.prompt',
                    name: 'Demo Prompt',
                    groups: [{
                      key: 0,
                      name: '开屏广告',
                      matchTime: 10000,
                      actionMaximum: 1,
                      resetMatch: 'app',
                      rules: [{
                        key: 0,
                        matches: ['[id="tv_ad_skip"]'],
                        activityIds: ['com.demo.prompt.ui.SplashActivity'],
                        fastQuery: true,
                      }],
                    }],
                  },
                },
                {
                  id: 'candidate-c',
                  title: '测试版 C',
                  summary: '不存在的按钮文案',
                  risk: '可能 0 命中',
                  app: {
                    id: 'com.demo.prompt',
                    name: 'Demo Prompt',
                    groups: [{
                      key: 0,
                      name: '开屏广告',
                      matchTime: 10000,
                      actionMaximum: 1,
                      resetMatch: 'app',
                      rules: [{
                        key: 0,
                        matches: ['[text="不存在的按钮"]'],
                        activityIds: ['com.demo.prompt.ui.SplashActivity'],
                      }],
                    }],
                  },
                },
              ],
            }
            ```
        """.trimIndent()

        val parsed = parseAiCandidates(reply)
        assertEquals(3, parsed.size)
        assertEquals(listOf("candidate-a", "candidate-b", "candidate-c"), parsed.map { it.id })

        val repairs = parsed.map { repairAiCandidate(it, snapshot, picked) }
        val repairedCandidates = repairs.map { it.candidate }
        assertEquals(2, repairs.count { it.repaired })
        val candidateA = repairs.first { it.candidate.id == "candidate-a" }
        assertTrue(candidateA.repaired)
        assertTrue(candidateA.changes.any { it.contains("fastQuery") })
        assertTrue(candidateA.changes.any { it.contains("matchRoot") })
        val candidateB = repairs.first { it.candidate.id == "candidate-b" }
        assertTrue(candidateB.repaired)
        assertTrue(candidateB.changes.any { it.contains("id=") })
        val candidateBSelectors = collectAiCandidateSelectors(candidateB.candidate)
        assertTrue(candidateBSelectors.any { it.contains("[vid=\"tv_ad_skip\"]") })

        // 显式调用 verify + rerank，确保四个 domain.ai 函数都被真实覆盖。
        val verifications = verifyAiCandidates(snapshot, repairedCandidates, picked)
        val verificationById = verifications.associateBy { it.candidateId }
        assertEquals(AiVerificationStatus.PASS, verificationById.getValue("candidate-a").status)
        assertEquals(AiVerificationStatus.PASS, verificationById.getValue("candidate-b").status)
        val verificationC = verificationById.getValue("candidate-c")
        assertEquals(AiVerificationStatus.FAIL, verificationC.status)
        assertTrue(verificationC.failureCodes.contains(AiVerificationFailureCode.ZERO_HIT))

        val reranked = rerankAiCandidates(snapshot, repairedCandidates, picked)
        assertEquals(3, reranked.rankedCandidates.size)
        assertTrue(reranked.bestPassed)
        assertEquals("candidate-c", reranked.rankedCandidates.last().id)

        val analyzed = WorkspaceAiCandidateAnalyzer.analyzeRawReply(
            snapshot = snapshot,
            pickedNode = picked,
            rawReply = reply,
        )
        assertEquals(3, analyzed.results.size)
        assertEquals(2, analyzed.repairedCount)
        assertTrue(analyzed.bestPassed)
        assertTrue(analyzed.hasStaticFailure)
        assertEquals("candidate-c", analyzed.results.last().candidate.id)
        assertTrue(analyzed.results.take(2).all { it.verification?.status == AiVerificationStatus.PASS })
        assertTrue(analyzed.results.take(2).any { it.candidate.id == "candidate-a" })
        assertTrue(analyzed.results.take(2).any { it.candidate.id == "candidate-b" })

        val resultA = analyzed.results.first { it.candidate.id == "candidate-a" }
        assertTrue(resultA.repaired)
        assertTrue(resultA.repairChanges.any { it.contains("fastQuery") })
        assertTrue(resultA.hitNodeIds.contains(2))
        assertTrue("上下文锚点节点应出现在支持节点中", resultA.supportNodeIds.contains(1))
        val resultC = analyzed.results.last()
        assertEquals(AiVerificationStatus.FAIL, resultC.verification?.status)
        assertTrue(resultC.verification?.failureCodes?.contains(AiVerificationFailureCode.ZERO_HIT) == true)

        val staticFailurePrompt = analyzed.staticFailurePrompt
        assertNotNull(staticFailurePrompt)
        val promptText = staticFailurePrompt.orEmpty()
        assertTrue(promptText.contains("测试版 C"))
        assertTrue(promptText.contains("candidate-c"))
        assertTrue(promptText.contains("0 命中"))
        assertTrue(promptText.contains("json5"))
        assertTrue(promptText.contains("candidates"))

        val regeneratedPrompt = buildExternalStaticFailurePrompt(
            candidates = repairedCandidates,
            verifications = verifications,
            snapshot = snapshot,
            pickedNode = picked,
        )
        assertTrue(regeneratedPrompt.contains("测试版 C (candidate-c)"))
        assertTrue(regeneratedPrompt.contains("0 命中"))
    }

    @Test
    fun externalFeedbackPromptSupportsSwipeAdjustmentsAndMistouchReplacement() {
        val swipeCandidate = parseAiCandidates(
            """
            {
              candidates: [{
                id: 'candidate-swipe',
                title: '测试版 S',
                summary: '短视频按屏幕上滑',
                risk: '可能滑不动',
                app: {
                  id: 'com.demo.prompt',
                  name: 'Demo Prompt',
                  groups: [{
                    key: 0,
                    name: '短视频自动上滑',
                    actionDelay: 200,
                    actionCd: 1200,
                    rules: [{
                      key: 0,
                      matches: ['[text="广告"][visibleToUser=true]'],
                      action: 'swipe',
                      swipeArg: {
                        start: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.72' },
                        end: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.28' },
                        duration: 280,
                      },
                    }],
                  }],
                },
              }]
            }
            """.trimIndent(),
        ).first()
        val swipeOption = WORKSPACE_SWIPE_FEEDBACK_OPTIONS.first { it.value == "swipe-too-short" }
        val swipePrompt = buildExternalFeedbackPrompt(
            listOf(
                WorkspaceFeedbackItem(
                    candidate = swipeCandidate,
                    option = swipeOption,
                    note = "只移动了一点就回弹",
                    flowMode = false,
                    snapshotId = 501L,
                ),
            ),
        )
        assertTrue(swipePrompt.contains("测试版 S"))
        assertTrue(swipePrompt.contains("滑动偏短"))
        assertTrue(swipePrompt.contains("滑动手势参数"))
        assertTrue(swipePrompt.contains("swipeArg"))
        assertTrue(swipePrompt.contains("testing feedback (structured)"))
        assertTrue(swipePrompt.contains("candidates"))
        assertTrue(swipePrompt.contains("允许保留已验证命中的 matches 触发选择器"))
        assertTrue(swipePrompt.contains("只移动了一点就回弹"))

        val clickCandidate = parseAiCandidates(
            """
            {
              candidates: [{
                id: 'candidate-click',
                title: '测试版 C',
                summary: '点击跳过按钮',
                risk: '可能误触',
                app: {
                  id: 'com.demo.prompt',
                  name: 'Demo Prompt',
                  groups: [{
                    key: 0,
                    name: '开屏广告',
                    rules: [{
                      key: 0,
                      matches: ['[vid="tv_ad_skip"][clickable=true]'],
                    }],
                  }],
                },
              }]
            }
            """.trimIndent(),
        ).first()
        val mistouchOption = WORKSPACE_CLICK_FEEDBACK_OPTIONS.first { it.value == "mistouch" }
        val clickPrompt = buildExternalFeedbackPrompt(
            listOf(
                WorkspaceFeedbackItem(
                    candidate = clickCandidate,
                    option = mistouchOption,
                    note = "直接打开了广告落地页",
                ),
            ),
        )
        assertTrue(clickPrompt.contains("测试版 C"))
        assertTrue(clickPrompt.contains("误触广告"))
        assertTrue(clickPrompt.contains("replace-selector"))
        assertTrue(clickPrompt.contains("严禁重复前面轮次已被证实失败的 selector"))
        assertFalse(clickPrompt.contains("允许保留已验证命中的 matches 触发选择器"))
    }

    @Test
    fun aiSessionStoreSupportsCreateSwitchDeleteFeedbackAndKeepsCandidatesIsolated() {
        val store1 = WorkspaceAiSessionStore().createSession(
            mode = WorkspaceMode.SINGLE,
            snapshotId = 501L,
            controlKey = "501|2",
            contextSummary = "Demo Prompt · 节点 #2 跳过",
            originalPrompt = "prompt-1",
            title = "会话一",
            appName = "Demo Prompt",
            nodeId = 2,
            now = 100L,
        )
        assertEquals(1, store1.sessions.size)
        val session1 = store1.activeSession ?: error("应创建首个会话")
        assertEquals("ai-session-1", session1.id)
        assertEquals("会话一", session1.title)
        assertEquals(WorkspaceMode.SINGLE, session1.mode)
        assertEquals("prompt-1", session1.originalPrompt)

        val store2 = store1.createSession(
            mode = WorkspaceMode.FLOW,
            snapshotId = 502L,
            controlKey = "flow:501,502",
            contextSummary = "两步流程",
            originalPrompt = "prompt-2",
            now = 200L,
        )
        assertEquals(2, store2.sessions.size)
        val session2 = store2.activeSession ?: error("应切换到新会话")
        assertEquals("ai-session-2", session2.id)
        assertEquals("AI 会话 2", session2.title)
        assertEquals(WorkspaceMode.FLOW, session2.mode)

        val results2 = listOf(
            promptTestResult("candidate-2a", "[text=\"A\"]"),
            promptTestResult("candidate-2b", "[text=\"B\"]"),
        )
        val storeWithResults2 = store2.setResults(
            sessionId = session2.id,
            results = results2,
            rawResponse = "raw-response-2",
            staticFailurePrompt = "diag-2",
            now = 300L,
        )
        val updated2 = storeWithResults2.activeSession ?: error("会话 2 应存在")
        assertEquals(1, updated2.generation)
        assertEquals(listOf("candidate-2a", "candidate-2b"), updated2.results.map { it.candidate.id })
        assertEquals("candidate-2a", updated2.selectedCandidateId)
        assertEquals("raw-response-2", updated2.lastRawResponse)
        assertEquals("diag-2", updated2.staticFailurePrompt)

        val switched = storeWithResults2.selectSession("ai-session-1")
        assertEquals("ai-session-1", switched.activeSessionId)
        val switchedActive = switched.activeSession ?: error("应切回会话 1")
        assertEquals(0, switchedActive.generation)
        assertTrue(switchedActive.results.isEmpty())
        assertEquals(2, switched.sessions.first { it.id == "ai-session-2" }.results.size)

        val storeWithResults1 = switched.setResults(
            sessionId = "ai-session-1",
            results = listOf(promptTestResult("candidate-1a", "[text=\"C\"]")),
            rawResponse = "raw-response-1",
            staticFailurePrompt = null,
            now = 400L,
        )
        assertEquals(
            listOf("candidate-1a"),
            storeWithResults1.activeSession?.results?.map { it.candidate.id },
        )
        assertEquals(
            listOf("candidate-2a", "candidate-2b"),
            storeWithResults1.sessions.first { it.id == "ai-session-2" }.results.map { it.candidate.id },
        )

        val withFeedback = storeWithResults1.appendFeedback(
            sessionId = "ai-session-1",
            round = WorkspaceAiFeedbackRound(
                generation = 2,
                summary = "第 1 轮反馈：测试版 A=未触发",
                createdAt = 500L,
            ),
        )
        val session1AfterFeedback = withFeedback.sessions.first { it.id == "ai-session-1" }
        assertEquals(1, session1AfterFeedback.feedbackHistory.size)
        assertEquals(2, session1AfterFeedback.feedbackHistory.first().generation)
        assertEquals(500L, session1AfterFeedback.updatedAt)

        val afterDeleteNonActive = withFeedback.deleteSession("ai-session-2")
        assertEquals(listOf("ai-session-1"), afterDeleteNonActive.sessions.map { it.id })
        assertEquals("ai-session-1", afterDeleteNonActive.activeSessionId)

        val replay = storeWithResults1.selectSession("ai-session-1")
        val afterDeleteActive = replay.deleteSession("ai-session-1")
        assertEquals(1, afterDeleteActive.sessions.size)
        assertEquals("ai-session-2", afterDeleteActive.activeSessionId)
        assertEquals(
            listOf("candidate-2a", "candidate-2b"),
            afterDeleteActive.activeSession?.results?.map { it.candidate.id },
        )

        val afterDeleteAll = afterDeleteActive.deleteSession("ai-session-2")
        assertTrue(afterDeleteAll.sessions.isEmpty())
        assertNull(afterDeleteAll.activeSessionId)
        assertNull(afterDeleteAll.activeSession)

        val selected = storeWithResults2.selectCandidate("ai-session-2", "candidate-2b")
        assertEquals("candidate-2b", selected.activeSession?.selectedCandidateId)
        assertEquals(
            "candidate-2a",
            storeWithResults2.selectCandidate("ai-session-2", "missing-id").activeSession?.selectedCandidateId,
        )
    }

    @Test
    fun workspaceTabsExposeFiveTabsAndAvoidStepsInSingleMode() {
        assertEquals(
            listOf("场景", "候选", "Prompt", "步骤", "AI"),
            WorkspaceTab.entries.map { it.label },
        )
        assertEquals(WorkspaceTab.PROMPT, resolveTabForMode(WorkspaceMode.SINGLE, WorkspaceTab.STEPS))
        assertEquals(WorkspaceTab.STEPS, resolveTabForMode(WorkspaceMode.FLOW, WorkspaceTab.STEPS))
        assertEquals(WorkspaceTab.PROMPT, resolveTabForMode(WorkspaceMode.SINGLE, WorkspaceTab.PROMPT))
        assertEquals(WorkspaceTab.PROMPT, resolveTabForMode(WorkspaceMode.FLOW, WorkspaceTab.PROMPT))
        assertEquals(WorkspaceTab.AI, resolveTabForMode(WorkspaceMode.SINGLE, WorkspaceTab.AI))
        assertEquals(WorkspaceTab.AI, resolveTabForMode(WorkspaceMode.FLOW, WorkspaceTab.AI))
        assertEquals(WorkspaceTab.SCENE, resolveTabForMode(WorkspaceMode.SINGLE, WorkspaceTab.SCENE))
    }

    @Test
    fun workspaceAiConfigParsesProfilesLegacyFallbackAndRequestBody() {
        val profilesJson = """
            {
              "activeId": "p2",
              "profiles": [
                {
                  "id": "p1",
                  "name": "旧档案",
                  "config": {"baseURL": "https://a.example/v1", "apiKey": "key1", "model": "m1"}
                },
                {
                  "id": "p2",
                  "name": "主力档案",
                  "config": {
                    "baseURL": "https://b.example/v1/",
                    "apiKey": "key2",
                    "model": "gpt-test",
                    "temperature": 0.4,
                    "timeoutMs": 90000,
                    "thinkingLevel": "low",
                    "maxTokens": 8192,
                    "maxTokensCeiling": 4096,
                    "maxTokensField": "max_completion_tokens",
                    "thinkingUnsupported": true
                  }
                }
              ]
            }
        """.trimIndent()
        val snapshot = parseWorkspaceAiConfig(profilesJson, null)
        assertTrue(snapshot.isConfigured)
        assertEquals("主力档案", snapshot.profileName)
        assertEquals(2, snapshot.profileCount)
        assertEquals("https://b.example/v1", snapshot.config.baseURL)
        assertEquals("key2", snapshot.config.apiKey)
        assertEquals("gpt-test", snapshot.config.model)
        assertEquals(0.4, snapshot.config.temperature, 0.0001)
        assertEquals(90000, snapshot.config.timeoutMs)
        assertEquals(8192, snapshot.config.maxTokens)
        assertEquals(4096, snapshot.config.maxTokensCeiling)
        assertEquals("max_completion_tokens", snapshot.config.maxTokensField.wire)
        assertTrue(snapshot.config.thinkingUnsupported)

        val legacy = parseWorkspaceAiConfig(
            rawProfiles = null,
            rawConfig = """{"baseURL":"https://legacy.example/v1","apiKey":"legacy-key","model":"legacy-model"}""",
        )
        assertTrue(legacy.isConfigured)
        assertEquals(1, legacy.profileCount)
        assertEquals("legacy-model", legacy.config.model)
        assertEquals("https://legacy.example/v1", legacy.config.baseURL)

        val missingActive = parseWorkspaceAiConfig(
            """{"activeId":"missing","profiles":[{"id":"p1","name":"档案一","config":{"baseURL":"https://a.example/v1","apiKey":"k1","model":"m1"}}]}""",
            null,
        )
        assertEquals("档案一", missingActive.profileName)
        assertEquals("m1", missingActive.config.model)

        val unavailable = parseWorkspaceAiConfig("{broken-json", "{also-broken")
        assertFalse(unavailable.isConfigured)
        assertEquals(0, unavailable.profileCount)

        val requestBody = buildWorkspaceAiRequestBody(
            snapshot.config,
            AiGenerateRequest(
                config = snapshot.config,
                systemPrompt = "SYS-PROMPT",
                userPrompt = "USER-PROMPT",
                mode = WorkspaceMode.SINGLE,
                history = listOf(
                    WorkspaceAiMessage("user", "previous-user"),
                    WorkspaceAiMessage("assistant", "previous-assistant"),
                    WorkspaceAiMessage("assistant", "   "),
                ),
            ),
        )
        assertEquals("gpt-test", (requestBody["model"] as JsonPrimitive).content)
        assertEquals(4096, (requestBody["max_completion_tokens"] as JsonPrimitive).content.toInt())
        assertNull(requestBody["max_tokens"])
        assertNull(requestBody["reasoning_effort"])
        val messages = requestBody["messages"] as JsonArray
        assertEquals(
            listOf("system", "user", "assistant", "user"),
            messages.map { ((it as JsonObject)["role"] as JsonPrimitive).content },
        )
        assertEquals(
            "SYS-PROMPT",
            ((messages.first() as JsonObject)["content"] as JsonPrimitive).content,
        )
        assertEquals(
            "USER-PROMPT",
            ((messages.last() as JsonObject)["content"] as JsonPrimitive).content,
        )

        val redacted = redactWorkspaceAiSecret(
            "HTTP 401 Authorization: Bearer key2; key leaked key2 sk-abcdef123456",
            snapshot.config.apiKey,
        )
        assertFalse(redacted.contains("key2"))
        assertFalse(redacted.contains("sk-abcdef123456"))
        assertTrue(redacted.contains("***"))
    }

    @Test
    fun workspaceAiAutoRepairRunsSingleSilentRoundAndMergesDedupedCandidates() = runTest {
        val snapshot = promptTestSnapshot()
        val picked = snapshot.nodeById.getValue(2)
        val requests = mutableListOf<AiGenerateRequest>()
        val logs = mutableListOf<String>()
        val firstReply = workspaceTestCandidatesReply(
            listOf("candidate-bad" to listOf("[text=\"不存在的按钮\"]")),
        )
        val repairSelectors = listOf("[text=\"会员限时特惠\"]", "[clickable=true][vid=\"tv_ad_skip\"]")
        val repairReply = workspaceTestCandidatesReply(
            listOf(
                "candidate-good-a" to repairSelectors,
                "candidate-good-b" to repairSelectors,
            ),
        )
        val bridge = WorkspaceAiRequestBridge { request ->
            requests.add(request)
            if (requests.size == 1) firstReply else repairReply
        }
        val config = AiModelConfig(
            baseURL = "https://api.example.com/v1",
            apiKey = "sk-workspace-test-key",
            model = "test-model",
        )

        val run = executeWorkspaceAiWithAutoRepair(
            snapshot = snapshot,
            pickedNode = picked,
            mode = WorkspaceMode.SINGLE,
            systemPrompt = "SYS",
            originalPrompt = "ORIGINAL-PROMPT",
            initialUserPrompt = "INITIAL-USER",
            initialConfig = config,
            bridge = bridge,
            imageUrl = "data:image/jpeg;base64,AAAA",
            maxRepairRounds = 1,
            onLog = { logs.add(it) },
        )

        assertEquals(2, requests.size)
        val repairRequest = requests[1]
        assertEquals("SYS", repairRequest.systemPrompt)
        assertTrue(repairRequest.userPrompt.contains("上一轮候选未能直接通过本地静态快照验靶"))
        assertTrue(repairRequest.userPrompt.contains("0 命中"))
        assertTrue(repairRequest.userPrompt.contains("ORIGINAL-PROMPT"))
        assertNull(repairRequest.imageUrl)
        assertEquals("data:image/jpeg;base64,AAAA", requests[0].imageUrl)

        assertTrue(run.autoRepair.triggered)
        assertTrue(run.autoRepair.succeeded)
        assertEquals(1, run.autoRepair.addedCandidateCount)
        assertTrue(run.autoRepair.reasons.any { it.contains("0 命中") })
        assertTrue(run.analyzed.bestPassed)
        assertEquals(2, run.analyzed.results.size)
        assertTrue(run.analyzed.results.any { it.verification?.status == AiVerificationStatus.PASS })
        assertEquals(repairReply, run.rawResponse)
        assertTrue(logs.any { it.startsWith("auto-repair:start round=1") })
        assertTrue(logs.any { it.startsWith("auto-repair:done round=1") })
    }

    @Test
    fun workspaceAiAutoTunePatchIsReportedAndPersistedToProfileStore() = runTest {
        val snapshot = promptTestSnapshot()
        val picked = snapshot.nodeById.getValue(2)
        val reply = workspaceTestCandidatesReply(
            listOf(
                "candidate-good" to listOf(
                    "[text=\"会员限时特惠\"]",
                    "[clickable=true][vid=\"tv_ad_skip\"]",
                ),
            ),
        )
        val capturedBodies = mutableListOf<String>()
        val transport = AiHttpTransport { request ->
            capturedBodies.add(request.body.orEmpty())
            if (capturedBodies.size == 1) {
                AiHttpRawResponse(
                    status = 400,
                    body = """{"error":{"message":"Unknown parameter: reasoning_effort"}}""",
                )
            } else {
                AiHttpRawResponse(status = 200, body = workspaceTestCompletionResponse(reply))
            }
        }
        val config = AiModelConfig(
            baseURL = "https://api.example.com/v1",
            apiKey = "sk-workspace-autotune-key",
            model = "gemini-2.5-flash",
            thinkingLevel = AiThinkingLevel.HIGH,
        )
        val patches = mutableListOf<AiAutoTunePatch>()

        val run = executeWorkspaceAiWithAutoRepair(
            snapshot = snapshot,
            pickedNode = picked,
            mode = WorkspaceMode.SINGLE,
            systemPrompt = "SYS",
            originalPrompt = "ORIGINAL",
            initialUserPrompt = "INITIAL",
            initialConfig = config,
            bridge = WorkspaceHttpAiRequestBridge(AiHttpService(transport)),
            onAutoTunePatch = { patches.add(it) },
        )

        assertEquals(2, capturedBodies.size)
        assertTrue(capturedBodies[0].contains("reasoning_effort"))
        assertFalse(capturedBodies[1].contains("reasoning_effort"))
        assertTrue(run.adjustmentApplied)
        assertEquals(1, patches.size)
        assertEquals(true, patches.single().thinkingUnsupported)
        assertTrue(run.analyzed.bestPassed)
        assertFalse(run.autoRepair.triggered)

        val prefs = WorkspaceFakeSharedPreferences()
        val store = AiProfileStore(prefs)
        store.upsertProfile(
            createAiProfile(config = config, name = "主力模型", id = "profile-main"),
        )
        val gateway = StoreWorkspaceAiProfileGateway(store)
        val selection = gateway.loadSelection() ?: error("应能读取当前激活配置")
        assertEquals("主力模型", selection.profileName)
        assertEquals("gemini-2.5-flash", selection.config.model)
        assertTrue(selection.config.thinkingLevel == AiThinkingLevel.HIGH)

        val applyResult = gateway.applyAutoTune(selection.config, patches.single())
        assertNotNull(applyResult.updatedProfile)
        assertEquals(true, applyResult.updatedProfile?.config?.thinkingUnsupported)
        val reloaded = gateway.loadSnapshot()
        assertTrue(reloaded.config.thinkingUnsupported)
        assertEquals("主力模型", reloaded.profileName)
        assertTrue(reloaded.isConfigured)
    }
}

private fun workspaceTestCandidatesReply(
    entries: List<Pair<String, List<String>>>,
): String {
    val candidates = entries.joinToString(",\n") { (id, selectors) ->
        val matches = selectors.joinToString(", ") { selector ->
            "'${selector.replace("'", "\\'")}'"
        }
        """
        {
          id: '$id',
          title: '测试版 $id',
          summary: '静态校验测试候选',
          risk: '用于自动修复单测',
          app: {
            id: 'com.demo.prompt',
            name: 'Demo Prompt',
            groups: [{
              key: 0,
              name: '开屏广告',
              rules: [{
                key: 0,
                matches: [$matches],
                activityIds: ['com.demo.prompt.ui.SplashActivity'],
              }],
            }],
          },
        }
        """.trimIndent()
    }
    return "{ candidates: [\n$candidates\n] }"
}

private fun workspaceTestCompletionResponse(content: String): String = buildJsonObject {
    put(
        "choices",
        buildJsonArray {
            add(
                buildJsonObject {
                    put("finish_reason", "stop")
                    put(
                        "message",
                        buildJsonObject { put("content", content) },
                    )
                },
            )
        },
    )
}.toString()

private class WorkspaceFakeSharedPreferences : SharedPreferences {
    private val values = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

    override fun getString(key: String, defValue: String?): String? =
        values[key] as? String ?: defValue

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (values[key] as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: defValues

    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        values[key] as? Boolean ?: defValue

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
    }

    private inner class Editor : SharedPreferences.Editor {
        private val updates = linkedMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putStringSet(
            key: String,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor = apply {
            updates[key] = values?.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            updates[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            removals.add(key)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearRequested) values.clear()
            removals.forEach { values.remove(it) }
            updates.forEach { (key, value) ->
                if (value == null) values.remove(key) else values[key] = value
            }
        }
    }
}

private fun promptTestFewShotHit(): FewShotHit = FewShotHit(
    record = FewShotRecord(
        id = "fewshot-demo-1",
        appId = "com.example.other",
        appName = "示例阅读",
        groupName = "开屏广告",
        selector = "[vid=\"skip_btn\"][clickable=true]",
        selectorShape = FewShotSelectorShape(
            kind = "vid+clickable",
            hasAt = false,
            hasUnion = false,
            hasHierarchy = false,
            hasSibling = false,
            attrs = listOf("vid", "clickable"),
        ),
        target = FewShotTarget(
            id = 7,
            name = "android.widget.TextView",
            vid = "skip_btn",
            text = "跳过",
            desc = null,
            clickable = true,
            childCount = 0,
            depth = 2,
            bounds = listOf(900, 40, 1040, 140),
        ),
        context = FewShotContext(
            ancestors = emptyList(),
            siblings = listOf(
                FewShotNodeBrief(
                    id = 8,
                    name = "android.widget.TextView",
                    vid = null,
                    text = "会员限时特惠",
                    desc = null,
                    clickable = false,
                    visible = true,
                ),
            ),
            anchors = emptyList(),
            targetPath = "android.widget.FrameLayout > android.widget.TextView",
        ),
        features = listOf("vid:unique", "text:skip"),
    ),
    score = 0.91,
)

private fun promptTestResult(
    candidateId: String,
    selector: String,
): WorkspaceAiCandidateResult {
    val candidate = AiRuleCandidate(
        id = candidateId,
        title = "测试版 $candidateId",
        summary = "summary-$candidateId",
        risk = "risk-$candidateId",
        app = AppRuleDraft(
            id = "com.demo.prompt",
            name = "Demo Prompt",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "开屏广告",
                    rules = listOf(
                        RuleDraft(
                            key = 0,
                            matches = listOf(selector),
                        ),
                    ),
                ),
            ),
        ),
    )
    return WorkspaceAiCandidateResult(candidate = candidate)
}

private fun promptTestSnapshot(
    id: Long = 501L,
    activityId: String = "com.demo.prompt.ui.SplashActivity",
) = normalizeSnapshot(
    RawGkdSnapshot(
        id = id,
        appId = "com.demo.prompt",
        activityId = activityId,
        appInfo = SnapshotAppInfo(id = "com.demo.prompt", name = "Demo Prompt"),
        screenWidth = 1080,
        screenHeight = 2400,
        isLandscape = false,
        nodes = listOf(
            promptTestNode(
                id = 0,
                pid = -1,
                name = "android.widget.FrameLayout",
                left = 0,
                top = 0,
                right = 1080,
                bottom = 2400,
                childCount = 2,
                depth = 0,
                index = 0,
            ),
            promptTestNode(
                id = 1,
                pid = 0,
                name = "android.widget.TextView",
                left = 100,
                top = 1500,
                right = 980,
                bottom = 1600,
                depth = 1,
                index = 0,
                text = "会员限时特惠",
                textQf = true,
            ),
            promptTestNode(
                id = 2,
                pid = 0,
                name = "android.widget.TextView",
                left = 940,
                top = 54,
                right = 1046,
                bottom = 154,
                depth = 1,
                index = 1,
                nodeId = "com.demo.prompt:id/tv_ad_skip",
                vid = "tv_ad_skip",
                text = "跳过",
                clickable = true,
                idQf = true,
                textQf = true,
            ),
        ),
    ),
    "workspace-prompt-test",
)

private fun promptTestNode(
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
