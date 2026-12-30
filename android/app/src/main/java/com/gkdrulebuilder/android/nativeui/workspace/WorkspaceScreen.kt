package com.gkdrulebuilder.android.nativeui.workspace

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gkdrulebuilder.android.device.DeviceServiceError
import com.gkdrulebuilder.android.device.DeviceSnapshotSummary
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.nodeLabel
import com.gkdrulebuilder.android.domain.rules.CANDIDATE_FILTER_OPTIONS
import com.gkdrulebuilder.android.domain.rules.CandidateFilterCategory
import com.gkdrulebuilder.android.domain.rules.CandidateGuidanceTone
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.MvpStrategyName
import com.gkdrulebuilder.android.domain.rules.RULE_ACTION_NAMES
import com.gkdrulebuilder.android.domain.rules.RiskLevel
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.RuleSettingsPreset
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.countCandidateFilters
import com.gkdrulebuilder.android.domain.rules.createAppRuleDraft
import com.gkdrulebuilder.android.domain.rules.detectPositionAnchor
import com.gkdrulebuilder.android.domain.rules.filterCandidates
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.domain.rules.getCandidateGuidance
import com.gkdrulebuilder.android.domain.rules.selectFallbackCandidates
import com.gkdrulebuilder.android.domain.rules.stringifyRuleDraft
import com.gkdrulebuilder.android.domain.swipe.SwipeScreenSize
import com.gkdrulebuilder.android.domain.swipe.SwipeTriggerBounds
import com.gkdrulebuilder.android.domain.swipe.formatSwipeSummary
import com.gkdrulebuilder.android.domain.swipe.resolveSwipeDraftToArg
import com.gkdrulebuilder.android.nativeui.CanvasPickIntent
import com.gkdrulebuilder.android.nativeui.StudioAppController
import com.gkdrulebuilder.android.nativeui.StudioMessageTone
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import com.gkdrulebuilder.android.nativeui.hasActivePickSubmode
import com.gkdrulebuilder.android.nativeui.design.GkdBottomSheetShell
import com.gkdrulebuilder.android.nativeui.design.GkdCard
import com.gkdrulebuilder.android.nativeui.design.GkdCircleIconButton
import com.gkdrulebuilder.android.nativeui.design.GkdCyberScanlineOverlay
import com.gkdrulebuilder.android.nativeui.design.GkdLucideIcons
import com.gkdrulebuilder.android.nativeui.design.GkdPillTone
import com.gkdrulebuilder.android.nativeui.design.GkdPrimaryButton
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentOption
import com.gkdrulebuilder.android.nativeui.design.GkdSegmentedControl
import com.gkdrulebuilder.android.nativeui.design.GkdStatusPill
import com.gkdrulebuilder.android.nativeui.design.GkdTheme
import com.gkdrulebuilder.android.nativeui.design.GkdTonalButton
import com.gkdrulebuilder.android.nativeui.snapshotAppName

/**
 * 全屏选点工作台：顶部暗灰舞台大卡（Meta 栏 / 点击滑动切换 / 放大镜画布 / 目标与特征条）+
 * 图标+中文子标签栏 + 五标签内容面板（场景 / 候选 / Prompt / 步骤 / AI）与全部候选抽屉。
 */
@Composable
fun WorkspaceScreen(
    controller: StudioAppController,
    snapshotIds: List<Long>,
    mode: WorkspaceMode,
    modifier: Modifier = Modifier,
) {
    val appContext = LocalContext.current.applicationContext
    val workspaceController = remember(snapshotIds, mode) {
        WorkspaceController(
            controller = controller,
            snapshotIds = snapshotIds,
            mode = mode,
            context = appContext,
        )
    }
    LaunchedEffect(workspaceController) {
        workspaceController.loadActiveIfNeeded()
    }
    DisposableEffect(workspaceController) {
        onDispose { workspaceController.close() }
    }

    val state = workspaceController.uiState
    val readySnapshot = state.readyBundle?.snapshot
    val activeSnapshotId = state.activeSnapshotId
    val activeSummary = controller.snapshots.firstOrNull { it.id == activeSnapshotId }
    val appTitle = resolveWorkspaceAppTitle(readySnapshot, activeSummary, activeSnapshotId)
    val activeSnapshotLabel = activeSnapshotId?.let { id ->
        controller.snapshotNames[id]?.takeIf { it.isNotBlank() } ?: "快照 #$id"
    } ?: "未选择快照"
    val tokens = GkdTheme.tokens

    val drawerOpen = state.candidateDrawerOpen
    val pickArmed = hasActivePickSubmode(state.pickIntent)
    BackHandler(enabled = drawerOpen || pickArmed) {
        if (drawerOpen) {
            workspaceController.closeCandidateDrawer()
        } else {
            workspaceController.cancelPickIntent()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.bg),
    ) {
        GkdCyberScanlineOverlay()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            when (val loadState = state.loadState) {
                WorkspaceLoadState.Idle, is WorkspaceLoadState.Loading -> WorkspaceLoadingContent(
                    snapshotId = activeSnapshotId,
                    snapshotLabel = activeSnapshotLabel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )

                is WorkspaceLoadState.Failed -> WorkspaceErrorContent(
                    error = loadState.error,
                    snapshotLabel = activeSnapshotLabel,
                    onRetry = { workspaceController.retryLoad() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )

                is WorkspaceLoadState.Ready -> {
                    val bundle = loadState.bundle
                    val isSwipeMode = state.actionMode == ACTION_MODE_SWIPE
                    val aiPositionPreview = state.activeAiPositionPreview
                    val isClickPositionActive = state.isClickPositionEnabled || aiPositionPreview != null
                    val currentSwipeDraft = state.swipeDraft ?: defaultSwipeDraft()
                    val swipeOverlayDraft = if (isSwipeMode && state.pickResult != null) {
                        currentSwipeDraft
                    } else {
                        null
                    }
                    val magnifierEnabled = !(
                        isSwipeMode &&
                            state.pickResult != null &&
                            state.pickIntent == CanvasPickIntent.NORMAL
                        )
                    val tabs = if (state.mode == WorkspaceMode.FLOW) {
                        listOf(
                            WorkspaceTab.SCENE,
                            WorkspaceTab.CANDIDATES,
                            WorkspaceTab.PROMPT,
                            WorkspaceTab.STEPS,
                            WorkspaceTab.AI,
                        )
                    } else {
                        listOf(
                            WorkspaceTab.SCENE,
                            WorkspaceTab.CANDIDATES,
                            WorkspaceTab.PROMPT,
                            WorkspaceTab.AI,
                        )
                    }
                    val pageScrollState = rememberScrollState()
                    val screenHeightDp = LocalConfiguration.current.screenHeightDp.toFloat()
                    val canvasStageHeight = computeCanvasStageHeightDp(screenHeightDp).dp
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(pageScrollState)
                            .padding(bottom = 24.dp),
                    ) {
                            GkdCard(
                                modifier = Modifier.fillMaxWidth(),
                                padding = PaddingValues(10.dp),
                            ) {
                                WorkspaceHeader(
                                    appTitle = appTitle,
                                    mode = state.mode,
                                    actionMode = state.actionMode,
                                    activeTestingCount = controller.activeTestingCount,
                                    onBack = { workspaceController.exitWorkspace() },
                                    onSelectMode = { workspaceController.setWorkspaceMode(it) },
                                    onOpenTests = { workspaceController.openTestsTab() },
                                    onSelectActionMode = { workspaceController.switchActionMode(it) },
                                )
                                if (state.mode == WorkspaceMode.FLOW) {
                                    Spacer(Modifier.height(8.dp))
                                    FlowStepRail(
                                        steps = state.steps,
                                        activeStepId = state.activeStepId,
                                        isLoading = state.isPreparingFlow,
                                        canAddStep = state.readyBundle != null && !state.isPreparingFlow,
                                        onSelectStep = { workspaceController.selectFlowStep(it) },
                                        onAddStep = { workspaceController.addFlowStep() },
                                        onRemoveStep = { workspaceController.removeFlowStep(it) },
                                        onMoveStepUp = { workspaceController.moveFlowStep(it, -1) },
                                        onMoveStepDown = { workspaceController.moveFlowStep(it, 1) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else if (state.hasMultipleSnapshots) {
                                    Spacer(Modifier.height(8.dp))
                                    SnapshotSwitcher(
                                        index = state.activeIndex,
                                        total = snapshotIds.size,
                                        snapshotLabel = activeSnapshotLabel,
                                        onPrevious = { workspaceController.previousSnapshot() },
                                        onNext = { workspaceController.nextSnapshot() },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                if (state.showLargeContainerOffsetBanner) {
                                    val aim = state.lastAimedPoint ?: state.pickResult?.point
                                    if (aim != null) {
                                        Spacer(Modifier.height(6.dp))
                                        LargeContainerOffsetBanner(
                                            aimX = aim.x,
                                            aimY = aim.y,
                                            onEnableOffset = {
                                                workspaceController.enableClickPositionFromLastAim()
                                            },
                                            onDismiss = {
                                                workspaceController.dismissLargeContainerOffsetBanner()
                                            },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                ScreenshotMagnifierCanvas(
                                    snapshot = bundle.snapshot,
                                    screenshotBytes = bundle.screenshotBytes,
                                    pickResult = state.pickResult,
                                    hitNodes = state.hitNodes,
                                    supportNodes = state.supportNodes,
                                    onPointSelected = { point -> workspaceController.selectPoint(point) },
                                    extraFeatureNodes = state.extraFeatureNodes,
                                    swipeDraft = swipeOverlayDraft,
                                    magnifierEnabled = magnifierEnabled,
                                    onSwipePixelsChanged = { points, commit ->
                                        workspaceController.updateSwipeFromPixels(points, commit)
                                    },
                                    clickPositionOverlay = state.canvasClickPositionOverlay,
                                    isClickPositionMode = isClickPositionActive,
                                    pickIntent = if (aiPositionPreview != null) {
                                        CanvasPickIntent.ADJUST_OFFSET
                                    } else {
                                        state.pickIntent
                                    },
                                    onOffsetPointChanged = { point, commit ->
                                        workspaceController.updateClickPositionFromCanvas(point, commit)
                                    },
                                    onOffsetDragCancelled = {
                                        workspaceController.cancelAiPositionDragPreview()
                                    },
                                    onSelectCanvasIntent = if (state.isClickPositionEnabled && aiPositionPreview == null) {
                                        { intent -> workspaceController.setClickPositionCanvasIntent(intent) }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(canvasStageHeight),
                                )
                                if (isSwipeMode) {
                                    Spacer(Modifier.height(8.dp))
                                    SwipeTrajectoryBar(
                                        snapshot = bundle.snapshot,
                                        triggerNode = state.pickResult?.pickedNode,
                                        draft = currentSwipeDraft,
                                        fieldErrors = state.swipeFieldErrors,
                                        hardErrors = state.swipeHardErrors,
                                        softWarnings = state.swipeSoftWarnings,
                                        focusErrorTrigger = state.swipeFocusErrorTick,
                                        repickArmed = state.pickIntent == CanvasPickIntent.REPICK,
                                        addFeatureArmed = state.pickIntent == CanvasPickIntent.ADD_FEATURE,
                                        extraFeatures = state.extraFeatureChipItems,
                                        onToggleRepick = { workspaceController.toggleRepick() },
                                        onToggleAddFeature = { workspaceController.toggleAddFeature() },
                                        onRemoveExtraFeature = { workspaceController.removeExtraFeature(it) },
                                        onDraftChange = { workspaceController.updateSwipeDraft(it) },
                                        onApplyDirection = {
                                            workspaceController.applySwipeDirection(it)
                                        },
                                        onSwitchAnchor = {
                                            workspaceController.switchSwipeAnchor(it)
                                        },
                                    )
                                } else if (aiPositionPreview != null) {
                                    Spacer(Modifier.height(8.dp))
                                    val previewDraft = ClickPositionDraftConfig(
                                        enabled = true,
                                        anchor = detectPositionAnchor(aiPositionPreview.position),
                                        position = aiPositionPreview.position,
                                    )
                                    val previewValidation = remember(
                                        previewDraft,
                                        bundle.snapshot.id,
                                        aiPositionPreview.anchorNode?.id,
                                    ) {
                                        validateClickPositionDraft(
                                            draft = previewDraft,
                                            snapshot = bundle.snapshot,
                                            anchorNode = aiPositionPreview.anchorNode,
                                        )
                                    }
                                    ClickPositionBar(
                                        snapshot = bundle.snapshot,
                                        anchorNode = aiPositionPreview.anchorNode,
                                        draft = previewDraft,
                                        evaluation = aiPositionPreview.evaluation ?: previewValidation.evaluation,
                                        fieldErrors = previewValidation.fieldErrors,
                                        hardErrors = previewValidation.hardErrors,
                                        softWarnings = previewValidation.softWarnings,
                                        focusErrorTrigger = state.positionFocusErrorTick,
                                        repickAnchorArmed = false,
                                        addFeatureArmed = false,
                                        extraFeatures = emptyList(),
                                        preservesLongClickAction = aiPositionPreview.preservesLongClickAction,
                                        onToggleAddFeature = {},
                                        onRemoveExtraFeature = {},
                                        onDisableOffset = {
                                            workspaceController.restoreActiveAiCandidatePosition()
                                        },
                                        onSwitchAnchor = { workspaceController.switchClickPositionAnchor(it) },
                                        onNudge = { dx, dy -> workspaceController.nudgeClickPosition(dx, dy) },
                                        onExpressionChange = { axis, key, value ->
                                            workspaceController.updateClickPositionExpression(axis, key, value)
                                        },
                                        onSwitchAxisKey = { axis, newKey ->
                                            workspaceController.switchClickPositionAxisKey(axis, newKey)
                                        },
                                        allowAddFeature = false,
                                        showDisableButton = aiPositionPreview.isOverridden,
                                        disableLabel = "恢复 AI 原坐标",
                                        isDisableActionDestructive = false,
                                    )
                                } else if (state.isClickPositionEnabled && state.ruleSettings.positionDraft != null) {
                                    Spacer(Modifier.height(8.dp))
                                    ClickPositionBar(
                                        snapshot = bundle.snapshot,
                                        anchorNode = state.pickResult?.pickedNode,
                                        draft = state.ruleSettings.positionDraft,
                                        evaluation = state.positionEvaluation,
                                        fieldErrors = state.positionFieldErrors,
                                        hardErrors = state.positionHardErrors,
                                        softWarnings = state.positionSoftWarnings,
                                        focusErrorTrigger = state.positionFocusErrorTick,
                                        repickAnchorArmed = state.pickIntent == CanvasPickIntent.REPICK_ANCHOR,
                                        addFeatureArmed = state.pickIntent == CanvasPickIntent.ADD_FEATURE,
                                        extraFeatures = state.extraFeatureChipItems,
                                        preservesLongClickAction = state.ruleSettings.action == "longClickCenter" ||
                                            state.selectedCandidate?.rule?.action == "longClickCenter",
                                        onToggleAddFeature = { workspaceController.toggleAddFeature() },
                                        onRemoveExtraFeature = { workspaceController.removeExtraFeature(it) },
                                        onDisableOffset = { workspaceController.disableClickPositionMode() },
                                        onSwitchAnchor = { workspaceController.switchClickPositionAnchor(it) },
                                        onNudge = { dx, dy -> workspaceController.nudgeClickPosition(dx, dy) },
                                        onExpressionChange = { axis, key, value ->
                                            workspaceController.updateClickPositionExpression(axis, key, value)
                                        },
                                        onSwitchAxisKey = { axis, newKey ->
                                            workspaceController.switchClickPositionAxisKey(axis, newKey)
                                        },
                                    )
                                } else {
                                    state.pickResult?.let { pick ->
                                        Spacer(Modifier.height(8.dp))
                                        FeatureChipBar(
                                            primaryLabel = nodeDisplayLabel(pick.pickedNode),
                                            extraFeatures = state.extraFeatureChipItems,
                                            addFeatureArmed = state.pickIntent == CanvasPickIntent.ADD_FEATURE,
                                            canAddFeature = state.extraFeatureChipItems.size <
                                                MAX_EXTRA_FEATURE_NODES,
                                            onToggleAddFeature = { workspaceController.toggleAddFeature() },
                                            onRemoveExtraFeature = {
                                                workspaceController.removeExtraFeature(it)
                                            },
                                            showClickPositionToggle = true,
                                            clickPositionEnabled = state.isClickPositionEnabled,
                                            onToggleClickPosition = {
                                                workspaceController.toggleClickPositionMode()
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(tokens.cardGap))
                            WorkspaceTabBarCard(
                                tabs = tabs,
                                activeTab = state.activeTab,
                                onTabSelected = { workspaceController.selectTab(it) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(tokens.cardGap))
                            GkdCard(
                                modifier = Modifier.fillMaxWidth(),
                                padding = PaddingValues(
                                    horizontal = tokens.cardPad,
                                    vertical = 14.dp,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                when (state.activeTab) {
                                    WorkspaceTab.SCENE -> SceneTabContent(
                                        state = state,
                                        snapshot = bundle.snapshot,
                                        onSelectPreset = { workspaceController.selectScenePreset(it) },
                                    )

                                    WorkspaceTab.CANDIDATES -> CandidateTabContent(
                                        snapshot = bundle.snapshot,
                                        state = state,
                                        onSelectCandidate = { workspaceController.selectGeneratedCandidate(it) },
                                        onOpenDrawer = { workspaceController.openCandidateDrawer() },
                                        onTestCandidate = { candidateId ->
                                            workspaceController.selectGeneratedCandidate(candidateId)
                                            workspaceController.startSelectedCandidateTest()
                                        },
                                        onCopyJson5 = { candidateId ->
                                            workspaceController.selectGeneratedCandidate(candidateId)
                                            workspaceController.copyJson5()
                                        },
                                        onImportToGkd = { candidateId ->
                                            workspaceController.selectGeneratedCandidate(candidateId)
                                            workspaceController.importToGkd()
                                        },
                                    )

                                    WorkspaceTab.PROMPT -> WorkspacePromptPanel(
                                        state = state,
                                        snapshot = bundle.snapshot,
                                        onCopyHelpPrompt = { workspaceController.copyHelpPrompt() },
                                        onPasteTextChange = {
                                            workspaceController.updatePromptPasteText(it)
                                        },
                                        onParseReply = { workspaceController.parseExternalAiReply() },
                                        onSelectCandidate = {
                                            workspaceController.selectPromptCandidate(it)
                                        },
                                        onAddToTest = {
                                            workspaceController.addPromptCandidateToTest(it)
                                        },
                                        onCopyJson5 = {
                                            workspaceController.copyPromptCandidateJson5(it)
                                        },
                                        onImportToGkd = {
                                            workspaceController.importPromptCandidateToGkd(it)
                                        },
                                        onCopyStaticFailurePrompt = {
                                            workspaceController.copyPromptStaticFailurePrompt()
                                        },
                                        onDismissStaticFailure = {
                                            workspaceController.dismissPromptStaticFailure()
                                        },
                                        onCopyFeedback = {
                                            workspaceController.copyPromptFeedback(it)
                                        },
                                        onRestoreCandidatePosition = {
                                            workspaceController.restorePromptCandidatePosition(it)
                                        },
                                    )

                                    WorkspaceTab.STEPS -> FlowStepsTabContent(
                                        state = state,
                                        onFlowNameChange = { workspaceController.updateFlowName(it) },
                                        onFlowDescChange = { workspaceController.updateFlowDesc(it) },
                                        onSelectStep = { workspaceController.selectFlowStep(it) },
                                        onUpdateStepTitle = { stepId, value ->
                                            workspaceController.updateFlowStepTitle(stepId, value)
                                        },
                                        onUpdateStepNote = { stepId, value ->
                                            workspaceController.updateFlowStepNote(stepId, value)
                                        },
                                        onStepScenarioChange = { stepId, preset ->
                                            workspaceController.selectStepScenario(stepId, preset)
                                        },
                                        onRemoveStep = { workspaceController.removeFlowStep(it) },
                                        onMoveStepUp = { workspaceController.moveFlowStep(it, -1) },
                                        onMoveStepDown = { workspaceController.moveFlowStep(it, 1) },
                                        onAddFlowToTest = { workspaceController.startFlowTest() },
                                        onCopyFlowJson5 = { workspaceController.copyFlowJson5() },
                                        onImportFlowToGkd = { workspaceController.importFlowToGkd() },
                                    )

                                    WorkspaceTab.AI -> WorkspaceAiPanel(
                                        state = state,
                                        onNewSession = { workspaceController.newAiSession() },
                                        onSelectSession = {
                                            workspaceController.selectAiSession(it)
                                        },
                                        onDeleteSession = {
                                            workspaceController.deleteAiSession(it)
                                        },
                                        onGenerate = {
                                            workspaceController.generateAiCandidates()
                                        },
                                        onSendFeedback = { items ->
                                            workspaceController.sendAiFeedback(items)
                                        },
                                        onSelectCandidate = {
                                            workspaceController.selectAiCandidate(it)
                                        },
                                        onAddToTest = {
                                            workspaceController.addAiCandidateToTest(it)
                                        },
                                        onCopyJson5 = {
                                            workspaceController.copyAiCandidateJson5(it)
                                        },
                                        onImportToGkd = {
                                            workspaceController.importAiCandidateToGkd(it)
                                        },
                                        onOpenSettings = {
                                            workspaceController.openAiSettings()
                                        },
                                        onCopyError = { message ->
                                            if (controller.copyToClipboard(message)) {
                                                controller.showMessage("已复制错误信息", StudioMessageTone.SUCCESS)
                                            }
                                        },
                                        onRefreshConfig = {
                                            workspaceController.refreshAiConfig()
                                        },
                                        onRestoreCandidatePosition = {
                                            workspaceController.restoreAiCandidatePosition(it)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.candidateDrawerOpen) {
            CandidateDrawerSheet(
                candidates = state.candidates,
                selectedCandidateId = state.selectedCandidateId,
                onPreviewCandidate = { workspaceController.selectGeneratedCandidate(it) },
                onSelectCandidate = { workspaceController.selectCandidateFromDrawer(it) },
                onDismiss = { workspaceController.closeCandidateDrawer() },
            )
        }
    }
}

private fun resolveWorkspaceAppTitle(
    snapshot: NormalizedSnapshot?,
    summary: DeviceSnapshotSummary?,
    activeSnapshotId: Long?,
): String {
    if (snapshot != null) {
        val appName = snapshot.appInfo?.name?.trim().orEmpty()
        if (appName.isNotEmpty()) return appName
        val appId = snapshot.appId.trim()
        if (appId.isNotEmpty()) return appId
    }
    if (summary != null) return snapshotAppName(summary)
    return activeSnapshotId?.let { "快照 #$it" } ?: "工作区"
}

@Composable
private fun WorkspaceHeader(
    appTitle: String,
    mode: WorkspaceMode,
    actionMode: String,
    activeTestingCount: Int,
    onBack: () -> Unit,
    onSelectMode: (WorkspaceMode) -> Unit,
    onOpenTests: () -> Unit,
    onSelectActionMode: (String) -> Unit,
) {
    val tokens = GkdTheme.tokens
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 第 1 行：< 返回圆按钮 + 完整应用名（占满剩余宽度，不截断）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GkdCircleIconButton(
                icon = GkdLucideIcons.ChevronLeft,
                contentDescription = "返回快照列表",
                onClick = onBack,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Text(
                text = appTitle,
                color = tokens.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        // 第 2 行：当前测试按钮 + 单步 | 多步 分段器
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GkdTonalButton(
                text = if (activeTestingCount > 0) "测试中 $activeTestingCount" else "当前测试",
                icon = GkdLucideIcons.ListChecks,
                onClick = onOpenTests,
                compact = true,
                emphasized = activeTestingCount > 0,
            )
            GkdSegmentedControl(
                options = listOf(
                    GkdSegmentOption(WorkspaceMode.SINGLE, "单步"),
                    GkdSegmentOption(WorkspaceMode.FLOW, "多步"),
                ),
                selected = mode,
                onSelect = onSelectMode,
                compact = true,
            )
        }
        // 第 3 行：点击 | 滑动 分段器
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GkdSegmentedControl(
                options = listOf(
                    GkdSegmentOption(ACTION_MODE_CLICK, "点击"),
                    GkdSegmentOption(ACTION_MODE_SWIPE, "滑动"),
                ),
                selected = actionMode,
                onSelect = onSelectActionMode,
                compact = true,
            )
        }
    }
}

@Composable
private fun SnapshotSwitcher(
    index: Int,
    total: Int,
    snapshotLabel: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.surface2,
        border = BorderStroke(1.dp, tokens.border),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GkdTonalButton(
                text = "上一张",
                onClick = onPrevious,
                enabled = index > 0,
                compact = true,
            )
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = "第 ${index + 1}/$total 张",
                    color = tokens.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
                Text(
                    text = snapshotLabel,
                    color = tokens.muted,
                    fontSize = 11.sp,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            GkdTonalButton(
                text = "下一张",
                onClick = onNext,
                enabled = index < total - 1,
                compact = true,
            )
        }
    }
}

@Composable
private fun WorkspaceLoadingContent(
    snapshotId: Long?,
    snapshotLabel: String,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        GkdCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    strokeWidth = 3.dp,
                    color = tokens.primary,
                )
                Text(
                    text = "正在加载 $snapshotLabel",
                    color = tokens.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
                Text(
                    text = if (snapshotId != null) {
                        "正在从 GKD 读取快照 #$snapshotId 的节点树与截图…"
                    } else {
                        "正在准备快照…"
                    },
                    color = tokens.muted,
                    fontSize = 12.5.sp,
                    fontFamily = tokens.fontFamily,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceErrorContent(
    error: DeviceServiceError,
    snapshotLabel: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Box(
        modifier = modifier.padding(top = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        GkdCard(
            modifier = Modifier.fillMaxWidth(),
            padding = PaddingValues(18.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = GkdLucideIcons.AlertTriangle,
                    contentDescription = null,
                    tint = tokens.danger,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = "$snapshotLabel 加载失败",
                    color = tokens.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = tokens.fontFamily,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = error.message,
                    color = tokens.text2,
                    fontSize = 13.sp,
                    fontFamily = tokens.fontFamily,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "修正指引：${error.hint}",
                    color = tokens.muted,
                    fontSize = 12.sp,
                    fontFamily = tokens.fontFamily,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "错误码：${error.code.name}",
                    color = tokens.muted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                GkdPrimaryButton(
                    text = "重试加载",
                    onClick = onRetry,
                    icon = GkdLucideIcons.RefreshCw,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun WorkspaceTabBarCard(
    tabs: List<WorkspaceTab>,
    activeTab: WorkspaceTab,
    onTabSelected: (WorkspaceTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    GkdCard(
        modifier = modifier,
        padding = PaddingValues(6.dp),
        showCyberTopStripe = false,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val selected = tab == activeTab
                val shape = tokens.controlShape
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(if (selected) tokens.primarySoft else Color.Transparent)
                        .clickable { onTabSelected(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = workspaceTabIcon(tab),
                            contentDescription = null,
                            tint = if (selected) tokens.primary else tokens.text2,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = tab.label,
                            color = if (selected) tokens.primary else tokens.text2,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun workspaceTabIcon(tab: WorkspaceTab): ImageVector = when (tab) {
    WorkspaceTab.SCENE -> GkdLucideIcons.SlidersHorizontal
    WorkspaceTab.CANDIDATES -> GkdLucideIcons.Layers
    WorkspaceTab.PROMPT -> GkdLucideIcons.FileText
    WorkspaceTab.STEPS -> GkdLucideIcons.ListOrdered
    WorkspaceTab.AI -> GkdLucideIcons.Sparkles
}

@Composable
private fun SceneTabContent(
    state: WorkspaceUiState,
    snapshot: NormalizedSnapshot,
    onSelectPreset: (RuleSettingsPreset) -> Unit,
) {
    val tokens = GkdTheme.tokens
    var menuExpanded by remember(state.actionMode) { mutableStateOf(false) }
    val selectedPreset = state.modePresets.firstOrNull { it.id == state.scenePresetId }
        ?: state.modePresets.firstOrNull()
    val settings = state.ruleSettings

    WorkspacePanelHeading(title = "运行场景")
    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = tokens.controlShape,
            color = tokens.surface2,
            border = BorderStroke(1.dp, if (menuExpanded) tokens.primary else tokens.border),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 46.dp)
                .clip(tokens.controlShape)
                .clickable { menuExpanded = true },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = selectedPreset?.label ?: "选择运行场景",
                    color = tokens.text,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = tokens.fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = GkdLucideIcons.ChevronRight,
                    contentDescription = "展开场景列表",
                    tint = tokens.text2,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = 90f },
                )
            }
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            state.modePresets.forEach { preset ->
                val active = preset.id == state.scenePresetId
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = preset.label,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) tokens.primary else tokens.text,
                                fontFamily = tokens.fontFamily,
                            )
                            if (active) {
                                Icon(
                                    imageVector = GkdLucideIcons.Check,
                                    contentDescription = null,
                                    tint = tokens.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    },
                    onClick = {
                        menuExpanded = false
                        onSelectPreset(preset)
                    },
                )
            }
        }
    }
    RuntimeParamGrid(
        settings = settings,
        swipeDraft = state.swipeDraft,
    )
}

@Composable
private fun RuntimeParamGrid(
    settings: RuleSettings,
    swipeDraft: com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig?,
) {
    val tokens = GkdTheme.tokens
    val swipeSummary = remember(settings.action, swipeDraft) {
        if (settings.action == "swipe") {
            val resolved = resolveSwipeDraftToArg(swipeDraft)
            if (resolved.ok && resolved.swipeArg != null) {
                "滑动（${formatSwipeSummary(resolved.swipeArg)}）"
            } else {
                "滑动（轨迹待修正）"
            }
        } else {
            null
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (swipeSummary != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RuntimeParamChip(
                    text = swipeSummary,
                    modifier = Modifier.weight(1f),
                )
                if (settings.actionDelay != null) {
                    RuntimeParamChip(
                        text = "delay: ${settings.actionDelay}",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RuntimeParamChip(
                text = "group: ${settings.groupName.ifBlank { "-" }}",
                modifier = Modifier.weight(1f),
            )
            RuntimeParamChip(
                text = "activity: ${settings.activityIds.ifBlank { "留空" }}",
                modifier = Modifier.weight(1f),
            )
            RuntimeParamChip(
                text = "matchTime: ${settings.matchTime?.toString() ?: "留空"}",
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RuntimeParamChip(
                text = "max: ${settings.actionMaximum?.toString() ?: "留空"}",
                modifier = Modifier.weight(1f),
            )
            RuntimeParamChip(
                text = "cd: ${settings.actionCd?.toString() ?: "留空"}",
                modifier = Modifier.weight(1f),
            )
            RuntimeParamChip(
                text = "reset: ${settings.resetMatch.ifBlank { "留空" }}",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RuntimeParamChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.surface2,
        border = BorderStroke(1.dp, tokens.border),
        modifier = modifier,
    ) {
        Text(
            text = text,
            color = tokens.text2,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun CandidateTabContent(
    snapshot: NormalizedSnapshot,
    state: WorkspaceUiState,
    onSelectCandidate: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    onTestCandidate: (String) -> Unit,
    onCopyJson5: (String) -> Unit,
    onImportToGkd: (String) -> Unit,
) {
    val tokens = GkdTheme.tokens
    val pickResult = state.pickResult
    if (pickResult == null) {
        WorkspacePanelHeading(
            title = "识别方案",
            subtitle = "同一目标的不同识别写法，按稳妥度排序，优先试第 1 条",
        )
        WorkspaceBlock(
            padding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "尚未选点",
                color = tokens.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            Text(
                text = "在上方截图上点选或拖动放大镜选择目标节点。松手后会命中目标节点，并在此实时生成候选规则与风险评分。",
                color = tokens.muted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
            )
        }
        return
    }

    var detailCandidateId by remember(snapshot.id, pickResult.pickedNode.id, state.ruleSettings) {
        mutableStateOf<String?>(null)
    }
    val hasSwipeCandidate = remember(state.candidates) {
        state.candidates.any {
            it.rule.action == "swipe" ||
                it.actionPlan.action == "swipe" ||
                it.rule.swipeArg != null ||
                it.actionPlan.swipeArg != null
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WorkspacePanelHeading(
            title = "识别方案",
            subtitle = "同一目标的不同识别写法，按稳妥度排序，优先试第 1 条",
        )
        if (state.candidates.isNotEmpty()) {
            Surface(
                shape = tokens.buttonShape,
                color = tokens.primarySoft,
                border = BorderStroke(1.dp, tokens.border),
                modifier = Modifier
                    .defaultMinSize(minHeight = 34.dp)
                    .clip(tokens.buttonShape)
                    .clickable(onClick = onOpenDrawer),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = GkdLucideIcons.Layers,
                        contentDescription = null,
                        tint = tokens.onPrimarySoft,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "查看全部候选 (${state.candidates.size})",
                        color = tokens.onPrimarySoft,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        maxLines = 1,
                    )
                }
            }
        }
        if (state.swipeHardErrors.isNotEmpty()) {
            SwipeHardErrorsNotice(errors = state.swipeHardErrors)
        }
        if (state.positionHardErrors.isNotEmpty()) {
            ClickPositionHardErrorsNotice(errors = state.positionHardErrors)
        }
        if (hasSwipeCandidate) {
            Text(
                text = "提示：滑动规则建议在真机核对轨迹方向与距离，必要时微调起点/终点或时长。",
                color = tokens.muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                fontFamily = tokens.fontFamily,
            )
        }
        when {
            state.isGeneratingCandidates -> GeneratingCandidatesNotice()
            state.candidates.isEmpty() -> NoCandidatesNotice()
            else -> {
                state.candidates.take(6).forEachIndexed { index, candidate ->
                    CandidateCompactCard(
                        candidate = candidate,
                        allCandidates = state.candidates,
                        snapshot = snapshot,
                        ruleSettings = state.ruleSettings,
                        anchorNode = pickResult.pickedNode,
                        rank = index + 1,
                        selected = candidate.id == state.selectedCandidateId,
                        expanded = detailCandidateId == candidate.id,
                        isImporting = state.isImportingToGkd,
                        canImport = state.positionHardErrors.isEmpty() && state.swipeHardErrors.isEmpty(),
                        onSelect = { onSelectCandidate(candidate.id) },
                        onToggleDetails = {
                            detailCandidateId = if (detailCandidateId == candidate.id) {
                                null
                            } else {
                                candidate.id
                            }
                        },
                        onTest = { onTestCandidate(candidate.id) },
                        onCopyJson5 = { onCopyJson5(candidate.id) },
                        onImportToGkd = { onImportToGkd(candidate.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun GeneratingCandidatesNotice() {
    val tokens = GkdTheme.tokens
    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = tokens.primary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "正在生成候选规则…",
                    color = tokens.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                )
                Text(
                    text = "正在按当前场景参数计算选择器、命中节点与风险评分。",
                    color = tokens.muted,
                    fontSize = 12.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
    }
}

@Composable
private fun NoCandidatesNotice() {
    val tokens = GkdTheme.tokens
    WorkspaceBlock(
        padding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "暂未生成候选规则",
            color = tokens.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = tokens.fontFamily,
        )
        Text(
            text = "当前节点与场景参数可能不足以生成可用选择器，请尝试在上方画布切换节点或更换运行场景。",
            color = tokens.muted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontFamily = tokens.fontFamily,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidateCompactCard(
    candidate: SelectorCandidate,
    allCandidates: List<SelectorCandidate>,
    snapshot: NormalizedSnapshot,
    ruleSettings: RuleSettings,
    anchorNode: NormalizedSnapshotNode?,
    rank: Int,
    selected: Boolean,
    expanded: Boolean,
    isImporting: Boolean,
    canImport: Boolean,
    onSelect: () -> Unit,
    onToggleDetails: () -> Unit,
    onTest: () -> Unit,
    onCopyJson5: () -> Unit,
    onImportToGkd: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val appDraft = remember(snapshot.id, ruleSettings, candidate.id, allCandidates.size) {
        createAppRuleDraft(
            snapshot = snapshot,
            ruleSettings = ruleSettings,
            candidate = candidate,
            fallbackCandidates = selectFallbackCandidates(candidate, allCandidates),
        )
    }
    val previewSummary = remember(appDraft, snapshot.id, candidate.id) {
        describeCandidateRulePreview(appDraft, snapshot, candidate)
    }
    val posSummary = remember(candidate.rule.position, snapshot.id, anchorNode?.id) {
        candidate.rule.position?.takeUnless { it.isEmpty() }?.let { pos ->
            formatPositionSummary(pos, snapshot, candidate.validation.clickNodes.firstOrNull() ?: anchorNode)
        }
    }
    val json5Preview = remember(expanded, appDraft) {
        if (expanded) stringifyRuleDraft(appDraft) else null
    }
    val guidance = remember(candidate.id, rank) { getCandidateGuidance(candidate, rank - 1) }
    val riskNotes = remember(candidate.id) { candidateRiskNotes(candidate) }
    val selectorPreview = remember(candidate.rule.matches) {
        candidate.rule.matches.joinToString("\n&& ").ifBlank { "(空选择器)" }
    }
    val fastQuery = candidate.rule.fastQuery == true || candidate.actionPlan.fastQuery == true

    Surface(
        shape = tokens.controlShape,
        color = if (selected) tokens.primarySoft else tokens.surface2,
        border = BorderStroke(
            1.5.dp,
            if (selected) tokens.primary else tokens.border,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.controlShape)
            .clickable(onClick = onSelect),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = humanStrategyTitle(candidate.strategyName),
                    color = tokens.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                if (posSummary != null) {
                    GkdStatusPill(
                        text = "偏移点击",
                        tone = GkdPillTone.SUCCESS,
                    )
                }
            }
            Text(
                text = previewSummary,
                color = tokens.text2,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = tokens.fontFamily,
            )
            if (posSummary != null) {
                Text(
                    text = "落点：$posSummary",
                    color = tokens.success,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = tokens.fontFamily,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = tokens.buttonShape,
                    color = tokens.surface,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 30.dp)
                        .clip(tokens.buttonShape)
                        .clickable(onClick = onToggleDetails),
                ) {
                    Text(
                        text = if (expanded) "收起详情" else "查看详情",
                        color = tokens.text2,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Surface(
                    shape = tokens.buttonShape,
                    color = if (canImport && !isImporting) tokens.primary else tokens.surface3,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 30.dp)
                        .clip(tokens.buttonShape)
                        .clickable(enabled = canImport && !isImporting, onClick = onTest),
                ) {
                    Text(
                        text = "测试",
                        color = if (canImport && !isImporting) tokens.onPrimary else tokens.muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
            if (expanded) {
                Surface(
                    shape = tokens.controlShape,
                    color = tokens.surface,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        val guidanceTone = when (guidance.tone) {
                            CandidateGuidanceTone.RECOMMEND -> GkdPillTone.SUCCESS
                            CandidateGuidanceTone.SAFE -> GkdPillTone.PRIMARY
                            CandidateGuidanceTone.CAUTION -> GkdPillTone.WARN
                            CandidateGuidanceTone.DANGER -> GkdPillTone.DANGER
                        }
                        Surface(
                            shape = tokens.controlShape,
                            color = when (guidanceTone) {
                                GkdPillTone.SUCCESS -> tokens.successSoft
                                GkdPillTone.PRIMARY -> tokens.primarySoft
                                GkdPillTone.WARN -> tokens.warnSoft
                                GkdPillTone.DANGER -> tokens.dangerSoft
                                else -> tokens.surface2
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "${guidance.label}：${guidance.reason}",
                                color = when (guidanceTone) {
                                    GkdPillTone.SUCCESS -> tokens.success
                                    GkdPillTone.PRIMARY -> tokens.onPrimarySoft
                                    GkdPillTone.WARN -> tokens.warn
                                    GkdPillTone.DANGER -> tokens.danger
                                    else -> tokens.text2
                                },
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                fontFamily = tokens.fontFamily,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            GkdStatusPill(text = "#$rank", tone = GkdPillTone.NEUTRAL)
                            RiskBadge(level = candidate.risk.level, score = candidate.risk.finalScore)
                            GkdStatusPill(
                                text = if (candidate.validation.hitCount == 1) {
                                    "唯一命中 1"
                                } else {
                                    "命中 ${candidate.validation.hitCount}"
                                },
                                tone = if (candidate.validation.hitCount == 1) {
                                    GkdPillTone.SUCCESS
                                } else {
                                    GkdPillTone.WARN
                                },
                            )
                            if (fastQuery) {
                                GkdStatusPill(text = "fastQuery", tone = GkdPillTone.PRIMARY)
                            }
                        }
                        Text(
                            text = humanStrategyDesc(candidate),
                            color = tokens.text2,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFamily = tokens.fontFamily,
                        )
                        Text(
                            text = formatCandidateScoreNote(candidate),
                            color = tokens.muted,
                            fontSize = 11.sp,
                            fontFamily = tokens.fontFamily,
                        )
                        Text(
                            text = formatCandidateActionSummary(candidate),
                            color = tokens.muted,
                            fontSize = 11.sp,
                            fontFamily = tokens.fontFamily,
                        )
                        if (riskNotes.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                riskNotes.forEach { note ->
                                    Text(
                                        text = "• $note",
                                        color = tokens.muted,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        fontFamily = tokens.fontFamily,
                                    )
                                }
                            }
                        }
                        WorkspaceCodeBlock(text = selectorPreview)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            GkdTonalButton(
                                text = "复制 JSON5",
                                icon = GkdLucideIcons.Copy,
                                onClick = onCopyJson5,
                                enabled = canImport,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                            GkdPrimaryButton(
                                text = if (isImporting) "写入中…" else "写入 GKD",
                                icon = GkdLucideIcons.Download,
                                onClick = onImportToGkd,
                                enabled = canImport && !isImporting,
                                compact = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (!json5Preview.isNullOrBlank()) {
                            WorkspaceCodeBlock(text = json5Preview)
                        }
                    }
                }
            }
        }
    }
}

private fun describeCandidateRulePreview(
    app: com.gkdrulebuilder.android.domain.rules.AppRuleDraft,
    snapshot: NormalizedSnapshot,
    candidate: SelectorCandidate,
): String {
    val triggerNode = candidate.validation.clickNodes.firstOrNull()
    val triggerBounds = triggerNode?.let {
        SwipeTriggerBounds(
            left = it.attr.left,
            top = it.attr.top,
            right = it.attr.right,
            bottom = it.attr.bottom,
            width = maxOf(0, it.attr.right - it.attr.left),
            height = maxOf(0, it.attr.bottom - it.attr.top),
        )
    }
    val screenSize = if (snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
        SwipeScreenSize(snapshot.screenWidth, snapshot.screenHeight)
    } else {
        null
    }
    val summaries = app.groups.flatMap { group ->
        group.rules.map { rule ->
            val action = rule.action ?: group.action
            val swipeArg = rule.swipeArg ?: group.swipeArg
            val isSwipe = action == "swipe" || swipeArg != null
            val hasRulePos = !isSwipe && rule.position != null
            val actionText = when {
                isSwipe && swipeArg != null -> "滑动（${formatSwipeSummary(swipeArg, screenSize, triggerBounds)}）"
                isSwipe -> "滑动"
                hasRulePos -> "偏移点击（${formatPositionSummary(rule.position!!, snapshot, triggerNode)}）"
                else -> RULE_ACTION_NAMES[action ?: "click"] ?: "动作：${action ?: "click"}"
            }
            val parts = mutableListOf(actionText)
            val activities = (rule.activityIds ?: group.activityIds)?.asList().orEmpty()
            parts.add(if (activities.isNotEmpty()) "页面：${activities.joinToString("、")}" else "应用内所有页面")
            val excluded = (rule.excludeActivityIds ?: group.excludeActivityIds)?.asList().orEmpty()
            if (excluded.isNotEmpty()) {
                parts.add("排除页面：${excluded.joinToString("、")}")
            }
            val matchTime = rule.matchTime ?: group.matchTime
            if (matchTime != null) {
                val reset = rule.resetMatch ?: group.resetMatch ?: "activity"
                val origin = when (reset) {
                    "app" -> "重新进入应用"
                    "match" -> "从不匹配切到匹配"
                    else -> "Activity 刷新"
                }
                val sec = formatSecondsText(matchTime)
                parts.add("${origin}后 $sec 秒内")
            }
            val max = rule.actionMaximum ?: group.actionMaximum
            if (max != null) parts.add("最多 $max 次")
            val cd = rule.actionCd ?: group.actionCd
            if (cd != null) parts.add("间隔至少 ${formatSecondsText(cd)} 秒")
            val delay = rule.actionDelay ?: group.actionDelay
            if (delay != null) parts.add("延迟 ${formatSecondsText(delay)} 秒")
            parts.joinToString("；")
        }
    }
    return summaries.joinToString(" / ").ifBlank { candidate.title }
}

private fun formatSecondsText(ms: Int): String {
    val sec = ms / 1000.0
    return if (ms % 1000 == 0) {
        (ms / 1000).toString()
    } else {
        sec.toString().trimEnd('0').trimEnd('.')
    }
}

private fun humanStrategyDesc(candidate: SelectorCandidate): String {
    val hitText = if (candidate.validation.hitCount == 1) {
        "当前快照唯一命中"
    } else {
        "当前快照命中 ${candidate.validation.hitCount} 个"
    }
    val suffix = when (candidate.strategyName) {
        MvpStrategyName.STABLE_RESOURCE_SEMANTIC -> "优先避开倒计时文本"
        MvpStrategyName.EXACT_VID -> "通常比文本更稳定"
        MvpStrategyName.EXACT_ID -> "适合原生控件"
        MvpStrategyName.EXACT_DESC -> "适合关闭图标或无文字按钮"
        MvpStrategyName.TYPE_PLUS_EXACT_ATTR -> "比裸文本更稳"
        MvpStrategyName.EXACT_TEXT_WITH_CONTEXT -> "适合取消、暂不、关闭这类短词"
        MvpStrategyName.TEXT_SKIP_GUARDED -> "限制尺寸、长度和可见性"
        MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT -> "文字不可点时使用"
        MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID -> "图标在子层、热区在父层时使用"
        MvpStrategyName.SIMPLE_SIBLING_CANCEL_VS_CTA -> "避免点到升级、允许等正向按钮"
        MvpStrategyName.SIMPLE_CONTEXT_RELATION -> "适合简单弹窗结构"
        MvpStrategyName.AMBIGUOUS_TARGET_NARROWING -> "用唯一祖先或相邻文字排除同名控件"
        MvpStrategyName.STRUCTURAL_TARGET_FALLBACK -> "用 childCount/尺寸/index 区分匿名控件，需复核"
        MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK -> "适合作为 WebView 广告兜底"
        MvpStrategyName.CLICKABLE_ANCESTOR_FALLBACK -> "目标无稳定属性时的低分兜底"
        MvpStrategyName.VISIBLE_NODE_FALLBACK -> "避免候选为空，需人工复核"
        MvpStrategyName.NEGATIVE_ACTION_VARIANT_UNION -> "合并同义否定词，跨 App 复用"
    }
    return "$hitText，$suffix"
}

private fun formatCandidateScoreNote(candidate: SelectorCandidate): String {
    val penalty = if (candidate.risk.penaltyScore < 0) " ${candidate.risk.penaltyScore}" else ""
    val rank = if (candidate.actionPlan.rankAdjustment != 0) {
        val sign = if (candidate.actionPlan.rankAdjustment > 0) "+" else ""
        "；执行策略排序 $sign${candidate.actionPlan.rankAdjustment}"
    } else {
        ""
    }
    return "评分 = min(100, 基础分和加分 ${candidate.risk.positiveScore})$penalty = ${candidate.risk.finalScore}$rank"
}

private fun formatCandidateActionSummary(candidate: SelectorCandidate): String {
    val plan = candidate.actionPlan
    val swipeArg = plan.swipeArg ?: candidate.rule.swipeArg
    val isSwipe = plan.action == "swipe" || candidate.rule.action == "swipe" || swipeArg != null
    val hasPos = !isSwipe && (plan.position != null || candidate.rule.position != null)
    val parts = buildList {
        when {
            isSwipe -> add("滑动（${swipeArg?.let(::formatSwipeSummary) ?: "缺少轨迹"}）")
            hasPos -> add("偏移点击")
            !plan.action.isNullOrBlank() -> add("action=${plan.action}")
        }
        plan.actionDelay?.let { if (it != 0) add("delay=$it") }
        plan.actionMaximum?.let { if (it != 0) add("max=$it") }
        plan.actionCd?.let { if (it != 0) add("cd=$it") }
        plan.forcedTime?.let { if (it != 0) add("forced=$it") }
        if (plan.matchRoot == true) add("matchRoot")
    }
    return if (parts.isNotEmpty()) parts.joinToString(" / ") else "默认点击"
}

private fun formatCandidateActionLabel(candidate: SelectorCandidate): String {
    val action = candidate.actionPlan.action ?: candidate.rule.action
    val swipeArg = candidate.actionPlan.swipeArg ?: candidate.rule.swipeArg
    if (action == "swipe" || swipeArg != null) {
        return "滑动（${swipeArg?.let(::formatSwipeSummary) ?: "缺少轨迹"}）"
    }
    if (candidate.rule.position != null || candidate.actionPlan.position != null) {
        return "偏移点击"
    }
    if (action.isNullOrBlank()) return "默认点击"
    return RULE_ACTION_NAMES[action] ?: action
}

@Composable
private fun LargeContainerOffsetBanner(
    aimX: Int,
    aimY: Int,
    onEnableOffset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.warnSoft,
        border = BorderStroke(1.dp, tokens.warn.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "点中了大容器？保留刚瞄准的 ($aimX, $aimY)",
                color = tokens.text,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = tokens.fontFamily,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            GkdPrimaryButton(
                text = "设为偏移落点",
                onClick = onEnableOffset,
                compact = true,
            )
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GkdLucideIcons.X,
                    contentDescription = "关闭大容器偏移提示",
                    tint = tokens.text2,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun ClickPositionHardErrorsNotice(
    errors: List<String>,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.dangerSoft,
        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "点击偏移坐标需要修正（修正前无法复制、测试或写入 GKD）",
                color = tokens.danger,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            errors.take(3).forEach { error ->
                Text(
                    text = "• $error",
                    color = tokens.danger,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            if (errors.size > 3) {
                Text(
                    text = "还有 ${errors.size - 3} 项，请在上方偏移控制栏查看",
                    color = tokens.danger,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
    }
}

@Composable
private fun SwipeHardErrorsNotice(
    errors: List<String>,
) {
    val tokens = GkdTheme.tokens
    Surface(
        shape = tokens.controlShape,
        color = tokens.dangerSoft,
        border = BorderStroke(1.dp, tokens.danger.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "滑动轨迹需要修正（修正前无法复制或写入 GKD）",
                color = tokens.danger,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = tokens.fontFamily,
            )
            errors.take(3).forEach { error ->
                Text(
                    text = "• $error",
                    color = tokens.danger,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
            if (errors.size > 3) {
                Text(
                    text = "还有 ${errors.size - 3} 项，请在上方滑动轨迹条查看",
                    color = tokens.danger,
                    fontSize = 11.5.sp,
                    fontFamily = tokens.fontFamily,
                )
            }
        }
    }
}

@Composable
private fun CandidateDrawerSheet(
    candidates: List<SelectorCandidate>,
    selectedCandidateId: String?,
    onPreviewCandidate: (String) -> Unit,
    onSelectCandidate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    var activeFilter by remember(candidates.size) { mutableStateOf(CandidateFilterCategory.ALL) }
    val counts = remember(candidates) { countCandidateFilters(candidates) }
    val filtered = remember(candidates, activeFilter) { filterCandidates(candidates, activeFilter) }
    val indexMap = remember(candidates) {
        candidates.mapIndexed { idx, item -> item.id to (idx + 1) }.toMap()
    }

    GkdBottomSheetShell(
        title = "全部识别方案 (${candidates.size})",
        onDismiss = onDismiss,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CANDIDATE_FILTER_OPTIONS.forEach { option ->
                val active = activeFilter == option.id
                val count = when (option.id) {
                    CandidateFilterCategory.ALL -> counts.all
                    CandidateFilterCategory.TEXT -> counts.text
                    CandidateFilterCategory.ID -> counts.id
                    CandidateFilterCategory.VARIANT -> counts.variant
                }
                Surface(
                    shape = tokens.chipShape,
                    color = if (active) tokens.primary else tokens.surface2,
                    border = if (active) null else BorderStroke(1.dp, tokens.border),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 32.dp)
                        .clip(tokens.chipShape)
                        .clickable { activeFilter = option.id },
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${option.label} ($count)",
                            color = if (active) tokens.onPrimary else tokens.text2,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Surface(
                shape = tokens.controlShape,
                color = tokens.surface2,
                border = BorderStroke(1.dp, tokens.borderStrong),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "当前分类暂无候选规则，可切换「全部」查看全部 ${candidates.size} 条候选",
                    color = tokens.muted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 28.dp),
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { candidate ->
                    CandidateDrawerItem(
                        candidate = candidate,
                        rank = indexMap[candidate.id] ?: 1,
                        selected = candidate.id == selectedCandidateId,
                        onPreview = { onPreviewCandidate(candidate.id) },
                        onUse = { onSelectCandidate(candidate.id) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CandidateDrawerItem(
    candidate: SelectorCandidate,
    rank: Int,
    selected: Boolean,
    onPreview: () -> Unit,
    onUse: () -> Unit,
) {
    val tokens = GkdTheme.tokens
    val fastQuery = candidate.rule.fastQuery == true || candidate.actionPlan.fastQuery == true
    val selectorPreview = candidate.rule.matches.joinToString("\n&& ").ifBlank { "(空选择器)" }
    val hitCount = candidate.validation.hitCount
    val riskTone = when (candidate.risk.level) {
        RiskLevel.LOW -> GkdPillTone.PRIMARY
        RiskLevel.MEDIUM -> GkdPillTone.WARN
        RiskLevel.HIGH -> GkdPillTone.DANGER
    }

    Surface(
        shape = tokens.controlShape,
        color = if (selected) tokens.primarySoft else tokens.surface2,
        border = BorderStroke(
            1.5.dp,
            if (selected) tokens.primary else tokens.border,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Surface(
                    shape = tokens.chipShape,
                    color = tokens.surface,
                    border = BorderStroke(1.dp, tokens.border),
                ) {
                    Text(
                        text = "#$rank",
                        color = tokens.text2,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = humanStrategyTitle(candidate.strategyName),
                    color = tokens.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = tokens.fontFamily,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = GkdLucideIcons.Check,
                            contentDescription = null,
                            tint = tokens.onPrimarySoft,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "当前已选",
                            color = tokens.onPrimarySoft,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GkdStatusPill(
                    text = if (hitCount == 1) "唯一命中 1" else "命中 $hitCount",
                    tone = if (hitCount == 1) GkdPillTone.SUCCESS else GkdPillTone.WARN,
                )
                GkdStatusPill(
                    text = "${riskLabel(candidate.risk.level)} · ${candidate.risk.finalScore}",
                    tone = riskTone,
                )
                Surface(
                    shape = tokens.chipShape,
                    color = tokens.surface,
                    border = BorderStroke(1.dp, tokens.border),
                ) {
                    Text(
                        text = formatCandidateActionLabel(candidate),
                        color = tokens.text2,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = tokens.fontFamily,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (fastQuery) {
                    Surface(
                        shape = tokens.chipShape,
                        color = tokens.surface,
                        border = BorderStroke(1.dp, tokens.border),
                    ) {
                        Text(
                            text = "fastQuery",
                            color = tokens.text2,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            WorkspaceCodeBlock(text = selectorPreview)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = tokens.buttonShape,
                    color = tokens.surface,
                    border = BorderStroke(1.dp, tokens.border),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 32.dp)
                        .clip(tokens.buttonShape)
                        .clickable(onClick = onPreview),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = GkdLucideIcons.Eye,
                            contentDescription = null,
                            tint = tokens.text,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "预览命中",
                            color = tokens.text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }
                Surface(
                    shape = tokens.buttonShape,
                    color = tokens.primary,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 32.dp)
                        .clip(tokens.buttonShape)
                        .clickable(onClick = onUse),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = GkdLucideIcons.Check,
                            contentDescription = null,
                            tint = tokens.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "选用此候选",
                            color = tokens.onPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = tokens.fontFamily,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RiskBadge(level: RiskLevel, score: Int? = null) {
    val tone = when (level) {
        RiskLevel.LOW -> GkdPillTone.SUCCESS
        RiskLevel.MEDIUM -> GkdPillTone.WARN
        RiskLevel.HIGH -> GkdPillTone.DANGER
    }
    val text = if (score != null) "${riskLabel(level)} · $score" else riskLabel(level)
    GkdStatusPill(text = text, tone = tone)
}

private fun riskLabel(level: RiskLevel): String = when (level) {
    RiskLevel.LOW -> "低风险"
    RiskLevel.MEDIUM -> "中风险"
    RiskLevel.HIGH -> "高风险"
}

internal fun humanStrategyTitle(strategy: MvpStrategyName): String = when (strategy) {
    MvpStrategyName.STABLE_RESOURCE_SEMANTIC -> "稳定资源 + 跳过语义"
    MvpStrategyName.EXACT_VID -> "按控件编号识别（vid）"
    MvpStrategyName.EXACT_ID -> "按完整编号识别（id）"
    MvpStrategyName.EXACT_DESC -> "按无障碍说明识别"
    MvpStrategyName.TYPE_PLUS_EXACT_ATTR -> "按类型 + 属性识别"
    MvpStrategyName.EXACT_TEXT_WITH_CONTEXT -> "上下文保护短文本"
    MvpStrategyName.TEXT_SKIP_GUARDED -> "开屏跳过按钮"
    MvpStrategyName.CLICK_PARENT_DIRECT_CHILD_TEXT -> "点击可点父节点"
    MvpStrategyName.CLICK_PARENT_BY_CHILD_ID_VID -> "子控件定位父点击"
    MvpStrategyName.SIMPLE_SIBLING_CANCEL_VS_CTA -> "旁边按钮确认位置"
    MvpStrategyName.SIMPLE_CONTEXT_RELATION -> "同层提示确认位置"
    MvpStrategyName.AMBIGUOUS_TARGET_NARROWING -> "多命中自动收窄"
    MvpStrategyName.STRUCTURAL_TARGET_FALLBACK -> "匿名控件结构定位"
    MvpStrategyName.AD_CONTAINER_SKIP_FALLBACK -> "广告容器内跳过兜底"
    MvpStrategyName.CLICKABLE_ANCESTOR_FALLBACK -> "可点击父区域兜底"
    MvpStrategyName.VISIBLE_NODE_FALLBACK -> "可见节点兜底"
    MvpStrategyName.NEGATIVE_ACTION_VARIANT_UNION -> "否定动作变体合并"
}

private fun candidateRiskNotes(candidate: SelectorCandidate): List<String> {
    val riskReasons = candidate.risk.items
        .filter { it.label != "基础策略" }
        .map { it.reason.trim() }
        .filter { it.isNotEmpty() }
    val notes = candidate.riskNotes
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    return (riskReasons.take(3) + notes.take(2))
        .distinct()
        .take(5)
}

private fun nodeDisplayLabel(node: NormalizedSnapshotNode): String =
    nodeLabel(node).ifEmpty { "节点 #${node.id}" }
