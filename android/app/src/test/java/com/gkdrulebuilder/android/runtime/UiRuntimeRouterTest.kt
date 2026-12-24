package com.gkdrulebuilder.android.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiRuntimeRouterTest {

    @Test
    fun defaultEngineIsWebView() {
        assertEquals("webview", UiRuntimeEngine.WEBVIEW.wireValue)
        assertEquals("compose", UiRuntimeEngine.COMPOSE.wireValue)
        assertEquals(UiRuntimeEngine.WEBVIEW, UiRuntimeEngine.fromWireValue(null))
        assertEquals(UiRuntimeEngine.WEBVIEW, UiRuntimeEngine.fromWireValue(""))
        assertEquals(UiRuntimeEngine.WEBVIEW, UiRuntimeEngine.fromWireValue("unknown"))
        assertEquals(UiRuntimeEngine.WEBVIEW, UiRuntimeEngine.fromWireValue(" WEBVIEW "))
        assertEquals(UiRuntimeEngine.COMPOSE, UiRuntimeEngine.fromWireValue(" compose "))

        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.WEBVIEW,
            forceWebView = false,
            fuseState = StartupCrashFuseState(),
            nowMs = 1_000L,
        )
        assertEquals(UiRuntimeEngine.WEBVIEW, decision.engine)
        assertFalse(decision.shouldLaunchCompose())
        assertNull(decision.fallbackNotice)
    }

    @Test
    fun forceWebViewKeepsComposePreferenceOnWebView() {
        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.COMPOSE,
            forceWebView = true,
            fuseState = StartupCrashFuseState(),
            nowMs = 1_000L,
        )
        assertEquals(UiRuntimeEngine.WEBVIEW, decision.engine)
        assertFalse(decision.shouldLaunchCompose())

        val forcedWithTrippedFuse = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.COMPOSE,
            forceWebView = true,
            fuseState = StartupCrashFuseState(
                recentCrashCount = 2,
                lastCrashMs = 1_000L,
                trippedNotice = StartupCrashFuse.FALLBACK_NOTICE,
            ),
            nowMs = 2_000L,
        )
        assertEquals(UiRuntimeEngine.WEBVIEW, forcedWithTrippedFuse.engine)
        assertFalse(forcedWithTrippedFuse.shouldLaunchCompose())
    }

    @Test
    fun composePreferenceLaunchesComposeWhenFuseIsHealthy() {
        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.COMPOSE,
            forceWebView = false,
            fuseState = StartupCrashFuseState(),
            nowMs = 1_000L,
        )
        assertEquals(UiRuntimeEngine.COMPOSE, decision.engine)
        assertTrue(decision.shouldLaunchCompose())
        assertNull(decision.fallbackNotice)
    }

    @Test
    fun firstComposeStartReachingHealthyPointClearsInFlightAndCounters() {
        val start = StartupCrashFuse.onComposeStartBegin(StartupCrashFuseState(), 1_000L)
        assertFalse(start.crashDetected)
        assertFalse(start.tripped)
        assertEquals(UiRuntimeEngine.COMPOSE, start.nextEngine)
        assertEquals(1_000L, start.state.inFlightStartMs)
        assertEquals(0, start.state.recentCrashCount)
        assertEquals(0L, start.state.lastCrashMs)
        assertNull(start.state.trippedNotice)

        val healthy = StartupCrashFuse.onComposeStartupHealthy(start.state)
        assertEquals(0L, healthy.inFlightStartMs)
        assertEquals(0, healthy.recentCrashCount)
        assertEquals(0L, healthy.lastCrashMs)

        // 健康点之后再次启动不会被误判为上一次启动崩溃。
        val nextStart = StartupCrashFuse.onComposeStartBegin(healthy, 1_500L)
        assertFalse(nextStart.crashDetected)
        assertFalse(nextStart.tripped)
        assertEquals(0, nextStart.state.recentCrashCount)
        assertEquals(1_500L, nextStart.state.inFlightStartMs)
    }

    @Test
    fun healthyRunAfterFirstCrashClearsCounterSoNextCrashDoesNotTripFuse() {
        val first = StartupCrashFuse.onComposeStartBegin(StartupCrashFuseState(), 1_000L)
        val afterFirstCrash = StartupCrashFuse.onComposeStartBegin(first.state, 2_000L)
        assertTrue(afterFirstCrash.crashDetected)
        assertEquals(1, afterFirstCrash.state.recentCrashCount)
        assertFalse(afterFirstCrash.tripped)

        val healthy = StartupCrashFuse.onComposeStartupHealthy(afterFirstCrash.state)
        assertEquals(0L, healthy.inFlightStartMs)
        assertEquals(0, healthy.recentCrashCount)

        val nextAttempt = StartupCrashFuse.onComposeStartBegin(healthy, 3_000L)
        assertFalse(nextAttempt.crashDetected)
        assertEquals(0, nextAttempt.state.recentCrashCount)
        assertFalse(nextAttempt.tripped)
    }

    @Test
    fun twoCrashesWithinThirtySecondsTripFuseAndFallBackToWebView() {
        val first = StartupCrashFuse.onComposeStartBegin(StartupCrashFuseState(), 1_000L)
        val afterFirstCrash = StartupCrashFuse.onComposeStartBegin(first.state, 2_000L)
        assertTrue(afterFirstCrash.crashDetected)
        assertEquals(1, afterFirstCrash.state.recentCrashCount)
        assertFalse(afterFirstCrash.tripped)
        assertEquals(UiRuntimeEngine.COMPOSE, afterFirstCrash.nextEngine)

        val afterSecondCrash = StartupCrashFuse.onComposeStartBegin(
            afterFirstCrash.state,
            3_000L,
        )
        assertTrue(afterSecondCrash.crashDetected)
        assertTrue(afterSecondCrash.tripped)
        assertEquals(UiRuntimeEngine.WEBVIEW, afterSecondCrash.nextEngine)
        assertEquals(0L, afterSecondCrash.state.inFlightStartMs)
        assertEquals(2, afterSecondCrash.state.recentCrashCount)
        assertNotNull(afterSecondCrash.fallbackNotice)
        assertTrue(afterSecondCrash.fallbackNotice!!.contains("WebView"))
        assertEquals(afterSecondCrash.fallbackNotice, afterSecondCrash.state.trippedNotice)

        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.COMPOSE,
            forceWebView = false,
            fuseState = afterSecondCrash.state,
            nowMs = 3_100L,
        )
        assertEquals(UiRuntimeEngine.WEBVIEW, decision.engine)
        assertFalse(decision.shouldLaunchCompose())
        assertEquals(afterSecondCrash.fallbackNotice, decision.fallbackNotice)

        // 熔断后即使误入 Compose 启动流程，也必须立刻回到 WebView，不再新增启动中标记。
        val retried = StartupCrashFuse.onComposeStartBegin(afterSecondCrash.state, 4_000L)
        assertTrue(retried.tripped)
        assertEquals(UiRuntimeEngine.WEBVIEW, retried.nextEngine)
        assertEquals(0L, retried.state.inFlightStartMs)
        assertNotNull(retried.fallbackNotice)
    }

    @Test
    fun secondCrashAtExactlyThirtySecondBoundaryTripsFuse() {
        val first = StartupCrashFuse.onComposeStartBegin(StartupCrashFuseState(), 1_000L)
        val afterFirstCrash = StartupCrashFuse.onComposeStartBegin(first.state, 2_000L)
        val atBoundary = StartupCrashFuse.onComposeStartBegin(afterFirstCrash.state, 32_000L)

        assertTrue(atBoundary.crashDetected)
        assertTrue(atBoundary.tripped)
        assertEquals(UiRuntimeEngine.WEBVIEW, atBoundary.nextEngine)
        assertEquals(2, atBoundary.state.recentCrashCount)
    }

    @Test
    fun crashesBeyondThirtySecondWindowResetCounterWithoutFalseTrip() {
        val first = StartupCrashFuse.onComposeStartBegin(StartupCrashFuseState(), 1_000L)
        val afterFirstCrash = StartupCrashFuse.onComposeStartBegin(first.state, 2_000L)
        assertEquals(1, afterFirstCrash.state.recentCrashCount)
        assertEquals(2_000L, afterFirstCrash.state.lastCrashMs)

        // 距离上次崩溃 30_001 ms，超过 30 秒窗口：计数重置为 1，不触发熔断。
        val afterLateCrash = StartupCrashFuse.onComposeStartBegin(afterFirstCrash.state, 32_001L)
        assertTrue(afterLateCrash.crashDetected)
        assertFalse(afterLateCrash.tripped)
        assertEquals(UiRuntimeEngine.COMPOSE, afterLateCrash.nextEngine)
        assertEquals(1, afterLateCrash.state.recentCrashCount)
        assertEquals(32_001L, afterLateCrash.state.lastCrashMs)
        assertEquals(32_001L, afterLateCrash.state.inFlightStartMs)
        assertNull(afterLateCrash.state.trippedNotice)
        assertNull(afterLateCrash.fallbackNotice)

        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.COMPOSE,
            forceWebView = false,
            fuseState = afterLateCrash.state,
            nowMs = 32_100L,
        )
        assertEquals(UiRuntimeEngine.COMPOSE, decision.engine)
        assertTrue(decision.shouldLaunchCompose())

        // 新窗口内再发生一次启动崩溃才达到 2 次并熔断。
        val afterNewWindowSecondCrash = StartupCrashFuse.onComposeStartBegin(
            afterLateCrash.state,
            33_000L,
        )
        assertTrue(afterNewWindowSecondCrash.tripped)
        assertEquals(UiRuntimeEngine.WEBVIEW, afterNewWindowSecondCrash.nextEngine)
        assertNotNull(afterNewWindowSecondCrash.fallbackNotice)
    }

    @Test
    fun trippedFuseWithoutNoticeStillFallsBackWhenComposePreferenceIsStale() {
        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = UiRuntimeEngine.COMPOSE,
            forceWebView = false,
            fuseState = StartupCrashFuseState(
                recentCrashCount = 2,
                lastCrashMs = 10_000L,
            ),
            nowMs = 15_000L,
        )
        assertEquals(UiRuntimeEngine.WEBVIEW, decision.engine)
        assertFalse(decision.shouldLaunchCompose())
        assertNotNull(decision.fallbackNotice)
        assertTrue(decision.fallbackNotice!!.contains("WebView"))
    }
}
