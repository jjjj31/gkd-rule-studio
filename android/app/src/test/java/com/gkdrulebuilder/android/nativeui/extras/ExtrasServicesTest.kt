package com.gkdrulebuilder.android.nativeui.extras

import android.content.SharedPreferences
import com.gkdrulebuilder.android.ai.AI_CONFIG_STORAGE_KEY
import com.gkdrulebuilder.android.ai.AI_PROFILES_STORAGE_KEY
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ExtrasServicesTest {
    @Before
    fun setUp() {
        NativeDebugLogger.clearAll()
        NativeDebugLogger.registerSecretProvider(null)
    }

    @After
    fun tearDown() {
        NativeDebugLogger.clearAll()
        NativeDebugLogger.registerSecretProvider(null)
    }

    @Test
    fun gkdCapabilitiesMirrorOfficialCountsAndFastQuerySupport() {
        assertEquals("1.13+", GKD_CAPABILITIES_META.gkdVersion)
        assertEquals("0.6.1", GKD_CAPABILITIES_META.selectorVersion)
        assertEquals(
            listOf(
                "click",
                "clickNode",
                "clickCenter",
                "longClick",
                "longClickNode",
                "longClickCenter",
                "back",
                "swipe",
                "none",
            ),
            GKD_ACTIONS.map { it.key },
        )
        assertEquals(9, GKD_ACTIONS.size)
        assertEquals("仅匹配（不动作）", GKD_ACTIONS.last().label)

        assertEquals(
            listOf("=", "^=", "\$=", "^= + \$=", "*=", "~="),
            GKD_TEXT_MATCH_FORMS.map { it.operator },
        )
        assertEquals(6, GKD_TEXT_MATCH_FORMS.size)
        assertEquals(5, GKD_TEXT_MATCH_FORMS.count { it.fastQuerySupported })
        assertFalse(GKD_TEXT_MATCH_FORMS.first { it.operator == "~=" }.fastQuerySupported)
        assertTrue(GKD_TEXT_MATCH_FORMS.filter { it.operator != "~=" }.all { it.fastQuerySupported })

        assertEquals(
            listOf(
                "=", "!=", ">", ">=", "<", "<=", "^=", "!^=", "*=", "!*=",
                "\$=", "!\$=", "~=", "!~=",
            ),
            GKD_ATTRIBUTE_OPERATORS.map { it.operator },
        )
        assertEquals(14, GKD_ATTRIBUTE_OPERATORS.size)
        assertEquals("不匹配正则", GKD_ATTRIBUTE_OPERATORS.last().label)

        assertEquals(GKD_CAPABILITIES_META, GkdCapabilitiesData.meta)
        assertEquals(GKD_ACTIONS, GkdCapabilitiesData.actions)
        assertEquals(GKD_TEXT_MATCH_FORMS, GkdCapabilitiesData.textMatchForms)
        assertEquals(GKD_ATTRIBUTE_OPERATORS, GkdCapabilitiesData.attributeOperators)
    }

    @Test
    fun announcementValidationParsesValidPayloadsAndRejectsMalformedJson() {
        val validNotice = """
            {
              "id": "20261220-1",
              "enabled": true,
              "title": "欢迎使用",
              "content": "第一行\n第二行 https://github.com/jjjj31/gkd-rule-studio",
              "type": "notice",
              "forced": true,
              "updatedAt": "2026-12-20",
              "actionUrl": "https://example.com",
              "actionText": "查看教程",
              "unknownField": {"ignored": true}
            }
        """.trimIndent()
        val parsed = parseAnnouncement(validNotice)
        assertNotNull(parsed)
        parsed!!
        assertEquals("20261220-1", parsed.id)
        assertTrue(parsed.enabled)
        assertEquals("欢迎使用", parsed.title)
        assertEquals("notice", parsed.type)
        assertTrue(parsed.forced)
        assertEquals("2026-12-20", parsed.updatedAt)
        assertEquals("https://example.com", parsed.actionUrl)
        assertEquals("查看教程", parsed.actionText)
        assertFalse(parsed.isUpdate)

        val validUpdate = Announcement(
            id = "update-1",
            enabled = true,
            title = "新版本",
            content = "修复若干问题",
            type = ANNOUNCEMENT_TYPE_UPDATE,
            forced = false,
            versionName = "0.2.9",
            versionCode = 209,
            apkUrl = "https://example.com/app.apk",
            mirrors = listOf("https://mirror.example.com/app.apk"),
            sha256 = "abc123",
        )
        val roundTrip = parseAnnouncement(encodeAnnouncement(validUpdate))
        assertEquals(validUpdate, roundTrip)
        assertTrue(roundTrip!!.isUpdate)
        val manifest = announcementToUpdateManifest(roundTrip)
        assertEquals(209, manifest.versionCode)
        assertEquals("0.2.9", manifest.versionName)
        assertEquals("https://example.com/app.apk", manifest.apkUrl)
        assertEquals(listOf("https://mirror.example.com/app.apk"), manifest.mirrors)
        assertEquals("abc123", manifest.sha256)
        assertEquals("修复若干问题", manifest.notes)

        assertNull(parseAnnouncement(null))
        assertNull(parseAnnouncement(""))
        assertNull(parseAnnouncement("{broken"))
        assertNull(parseAnnouncement("[]"))
        assertNull(parseAnnouncement("""{"id":"","enabled":true,"title":"t","content":"c","type":"notice"}"""))
        assertNull(parseAnnouncement("""{"id":"a","title":"t","content":"c","type":"notice"}"""))
        assertNull(parseAnnouncement("""{"id":"a","enabled":"true","title":"t","content":"c","type":"notice"}"""))
        assertNull(parseAnnouncement("""{"id":"a","enabled":true,"title":1,"content":"c","type":"notice"}"""))
        assertNull(parseAnnouncement("""{"id":"a","enabled":true,"title":"t","content":null,"type":"notice"}"""))
        assertNull(parseAnnouncement("""{"id":"a","enabled":true,"title":"t","content":"c","type":"other"}"""))
        assertNull(parseAnnouncement("""{"id":"a","enabled":true,"title":"t","content":"c"}"""))

        assertFalse(validateAnnouncement(null))
        assertFalse(validateAnnouncement(Announcement(id = " ", title = "t", content = "c")))
        assertFalse(validateAnnouncement(Announcement(id = "a", title = "t", content = "c", type = "unknown")))
        assertTrue(validateAnnouncement(Announcement(id = "a", title = "t", content = "c")))
    }

    @Test
    fun announcementReadStateCacheAndForcedRulesFollowOfflineBehavior() {
        val prefs = FakeSharedPreferences()
        val store = AnnouncementStore(prefs)
        assertNull(store.getStoredLastReadId())
        assertNull(store.getCachedAnnouncement())

        val cached = Announcement(
            id = "cached-1",
            enabled = true,
            title = "离线缓存",
            content = "缓存正文",
        )
        store.setStoredLastReadId("cached-1")
        store.setCachedAnnouncement(cached)
        assertEquals("cached-1", store.getStoredLastReadId())
        assertEquals(cached, store.getCachedAnnouncement())
        assertEquals("cached-1", prefs.getString(ANNOUNCEMENT_STORAGE_KEY_LAST_READ, null))
        assertTrue(prefs.getString(ANNOUNCEMENT_STORAGE_KEY_CACHED, null)!!.contains("离线缓存"))

        val notice = Announcement(id = "notice-1", enabled = true, title = "公告", content = "正文")
        val disabled = notice.copy(id = "disabled", enabled = false)
        val forced = notice.copy(id = "forced-1", forced = true)

        assertFalse(shouldShowAnnouncement(null, null))
        assertFalse(shouldShowAnnouncement(disabled, null))
        assertTrue(shouldShowAnnouncement(notice, null))
        assertFalse(shouldShowAnnouncement(notice, "notice-1"))
        assertTrue(shouldShowAnnouncement(notice, "other-id"))
        assertTrue(shouldShowAnnouncement(forced, "forced-1"))
        assertTrue(shouldShowAnnouncement(forced, null))

        assertFalse(hasUnreadAnnouncement(null, null))
        assertFalse(hasUnreadAnnouncement(disabled, null))
        assertTrue(hasUnreadAnnouncement(notice, null))
        assertTrue(hasUnreadAnnouncement(forced, "other-id"))
        assertFalse(hasUnreadAnnouncement(forced, "forced-1"))
    }

    @Test
    fun announcementTextLinksSplitIntoTextAndUrlTokens() {
        val content = "查看 https://a.example/path 和 https://b.example/q?x=1 获取详情"
        val tokens = parseTextWithLinks(content)
        val urls = tokens.mapNotNull { it.url }
        assertEquals(
            listOf("https://a.example/path", "https://b.example/q?x=1"),
            urls,
        )
        assertEquals(content, tokens.joinToString("") { it.text })
        assertTrue(parseTextWithLinks("").isEmpty())
        assertTrue(parseTextWithLinks("纯文本无链接").single().url == null)
    }

    @Test
    fun announcementServiceRacesEndpointsCachesWinnerAndFallsBackOffline() = runTest {
        val prefs = FakeSharedPreferences()
        val store = AnnouncementStore(prefs)
        val requested = Collections.synchronizedList(mutableListOf<String>())

        fun payload(id: String) = """
            {"id":"$id","enabled":true,"title":"标题-$id","content":"正文","type":"notice"}
        """.trimIndent()

        val fetcher = object : AnnouncementFetcher {
            override suspend fun fetch(url: String, timeoutMs: Long): String? {
                requested.add(url)
                return when {
                    url.startsWith("https://bad") -> throw IllegalStateException("offline")
                    url.startsWith("https://invalid") -> "{not-json"
                    url.startsWith("https://slow") -> {
                        delay(2_000)
                        payload("slow")
                    }
                    url.startsWith("https://good") -> {
                        delay(20)
                        payload("good")
                    }
                    else -> null
                }
            }
        }

        val service = AnnouncementService(
            store = store,
            endpoints = listOf("https://bad/a", "https://invalid/b", "https://slow/c", "https://good/d"),
            fetcher = fetcher,
            clock = { 1234L },
        )
        val result = service.fetchAnnouncement()
        assertNotNull(result)
        assertEquals("good", result!!.id)
        assertEquals("good", store.getCachedAnnouncement()?.id)
        assertTrue(requested.all { it.contains("_t=1234") })
        assertEquals(4, requested.size)

        val defaults = DEFAULT_ANNOUNCEMENT_ENDPOINTS
        assertEquals(4, defaults.size)
        assertEquals(
            "https://raw.githubusercontent.com/jjjj31/gkd-rule-studio/main/announcement.json",
            defaults.first(),
        )
        assertEquals("https://feedback.kmttjnm.me/api/announcement", defaults.last())
        assertEquals(2500L, ANNOUNCEMENT_DEFAULT_TIMEOUT_MS)
    }

    @Test
    fun announcementServiceFallsBackToCacheWhenAllEndpointsFailOrHang() = runTest {
        val prefs = FakeSharedPreferences()
        val store = AnnouncementStore(prefs)
        val cached = Announcement(
            id = "cached-offline",
            enabled = true,
            title = "离线缓存",
            content = "上次成功拉取的公告",
        )
        store.setCachedAnnouncement(cached)

        val failingFetcher = object : AnnouncementFetcher {
            override suspend fun fetch(url: String, timeoutMs: Long): String? =
                throw IllegalStateException("network down")
        }
        val failingService = AnnouncementService(
            store = store,
            endpoints = listOf("https://a", "https://b"),
            fetcher = failingFetcher,
        )
        assertEquals("cached-offline", failingService.fetchAnnouncement()?.id)

        val hangingFetcher = object : AnnouncementFetcher {
            override suspend fun fetch(url: String, timeoutMs: Long): String? {
                delay(60_000)
                return """{"id":"late","enabled":true,"title":"迟到的公告","content":"正文","type":"notice"}"""
            }
        }
        val hangingService = AnnouncementService(
            store = store,
            endpoints = listOf("https://hang-a", "https://hang-b"),
            fetcher = hangingFetcher,
        )
        val timedOut = hangingService.fetchAnnouncement(timeoutMs = 100)
        assertEquals("cached-offline", timedOut?.id)
        assertEquals("cached-offline", store.getCachedAnnouncement()?.id)
    }

    @Test
    fun nativeDebugLoggerRingBufferTruncatesAndRedactsSavedApiKeys() {
        val skKey = "sk-live-verysecretkey1234567890"
        val customKey = "custom-literal-api-key-A1B2C3"
        NativeDebugLogger.registerSecretProvider { listOf(customKey) }

        for (index in 0 until 350) {
            NativeDebugLogger.log(
                category = "ai",
                action = "action-$index",
                detail = "Authorization: Bearer $skKey apiKey=$customKey index=$index",
                secrets = listOf(skKey, customKey),
            )
        }
        assertEquals(NativeDebugLogger.MAX_GLOBAL_ENTRIES, NativeDebugLogger.globalCount())
        val globals = NativeDebugLogger.globalSnapshot()
        assertEquals(300, globals.size)
        assertEquals("action-50", globals.first().action)
        assertEquals("action-349", globals.last().action)
        assertFalse(globals.joinToString("\n") { it.detail.orEmpty() }.contains(skKey))
        assertFalse(globals.joinToString("\n") { it.detail.orEmpty() }.contains(customKey))

        for (index in 0 until 130) {
            NativeDebugLogger.logAi("generate:line-$index key=$customKey sk=$skKey", listOf(skKey, customKey))
        }
        assertEquals(NativeDebugLogger.MAX_AI_ENTRIES, NativeDebugLogger.aiCount())
        val aiEntries = NativeDebugLogger.aiSnapshot()
        assertEquals(100, aiEntries.size)
        assertTrue(aiEntries.first().line.contains("generate:line-30"))
        assertFalse(aiEntries.any { it.line.contains(customKey) || it.line.contains(skKey) })

        val report = NativeDebugLogger.exportReport()
        assertTrue(report.contains("# GKD Rule Studio Debug Report"))
        assertTrue(report.contains("action-349"))
        assertTrue(report.contains("generate:line-129"))
        assertTrue(report.contains("[REDACTED]"))
        assertFalse(report.contains(skKey))
        assertFalse(report.contains(customKey))

        val aiLog = NativeDebugLogger.exportAiLog()
        assertTrue(aiLog.contains("generate:line-129"))
        assertFalse(aiLog.contains(skKey))
        assertFalse(aiLog.contains(customKey))

        NativeDebugLogger.clearGlobal()
        assertEquals(0, NativeDebugLogger.globalCount())
        assertEquals(100, NativeDebugLogger.aiCount())
        NativeDebugLogger.clearAi()
        assertEquals(0, NativeDebugLogger.aiCount())
        NativeDebugLogger.clearAll()
        assertEquals(0, NativeDebugLogger.globalCount())
        assertEquals(0, NativeDebugLogger.aiCount())
    }

    @Test
    fun nativeDebugLoggerCollectsApiKeysFromSharedPrefsAndRedactsOnExport() {
        val prefs = FakeSharedPreferences()
        val profileKey = "saved-profile-key-12345678"
        val legacyKey = "saved-legacy-key-87654321"
        prefs.edit()
            .putString(
                AI_PROFILES_STORAGE_KEY,
                """{"activeId":"p1","profiles":[{"id":"p1","name":"主力","config":{"apiKey":"$profileKey"}}]}""",
            )
            .putString(AI_CONFIG_STORAGE_KEY, """{"apiKey":"$legacyKey"}""")
            .apply()

        val collected = collectSavedApiKeys(prefs)
        assertTrue(collected.contains(profileKey))
        assertTrue(collected.contains(legacyKey))

        NativeDebugLogger.log(
            category = "network",
            action = "connect:ok",
            detail = "profile=$profileKey legacy=$legacyKey",
        )
        NativeDebugLogger.logAi("request:raw $profileKey $legacyKey")
        val report = NativeDebugLogger.exportReport(collected)
        assertFalse(report.contains(profileKey))
        assertFalse(report.contains(legacyKey))
        val aiLog = NativeDebugLogger.exportAiLog(collected)
        assertFalse(aiLog.contains(profileKey))
        assertFalse(aiLog.contains(legacyKey))

        NativeDebugLogger.registerSecretProvider { collectSavedApiKeys(prefs) }
        NativeDebugLogger.log("ai", "generate:start", "key=$profileKey")
        val autoRedacted = NativeDebugLogger.exportReport()
        assertFalse(autoRedacted.contains(profileKey))
        assertFalse(autoRedacted.contains(legacyKey))
    }

    @Test
    fun nativeDebugLoggerIsThreadSafeUnderConcurrentWrites() {
        val threads = 6
        val perThread = 60
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        repeat(threads) { threadIndex ->
            pool.execute {
                try {
                    start.await(5, TimeUnit.SECONDS)
                    repeat(perThread) { item ->
                        NativeDebugLogger.log(
                            category = "pick",
                            action = "t$threadIndex-$item",
                            detail = "node=#$item",
                        )
                        NativeDebugLogger.logAi("ai-$threadIndex-$item")
                    }
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(NativeDebugLogger.MAX_GLOBAL_ENTRIES, NativeDebugLogger.globalCount())
        assertEquals(NativeDebugLogger.MAX_AI_ENTRIES, NativeDebugLogger.aiCount())
    }

    @Test
    fun supportAuthorDialogConstantsAndDouyinFallbackCopy() {
        assertEquals("https://github.com/jjjj31/gkd-rule-studio", SUPPORT_GITHUB_URL)
        assertEquals("ooo35194", SUPPORT_DOUYIN_ID)
        assertEquals("com.ss.android.ugc.aweme", SUPPORT_DOUYIN_PACKAGE)
        assertEquals("snssdk1128://search?keyword=ooo35194", SUPPORT_DOUYIN_SEARCH_URI)
        assertEquals("com.gkdrulebuilder.android", ABOUT_PACKAGE_ID)
        assertEquals("SATA-2.0", ABOUT_LICENSE)
        assertEquals("GKD Rule Studio", ABOUT_APP_NAME)

        var copyCount = 0
        val messages = mutableListOf<String>()
        val failed = launchDouyinOrFallback(
            tryOpenDouyin = { false },
            copyDouyinId = { copyCount += 1 },
            onFallbackMessage = { messages.add(it) },
        )
        assertFalse(failed)
        assertEquals(1, copyCount)
        assertTrue(messages.single().contains(SUPPORT_DOUYIN_ID))

        var thrownCopy = 0
        val thrownMessages = mutableListOf<String>()
        val thrown = launchDouyinOrFallback(
            tryOpenDouyin = { throw IllegalStateException("no douyin") },
            copyDouyinId = { thrownCopy += 1 },
            onFallbackMessage = { thrownMessages.add(it) },
        )
        assertFalse(thrown)
        assertEquals(1, thrownCopy)
        assertTrue(thrownMessages.single().contains(SUPPORT_DOUYIN_ID))

        var successCopy = 0
        val successMessages = mutableListOf<String>()
        val opened = launchDouyinOrFallback(
            tryOpenDouyin = { true },
            copyDouyinId = { successCopy += 1 },
            onFallbackMessage = { successMessages.add(it) },
        )
        assertTrue(opened)
        assertEquals(0, successCopy)
        assertTrue(successMessages.isEmpty())
    }
}

private class FakeSharedPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()

    override fun getString(key: String?, defValue: String?): String? =
        @Suppress("UNCHECKED_CAST")
        (values[key] as? String) ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST")
        (values[key] as? MutableSet<String>) ?: defValues

    override fun getInt(key: String?, defValue: Int): Int =
        (values[key] as? Int) ?: defValue

    override fun getLong(key: String?, defValue: Long): Long =
        (values[key] as? Long) ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float =
        (values[key] as? Float) ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        (values[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakeEditor(values)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

private class FakeEditor(private val values: MutableMap<String, Any?>) : SharedPreferences.Editor {
    private val pending = mutableMapOf<String, Any?>()
    private val removals = mutableSetOf<String>()
    private var clearRequested = false

    override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
        if (key != null) pending[key] = value
    }

    override fun putStringSet(
        key: String?,
        values: MutableSet<String>?,
    ): SharedPreferences.Editor = apply {
        if (key != null) pending[key] = values
    }

    override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
        if (key != null) pending[key] = value
    }

    override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
        if (key != null) pending[key] = value
    }

    override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
        if (key != null) pending[key] = value
    }

    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
        if (key != null) pending[key] = value
    }

    override fun remove(key: String?): SharedPreferences.Editor = apply {
        if (key != null) removals.add(key)
    }

    override fun clear(): SharedPreferences.Editor = apply {
        clearRequested = true
    }

    override fun commit(): Boolean {
        apply()
        return true
    }

    override fun apply() {
        if (clearRequested) values.clear()
        removals.forEach { values.remove(it) }
        pending.forEach { (key, value) ->
            if (value == null) values.remove(key) else values[key] = value
        }
    }
}
