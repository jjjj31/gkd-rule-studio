package com.gkdrulebuilder.android.nativeui.workspace

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gkdrulebuilder.android.ai.AiAutoTunePatch
import com.gkdrulebuilder.android.ai.AiHttpService
import com.gkdrulebuilder.android.ai.AiProfileStore
import com.gkdrulebuilder.android.ai.redactSecrets
import com.gkdrulebuilder.android.device.DeviceServiceError
import com.gkdrulebuilder.android.device.DeviceServiceErrorCode
import com.gkdrulebuilder.android.device.DeviceServiceException
import com.gkdrulebuilder.android.device.DeviceServiceHints
import com.gkdrulebuilder.android.domain.ai.AiModelConfig
import com.gkdrulebuilder.android.domain.ai.AiRuleCandidate
import com.gkdrulebuilder.android.domain.ai.AiVerificationStatus
import com.gkdrulebuilder.android.domain.ai.candidateHasPositionRule
import com.gkdrulebuilder.android.domain.ai.normalizeAiConfig
import com.gkdrulebuilder.android.domain.core.NodePickResult
import com.gkdrulebuilder.android.domain.core.NodePoint
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshot
import com.gkdrulebuilder.android.domain.core.NormalizedSnapshotNode
import com.gkdrulebuilder.android.domain.core.buildVisualTargetIds
import com.gkdrulebuilder.android.domain.core.getNodeSelectionOptions
import com.gkdrulebuilder.android.domain.core.pickExistingNode
import com.gkdrulebuilder.android.domain.core.pickNodeAtPoint
import com.gkdrulebuilder.android.domain.flow.FlowStepActionKind
import com.gkdrulebuilder.android.domain.flow.InlineAiMode
import com.gkdrulebuilder.android.domain.flow.StartOfflineCandidateInput
import com.gkdrulebuilder.android.domain.rules.AppRuleDraft
import com.gkdrulebuilder.android.domain.rules.ClickPositionAnchor
import com.gkdrulebuilder.android.domain.rules.ClickPositionDraftConfig
import com.gkdrulebuilder.android.domain.rules.DEFAULT_SWIPE_PRESET_ID
import com.gkdrulebuilder.android.domain.rules.GkdPosition
import com.gkdrulebuilder.android.domain.rules.GkdPositionEvaluation
import com.gkdrulebuilder.android.domain.rules.PositionPixelPoint
import com.gkdrulebuilder.android.domain.rules.PositionSoftWarning
import com.gkdrulebuilder.android.domain.rules.RULE_SETTINGS_PRESETS
import com.gkdrulebuilder.android.domain.rules.RuleSettings
import com.gkdrulebuilder.android.domain.rules.RuleSettingsPreset
import com.gkdrulebuilder.android.domain.rules.SelectorCandidate
import com.gkdrulebuilder.android.domain.rules.createAppRuleDraft
import com.gkdrulebuilder.android.domain.rules.detectPositionAnchor
import com.gkdrulebuilder.android.domain.rules.formatPositionSummary
import com.gkdrulebuilder.android.domain.rules.generateRegionSelectorCandidates
import com.gkdrulebuilder.android.domain.rules.getRuleSettingsPresetsForMode
import com.gkdrulebuilder.android.domain.rules.reapplyPositionDraftToCandidates
import com.gkdrulebuilder.android.domain.rules.stringifyRuleDraft
import com.gkdrulebuilder.android.domain.rules.toJsonObject
import com.gkdrulebuilder.android.domain.swipe.SwipeCoordinateAnchor
import com.gkdrulebuilder.android.domain.swipe.SwipeDirectionPreset
import com.gkdrulebuilder.android.domain.swipe.SwipeDraftConfig
import com.gkdrulebuilder.android.domain.swipe.SwipePixelPoints
import com.gkdrulebuilder.android.domain.swipe.SwipeSoftWarning
import com.gkdrulebuilder.android.domain.swipe.evaluateGkdPosition
import com.gkdrulebuilder.android.nativeui.CanvasPickIntent
import com.gkdrulebuilder.android.nativeui.LoadedSnapshotBundle
import com.gkdrulebuilder.android.nativeui.MainTab
import com.gkdrulebuilder.android.nativeui.StudioAppController
import com.gkdrulebuilder.android.nativeui.StudioMessageTone
import com.gkdrulebuilder.android.nativeui.WorkspaceMode
import com.gkdrulebuilder.android.nativeui.unwindCanvasPickIntent
import com.gkdrulebuilder.android.nativeui.extras.NativeDebugLogger
import com.gkdrulebuilder.android.nativeui.extras.collectSavedApiKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive

enum class WorkspaceTab(val label: String) {
    SCENE("场景"),
    CANDIDATES("候选"),
    PROMPT("Prompt"),
    STEPS("步骤"),
    AI("AI"),
}

val CLICK_SCENE_PRESETS: List<RuleSettingsPreset> = getRuleSettingsPresetsForMode("click")
val SWIPE_SCENE_PRESETS: List<RuleSettingsPreset> = getRuleSettingsPresetsForMode("swipe")
val DEFAULT_CLICK_SCENE_PRESET: RuleSettingsPreset = CLICK_SCENE_PRESETS.first()
val DEFAULT_CLICK_SCENE_SETTINGS: RuleSettings = DEFAULT_CLICK_SCENE_PRESET.build(null)
val DEFAULT_SWIPE_SCENE_PRESET: RuleSettingsPreset =
    SWIPE_SCENE_PRESETS.firstOrNull { it.id == DEFAULT_SWIPE_PRESET_ID } ?: SWIPE_SCENE_PRESETS.first()
val DEFAULT_SWIPE_SCENE_SETTINGS: RuleSettings = DEFAULT_SWIPE_SCENE_PRESET.build(null)

fun candidateMatchesKey(candidate: SelectorCandidate): String =
    candidate.rule.matches.joinToString(" && ")

fun selectPreservedCandidate(
    candidates: List<SelectorCandidate>,
    previousMatchesKey: String?,
): SelectorCandidate? {
    if (candidates.isEmpty()) return null
    val preservedKey = previousMatchesKey?.takeIf { it.isNotEmpty() }
    if (preservedKey != null) {
        candidates.firstOrNull { candidateMatchesKey(it) == preservedKey }?.let { return it }
    }
    return candidates.first()
}

sealed interface WorkspaceLoadState {
    data object Idle : WorkspaceLoadState

    data class Loading(val snapshotId: Long) : WorkspaceLoadState

    data class Ready(val bundle: LoadedSnapshotBundle) : WorkspaceLoadState

    data class Failed(
        val snapshotId: Long,
        val error: DeviceServiceError,
    ) : WorkspaceLoadState
}

data class WorkspacePromptState(
    val pasteText: String = "",
    val isProcessing: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val results: List<WorkspaceAiCandidateResult> = emptyList(),
    val selectedCandidateId: String? = null,
    val staticFailurePrompt: String? = null,
    val showStaticFailure: Boolean = false,
) {
    val selectedResult: WorkspaceAiCandidateResult?
        get() = results.firstOrNull { it.candidate.id == selectedCandidateId }
            ?: results.firstOrNull()

    val hasResults: Boolean get() = results.isNotEmpty()
}

data class WorkspaceAiState(
    val store: WorkspaceAiSessionStore = WorkspaceAiSessionStore(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val configSnapshot: WorkspaceAiConfigSnapshot = WorkspaceAiConfigSnapshot(),
) {
    val activeSession: WorkspaceAiSession? get() = store.activeSession
}

data class WorkspaceUiState(
    val snapshotIds: List<Long>,
    val mode: WorkspaceMode,
    val activeIndex: Int = 0,
    val activeTab: WorkspaceTab = WorkspaceTab.SCENE,
    val actionMode: String = ACTION_MODE_CLICK,
    val lastClickScenarioId: String = DEFAULT_CLICK_SCENE_PRESET.id,
    val lastSwipeScenarioId: String = DEFAULT_SWIPE_SCENE_PRESET.id,
    val scenePresetId: String = DEFAULT_CLICK_SCENE_PRESET.id,
    val ruleSettings: RuleSettings = DEFAULT_CLICK_SCENE_SETTINGS,
    val swipeDraft: SwipeDraftConfig? = null,
    val swipeFieldErrors: Map<String, String> = emptyMap(),
    val swipeHardErrors: List<String> = emptyList(),
    val swipeSoftWarnings: List<SwipeSoftWarning> = emptyList(),
    val swipeFocusErrorTick: Int = 0,
    val positionFieldErrors: Map<String, String> = emptyMap(),
    val positionHardErrors: List<String> = emptyList(),
    val positionSoftWarnings: List<PositionSoftWarning> = emptyList(),
    val positionEvaluation: GkdPositionEvaluation? = null,
    val positionFocusErrorTick: Int = 0,
    val aiPositionDragPreview: AiPositionDragPreview? = null,
    val lastAimedPoint: NodePoint? = null,
    val dismissedLargeContainerNodeId: Int? = null,
    val extraFeatureNodeIds: List<Int> = emptyList(),
    val pickIntent: CanvasPickIntent = CanvasPickIntent.NORMAL,
    val steps: List<FlowWorkspaceStep> = emptyList(),
    val activeStepId: String? = null,
    val flowName: String = FLOW_DEFAULT_NAME,
    val flowDesc: String = "",
    val flowDraft: AppRuleDraft? = null,
    val flowPreview: String = "",
    val isPreparingFlow: Boolean = false,
    val loadState: WorkspaceLoadState = WorkspaceLoadState.Idle,
    val pickResult: NodePickResult? = null,
    val stackNodes: List<NormalizedSnapshotNode> = emptyList(),
    val hitNodes: List<NormalizedSnapshotNode> = emptyList(),
    val supportNodes: List<NormalizedSnapshotNode> = emptyList(),
    val candidates: List<SelectorCandidate> = emptyList(),
    val selectedCandidateId: String? = null,
    val isGeneratingCandidates: Boolean = false,
    val isImportingToGkd: Boolean = false,
    val candidateDrawerOpen: Boolean = false,
    val promptState: WorkspacePromptState = WorkspacePromptState(),
    val aiState: WorkspaceAiState = WorkspaceAiState(),
) {
    val activeSnapshotId: Long? get() = snapshotIds.getOrNull(activeIndex)

    val hasMultipleSnapshots: Boolean get() = snapshotIds.size > 1

    val modePresets: List<RuleSettingsPreset> get() = presetsForActionMode(actionMode)

    val clickPresets: List<RuleSettingsPreset> get() = CLICK_SCENE_PRESETS

    val swipePresets: List<RuleSettingsPreset> get() = SWIPE_SCENE_PRESETS

    val scenePreset: RuleSettingsPreset
        get() = modePresets.firstOrNull { it.id == scenePresetId }
            ?: defaultScenePresetForMode(actionMode)

    val selectedCandidate: SelectorCandidate?
        get() = candidates.firstOrNull { it.id == selectedCandidateId } ?: candidates.firstOrNull()

    val activeFlowStep: FlowWorkspaceStep?
        get() = steps.firstOrNull { it.id == activeStepId }

    val extraFeatureNodes: List<NormalizedSnapshotNode>
        get() = readyBundle?.snapshot?.let { snapshot ->
            resolveExtraFeatureNodes(
                snapshot = snapshot,
                ids = extraFeatureNodeIds,
                primaryNodeId = pickResult?.pickedNode?.id,
            )
        }.orEmpty()

    val extraFeatureChipItems: List<ExtraFeatureChipItem>
        get() = buildExtraFeatureChipItems(
            snapshot = readyBundle?.snapshot,
            ids = extraFeatureNodeIds,
            primaryNodeId = pickResult?.pickedNode?.id,
        )

    val isClickPositionEnabled: Boolean
        get() = isClickPositionModeActive(actionMode, ruleSettings)

    val hasPositionBlockingError: Boolean
        get() = isClickPositionEnabled && positionHardErrors.isNotEmpty()

    val currentDesiredOffsetPoint: PositionPixelPoint?
        get() {
            if (!isClickPositionEnabled) return null
            positionEvaluation?.let { return PositionPixelPoint(it.x, it.y) }
            val snapshot = readyBundle?.snapshot
            if (snapshot != null) {
                resolvePositionPixelPoint(
                    draft = ruleSettings.positionDraft,
                    snapshot = snapshot,
                    anchorNode = pickResult?.pickedNode,
                )?.let { return it }
            }
            return lastAimedPoint?.let { PositionPixelPoint(it.x.toDouble(), it.y.toDouble()) }
        }

    val showLargeContainerOffsetBanner: Boolean
        get() = shouldShowLargeContainerOffsetBanner(
            snapshot = readyBundle?.snapshot,
            pickResult = pickResult,
            actionMode = actionMode,
            isOffsetEnabled = isClickPositionEnabled,
            dismissedNodeId = dismissedLargeContainerNodeId,
        )

    val activeAiPositionPreview: AiCandidatePositionPreview?
        get() {
            if (actionMode == ACTION_MODE_SWIPE) return null
            val snapshot = readyBundle?.snapshot ?: return null
            val base = when (activeTab) {
                WorkspaceTab.AI -> {
                    val session = aiState.activeSession ?: return null
                    if (session.snapshotId != null && session.snapshotId != snapshot.id) {
                        return null
                    }
                    resolveAiCandidatePositionPreview(
                        snapshot = snapshot,
                        result = session.selectedResult,
                        fallbackAnchorNode = pickResult?.pickedNode,
                        desiredOffsetPoint = session.desiredOffsetPoint ?: currentDesiredOffsetPoint,
                    )
                }

                WorkspaceTab.PROMPT -> resolveAiCandidatePositionPreview(
                    snapshot = snapshot,
                    result = promptState.selectedResult,
                    fallbackAnchorNode = pickResult?.pickedNode,
                    desiredOffsetPoint = currentDesiredOffsetPoint,
                )

                else -> null
            } ?: return null
            val drag = aiPositionDragPreview?.takeIf { it.candidateId == base.candidateId }
                ?: return base
            return base.copy(
                position = drag.position,
                evaluation = drag.evaluation,
                summary = formatPositionSummary(drag.position, snapshot, base.anchorNode),
                isOverridden = true,
            )
        }

    val canvasClickPositionOverlay: ClickPositionCanvasOverlay?
        get() {
            if (actionMode == ACTION_MODE_SWIPE) return null
            val aiPreview = activeAiPositionPreview
            if (aiPreview != null) {
                val eval = aiPreview.evaluation ?: return null
                return ClickPositionCanvasOverlay(
                    anchorNode = aiPreview.anchorNode,
                    targetPixel = PositionPixelPoint(eval.x, eval.y),
                    isOutOfBounds = !eval.inBounds,
                    label = if (aiPreview.isOverridden) "已微调落点" else "AI 落点预览",
                )
            }
            if (!isClickPositionEnabled) return null
            val draft = ruleSettings.positionDraft ?: return null
            val anchorNode = pickResult?.pickedNode
            val eval = positionEvaluation ?: readyBundle?.snapshot?.let { snapshot ->
                resolvePositionPixelPoint(draft, snapshot, anchorNode)?.let { point ->
                    val inBounds = point.x >= 0.0 &&
                        point.y >= 0.0 &&
                        point.x <= snapshot.screenWidth.toDouble() &&
                        point.y <= snapshot.screenHeight.toDouble()
                    GkdPositionEvaluation(x = point.x, y = point.y, inBounds = inBounds)
                }
            }
            if (eval != null) {
                return ClickPositionCanvasOverlay(
                    anchorNode = anchorNode,
                    targetPixel = PositionPixelPoint(eval.x, eval.y),
                    isOutOfBounds = !eval.inBounds,
                )
            }
            val fallback = lastAimedPoint ?: pickResult?.point ?: return null
            return ClickPositionCanvasOverlay(
                anchorNode = anchorNode,
                targetPixel = PositionPixelPoint(fallback.x.toDouble(), fallback.y.toDouble()),
                isOutOfBounds = true,
            )
        }

    val hasSwipeBlockingError: Boolean
        get() = (
            actionMode == ACTION_MODE_SWIPE ||
                ruleSettings.action == ACTION_MODE_SWIPE
            ) && swipeHardErrors.isNotEmpty()

    val canCopyJson5: Boolean
        get() = selectedCandidate != null && !isGeneratingCandidates && !hasSwipeBlockingError

    val canImportToGkd: Boolean
        get() = selectedCandidate != null &&
            !isGeneratingCandidates &&
            !isImportingToGkd &&
            !hasSwipeBlockingError

    val flowExportValidation: FlowExportValidation
        get() = validateFlowExport(flowName, steps, flowDraft)

    val canCopyFlowJson5: Boolean
        get() = flowDraft != null &&
            flowPreview.isNotBlank() &&
            !isPreparingFlow

    val canImportFlowToGkd: Boolean
        get() = canCopyFlowJson5 && !isImportingToGkd

    val readyBundle: LoadedSnapshotBundle? get() = (loadState as? WorkspaceLoadState.Ready)?.bundle
}

/**
 * Compose 工作区作用域控制器：进工作区创建，退回首页释放。
 * 持有选点、联合特征、滑动草稿、多步流程与导出状态；快照加载与规则写入复用 [StudioAppController]。
 */
class WorkspaceController(
    private val controller: StudioAppController,
    snapshotIds: List<Long>,
    mode: WorkspaceMode,
    private val aiRequestBridge: WorkspaceAiRequestBridge = WorkspaceHttpAiRequestBridge(AiHttpService()),
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    context: Context? = null,
    aiProfileGatewayOverride: WorkspaceAiProfileGateway? = null,
    private val aiImageEncoder: WorkspaceAiImageEncoder = AndroidWorkspaceAiImageEncoder,
    private val maxAiAutoRepairRounds: Int = 1,
) {
    private val appContext: Context? = context?.applicationContext ?: context
    private val aiProfileGateway: WorkspaceAiProfileGateway = aiProfileGatewayOverride
        ?: appContext?.let { ctx ->
            StoreWorkspaceAiProfileGateway(
                AiProfileStore(
                    ctx.getSharedPreferences(WORKSPACE_UI_PREFS, Context.MODE_PRIVATE),
                ),
            )
        }
        ?: UnconfiguredWorkspaceAiProfileGateway
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var candidateJob: Job? = null
    private var flowJob: Job? = null
    private var promptJob: Job? = null
    private var aiJob: Job? = null
    private var loadToken: Int = 0
    private var candidateToken: Int = 0
    private var flowToken: Int = 0
    private var promptToken: Int = 0
    private var aiToken: Int = 0
    private var closed: Boolean = false
    private var actionModeTouched: Boolean = false
    private var snapshotMemory: WorkspaceSnapshotMemory = controller.loadWorkspaceSnapshotMemory()

    var uiState by mutableStateOf(
        WorkspaceUiState(
            snapshotIds = snapshotIds,
            mode = mode,
            aiState = WorkspaceAiState(configSnapshot = aiProfileGateway.loadSnapshot()),
        ),
    )
        private set

    init {
        appContext?.let { ctx ->
            NativeDebugLogger.registerSecretProvider {
                collectSavedApiKeys(
                    ctx.getSharedPreferences(WORKSPACE_UI_PREFS, Context.MODE_PRIVATE),
                )
            }
        }
    }

    fun loadActiveIfNeeded() {
        if (uiState.loadState is WorkspaceLoadState.Idle) {
            loadActive()
        }
    }

    fun retryLoad() {
        loadActive()
    }

    fun selectSnapshotIndex(index: Int) {
        if (index !in uiState.snapshotIds.indices || index == uiState.activeIndex) return
        candidateJob?.cancel()
        candidateJob = null
        candidateToken += 1
        cancelPromptWork()
        cancelAiWork()
        uiState = uiState.copy(
            activeIndex = index,
            loadState = WorkspaceLoadState.Idle,
            pickResult = null,
            stackNodes = emptyList(),
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            isGeneratingCandidates = false,
            candidateDrawerOpen = false,
            extraFeatureNodeIds = emptyList(),
            pickIntent = CanvasPickIntent.NORMAL,
            swipeFieldErrors = emptyMap(),
            swipeHardErrors = emptyList(),
            swipeSoftWarnings = emptyList(),
            positionFieldErrors = emptyMap(),
            positionHardErrors = emptyList(),
            positionSoftWarnings = emptyList(),
            positionEvaluation = null,
            aiPositionDragPreview = null,
            lastAimedPoint = null,
            dismissedLargeContainerNodeId = null,
        ).stoppedPromptAndAiWork()
        loadActive()
    }

    fun previousSnapshot() {
        selectSnapshotIndex(uiState.activeIndex - 1)
    }

    fun nextSnapshot() {
        selectSnapshotIndex(uiState.activeIndex + 1)
    }

    fun selectTab(tab: WorkspaceTab) {
        if (tab == WorkspaceTab.STEPS && uiState.mode != WorkspaceMode.FLOW) return
        if (uiState.activeTab != tab || uiState.aiPositionDragPreview != null) {
            uiState = uiState.copy(activeTab = tab, aiPositionDragPreview = null)
        }
        if (tab == WorkspaceTab.AI) {
            refreshAiConfig()
        }
    }

    fun refreshAiConfig() {
        val snapshot = aiProfileGateway.loadSnapshot()
        if (uiState.aiState.configSnapshot != snapshot) {
            uiState = uiState.copy(
                aiState = uiState.aiState.copy(configSnapshot = snapshot),
            )
        }
    }

    fun setWorkspaceMode(mode: WorkspaceMode) {
        if (uiState.mode == mode) return
        val nextTab = resolveTabForMode(mode, uiState.activeTab)
        cancelPromptWork()
        cancelAiWork()
        if (mode == WorkspaceMode.SINGLE) {
            flowJob?.cancel()
            flowJob = null
            flowToken += 1
            uiState = uiState.copy(
                mode = mode,
                activeTab = nextTab,
                isPreparingFlow = false,
                aiPositionDragPreview = null,
            ).stoppedPromptAndAiWork()
            return
        }
        uiState = uiState.copy(
            mode = mode,
            activeTab = nextTab,
            aiPositionDragPreview = null,
        ).stoppedPromptAndAiWork()
        if (uiState.steps.isEmpty()) {
            initializeFlowStepsIfNeeded()
        } else {
            if (uiState.activeStepId == null) {
                val matchingStep = uiState.steps.firstOrNull {
                    it.snapshotId == uiState.activeSnapshotId
                } ?: uiState.steps.first()
                uiState = uiState.copy(activeStepId = matchingStep.id)
            }
            uiState = syncActiveFlowStep(uiState)
        }
    }

    fun selectScenePreset(preset: RuleSettingsPreset) {
        val state = uiState
        if (presetMode(preset) != state.actionMode) return
        val snapshot = state.readyBundle?.snapshot
        val applied = applyScenarioSettingsForMode(
            preset = preset,
            snapshot = snapshot,
            previousSettings = state.ruleSettings,
            previousSwipeDraft = state.swipeDraft,
        )
        if (
            state.scenePresetId == preset.id &&
            state.ruleSettings == applied.ruleSettings &&
            state.swipeDraft == applied.swipeDraft
        ) {
            return
        }

        actionModeTouched = true
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val pick = state.pickResult
        val nextLastClick = if (presetMode(preset) == ACTION_MODE_CLICK) {
            preset.id
        } else {
            state.lastClickScenarioId
        }
        val nextLastSwipe = if (presetMode(preset) == ACTION_MODE_SWIPE) {
            preset.id
        } else {
            state.lastSwipeScenarioId
        }
        val positionActive = isClickPositionModeActive(state.actionMode, applied.ruleSettings)
        var nextState = state.copy(
            scenePresetId = preset.id,
            ruleSettings = applied.ruleSettings,
            swipeDraft = applied.swipeDraft
                ?: if (presetMode(preset) == ACTION_MODE_SWIPE) defaultSwipeDraft() else null,
            lastClickScenarioId = nextLastClick,
            lastSwipeScenarioId = nextLastSwipe,
            pickIntent = if (positionActive) {
                CanvasPickIntent.ADJUST_OFFSET
            } else {
                CanvasPickIntent.NORMAL
            },
            candidates = emptyList(),
            selectedCandidateId = null,
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidateDrawerOpen = false,
        )
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        if (snapshot != null && pick != null) {
            regenerateCandidates(
                snapshot = snapshot,
                pickResult = pick,
                ruleSettings = applied.ruleSettings,
                preferredMatchesKey = previousMatchesKey,
                snapshotId = snapshot.id,
                scenarioId = preset.id,
                persistSelection = true,
                switchToCandidates = false,
            )
        } else if (snapshot != null) {
            saveSnapshotScenario(snapshot.id, preset.id)
        }
    }

    fun switchActionMode(nextMode: String) {
        val state = uiState
        val normalizedMode = normalizeActionMode(nextMode)
        if (normalizedMode == state.actionMode) return
        actionModeTouched = true
        val snapshot = state.readyBundle?.snapshot
        val outcome = switchActionModeSettings(
            currentMode = state.actionMode,
            targetMode = normalizedMode,
            snapshot = snapshot,
            currentSettings = state.ruleSettings,
            currentSwipeDraft = state.swipeDraft,
            currentScenarioId = state.scenePresetId,
            lastClickScenarioId = state.lastClickScenarioId,
            lastSwipeScenarioId = state.lastSwipeScenarioId,
        )
        if (outcome.actionMode == state.actionMode) return

        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val pick = state.pickResult
        val positionActive = isClickPositionModeActive(outcome.actionMode, outcome.ruleSettings)
        var nextState = state.copy(
            actionMode = outcome.actionMode,
            scenePresetId = outcome.scenarioId,
            ruleSettings = outcome.ruleSettings,
            swipeDraft = outcome.swipeDraft
                ?: if (outcome.actionMode == ACTION_MODE_SWIPE) defaultSwipeDraft() else null,
            lastClickScenarioId = outcome.lastClickScenarioId,
            lastSwipeScenarioId = outcome.lastSwipeScenarioId,
            extraFeatureNodeIds = normalizeExtraFeatureNodeIds(
                state.extraFeatureNodeIds,
                pick?.pickedNode?.id,
            ),
            pickIntent = if (positionActive) {
                CanvasPickIntent.ADJUST_OFFSET
            } else {
                CanvasPickIntent.NORMAL
            },
            candidates = emptyList(),
            selectedCandidateId = null,
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidateDrawerOpen = false,
            aiPositionDragPreview = null,
        )
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        if (snapshot != null && pick != null) {
            regenerateCandidates(
                snapshot = snapshot,
                pickResult = pick,
                ruleSettings = outcome.ruleSettings,
                preferredMatchesKey = previousMatchesKey,
                snapshotId = snapshot.id,
                scenarioId = outcome.scenarioId,
                persistSelection = true,
                switchToCandidates = false,
            )
        } else if (snapshot != null) {
            saveSnapshotScenario(snapshot.id, outcome.scenarioId)
        }
    }

    fun updateSwipeDraft(
        nextDraft: SwipeDraftConfig,
        regenerate: Boolean = true,
    ) {
        val state = uiState
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val nextRuleSettings = if (
            state.actionMode == ACTION_MODE_SWIPE ||
                state.ruleSettings.action == ACTION_MODE_SWIPE
        ) {
            state.ruleSettings.copy(swipeDraft = toRuleSwipeDraft(nextDraft))
        } else {
            state.ruleSettings
        }
        var nextState = state.copy(
            swipeDraft = nextDraft,
            ruleSettings = nextRuleSettings,
        )
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        if (regenerate && nextState.actionMode == ACTION_MODE_SWIPE) {
            val snapshot = nextState.readyBundle?.snapshot
            val pick = nextState.pickResult
            if (snapshot != null && pick != null) {
                regenerateCandidates(
                    snapshot = snapshot,
                    pickResult = pick,
                    ruleSettings = nextRuleSettings,
                    preferredMatchesKey = previousMatchesKey,
                    snapshotId = snapshot.id,
                    scenarioId = nextState.scenePresetId,
                    persistSelection = true,
                    switchToCandidates = false,
                    keepExistingCandidates = true,
                )
            }
        }
    }

    fun updateSwipeFromPixels(
        points: SwipePixelPoints,
        commit: Boolean = true,
    ) {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val triggerNode = state.pickResult?.pickedNode ?: return
        val draft = state.swipeDraft ?: defaultSwipeDraft()
        val duration = parseSwipeDraftDuration(draft)
            ?: if (draft.anchor == SwipeCoordinateAnchor.NODE) 200L else 280L
        val nextDraft = draftFromSwipePixels(
            points = points,
            anchor = draft.anchor,
            duration = duration,
            snapshot = snapshot,
            triggerNode = triggerNode,
        )
        updateSwipeDraft(nextDraft = nextDraft, regenerate = commit)
    }

    fun applySwipeDirection(direction: SwipeDirectionPreset) {
        val draft = uiState.swipeDraft ?: defaultSwipeDraft()
        updateSwipeDraft(
            nextDraft = applySwipeDirectionPreset(draft, direction),
            regenerate = true,
        )
    }

    fun switchSwipeAnchor(anchor: SwipeCoordinateAnchor) {
        if (anchor != SwipeCoordinateAnchor.SCREEN && anchor != SwipeCoordinateAnchor.NODE) return
        val state = uiState
        val snapshot = state.readyBundle?.snapshot
        val draft = state.swipeDraft ?: defaultSwipeDraft()
        val nextDraft = if (snapshot != null) {
            switchSwipeAnchorDraft(
                draft = draft,
                nextAnchor = anchor,
                snapshot = snapshot,
                triggerNode = state.pickResult?.pickedNode,
            )
        } else {
            draft
        }
        updateSwipeDraft(nextDraft = nextDraft, regenerate = true)
    }

    fun dismissLargeContainerOffsetBanner() {
        val nodeId = uiState.pickResult?.pickedNode?.id ?: return
        uiState = uiState.copy(dismissedLargeContainerNodeId = nodeId)
    }

    fun toggleClickPositionMode() {
        val state = uiState
        if (state.actionMode == ACTION_MODE_SWIPE) return
        if (state.isClickPositionEnabled) {
            disableClickPositionMode()
            return
        }
        val snapshot = state.readyBundle?.snapshot ?: return
        val pick = state.pickResult ?: run {
            controller.showMessage("请先在截图上选择锚点节点")
            return
        }
        val aim = state.lastAimedPoint ?: pick.point
        val nextDraft = enableClickPositionDraft(
            existingDraft = state.ruleSettings.positionDraft,
            snapshot = snapshot,
            anchorNode = pick.pickedNode,
            aimPoint = PositionPixelPoint(aim.x.toDouble(), aim.y.toDouble()),
        )
        activateClickPositionDraft(
            snapshot = snapshot,
            pick = pick,
            nextDraft = nextDraft,
            switchToCandidates = false,
        )
    }

    fun enableClickPositionFromLastAim() {
        val state = uiState
        if (state.actionMode == ACTION_MODE_SWIPE) return
        val snapshot = state.readyBundle?.snapshot ?: return
        val pick = state.pickResult ?: return
        val aim = state.lastAimedPoint ?: pick.point
        val nextDraft = enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = pick.pickedNode,
            aimPoint = PositionPixelPoint(aim.x.toDouble(), aim.y.toDouble()),
        )
        activateClickPositionDraft(
            snapshot = snapshot,
            pick = pick,
            nextDraft = nextDraft,
            switchToCandidates = true,
        )
        controller.showMessage(
            "已将 (${aim.x}, ${aim.y}) 设为点击偏移落点，可拖动红环准星微调",
            StudioMessageTone.SUCCESS,
        )
    }

    private fun activateClickPositionDraft(
        snapshot: NormalizedSnapshot,
        pick: NodePickResult,
        nextDraft: ClickPositionDraftConfig,
        switchToCandidates: Boolean,
    ) {
        val state = uiState
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val nextSettings = state.ruleSettings.copy(positionDraft = nextDraft)
        var nextState = state.copy(
            ruleSettings = nextSettings,
            stackNodes = buildStackNodes(snapshot, pick, includeFullscreenContainers = true),
            pickIntent = CanvasPickIntent.ADJUST_OFFSET,
            dismissedLargeContainerNodeId = null,
            activeTab = if (switchToCandidates) WorkspaceTab.CANDIDATES else state.activeTab,
        )
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        regenerateCandidates(
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = nextSettings,
            preferredMatchesKey = previousMatchesKey,
            snapshotId = snapshot.id,
            scenarioId = nextState.scenePresetId,
            persistSelection = true,
            switchToCandidates = switchToCandidates,
            keepExistingCandidates = true,
        )
    }

    fun disableClickPositionMode() {
        val state = uiState
        if (!state.isClickPositionEnabled) return
        val snapshot = state.readyBundle?.snapshot
        val pick = state.pickResult
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val disabledDraft = disableClickPositionDraft(state.ruleSettings.positionDraft)
        val nextSettings = state.ruleSettings.copy(positionDraft = disabledDraft)
        var nextState = state.copy(
            ruleSettings = nextSettings,
            pickIntent = CanvasPickIntent.NORMAL,
            stackNodes = if (snapshot != null && pick != null) {
                buildStackNodes(snapshot, pick, includeFullscreenContainers = false)
            } else {
                state.stackNodes
            },
            positionFieldErrors = emptyMap(),
            positionHardErrors = emptyList(),
            positionSoftWarnings = emptyList(),
            positionEvaluation = null,
        )
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        if (snapshot != null && pick != null) {
            regenerateCandidates(
                snapshot = snapshot,
                pickResult = pick,
                ruleSettings = nextSettings,
                preferredMatchesKey = previousMatchesKey,
                snapshotId = snapshot.id,
                scenarioId = nextState.scenePresetId,
                persistSelection = true,
                switchToCandidates = false,
                keepExistingCandidates = true,
            )
        }
    }

    fun setClickPositionCanvasIntent(intent: CanvasPickIntent) {
        val state = uiState
        if (!state.isClickPositionEnabled || state.activeAiPositionPreview != null) return
        val normalized = when (intent) {
            CanvasPickIntent.REPICK_ANCHOR -> CanvasPickIntent.REPICK_ANCHOR
            else -> CanvasPickIntent.ADJUST_OFFSET
        }
        if (state.pickIntent != normalized) {
            uiState = state.copy(pickIntent = normalized)
        }
    }

    fun cancelAiPositionDragPreview() {
        if (uiState.aiPositionDragPreview != null) {
            uiState = uiState.copy(aiPositionDragPreview = null)
        }
    }

    fun restoreActiveAiCandidatePosition() {
        val state = uiState
        val aiPreview = state.activeAiPositionPreview ?: return
        if (state.aiPositionDragPreview != null) {
            uiState = state.copy(aiPositionDragPreview = null)
        }
        when (state.activeTab) {
            WorkspaceTab.AI -> restoreAiCandidatePosition(aiPreview.candidateId)
            WorkspaceTab.PROMPT -> restorePromptCandidatePosition(aiPreview.candidateId)
            else -> Unit
        }
    }

    private fun editActiveAiPositionPreview(
        commit: Boolean = true,
        transform: (
            preview: AiCandidatePositionPreview,
            previewDraft: ClickPositionDraftConfig,
            snapshot: NormalizedSnapshot,
        ) -> GkdPosition?,
    ): Boolean {
        val state = uiState
        val aiPreview = state.activeAiPositionPreview ?: return false
        val snapshot = state.readyBundle?.snapshot ?: return true
        val previewDraft = ClickPositionDraftConfig(
            enabled = true,
            anchor = detectPositionAnchor(aiPreview.position),
            position = aiPreview.position,
        )
        val nextPosition = transform(aiPreview, previewDraft, snapshot) ?: return true
        if (!commit) {
            val rawEval = evaluateGkdPosition(
                nextPosition,
                buildPositionCoordinateEnv(snapshot, aiPreview.anchorNode),
            )
            val evaluation = if (
                rawEval.ok && rawEval.x != null && rawEval.y != null && rawEval.inBounds != null
            ) {
                GkdPositionEvaluation(x = rawEval.x, y = rawEval.y, inBounds = rawEval.inBounds)
            } else {
                aiPreview.evaluation
            }
            if (evaluation != null) {
                uiState = state.copy(
                    aiPositionDragPreview = AiPositionDragPreview(
                        candidateId = aiPreview.candidateId,
                        position = nextPosition,
                        evaluation = evaluation,
                    ),
                )
            }
            return true
        }
        if (state.aiPositionDragPreview != null) {
            uiState = state.copy(aiPositionDragPreview = null)
        }
        overrideActiveAiCandidatePosition(
            preview = aiPreview,
            nextPosition = nextPosition,
            snapshot = snapshot,
        )
        return true
    }

    fun updateClickPositionFromCanvas(
        point: PositionPixelPoint,
        commit: Boolean = true,
    ) {
        if (
            editActiveAiPositionPreview(commit = commit) { aiPreview, previewDraft, snapshot ->
                updateClickPositionFromPixel(
                    draft = previewDraft,
                    pixel = point,
                    snapshot = snapshot,
                    anchorNode = aiPreview.anchorNode,
                ).position
            }
        ) {
            return
        }
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        if (!state.isClickPositionEnabled) return
        val anchorNode = state.pickResult?.pickedNode
        val currentDraft = state.ruleSettings.positionDraft ?: enableClickPositionDraft(
            existingDraft = null,
            snapshot = snapshot,
            anchorNode = anchorNode,
            aimPoint = point,
        )
        val nextDraft = updateClickPositionFromPixel(
            draft = currentDraft,
            pixel = point,
            snapshot = snapshot,
            anchorNode = anchorNode,
        )
        val aimed = NodePoint(point.x.toInt(), point.y.toInt())
        if (!commit) {
            val rawEval = evaluateGkdPosition(
                nextDraft.position,
                buildPositionCoordinateEnv(snapshot, anchorNode),
            )
            val nextEval = if (
                rawEval.ok && rawEval.x != null && rawEval.y != null && rawEval.inBounds != null
            ) {
                GkdPositionEvaluation(x = rawEval.x, y = rawEval.y, inBounds = rawEval.inBounds)
            } else {
                state.positionEvaluation
            }
            uiState = state.copy(
                ruleSettings = state.ruleSettings.copy(positionDraft = nextDraft),
                positionEvaluation = nextEval,
                lastAimedPoint = aimed,
            )
            return
        }
        applyPositionDraftUpdate(
            nextDraft = nextDraft,
            persist = true,
            aimedPoint = aimed,
        )
    }

    fun nudgeClickPosition(dx: Int, dy: Int) {
        if (
            editActiveAiPositionPreview { aiPreview, previewDraft, snapshot ->
                nudgeClickPositionDraft(
                    draft = previewDraft,
                    dx = dx,
                    dy = dy,
                    snapshot = snapshot,
                    anchorNode = aiPreview.anchorNode,
                    fallbackPixel = aiPreview.evaluation?.let { PositionPixelPoint(it.x, it.y) },
                ).position
            }
        ) {
            return
        }
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        if (!state.isClickPositionEnabled) return
        val anchorNode = state.pickResult?.pickedNode
        val draft = state.ruleSettings.positionDraft ?: return
        val nextDraft = nudgeClickPositionDraft(
            draft = draft,
            dx = dx,
            dy = dy,
            snapshot = snapshot,
            anchorNode = anchorNode,
            fallbackPixel = state.currentDesiredOffsetPoint,
        )
        applyPositionDraftUpdate(nextDraft = nextDraft, persist = true)
    }

    fun switchClickPositionAnchor(anchor: ClickPositionAnchor) {
        if (anchor != ClickPositionAnchor.NODE && anchor != ClickPositionAnchor.SCREEN) return
        if (
            editActiveAiPositionPreview { aiPreview, previewDraft, snapshot ->
                val transition = switchClickPositionAnchorDraft(
                    draft = previewDraft,
                    nextAnchor = anchor,
                    snapshot = snapshot,
                    anchorNode = aiPreview.anchorNode,
                    fallbackPixel = aiPreview.evaluation?.let { PositionPixelPoint(it.x, it.y) },
                )
                if (!transition.ok) {
                    controller.showMessage(
                        transition.errors.values.firstOrNull() ?: "无法切换定位基准",
                        StudioMessageTone.ERROR,
                    )
                    null
                } else {
                    transition.draft.position
                }
            }
        ) {
            return
        }
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        if (!state.isClickPositionEnabled) return
        val draft = state.ruleSettings.positionDraft ?: return
        val transition = switchClickPositionAnchorDraft(
            draft = draft,
            nextAnchor = anchor,
            snapshot = snapshot,
            anchorNode = state.pickResult?.pickedNode,
            fallbackPixel = state.currentDesiredOffsetPoint,
        )
        if (!transition.ok) {
            controller.showMessage(
                transition.errors.values.firstOrNull() ?: "无法切换定位基准",
                StudioMessageTone.ERROR,
            )
            return
        }
        applyPositionDraftUpdate(nextDraft = transition.draft, persist = true)
    }

    fun updateClickPositionExpression(
        axis: String,
        key: String,
        value: String,
    ) {
        if (
            editActiveAiPositionPreview { _, previewDraft, _ ->
                updateClickPositionAxisExpression(
                    draft = previewDraft,
                    axis = axis,
                    key = key,
                    value = value,
                ).position
            }
        ) {
            return
        }
        val state = uiState
        if (!state.isClickPositionEnabled) return
        val draft = state.ruleSettings.positionDraft ?: return
        val nextDraft = updateClickPositionAxisExpression(
            draft = draft,
            axis = axis,
            key = key,
            value = value,
        )
        applyPositionDraftUpdate(nextDraft = nextDraft, persist = true)
    }

    fun switchClickPositionAxisKey(
        axis: String,
        newKey: String,
    ) {
        if (
            editActiveAiPositionPreview { aiPreview, previewDraft, snapshot ->
                switchClickPositionAxisKey(
                    draft = previewDraft,
                    axis = axis,
                    newKey = newKey,
                    snapshot = snapshot,
                    anchorNode = aiPreview.anchorNode,
                ).position
            }
        ) {
            return
        }
        val state = uiState
        val snapshot = state.readyBundle?.snapshot
        if (!state.isClickPositionEnabled) return
        val draft = state.ruleSettings.positionDraft ?: return
        val nextDraft = switchClickPositionAxisKey(
            draft = draft,
            axis = axis,
            newKey = newKey,
            snapshot = snapshot,
            anchorNode = state.pickResult?.pickedNode,
        )
        applyPositionDraftUpdate(nextDraft = nextDraft, persist = true)
    }

    fun restoreAiCandidatePosition(candidateId: String) {
        val state = uiState
        val session = state.aiState.activeSession ?: return
        val snapshot = resolveAiSnapshot(session, state) ?: return
        val pickedNode = session.nodeId?.let { snapshot.nodeById[it] }
            ?: state.pickResult?.pickedNode?.takeIf { snapshot.id == state.activeSnapshotId }
        val allowActionDelay = (if (session.mode == WorkspaceMode.FLOW) {
            state.activeFlowStep?.ruleSettings?.actionDelay
        } else {
            state.ruleSettings.actionDelay
        } ?: 0) >= 1000
        val restored = restoreAiCandidatePositionOverride(
            results = session.results,
            candidateId = candidateId,
            snapshot = snapshot,
            pickedNode = pickedNode,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = session.desiredOffsetPoint ?: state.currentDesiredOffsetPoint,
            isClickPositionMode = session.isClickPositionMode || state.isClickPositionEnabled,
        )
        val nextStore = state.aiState.store.updateResultsInPlace(
            sessionId = session.id,
            results = restored,
            now = nowProvider(),
        )
        val selected = nextStore.activeSession?.selectedResult
        var next = state.copy(
            aiState = state.aiState.copy(store = nextStore),
            aiPositionDragPreview = null,
        )
        if (snapshot.id == next.activeSnapshotId) {
            val (hits, supports) = highlightNodesFor(snapshot, selected)
            next = next.copy(hitNodes = hits, supportNodes = supports)
        }
        uiState = next
        controller.showMessage("已恢复 AI 原坐标", StudioMessageTone.SUCCESS)
    }

    fun restorePromptCandidatePosition(candidateId: String) {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val pickedNode = if (state.mode == WorkspaceMode.FLOW) {
            state.activeFlowStep?.pickResult?.pickedNode ?: state.pickResult?.pickedNode
        } else {
            state.pickResult?.pickedNode
        }
        val allowActionDelay = (state.ruleSettings.actionDelay ?: 0) >= 1000
        val restored = restoreAiCandidatePositionOverride(
            results = state.promptState.results,
            candidateId = candidateId,
            snapshot = snapshot,
            pickedNode = pickedNode,
            allowActionDelay = allowActionDelay,
            desiredOffsetPoint = state.currentDesiredOffsetPoint,
            isClickPositionMode = state.isClickPositionEnabled,
        )
        val selected = restored.firstOrNull { it.candidate.id == state.promptState.selectedCandidateId }
            ?: restored.firstOrNull()
        val (hits, supports) = highlightNodesFor(snapshot, selected)
        uiState = state.copy(
            promptState = state.promptState.copy(results = restored),
            hitNodes = hits,
            supportNodes = supports,
            aiPositionDragPreview = null,
        )
        controller.showMessage("已恢复 AI 原坐标", StudioMessageTone.SUCCESS)
    }

    private fun overrideActiveAiCandidatePosition(
        preview: AiCandidatePositionPreview,
        nextPosition: GkdPosition,
        snapshot: NormalizedSnapshot,
    ) {
        val state = uiState
        when (state.activeTab) {
            WorkspaceTab.AI -> {
                val session = state.aiState.activeSession ?: return
                val pickedNode = session.nodeId?.let { snapshot.nodeById[it] }
                    ?: state.pickResult?.pickedNode
                val allowActionDelay = (if (session.mode == WorkspaceMode.FLOW) {
                    state.activeFlowStep?.ruleSettings?.actionDelay
                } else {
                    state.ruleSettings.actionDelay
                } ?: 0) >= 1000
                val updatedResults = applyAiCandidatePositionOverride(
                    results = session.results,
                    candidateId = preview.candidateId,
                    nextPosition = nextPosition,
                    snapshot = snapshot,
                    pickedNode = pickedNode,
                    allowActionDelay = allowActionDelay,
                    desiredOffsetPoint = session.desiredOffsetPoint ?: state.currentDesiredOffsetPoint,
                    isClickPositionMode = true,
                )
                val nextStore = state.aiState.store.updateResultsInPlace(
                    sessionId = session.id,
                    results = updatedResults,
                    now = nowProvider(),
                )
                uiState = state.copy(
                    aiState = state.aiState.copy(store = nextStore),
                    aiPositionDragPreview = null,
                )
            }

            WorkspaceTab.PROMPT -> {
                val pickedNode = if (state.mode == WorkspaceMode.FLOW) {
                    state.activeFlowStep?.pickResult?.pickedNode ?: state.pickResult?.pickedNode
                } else {
                    state.pickResult?.pickedNode
                }
                val allowActionDelay = (state.ruleSettings.actionDelay ?: 0) >= 1000
                val updatedResults = applyAiCandidatePositionOverride(
                    results = state.promptState.results,
                    candidateId = preview.candidateId,
                    nextPosition = nextPosition,
                    snapshot = snapshot,
                    pickedNode = pickedNode,
                    allowActionDelay = allowActionDelay,
                    desiredOffsetPoint = state.currentDesiredOffsetPoint,
                    isClickPositionMode = true,
                )
                uiState = state.copy(
                    promptState = state.promptState.copy(results = updatedResults),
                    aiPositionDragPreview = null,
                )
            }

            else -> Unit
        }
    }

    private fun applyPositionDraftUpdate(
        nextDraft: ClickPositionDraftConfig,
        persist: Boolean,
        aimedPoint: NodePoint? = null,
    ) {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot
        val pick = state.pickResult
        val nextSettings = state.ruleSettings.copy(positionDraft = nextDraft)
        val updatedCandidates = if (snapshot != null && state.candidates.isNotEmpty()) {
            reapplyPositionDraftToCandidates(
                candidates = state.candidates,
                snapshot = snapshot,
                ruleSettings = nextSettings,
            )
        } else {
            state.candidates
        }
        val selected = updatedCandidates.firstOrNull { it.id == state.selectedCandidateId }
            ?: updatedCandidates.firstOrNull()
        var nextState = state.copy(
            ruleSettings = nextSettings,
            candidates = updatedCandidates,
            selectedCandidateId = selected?.id,
            hitNodes = selected?.validation?.clickNodes ?: state.hitNodes,
            supportNodes = selected?.validation?.supportNodes ?: state.supportNodes,
            lastAimedPoint = aimedPoint ?: state.lastAimedPoint,
        )
        nextState = withActionDraftStatus(nextState, selected)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        if (persist && snapshot != null && pick != null) {
            saveSnapshotSelection(
                snapshotId = snapshot.id,
                pickResult = pick,
                selectedMatchesKey = selected?.let(::candidateMatchesKey),
                scenarioId = nextState.scenePresetId,
                positionDraft = nextDraft,
            )
        }
    }

    private fun reanchorToPickedNode(
        snapshot: NormalizedSnapshot,
        newPick: NodePickResult,
    ) {
        val state = uiState
        val currentDraft = state.ruleSettings.positionDraft ?: return
        val transition = reanchorClickPositionDraft(
            draft = currentDraft,
            snapshot = snapshot,
            oldAnchorNode = state.pickResult?.pickedNode,
            newAnchorNode = newPick.pickedNode,
            fallbackPixel = state.currentDesiredOffsetPoint,
        )
        if (!transition.ok) {
            controller.showMessage(
                transition.errors.values.firstOrNull() ?: "无法以该节点作为锚点，请改选其它节点",
                StudioMessageTone.ERROR,
            )
            return
        }
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val nextSettings = state.ruleSettings.copy(positionDraft = transition.draft)
        val nextExtraIds = normalizeExtraFeatureNodeIds(
            state.extraFeatureNodeIds,
            newPick.pickedNode.id,
        )
        var nextState = state.copy(
            pickResult = newPick,
            stackNodes = buildStackNodes(snapshot, newPick, includeFullscreenContainers = true),
            ruleSettings = nextSettings,
            extraFeatureNodeIds = nextExtraIds,
            pickIntent = CanvasPickIntent.ADJUST_OFFSET,
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            candidateDrawerOpen = false,
            dismissedLargeContainerNodeId = null,
        ).clearedPromptResults()
        cancelPromptWork()
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        controller.showMessage(
            "已改选锚点「${nodeLabelText(newPick.pickedNode)}」，落点保持不变",
            StudioMessageTone.SUCCESS,
        )
        regenerateCandidates(
            snapshot = snapshot,
            pickResult = newPick,
            ruleSettings = nextSettings,
            preferredMatchesKey = previousMatchesKey,
            snapshotId = snapshot.id,
            scenarioId = nextState.scenePresetId,
            persistSelection = true,
            switchToCandidates = false,
        )
    }

    fun toggleRepick() {
        val state = uiState
        if (state.pickResult == null) return
        uiState = state.copy(
            pickIntent = if (state.pickIntent == CanvasPickIntent.REPICK) {
                CanvasPickIntent.NORMAL
            } else {
                CanvasPickIntent.REPICK
            },
        )
    }

    fun toggleAddFeature() {
        val state = uiState
        val pick = state.pickResult ?: return
        val baseIntent = if (state.isClickPositionEnabled) {
            CanvasPickIntent.ADJUST_OFFSET
        } else {
            CanvasPickIntent.NORMAL
        }
        if (state.pickIntent == CanvasPickIntent.ADD_FEATURE) {
            uiState = state.copy(pickIntent = baseIntent)
            return
        }
        val normalized = normalizeExtraFeatureNodeIds(
            state.extraFeatureNodeIds,
            pick.pickedNode.id,
        )
        if (normalized.size >= MAX_EXTRA_FEATURE_NODES) {
            uiState = state.copy(
                extraFeatureNodeIds = normalized,
                pickIntent = baseIntent,
            )
            controller.showMessage("最多添加 $MAX_EXTRA_FEATURE_NODES 个补充特征节点")
            return
        }
        uiState = state.copy(
            extraFeatureNodeIds = normalized,
            pickIntent = CanvasPickIntent.ADD_FEATURE,
        )
    }

    fun cancelPickIntent() {
        val nextIntent = unwindCanvasPickIntent(
            intent = uiState.pickIntent,
            positionOffsetEnabled = uiState.isClickPositionEnabled,
        )
        if (uiState.pickIntent != nextIntent) {
            uiState = uiState.copy(pickIntent = nextIntent)
        }
    }

    fun removeExtraFeature(nodeId: Int) {
        val state = uiState
        val nextIds = removeExtraFeatureNodeId(state.extraFeatureNodeIds, nodeId)
        if (nextIds == state.extraFeatureNodeIds) return
        uiState = state.copy(extraFeatureNodeIds = nextIds)
        if (uiState.pickResult != null) {
            regenerateForCurrentPick(
                switchToCandidates = false,
                persistSelection = true,
            )
        } else {
            uiState = syncActiveFlowStep(withActionDraftStatus(uiState))
        }
    }

    fun selectPoint(point: NodePoint) {
        val snapshot = uiState.readyBundle?.snapshot ?: return
        val result = pickNodeAtPoint(snapshot, point)
        val state = uiState
        val primaryPick = state.pickResult
        val returnIntent = if (state.isClickPositionEnabled) {
            CanvasPickIntent.ADJUST_OFFSET
        } else {
            CanvasPickIntent.NORMAL
        }
        if (state.pickIntent == CanvasPickIntent.ADD_FEATURE && primaryPick != null) {
            if (result == null) {
                controller.showMessage("该位置未命中可见节点，请调整选点位置后重试")
                return
            }
            val mutation = addExtraFeatureNodeId(
                current = state.extraFeatureNodeIds,
                primaryNodeId = primaryPick.pickedNode.id,
                nodeId = result.pickedNode.id,
            )
            if (!mutation.accepted) {
                if (mutation.reason == ExtraFeatureRejectReason.SAME_AS_PRIMARY) {
                    controller.showMessage(mutation.message ?: "请选择另一个特征节点")
                    return
                }
                uiState = state.copy(
                    extraFeatureNodeIds = mutation.ids,
                    pickIntent = returnIntent,
                )
                controller.showMessage(mutation.message ?: "无法添加该特征节点")
                return
            }
            uiState = state.copy(
                extraFeatureNodeIds = mutation.ids,
                pickIntent = returnIntent,
            )
            controller.showMessage(
                "已添加联合特征：${nodeLabelText(result.pickedNode)}（需同时出现才触发）",
            )
            regenerateForCurrentPick(
                switchToCandidates = false,
                persistSelection = true,
            )
            return
        }

        if (state.pickIntent == CanvasPickIntent.REPICK_ANCHOR && state.isClickPositionEnabled) {
            if (result == null) {
                controller.showMessage("该位置未命中可见节点，请调整选点位置后重试")
                return
            }
            reanchorToPickedNode(snapshot = snapshot, newPick = result)
            return
        }

        if (result == null) {
            controller.showMessage("该位置未命中可见节点，请调整选点位置后重试")
            return
        }
        applyPickResult(
            snapshot = snapshot,
            result = result,
            switchToCandidates = true,
            aimedPoint = point,
        )
    }

    fun selectStackNode(node: NormalizedSnapshotNode) {
        val snapshot = uiState.readyBundle?.snapshot ?: return
        val existing = snapshot.nodeById[node.id] ?: node
        val picked = pickExistingNode(snapshot, existing)
        if (uiState.isClickPositionEnabled) {
            reanchorToPickedNode(snapshot = snapshot, newPick = picked)
            return
        }
        applyPickResult(
            snapshot = snapshot,
            result = picked,
            switchToCandidates = true,
        )
    }

    private fun applyPickResult(
        snapshot: NormalizedSnapshot,
        result: NodePickResult,
        switchToCandidates: Boolean,
        aimedPoint: NodePoint? = null,
    ) {
        val state = uiState
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        val nextExtraIds = normalizeExtraFeatureNodeIds(
            state.extraFeatureNodeIds,
            result.pickedNode.id,
        )
        val nextDismissed = state.dismissedLargeContainerNodeId
            ?.takeIf { it == result.pickedNode.id }
        var nextState = state.copy(
            pickResult = result,
            stackNodes = buildStackNodes(
                snapshot = snapshot,
                result = result,
                includeFullscreenContainers = state.isClickPositionEnabled,
            ),
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            candidateDrawerOpen = false,
            extraFeatureNodeIds = nextExtraIds,
            pickIntent = if (state.isClickPositionEnabled) {
                CanvasPickIntent.ADJUST_OFFSET
            } else {
                CanvasPickIntent.NORMAL
            },
            lastAimedPoint = aimedPoint ?: result.point,
            dismissedLargeContainerNodeId = nextDismissed,
            activeTab = if (switchToCandidates) WorkspaceTab.CANDIDATES else state.activeTab,
        ).clearedPromptResults()
        cancelPromptWork()
        nextState = withActionDraftStatus(nextState)
        uiState = nextState
        regenerateCandidates(
            snapshot = snapshot,
            pickResult = result,
            ruleSettings = nextState.ruleSettings,
            preferredMatchesKey = previousMatchesKey,
            snapshotId = snapshot.id,
            scenarioId = nextState.scenePresetId,
            persistSelection = true,
            switchToCandidates = switchToCandidates,
        )
    }

    private fun regenerateForCurrentPick(
        switchToCandidates: Boolean,
        persistSelection: Boolean,
    ) {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val pick = state.pickResult ?: return
        cancelPromptWork()
        uiState = state.clearedPromptResults()
        val previousMatchesKey = currentSelectedCandidate()?.let(::candidateMatchesKey)
        regenerateCandidates(
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = state.ruleSettings,
            preferredMatchesKey = previousMatchesKey,
            snapshotId = snapshot.id,
            scenarioId = state.scenePresetId,
            persistSelection = persistSelection,
            switchToCandidates = switchToCandidates,
        )
    }

    private fun buildStackNodes(
        snapshot: NormalizedSnapshot,
        result: NodePickResult,
        includeFullscreenContainers: Boolean = false,
    ): List<NormalizedSnapshotNode> {
        val picked = result.pickedNode
        val visualTargetIds = buildVisualTargetIds(
            snapshot = snapshot,
            pickedNode = picked,
            clickableAncestor = result.clickableAncestor,
        )
        return buildList {
            add(picked)
            visualTargetIds.forEach { nodeId ->
                if (nodeId == picked.id) return@forEach
                val candidate = snapshot.nodeById[nodeId] ?: return@forEach
                if (none { it.id == candidate.id }) add(candidate)
            }
            if (includeFullscreenContainers) {
                getNodeSelectionOptions(
                    snapshot = snapshot,
                    pickResult = result,
                    includeFullscreenContainers = true,
                ).forEach { option ->
                    if (none { it.id == option.node.id }) add(option.node)
                }
            }
        }
    }

    fun loadActive() {
        val snapshotId = uiState.activeSnapshotId ?: return
        loadJob?.cancel()
        candidateJob?.cancel()
        candidateJob = null
        candidateToken += 1
        cancelPromptWork()
        cancelAiWork()
        val token = ++loadToken
        uiState = uiState.copy(
            loadState = WorkspaceLoadState.Loading(snapshotId),
            pickResult = null,
            stackNodes = emptyList(),
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            isGeneratingCandidates = false,
            candidateDrawerOpen = false,
            extraFeatureNodeIds = emptyList(),
            pickIntent = CanvasPickIntent.NORMAL,
            swipeFieldErrors = emptyMap(),
            swipeHardErrors = emptyList(),
            swipeSoftWarnings = emptyList(),
            positionFieldErrors = emptyMap(),
            positionHardErrors = emptyList(),
            positionSoftWarnings = emptyList(),
            positionEvaluation = null,
            aiPositionDragPreview = null,
            lastAimedPoint = null,
            dismissedLargeContainerNodeId = null,
        ).stoppedPromptAndAiWork()
        loadJob = scope.launch {
            try {
                val bundle = controller.loadSnapshotBundle(snapshotId)
                if (closed || token != loadToken) return@launch
                restoreLoadedSnapshot(snapshotId, bundle)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (closed || token != loadToken) return@launch
                uiState = uiState.copy(
                    loadState = WorkspaceLoadState.Failed(snapshotId, e.error),
                    isGeneratingCandidates = false,
                )
            } catch (e: Throwable) {
                if (closed || token != loadToken) return@launch
                val error = DeviceServiceError(
                    code = DeviceServiceErrorCode.INVALID_RESPONSE,
                    message = e.message?.takeIf { it.isNotBlank() } ?: "加载快照失败",
                    hint = DeviceServiceHints.INVALID_RESPONSE,
                    retryable = true,
                )
                uiState = uiState.copy(
                    loadState = WorkspaceLoadState.Failed(snapshotId, error),
                    isGeneratingCandidates = false,
                )
            }
        }
    }

    private fun restoreLoadedSnapshot(
        snapshotId: Long,
        bundle: LoadedSnapshotBundle,
    ) {
        val snapshot = bundle.snapshot
        val remembered = snapshotMemory.get(snapshotId)
        val rememberedPreset = remembered?.scenarioId?.let { scenarioId ->
            RULE_SETTINGS_PRESETS.firstOrNull { it.id == scenarioId }
        }
        val targetMode = if (!actionModeTouched && rememberedPreset != null) {
            presetMode(rememberedPreset)
        } else {
            uiState.actionMode
        }
        val modePresets = presetsForActionMode(targetMode)
        val preset = rememberedPreset?.takeIf { presetMode(it) == targetMode }
            ?: modePresets.firstOrNull { it.id == uiState.scenePresetId }
            ?: defaultScenePresetForMode(targetMode)
        val applied = applyScenarioSettingsForMode(
            preset = preset,
            snapshot = snapshot,
            previousSettings = uiState.ruleSettings,
            previousSwipeDraft = uiState.swipeDraft,
            preserveSwipeDraftForSwipePreset = uiState.swipeDraft != null,
        )
        val restoredRuleSettings = applied.ruleSettings.copy(
            positionDraft = remembered?.positionDraft,
        )
        val restoredPositionActive = isClickPositionModeActive(targetMode, restoredRuleSettings)
        val restoredPick = restorePickResult(snapshot, remembered)
        val restoredStackNodes = restoredPick?.let {
            buildStackNodes(snapshot, it, includeFullscreenContainers = restoredPositionActive)
        }.orEmpty()
        val nextLastClick = if (presetMode(preset) == ACTION_MODE_CLICK) {
            preset.id
        } else {
            uiState.lastClickScenarioId
        }
        val nextLastSwipe = if (presetMode(preset) == ACTION_MODE_SWIPE) {
            preset.id
        } else {
            uiState.lastSwipeScenarioId
        }

        var nextState = uiState.copy(
            loadState = WorkspaceLoadState.Ready(bundle),
            actionMode = targetMode,
            scenePresetId = preset.id,
            ruleSettings = restoredRuleSettings,
            swipeDraft = applied.swipeDraft
                ?: if (targetMode == ACTION_MODE_SWIPE) defaultSwipeDraft() else null,
            lastClickScenarioId = nextLastClick,
            lastSwipeScenarioId = nextLastSwipe,
            pickResult = restoredPick,
            stackNodes = restoredStackNodes,
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            isGeneratingCandidates = false,
            candidateDrawerOpen = false,
            extraFeatureNodeIds = emptyList(),
            pickIntent = if (restoredPositionActive) {
                CanvasPickIntent.ADJUST_OFFSET
            } else {
                CanvasPickIntent.NORMAL
            },
            lastAimedPoint = remembered?.point ?: restoredPick?.point,
            dismissedLargeContainerNodeId = null,
        ).clearedPromptResults().stoppedAiLoading()
        nextState = withActionDraftStatus(nextState)
        uiState = nextState
        if (uiState.mode == WorkspaceMode.FLOW && uiState.steps.isEmpty()) {
            initializeFlowStepsIfNeeded()
        }
        if (restoredPick != null) {
            regenerateCandidates(
                snapshot = snapshot,
                pickResult = restoredPick,
                ruleSettings = restoredRuleSettings,
                preferredMatchesKey = remembered?.selectedCandidateMatchesKey,
                snapshotId = snapshotId,
                scenarioId = preset.id,
                persistSelection = false,
                switchToCandidates = false,
            )
        }
    }

    private fun restorePickResult(
        snapshot: NormalizedSnapshot,
        remembered: SnapshotSelectionMemory?,
    ): NodePickResult? {
        if (remembered == null) return null
        val rememberedNode = remembered.nodeId?.let { nodeId -> snapshot.nodeById[nodeId] }
        if (rememberedNode != null) {
            return pickExistingNode(snapshot, rememberedNode)
        }
        val rememberedPoint = remembered.point ?: return null
        return pickNodeAtPoint(snapshot, rememberedPoint)
    }

    private fun initializeFlowStepsIfNeeded() {
        if (closed) return
        if (uiState.mode != WorkspaceMode.FLOW) return
        if (uiState.steps.isNotEmpty()) return
        if (flowJob?.isActive == true) return
        val ids = uiState.snapshotIds
        val activeSnapshotId = uiState.activeSnapshotId ?: ids.firstOrNull() ?: return
        val token = ++flowToken
        uiState = uiState.copy(isPreparingFlow = true)
        flowJob = scope.launch {
            val loadedBundles = LinkedHashMap<Long, LoadedSnapshotBundle>()
            var activeError: DeviceServiceException? = null
            for (snapshotId in ids) {
                try {
                    loadedBundles[snapshotId] = controller.loadSnapshotBundle(snapshotId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: DeviceServiceException) {
                    if (snapshotId == activeSnapshotId) activeError = e
                } catch (_: Throwable) {
                    Unit
                }
            }
            if (closed || token != flowToken) return@launch
            if (uiState.mode != WorkspaceMode.FLOW) {
                uiState = uiState.copy(isPreparingFlow = false)
                return@launch
            }
            if (uiState.steps.isNotEmpty()) {
                uiState = refreshFlowDraft(uiState.copy(isPreparingFlow = false))
                return@launch
            }
            val snapshots = ids.mapNotNull { loadedBundles[it]?.snapshot }
            if (snapshots.isEmpty()) {
                val error = activeError
                uiState = if (error != null) {
                    uiState.copy(
                        isPreparingFlow = false,
                        loadState = WorkspaceLoadState.Failed(activeSnapshotId, error.error),
                    )
                } else {
                    uiState.copy(isPreparingFlow = false)
                }
                controller.showMessage("加载流程快照失败，请返回后重试", StudioMessageTone.ERROR)
                return@launch
            }

            val currentState = uiState
            val currentReady = currentState.readyBundle?.snapshot
            val activeSnapshot = currentReady?.takeIf { it.id in ids }
                ?: snapshots.firstOrNull { it.id == activeSnapshotId }
                ?: snapshots.first()
            val activeIndex = ids.indexOf(activeSnapshot.id).takeIf { it >= 0 }
                ?: currentState.activeIndex
            val baseSteps = createFlowWorkspaceSteps(snapshots)
            val syncedSteps = baseSteps.map { step ->
                if (
                    step.snapshotId == activeSnapshot.id &&
                    currentReady?.id == activeSnapshot.id
                ) {
                    step.copy(
                        ruleSettings = currentState.ruleSettings,
                        scenarioId = currentState.scenePresetId,
                        pickResult = currentState.pickResult,
                        candidates = currentState.candidates,
                        selectedCandidateId = currentState.selectedCandidateId,
                        extraFeatureNodeIds = currentState.extraFeatureNodeIds,
                        swipeDraft = currentState.swipeDraft,
                    )
                } else {
                    step
                }
            }
            val activeStep = syncedSteps.firstOrNull {
                it.snapshotId == activeSnapshot.id
            } ?: syncedSteps.first()
            val nextLoadState = when {
                currentReady?.id == activeSnapshot.id -> currentState.loadState
                loadedBundles[activeSnapshot.id] != null ->
                    WorkspaceLoadState.Ready(loadedBundles.getValue(activeSnapshot.id))
                else -> currentState.loadState
            }
            val flowName = if (
                currentState.flowName.isBlank() ||
                currentState.flowName == FLOW_DEFAULT_NAME
            ) {
                activeSnapshot.appInfo?.name?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { "${it}多步骤规则" }
                    ?: FLOW_DEFAULT_NAME
            } else {
                currentState.flowName
            }
            val withSteps = currentState.copy(
                steps = syncedSteps,
                activeStepId = activeStep.id,
                activeIndex = activeIndex,
                loadState = nextLoadState,
                flowName = flowName,
                isPreparingFlow = false,
            )
            uiState = refreshFlowDraft(withSteps)
        }
    }

    fun selectFlowStep(stepId: String) {
        val state = uiState
        val step = state.steps.firstOrNull { it.id == stepId } ?: return
        cancelPromptWork()
        cancelAiWork()
        val readySnapshot = state.readyBundle?.snapshot
        if (readySnapshot != null && readySnapshot.id == step.snapshotId) {
            candidateJob?.cancel()
            candidateJob = null
            candidateToken += 1
            uiState = applyFlowStepToState(
                base = state.copy(
                    activeStepId = step.id,
                    aiPositionDragPreview = null,
                ).stoppedPromptAndAiWork(),
                stepInput = step,
                bundle = null,
            )
            return
        }

        val snapshotId = step.snapshotId
        val index = state.snapshotIds.indexOf(snapshotId)
        loadJob?.cancel()
        candidateJob?.cancel()
        candidateJob = null
        candidateToken += 1
        val token = ++loadToken
        uiState = state.copy(
            activeIndex = if (index >= 0) index else state.activeIndex,
            activeStepId = stepId,
            loadState = WorkspaceLoadState.Loading(snapshotId),
            pickResult = null,
            stackNodes = emptyList(),
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            isGeneratingCandidates = false,
            candidateDrawerOpen = false,
            extraFeatureNodeIds = emptyList(),
            pickIntent = CanvasPickIntent.NORMAL,
            swipeFieldErrors = emptyMap(),
            swipeHardErrors = emptyList(),
            swipeSoftWarnings = emptyList(),
            positionFieldErrors = emptyMap(),
            positionHardErrors = emptyList(),
            positionSoftWarnings = emptyList(),
            positionEvaluation = null,
            aiPositionDragPreview = null,
            lastAimedPoint = null,
            dismissedLargeContainerNodeId = null,
        ).stoppedPromptAndAiWork()
        loadJob = scope.launch {
            try {
                val bundle = controller.loadSnapshotBundle(snapshotId)
                if (closed || token != loadToken) return@launch
                val currentStep = uiState.steps.firstOrNull { it.id == stepId }
                if (currentStep == null) {
                    restoreLoadedSnapshot(snapshotId, bundle)
                } else {
                    uiState = applyFlowStepToState(
                        base = uiState.copy(loadState = WorkspaceLoadState.Ready(bundle)),
                        stepInput = currentStep,
                        bundle = bundle,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (closed || token != loadToken) return@launch
                uiState = uiState.copy(
                    loadState = WorkspaceLoadState.Failed(snapshotId, e.error),
                    isGeneratingCandidates = false,
                )
            } catch (e: Throwable) {
                if (closed || token != loadToken) return@launch
                val error = DeviceServiceError(
                    code = DeviceServiceErrorCode.INVALID_RESPONSE,
                    message = e.message?.takeIf { it.isNotBlank() } ?: "加载流程步骤快照失败",
                    hint = DeviceServiceHints.INVALID_RESPONSE,
                    retryable = true,
                )
                uiState = uiState.copy(
                    loadState = WorkspaceLoadState.Failed(snapshotId, error),
                    isGeneratingCandidates = false,
                )
            }
        }
    }

    private fun applyFlowStepToState(
        base: WorkspaceUiState,
        stepInput: FlowWorkspaceStep,
        bundle: LoadedSnapshotBundle?,
    ): WorkspaceUiState {
        val snapshot = bundle?.snapshot ?: stepInput.snapshot ?: base.readyBundle?.snapshot ?: return base
        val pick = stepInput.pickResult?.let { oldPick ->
            snapshot.nodeById[oldPick.pickedNode.id]?.let { pickExistingNode(snapshot, it) } ?: oldPick
        }
        val baseDraft = stepInput.swipeDraft
            ?: stepInput.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
        val domainDraft = baseDraft
            ?: if (stepInput.actionMode == ACTION_MODE_SWIPE) defaultSwipeDraft() else null
        val syncedSettings = if (
            stepInput.actionMode == ACTION_MODE_SWIPE &&
            domainDraft != null
        ) {
            stepInput.ruleSettings.copy(swipeDraft = toRuleSwipeDraft(domainDraft))
        } else {
            stepInput.ruleSettings
        }
        val withSnapshot = stepInput.copy(
            snapshotId = snapshot.id,
            snapshot = snapshot,
            pickResult = pick,
            ruleSettings = syncedSettings,
            swipeDraft = domainDraft,
        )
        val selected = withSnapshot.selectedCandidate
        val step = withSnapshot.copy(selectedCandidateId = selected?.id)
        val nextSteps = base.steps.map { existing ->
            if (existing.id == step.id) step else existing
        }
        val nextIndex = base.snapshotIds.indexOf(snapshot.id).takeIf { it >= 0 } ?: base.activeIndex
        val stepPositionActive = step.isPositionMode
        var nextState = base.copy(
            activeStepId = step.id,
            activeIndex = nextIndex,
            loadState = bundle?.let { WorkspaceLoadState.Ready(it) } ?: base.loadState,
            actionMode = step.actionMode,
            scenePresetId = step.scenarioId,
            ruleSettings = syncedSettings,
            swipeDraft = domainDraft,
            pickResult = pick,
            stackNodes = pick?.let {
                buildStackNodes(snapshot, it, includeFullscreenContainers = stepPositionActive)
            }.orEmpty(),
            candidates = step.candidates,
            selectedCandidateId = selected?.id,
            hitNodes = selected?.validation?.clickNodes.orEmpty(),
            supportNodes = selected?.validation?.supportNodes.orEmpty(),
            extraFeatureNodeIds = normalizeExtraFeatureNodeIds(
                step.extraFeatureNodeIds,
                pick?.pickedNode?.id,
            ),
            pickIntent = if (stepPositionActive) {
                CanvasPickIntent.ADJUST_OFFSET
            } else {
                CanvasPickIntent.NORMAL
            },
            lastAimedPoint = pick?.point,
            dismissedLargeContainerNodeId = null,
            isGeneratingCandidates = false,
            candidateDrawerOpen = false,
            steps = nextSteps,
        ).clearedPromptResults()
        nextState = withActionDraftStatus(nextState, selected)
        return refreshFlowDraft(nextState)
    }

    fun addFlowStep() {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: run {
            controller.showMessage("请先打开一个快照")
            return
        }
        val lastStep = state.steps.lastOrNull()
        val inheritedSettings = lastStep?.ruleSettings ?: state.ruleSettings
        val inheritedScenarioId = lastStep?.scenarioId ?: state.scenePresetId
        val inheritedDraft = lastStep?.swipeDraft
            ?: inheritedSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
        val isSwipeStep = inheritedSettings.action == ACTION_MODE_SWIPE
        val effectiveDraft = inheritedDraft
            ?: if (isSwipeStep) defaultSwipeDraft() else null
        val effectiveSettings = (
            if (
                isSwipeStep &&
                effectiveDraft != null &&
                inheritedSettings.swipeDraft == null
            ) {
                inheritedSettings.copy(swipeDraft = toRuleSwipeDraft(effectiveDraft))
            } else {
                inheritedSettings
            }
            ).copy(positionDraft = null)
        val newStep = createAddedFlowWorkspaceStep(
            snapshot = snapshot,
            existingSteps = state.steps,
            ruleSettings = effectiveSettings,
            scenarioId = inheritedScenarioId,
        ).copy(swipeDraft = effectiveDraft)

        var nextState = state.copy(
            mode = WorkspaceMode.FLOW,
            activeTab = WorkspaceTab.SCENE,
            steps = state.steps + newStep,
            activeStepId = newStep.id,
            actionMode = newStep.actionMode,
            scenePresetId = newStep.scenarioId,
            ruleSettings = newStep.ruleSettings,
            swipeDraft = newStep.swipeDraft,
            pickResult = null,
            stackNodes = emptyList(),
            hitNodes = emptyList(),
            supportNodes = emptyList(),
            candidates = emptyList(),
            selectedCandidateId = null,
            extraFeatureNodeIds = emptyList(),
            pickIntent = CanvasPickIntent.NORMAL,
            lastAimedPoint = null,
            dismissedLargeContainerNodeId = null,
            isGeneratingCandidates = false,
            candidateDrawerOpen = false,
        ).clearedPromptResults()
        cancelPromptWork()
        nextState = withActionDraftStatus(nextState)
        uiState = refreshFlowDraft(nextState)
        controller.showMessage("已添加新步骤，请在当前快照上选择目标控件")
    }

    fun removeFlowStep(stepId: String) {
        val state = uiState
        val removal = removeFlowStepAndResolveActive(
            steps = state.steps,
            activeStepId = state.activeStepId,
            stepId = stepId,
        )
        if (removal.steps == state.steps) return
        val wasActive = state.activeStepId == stepId
        if (!wasActive) {
            uiState = refreshFlowDraft(state.copy(steps = removal.steps))
            return
        }
        val nextActiveId = removal.activeStepId
        if (nextActiveId == null) {
            uiState = state.copy(
                steps = emptyList(),
                activeStepId = null,
                pickResult = null,
                stackNodes = emptyList(),
                hitNodes = emptyList(),
                supportNodes = emptyList(),
                candidates = emptyList(),
                selectedCandidateId = null,
                extraFeatureNodeIds = emptyList(),
                pickIntent = CanvasPickIntent.NORMAL,
                positionFieldErrors = emptyMap(),
                positionHardErrors = emptyList(),
                positionSoftWarnings = emptyList(),
                positionEvaluation = null,
                isGeneratingCandidates = false,
                flowDraft = null,
                flowPreview = "",
            )
            return
        }
        uiState = refreshFlowDraft(
            state.copy(
                steps = removal.steps,
                activeStepId = nextActiveId,
            ),
        )
        selectFlowStep(nextActiveId)
    }

    fun moveFlowStep(stepId: String, direction: Int) {
        val state = uiState
        val nextSteps = moveFlowWorkspaceStep(state.steps, stepId, direction)
        if (nextSteps == state.steps) return
        uiState = refreshFlowDraft(state.copy(steps = nextSteps))
    }

    fun updateFlowName(value: String) {
        val state = uiState
        if (state.flowName == value) return
        uiState = refreshFlowDraft(state.copy(flowName = value))
    }

    fun updateFlowDesc(value: String) {
        val state = uiState
        if (state.flowDesc == value) return
        uiState = refreshFlowDraft(state.copy(flowDesc = value))
    }

    fun updateFlowStepTitle(stepId: String, title: String) {
        val state = uiState
        val nextSteps = state.steps.map { step ->
            if (step.id == stepId) step.copy(title = title) else step
        }
        uiState = refreshFlowDraft(state.copy(steps = nextSteps))
    }

    fun updateFlowStepNote(stepId: String, note: String) {
        val state = uiState
        val nextSteps = state.steps.map { step ->
            if (step.id == stepId) step.copy(note = note) else step
        }
        uiState = refreshFlowDraft(state.copy(steps = nextSteps))
    }

    fun selectStepScenario(stepId: String, preset: RuleSettingsPreset) {
        val state = uiState
        val step = state.steps.firstOrNull { it.id == stepId } ?: return
        val updatedStep = applyStepScenarioPreset(step, preset)
        actionModeTouched = true
        var nextState = state.copy(
            steps = state.steps.map { if (it.id == stepId) updatedStep else it },
            lastClickScenarioId = if (presetMode(preset) == ACTION_MODE_CLICK) {
                preset.id
            } else {
                state.lastClickScenarioId
            },
            lastSwipeScenarioId = if (presetMode(preset) == ACTION_MODE_SWIPE) {
                preset.id
            } else {
                state.lastSwipeScenarioId
            },
        )
        if (stepId == state.activeStepId) {
            val selected = updatedStep.selectedCandidate
            val domainDraft = updatedStep.swipeDraft
                ?: if (updatedStep.actionMode == ACTION_MODE_SWIPE) defaultSwipeDraft() else null
            nextState = nextState.copy(
                actionMode = updatedStep.actionMode,
                scenePresetId = updatedStep.scenarioId,
                ruleSettings = updatedStep.ruleSettings,
                swipeDraft = domainDraft,
                candidates = updatedStep.candidates,
                selectedCandidateId = selected?.id,
                hitNodes = selected?.validation?.clickNodes.orEmpty(),
                supportNodes = selected?.validation?.supportNodes.orEmpty(),
                pickIntent = if (updatedStep.isPositionMode) {
                    CanvasPickIntent.ADJUST_OFFSET
                } else {
                    CanvasPickIntent.NORMAL
                },
                isGeneratingCandidates = false,
                candidateDrawerOpen = false,
            )
            nextState = withActionDraftStatus(nextState, selected)
        }
        uiState = refreshFlowDraft(nextState)
    }

    private fun regenerateCandidates(
        snapshot: NormalizedSnapshot,
        pickResult: NodePickResult,
        ruleSettings: RuleSettings,
        preferredMatchesKey: String?,
        snapshotId: Long,
        scenarioId: String,
        persistSelection: Boolean,
        switchToCandidates: Boolean,
        keepExistingCandidates: Boolean = false,
    ) {
        candidateJob?.cancel()
        val token = ++candidateToken
        val extraFeatureNodes = resolveExtraFeatureNodes(
            snapshot = snapshot,
            ids = uiState.extraFeatureNodeIds,
            primaryNodeId = pickResult.pickedNode.id,
        )
        val keepExisting = keepExistingCandidates && uiState.candidates.isNotEmpty()
        var nextState = uiState.copy(
            ruleSettings = ruleSettings,
            scenePresetId = scenarioId,
            candidates = if (keepExisting) uiState.candidates else emptyList(),
            selectedCandidateId = if (keepExisting) uiState.selectedCandidateId else null,
            isGeneratingCandidates = true,
            hitNodes = if (keepExisting) uiState.hitNodes else emptyList(),
            supportNodes = if (keepExisting) uiState.supportNodes else emptyList(),
            candidateDrawerOpen = false,
            activeTab = if (switchToCandidates) WorkspaceTab.CANDIDATES else uiState.activeTab,
        )
        nextState = withActionDraftStatus(nextState)
        nextState = syncActiveFlowStep(nextState)
        uiState = nextState
        if (persistSelection) {
            saveSnapshotSelection(
                snapshotId = snapshotId,
                pickResult = pickResult,
                selectedMatchesKey = preferredMatchesKey,
                scenarioId = scenarioId,
                positionDraft = ruleSettings.positionDraft,
            )
        }

        candidateJob = scope.launch {
            try {
                val candidates = withContext(Dispatchers.Default) {
                    generateRegionSelectorCandidates(
                        snapshot = snapshot,
                        ruleSettings = ruleSettings,
                        pickResult = pickResult,
                        extraFeatureNodes = extraFeatureNodes,
                    )
                }
                if (closed || token != candidateToken) return@launch
                val current = uiState
                if (current.activeSnapshotId != snapshotId) return@launch
                val selected = selectPreservedCandidate(candidates, preferredMatchesKey)
                var updated = current.copy(
                    candidates = candidates,
                    selectedCandidateId = selected?.id,
                    isGeneratingCandidates = false,
                    hitNodes = selected?.validation?.clickNodes.orEmpty(),
                    supportNodes = selected?.validation?.supportNodes.orEmpty(),
                )
                updated = withActionDraftStatus(updated, selected)
                updated = syncActiveFlowStep(updated)
                uiState = updated
                if (persistSelection) {
                    saveSnapshotSelection(
                        snapshotId = snapshotId,
                        pickResult = pickResult,
                        selectedMatchesKey = selected?.let(::candidateMatchesKey),
                        scenarioId = scenarioId,
                        positionDraft = updated.ruleSettings.positionDraft,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                if (closed || token != candidateToken) return@launch
                uiState = syncActiveFlowStep(
                    uiState.copy(isGeneratingCandidates = false),
                )
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                controller.showMessage("生成候选规则失败：$detail", StudioMessageTone.ERROR)
            }
        }
    }

    fun selectGeneratedCandidate(candidateId: String) {
        val state = uiState
        val candidate = state.candidates.firstOrNull { it.id == candidateId } ?: return
        var updated = state.copy(
            selectedCandidateId = candidate.id,
            hitNodes = candidate.validation.clickNodes,
            supportNodes = candidate.validation.supportNodes,
        )
        updated = withActionDraftStatus(updated, candidate)
        updated = syncActiveFlowStep(updated)
        uiState = updated
        val snapshot = state.readyBundle?.snapshot
        val pick = state.pickResult
        if (snapshot != null && pick != null) {
            saveSnapshotSelection(
                snapshotId = snapshot.id,
                pickResult = pick,
                selectedMatchesKey = candidateMatchesKey(candidate),
                scenarioId = state.scenePresetId,
            )
        }
    }

    fun selectCandidateFromDrawer(candidateId: String) {
        selectGeneratedCandidate(candidateId)
        closeCandidateDrawer()
    }

    fun openCandidateDrawer() {
        if (uiState.candidates.isNotEmpty()) {
            uiState = uiState.copy(candidateDrawerOpen = true)
        }
    }

    fun closeCandidateDrawer() {
        if (uiState.candidateDrawerOpen) {
            uiState = uiState.copy(candidateDrawerOpen = false)
        }
    }

    fun copyJson5() {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val candidate = state.selectedCandidate ?: run {
            controller.showMessage("请先生成并选择候选规则")
            return
        }
        val appDraft = createAppRuleDraft(snapshot, state.ruleSettings, candidate, state.candidates)
        if (!ensureActionExportAllowed(state, snapshot, appDraft, candidate)) return
        val json5 = stringifyRuleDraft(appDraft)
        val copied = controller.copyToClipboard(json5)
        if (copied) {
            controller.showMessage("已复制 JSON5 规则，可直接在 GKD 导入", StudioMessageTone.SUCCESS)
        }
    }

    fun importToGkd() {
        if (uiState.isImportingToGkd) return
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val candidate = state.selectedCandidate ?: run {
            controller.showMessage("请先生成并选择候选规则")
            return
        }
        val appDraft = createAppRuleDraft(snapshot, state.ruleSettings, candidate, state.candidates)
        if (!ensureActionExportAllowed(state, snapshot, appDraft, candidate)) return
        uiState = state.copy(isImportingToGkd = true)
        scope.launch {
            try {
                val result = controller.importAppRuleDraftToGkd(appDraft)
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                val renamed = result.renamedGroups
                val renameNote = if (renamed.isNotEmpty()) {
                    "，规则组重名已自动重命名为「${renamed.joinToString("、") { it.to }}」"
                } else {
                    ""
                }
                controller.showMessage(
                    "已写入 GKD 本地规则（新增 ${result.result.addedGroups} 组 / ${result.result.addedRules} 条）$renameNote",
                    StudioMessageTone.SUCCESS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                controller.showMessage(
                    "写入 GKD 失败：${e.error.message}。修正指引：${e.error.hint}",
                    StudioMessageTone.ERROR,
                )
            } catch (e: Throwable) {
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                controller.showMessage(
                    "写入 GKD 失败：$detail。请先在 GKD 中核对规则是否已写入，确认未写入后再重试",
                    StudioMessageTone.ERROR,
                )
            }
        }
    }

    fun copyFlowJson5() {
        val state = uiState
        val preview = buildFlowDraftPreview(state.flowName, state.flowDesc, state.steps)
        val draft = preview.draft ?: run {
            controller.showMessage("请先为至少一个步骤选择候选规则")
            return
        }
        if (!ensureFlowExportAllowed(state, draft)) return
        val copied = controller.copyToClipboard(preview.preview)
        if (copied) {
            controller.showMessage("已复制流程 JSON5，可直接在 GKD 导入", StudioMessageTone.SUCCESS)
        }
    }

    fun importFlowToGkd() {
        if (uiState.isImportingToGkd) return
        val state = uiState
        val preview = buildFlowDraftPreview(state.flowName, state.flowDesc, state.steps)
        val draft = preview.draft ?: run {
            controller.showMessage("请先为至少一个步骤选择候选规则")
            return
        }
        if (!ensureFlowExportAllowed(state, draft)) return
        uiState = refreshFlowDraft(
            state.copy(
                flowDraft = draft,
                flowPreview = preview.preview,
                isImportingToGkd = true,
            ),
        )
        scope.launch {
            try {
                val result = controller.importAppRuleDraftToGkd(draft)
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                val renamed = result.renamedGroups
                val renameNote = if (renamed.isNotEmpty()) {
                    "，规则组重名已自动重命名为「${renamed.joinToString("、") { it.to }}」"
                } else {
                    ""
                }
                controller.showMessage(
                    "已写入 GKD 本地规则（流程新增 ${result.result.addedGroups} 组 / ${result.result.addedRules} 条）$renameNote",
                    StudioMessageTone.SUCCESS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                controller.showMessage(
                    "写入 GKD 失败：${e.error.message}。修正指引：${e.error.hint}",
                    StudioMessageTone.ERROR,
                )
            } catch (e: Throwable) {
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                controller.showMessage(
                    "写入 GKD 失败：$detail。请先在 GKD 中核对规则是否已写入，确认未写入后再重试",
                    StudioMessageTone.ERROR,
                )
            }
        }
    }

    fun startSelectedCandidateTest() {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: run {
            controller.showMessage("请先打开一个快照")
            return
        }
        val pick = state.pickResult ?: run {
            controller.showMessage("请先在截图上选择目标节点")
            return
        }
        val candidate = state.selectedCandidate ?: run {
            controller.showMessage("请先生成并选择候选规则")
            return
        }
        val appDraft = createAppRuleDraft(snapshot, state.ruleSettings, candidate, state.candidates)
        if (!ensureActionExportAllowed(state, snapshot, appDraft, candidate)) return
        val index = state.candidates.indexOfFirst { it.id == candidate.id }.takeIf { it >= 0 } ?: 0
        val title = humanStrategyTitle(candidate.strategyName)
        val input = StartOfflineCandidateInput(
            mode = if (state.mode == WorkspaceMode.FLOW) InlineAiMode.FLOW else InlineAiMode.SINGLE,
            sourceKey = appDraft.toJsonObject().toString(),
            title = title,
            summary = candidate.title,
            app = appDraft,
            snapshotId = JsonPrimitive(snapshot.id),
            controlKey = controlKeyFor(snapshot, pick.pickedNode),
            appName = resolveWorkspaceAppName(snapshot),
            nodeId = JsonPrimitive(pick.pickedNode.id),
            selectorIndex = JsonPrimitive(index + 1),
            thumbnailUrl = null,
        )
        controller.startOfflineCandidateTest(input)
        controller.showMessage(
            "已将「$title」加入当前测试（测试中 ${controller.activeTestingCount}）",
            StudioMessageTone.SUCCESS,
        )
    }

    fun startFlowTest() {
        val state = uiState
        val preview = buildFlowDraftPreview(state.flowName, state.flowDesc, state.steps)
        val draft = preview.draft ?: run {
            controller.showMessage("请先为至少一个步骤选择候选规则")
            return
        }
        if (!ensureFlowExportAllowed(state, draft)) return
        val activeStep = state.activeFlowStep ?: state.steps.firstOrNull()
        val activeSnapshot = activeStep?.snapshot ?: state.readyBundle?.snapshot
        val activePick = activeStep?.pickResult ?: state.pickResult
        val activeStepIndex = state.steps.indexOfFirst { it.id == activeStep?.id }.takeIf { it >= 0 } ?: 0
        val title = state.flowName.trim().ifBlank { FLOW_DEFAULT_NAME }
        val input = StartOfflineCandidateInput(
            mode = InlineAiMode.FLOW,
            sourceKey = draft.toJsonObject().toString(),
            title = title,
            summary = "${state.steps.size} 步流程",
            app = draft,
            snapshotId = (activeStep?.snapshotId ?: activeSnapshot?.id)?.let(::JsonPrimitive),
            controlKey = "flow:" + state.steps.joinToString(",") { it.snapshotId.toString() },
            appName = activeSnapshot?.let(::resolveWorkspaceAppName) ?: title,
            nodeId = activePick?.pickedNode?.id?.let(::JsonPrimitive),
            selectorIndex = JsonPrimitive(activeStepIndex + 1),
            thumbnailUrl = null,
        )
        controller.startOfflineCandidateTest(input)
        controller.showMessage(
            "已将流程「$title」加入当前测试（测试中 ${controller.activeTestingCount}）",
            StudioMessageTone.SUCCESS,
        )
    }

    fun openTestsTab() {
        val state = uiState
        val synced = if (
            state.mode == WorkspaceMode.FLOW &&
            state.steps.isNotEmpty() &&
            state.activeStepId != null
        ) {
            syncActiveFlowStep(state)
        } else {
            state
        }
        val snapshot = synced.readyBundle?.snapshot
        val pick = synced.pickResult
        if (snapshot != null && pick != null) {
            saveSnapshotSelection(
                snapshotId = snapshot.id,
                pickResult = pick,
                selectedMatchesKey = synced.selectedCandidate?.let(::candidateMatchesKey),
                scenarioId = synced.scenePresetId,
            )
        }
        uiState = synced
        controller.exitWorkspace()
        controller.openTab(MainTab.TESTS)
    }

    fun openAiSettings() {
        controller.exitWorkspace()
        controller.openTab(MainTab.SETTINGS)
    }

    fun copyHelpPrompt() {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: run {
            controller.showMessage("请先打开一个快照")
            return
        }
        val prompt = if (state.mode == WorkspaceMode.FLOW) {
            if (state.steps.isEmpty()) {
                controller.showMessage("请先为流程添加步骤并选点")
                return
            }
            buildFlowHelpPrompt(state.flowName, state.flowDesc, state.steps)
        } else {
            val pick = state.pickResult ?: run {
                controller.showMessage("请先在截图上选择目标节点，再复制求助提示词")
                return
            }
            buildSingleHelpPrompt(
                snapshot = snapshot,
                pickResult = pick,
                ruleSettings = state.ruleSettings,
                extraFeatureNodes = state.extraFeatureNodes,
                fewShotHits = null,
                scenario = workspaceScenarioInfo(state.scenePresetId),
            )
        }
        val label = if (state.mode == WorkspaceMode.FLOW) "多步流程" else "单步"
        if (controller.copyToClipboard(prompt)) {
            uiState = uiState.copy(
                promptState = uiState.promptState.copy(
                    errorMessage = null,
                    statusMessage = "已复制${label}求助提示词，可粘贴到外部 AI 获取规则。",
                ),
            )
            controller.showMessage("已复制${label}求助提示词", StudioMessageTone.SUCCESS)
        }
    }

    fun updatePromptPasteText(value: String) {
        val current = uiState.promptState
        if (current.pasteText == value && current.errorMessage == null) return
        uiState = uiState.copy(
            promptState = current.copy(pasteText = value, errorMessage = null),
        )
    }

    fun parseExternalAiReply() {
        if (uiState.promptState.isProcessing) return
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: run {
            controller.showMessage("请先打开一个快照")
            return
        }
        val text = state.promptState.pasteText
        if (text.isBlank()) {
            uiState = state.copy(
                promptState = state.promptState.copy(
                    errorMessage = "请先粘贴外部 AI 回复（JSON5 代码块或 { candidates: [...] }）",
                ),
            )
            controller.showMessage("请先粘贴外部 AI 回复", StudioMessageTone.ERROR)
            return
        }
        val pickedNode = if (state.mode == WorkspaceMode.FLOW) {
            state.activeFlowStep?.pickResult?.pickedNode ?: state.pickResult?.pickedNode
        } else {
            state.pickResult?.pickedNode
        }
        if (state.mode == WorkspaceMode.SINGLE && pickedNode == null) {
            uiState = state.copy(
                promptState = state.promptState.copy(
                    errorMessage = "请先在画布上选择目标节点，再解析并校验外部 AI 回复",
                ),
            )
            controller.showMessage("请先在画布上选择目标节点", StudioMessageTone.ERROR)
            return
        }
        if (state.mode == WorkspaceMode.FLOW && state.steps.isEmpty()) {
            uiState = state.copy(
                promptState = state.promptState.copy(errorMessage = "请先为流程添加至少一个步骤并选点"),
            )
            controller.showMessage("请先为流程添加步骤", StudioMessageTone.ERROR)
            return
        }
        cancelPromptWork()
        val token = ++promptToken
        val snapshotId = snapshot.id
        val allowActionDelay = (state.ruleSettings.actionDelay ?: 0) >= 1000
        val desiredOffsetPoint = if (state.mode == WorkspaceMode.FLOW) {
            null
        } else {
            state.currentDesiredOffsetPoint
        }
        val isClickPositionMode = if (state.mode == WorkspaceMode.FLOW) {
            state.steps.any { it.isPositionMode }
        } else {
            state.isClickPositionEnabled
        }
        uiState = state.copy(
            promptState = state.promptState.copy(
                isProcessing = true,
                errorMessage = null,
                statusMessage = null,
            ),
        )
        promptJob = scope.launch {
            try {
                val analyzed = withContext(Dispatchers.Default) {
                    WorkspaceAiCandidateAnalyzer.analyzeRawReply(
                        snapshot = snapshot,
                        pickedNode = pickedNode,
                        rawReply = text,
                        allowActionDelay = allowActionDelay,
                        desiredOffsetPoint = desiredOffsetPoint,
                        isClickPositionMode = isClickPositionMode,
                    )
                }
                if (closed || token != promptToken) return@launch
                val current = uiState
                if (current.activeSnapshotId != snapshotId) return@launch
                val selected = analyzed.results.firstOrNull()
                val (hits, supports) = highlightNodesFor(snapshot, selected)
                val passed = analyzed.results.count {
                    it.verification?.status == AiVerificationStatus.PASS
                }
                val status = buildString {
                    append("已解析 ${analyzed.results.size} 个候选，通过 $passed 个")
                    if (analyzed.repairedCount > 0) {
                        append("，自动纠偏 ${analyzed.repairedCount} 处")
                    }
                }
                uiState = current.copy(
                    promptState = current.promptState.copy(
                        pasteText = "",
                        isProcessing = false,
                        errorMessage = null,
                        statusMessage = status,
                        results = analyzed.results,
                        selectedCandidateId = selected?.candidate?.id,
                        staticFailurePrompt = analyzed.staticFailurePrompt,
                        showStaticFailure = analyzed.hasStaticFailure,
                    ),
                    hitNodes = hits,
                    supportNodes = supports,
                )
                controller.showMessage(status, StudioMessageTone.SUCCESS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                if (closed || token != promptToken) return@launch
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                uiState = uiState.copy(
                    promptState = uiState.promptState.copy(
                        isProcessing = false,
                        errorMessage = detail,
                    ),
                )
                controller.showMessage("解析外部 AI 回复失败：$detail", StudioMessageTone.ERROR)
            }
        }
    }

    fun selectPromptCandidate(candidateId: String) {
        val state = uiState
        val result = state.promptState.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val snapshot = state.readyBundle?.snapshot
        val (hits, supports) = highlightNodesFor(snapshot, result)
        uiState = state.copy(
            promptState = state.promptState.copy(selectedCandidateId = candidateId),
            hitNodes = hits,
            supportNodes = supports,
            aiPositionDragPreview = null,
        )
    }

    fun addPromptCandidateToTest(candidateId: String) {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val result = state.promptState.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val pickNode = state.pickResult?.pickedNode ?: state.activeFlowStep?.pickResult?.pickedNode
        val errors = collectCandidateActionHardErrors(result, snapshot, pickNode)
        if (errors.allErrors.isNotEmpty()) {
            if (errors.positionErrors.isNotEmpty()) {
                uiState = uiState.copy(positionFocusErrorTick = uiState.positionFocusErrorTick + 1)
            }
            controller.showMessage("无法加入测试：${errors.allErrors.first()}", StudioMessageTone.ERROR)
            return
        }
        val title = result.candidate.title.ifBlank { "外部 AI 候选" }
        val input = StartOfflineCandidateInput(
            mode = if (state.mode == WorkspaceMode.FLOW) InlineAiMode.FLOW else InlineAiMode.SINGLE,
            sourceKey = "external:${result.candidate.id}:${snapshot.id}",
            title = title,
            summary = result.candidate.summary.ifBlank { result.candidate.risk },
            app = result.candidate.app,
            snapshotId = JsonPrimitive(snapshot.id),
            controlKey = controlKeyFor(snapshot, pickNode),
            appName = resolveWorkspaceAppName(snapshot),
            nodeId = pickNode?.id?.let(::JsonPrimitive),
            selectorIndex = JsonPrimitive(1),
            thumbnailUrl = null,
        )
        controller.startOfflineCandidateTest(input)
        controller.showMessage(
            "已将「$title」加入当前测试（测试中 ${controller.activeTestingCount}）",
            StudioMessageTone.SUCCESS,
        )
    }

    fun copyPromptCandidateJson5(candidateId: String) {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val result = state.promptState.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val pickNode = state.pickResult?.pickedNode ?: state.activeFlowStep?.pickResult?.pickedNode
        val errors = collectCandidateActionHardErrors(result, snapshot, pickNode)
        if (errors.allErrors.isNotEmpty()) {
            if (errors.positionErrors.isNotEmpty()) {
                uiState = uiState.copy(positionFocusErrorTick = uiState.positionFocusErrorTick + 1)
            }
            controller.showMessage("无法复制 JSON5：${errors.allErrors.first()}", StudioMessageTone.ERROR)
            return
        }
        val json5 = stringifyRuleDraft(result.candidate.app)
        if (controller.copyToClipboard(json5)) {
            controller.showMessage(
                "已复制候选「${result.candidate.title}」的 JSON5 规则",
                StudioMessageTone.SUCCESS,
            )
        }
    }

    fun importPromptCandidateToGkd(candidateId: String) {
        if (uiState.isImportingToGkd) return
        val state = uiState
        val snapshot = state.readyBundle?.snapshot
        val result = state.promptState.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val pickNode = state.pickResult?.pickedNode ?: state.activeFlowStep?.pickResult?.pickedNode
        val errors = collectCandidateActionHardErrors(result, snapshot, pickNode)
        if (errors.allErrors.isNotEmpty()) {
            if (errors.positionErrors.isNotEmpty()) {
                uiState = uiState.copy(positionFocusErrorTick = uiState.positionFocusErrorTick + 1)
            }
            controller.showMessage("无法写入 GKD：${errors.allErrors.first()}", StudioMessageTone.ERROR)
            return
        }
        importAiCandidateApp(result.candidate.app, "外部 AI 候选「${result.candidate.title}」")
    }

    fun copyPromptStaticFailurePrompt() {
        val prompt = uiState.promptState.staticFailurePrompt?.takeIf { it.isNotBlank() } ?: run {
            controller.showMessage("当前没有静态校验失败诊断提示词")
            return
        }
        if (controller.copyToClipboard(prompt)) {
            controller.showMessage(
                "已复制静态失败诊断提示词，可粘贴回外部 AI 修正",
                StudioMessageTone.SUCCESS,
            )
        }
    }

    fun dismissPromptStaticFailure() {
        if (!uiState.promptState.showStaticFailure) return
        uiState = uiState.copy(
            promptState = uiState.promptState.copy(showStaticFailure = false),
        )
    }

    fun copyPromptFeedback(items: List<WorkspaceFeedbackItem>) {
        if (items.isEmpty()) {
            controller.showMessage("请先勾选要反馈的候选并选择测试结果")
            return
        }
        val prompt = buildExternalFeedbackPrompt(items)
        if (controller.copyToClipboard(prompt)) {
            controller.showMessage(
                "已复制测试反馈提示词（${items.size} 条），可粘贴回外部 AI",
                StudioMessageTone.SUCCESS,
            )
        }
    }

    fun newAiSession() {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: run {
            controller.showMessage("请先打开一个快照")
            return
        }
        cancelAiWork()
        val now = nowProvider()
        val appName = resolveWorkspaceAppName(snapshot)
        val isFlow = state.mode == WorkspaceMode.FLOW
        val activeStep = if (isFlow) state.activeFlowStep ?: state.steps.firstOrNull() else null
        val pick = state.pickResult
        val targetNode = if (isFlow) {
            activeStep?.pickResult?.pickedNode ?: pick?.pickedNode
        } else {
            pick?.pickedNode
        }
        val snapshotId = if (isFlow) activeStep?.snapshotId ?: snapshot.id else snapshot.id
        val controlKey = if (isFlow) {
            "flow:" + state.steps.joinToString(",") { it.snapshotId.toString() }
        } else {
            controlKeyFor(snapshot, targetNode)
        }
        val nodeId = targetNode?.id
        val desiredOffsetPoint = if (isFlow) null else state.currentDesiredOffsetPoint
        val isClickPositionMode = if (isFlow) {
            state.steps.any { it.isPositionMode }
        } else {
            state.isClickPositionEnabled
        }
        val contextSummary = if (isFlow) {
            buildString {
                append(state.flowName.trim().ifBlank { FLOW_DEFAULT_NAME })
                append(" · ${state.steps.size} 步流程")
                nodeId?.let { append(" · 步骤节点 #$it") }
            }
        } else {
            buildString {
                append(appName)
                if (targetNode != null) {
                    append(" · 节点 #${targetNode.id} ")
                    append(nodeLabelText(targetNode))
                } else {
                    append(" · 尚未选择目标节点")
                }
                if (isClickPositionMode) {
                    append(" · 点击偏移")
                }
            }
        }
        val originalPrompt = when {
            isFlow && state.steps.isEmpty() -> ""
            isFlow -> buildFlowHelpPrompt(state.flowName, state.flowDesc, state.steps)
            pick == null -> ""
            else -> buildSingleHelpPrompt(
                snapshot = snapshot,
                pickResult = pick,
                ruleSettings = state.ruleSettings,
                extraFeatureNodes = state.extraFeatureNodes,
                fewShotHits = null,
                scenario = workspaceScenarioInfo(state.scenePresetId),
            )
        }
        val store = state.aiState.store.createSession(
            mode = state.mode,
            snapshotId = snapshotId,
            controlKey = controlKey,
            contextSummary = contextSummary,
            originalPrompt = originalPrompt,
            title = "",
            appName = appName,
            nodeId = nodeId,
            desiredOffsetPoint = desiredOffsetPoint,
            isClickPositionMode = isClickPositionMode,
            now = now,
        )
        uiState = state.copy(
            aiState = state.aiState.copy(
                store = store,
                isLoading = false,
                errorMessage = null,
                statusMessage = "已新建会话；点击「生成」开始第 1 轮。",
            ),
        )
    }

    fun selectAiSession(sessionId: String) {
        val state = uiState
        val nextStore = state.aiState.store.selectSession(sessionId)
        if (nextStore.activeSessionId == state.aiState.store.activeSessionId) return
        cancelAiWork()
        var next = state.copy(
            aiState = state.aiState.copy(
                store = nextStore,
                isLoading = false,
                errorMessage = null,
                statusMessage = null,
            ),
            aiPositionDragPreview = null,
        )
        next = applyAiSessionHighlight(next, nextStore.activeSession)
        uiState = next
    }

    fun deleteAiSession(sessionId: String) {
        val state = uiState
        val currentActiveId = state.aiState.store.activeSessionId
        val nextStore = state.aiState.store.deleteSession(sessionId)
        if (nextStore == state.aiState.store) return
        val deletingActive = sessionId == currentActiveId
        if (deletingActive) cancelAiWork()
        var next = state.copy(
            aiState = state.aiState.copy(
                store = nextStore,
                isLoading = if (deletingActive) false else state.aiState.isLoading,
                errorMessage = if (deletingActive) null else state.aiState.errorMessage,
                statusMessage = if (deletingActive) null else state.aiState.statusMessage,
            ),
            aiPositionDragPreview = if (deletingActive) null else state.aiPositionDragPreview,
        )
        if (deletingActive) {
            next = applyAiSessionHighlight(next, nextStore.activeSession)
        }
        uiState = next
    }

    fun selectAiCandidate(candidateId: String) {
        val state = uiState
        val session = state.aiState.activeSession ?: return
        val result = session.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val nextStore = state.aiState.store.selectCandidate(session.id, candidateId)
        val snapshot = resolveAiSnapshot(session, state)
        var next = state.copy(
            aiState = state.aiState.copy(store = nextStore),
            aiPositionDragPreview = null,
        )
        if (snapshot != null && snapshot.id == state.activeSnapshotId) {
            val (hits, supports) = highlightNodesFor(snapshot, result)
            next = next.copy(hitNodes = hits, supportNodes = supports)
        } else {
            controller.showMessage(
                "该候选来自快照 #${session.snapshotId ?: "-"}；切回对应快照后可查看画布高亮",
                StudioMessageTone.INFO,
            )
        }
        uiState = next
    }

    private fun resolveAiExecutionConfig(explicitConfig: AiModelConfig?): AiModelConfig {
        val selection = aiProfileGateway.loadSelection()
        return normalizeAiConfig(explicitConfig ?: selection?.config ?: uiState.aiState.configSnapshot.config)
    }

    private suspend fun buildWorkspaceAiImageUrl(
        snapshotId: Long,
        snapshot: NormalizedSnapshot,
        pickedNode: NormalizedSnapshotNode?,
        offsetPoint: PositionPixelPoint? = null,
    ): String? {
        val ready = uiState.readyBundle?.takeIf { it.snapshot.id == snapshotId }
        val bundle = ready ?: runCatching { controller.loadSnapshotBundle(snapshotId) }.getOrNull()
            ?: return null
        return withContext(Dispatchers.Default) {
            runCatching {
                aiImageEncoder.encodeWithOffset(
                    snapshot = bundle.snapshot,
                    highlightNode = pickedNode,
                    offsetPoint = offsetPoint,
                    screenshotBytes = bundle.screenshotBytes,
                    mimeType = bundle.screenshotMimeType,
                )
            }.getOrNull()
        }
    }

    private fun applyAiAutoTunePatch(
        originConfig: AiModelConfig,
        patch: AiAutoTunePatch,
        secrets: List<String>,
    ) {
        val result = runCatching { aiProfileGateway.applyAutoTune(originConfig, patch) }.getOrNull()
        val outcome = result?.skippedReason ?: if (result?.updatedProfile != null) "applied" else "failed"
        val summary = patch.toJsonString()
        NativeDebugLogger.log("ai", "config:adjusted", "patch=$summary outcome=$outcome", secrets)
        NativeDebugLogger.logAi("config:adjusted patch=$summary outcome=$outcome", secrets)
    }

    private fun aiOutcomeStatusSuffix(runResult: WorkspaceAiRunResult): String = buildString {
        if (runResult.autoRepair.triggered) {
            append(
                if (runResult.autoRepair.succeeded) {
                    "，已自动返修并重排"
                } else {
                    "，已自动返修（尚未完全通过稳定性体检）"
                },
            )
        }
        if (runResult.adjustmentApplied) {
            append("，已按服务端反馈自动调整模型参数")
        }
    }

    fun generateAiCandidates() {
        refreshAiConfig()
        val config = aiProfileGateway.loadSelection()?.config ?: uiState.aiState.configSnapshot.config
        generateAiCandidates(config)
    }

    fun generateAiCandidates(config: AiModelConfig) {
        if (uiState.aiState.isLoading) return
        val originConfig = resolveAiExecutionConfig(config)
        if (!isWorkspaceAiConfigured(originConfig)) {
            val message = "尚未配置内置 AI 模型。请前往「设置 → 内置 AI 模型配置」填写 Base URL、API Key 与模型；也可以使用 Prompt Tab 的外部 AI 免配置模式。"
            refreshAiConfig()
            uiState = uiState.copy(
                aiState = uiState.aiState.copy(errorMessage = message, statusMessage = null),
            )
            controller.showMessage("尚未配置内置 AI 模型，请先前往设置配置", StudioMessageTone.ERROR)
            return
        }
        var state = uiState
        if (state.aiState.activeSession == null) {
            newAiSession()
            state = uiState
        }
        val session = state.aiState.activeSession ?: return
        if (session.generation > 0) {
            val message = "当前会话已有第 ${session.generation} 轮候选，请对候选提交测试反馈生成下一轮，或新建会话重新生成。"
            uiState = state.copy(aiState = state.aiState.copy(errorMessage = message))
            controller.showMessage(message, StudioMessageTone.INFO)
            return
        }
        if (session.originalPrompt.isBlank()) {
            val message = if (session.mode == WorkspaceMode.FLOW) {
                "请先在流程中添加步骤并选点，再开始生成。"
            } else {
                "请先在画布上选择目标节点，再开始生成。"
            }
            uiState = state.copy(aiState = state.aiState.copy(errorMessage = message))
            controller.showMessage(message, StudioMessageTone.ERROR)
            return
        }
        val snapshot = resolveAiSnapshot(session, state)
        if (snapshot == null) {
            val message = "无法读取该会话对应的快照，请切回创建会话时的快照后重试。"
            uiState = state.copy(aiState = state.aiState.copy(errorMessage = message))
            controller.showMessage(message, StudioMessageTone.ERROR)
            return
        }
        val pickedNode = session.nodeId?.let { snapshot.nodeById[it] }
            ?: state.pickResult?.pickedNode?.takeIf { snapshot.id == state.activeSnapshotId }
        val isFlow = session.mode == WorkspaceMode.FLOW
        val includeSwipe = if (isFlow) {
            state.steps.any { it.ruleSettings.action == ACTION_MODE_SWIPE }
        } else {
            state.actionMode == ACTION_MODE_SWIPE ||
                state.ruleSettings.action == ACTION_MODE_SWIPE ||
                session.originalPrompt.contains("滑动规则")
        }
        val includePosition = if (isFlow) {
            state.steps.any { it.isPositionMode }
        } else {
            session.isClickPositionMode ||
                state.isClickPositionEnabled ||
                promptLooksLikePosition(session.originalPrompt)
        }
        val desiredOffsetPoint = if (isFlow) {
            null
        } else {
            session.desiredOffsetPoint ?: state.currentDesiredOffsetPoint
        }
        val allowActionDelay = (if (isFlow) {
            state.activeFlowStep?.ruleSettings?.actionDelay
        } else {
            state.ruleSettings.actionDelay
        } ?: 0) >= 1000
        cancelAiWork()
        val token = ++aiToken
        val sessionId = session.id
        val sessionSnapshotId = session.snapshotId ?: snapshot.id
        val systemPrompt = buildWorkspaceAiSystemPrompt(
            includeSwipe = includeSwipe,
            flowMode = isFlow,
            includePosition = includePosition,
        )
        uiState = state.copy(
            aiState = state.aiState.copy(
                isLoading = true,
                errorMessage = null,
                statusMessage = null,
                configSnapshot = aiProfileGateway.loadSnapshot(),
            ),
        )
        aiJob = scope.launch {
            val secrets = listOf(originConfig.apiKey)
            try {
                val imageUrl = if (originConfig.supportsMultimodal) {
                    buildWorkspaceAiImageUrl(
                        snapshotId = sessionSnapshotId,
                        snapshot = snapshot,
                        pickedNode = pickedNode,
                        offsetPoint = if (includePosition) desiredOffsetPoint else null,
                    )
                } else {
                    null
                }
                val hasImage = !imageUrl.isNullOrBlank()
                NativeDebugLogger.log(
                    "ai",
                    "generate:start",
                    "mode=${session.mode.name.lowercase()} model=${originConfig.model} " +
                        "multimodal=$hasImage session=$sessionId",
                    secrets,
                )
                NativeDebugLogger.logAi(
                    "generate:start mode=${session.mode.name.lowercase()} model=${originConfig.model} " +
                        "multimodal=$hasImage promptChars=${session.originalPrompt.length}",
                    secrets,
                )
                val initialUserPrompt = buildWorkspaceAiGenerateUserText(
                    mode = session.mode,
                    prompt = session.originalPrompt,
                    hasImage = hasImage,
                )
                val runResult = executeWorkspaceAiWithAutoRepair(
                    snapshot = snapshot,
                    pickedNode = pickedNode,
                    mode = session.mode,
                    systemPrompt = systemPrompt,
                    originalPrompt = session.originalPrompt,
                    initialUserPrompt = initialUserPrompt,
                    initialConfig = originConfig,
                    bridge = aiRequestBridge,
                    allowActionDelay = allowActionDelay,
                    desiredOffsetPoint = desiredOffsetPoint,
                    isClickPositionMode = includePosition,
                    imageUrl = imageUrl,
                    maxRepairRounds = maxAiAutoRepairRounds,
                    onAutoTunePatch = { patch ->
                        applyAiAutoTunePatch(originConfig, patch, secrets)
                    },
                    onLog = { line -> NativeDebugLogger.logAi(line, secrets) },
                )
                if (closed || token != aiToken) return@launch
                if (runResult.adjustmentApplied) {
                    refreshAiConfig()
                }
                val analyzed = runResult.analyzed
                val current = uiState
                val store = current.aiState.store.setResults(
                    sessionId = sessionId,
                    results = analyzed.results,
                    rawResponse = runResult.rawResponse,
                    staticFailurePrompt = analyzed.staticFailurePrompt,
                    now = nowProvider(),
                )
                val generation = store.sessions.firstOrNull { it.id == sessionId }?.generation ?: 1
                val passed = analyzed.results.count {
                    it.verification?.status == AiVerificationStatus.PASS
                }
                val status = buildString {
                    append("第 $generation 轮：已生成 ${analyzed.results.size} 个候选，通过 $passed 个")
                    if (analyzed.repairedCount > 0) {
                        append("，自动纠偏 ${analyzed.repairedCount} 处")
                    }
                    append(aiOutcomeStatusSuffix(runResult))
                }
                NativeDebugLogger.log(
                    "ai",
                    "generate:ok",
                    "candidates=${analyzed.results.size} passed=$passed repaired=${analyzed.repairedCount} " +
                        "autoRepair=${runResult.autoRepair.triggered} rawChars=${runResult.rawResponse.length}",
                    secrets,
                )
                NativeDebugLogger.logAi("generate:ok candidates=${analyzed.results.size} passed=$passed", secrets)
                var next = current.copy(
                    aiState = current.aiState.copy(
                        store = store,
                        isLoading = false,
                        errorMessage = null,
                        statusMessage = status,
                    ),
                )
                if (snapshot.id == next.activeSnapshotId) {
                    val (hits, supports) = highlightNodesFor(snapshot, analyzed.results.firstOrNull())
                    next = next.copy(hitNodes = hits, supportNodes = supports)
                }
                uiState = next
                controller.showMessage(status, StudioMessageTone.SUCCESS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                if (closed || token != aiToken) return@launch
                refreshAiConfig()
                val detail = redactSecrets(
                    redactWorkspaceAiSecret(
                        e.message?.takeIf { it.isNotBlank() } ?: "未知错误",
                        originConfig.apiKey,
                    ),
                    secrets,
                )
                NativeDebugLogger.log("error", "ai:generate:fail", detail, secrets)
                NativeDebugLogger.logAi("generate:error $detail", secrets)
                uiState = uiState.copy(
                    aiState = uiState.aiState.copy(
                        isLoading = false,
                        errorMessage = detail,
                    ),
                )
                controller.showMessage("AI 生成失败：$detail", StudioMessageTone.ERROR)
            }
        }
    }

    fun sendAiFeedback(items: List<WorkspaceFeedbackItem>) {
        refreshAiConfig()
        val config = aiProfileGateway.loadSelection()?.config ?: uiState.aiState.configSnapshot.config
        sendAiFeedback(config, items)
    }

    fun sendAiFeedback(
        config: AiModelConfig,
        items: List<WorkspaceFeedbackItem>,
    ) {
        if (uiState.aiState.isLoading) return
        if (items.isEmpty()) {
            controller.showMessage("请先勾选候选并选择测试反馈结果")
            return
        }
        val originConfig = resolveAiExecutionConfig(config)
        if (!isWorkspaceAiConfigured(originConfig)) {
            val message = "尚未配置内置 AI 模型。请前往「设置 → 内置 AI 模型配置」填写 Base URL、API Key 与模型；也可以使用 Prompt Tab 的外部 AI 免配置模式。"
            refreshAiConfig()
            uiState = uiState.copy(aiState = uiState.aiState.copy(errorMessage = message))
            controller.showMessage("尚未配置内置 AI 模型，请先前往设置配置", StudioMessageTone.ERROR)
            return
        }
        var state = uiState
        val session = state.aiState.activeSession ?: run {
            controller.showMessage("请先新建会话并生成第 1 轮候选")
            return
        }
        if (session.generation <= 0 || session.results.isEmpty()) {
            val message = "当前会话还没有可反馈的候选，请先生成第 1 轮。"
            uiState = state.copy(aiState = state.aiState.copy(errorMessage = message))
            controller.showMessage(message, StudioMessageTone.ERROR)
            return
        }
        if (session.originalPrompt.isBlank() || session.lastRawResponse.isNullOrBlank()) {
            val message = "当前会话缺少上一轮上下文，请新建会话重新生成。"
            uiState = state.copy(aiState = state.aiState.copy(errorMessage = message))
            controller.showMessage(message, StudioMessageTone.ERROR)
            return
        }
        val snapshot = resolveAiSnapshot(session, state)
        if (snapshot == null) {
            val message = "无法读取该会话对应的快照，请切回创建会话时的快照后重试。"
            uiState = state.copy(aiState = state.aiState.copy(errorMessage = message))
            controller.showMessage(message, StudioMessageTone.ERROR)
            return
        }
        val pickedNode = session.nodeId?.let { snapshot.nodeById[it] }
            ?: state.pickResult?.pickedNode?.takeIf { snapshot.id == state.activeSnapshotId }
        val feedbackPrompt = buildExternalFeedbackPrompt(
            feedbackItems = items,
            feedbackHistory = session.feedbackHistory.map { it.summary },
        )
        val history = listOf(
            WorkspaceAiMessage("user", session.originalPrompt),
            WorkspaceAiMessage("assistant", session.lastRawResponse.orEmpty()),
        )
        val isFlow = session.mode == WorkspaceMode.FLOW
        val includeSwipe = if (isFlow) {
            state.steps.any { it.ruleSettings.action == ACTION_MODE_SWIPE }
        } else {
            state.actionMode == ACTION_MODE_SWIPE ||
                state.ruleSettings.action == ACTION_MODE_SWIPE ||
                items.any { it.option.value.startsWith("swipe-") }
        }
        val includePosition = if (isFlow) {
            state.steps.any { it.isPositionMode } ||
                items.any { it.option.value.startsWith("position-") || candidateHasPositionRule(it.candidate) }
        } else {
            session.isClickPositionMode ||
                state.isClickPositionEnabled ||
                items.any { it.option.value.startsWith("position-") || candidateHasPositionRule(it.candidate) }
        }
        val desiredOffsetPoint = if (isFlow) {
            null
        } else {
            session.desiredOffsetPoint ?: state.currentDesiredOffsetPoint
        }
        val allowActionDelay = (if (isFlow) {
            state.activeFlowStep?.ruleSettings?.actionDelay
        } else {
            state.ruleSettings.actionDelay
        } ?: 0) >= 1000
        cancelAiWork()
        val token = ++aiToken
        val sessionId = session.id
        val previousGeneration = session.generation
        val mode = session.mode
        val sessionSnapshotId = session.snapshotId ?: snapshot.id
        val systemPrompt = buildWorkspaceAiSystemPrompt(
            includeSwipe = includeSwipe,
            flowMode = isFlow,
            includePosition = includePosition,
        )
        uiState = state.copy(
            aiState = state.aiState.copy(
                isLoading = true,
                errorMessage = null,
                statusMessage = null,
                configSnapshot = aiProfileGateway.loadSnapshot(),
            ),
        )
        aiJob = scope.launch {
            val secrets = listOf(originConfig.apiKey)
            try {
                val imageUrl = if (originConfig.supportsMultimodal) {
                    buildWorkspaceAiImageUrl(
                        snapshotId = sessionSnapshotId,
                        snapshot = snapshot,
                        pickedNode = pickedNode,
                        offsetPoint = if (includePosition) desiredOffsetPoint else null,
                    )
                } else {
                    null
                }
                val hasImage = !imageUrl.isNullOrBlank()
                val initialUserPrompt = buildWorkspaceAiFeedbackUserText(
                    mode = mode,
                    feedbackPrompt = feedbackPrompt,
                    hasImage = hasImage,
                )
                NativeDebugLogger.log(
                    "ai",
                    "feedback:start",
                    "mode=${mode.name.lowercase()} model=${originConfig.model} " +
                        "multimodal=$hasImage items=${items.size} session=$sessionId",
                    secrets,
                )
                NativeDebugLogger.logAi(
                    "feedback:start mode=${mode.name.lowercase()} model=${originConfig.model} " +
                        "multimodal=$hasImage items=${items.size}",
                    secrets,
                )
                val runResult = executeWorkspaceAiWithAutoRepair(
                    snapshot = snapshot,
                    pickedNode = pickedNode,
                    mode = mode,
                    systemPrompt = systemPrompt,
                    originalPrompt = session.originalPrompt,
                    initialUserPrompt = initialUserPrompt,
                    initialConfig = originConfig,
                    bridge = aiRequestBridge,
                    history = history,
                    allowActionDelay = allowActionDelay,
                    desiredOffsetPoint = desiredOffsetPoint,
                    isClickPositionMode = includePosition,
                    imageUrl = imageUrl,
                    maxRepairRounds = maxAiAutoRepairRounds,
                    onAutoTunePatch = { patch ->
                        applyAiAutoTunePatch(originConfig, patch, secrets)
                    },
                    onLog = { line -> NativeDebugLogger.logAi(line, secrets) },
                )
                if (closed || token != aiToken) return@launch
                if (runResult.adjustmentApplied) {
                    refreshAiConfig()
                }
                val analyzed = runResult.analyzed
                val current = uiState
                var store = current.aiState.store.setResults(
                    sessionId = sessionId,
                    results = analyzed.results,
                    rawResponse = runResult.rawResponse,
                    staticFailurePrompt = analyzed.staticFailurePrompt,
                    now = nowProvider(),
                )
                val nextGeneration = store.sessions.firstOrNull { it.id == sessionId }?.generation
                    ?: (previousGeneration + 1)
                val feedbackSummary = buildString {
                    append("第 $previousGeneration 轮反馈（${items.size} 条）：")
                    append(items.joinToString("、") { "${it.candidate.title}=${it.option.label}" })
                }
                store = store.appendFeedback(
                    sessionId,
                    WorkspaceAiFeedbackRound(
                        generation = nextGeneration,
                        summary = feedbackSummary,
                        createdAt = nowProvider(),
                    ),
                )
                val passed = analyzed.results.count {
                    it.verification?.status == AiVerificationStatus.PASS
                }
                val status = buildString {
                    append("第 $nextGeneration 轮：已根据 ${items.size} 条反馈重新生成 ${analyzed.results.size} 个候选，通过 $passed 个")
                    if (analyzed.repairedCount > 0) {
                        append("，自动纠偏 ${analyzed.repairedCount} 处")
                    }
                    append(aiOutcomeStatusSuffix(runResult))
                }
                NativeDebugLogger.log(
                    "ai",
                    "feedback:ok",
                    "candidates=${analyzed.results.size} passed=$passed " +
                        "autoRepair=${runResult.autoRepair.triggered} rawChars=${runResult.rawResponse.length}",
                    secrets,
                )
                NativeDebugLogger.logAi("feedback:ok candidates=${analyzed.results.size} passed=$passed", secrets)
                var next = current.copy(
                    aiState = current.aiState.copy(
                        store = store,
                        isLoading = false,
                        errorMessage = null,
                        statusMessage = status,
                    ),
                )
                if (snapshot.id == next.activeSnapshotId) {
                    val (hits, supports) = highlightNodesFor(snapshot, analyzed.results.firstOrNull())
                    next = next.copy(hitNodes = hits, supportNodes = supports)
                }
                uiState = next
                controller.showMessage(status, StudioMessageTone.SUCCESS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                if (closed || token != aiToken) return@launch
                refreshAiConfig()
                val detail = redactSecrets(
                    redactWorkspaceAiSecret(
                        e.message?.takeIf { it.isNotBlank() } ?: "未知错误",
                        originConfig.apiKey,
                    ),
                    secrets,
                )
                NativeDebugLogger.log("error", "ai:feedback:fail", detail, secrets)
                NativeDebugLogger.logAi("feedback:error $detail", secrets)
                uiState = uiState.copy(
                    aiState = uiState.aiState.copy(
                        isLoading = false,
                        errorMessage = detail,
                    ),
                )
                controller.showMessage("AI 修正失败：$detail", StudioMessageTone.ERROR)
            }
        }
    }

    fun addAiCandidateToTest(candidateId: String) {
        val state = uiState
        val session = state.aiState.activeSession ?: return
        val result = session.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val snapshot = resolveAiSnapshot(session, state)
        val pickNode = session.nodeId?.let { snapshot?.nodeById?.get(it) }
            ?: state.pickResult?.pickedNode?.takeIf { snapshot?.id == state.activeSnapshotId }
        val errors = collectCandidateActionHardErrors(result, snapshot, pickNode)
        if (errors.allErrors.isNotEmpty()) {
            if (errors.positionErrors.isNotEmpty()) {
                uiState = uiState.copy(positionFocusErrorTick = uiState.positionFocusErrorTick + 1)
            }
            controller.showMessage("无法加入测试：${errors.allErrors.first()}", StudioMessageTone.ERROR)
            return
        }
        val title = result.candidate.title.ifBlank { "AI 候选" }
        val input = StartOfflineCandidateInput(
            mode = if (session.mode == WorkspaceMode.FLOW) InlineAiMode.FLOW else InlineAiMode.SINGLE,
            sourceKey = "${session.id}:${result.candidate.id}:${session.generation}",
            title = title,
            summary = result.candidate.summary.ifBlank { result.candidate.risk },
            app = result.candidate.app,
            snapshotId = (session.snapshotId ?: snapshot?.id)?.let(::JsonPrimitive),
            controlKey = session.controlKey,
            appName = session.appName ?: snapshot?.let(::resolveWorkspaceAppName),
            nodeId = (session.nodeId ?: pickNode?.id)?.let(::JsonPrimitive),
            selectorIndex = JsonPrimitive(1),
            thumbnailUrl = null,
        )
        controller.startOfflineCandidateTest(input)
        controller.showMessage(
            "已将「$title」加入当前测试（测试中 ${controller.activeTestingCount}）",
            StudioMessageTone.SUCCESS,
        )
    }

    fun copyAiCandidateJson5(candidateId: String) {
        val state = uiState
        val session = state.aiState.activeSession ?: return
        val result = session.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val snapshot = resolveAiSnapshot(session, state)
        val pickNode = session.nodeId?.let { snapshot?.nodeById?.get(it) } ?: state.pickResult?.pickedNode
        val errors = collectCandidateActionHardErrors(result, snapshot, pickNode)
        if (errors.allErrors.isNotEmpty()) {
            if (errors.positionErrors.isNotEmpty()) {
                uiState = uiState.copy(positionFocusErrorTick = uiState.positionFocusErrorTick + 1)
            }
            controller.showMessage("无法复制 JSON5：${errors.allErrors.first()}", StudioMessageTone.ERROR)
            return
        }
        val json5 = stringifyRuleDraft(result.candidate.app)
        if (controller.copyToClipboard(json5)) {
            controller.showMessage(
                "已复制 AI 候选「${result.candidate.title}」的 JSON5 规则",
                StudioMessageTone.SUCCESS,
            )
        }
    }

    fun importAiCandidateToGkd(candidateId: String) {
        if (uiState.isImportingToGkd) return
        val state = uiState
        val session = state.aiState.activeSession ?: return
        val result = session.results.firstOrNull { it.candidate.id == candidateId } ?: return
        val snapshot = resolveAiSnapshot(session, state)
        val pickNode = session.nodeId?.let { snapshot?.nodeById?.get(it) } ?: state.pickResult?.pickedNode
        val errors = collectCandidateActionHardErrors(result, snapshot, pickNode)
        if (errors.allErrors.isNotEmpty()) {
            if (errors.positionErrors.isNotEmpty()) {
                uiState = uiState.copy(positionFocusErrorTick = uiState.positionFocusErrorTick + 1)
            }
            controller.showMessage("无法写入 GKD：${errors.allErrors.first()}", StudioMessageTone.ERROR)
            return
        }
        importAiCandidateApp(result.candidate.app, "AI 候选「${result.candidate.title}」")
    }

    private fun importAiCandidateApp(
        appDraft: AppRuleDraft,
        label: String,
    ) {
        if (uiState.isImportingToGkd) return
        uiState = uiState.copy(isImportingToGkd = true)
        scope.launch {
            try {
                val result = controller.importAppRuleDraftToGkd(appDraft)
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                val renamed = result.renamedGroups
                val renameNote = if (renamed.isNotEmpty()) {
                    "，规则组重名已自动重命名为「${renamed.joinToString("、") { it.to }}」"
                } else {
                    ""
                }
                controller.showMessage(
                    "已写入 GKD 本地规则（$label：新增 ${result.result.addedGroups} 组 / ${result.result.addedRules} 条）$renameNote",
                    StudioMessageTone.SUCCESS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                controller.showMessage(
                    "写入 GKD 失败：${e.error.message}。修正指引：${e.error.hint}",
                    StudioMessageTone.ERROR,
                )
            } catch (e: Throwable) {
                if (closed) return@launch
                uiState = uiState.copy(isImportingToGkd = false)
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                controller.showMessage(
                    "写入 GKD 失败：$detail。请先在 GKD 中核对规则是否已写入，确认未写入后再重试",
                    StudioMessageTone.ERROR,
                )
            }
        }
    }

    private fun ensureActionExportAllowed(
        state: WorkspaceUiState,
        snapshot: NormalizedSnapshot,
        appDraft: AppRuleDraft,
        candidate: SelectorCandidate,
    ): Boolean {
        val isSwipeMode = state.actionMode == ACTION_MODE_SWIPE ||
            state.ruleSettings.action == ACTION_MODE_SWIPE
        if (isSwipeMode) {
            val gate = evaluateSwipeExportGate(
                draft = state.swipeDraft ?: state.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain),
                snapshot = snapshot,
                triggerNode = state.pickResult?.pickedNode,
                appDraft = appDraft,
                ruleContext = buildSwipeRuleContext(state.ruleSettings, candidate),
                isSwipeMode = true,
            )
            if (!gate.canExport) {
                uiState = uiState.copy(
                    swipeFocusErrorTick = uiState.swipeFocusErrorTick + 1,
                    swipeFieldErrors = gate.fieldErrors.takeIf { it.isNotEmpty() }
                        ?: uiState.swipeFieldErrors,
                    swipeHardErrors = gate.hardErrors.takeIf { it.isNotEmpty() }
                        ?: uiState.swipeHardErrors,
                )
                controller.showMessage(
                    "无法继续：${gate.reason ?: "滑动轨迹不合法"}",
                    StudioMessageTone.ERROR,
                )
                return false
            }
        }
        if (state.isClickPositionEnabled) {
            val posGate = evaluateClickPositionExportGate(
                draft = state.ruleSettings.positionDraft,
                snapshot = snapshot,
                anchorNode = state.pickResult?.pickedNode,
                appDraft = appDraft,
                ruleContext = buildPositionRuleContext(state.ruleSettings, candidate),
                isPositionEnabled = true,
            )
            if (!posGate.canExport) {
                uiState = uiState.copy(
                    positionFocusErrorTick = uiState.positionFocusErrorTick + 1,
                    positionFieldErrors = posGate.fieldErrors.takeIf { it.isNotEmpty() }
                        ?: uiState.positionFieldErrors,
                    positionHardErrors = posGate.hardErrors.takeIf { it.isNotEmpty() }
                        ?: uiState.positionHardErrors,
                )
                controller.showMessage(
                    "无法继续：${posGate.reason ?: "点击偏移配置不合法"}",
                    StudioMessageTone.ERROR,
                )
                return false
            }
        }
        return true
    }

    private fun ensureFlowExportAllowed(
        state: WorkspaceUiState,
        draft: AppRuleDraft,
    ): Boolean {
        val gate = validateFlowExport(state.flowName, state.steps, draft)
        if (gate.canExport) return true
        if (gate.blockedStepId != null && gate.blockedStepId != state.activeStepId) {
            selectFlowStep(gate.blockedStepId)
        }
        val current = uiState
        val shouldFocusStep = gate.blockedStepId != null
        uiState = if (gate.blockedStepKind == FlowStepActionKind.POSITION) {
            current.copy(
                positionFocusErrorTick = current.positionFocusErrorTick + if (shouldFocusStep) 1 else 0,
                positionFieldErrors = if (shouldFocusStep && gate.fieldErrors.isNotEmpty()) {
                    gate.fieldErrors
                } else {
                    current.positionFieldErrors
                },
            )
        } else {
            current.copy(
                swipeFocusErrorTick = current.swipeFocusErrorTick + if (shouldFocusStep) 1 else 0,
                swipeFieldErrors = if (shouldFocusStep && gate.fieldErrors.isNotEmpty()) {
                    gate.fieldErrors
                } else {
                    current.swipeFieldErrors
                },
            )
        }
        controller.showMessage(
            gate.message ?: "无法继续：流程中存在不合法的配置",
            StudioMessageTone.ERROR,
        )
        return false
    }

    private fun resolveWorkspaceAppName(snapshot: NormalizedSnapshot): String =
        snapshot.appInfo?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: snapshot.appId.trim().ifBlank { "未知应用" }

    private fun controlKeyFor(
        snapshot: NormalizedSnapshot,
        node: NormalizedSnapshotNode?,
    ): String? {
        if (node == null) return null
        return "${snapshot.id}|${node.id}|${node.attr.id.orEmpty()}|${node.attr.vid.orEmpty()}|" +
            "${node.attr.left},${node.attr.top},${node.attr.right},${node.attr.bottom}"
    }

    private fun highlightNodesFor(
        snapshot: NormalizedSnapshot?,
        result: WorkspaceAiCandidateResult?,
    ): Pair<List<NormalizedSnapshotNode>, List<NormalizedSnapshotNode>> {
        if (snapshot == null || result == null) {
            return emptyList<NormalizedSnapshotNode>() to emptyList()
        }
        val hits = result.hitNodeIds.distinct().mapNotNull { snapshot.nodeById[it] }
        val hitIds = hits.mapTo(HashSet()) { it.id }
        val supports = result.supportNodeIds
            .distinct()
            .filter { it !in hitIds }
            .mapNotNull { snapshot.nodeById[it] }
        return hits to supports
    }

    private fun resolveAiSnapshot(
        session: WorkspaceAiSession,
        state: WorkspaceUiState,
    ): NormalizedSnapshot? {
        val ready = state.readyBundle?.snapshot
        if (session.snapshotId == null || ready?.id == session.snapshotId) return ready
        return state.steps.firstOrNull { it.snapshotId == session.snapshotId }?.snapshot
    }

    private fun applyAiSessionHighlight(
        state: WorkspaceUiState,
        session: WorkspaceAiSession?,
    ): WorkspaceUiState {
        val selected = session?.selectedResult
        if (selected == null) {
            return state.copy(hitNodes = emptyList(), supportNodes = emptyList())
        }
        val snapshot = resolveAiSnapshot(session, state)
        if (snapshot == null || snapshot.id != state.activeSnapshotId) {
            return state.copy(hitNodes = emptyList(), supportNodes = emptyList())
        }
        val (hits, supports) = highlightNodesFor(snapshot, selected)
        return state.copy(hitNodes = hits, supportNodes = supports)
    }

    private fun cancelPromptWork() {
        promptJob?.cancel()
        promptJob = null
        promptToken += 1
    }

    private fun cancelAiWork() {
        aiJob?.cancel()
        aiJob = null
        aiToken += 1
    }

    private fun WorkspaceUiState.clearedPromptResults(): WorkspaceUiState =
        copy(
            promptState = promptState.copy(
                isProcessing = false,
                errorMessage = null,
                statusMessage = null,
                results = emptyList(),
                selectedCandidateId = null,
                staticFailurePrompt = null,
                showStaticFailure = false,
            ),
        )

    private fun WorkspaceUiState.stoppedAiLoading(): WorkspaceUiState =
        copy(
            aiState = aiState.copy(
                isLoading = false,
                errorMessage = null,
                statusMessage = null,
            ),
        )

    private fun WorkspaceUiState.stoppedPromptAndAiWork(): WorkspaceUiState =
        clearedPromptResults().stoppedAiLoading()

    private fun withActionDraftStatus(
        state: WorkspaceUiState,
        candidate: SelectorCandidate? = state.selectedCandidate,
    ): WorkspaceUiState = withPositionStatus(withSwipeStatus(state, candidate), candidate)

    private fun withPositionStatus(
        state: WorkspaceUiState,
        candidate: SelectorCandidate? = state.selectedCandidate,
    ): WorkspaceUiState {
        if (!state.isClickPositionEnabled) {
            if (
                state.positionFieldErrors.isEmpty() &&
                state.positionHardErrors.isEmpty() &&
                state.positionSoftWarnings.isEmpty() &&
                state.positionEvaluation == null
            ) {
                return state
            }
            return state.copy(
                positionFieldErrors = emptyMap(),
                positionHardErrors = emptyList(),
                positionSoftWarnings = emptyList(),
                positionEvaluation = null,
            )
        }
        val validation = validateClickPositionDraft(
            draft = state.ruleSettings.positionDraft,
            snapshot = state.readyBundle?.snapshot,
            anchorNode = state.pickResult?.pickedNode,
            ruleContext = buildPositionRuleContext(state.ruleSettings, candidate),
        )
        return state.copy(
            positionFieldErrors = validation.fieldErrors,
            positionHardErrors = validation.hardErrors,
            positionSoftWarnings = validation.softWarnings,
            positionEvaluation = validation.evaluation,
        )
    }

    private fun withSwipeStatus(
        state: WorkspaceUiState,
        candidate: SelectorCandidate? = state.selectedCandidate,
    ): WorkspaceUiState {
        val isSwipe = state.actionMode == ACTION_MODE_SWIPE ||
            state.ruleSettings.action == ACTION_MODE_SWIPE
        if (!isSwipe) {
            if (
                state.swipeFieldErrors.isEmpty() &&
                state.swipeHardErrors.isEmpty() &&
                state.swipeSoftWarnings.isEmpty()
            ) {
                return state
            }
            return state.copy(
                swipeFieldErrors = emptyMap(),
                swipeHardErrors = emptyList(),
                swipeSoftWarnings = emptyList(),
            )
        }
        val draft = state.swipeDraft
            ?: state.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain)
            ?: defaultSwipeDraft()
        val syncedSettings = if (state.actionMode == ACTION_MODE_SWIPE) {
            state.ruleSettings.copy(swipeDraft = toRuleSwipeDraft(draft))
        } else {
            state.ruleSettings
        }
        val validation = validateSwipeDraft(
            draft = draft,
            snapshot = state.readyBundle?.snapshot,
            triggerNode = state.pickResult?.pickedNode,
            ruleContext = buildSwipeRuleContext(syncedSettings, candidate),
        )
        return state.copy(
            ruleSettings = syncedSettings,
            swipeDraft = draft,
            swipeFieldErrors = validation.fieldErrors,
            swipeHardErrors = validation.hardErrors,
            swipeSoftWarnings = validation.softWarnings,
        )
    }

    private fun syncActiveFlowStep(state: WorkspaceUiState): WorkspaceUiState {
        if (state.mode != WorkspaceMode.FLOW) return state
        val activeId = state.activeStepId ?: return state
        val snapshot = state.readyBundle?.snapshot
        val updatedSteps = state.steps.map { step ->
            if (step.id != activeId) return@map step
            step.copy(
                snapshotId = snapshot?.id ?: step.snapshotId,
                snapshot = snapshot ?: step.snapshot,
                ruleSettings = state.ruleSettings,
                scenarioId = state.scenePresetId,
                pickResult = state.pickResult,
                candidates = state.candidates,
                selectedCandidateId = state.selectedCandidateId,
                extraFeatureNodeIds = normalizeExtraFeatureNodeIds(
                    state.extraFeatureNodeIds,
                    state.pickResult?.pickedNode?.id,
                ),
                swipeDraft = state.swipeDraft
                    ?: state.ruleSettings.swipeDraft?.let(::ruleSwipeDraftToDomain),
            )
        }
        return refreshFlowDraft(state.copy(steps = updatedSteps))
    }

    private fun refreshFlowDraft(state: WorkspaceUiState): WorkspaceUiState {
        if (state.steps.isEmpty()) {
            if (state.flowDraft == null && state.flowPreview.isEmpty()) return state
            return state.copy(flowDraft = null, flowPreview = "")
        }
        val preview = buildFlowDraftPreview(state.flowName, state.flowDesc, state.steps)
        return state.copy(
            flowDraft = preview.draft,
            flowPreview = preview.preview,
        )
    }

    private fun currentSelectedCandidate(): SelectorCandidate? {
        val state = uiState
        return state.candidates.firstOrNull { it.id == state.selectedCandidateId }
            ?: state.candidates.firstOrNull()
    }

    private fun saveSnapshotSelection(
        snapshotId: Long,
        pickResult: NodePickResult,
        selectedMatchesKey: String?,
        scenarioId: String,
        positionDraft: ClickPositionDraftConfig? = uiState.ruleSettings.positionDraft,
    ) {
        snapshotMemory.put(
            snapshotId,
            SnapshotSelectionMemory(
                point = pickResult.point,
                nodeId = pickResult.pickedNode.id,
                selectedCandidateMatchesKey = selectedMatchesKey,
                scenarioId = scenarioId,
                positionDraft = positionDraft,
            ),
        )
        controller.saveWorkspaceSnapshotMemory(snapshotMemory)
    }

    private fun saveSnapshotScenario(
        snapshotId: Long,
        scenarioId: String,
    ) {
        val remembered = snapshotMemory.get(snapshotId) ?: SnapshotSelectionMemory()
        snapshotMemory.put(
            snapshotId,
            remembered.copy(
                selectedCandidateMatchesKey = null,
                scenarioId = scenarioId,
            ),
        )
        controller.saveWorkspaceSnapshotMemory(snapshotMemory)
    }

    fun copyNodeSummary() {
        val state = uiState
        val snapshot = state.readyBundle?.snapshot ?: return
        val node = state.pickResult?.pickedNode ?: return
        val summary = buildString {
            append("快照 #").append(snapshot.id).append("（").append(snapshot.sourceName).append("）\n")
            append("应用：").append(snapshot.appInfo?.name ?: snapshot.appId).append("\n")
            append("页面：").append(snapshot.activityId ?: "未知").append("\n")
            append("节点：#").append(node.id).append(" ").append(node.attr.name).append("\n")
            append("text：").append(node.attr.text ?: "").append("\n")
            append("desc：").append(node.attr.desc ?: "").append("\n")
            append("vid：").append(node.attr.vid ?: "").append("\n")
            append("id：").append(node.attr.id ?: "").append("\n")
            append("name：").append(node.attr.name).append("\n")
            append("bounds：")
                .append(node.attr.left).append(",").append(node.attr.top)
                .append(" -> ")
                .append(node.attr.right).append(",").append(node.attr.bottom)
                .append("（").append(node.attr.width).append("×").append(node.attr.height).append("）\n")
            append("clickable：").append(node.attr.clickable)
        }
        controller.copyToClipboard(summary)
    }

    fun exitWorkspace() {
        controller.exitWorkspace()
    }

    fun close() {
        if (closed) return
        closed = true
        loadJob?.cancel()
        loadJob = null
        candidateJob?.cancel()
        candidateJob = null
        flowJob?.cancel()
        flowJob = null
        promptJob?.cancel()
        promptJob = null
        aiJob?.cancel()
        aiJob = null
        flowToken += 1
        promptToken += 1
        aiToken += 1
        scope.cancel()
    }
}

private fun nodeLabelText(node: NormalizedSnapshotNode): String =
    com.gkdrulebuilder.android.domain.core.nodeLabel(node).ifBlank { "节点 #${node.id}" }
