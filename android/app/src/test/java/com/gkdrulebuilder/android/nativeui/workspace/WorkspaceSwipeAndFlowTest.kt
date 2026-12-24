package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.SnapshotAppInfo
import com.gkdrulebuilder.android.domain.core.SnapshotNode
import com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.flow.createFlowAppRuleDraft
import com.gkdrulebuilder.android.domain.flow.parseJson5Value
import com.gkdrulebuilder.android.domain.flow.stringifyFlowRuleDraft
import com.gkdrulebuilder.android.domain.rules.DEFAULT_SWIPE_PRESET_ID
import com.gkdrulebuilder.android.domain.rules.RuleSettingsPreset
import com.gkdrulebuilder.android.domain.rules.createAppRuleDraft
import com.gkdrulebuilder.android.domain.rules.generateRegionSelectorCandidates
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue as SwipeCoordValue
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeDirectionPreset
import com.gkdrulebuilder.android.domain.swipe.SwipePixelPoints
import com.gkdrulebuilder.android.domain.swipe.buildPresetSwipeDraft
import com.gkdrulebuilder.android.domain.swipe.collectAppDraftSwipeHardErrors
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceSwipeAndFlowTest {
    @Test
    fun extraFeaturesEnforceLimitDedupePrimaryExclusionAndRemoval() {
        val primaryNodeId = 4

        assertEquals(
            listOf(5, 6, 7, 8),
            normalizeExtraFeatureNodeIds(
                ids = listOf(4, 5, 5, 6, 7, 8, 2),
                primaryNodeId = primaryNodeId,
            ),
        )

        val sameAsPrimary = addExtraFeatureNodeId(
            current = emptyList(),
            primaryNodeId = primaryNodeId,
            nodeId = primaryNodeId,
        )
        assertFalse(sameAsPrimary.accepted)
        assertEquals(ExtraFeatureRejectReason.SAME_AS_PRIMARY, sameAsPrimary.reason)
        assertTrue(sameAsPrimary.ids.isEmpty())

        val duplicate = addExtraFeatureNodeId(
            current = listOf(5, 6),
            primaryNodeId = primaryNodeId,
            nodeId = 5,
        )
        assertFalse(duplicate.accepted)
        assertEquals(ExtraFeatureRejectReason.DUPLICATE, duplicate.reason)
        assertEquals(listOf(5, 6), duplicate.ids)

        var ids = emptyList<Int>()
        for (nodeId in listOf(5, 6, 7, 8)) {
            val mutation = addExtraFeatureNodeId(
                current = ids,
                primaryNodeId = primaryNodeId,
                nodeId = nodeId,
            )
            assertTrue("节点 $nodeId 应可加入", mutation.accepted)
            ids = mutation.ids
        }
        assertEquals(MAX_EXTRA_FEATURE_NODES, ids.size)

        val overflow = addExtraFeatureNodeId(
            current = ids,
            primaryNodeId = primaryNodeId,
            nodeId = 2,
        )
        assertFalse(overflow.accepted)
        assertEquals(ExtraFeatureRejectReason.LIMIT_REACHED, overflow.reason)
        assertEquals(listOf(5, 6, 7, 8), overflow.ids)

        ids = removeExtraFeatureNodeId(ids, 6)
        assertEquals(listOf(5, 7, 8), ids)

        val afterRemoval = addExtraFeatureNodeId(
            current = ids,
            primaryNodeId = primaryNodeId,
            nodeId = 2,
        )
        assertTrue(afterRemoval.accepted)
        assertEquals(listOf(5, 7, 8, 2), afterRemoval.ids)

        assertEquals(
            listOf(5, 8, 2),
            normalizeExtraFeatureNodeIds(
                ids = afterRemoval.ids,
                primaryNodeId = 7,
            ),
        )

        val snapshot = buildDemoSnapshot()
        val resolved = resolveExtraFeatureNodes(
            snapshot = snapshot,
            ids = listOf(4, 5, 5, 6, 7, 8, 2, 999),
            primaryNodeId = primaryNodeId,
        )
        assertEquals(listOf(5, 6, 7, 8), resolved.map { it.id })

        val chips = buildExtraFeatureChipItems(
            snapshot = snapshot,
            ids = listOf(4, 5, 6),
            primaryNodeId = primaryNodeId,
        )
        assertEquals(listOf(5, 6), chips.map { it.id })
        assertTrue(chips.all { it.label.isNotBlank() })
    }

    @Test
    fun extraFeaturesArePassedIntoJointRegionSelectorCandidates() {
        val snapshot = buildDemoSnapshot()
        val pick = pickNodeAtPoint(snapshot, NodePoint(1020, 120))
            ?: error("应命中演示快照的主目标节点")
        assertEquals(4, pick.pickedNode.id)
        val settings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot)

        val baseCandidates = generateRegionSelectorCandidates(
            snapshot = snapshot,
            ruleSettings = settings,
            pickResult = pick,
        )
        assertTrue(baseCandidates.isNotEmpty())

        val extraNodes = resolveExtraFeatureNodes(
            snapshot = snapshot,
            ids = listOf(5, 6),
            primaryNodeId = pick.pickedNode.id,
        )
        assertEquals(listOf(5, 6), extraNodes.map { it.id })
        val jointCandidates = generateRegionSelectorCandidates(
            snapshot = snapshot,
            ruleSettings = settings,
            pickResult = pick,
            extraFeatureNodes = extraNodes,
        )
        assertTrue(jointCandidates.isNotEmpty())
        assertTrue(
            "联合特征候选应包含额外特征选择器",
            jointCandidates.first().rule.matches.size > baseCandidates.first().rule.matches.size,
        )
    }

    @Test
    fun actionModeSwitchKeepsIndependentScenarioPresetsAndSwipeDraft() {
        val snapshot = buildDemoSnapshot()
        val clickPresets = presetsForActionMode(ACTION_MODE_CLICK)
        val swipePresets = presetsForActionMode(ACTION_MODE_SWIPE)
        assertTrue(clickPresets.isNotEmpty())
        assertTrue(swipePresets.isNotEmpty())
        assertTrue(clickPresets.all { presetMode(it) == ACTION_MODE_CLICK })
        assertTrue(swipePresets.all { presetMode(it) == ACTION_MODE_SWIPE })

        val clickSaved = clickPresets.first { it.id == "function" }
        val rememberedSwipe = swipePresets.firstOrNull { it.id == "swipe-splash" }
            ?: swipePresets.last()
        val chosenSwipe = swipePresets.first { it.id != rememberedSwipe.id }
        val customDraft = buildPresetSwipeDraft(
            direction = SwipeDirectionPreset.LEFT,
            anchor = SwipeCoordinateAnchor.NODE,
            duration = 360L,
        )

        val toSwipe = switchActionModeSettings(
            currentMode = ACTION_MODE_CLICK,
            targetMode = ACTION_MODE_SWIPE,
            snapshot = snapshot,
            currentSettings = clickSaved.build(snapshot),
            currentSwipeDraft = customDraft,
            currentScenarioId = clickSaved.id,
            lastClickScenarioId = clickSaved.id,
            lastSwipeScenarioId = rememberedSwipe.id,
        )
        assertEquals(ACTION_MODE_SWIPE, toSwipe.actionMode)
        assertEquals(rememberedSwipe.id, toSwipe.scenarioId)
        assertEquals(clickSaved.id, toSwipe.lastClickScenarioId)
        assertEquals(rememberedSwipe.id, toSwipe.lastSwipeScenarioId)
        assertEquals(customDraft, toSwipe.swipeDraft)
        assertEquals(ACTION_MODE_SWIPE, toSwipe.ruleSettings.action)
        assertEquals(toRuleSwipeDraft(customDraft), toSwipe.ruleSettings.swipeDraft)

        val draftAfterEditing = buildPresetSwipeDraft(
            direction = SwipeDirectionPreset.DOWN,
            anchor = SwipeCoordinateAnchor.SCREEN,
            duration = 420L,
        )
        val swipeSettings = chosenSwipe.build(snapshot).copy(
            swipeDraft = toRuleSwipeDraft(draftAfterEditing),
        )
        val toClick = switchActionModeSettings(
            currentMode = ACTION_MODE_SWIPE,
            targetMode = ACTION_MODE_CLICK,
            snapshot = snapshot,
            currentSettings = swipeSettings,
            currentSwipeDraft = draftAfterEditing,
            currentScenarioId = chosenSwipe.id,
            lastClickScenarioId = clickSaved.id,
            lastSwipeScenarioId = rememberedSwipe.id,
        )
        assertEquals(ACTION_MODE_CLICK, toClick.actionMode)
        assertEquals(clickSaved.id, toClick.scenarioId)
        assertEquals(clickSaved.id, toClick.lastClickScenarioId)
        assertEquals(chosenSwipe.id, toClick.lastSwipeScenarioId)
        assertEquals(draftAfterEditing, toClick.swipeDraft)
        assertTrue(toClick.ruleSettings.action != ACTION_MODE_SWIPE)
        assertEquals(toRuleSwipeDraft(draftAfterEditing), toClick.ruleSettings.swipeDraft)

        val backToSwipe = switchActionModeSettings(
            currentMode = ACTION_MODE_CLICK,
            targetMode = ACTION_MODE_SWIPE,
            snapshot = snapshot,
            currentSettings = toClick.ruleSettings,
            currentSwipeDraft = toClick.swipeDraft,
            currentScenarioId = toClick.scenarioId,
            lastClickScenarioId = toClick.lastClickScenarioId,
            lastSwipeScenarioId = toClick.lastSwipeScenarioId,
        )
        assertEquals(ACTION_MODE_SWIPE, backToSwipe.actionMode)
        assertEquals(chosenSwipe.id, backToSwipe.scenarioId)
        assertEquals(clickSaved.id, backToSwipe.lastClickScenarioId)
        assertEquals(chosenSwipe.id, backToSwipe.lastSwipeScenarioId)
        assertEquals(draftAfterEditing, backToSwipe.swipeDraft)
    }

    @Test
    fun invalidSwipeDurationIsBlockedByGuardrailsAndExportGate() {
        val snapshot = buildDemoSnapshot()
        val pick = pickNodeAtPoint(snapshot, NodePoint(1020, 120))
            ?: error("应命中演示快照的主目标节点")
        val swipeSettings = DEFAULT_SWIPE_SCENE_PRESET.build(snapshot).copy(
            activityIds = snapshot.activityId.orEmpty(),
        )
        val validDraft = swipeSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
            ?: defaultSwipeDraft()
        val candidates = generateRegionSelectorCandidates(snapshot, swipeSettings, pick)
        assertTrue(candidates.isNotEmpty())
        val candidate = candidates.first()
        val validDraftApp = createAppRuleDraft(
            snapshot = snapshot,
            ruleSettings = swipeSettings,
            candidate = candidate,
            fallbackCandidates = candidates,
        )
        val ruleContext = buildSwipeRuleContext(swipeSettings, candidate)

        val validGate = evaluateSwipeExportGate(
            draft = validDraft,
            snapshot = snapshot,
            triggerNode = pick.pickedNode,
            appDraft = validDraftApp,
            ruleContext = ruleContext,
            isSwipeMode = true,
        )
        assertTrue(
            "合法滑动草稿不应被拦截：${validGate.hardErrors}",
            validGate.canExport,
        )

        val invalidDraft = validDraft.copy(duration = SwipeCoordValue.Text("abc"))
        val validation = validateSwipeDraft(
            draft = invalidDraft,
            snapshot = snapshot,
            triggerNode = pick.pickedNode,
            ruleContext = ruleContext,
        )
        assertNotNull(validation.fieldErrors["duration"])
        assertTrue(validation.hardErrors.isNotEmpty())

        val blockedGate = evaluateSwipeExportGate(
            draft = invalidDraft,
            snapshot = snapshot,
            triggerNode = pick.pickedNode,
            appDraft = validDraftApp,
            ruleContext = ruleContext,
            isSwipeMode = true,
        )
        assertFalse(blockedGate.canExport)
        assertTrue(blockedGate.hardErrors.isNotEmpty())
        assertNotNull(blockedGate.fieldErrors["duration"])

        val invalidSettings = swipeSettings.copy(
            swipeDraft = toRuleSwipeDraft(invalidDraft),
        )
        val invalidCandidates = generateRegionSelectorCandidates(
            snapshot = snapshot,
            ruleSettings = invalidSettings,
            pickResult = pick,
        )
        assertTrue(invalidCandidates.isNotEmpty())
        val invalidDraftApp = createAppRuleDraft(
            snapshot = snapshot,
            ruleSettings = invalidSettings,
            candidate = invalidCandidates.first(),
            fallbackCandidates = invalidCandidates,
        )
        val appErrors = collectAppDraftSwipeHardErrors(
            app = invalidDraftApp.toJsonObject(),
            screenSize = swipeScreenSize(snapshot),
            triggerBounds = swipeTriggerBounds(pick.pickedNode),
        )
        assertTrue(
            "缺少 swipeArg 的导出草稿必须被拦截：$appErrors",
            appErrors.any { it.contains("swipeArg") },
        )
    }

    @Test
    fun flowStepsSupportAddRemoveReorderAndBuildPreKeysChain() {
        val snapshots = listOf(
            buildDemoSnapshot(id = 401L),
            buildDemoSnapshot(id = 402L),
            buildDemoSnapshot(id = 403L),
        )
        val initialSteps = createFlowWorkspaceSteps(snapshots)
        assertEquals(3, initialSteps.size)
        assertEquals(3, initialSteps.map { it.id }.distinct().size)
        assertTrue(initialSteps.all { it.scenarioId == FLOW_DEFAULT_SCENARIO_ID })

        fun prepareStep(
            step: FlowWorkspaceStep,
            snapshot: NormalizedSnapshot,
        ): FlowWorkspaceStep {
            val pick = pickNodeAtPoint(snapshot, NodePoint(1020, 120))
                ?: error("快照 #${snapshot.id} 选点失败")
            val pickedStep = step.copy(
                snapshot = snapshot,
                snapshotId = snapshot.id,
                pickResult = pick,
                title = "步骤-${snapshot.id}",
            )
            val result = generateFlowStepCandidates(
                snapshot = snapshot,
                pickResult = pick,
                ruleSettings = pickedStep.ruleSettings,
                extraFeatureNodeIds = pickedStep.extraFeatureNodeIds,
                preferredMatchesKey = null,
            )
            return pickedStep.copy(
                candidates = result.candidates,
                selectedCandidateId = result.selectedCandidate?.id,
            )
        }

        val preparedSteps = initialSteps.mapIndexed { index, step ->
            prepareStep(step, snapshots[index])
        }
        assertTrue(preparedSteps.all { it.selectedCandidate != null })

        val preview = buildFlowDraftPreview(
            flowName = "三步跳过",
            flowDesc = "测试流程",
            steps = preparedSteps,
        )
        val draft = preview.draft ?: error("流程草稿不应为空")
        val rules = draft.groups.first().rules
        assertEquals(3, rules.size)
        assertEquals(listOf(1, 2, 3), rules.map { it.key })
        assertNull(rules[0].preKeys)
        assertEquals(listOf(1), rules[1].preKeys)
        assertEquals(listOf(1, 2), rules[2].preKeys)
        assertEquals(
            listOf("步骤-401", "步骤-402", "步骤-403"),
            rules.map { it.name },
        )
        assertFalse(preview.preview.contains(": null"))
        assertTrue(validateFlowExport("三步跳过", preparedSteps, draft).canExport)
        val directDraft = createFlowAppRuleDraft(
            buildFlowDraftInput("三步跳过", "测试流程", preparedSteps),
        ) ?: error("直接装配流程草稿不应为空")
        assertEquals(stringifyFlowRuleDraft(directDraft), preview.preview)

        val parsed = parseJson5Value(preview.preview) as JsonObject
        val parsedGroups = parsed["groups"] as JsonArray
        val parsedRules = (parsedGroups.first() as JsonObject)["rules"] as JsonArray
        val parsedPreKeys = parsedRules.map { ruleElement ->
            val ruleObject = ruleElement as JsonObject
            val preKeysElement = ruleObject["preKeys"]
            if (preKeysElement == null) {
                null
            } else {
                (preKeysElement as JsonArray).map { (it as JsonPrimitive).content.toInt() }
            }
        }
        assertEquals(listOf(null, listOf(1), listOf(1, 2)), parsedPreKeys)

        val added = prepareStep(
            step = createAddedFlowWorkspaceStep(
                snapshot = snapshots[0],
                existingSteps = preparedSteps,
                ruleSettings = preparedSteps.first().ruleSettings,
                scenarioId = FLOW_DEFAULT_SCENARIO_ID,
            ),
            snapshot = snapshots[0],
        )
        val appendedSteps = preparedSteps + added
        assertEquals(4, appendedSteps.map { it.id }.distinct().size)
        val appendedRules = buildFlowDraftPreview(
            flowName = "四步跳过",
            flowDesc = "",
            steps = appendedSteps,
        ).draft?.groups?.firstOrNull()?.rules.orEmpty()
        assertEquals(
            listOf(null, listOf(1), listOf(1, 2), listOf(1, 2, 3)),
            appendedRules.map { it.preKeys },
        )

        val movedSteps = moveFlowWorkspaceStep(
            steps = preparedSteps,
            stepId = preparedSteps[2].id,
            direction = -1,
        )
        assertEquals(
            listOf(preparedSteps[0].id, preparedSteps[2].id, preparedSteps[1].id),
            movedSteps.map { it.id },
        )
        val movedRules = buildFlowDraftPreview(
            flowName = "重排跳过",
            flowDesc = "",
            steps = movedSteps,
        ).draft?.groups?.firstOrNull()?.rules.orEmpty()
        assertEquals(
            listOf("步骤-401", "步骤-403", "步骤-402"),
            movedRules.map { it.name },
        )
        assertEquals(
            listOf(null, listOf(1), listOf(1, 2)),
            movedRules.map { it.preKeys },
        )
        assertEquals(
            preparedSteps.map { it.id },
            moveFlowWorkspaceStep(movedSteps, preparedSteps[2].id, 1).map { it.id },
        )
        assertEquals(
            movedSteps.map { it.id },
            moveFlowWorkspaceStep(movedSteps, preparedSteps[0].id, -1).map { it.id },
        )

        val removal = removeFlowStepAndResolveActive(
            steps = preparedSteps,
            activeStepId = preparedSteps[1].id,
            stepId = preparedSteps[1].id,
        )
        assertEquals(
            listOf(preparedSteps[0].id, preparedSteps[2].id),
            removal.steps.map { it.id },
        )
        assertEquals(preparedSteps[0].id, removal.activeStepId)

        val removeInactive = removeFlowStepAndResolveActive(
            steps = preparedSteps,
            activeStepId = preparedSteps[2].id,
            stepId = preparedSteps[0].id,
        )
        assertEquals(preparedSteps[2].id, removeInactive.activeStepId)

        val removeLast = removeFlowStepAndResolveActive(
            steps = listOf(preparedSteps[0]),
            activeStepId = preparedSteps[0].id,
            stepId = preparedSteps[0].id,
        )
        assertTrue(removeLast.steps.isEmpty())
        assertNull(removeLast.activeStepId)
    }

    @Test
    fun flowStepScenarioOverrideSupportsSwipeAndBlocksHardErrors() {
        val snapshot = buildDemoSnapshot(id = 501L)
        val step = createFlowWorkspaceSteps(listOf(snapshot)).first()
        val pick = pickNodeAtPoint(snapshot, NodePoint(1020, 120))
            ?: error("选点失败")
        val swipePreset: RuleSettingsPreset = SWIPE_SCENE_PRESETS.first {
            it.id == DEFAULT_SWIPE_PRESET_ID
        }
        val swipeStep = applyStepScenarioPreset(
            step = step.copy(pickResult = pick, title = "上滑"),
            preset = swipePreset,
        )

        assertEquals(ACTION_MODE_SWIPE, swipeStep.actionMode)
        assertEquals(swipePreset.id, swipeStep.scenarioId)
        assertEquals(ACTION_MODE_SWIPE, swipeStep.ruleSettings.action)
        assertNotNull(swipeStep.swipeDraft)
        assertNotNull(swipeStep.selectedCandidate)

        val validPreview = buildFlowDraftPreview(
            flowName = "滑动流程",
            flowDesc = "",
            steps = listOf(swipeStep),
        )
        val validDraft = validPreview.draft ?: error("滑动流程草稿不应为空")
        val validRule = validDraft.groups.first().rules.first()
        assertEquals(ACTION_MODE_SWIPE, validRule.action)
        assertNotNull(validRule.swipeArg)
        assertTrue(validateFlowExport("滑动流程", listOf(swipeStep), validDraft).canExport)

        val invalidDraft = (swipeStep.swipeDraft ?: defaultSwipeDraft()).copy(
            duration = SwipeCoordValue.Text("0"),
        )
        val brokenStep = swipeStep.copy(swipeDraft = invalidDraft)
        val gate = validateFlowExport(
            flowName = "滑动流程",
            steps = listOf(brokenStep),
            draft = buildFlowDraftPreview("滑动流程", "", listOf(brokenStep)).draft,
        )
        assertFalse(gate.canExport)
        assertEquals(brokenStep.id, gate.blockedStepId)

        val unnamedGate = validateFlowExport(
            flowName = "  ",
            steps = listOf(swipeStep),
            draft = validDraft,
        )
        assertFalse(unnamedGate.canExport)
    }

    @Test
    fun leavingFlowModeMovesStepsTabBackToPrompt() {
        assertEquals(
            WorkspaceTab.PROMPT,
            resolveTabForMode(WorkspaceMode.SINGLE, WorkspaceTab.STEPS),
        )
        assertEquals(
            WorkspaceTab.STEPS,
            resolveTabForMode(WorkspaceMode.FLOW, WorkspaceTab.STEPS),
        )
        assertEquals(
            WorkspaceTab.SCENE,
            resolveTabForMode(WorkspaceMode.FLOW, WorkspaceTab.SCENE),
        )
        assertEquals(
            WorkspaceTab.CANDIDATES,
            resolveTabForMode(WorkspaceMode.SINGLE, WorkspaceTab.CANDIDATES),
        )
    }

    @Test
    fun swipePixelDragRoundTripsThroughDraft() {
        val snapshot = buildDemoSnapshot()
        val trigger = pickNodeAtPoint(snapshot, NodePoint(1020, 120))?.pickedNode
            ?: error("应命中演示快照的主目标节点")
        val pixels = SwipePixelPoints(
            startX = 540.0,
            startY = 1728.0,
            endX = 540.0,
            endY = 672.0,
        )
        val draft = draftFromSwipePixels(
            points = pixels,
            anchor = SwipeCoordinateAnchor.SCREEN,
            duration = 300L,
            snapshot = snapshot,
            triggerNode = trigger,
        )

        assertEquals(SwipeCoordinateAnchor.SCREEN, draft.anchor)
        assertEquals(SwipeDirectionPreset.UP, resolveSwipeDraftDirection(draft, snapshot, trigger))
        assertEquals(300L, parseSwipeDraftDuration(draft) ?: -1L)

        val resolved = resolveSwipePixels(draft, snapshot, trigger)
            ?: error("滑动草稿应可反算为像素轨迹")
        assertEquals(pixels.startX, resolved.startX, 1.0)
        assertEquals(pixels.startY, resolved.startY, 1.0)
        assertEquals(pixels.endX, resolved.endX, 1.0)
        assertEquals(pixels.endY, resolved.endY, 1.0)
    }
}

private fun buildDemoSnapshot(id: Long = 401L) = normalizeSnapshot(
    RawGkdSnapshot(
        id = id,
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
