package com.gkdrulebuilder.android.nativeui

enum class MainTab(val label: String) {
    HOME("快照"),
    LIBRARY("规则库"),
    TESTS("测试"),
    SETTINGS("设置"),
}

enum class WorkspaceMode(val wireValue: String) {
    SINGLE("single"),
    FLOW("flow"),
}

sealed interface StudioRoute {
    data class MainShell(val tab: MainTab = MainTab.HOME) : StudioRoute

    data class LibraryDetail(val appId: String) : StudioRoute

    data class Workspace(
        val snapshotIds: List<Long>,
        val mode: WorkspaceMode = WorkspaceMode.SINGLE,
    ) : StudioRoute
}

/**
 * 全局显式模态浮层栈元素。
 * 不在页面里散落布尔开关：所有模态浮层按打开先后入栈，返回键只弹出栈顶一层。
 */
sealed interface StudioOverlay {
    data object AppearanceSheet : StudioOverlay
    data object SheetSelect : StudioOverlay
    data object DeleteConfirm : StudioOverlay
    data object CandidateDrawer : StudioOverlay
    data object AiConfigSheet : StudioOverlay
    data object AnnouncementSheet : StudioOverlay
    data object LogSheet : StudioOverlay
    data object UpdateSheet : StudioOverlay
    data object FeedbackSheet : StudioOverlay
    data object SupportSheet : StudioOverlay
    data object SnapshotRenameDialog : StudioOverlay
}

enum class CanvasPickIntent {
    NORMAL,
    REPICK,
    ADD_FEATURE,
    ADJUST_OFFSET,
    REPICK_ANCHOR,
}

fun hasActivePickSubmode(intent: CanvasPickIntent): Boolean = when (intent) {
    CanvasPickIntent.REPICK,
    CanvasPickIntent.ADD_FEATURE,
    CanvasPickIntent.REPICK_ANCHOR,
    -> true

    CanvasPickIntent.NORMAL,
    CanvasPickIntent.ADJUST_OFFSET,
    -> false
}

fun unwindCanvasPickIntent(
    intent: CanvasPickIntent,
    positionOffsetEnabled: Boolean,
): CanvasPickIntent {
    val resting = if (positionOffsetEnabled || intent == CanvasPickIntent.REPICK_ANCHOR) {
        CanvasPickIntent.ADJUST_OFFSET
    } else {
        CanvasPickIntent.NORMAL
    }
    return when (intent) {
        CanvasPickIntent.REPICK_ANCHOR -> CanvasPickIntent.ADJUST_OFFSET
        CanvasPickIntent.ADD_FEATURE,
        CanvasPickIntent.REPICK,
        -> resting

        CanvasPickIntent.ADJUST_OFFSET,
        CanvasPickIntent.NORMAL,
        -> resting
    }
}

data class StudioNavigationState(
    val route: StudioRoute = StudioRoute.MainShell(MainTab.HOME),
    val overlayStack: List<StudioOverlay> = emptyList(),
    val canvasPickIntent: CanvasPickIntent = CanvasPickIntent.NORMAL,
    val positionOffsetActive: Boolean = false,
    val deletingSnapshots: Boolean = false,
    val cancellableLoading: Boolean = false,
    val selectedSnapshotIds: Set<Long> = emptySet(),
)

sealed interface BackDecision {
    /** 1：删除进行中等不可中断任务，消费并拦截返回。 */
    data object Blocked : BackDecision

    /** 2：取消可取消加载遮罩并关闭遮罩。 */
    data class CancelLoading(val nextState: StudioNavigationState) : BackDecision

    /** 3：只弹出浮层栈顶 1 层。 */
    data class PopOverlay(
        val overlay: StudioOverlay,
        val nextState: StudioNavigationState,
    ) : BackDecision

    /** 4：退出工作区特殊选点态（addFeature / repick）回到 normal。 */
    data class ExitCanvasPick(val nextState: StudioNavigationState) : BackDecision

    /** 5：退出全屏工作区回到首页，保留首页勾选态。 */
    data class ExitWorkspace(val nextState: StudioNavigationState) : BackDecision

    /** 6：规则库应用详情退回规则库列表。 */
    data class ReturnToLibraryRoot(val nextState: StudioNavigationState) : BackDecision

    /** 7：非首页主 Tab 退回主入口首页。 */
    data class ReturnToHome(val nextState: StudioNavigationState) : BackDecision

    /** 8：首页且无浮层，不消费返回，交还 Android 系统。 */
    data object HandToSystem : BackDecision
}

val BackDecision.resultingState: StudioNavigationState?
    get() = when (this) {
        BackDecision.Blocked, BackDecision.HandToSystem -> null
        is BackDecision.CancelLoading -> nextState
        is BackDecision.PopOverlay -> nextState
        is BackDecision.ExitCanvasPick -> nextState
        is BackDecision.ExitWorkspace -> nextState
        is BackDecision.ReturnToLibraryRoot -> nextState
        is BackDecision.ReturnToHome -> nextState
    }

fun StudioNavigationState.applyBackDecision(decision: BackDecision): StudioNavigationState =
    decision.resultingState ?: this

fun StudioNavigationState.openMainTab(tab: MainTab): StudioNavigationState =
    copy(
        route = StudioRoute.MainShell(tab),
        canvasPickIntent = CanvasPickIntent.NORMAL,
        positionOffsetActive = false,
    )

fun StudioNavigationState.openLibraryDetail(appId: String): StudioNavigationState =
    copy(
        route = StudioRoute.LibraryDetail(appId),
        canvasPickIntent = CanvasPickIntent.NORMAL,
        positionOffsetActive = false,
    )

fun StudioNavigationState.openWorkspace(
    snapshotIds: List<Long>,
    mode: WorkspaceMode,
): StudioNavigationState = copy(
    route = StudioRoute.Workspace(snapshotIds = snapshotIds, mode = mode),
    canvasPickIntent = CanvasPickIntent.NORMAL,
    positionOffsetActive = false,
    selectedSnapshotIds = snapshotIds.toSet(),
)

fun StudioNavigationState.exitWorkspace(): StudioNavigationState =
    copy(
        route = StudioRoute.MainShell(MainTab.HOME),
        canvasPickIntent = CanvasPickIntent.NORMAL,
        positionOffsetActive = false,
    )

fun StudioNavigationState.pushOverlay(overlay: StudioOverlay): StudioNavigationState =
    copy(overlayStack = overlayStack + overlay)

fun StudioNavigationState.popOverlay(): StudioNavigationState =
    if (overlayStack.isEmpty()) this else copy(overlayStack = overlayStack.dropLast(1))

fun StudioNavigationState.popOverlayIfTop(overlay: StudioOverlay): StudioNavigationState =
    if (overlayStack.lastOrNull() == overlay) popOverlay() else this

fun StudioNavigationState.withCanvasPickIntent(intent: CanvasPickIntent): StudioNavigationState =
    copy(canvasPickIntent = intent)

fun StudioNavigationState.withPositionOffsetActive(active: Boolean): StudioNavigationState =
    copy(positionOffsetActive = active)

fun StudioNavigationState.withDeleting(deleting: Boolean): StudioNavigationState =
    copy(deletingSnapshots = deleting)

fun StudioNavigationState.withCancellableLoading(loading: Boolean): StudioNavigationState =
    copy(cancellableLoading = loading)

fun StudioNavigationState.toggleSnapshotSelection(id: Long): StudioNavigationState {
    val next = if (id in selectedSnapshotIds) {
        selectedSnapshotIds - id
    } else {
        selectedSnapshotIds + id
    }
    return copy(selectedSnapshotIds = next)
}

/**
 * 8 级硬件返回优先级状态机（优先级从高到低）：
 * 1 删除进行中拦截 → 2 取消可取消加载遮罩 → 3 弹出浮层栈顶 →
 * 4 退出 addFeature/repick 选点态 → 5 退工作区回首页 →
 * 6 退规则库详情回列表 → 7 非首页主 Tab 回首页 → 8 交还系统。
 */
fun reduceBackPress(state: StudioNavigationState): BackDecision {
    if (state.deletingSnapshots) {
        return BackDecision.Blocked
    }

    if (state.cancellableLoading) {
        return BackDecision.CancelLoading(state.copy(cancellableLoading = false))
    }

    if (state.overlayStack.isNotEmpty()) {
        val top = state.overlayStack.last()
        return BackDecision.PopOverlay(
            overlay = top,
            nextState = state.copy(overlayStack = state.overlayStack.dropLast(1)),
        )
    }

    val route = state.route
    if (route is StudioRoute.Workspace && hasActivePickSubmode(state.canvasPickIntent)) {
        val nextIntent = unwindCanvasPickIntent(
            intent = state.canvasPickIntent,
            positionOffsetEnabled = state.positionOffsetActive,
        )
        return BackDecision.ExitCanvasPick(state.copy(canvasPickIntent = nextIntent))
    }

    if (route is StudioRoute.Workspace) {
        return BackDecision.ExitWorkspace(
            state.copy(
                route = StudioRoute.MainShell(MainTab.HOME),
                canvasPickIntent = CanvasPickIntent.NORMAL,
                positionOffsetActive = false,
            ),
        )
    }

    if (route is StudioRoute.LibraryDetail) {
        return BackDecision.ReturnToLibraryRoot(
            state.copy(route = StudioRoute.MainShell(MainTab.LIBRARY)),
        )
    }

    if (route is StudioRoute.MainShell && route.tab != MainTab.HOME) {
        return BackDecision.ReturnToHome(
            state.copy(route = StudioRoute.MainShell(MainTab.HOME)),
        )
    }

    return BackDecision.HandToSystem
}

fun applyBackPress(state: StudioNavigationState): StudioNavigationState =
    state.applyBackDecision(reduceBackPress(state))
