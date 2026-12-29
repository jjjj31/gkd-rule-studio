package com.gkdrulebuilder.android.nativeui.workspace

import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.RawGkdSnapshot
import com.gkdrulebuilder.android.domain.core.SnapshotAppInfo
import com.gkdrulebuilder.android.domain.core.SnapshotNode
import com.gkdrulebuilder.android.domain.core.SnapshotNodeAttr
import com.gkdrulebuilder.android.domain.core.normalizeSnapshot
import com.gkdrulebuilder.android.domain.core.pickExistingNode
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.flow.FlowStepActionKind
import com.gkdrulebuilder.android.domain.flow.InlineAiMode
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestItem
import com.gkdrulebuilder.android.domain.flow.InlineTestSource
import com.gkdrulebuilder.android.domain.flow.InlineTestStatus
import com.gkdrulebuilder.android.domain.flow.collectFlowStepTransitionHints
import com.gkdrulebuilder.android.domain.flow.formatFlowStepActionBadge
import com.gkdrulebuilder.android.domain.library.LibrarySource
import com.gkdrulebuilder.android.domain.library.parseLibrarySubscription
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.AppRuleGroupDraft
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import com.gkdrulebuilder.android.domain.rules.RuleDraft
import com.gkdrulebuilder.android.domain.rules.createAppRuleDraft
import com.gkdrulebuilder.android.domain.rules.generateRegionSelectorCandidates
import com.gkdrulebuilder.android.domain.rules.reapplyPositionDraftToCandidates
import com.gkdrulebuilder.android.domain.swipe.GkdCoordValue
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdPosition
import com.gkdrulebuilder.android.nativeui.inlineTestItemHasPosition
import com.gkdrulebuilder.android.nativeui.inlineTestItemPositionSummary
import com.gkdrulebuilder.android.nativeui.library.applyLegacyGroupMigrationToSources
import com.gkdrulebuilder.android.nativeui.library.buildLibrarySections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlin.math.abs
import org.junit.Test

class WorkspaceClickPositionTest {

    @Test
    fun largeContainerContextualBannerShowsOnlyForLargeOrFullscreenNodesInClickMode() {
        val snapshot = buildKuaishouModalSnapshot()
        val fullscreenPick = pickNodeAtPoint(snapshot, NodePoint(966, 716))
            ?: error("应命中全屏容器")
        assertEquals(1, fullscreenPick.pickedNode.id)
        assertTrue(isLargeOrFullscreenContainer(snapshot, fullscreenPick.pickedNode))

        assertTrue(
            shouldShowLargeContainerOffsetBanner(
                snapshot = snapshot,
                pickResult = fullscreenPick,
                actionMode = ACTION_MODE_CLICK,
                isOffsetEnabled = false,
                dismissedNodeId = null,
            ),
        )
        assertFalse(
            shouldShowLargeContainerOffsetBanner(
                snapshot = snapshot,
                pickResult = fullscreenPick,
                actionMode = ACTION_MODE_CLICK,
                isOffsetEnabled = false,
                dismissedNodeId = fullscreenPick.pickedNode.id,
            ),
        )
        assertFalse(
            shouldShowLargeContainerOffsetBanner(
                snapshot = snapshot,
                pickResult = fullscreenPick,
                actionMode = ACTION_MODE_CLICK,
                isOffsetEnabled = true,
                dismissedNodeId = null,
            ),
        )
        assertFalse(
            shouldShowLargeContainerOffsetBanner(
                snapshot = snapshot,
                pickResult = fullscreenPick,
                actionMode = ACTION_MODE_SWIPE,
                isOffsetEnabled = false,
                dismissedNodeId = null,
            ),
        )

        val smallTitlePick = pickExistingNode(snapshot, snapshot.nodeById.getValue(3))
        assertFalse(isLargeOrFullscreenContainer(snapshot, smallTitlePick.pickedNode))
        assertFalse(
            shouldShowLargeContainerOffsetBanner(
                snapshot = snapshot,
                pickResult = smallTitlePick,
                actionMode = ACTION_MODE_CLICK,
                isOffsetEnabled = false,
                dismissedNodeId = null,
            ),
        )
    }

    @Test
    fun oneTapOffsetLockReanchorAndAnchorSwitchKeepTargetPixelFixed() {
        val snapshot = buildKuaishouModalSnapshot()
        val fullscreenNode = snapshot.nodeById.getValue(1)
        val modalCardNode = snapshot.nodeById.getValue(2)
        val aim = PositionPixelPoint(966.0, 716.0)

        val initialDraft = enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = fullscreenNode,
            aimPoint = aim,
        )
        assertTrue(initialDraft.enabled)
        assertEquals(ClickPositionAnchor.NODE, initialDraft.anchor)
        val initialPixel = resolvePositionPixelPoint(initialDraft, snapshot, fullscreenNode)
        assertNotNull(initialPixel)
        assertEquals(966.0, initialPixel!!.x, 1.0)
        assertEquals(716.0, initialPixel.y, 1.0)

        // Re-anchor from fullscreen container to popup card: (px, py) MUST stay locked without jump.
        val reanchored = reanchorClickPositionDraft(
            draft = initialDraft,
            snapshot = snapshot,
            oldAnchorNode = fullscreenNode,
            newAnchorNode = modalCardNode,
            fallbackPixel = aim,
        )
        assertTrue(reanchored.ok)
        assertEquals(ClickPositionAnchor.NODE, reanchored.draft.anchor)
        assertNotNull(reanchored.draft.position.right)
        assertNotNull(reanchored.draft.position.top)
        assertTrue(
            "卡片右上角外侧偏移应为负系数 right",
            (reanchored.draft.position.right as GkdCoordValue.Text).value.startsWith("-width *"),
        )
        val cardPixel = resolvePositionPixelPoint(reanchored.draft, snapshot, modalCardNode)
        assertNotNull(cardPixel)
        assertTrue(abs(cardPixel!!.x - 966.0) <= 1.0)
        assertTrue(abs(cardPixel.y - 716.0) <= 1.0)

        // Switch node -> screen -> node: (px, py) MUST stay locked without jump.
        val toScreen = switchClickPositionAnchorDraft(
            draft = reanchored.draft,
            nextAnchor = ClickPositionAnchor.SCREEN,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            fallbackPixel = cardPixel,
        )
        assertTrue(toScreen.ok)
        assertEquals(ClickPositionAnchor.SCREEN, toScreen.draft.anchor)
        val screenPixel = resolvePositionPixelPoint(toScreen.draft, snapshot, modalCardNode)
        assertNotNull(screenPixel)
        assertTrue(abs(screenPixel!!.x - 966.0) <= 1.0)
        assertTrue(abs(screenPixel.y - 716.0) <= 1.0)

        val backToNode = switchClickPositionAnchorDraft(
            draft = toScreen.draft,
            nextAnchor = ClickPositionAnchor.NODE,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            fallbackPixel = screenPixel,
        )
        assertTrue(backToNode.ok)
        assertEquals(ClickPositionAnchor.NODE, backToNode.draft.anchor)
        val backPixel = resolvePositionPixelPoint(backToNode.draft, snapshot, modalCardNode)
        assertNotNull(backPixel)
        assertTrue(abs(backPixel!!.x - 966.0) <= 1.0)
        assertTrue(abs(backPixel.y - 716.0) <= 1.0)
    }

    @Test
    fun nudgeToggleOffRetainsDraftAndPresetOrModeSwitchPreservesPositionDraft() {
        val snapshot = buildKuaishouModalSnapshot()
        val modalCardNode = snapshot.nodeById.getValue(2)
        val enabled = enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            aimPoint = PositionPixelPoint(966.0, 716.0),
        )

        val nudged = nudgeClickPositionDraft(
            draft = enabled,
            dx = -2,
            dy = 2,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            fallbackPixel = PositionPixelPoint(966.0, 716.0),
        )
        val nudgedPixel = resolvePositionPixelPoint(nudged, snapshot, modalCardNode)
        assertNotNull(nudgedPixel)
        assertEquals(964.0, nudgedPixel!!.x, 1.0)
        assertEquals(718.0, nudgedPixel.y, 1.0)

        // Toggle off keeps draft intact; re-enabling restores in place.
        val disabled = disableClickPositionDraft(nudged)
        assertFalse(disabled.enabled)
        assertEquals(nudged.position, disabled.position)
        val restored = enableClickPositionDraft(
            existingDraft = disabled,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            aimPoint = PositionPixelPoint(100.0, 100.0),
        )
        assertTrue(restored.enabled)
        assertEquals(nudged.position, restored.position)

        // Scenario switch and Click <-> Swipe mode switch preserve positionDraft.
        val clickPreset = presetsForActionMode(ACTION_MODE_CLICK).first()
        val otherClickPreset = presetsForActionMode(ACTION_MODE_CLICK).last()
        val settingsWithPos = clickPreset.build(snapshot).copy(positionDraft = restored)

        val afterPreset = applyScenarioSettingsForMode(
            preset = otherClickPreset,
            snapshot = snapshot,
            previousSettings = settingsWithPos,
        )
        assertEquals(restored, afterPreset.ruleSettings.positionDraft)

        val toSwipe = switchActionModeSettings(
            currentMode = ACTION_MODE_CLICK,
            targetMode = ACTION_MODE_SWIPE,
            snapshot = snapshot,
            currentSettings = settingsWithPos,
            currentSwipeDraft = null,
            currentScenarioId = clickPreset.id,
            lastClickScenarioId = clickPreset.id,
            lastSwipeScenarioId = DEFAULT_SWIPE_SCENE_PRESET.id,
        )
        assertEquals(ACTION_MODE_SWIPE, toSwipe.actionMode)
        assertEquals(restored, toSwipe.ruleSettings.positionDraft)

        val backToClick = switchActionModeSettings(
            currentMode = ACTION_MODE_SWIPE,
            targetMode = ACTION_MODE_CLICK,
            snapshot = snapshot,
            currentSettings = toSwipe.ruleSettings,
            currentSwipeDraft = toSwipe.swipeDraft,
            currentScenarioId = toSwipe.scenarioId,
            lastClickScenarioId = toSwipe.lastClickScenarioId,
            lastSwipeScenarioId = toSwipe.lastSwipeScenarioId,
        )
        assertEquals(ACTION_MODE_CLICK, backToClick.actionMode)
        assertEquals(restored, backToClick.ruleSettings.positionDraft)
    }

    @Test
    fun advancedExpressionValidationPreservesInvalidInputAndHardGateBlocksExport() {
        val snapshot = buildKuaishouModalSnapshot()
        val modalCardNode = snapshot.nodeById.getValue(2)
        val validDraft = enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            aimPoint = PositionPixelPoint(966.0, 716.0),
        )

        val syntaxBroken = updateClickPositionAxisExpression(
            draft = validDraft,
            axis = "horizontal",
            key = "right",
            value = "width ^ 2",
        )
        // Input MUST be preserved verbatim.
        assertEquals("width ^ 2", (syntaxBroken.position.right as GkdCoordValue.Text).value)
        val syntaxValidation = validateClickPositionDraft(
            draft = syntaxBroken,
            snapshot = snapshot,
            anchorNode = modalCardNode,
        )
        assertNotNull(syntaxValidation.fieldErrors["horizontal"])
        assertNull(syntaxValidation.fieldErrors["vertical"])
        assertTrue(syntaxValidation.hardErrors.isNotEmpty())

        val syntaxGate = evaluateClickPositionExportGate(
            draft = syntaxBroken,
            snapshot = snapshot,
            anchorNode = modalCardNode,
            appDraft = null,
            isPositionEnabled = true,
        )
        assertFalse(syntaxGate.canExport)
        assertNotNull(syntaxGate.fieldErrors["horizontal"])

        // Out-of-bounds expression must trigger field-level error and hard gate block.
        val oobDraft = updateClickPositionAxisExpression(
            draft = validDraft,
            axis = "horizontal",
            key = "left",
            value = "width * 5",
        )
        val oobValidation = validateClickPositionDraft(
            draft = oobDraft,
            snapshot = snapshot,
            anchorNode = modalCardNode,
        )
        assertNotNull(oobValidation.fieldErrors["horizontal"])
        assertTrue(oobValidation.hardErrors.any { it.contains("越界") })
        assertFalse(
            evaluateClickPositionExportGate(
                draft = oobDraft,
                snapshot = snapshot,
                anchorNode = modalCardNode,
                appDraft = null,
                isPositionEnabled = true,
            ).canExport,
        )

        // Fixing expression clears field errors and passes gate.
        val fixedDraft = updateClickPositionAxisExpression(
            draft = oobDraft,
            axis = "horizontal",
            key = "left",
            value = "width * 0.5",
        )
        val fixedValidation = validateClickPositionDraft(
            draft = fixedDraft,
            snapshot = snapshot,
            anchorNode = modalCardNode,
        )
        assertTrue(fixedValidation.fieldErrors.isEmpty())
        assertTrue(fixedValidation.hardErrors.isEmpty())

        // Axis key switching preserves evaluated screen pixel.
        val switchedKey = switchClickPositionAxisKey(
            draft = fixedDraft,
            axis = "horizontal",
            newKey = "right",
            snapshot = snapshot,
            anchorNode = modalCardNode,
        )
        assertNotNull(switchedKey.position.right)
        assertNull(switchedKey.position.left)
        val beforePx = resolvePositionPixelPoint(fixedDraft, snapshot, modalCardNode)!!
        val afterPx = resolvePositionPixelPoint(switchedKey, snapshot, modalCardNode)!!
        assertEquals(beforePx.x, afterPx.x, 1.0)
        assertEquals(beforePx.y, afterPx.y, 1.0)
    }

    @Test
    fun legacyCustomRandomPreviewAndLongClickPreservationWorkCorrectly() {
        val snapshot = buildKuaishouModalSnapshot()
        val modalCardNode = snapshot.nodeById.getValue(2)
        val randomDraft = ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.CUSTOM,
            position = GkdPosition(
                left = GkdCoordValue.Text("width * 0.5 + (random - 0.5) * 20"),
                top = GkdCoordValue.Text("height * 0.25"),
            ),
        )
        assertTrue(isLegacyCustomOrRandomPosition(randomDraft.position))
        assertTrue(positionExpressionUsesRandom(randomDraft.position))

        // Preview evaluates random at 0.5 deterministically.
        val previewPx = resolvePositionPixelPoint(randomDraft, snapshot, modalCardNode)
        assertNotNull(previewPx)
        assertEquals(150.0 + 780.0 * 0.5, previewPx!!.x, 0.5)
        assertEquals(770.0 + 850.0 * 0.25, previewPx.y, 0.5)

        // Dragging crosshair converts legacy custom/random into standard ADR-0007 formula.
        val afterDrag = updateClickPositionFromPixel(
            draft = randomDraft,
            pixel = PositionPixelPoint(966.0, 716.0),
            snapshot = snapshot,
            anchorNode = modalCardNode,
        )
        assertEquals(ClickPositionAnchor.NODE, afterDrag.anchor)
        assertFalse(positionExpressionUsesRandom(afterDrag.position))

        // Preserving longClickCenter action during incremental O(N) candidate update.
        val pick = pickExistingNode(snapshot, modalCardNode)
        val settings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot).copy(
            action = "longClickCenter",
            positionDraft = afterDrag,
        )
        val candidates = generateRegionSelectorCandidates(snapshot, settings, pick)
        assertTrue(candidates.isNotEmpty())
        val updated = reapplyPositionDraftToCandidates(candidates, snapshot, settings)
        assertEquals("longClickCenter", updated.first().rule.action)
        assertEquals(afterDrag.position, updated.first().rule.position)
    }

    @Test
    fun snapshotMemoryRoundTripsPositionDraftAndStaysBackwardCompatible() {
        val draft = ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.NODE,
            position = GkdPosition(
                right = GkdCoordValue.Text("-width * 0.0462"),
                top = GkdCoordValue.Text("-height * 0.0635"),
            ),
        )
        val memory = WorkspaceSnapshotMemory()
        memory.put(
            701L,
            SnapshotSelectionMemory(
                point = NodePoint(966, 716),
                nodeId = 2,
                scenarioId = "popup-ad",
                positionDraft = draft,
            ),
        )

        val parsed = WorkspaceSnapshotMemory.parse(memory.serialize())
        assertEquals(draft, parsed[701L]?.positionDraft)
        assertEquals(NodePoint(966, 716), parsed[701L]?.point)

        // Old JSON without positionDraft still parses cleanly with positionDraft = null.
        val legacyParsed = WorkspaceSnapshotMemory.parse(
            """{"702":{"nodeId":3,"scenarioId":"splash"}}""",
        )
        assertEquals(3, legacyParsed[702L]?.nodeId)
        assertNull(legacyParsed[702L]?.positionDraft)
    }

    @Test
    fun flowThreeStateBadgesTransitionHintsAndDualHardErrorGatesWorkTogether() {
        val snapshot = buildKuaishouModalSnapshot()
        val cardPick = pickExistingNode(snapshot, snapshot.nodeById.getValue(2))
        val titlePick = pickExistingNode(snapshot, snapshot.nodeById.getValue(3))

        val clickSettings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot).copy(actionDelay = null)
        val posDraft = enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = cardPick.pickedNode,
            aimPoint = PositionPixelPoint(966.0, 716.0),
        )
        val posSettings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot).copy(positionDraft = posDraft)
        val swipeSettings = DEFAULT_SWIPE_SCENE_PRESET.build(snapshot).copy(
            activityIds = snapshot.activityId.orEmpty(),
        )

        val clickCands = generateRegionSelectorCandidates(snapshot, clickSettings, titlePick)
        val posCands = generateRegionSelectorCandidates(snapshot, posSettings, cardPick)
        val swipeCands = generateRegionSelectorCandidates(snapshot, swipeSettings, cardPick)

        val step1Position = FlowWorkspaceStep(
            id = "step-1",
            snapshotId = snapshot.id,
            snapshot = snapshot,
            title = "关弹窗",
            ruleSettings = posSettings,
            pickResult = cardPick,
            candidates = posCands,
            selectedCandidateId = posCands.first().id,
        )
        val step2Click = FlowWorkspaceStep(
            id = "step-2",
            snapshotId = snapshot.id,
            snapshot = snapshot,
            title = "点确认",
            ruleSettings = clickSettings,
            pickResult = titlePick,
            candidates = clickCands,
            selectedCandidateId = clickCands.first().id,
        )
        val step3Swipe = FlowWorkspaceStep(
            id = "step-3",
            snapshotId = snapshot.id,
            snapshot = snapshot,
            title = "滑广告",
            ruleSettings = swipeSettings,
            pickResult = cardPick,
            candidates = swipeCands,
            selectedCandidateId = swipeCands.first().id,
            swipeDraft = swipeSettings.swipeDraft?.let(::ruleSwipeDraftToDomain),
        )

        val steps = listOf(step1Position, step2Click, step3Swipe)
        val badges = steps.map { formatFlowStepActionBadge(it.toFlowStepInput()) }
        assertEquals(FlowStepActionKind.POSITION, badges[0].kind)
        assertTrue(badges[0].label.startsWith("偏移 ·"))
        assertEquals(FlowStepActionKind.CLICK, badges[1].kind)
        assertEquals("点击", badges[1].label)
        assertEquals(FlowStepActionKind.SWIPE, badges[2].kind)
        assertTrue(badges[2].label.startsWith("滑动 ·"))

        // Transition hint fires after step1 (POSITION) when step2 has no actionDelay.
        val hints = collectFlowStepTransitionHints(steps.map { it.toFlowStepInput() })
        assertTrue(hints.any { it.stepId == "step-2" && it.previousActionKind == FlowStepActionKind.POSITION })

        val preview = buildFlowDraftPreview("三态混排流程", "", steps)
        assertNotNull(preview.draft)
        val validGate = validateFlowExport("三态混排流程", steps, preview.draft)
        assertTrue("合法三态流程应放行：${validGate.message}", validGate.canExport)

        // Invalid position step must be blocked by dual hard-error gate.
        val badPosDraft = updateClickPositionAxisExpression(
            draft = posDraft,
            axis = "horizontal",
            key = "right",
            value = "width ^ 2",
        )
        val badStep1 = step1Position.copy(
            ruleSettings = posSettings.copy(positionDraft = badPosDraft),
        )
        val badSteps = listOf(badStep1, step2Click, step3Swipe)
        val badGate = validateFlowExport("三态混排流程", badSteps, preview.draft)
        assertFalse(badGate.canExport)
        assertEquals("step-1", badGate.blockedStepId)
        assertEquals(FlowStepActionKind.POSITION, badGate.blockedStepKind)
        assertNotNull(badGate.fieldErrors["horizontal"])
    }

    @Test
    fun aiCandidatePositionPreviewOverrideAndRestoreUpdateVerificationInPlace() {
        val snapshot = buildKuaishouModalSnapshot()
        val desired = PositionPixelPoint(966.0, 716.0)
        val cardNode = snapshot.nodeById.getValue(2)
        val originalPos = GkdPosition(
            left = GkdCoordValue.Text("width * 0.5"),
            top = GkdCoordValue.Text("height * 0.5"),
        )
        val candidate = AiRuleCandidate(
            id = "ai-pos-1",
            title = "AI 偏移候选",
            summary = "按弹窗卡片定位关闭按钮",
            risk = "低",
            app = AppRuleDraft(
                id = snapshot.appId,
                name = "快手极速版",
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "弹窗广告",
                        rules = listOf(
                            RuleDraft(
                                key = 0,
                                matches = listOf("@ViewGroup[visibleToUser=true] > [text=\"限时邀1位好友立得\"]"),
                                activityIds = com.gkdrulebuilder.android.domain.rules.StringOrList.Single(
                                    snapshot.activityId!!,
                                ),
                                action = "clickCenter",
                                position = originalPos,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val initialAnalyzed = WorkspaceAiCandidateAnalyzer.analyzePreparedCandidates(
            snapshot = snapshot,
            pickedNode = snapshot.nodeById.getValue(1),
            candidates = listOf(candidate),
            desiredOffsetPoint = desired,
            isClickPositionMode = true,
        )
        val initialResult = initialAnalyzed.results.single()
        assertEquals(AiVerificationStatus.FAIL, initialResult.verification?.status)

        val initialPreview = resolveAiCandidatePositionPreview(
            snapshot = snapshot,
            result = initialResult,
            fallbackAnchorNode = snapshot.nodeById.getValue(1),
            desiredOffsetPoint = desired,
        )
        assertNotNull(initialPreview)
        assertEquals(cardNode.id, initialPreview!!.anchorNode?.id)
        assertEquals("wrong_position", initialPreview.deviationTier)
        assertFalse(initialPreview.isOverridden)

        // In-place adjust to target pixel (966, 716): verification transitions to PASS & marks overridden.
        val exactPos = enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = cardNode,
            aimPoint = desired,
        ).position
        val overriddenResults = applyAiCandidatePositionOverride(
            results = initialAnalyzed.results,
            candidateId = candidate.id,
            nextPosition = exactPos,
            snapshot = snapshot,
            pickedNode = snapshot.nodeById.getValue(1),
            desiredOffsetPoint = desired,
            isClickPositionMode = true,
        )
        val updatedResult = overriddenResults.single()
        assertEquals(AiVerificationStatus.PASS, updatedResult.verification?.status)
        assertEquals(originalPos, updatedResult.candidate.originalPosition)

        val updatedPreview = resolveAiCandidatePositionPreview(
            snapshot = snapshot,
            result = updatedResult,
            fallbackAnchorNode = snapshot.nodeById.getValue(1),
            desiredOffsetPoint = desired,
        )
        assertNotNull(updatedPreview)
        assertTrue(updatedPreview!!.isOverridden)
        assertEquals("exact", updatedPreview.deviationTier)

        // Restore AI original coordinates restores position and clears overridden badge.
        val restoredResults = restoreAiCandidatePositionOverride(
            results = overriddenResults,
            candidateId = candidate.id,
            snapshot = snapshot,
            pickedNode = snapshot.nodeById.getValue(1),
            desiredOffsetPoint = desired,
            isClickPositionMode = true,
        )
        val restoredResult = restoredResults.single()
        assertEquals(originalPos, restoredResult.candidate.app.groups[0].rules[0].position)
        val restoredPreview = resolveAiCandidatePositionPreview(
            snapshot = snapshot,
            result = restoredResult,
            fallbackAnchorNode = snapshot.nodeById.getValue(1),
            desiredOffsetPoint = desired,
        )
        assertNotNull(restoredPreview)
        assertFalse(restoredPreview!!.isOverridden)
    }

    @Test
    fun multimodalOverlayGeometryHandlesValidOutsideAndOutOfBoundsCoordinatesSafely() {
        val snapshot = buildKuaishouModalSnapshot()
        val cardNode = snapshot.nodeById.getValue(2)

        val valid = computeAiImageOverlayGeometry(
            snapshot = snapshot,
            highlightNode = cardNode,
            offsetPoint = PositionPixelPoint(966.0, 716.0),
            outputWidth = 540,
            outputHeight = 1170,
        )
        assertNotNull(valid.anchorRect)
        assertNotNull(valid.offsetTarget)
        assertFalse(valid.offsetTarget!!.isOutOfBounds)
        assertEquals(483f, valid.offsetTarget.x, 1f)
        assertEquals(358f, valid.offsetTarget.y, 1f)

        val oob = computeAiImageOverlayGeometry(
            snapshot = snapshot,
            highlightNode = cardNode,
            offsetPoint = PositionPixelPoint(1500.0, -50.0),
            outputWidth = 540,
            outputHeight = 1170,
        )
        assertNotNull(oob.offsetTarget)
        assertTrue(oob.offsetTarget!!.isOutOfBounds)
        assertEquals(540f, oob.offsetTarget.clampedX, 0.5f)
        assertEquals(0f, oob.offsetTarget.clampedY, 0.5f)

        // Non-finite coordinates must not crash and safely omit offset target.
        val invalid = computeAiImageOverlayGeometry(
            snapshot = snapshot,
            highlightNode = cardNode,
            offsetPoint = PositionPixelPoint(Double.NaN, Double.POSITIVE_INFINITY),
            outputWidth = 540,
            outputHeight = 1170,
        )
        assertNotNull(invalid.anchorRect)
        assertNull(invalid.offsetTarget)
    }

    @Test
    fun librarySectionsSurfacePositionBadgeCompatibilityWarningAndLegacyMigration() {
        val subJson = """
            {
              id: 1001,
              name: "偏移测试订阅",
              version: 1,
              apps: [
                {
                  id: "com.kuaishou.nebula",
                  name: "快手极速版",
                  groups: [
                    {
                      key: 1,
                      name: "规则级偏移组",
                      rules: [
                        {
                          key: 0,
                          matches: ["[text=\"限时邀1位好友立得\"][visibleToUser=true]"],
                          action: "clickCenter",
                          position: { right: "-width * 0.05", top: "-height * 0.06" }
                        }
                      ]
                    },
                    {
                      key: 2,
                      name: "历史组级偏移组",
                      action: "clickCenter",
                      position: { x: "screenWidth * 0.9", y: "screenHeight * 0.2" },
                      rules: [
                        { key: 0, matches: ["[text=\"广告\"][visibleToUser=true]"] }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val sub = parseLibrarySubscription(subJson)
        val source = LibrarySource(
            url = "https://example.com/pos-sub.json5",
            refreshedAt = 1000L,
            subscription = sub,
        )

        val sections = buildLibrarySections(listOf(source), "com.kuaishou.nebula", "")
        assertEquals(1, sections.size)
        val groups = sections.single().groups
        assertEquals(2, groups.size)

        assertTrue(groups[0].inspected.hasPosition)
        assertTrue(groups[0].inspected.compatibilityWarnings.isEmpty())

        assertTrue(groups[1].inspected.hasPosition)
        assertEquals(listOf("action", "position"), groups[1].inspected.legacyGroupLevelCoordFields)
        assertTrue(groups[1].inspected.compatibilityWarnings.isNotEmpty())

        // One-tap migration sinks legacy group-level action/position to child rules.
        val (migratedSources, changed) = applyLegacyGroupMigrationToSources(
            sources = listOf(source),
            sourceUrl = source.url,
            appId = "com.kuaishou.nebula",
            groupIndex = 1,
        )
        assertTrue(changed)
        val afterSections = buildLibrarySections(migratedSources, "com.kuaishou.nebula", "")
        val migratedGroup = afterSections.single().groups[1]
        assertTrue(migratedGroup.inspected.hasPosition)
        assertTrue(migratedGroup.inspected.legacyGroupLevelCoordFields.isEmpty())
        assertTrue(migratedGroup.inspected.compatibilityWarnings.isEmpty())
    }

    @Test
    fun testsScreenHelpersDetectAndSummarizePositionRules() {
        val posApp = AppRuleDraft(
            id = "com.kuaishou.nebula",
            name = "快手极速版",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "弹窗广告",
                    rules = listOf(
                        RuleDraft(
                            key = 0,
                            matches = listOf("[text=\"限时邀1位好友立得\"][visibleToUser=true]"),
                            action = "clickCenter",
                            position = GkdPosition(
                                right = GkdCoordValue.Text("-width * 0.0462"),
                                top = GkdCoordValue.Text("-height * 0.0635"),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val posItem = InlineRuleTestItem(
            id = "t-pos",
            source = InlineTestSource.OFFLINE_SELECTOR,
            mode = InlineAiMode.SINGLE,
            sourceKey = "k-pos",
            title = "偏移规则",
            summary = "",
            app = posApp,
            status = InlineTestStatus.TESTING,
            canImport = false,
            createdAt = 1L,
            updatedAt = 2L,
        )
        assertTrue(inlineTestItemHasPosition(posItem))
        val summary = inlineTestItemPositionSummary(posItem)
        assertNotNull(summary)
        assertTrue(summary!!.contains("按节点"))

        val plainItem = posItem.copy(
            id = "t-plain",
            app = AppRuleDraft(
                id = "com.demo",
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "普通点击",
                        rules = listOf(RuleDraft(key = 0, matches = listOf("[text=\"跳过\"]"))),
                    ),
                ),
            ),
        )
        assertFalse(inlineTestItemHasPosition(plainItem))
        assertNull(inlineTestItemPositionSummary(plainItem))
    }

    @Test
    fun positionHardErrorsForRejectsGroupLevelPositionAndIncompatibleClickAction() {
        val snapshot = buildKuaishouModalSnapshot()
        val cardNode = snapshot.nodeById.getValue(2)
        val groupLevelApp = AppRuleDraft(
            id = snapshot.appId,
            name = "快手极速版",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "错误组级偏移",
                    action = "clickCenter",
                    position = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.5"),
                        y = GkdCoordValue.Text("screenHeight * 0.5"),
                    ),
                    rules = listOf(
                        RuleDraft(
                            key = 0,
                            matches = listOf("[text=\"限时邀1位好友立得\"][visibleToUser=true]"),
                        ),
                    ),
                ),
            ),
        )
        val groupErrors = positionHardErrorsFor(groupLevelApp, snapshot, cardNode)
        assertTrue("组级 position 应被硬拦截", groupErrors.isNotEmpty())

        val badActionApp = AppRuleDraft(
            id = snapshot.appId,
            name = "快手极速版",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "错误动作偏移",
                    rules = listOf(
                        RuleDraft(
                            key = 0,
                            matches = listOf("[text=\"限时邀1位好友立得\"][visibleToUser=true]"),
                            action = "click",
                            position = GkdPosition(
                                right = GkdCoordValue.Text("-width * 0.05"),
                                top = GkdCoordValue.Text("-height * 0.05"),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val actionErrors = positionHardErrorsFor(badActionApp, snapshot, cardNode)
        assertTrue("action=click + position 应被硬拦截", actionErrors.isNotEmpty())
    }

    @Test
    fun feedbackRowSelectsPositionRootCauseOptionsAndEncoderHandlesEmptyBytesSafely() {
        val snapshot = buildKuaishouModalSnapshot()
        val posCandidate = AiRuleCandidate(
            id = "pos-cand",
            title = "偏移候选",
            summary = "",
            risk = "",
            app = AppRuleDraft(
                id = snapshot.appId,
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "弹窗",
                        rules = listOf(
                            RuleDraft(
                                key = 0,
                                matches = listOf("[text=\"限时邀1位好友立得\"][visibleToUser=true]"),
                                action = "clickCenter",
                                position = GkdPosition(
                                    right = GkdCoordValue.Text("-width * 0.05"),
                                    top = GkdCoordValue.Text("-height * 0.05"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val posOptions = resolveFeedbackOptionsForRow(posCandidate, forcePositionOptions = false)
        assertEquals(
            listOf(
                "position-no-trigger",
                "position-false-trigger",
                "position-off-target",
                "position-no-effect",
                "other",
            ),
            posOptions.map { it.value },
        )

        val plainCandidate = posCandidate.copy(
            id = "plain-cand",
            app = AppRuleDraft(
                id = snapshot.appId,
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "普通点击",
                        rules = listOf(RuleDraft(key = 0, matches = listOf("[text=\"跳过\"]"))),
                    ),
                ),
            ),
        )
        val forcedPosOptions = resolveFeedbackOptionsForRow(plainCandidate, forcePositionOptions = true)
        assertEquals(posOptions, forcedPosOptions)
        val normalOptions = resolveFeedbackOptionsForRow(plainCandidate, forcePositionOptions = false)
        assertFalse(normalOptions.any { it.value.startsWith("position-") })

        // Empty screenshot bytes return null gracefully without crashing.
        assertNull(
            AndroidWorkspaceAiImageEncoder.encodeWithOffset(
                snapshot = snapshot,
                highlightNode = snapshot.nodeById.getValue(2),
                offsetPoint = PositionPixelPoint(966.0, 716.0),
                screenshotBytes = ByteArray(0),
                mimeType = "image/png",
            ),
        )
    }

    @Test
    fun collectCandidateActionHardErrorsValidatesAgainstMatchedRuleAnchorNode() {
        val snapshot = buildKuaishouModalSnapshot()
        val fullscreenPickNode = snapshot.nodeById.getValue(1) // [0, 0, 1080, 2340]
        val modalCardNode = snapshot.nodeById.getValue(2) // [150, 770, 930, 1620] (780x850)

        // 1) AI 改选弹窗卡片作锚点 + 右上角外侧微偏移：
        // 在旧全屏 pickNode 下 right=-width*0.05 -> x=1134 越界，但在弹窗卡片下 x=969, y=719 完全合法！
        val reanchoredValidCandidate = AiRuleCandidate(
            id = "ai-reanchored-valid",
            title = "改锚卡片微外偏移",
            summary = "",
            risk = "",
            app = AppRuleDraft(
                id = snapshot.appId,
                name = "快手极速版",
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "弹窗广告",
                        rules = listOf(
                            RuleDraft(
                                key = 0,
                                matches = listOf("@ViewGroup[visibleToUser=true] > [text=\"限时邀1位好友立得\"]"),
                                action = "clickCenter",
                                position = GkdPosition(
                                    right = GkdCoordValue.Text("-width * 0.05"),
                                    top = GkdCoordValue.Text("-height * 0.06"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val analyzedValid = WorkspaceAiCandidateAnalyzer.analyzePreparedCandidates(
            snapshot = snapshot,
            pickedNode = fullscreenPickNode,
            candidates = listOf(reanchoredValidCandidate),
            desiredOffsetPoint = PositionPixelPoint(966.0, 716.0),
            isClickPositionMode = true,
        ).results.single()
        assertEquals(listOf(modalCardNode.id), analyzedValid.hitNodeIds)
        val validErrors = collectCandidateActionHardErrors(
            result = analyzedValid,
            snapshot = snapshot,
            fallbackNode = fullscreenPickNode,
        )
        assertTrue(
            "AI 新锚点下合法的微外偏移不应被旧全屏 pickNode 误杀：${validErrors.allErrors}",
            validErrors.allErrors.isEmpty(),
        )

        // 2) 反例：在 AI 新锚点卡片下 right=-width*0.3 -> x=930+234=1164 > 1080 越界，必须拦截！
        val reanchoredOobCandidate = reanchoredValidCandidate.copy(
            id = "ai-reanchored-oob",
            app = reanchoredValidCandidate.app.copy(
                groups = listOf(
                    reanchoredValidCandidate.app.groups[0].copy(
                        rules = listOf(
                            reanchoredValidCandidate.app.groups[0].rules[0].copy(
                                position = GkdPosition(
                                    right = GkdCoordValue.Text("-width * 0.3"),
                                    top = GkdCoordValue.Text("height * 0.1"),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val analyzedOob = WorkspaceAiCandidateAnalyzer.analyzePreparedCandidates(
            snapshot = snapshot,
            pickedNode = fullscreenPickNode,
            candidates = listOf(reanchoredOobCandidate),
            desiredOffsetPoint = PositionPixelPoint(966.0, 716.0),
            isClickPositionMode = true,
        ).results.single()
        val oobErrors = collectCandidateActionHardErrors(
            result = analyzedOob,
            snapshot = snapshot,
            fallbackNode = fullscreenPickNode,
        )
        assertTrue("AI 新锚点下越界的偏移必须拦截", oobErrors.positionErrors.isNotEmpty())
        assertTrue(oobErrors.positionErrors.any { it.contains("越界") })
    }

    @Test
    fun workspaceUiStateOverlaysAiDragPreviewAndDerivesLongClickAction() {
        val snapshot = buildKuaishouModalSnapshot()
        val cardNode = snapshot.nodeById.getValue(2)
        val initialPos = GkdPosition(
            left = GkdCoordValue.Text("width * 0.5"),
            top = GkdCoordValue.Text("height * 0.5"),
        )
        val longClickCandidate = AiRuleCandidate(
            id = "ai-long-click",
            title = "长按偏移候选",
            summary = "",
            risk = "",
            app = AppRuleDraft(
                id = snapshot.appId,
                name = "快手极速版",
                groups = listOf(
                    AppRuleGroupDraft(
                        key = 0,
                        name = "长按弹窗",
                        rules = listOf(
                            RuleDraft(
                                key = 0,
                                matches = listOf("@ViewGroup[visibleToUser=true] > [text=\"限时邀1位好友立得\"]"),
                                action = "longClickCenter",
                                position = initialPos,
                            ),
                        ),
                    ),
                ),
            ),
        )
        val analyzed = WorkspaceAiCandidateAnalyzer.analyzePreparedCandidates(
            snapshot = snapshot,
            pickedNode = cardNode,
            candidates = listOf(longClickCandidate),
            desiredOffsetPoint = PositionPixelPoint(966.0, 716.0),
            isClickPositionMode = true,
        ).results.single()

        val basePreview = resolveAiCandidatePositionPreview(
            snapshot = snapshot,
            result = analyzed,
            fallbackAnchorNode = cardNode,
            desiredOffsetPoint = PositionPixelPoint(966.0, 716.0),
        )
        assertNotNull(basePreview)
        assertTrue("longClickCenter 候选应推导出 preservesLongClickAction=true", basePreview!!.preservesLongClickAction)

        val draggedPos = GkdPosition(
            right = GkdCoordValue.Text("-width * 0.05"),
            top = GkdCoordValue.Text("-height * 0.06"),
        )
        val draggedEval = com.gkdrulebuilder.android.domain.rules.GkdPositionEvaluation(
            x = 969.0,
            y = 719.0,
            inBounds = true,
        )
        val uiWithDrag = WorkspaceUiState(
            snapshotIds = listOf(snapshot.id),
            mode = com.gkdrulebuilder.android.nativeui.WorkspaceMode.SINGLE,
            activeTab = WorkspaceTab.PROMPT,
            loadState = WorkspaceLoadState.Ready(
                com.gkdrulebuilder.android.nativeui.LoadedSnapshotBundle(
                    snapshot = snapshot,
                    screenshotBytes = ByteArray(0),
                    screenshotMimeType = "image/png",
                ),
            ),
            promptState = WorkspacePromptState(
                results = listOf(analyzed),
                selectedCandidateId = longClickCandidate.id,
            ),
            aiPositionDragPreview = AiPositionDragPreview(
                candidateId = longClickCandidate.id,
                position = draggedPos,
                evaluation = draggedEval,
            ),
        )
        val activeOverlayPreview = uiWithDrag.activeAiPositionPreview
        assertNotNull(activeOverlayPreview)
        assertEquals(draggedPos, activeOverlayPreview!!.position)
        assertEquals(draggedEval, activeOverlayPreview.evaluation)
        assertTrue(activeOverlayPreview.preservesLongClickAction)
        // Session/Prompt 原候选结果未被每帧改动
        assertEquals(initialPos, uiWithDrag.promptState.results.single().candidate.app.groups[0].rules[0].position)
    }

    @Test
    fun canCopyFlowJson5StaysEnabledWhenFlowHasValidationErrorSoClickCanFocusError() {
        val snapshot = buildKuaishouModalSnapshot()
        val cardPick = pickExistingNode(snapshot, snapshot.nodeById.getValue(2))
        val badDraft = ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.CUSTOM,
            position = GkdPosition(
                left = GkdCoordValue.Text("width ^ 2"),
                top = GkdCoordValue.Text("height * 0.5"),
            ),
        )
        val settings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot).copy(positionDraft = badDraft)
        val cands = generateRegionSelectorCandidates(snapshot, settings, cardPick)
        val step = FlowWorkspaceStep(
            id = "step-bad",
            snapshotId = snapshot.id,
            snapshot = snapshot,
            title = "错误步骤",
            ruleSettings = settings,
            pickResult = cardPick,
            candidates = cands,
            selectedCandidateId = cands.first().id,
        )
        val preview = buildFlowDraftPreview("含错流程", "", listOf(step))
        val uiState = WorkspaceUiState(
            snapshotIds = listOf(snapshot.id),
            mode = com.gkdrulebuilder.android.nativeui.WorkspaceMode.FLOW,
            steps = listOf(step),
            activeStepId = step.id,
            flowName = "含错流程",
            flowDraft = preview.draft,
            flowPreview = preview.preview,
        )
        assertFalse(uiState.flowExportValidation.canExport)
        assertTrue("校验失败时按钮仍可点击以触发首错聚焦（AGENTS.md）", uiState.canCopyFlowJson5)
        assertTrue(uiState.canImportFlowToGkd)
    }

    @Test
    fun validateClickPositionDraftMapsVerticalDivByZeroToVerticalFieldOnly() {
        val snapshot = buildKuaishouModalSnapshot()
        val cardNode = snapshot.nodeById.getValue(2)

        val vDivZero = ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.CUSTOM,
            position = GkdPosition(
                left = GkdCoordValue.Text("width * 0.5"),
                top = GkdCoordValue.Text("100 / (height - height)"),
            ),
        )
        val vValidation = validateClickPositionDraft(vDivZero, snapshot, cardNode)
        assertNull("纵轴除零不应错标到 horizontal", vValidation.fieldErrors["horizontal"])
        assertNotNull("纵轴除零应标到 vertical", vValidation.fieldErrors["vertical"])

        val hDivZero = ClickPositionDraftConfig(
            enabled = true,
            anchor = ClickPositionAnchor.CUSTOM,
            position = GkdPosition(
                left = GkdCoordValue.Text("100 / (width - width)"),
                top = GkdCoordValue.Text("height * 0.5"),
            ),
        )
        val hValidation = validateClickPositionDraft(hDivZero, snapshot, cardNode)
        assertNotNull("横轴除零应标到 horizontal", hValidation.fieldErrors["horizontal"])
        assertNull("横轴除零不应错标到 vertical", hValidation.fieldErrors["vertical"])
    }

    @Test
    fun inlineTestItemPositionSummaryMarksLegacyGroupLevelPositionAsIgnored() {
        val legacyApp = AppRuleDraft(
            id = "com.kuaishou.nebula",
            name = "快手极速版",
            groups = listOf(
                AppRuleGroupDraft(
                    key = 0,
                    name = "遗留组级偏移",
                    action = "clickCenter",
                    position = GkdPosition(
                        x = GkdCoordValue.Text("screenWidth * 0.9"),
                        y = GkdCoordValue.Text("screenHeight * 0.2"),
                    ),
                    rules = listOf(RuleDraft(key = 0, matches = listOf("[text=\"关闭\"]"))),
                ),
            ),
        )
        val item = InlineRuleTestItem(
            id = "t-legacy",
            source = InlineTestSource.OFFLINE_SELECTOR,
            mode = InlineAiMode.SINGLE,
            sourceKey = "k-legacy",
            title = "遗留测试",
            summary = "",
            app = legacyApp,
            status = InlineTestStatus.TESTING,
            canImport = false,
            createdAt = 1L,
            updatedAt = 2L,
        )
        val summary = inlineTestItemPositionSummary(item)
        assertNotNull(summary)
        assertTrue(summary!!.contains("组级遗留"))
        assertTrue(summary.contains("GKD 已忽略"))
        assertTrue(summary.contains("请迁移"))
    }

    @Test
    fun promptLooksLikePositionMatchesOnlyExactContractMarkersAndSerializesIntCoordsCleanly() {
        assertFalse(
            "节点文本偶含“点击偏移”字样不应误判为点击偏移模式",
            promptLooksLikePosition("目标节点 text=\"请勿使用点击偏移\" clickable=true"),
        )
        assertTrue(promptLooksLikePosition("GKD v1.13+ 点击偏移规则硬约束"))
        assertTrue(promptLooksLikePosition("用户当前点击偏移参考"))
        assertTrue(promptLooksLikePosition("【点击偏移规则】本步为点击偏移步骤"))
        assertTrue(promptLooksLikePosition("  - 参考 position: {\"left\":100,\"top\":200}"))

        val snapshot = buildKuaishouModalSnapshot()
        val cardPick = pickExistingNode(snapshot, snapshot.nodeById.getValue(2))
        val settings = DEFAULT_CLICK_SCENE_PRESET.build(snapshot).copy(
            positionDraft = ClickPositionDraftConfig(
                enabled = true,
                anchor = ClickPositionAnchor.NODE,
                position = GkdPosition(
                    left = GkdCoordValue.Number(100.0),
                    top = GkdCoordValue.Number(200.0),
                ),
            ),
        )
        val prompt = buildSingleHelpPrompt(
            snapshot = snapshot,
            pickResult = cardPick,
            ruleSettings = settings,
            extraFeatureNodes = emptyList(),
        )
        assertTrue(promptLooksLikePosition(prompt))
        assertTrue("整数坐标应输出 100 而非 100.0", prompt.contains("\"left\":100"))
        assertTrue("整数坐标应输出 200 而非 200.0", prompt.contains("\"top\":200"))
        assertFalse(prompt.contains("100.0"))
        assertFalse(prompt.contains("200.0"))
    }
}

private fun buildKuaishouModalSnapshot(): NormalizedSnapshot = normalizeSnapshot(
    RawGkdSnapshot(
        id = 701L,
        appId = "com.kuaishou.nebula",
        activityId = "com.yxcorp.gifshow.HomeActivity",
        appInfo = SnapshotAppInfo(id = "com.kuaishou.nebula", name = "快手极速版"),
        screenWidth = 1080,
        screenHeight = 2340,
        isLandscape = false,
        nodes = listOf(
            modalTestNode(0, -1, "android.widget.FrameLayout", 0, 0, 1080, 2340, childCount = 1, depth = 0),
            modalTestNode(1, 0, "android.view.ViewGroup", 0, 0, 1080, 2340, childCount = 1, depth = 1, clickable = false),
            modalTestNode(2, 1, "android.view.ViewGroup", 150, 770, 930, 1620, childCount = 2, depth = 2, clickable = false),
            modalTestNode(
                3,
                2,
                "android.widget.TextView",
                225,
                865,
                855,
                955,
                depth = 3,
                index = 0,
                text = "限时邀1位好友立得",
                textQf = true,
            ),
            modalTestNode(
                4,
                2,
                "android.widget.Button",
                255,
                1380,
                825,
                1515,
                depth = 3,
                index = 1,
                text = "去微信邀请好友",
                clickable = true,
                textQf = true,
            ),
        ),
    ),
    "kuaishou-modal-test",
)

private fun modalTestNode(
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
    text: String? = null,
    clickable: Boolean = false,
    textQf: Boolean = false,
): SnapshotNode = SnapshotNode(
    id = id,
    pid = pid,
    idQf = false,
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
        text = text,
        clickable = clickable,
        visibleToUser = true,
    ),
)
