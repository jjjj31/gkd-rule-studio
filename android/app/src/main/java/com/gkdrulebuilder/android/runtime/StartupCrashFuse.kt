package com.gkdrulebuilder.android.runtime

import java.util.Locale

/** 双壳运行期首选界面引擎；过渡期默认仍为经典 WebView。 */
enum class UiRuntimeEngine(val wireValue: String) {
    WEBVIEW("webview"),
    COMPOSE("compose");

    companion object {
        @JvmStatic
        fun fromWireValue(rawValue: String?): UiRuntimeEngine {
            val normalized = rawValue?.trim()?.lowercase(Locale.ROOT)
            return if (normalized == COMPOSE.wireValue) COMPOSE else WEBVIEW
        }
    }
}

/**
 * 启动崩溃熔断器的持久化状态。
 *
 * - [inFlightStartMs] > 0 表示上一次 Compose 启动尚未到达健康点；
 * - [recentCrashCount] 是最近 30 秒窗口内连续“未达健康点即退出”的次数；
 * - [lastCrashMs] 是最近一次检测到启动崩溃的时间；
 * - [trippedNotice] 非空表示熔断已触发，等待 WebView 壳消费并提示用户。
 */
data class StartupCrashFuseState(
    val inFlightStartMs: Long = 0L,
    val recentCrashCount: Int = 0,
    val lastCrashMs: Long = 0L,
    val trippedNotice: String? = null,
)

/** [StartupCrashFuse.onComposeStartBegin] 的计算结果。 */
data class ComposeStartBeginResult(
    val state: StartupCrashFuseState,
    val crashDetected: Boolean,
    val tripped: Boolean,
    val nextEngine: UiRuntimeEngine,
    val fallbackNotice: String?,
)

/** [StartupCrashFuse.decideLaunchTarget] 的决策结果。 */
data class LaunchTargetDecision(
    val engine: UiRuntimeEngine,
    val fallbackNotice: String? = null,
) {
    fun shouldLaunchCompose(): Boolean = engine == UiRuntimeEngine.COMPOSE
}

/**
 * 30 秒内连续 2 次 Compose 启动未到达健康点即异常退出的熔断状态机。
 *
 * 全部为纯 JVM 函数，不依赖 android.*，可直接用 JUnit 4 在本地 JVM 上测试。
 */
object StartupCrashFuse {
    const val CRASH_WINDOW_MS = 30_000L
    const val CRASH_TRIP_THRESHOLD = 2
    const val HEALTHY_STABLE_MS = 5_000L

    const val FALLBACK_NOTICE =
        "Compose 原生界面在 30 秒内连续 2 次启动失败，已自动切回经典 WebView 模式。可稍后在设置中重新启用 Compose。"

    /**
     * 记录一次 Compose 启动尝试。
     *
     * 若 [StartupCrashFuseState.inFlightStartMs] > 0，说明上一次启动未到达健康点
     * （正常稳定运行由 [onComposeStartupHealthy] 清除标记），按一次启动崩溃处理：
     * 落在 30 秒窗口内则累加 [StartupCrashFuseState.recentCrashCount]，否则从 1 重新计数；
     * 达到 2 次即触发熔断并返回 WebView 路由与中文回退提示。
     */
    @JvmStatic
    fun onComposeStartBegin(
        state: StartupCrashFuseState,
        nowMs: Long,
    ): ComposeStartBeginResult {
        val effectiveNow = if (nowMs > 0L) nowMs else 1L
        val previousAttemptInFlight = state.inFlightStartMs > 0L
        var crashCount = state.recentCrashCount
        var lastCrashMs = state.lastCrashMs

        if (previousAttemptInFlight) {
            val withinWindow = lastCrashMs > 0L &&
                effectiveNow - lastCrashMs <= CRASH_WINDOW_MS
            crashCount = if (withinWindow) crashCount + 1 else 1
            lastCrashMs = effectiveNow
        } else if (
            crashCount > 0 &&
            lastCrashMs > 0L &&
            effectiveNow - lastCrashMs > CRASH_WINDOW_MS
        ) {
            crashCount = 0
            lastCrashMs = 0L
        }

        val existingNotice = state.trippedNotice?.takeIf { it.isNotBlank() }
        if (existingNotice != null) {
            return ComposeStartBeginResult(
                state = state.copy(inFlightStartMs = 0L, trippedNotice = existingNotice),
                crashDetected = previousAttemptInFlight,
                tripped = true,
                nextEngine = UiRuntimeEngine.WEBVIEW,
                fallbackNotice = existingNotice,
            )
        }

        if (previousAttemptInFlight && crashCount >= CRASH_TRIP_THRESHOLD) {
            val trippedState = StartupCrashFuseState(
                inFlightStartMs = 0L,
                recentCrashCount = crashCount,
                lastCrashMs = lastCrashMs,
                trippedNotice = FALLBACK_NOTICE,
            )
            return ComposeStartBeginResult(
                state = trippedState,
                crashDetected = true,
                tripped = true,
                nextEngine = UiRuntimeEngine.WEBVIEW,
                fallbackNotice = FALLBACK_NOTICE,
            )
        }

        return ComposeStartBeginResult(
            state = StartupCrashFuseState(
                inFlightStartMs = effectiveNow,
                recentCrashCount = crashCount,
                lastCrashMs = lastCrashMs,
                trippedNotice = null,
            ),
            crashDetected = previousAttemptInFlight,
            tripped = false,
            nextEngine = UiRuntimeEngine.COMPOSE,
            fallbackNotice = null,
        )
    }

    /** Compose 稳定运行超过 5 秒后到达健康点：清空启动中标记与崩溃计数。 */
    @JvmStatic
    fun onComposeStartupHealthy(state: StartupCrashFuseState): StartupCrashFuseState =
        state.copy(
            inFlightStartMs = 0L,
            recentCrashCount = 0,
            lastCrashMs = 0L,
        )

    /**
     * 决定本次冷启动应直达 Compose 还是停留在经典 WebView。
     *
     * [forceWebView] 优先级最高（用于「切回经典 WebView 模式」防止双 Activity 互跳）；
     * 熔断状态或显式回退提示都会让路由停留在 WebView 并携带提示文案。
     */
    @JvmStatic
    fun decideLaunchTarget(
        enginePref: UiRuntimeEngine,
        forceWebView: Boolean,
        fuseState: StartupCrashFuseState,
        nowMs: Long,
    ): LaunchTargetDecision {
        if (forceWebView) {
            return LaunchTargetDecision(UiRuntimeEngine.WEBVIEW)
        }
        val existingNotice = fuseState.trippedNotice?.takeIf { it.isNotBlank() }
        if (enginePref != UiRuntimeEngine.COMPOSE) {
            return LaunchTargetDecision(UiRuntimeEngine.WEBVIEW, existingNotice)
        }
        val recentWindowTripped = fuseState.recentCrashCount >= CRASH_TRIP_THRESHOLD &&
            (fuseState.lastCrashMs <= 0L || nowMs - fuseState.lastCrashMs <= CRASH_WINDOW_MS)
        if (existingNotice != null || recentWindowTripped) {
            return LaunchTargetDecision(
                engine = UiRuntimeEngine.WEBVIEW,
                fallbackNotice = existingNotice ?: FALLBACK_NOTICE,
            )
        }
        return LaunchTargetDecision(UiRuntimeEngine.COMPOSE)
    }
}
