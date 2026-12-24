package com.gkdrulebuilder.android.runtime

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.gkdrulebuilder.android.ThemeBridgeHelper

/**
 * 双壳启动路由与 30 秒双崩溃熔断器的 SharedPreferences 适配层。
 * 核心状态机位于 [StartupCrashFuse]，均为纯 JVM 函数，便于单测直接覆盖。
 */
object UiRuntimeRouter {
    const val KEY_UI_RUNTIME_ENGINE = "gkd_ui_runtime_engine"
    const val EXTRA_FORCE_WEBVIEW = "com.gkdrulebuilder.extra.FORCE_WEBVIEW"

    const val KEY_IN_FLIGHT_START_MS = "gkd_ui_runtime_in_flight_start_ms"
    const val KEY_RECENT_CRASH_COUNT = "gkd_ui_runtime_recent_crash_count"
    const val KEY_LAST_CRASH_MS = "gkd_ui_runtime_last_crash_ms"
    const val KEY_TRIPPED_NOTICE = "gkd_ui_runtime_tripped_notice"

    @JvmField
    val PREF_FILE_NAME: String = ThemeBridgeHelper.PREF_FILE_NAME

    @JvmStatic
    fun getPreferredEngine(context: Context?): UiRuntimeEngine {
        if (context == null) return UiRuntimeEngine.WEBVIEW
        val prefs = preferences(context)
        return UiRuntimeEngine.fromWireValue(prefs.getString(KEY_UI_RUNTIME_ENGINE, null))
    }

    @JvmStatic
    fun setPreferredEngine(context: Context?, engine: UiRuntimeEngine?) {
        if (context == null) return
        val resolved = engine ?: UiRuntimeEngine.WEBVIEW
        val editor = preferences(context).edit()
            .putString(KEY_UI_RUNTIME_ENGINE, resolved.wireValue)
        if (resolved == UiRuntimeEngine.COMPOSE) {
            // 用户主动重新启用 Compose：清空历史熔断计数与提示，给新一次干净尝试。
            editor.putLong(KEY_IN_FLIGHT_START_MS, 0L)
                .putInt(KEY_RECENT_CRASH_COUNT, 0)
                .putLong(KEY_LAST_CRASH_MS, 0L)
                .remove(KEY_TRIPPED_NOTICE)
        }
        editor.apply()
    }

    @JvmStatic
    fun shouldAutoLaunchCompose(context: Context?, intent: Intent?): Boolean {
        val forceWebView = intent != null && intent.getBooleanExtra(EXTRA_FORCE_WEBVIEW, false)
        return shouldAutoLaunchCompose(context, forceWebView)
    }

    @JvmStatic
    fun shouldAutoLaunchCompose(context: Context?, forceWebView: Boolean): Boolean {
        if (context == null || forceWebView) return false
        val prefs = preferences(context)
        val enginePref = UiRuntimeEngine.fromWireValue(
            prefs.getString(KEY_UI_RUNTIME_ENGINE, null),
        )
        if (enginePref != UiRuntimeEngine.COMPOSE) return false
        val decision = StartupCrashFuse.decideLaunchTarget(
            enginePref = enginePref,
            forceWebView = false,
            fuseState = readFuseState(prefs),
            nowMs = System.currentTimeMillis(),
        )
        if (decision.shouldLaunchCompose()) return true
        // 熔断兜底：确保路由回退与提示落盘，随后 MainActivity 会消费提示告知用户。
        val editor = prefs.edit()
            .putString(KEY_UI_RUNTIME_ENGINE, UiRuntimeEngine.WEBVIEW.wireValue)
        if (!decision.fallbackNotice.isNullOrBlank()) {
            editor.putString(KEY_TRIPPED_NOTICE, decision.fallbackNotice)
        }
        editor.commit()
        return false
    }

    @JvmStatic
    fun beginComposeStart(context: Context?): ComposeStartBeginResult =
        beginComposeStart(context, System.currentTimeMillis())

    @JvmStatic
    fun beginComposeStart(context: Context?, nowMs: Long): ComposeStartBeginResult {
        if (context == null) {
            return ComposeStartBeginResult(
                state = StartupCrashFuseState(),
                crashDetected = false,
                tripped = false,
                nextEngine = UiRuntimeEngine.COMPOSE,
                fallbackNotice = null,
            )
        }
        val prefs = preferences(context)
        val result = StartupCrashFuse.onComposeStartBegin(readFuseState(prefs), nowMs)
        val editor = prefs.edit()
        if (result.tripped) {
            editor.putString(KEY_UI_RUNTIME_ENGINE, UiRuntimeEngine.WEBVIEW.wireValue)
            if (!result.fallbackNotice.isNullOrBlank()) {
                editor.putString(KEY_TRIPPED_NOTICE, result.fallbackNotice)
            }
        }
        writeFuseState(editor, result.state)
        editor.commit()
        return result
    }

    @JvmStatic
    fun markComposeHealthy(context: Context?) {
        if (context == null) return
        val prefs = preferences(context)
        val state = readFuseState(prefs)
        val nextState = StartupCrashFuse.onComposeStartupHealthy(state)
        if (nextState == state) return
        writeFuseState(prefs.edit(), nextState).commit()
    }

    @JvmStatic
    fun consumeFallbackNotice(context: Context?): String? {
        if (context == null) return null
        val prefs = preferences(context)
        val notice = prefs.getString(KEY_TRIPPED_NOTICE, null)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        prefs.edit().remove(KEY_TRIPPED_NOTICE).commit()
        return notice
    }

    private fun preferences(context: Context): SharedPreferences {
        val appContext = context.applicationContext ?: context
        return appContext.getSharedPreferences(PREF_FILE_NAME, Context.MODE_PRIVATE)
    }

    private fun readFuseState(prefs: SharedPreferences): StartupCrashFuseState =
        StartupCrashFuseState(
            inFlightStartMs = prefs.getLong(KEY_IN_FLIGHT_START_MS, 0L),
            recentCrashCount = prefs.getInt(KEY_RECENT_CRASH_COUNT, 0),
            lastCrashMs = prefs.getLong(KEY_LAST_CRASH_MS, 0L),
            trippedNotice = prefs.getString(KEY_TRIPPED_NOTICE, null),
        )

    private fun writeFuseState(
        editor: SharedPreferences.Editor,
        state: StartupCrashFuseState,
    ): SharedPreferences.Editor {
        editor.putLong(KEY_IN_FLIGHT_START_MS, state.inFlightStartMs)
            .putInt(KEY_RECENT_CRASH_COUNT, state.recentCrashCount)
            .putLong(KEY_LAST_CRASH_MS, state.lastCrashMs)
        if (state.trippedNotice.isNullOrBlank()) {
            editor.remove(KEY_TRIPPED_NOTICE)
        } else {
            editor.putString(KEY_TRIPPED_NOTICE, state.trippedNotice)
        }
        return editor
    }
}
