package com.gkdrulebuilder.android.nativeui.feedback

import android.content.Context
import android.content.SharedPreferences

const val FEEDBACK_PREFS_FILE = "gkd_ui_prefs"
const val FEEDBACK_DRAFT_PREFS_KEY = "gkd_feedback_draft_v1"

/** 最小键值存储抽象，生产走 SharedPreferences，单测走内存实现。 */
interface FeedbackKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/**
 * 把未提交的脱敏反馈草稿保存在双壳共享的 `gkd_ui_prefs` 中。
 * 保存、恢复与提交后清除均只触碰单个键，不覆盖其他原生偏好。
 */
class FeedbackDraftStore(
    private val storage: FeedbackKeyValueStore,
    private val key: String = FEEDBACK_DRAFT_PREFS_KEY,
) {
    fun save(draft: FeedbackDraft) {
        require(draft.savedAt >= 0L) { "反馈草稿时间无效，未保存。" }
        val encoded = FeedbackJson.encodeToString(FeedbackDraft.serializer(), draft)
        storage.putString(key, encoded)
    }

    fun load(): FeedbackDraft? {
        val raw = storage.getString(key)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val draft = runCatching {
            FeedbackJson.decodeFromString(FeedbackDraft.serializer(), raw)
        }.getOrNull() ?: return null
        if (draft.savedAt < 0L) return null
        return draft
    }

    fun clear() {
        storage.remove(key)
    }

    companion object {
        fun fromContext(context: Context): FeedbackDraftStore {
            val appContext = context.applicationContext ?: context
            val prefs = appContext.getSharedPreferences(FEEDBACK_PREFS_FILE, Context.MODE_PRIVATE)
            return FeedbackDraftStore(SharedPreferencesFeedbackStore(prefs))
        }
    }
}

private class SharedPreferencesFeedbackStore(
    private val prefs: SharedPreferences,
) : FeedbackKeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}
