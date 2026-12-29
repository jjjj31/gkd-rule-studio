package com.gkdrulebuilder.android.nativeui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioNavigationStateTest {

    private val home = StudioNavigationState()

    @Test
    fun defaultStateStartsAtHomeMainShell() {
        assertEquals(StudioRoute.MainShell(MainTab.HOME), home.route)
        assertTrue(home.overlayStack.isEmpty())
        assertEquals(CanvasPickIntent.NORMAL, home.canvasPickIntent)
        assertFalse(home.deletingSnapshots)
        assertFalse(home.cancellableLoading)
        assertTrue(home.selectedSnapshotIds.isEmpty())
    }

    @Test
    fun priority1_deletingSnapshotsBlocksBackForAllOtherStates() {
        val state = home
            .toggleSnapshotSelection(1L)
            .openWorkspace(listOf(1L), WorkspaceMode.SINGLE)
            .withCanvasPickIntent(CanvasPickIntent.REPICK)
            .pushOverlay(StudioOverlay.DeleteConfirm)
            .withCancellableLoading(true)
            .withDeleting(true)

        val decision = reduceBackPress(state)

        assertEquals(BackDecision.Blocked, decision)
        assertSame(state, state.applyBackDecision(decision))
    }

    @Test
    fun priority2_cancellableLoadingCancelsBeforeOverlayStack() {
        val state = home
            .pushOverlay(StudioOverlay.AppearanceSheet)
            .pushOverlay(StudioOverlay.SheetSelect)
            .withCancellableLoading(true)

        val decision = reduceBackPress(state)

        assertTrue(decision is BackDecision.CancelLoading)
        val next = (decision as BackDecision.CancelLoading).nextState
        assertFalse(next.cancellableLoading)
        assertEquals(
            listOf(StudioOverlay.AppearanceSheet, StudioOverlay.SheetSelect),
            next.overlayStack,
        )
        assertEquals(state.copy(cancellableLoading = false), next)
    }

    @Test
    fun priority3_overlayStackPopsExactlyOneLayerAtATime() {
        val state = home
            .openMainTab(MainTab.SETTINGS)
            .pushOverlay(StudioOverlay.AppearanceSheet)
            .pushOverlay(StudioOverlay.SheetSelect)
            .pushOverlay(StudioOverlay.CandidateDrawer)

        val first = reduceBackPress(state)
        assertTrue(first is BackDecision.PopOverlay)
        first as BackDecision.PopOverlay
        assertEquals(StudioOverlay.CandidateDrawer, first.overlay)
        assertEquals(
            listOf(StudioOverlay.AppearanceSheet, StudioOverlay.SheetSelect),
            first.nextState.overlayStack,
        )
        assertEquals(StudioRoute.MainShell(MainTab.SETTINGS), first.nextState.route)

        val second = reduceBackPress(first.nextState)
        assertTrue(second is BackDecision.PopOverlay)
        second as BackDecision.PopOverlay
        assertEquals(StudioOverlay.SheetSelect, second.overlay)
        assertEquals(listOf(StudioOverlay.AppearanceSheet), second.nextState.overlayStack)

        val third = reduceBackPress(second.nextState)
        assertTrue(third is BackDecision.PopOverlay)
        third as BackDecision.PopOverlay
        assertEquals(StudioOverlay.AppearanceSheet, third.overlay)
        assertTrue(third.nextState.overlayStack.isEmpty())
        assertEquals(StudioRoute.MainShell(MainTab.SETTINGS), third.nextState.route)
    }

    @Test
    fun priority3_overlayPopsBeforeWorkspaceCanvasPick() {
        val state = home
            .openWorkspace(listOf(5L), WorkspaceMode.SINGLE)
            .withCanvasPickIntent(CanvasPickIntent.ADD_FEATURE)
            .pushOverlay(StudioOverlay.CandidateDrawer)

        val decision = reduceBackPress(state)

        assertTrue(decision is BackDecision.PopOverlay)
        val next = (decision as BackDecision.PopOverlay).nextState
        assertEquals(StudioRoute.Workspace(listOf(5L), WorkspaceMode.SINGLE), next.route)
        assertEquals(CanvasPickIntent.ADD_FEATURE, next.canvasPickIntent)
        assertTrue(next.overlayStack.isEmpty())
    }

    @Test
    fun priority4_canvasPickIntentResetsBeforeExitingWorkspace() {
        for (pick in listOf(CanvasPickIntent.REPICK, CanvasPickIntent.ADD_FEATURE)) {
            val workspace = home
                .openWorkspace(listOf(10L, 11L), WorkspaceMode.FLOW)
                .withCanvasPickIntent(pick)

            val decision = reduceBackPress(workspace)

            assertTrue(decision is BackDecision.ExitCanvasPick)
            val next = (decision as BackDecision.ExitCanvasPick).nextState
            assertEquals(
                StudioRoute.Workspace(listOf(10L, 11L), WorkspaceMode.FLOW),
                next.route,
            )
            assertEquals(CanvasPickIntent.NORMAL, next.canvasPickIntent)
        }
    }

    @Test
    fun priority5_workspaceExitsToHomeAndKeepsHomeSelection() {
        val state = home
            .toggleSnapshotSelection(7L)
            .toggleSnapshotSelection(9L)
            .openWorkspace(listOf(7L, 9L), WorkspaceMode.FLOW)

        val decision = reduceBackPress(state)

        assertTrue(decision is BackDecision.ExitWorkspace)
        val next = (decision as BackDecision.ExitWorkspace).nextState
        assertEquals(StudioRoute.MainShell(MainTab.HOME), next.route)
        assertEquals(setOf(7L, 9L), next.selectedSnapshotIds)
        assertEquals(CanvasPickIntent.NORMAL, next.canvasPickIntent)
        assertEquals(BackDecision.HandToSystem, reduceBackPress(next))
    }

    @Test
    fun priority6_libraryDetailReturnsToLibraryRootThenHome() {
        val state = home
            .openMainTab(MainTab.LIBRARY)
            .openLibraryDetail("com.example.app")

        val detailBack = reduceBackPress(state)
        assertTrue(detailBack is BackDecision.ReturnToLibraryRoot)
        val listState = (detailBack as BackDecision.ReturnToLibraryRoot).nextState
        assertEquals(StudioRoute.MainShell(MainTab.LIBRARY), listState.route)

        val listBack = reduceBackPress(listState)
        assertTrue(listBack is BackDecision.ReturnToHome)
        val homeState = (listBack as BackDecision.ReturnToHome).nextState
        assertEquals(StudioRoute.MainShell(MainTab.HOME), homeState.route)
        assertEquals(BackDecision.HandToSystem, reduceBackPress(homeState))
    }

    @Test
    fun priority7_nonHomeMainTabsReturnToHome() {
        for (tab in listOf(MainTab.LIBRARY, MainTab.TESTS, MainTab.SETTINGS)) {
            val state = home.openMainTab(tab)

            val decision = reduceBackPress(state)

            assertTrue(decision is BackDecision.ReturnToHome)
            val next = (decision as BackDecision.ReturnToHome).nextState
            assertEquals(StudioRoute.MainShell(MainTab.HOME), next.route)
            assertEquals(BackDecision.HandToSystem, reduceBackPress(next))
        }
    }

    @Test
    fun priority8_homeWithoutOverlaysHandsBackToSystem() {
        assertEquals(BackDecision.HandToSystem, reduceBackPress(home))
        assertSame(home, applyBackPress(home))
        assertSame(home, home.applyBackDecision(BackDecision.HandToSystem))
    }

    @Test
    fun fullStackPeelsPrioritiesInStrictOrder() {
        var state = home
            .openWorkspace(listOf(1L, 2L), WorkspaceMode.FLOW)
            .withCanvasPickIntent(CanvasPickIntent.ADD_FEATURE)
            .pushOverlay(StudioOverlay.AppearanceSheet)
            .withCancellableLoading(true)
            .withDeleting(true)

        assertEquals(BackDecision.Blocked, reduceBackPress(state))

        state = applyBackPress(state.withDeleting(false))
        assertFalse(state.cancellableLoading)
        assertEquals(listOf(StudioOverlay.AppearanceSheet), state.overlayStack)
        assertTrue(state.route is StudioRoute.Workspace)

        state = applyBackPress(state)
        assertTrue(state.overlayStack.isEmpty())
        assertEquals(CanvasPickIntent.ADD_FEATURE, state.canvasPickIntent)

        state = applyBackPress(state)
        assertEquals(CanvasPickIntent.NORMAL, state.canvasPickIntent)
        assertTrue(state.route is StudioRoute.Workspace)

        state = applyBackPress(state)
        assertEquals(StudioRoute.MainShell(MainTab.HOME), state.route)
        assertEquals(setOf(1L, 2L), state.selectedSnapshotIds)
        assertEquals(BackDecision.HandToSystem, reduceBackPress(state))
    }

    @Test
    fun explicitTransitionsUpdateRouteOverlaysAndSelection() {
        val library = home.openMainTab(MainTab.LIBRARY)
        assertEquals(StudioRoute.MainShell(MainTab.LIBRARY), library.route)

        val detail = library.openLibraryDetail("com.foo")
        assertEquals(StudioRoute.LibraryDetail("com.foo"), detail.route)

        val withOverlays = detail
            .pushOverlay(StudioOverlay.AppearanceSheet)
            .pushOverlay(StudioOverlay.SheetSelect)
        assertEquals(2, withOverlays.overlayStack.size)
        assertEquals(1, withOverlays.popOverlay().overlayStack.size)
        assertEquals(
            withOverlays,
            withOverlays.popOverlay().pushOverlay(StudioOverlay.SheetSelect),
        )

        val toggled = home
            .toggleSnapshotSelection(3L)
            .toggleSnapshotSelection(4L)
            .toggleSnapshotSelection(3L)
        assertEquals(setOf(4L), toggled.selectedSnapshotIds)

        val workspace = toggled
            .openWorkspace(listOf(4L), WorkspaceMode.SINGLE)
            .withCanvasPickIntent(CanvasPickIntent.REPICK)
        assertEquals(StudioRoute.Workspace(listOf(4L), WorkspaceMode.SINGLE), workspace.route)

        val reset = workspace.openMainTab(MainTab.TESTS)
        assertEquals(CanvasPickIntent.NORMAL, reset.canvasPickIntent)
        assertEquals(StudioRoute.MainShell(MainTab.TESTS), reset.route)
    }

    @Test
    fun canvasPickPriorityOnlyAppliesInsideWorkspace() {
        val state = home
            .openMainTab(MainTab.TESTS)
            .withCanvasPickIntent(CanvasPickIntent.ADD_FEATURE)

        val decision = reduceBackPress(state)

        assertTrue(decision is BackDecision.ReturnToHome)
        assertEquals(StudioRoute.MainShell(MainTab.HOME), (decision as BackDecision.ReturnToHome).nextState.route)
    }

    @Test
    fun popOverlayOnEmptyStackIsNoOp() {
        assertSame(home, home.popOverlay())
    }

    @Test
    fun popOverlayIfTopOnlyPopsMatchingTopLayer() {
        val withRename = home.pushOverlay(StudioOverlay.SnapshotRenameDialog)
        assertSame(withRename, withRename.popOverlayIfTop(StudioOverlay.DeleteConfirm))
        assertEquals(home, withRename.popOverlayIfTop(StudioOverlay.SnapshotRenameDialog))
        assertSame(home, home.popOverlayIfTop(StudioOverlay.SnapshotRenameDialog))
    }

    @Test
    fun snapshotDialogsPopOneLayerAndDeletingBlocksBack() {
        val deleteConfirm = home
            .toggleSnapshotSelection(12L)
            .pushOverlay(StudioOverlay.DeleteConfirm)

        val back = reduceBackPress(deleteConfirm)
        assertTrue(back is BackDecision.PopOverlay)
        assertEquals(StudioOverlay.DeleteConfirm, (back as BackDecision.PopOverlay).overlay)
        assertEquals(setOf(12L), back.nextState.selectedSnapshotIds)
        assertTrue(back.nextState.overlayStack.isEmpty())

        val deleting = deleteConfirm.withDeleting(true)
        assertEquals(BackDecision.Blocked, reduceBackPress(deleting))
    }

    @Test
    fun clickPositionPickIntentsUnwindLayeredBeforeExitingWorkspace() {
        assertFalse(hasActivePickSubmode(CanvasPickIntent.NORMAL))
        assertFalse(hasActivePickSubmode(CanvasPickIntent.ADJUST_OFFSET))
        assertTrue(hasActivePickSubmode(CanvasPickIntent.REPICK))
        assertTrue(hasActivePickSubmode(CanvasPickIntent.ADD_FEATURE))
        assertTrue(hasActivePickSubmode(CanvasPickIntent.REPICK_ANCHOR))

        assertEquals(
            CanvasPickIntent.ADJUST_OFFSET,
            unwindCanvasPickIntent(CanvasPickIntent.REPICK_ANCHOR, positionOffsetEnabled = true),
        )
        assertEquals(
            CanvasPickIntent.ADJUST_OFFSET,
            unwindCanvasPickIntent(CanvasPickIntent.ADD_FEATURE, positionOffsetEnabled = true),
        )
        assertEquals(
            CanvasPickIntent.NORMAL,
            unwindCanvasPickIntent(CanvasPickIntent.ADD_FEATURE, positionOffsetEnabled = false),
        )

        var state = home
            .openWorkspace(listOf(8L), WorkspaceMode.SINGLE)
            .withPositionOffsetActive(true)
            .withCanvasPickIntent(CanvasPickIntent.REPICK_ANCHOR)
            .pushOverlay(StudioOverlay.CandidateDrawer)

        val popOverlay = reduceBackPress(state)
        assertTrue(popOverlay is BackDecision.PopOverlay)
        state = state.applyBackDecision(popOverlay)
        assertEquals(CanvasPickIntent.REPICK_ANCHOR, state.canvasPickIntent)

        val exitRepickAnchor = reduceBackPress(state)
        assertTrue(exitRepickAnchor is BackDecision.ExitCanvasPick)
        state = state.applyBackDecision(exitRepickAnchor)
        assertEquals(CanvasPickIntent.ADJUST_OFFSET, state.canvasPickIntent)
        assertTrue(state.route is StudioRoute.Workspace)

        // Resting in ADJUST_OFFSET does not trap Back; next Back exits workspace.
        val exitWorkspace = reduceBackPress(state)
        assertTrue(exitWorkspace is BackDecision.ExitWorkspace)
        state = state.applyBackDecision(exitWorkspace)
        assertEquals(StudioRoute.MainShell(MainTab.HOME), state.route)
        assertFalse(state.positionOffsetActive)
        assertEquals(CanvasPickIntent.NORMAL, state.canvasPickIntent)

        // ADD_FEATURE while offset active also unwinds back to ADJUST_OFFSET first.
        val addFeatureInOffset = home
            .openWorkspace(listOf(8L), WorkspaceMode.SINGLE)
            .withPositionOffsetActive(true)
            .withCanvasPickIntent(CanvasPickIntent.ADD_FEATURE)
        val unwindAddFeature = reduceBackPress(addFeatureInOffset)
        assertTrue(unwindAddFeature is BackDecision.ExitCanvasPick)
        assertEquals(
            CanvasPickIntent.ADJUST_OFFSET,
            (unwindAddFeature as BackDecision.ExitCanvasPick).nextState.canvasPickIntent,
        )
    }
}
