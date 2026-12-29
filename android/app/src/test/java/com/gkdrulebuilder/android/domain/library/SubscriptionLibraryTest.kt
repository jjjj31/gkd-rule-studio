package com.gkdrulebuilder.android.domain.library

import com.gkdrulebuilder.android.domain.flow.parseJson5Value
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionLibraryTest {

    private fun failureMessage(block: () -> Unit): String {
        try {
            block()
        } catch (e: Exception) {
            return e.message.orEmpty()
        }
        throw AssertionError("Expected an exception")
    }

    private fun sourceFrom(url: String, text: String): LibrarySource = LibrarySource(
        url = normalizeSubscriptionUrl(url),
        refreshedAt = 100L,
        subscription = parseLibrarySubscription(text),
    )

    private fun sampleSource(
        url: String = "https://example.com/a.json5",
        name: String = "淘宝",
        version: Int = 1,
        subscriptionId: Int = 123,
        subscriptionName: String = "来源 A",
    ): LibrarySource = sourceFrom(
        url,
        """
        {
          id: $subscriptionId, name: '$subscriptionName', version: $version, author: '作者',
          apps: [{
            id: 'com.taobao', name: '$name',
            groups: [{
              key: 7, name: '关闭弹窗', desc: '两步操作', enable: false,
              actionCdKey: 10, actionMaximumKey: 30, matchTime: 12000,
              snapshotUrls: ['https://example.com/snapshot'], customField: { retained: true },
              rules: [
                { key: 10, matches: '[text="关闭"]', actionMaximum: 2 },
                { key: 30, preKeys: 10, anyMatches: ['[text="确认"]'], actionCdKey: 10, actionMaximumKey: 30 },
              ],
            }],
          }],
        }
        """.trimIndent(),
    )

    private fun sampleSelection(): LibrarySelection {
        val source = sampleSource()
        return selectLibraryGroup(source, source.subscription.apps.single(), 0)
    }

    private fun sampleRecord(selection: LibrarySelection = sampleSelection()): LibraryImportRecord =
        LibraryImportRecord(
            id = selection.id,
            sourceUrl = selection.sourceUrl,
            subscriptionId = selection.subscriptionId,
            subscriptionName = selection.subscriptionName,
            version = selection.version,
            app = selection.app,
            importedAt = 123L,
            deviceOrigin = "http://device:8888",
            targetPackage = OFFICIAL_GKD_PACKAGE_ID,
            submittedApp = prepareLibraryAppend(selection),
            complete = true,
        )

    @Test
    fun normalizeSubscriptionUrlAcceptsAndNormalizesHttpLinks() {
        assertEquals(
            "https://example.com/a.json5",
            normalizeSubscriptionUrl(" https://EXAMPLE.com:443/a.json5#part "),
        )
        assertEquals("https://example.com/", normalizeSubscriptionUrl("https://example.com"))
        assertEquals("https://example.com/?x=1", normalizeSubscriptionUrl("https://example.com?x=1#frag"))
        assertEquals("http://example.com/", normalizeSubscriptionUrl("HTTP://Example.COM:80"))
        assertEquals("https://example.com:8443/a", normalizeSubscriptionUrl("https://example.com:8443/a"))
        assertEquals(
            "https://github.com/a/b/raw/main/a.json5",
            normalizeSubscriptionUrl("https://github.com/a/b/raw/main/a.json5"),
        )
        assertEquals(
            "https://raw.githubusercontent.com/a/b/main/a.json5",
            normalizeSubscriptionUrl("https://raw.githubusercontent.com/a/b/main/a.json5"),
        )
    }

    @Test
    fun normalizeSubscriptionUrlRejectsInvalidAndWebpageLinks() {
        assertTrue(failureMessage { normalizeSubscriptionUrl("") }.contains("HTTP(S)"))
        assertTrue(failureMessage { normalizeSubscriptionUrl("not a url") }.contains("HTTP(S)"))
        assertTrue(failureMessage { normalizeSubscriptionUrl("javascript:alert(1)") }.contains("登录凭据"))
        assertTrue(failureMessage { normalizeSubscriptionUrl("file:///a") }.contains("登录凭据"))
        assertTrue(
            failureMessage { normalizeSubscriptionUrl("https://user:secret@example.com/a") }
                .contains("登录凭据"),
        )
        assertTrue(
            failureMessage { normalizeSubscriptionUrl("https://github.com/a/b/blob/main/a.json5") }
                .contains("GitHub 网页"),
        )
        assertTrue(failureMessage { normalizeSubscriptionUrl("https://example.com:99999/a") }.contains("HTTP(S)"))
    }

    @Test
    fun parseLibrarySubscriptionSupportsJson5CommentsAndTrailingCommas() {
        val subscription = parseLibrarySubscription(
            """
            // 注释
            {
              id: 0x7B, name: '来源 A', version: 2, author: '作者', customTop: { keep: true },
              apps: [
                { id: 'com.taobao', name: '淘宝', extra: 1, groups: [ { key: 1, name: '关闭', rules: 'A', }, ], },
              ],
            }
            """.trimIndent(),
        )
        assertEquals(123L, subscription.id)
        assertEquals("来源 A", subscription.name)
        assertEquals(2L, subscription.version)
        assertEquals("作者", subscription.author)
        assertEquals(1, subscription.apps.size)
        val app = subscription.apps.single()
        assertEquals("com.taobao", app.id)
        assertEquals("淘宝", app.name)
        assertEquals(1, app.groups.size)
        val group = app.groups.single() as JsonObject
        assertEquals("关闭", (group["name"] as JsonPrimitive).content)
        val customTop = subscription.raw["customTop"] as JsonObject
        assertTrue((customTop["keep"] as JsonPrimitive).content == "true")

        val emptyApps = parseLibrarySubscription("{ id: 0, name: '空来源', version: 1 }")
        assertTrue(emptyApps.apps.isEmpty())
        assertEquals("[]", emptyApps.raw["apps"].toString())
    }

    @Test
    fun parseLibrarySubscriptionRejectsMalformedSources() {
        assertTrue(failureMessage { parseLibrarySubscription("  <!doctype html>") }.contains("网页"))
        assertTrue(failureMessage { parseLibrarySubscription("not json") }.contains("JSON/JSON5"))
        assertTrue(failureMessage { parseLibrarySubscription("{name:'x'}") }.contains("id"))
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: -1, name: 'x', version: 1 }") }.contains("id"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1.5, name: 'x', version: 1 }") }.contains("id"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1, name: '  ', version: 1 }") }.contains("id"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1, name: 'x', version: 1, apps: {} }") }
                .contains("apps 必须是数组"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1, name: 'x', version: 1, author: 2 }") }
                .contains("author 必须是文字"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1, name: 'x', version: 1, apps: [{ id: 'a' }] }") }
                .contains("groups"),
        )
        assertTrue(
            failureMessage {
                parseLibrarySubscription(
                    "{ id: 1, name: 'x', version: 1, apps: [{ id: 'a', name: 5, groups: [] }] }",
                )
            }.contains("name 必须是文字"),
        )
        assertTrue(
            failureMessage {
                parseLibrarySubscription(
                    "{ id: 1, name: 'x', version: 1, apps: [{ id: 'a', groups: [] }, { id: 'a', groups: [] }] }",
                )
            }.contains("重复应用包名"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1, name: 'x', version: 1, custom: NaN }") }
                .contains("非有限"),
        )
        assertTrue(
            failureMessage { parseLibrarySubscription("{ id: 1, name: 'x', version: 1, custom: Infinity }") }
                .contains("非有限"),
        )
    }

    @Test
    fun searchLibraryAppsAggregatesByPackageAndMatchesNamesOrPackage() {
        val a = sampleSource(url = "https://example.com/a.json5", name = "淘宝")
        val b = sampleSource(url = "https://example.com/b.json5", name = "Taobao")
        val other = sourceFrom(
            "https://example.com/c.json5",
            """
            {
              id: 9, name: '其他', version: 1,
              apps: [{ id: 'com.other.taobao', name: '淘宝国际', groups: [
                { key: 1, name: 'A', rules: 'A' }, { key: 2, name: 'B', rules: 'B' },
              ] }],
            }
            """.trimIndent(),
        )

        val results = searchLibraryApps(listOf(a, b, other), "  TAOBAO  ")
        assertEquals(2, results.size)
        val taobao = results.first { it.id == "com.taobao" }
        assertEquals("淘宝", taobao.name)
        assertEquals(2, taobao.sourceCount)
        assertEquals(2, taobao.groupCount)
        assertEquals(setOf("淘宝", "Taobao"), taobao.names)
        assertTrue(results.any { it.id == "com.other.taobao" })

        assertEquals(
            listOf("com.other.taobao"),
            searchLibraryApps(listOf(a, other), "COM.OTHER").map { it.id },
        )
        assertEquals(2, searchLibraryApps(listOf(a, b, other), "淘").size)
    }

    @Test
    fun searchLibraryAppsPrefersExactNameMatchAndFallsBackToPackageId() {
        val x = sourceFrom(
            "https://example.com/x.json5",
            "{ id: 1, name: 'X', version: 1, apps: [{ id: 'com.x', name: 'Taobao', groups: [] }] }",
        )
        val y = sourceFrom(
            "https://example.com/y.json5",
            "{ id: 2, name: 'Y', version: 1, apps: [{ id: 'com.z', name: 'Taobao 特价', groups: [] }] }",
        )
        assertEquals(
            listOf("com.x", "com.z"),
            searchLibraryApps(listOf(y, x), "Taobao").map { it.id },
        )

        val noName = sourceFrom(
            "https://example.com/n.json5",
            "{ id: 3, name: 'N', version: 1, apps: [{ id: 'com.noname', groups: [] }] }",
        )
        val fallback = searchLibraryApps(listOf(noName), "noname").single()
        assertEquals("com.noname", fallback.name)
    }

    @Test
    fun inspectLibraryGroupAcceptsShorthandObjectAndArrayRules() {
        val shapes = listOf(
            "\"[text='关闭']\"" to 1,
            "{ anyMatches: \"[text='关闭']\" }" to 1,
            "[\"[text='关闭']\", \"[text='取消']\"]" to 2,
            "[{ matches: \"[text='关闭']\" }]" to 1,
        )
        shapes.forEachIndexed { index, (rules, ruleCount) ->
            val raw = parseJson5Value("{ key: $index, name: '关闭', rules: $rules }")
            val inspected = inspectLibraryGroup(raw)
            assertNull("expected valid rules for $rules: ${inspected.error}", inspected.error)
            assertNotNull(inspected.group)
            assertEquals("关闭", inspected.name)
            assertEquals(ruleCount, inspected.group!!.rules.size)
        }
    }

    @Test
    fun inspectLibraryGroupNormalizesRulesAndPreservesRawFields() {
        val raw = parseJson5Value(
            """
            {
              key: 7, name: '关闭弹窗', desc: '两步操作', enable: false,
              actionCdKey: 10, actionMaximumKey: 30, matchTime: 12000,
              snapshotUrls: ['https://example.com/s'], customField: { retained: true },
              rules: [
                { key: 10, matches: '[text="关闭"]', actionMaximum: 2 },
                { key: 30, preKeys: 10, anyMatches: ['[text="确认"]'], actionCdKey: 10, actionMaximumKey: 30 },
              ],
            }
            """.trimIndent(),
        )
        val inspected = inspectLibraryGroup(raw)
        assertNull(inspected.error)
        val group = inspected.group!!
        assertEquals(7, group.key)
        assertEquals("关闭弹窗", group.name)
        assertEquals("两步操作", group.desc)
        assertEquals(false, group.enable)
        assertEquals(2, group.rules.size)
        assertEquals(10, group.rules[0].raw.libraryInt("key"))
        assertEquals(10, group.rules[1].raw.libraryInt("actionCdKey"))
        val customField = group.raw["customField"] as JsonObject
        assertTrue((customField["retained"] as JsonPrimitive).content == "true")
        assertEquals(12000, group.raw.libraryInt("matchTime"))
    }

    @Test
    fun inspectLibraryGroupReportsReadableErrors() {
        data class Case(val raw: String, val expected: String, val name: String = "依赖组")

        val validRules = "[{ key: 1, matches: 'A' }]"
        val cases = listOf(
            Case(
                "{ key: 1, name: '依赖组', rules: [{ matches: 'A', preKeys: [999, 999, 7] }] }",
                "规则引用缺失（key：999、7）",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ key: 1, matches: 'A' }, { key: 1, matches: 'B' }] }",
                "规则 key 重复：1",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: $validRules, actionCdKey: 'wrong' }",
                "actionCdKey 必须是整数",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: $validRules, actionCdKey: [1] }",
                "actionCdKey 必须是整数",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ key: 1, matches: 'A', actionCdKey: [1] }] }",
                "actionCdKey 必须是整数",
            ),
            Case("{ key: 1, name: '依赖组', enable: 'yes', rules: $validRules }", "enable 必须是布尔值"),
            Case("{ key: 1, name: '依赖组', desc: 1, rules: $validRules }", "desc 必须是文字"),
            Case("{ key: 1, name: '依赖组' }", "规则组缺少 rules"),
            Case("{ key: 1, name: '依赖组', rules: [] }", "规则组没有规则"),
            Case("{ key: 1, name: '依赖组', rules: [{ matches: '  ' }] }", "matches 必须是选择器文字或数组"),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ action: 'click' }] }",
                "规则缺少 matches 或 anyMatches",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ matches: ['A', ''] }] }",
                "matches 必须是选择器文字或数组",
            ),
            Case("{ key: 1, name: '依赖组', rules: [{ key: '1', matches: 'A' }] }", "规则 key 必须是整数"),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ matches: 'A', preKeys: 'x' }] }",
                "规则引用必须是整数或整数数组",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ matches: 'A', actionCdKey: 2 }] }",
                "规则引用缺失（key：2）",
            ),
            Case(
                "{ key: 1, name: '依赖组', rules: [{ matches: 'A', actionMaximumKey: 3 }] }",
                "规则引用缺失（key：3）",
            ),
            Case("{ name: '无 key', rules: $validRules }", "规则组缺少有效的 key 或名称", "无 key"),
            Case("{ key: 1, name: '   ', rules: $validRules }", "规则组缺少有效的 key 或名称", "   "),
            Case(
                "{ key: 1, name: '依赖组', rules: $validRules, scopeKeys: [1, 1] }",
                "",
            ),
        )
        for (case in cases) {
            val result = inspectLibraryGroup(parseJson5Value(case.raw))
            if (case.expected.isEmpty()) {
                assertNotNull("expected valid group for ${case.raw}", result.group)
            } else {
                assertNull("expected error for ${case.raw}", result.group)
                assertTrue(
                    "${case.raw} -> ${result.error}",
                    result.error.orEmpty().contains(case.expected),
                )
            }
            assertEquals(case.name, result.name)
        }

        val externalScope = inspectLibraryGroup(
            parseJson5Value("{ key: 1, name: '依赖组', scopeKeys: [2], rules: $validRules }"),
        )
        assertTrue(externalScope.error.orEmpty().contains("依赖其他规则组（key：2）"))

        val notObject = inspectLibraryGroup(parseJson5Value("'not a group'"))
        assertEquals("无法识别的规则组", notObject.name)
        assertNotNull(notObject.error)
        assertNull(inspectLibraryGroup(null).group)
        assertEquals("无法识别的规则组", inspectLibraryGroup(null).name)
    }

    @Test
    fun selectLibraryGroupProducesIsolatedCopyAndStringifiesJson5() {
        val source = sampleSource()
        val originalBefore = source.subscription.raw.toString()
        val selection = selectLibraryGroup(source, source.subscription.apps.single(), 0)
        assertEquals("[\"https://example.com/a.json5\",\"com.taobao\",7]", selection.id)
        assertEquals("https://example.com/a.json5", selection.sourceUrl)
        assertEquals(123L, selection.subscriptionId)
        assertEquals("来源 A", selection.subscriptionName)
        assertEquals(1L, selection.version)
        assertEquals("淘宝", selection.app.name)
        assertEquals(1, selection.app.groups.size)
        assertEquals(2, selection.app.groups[0].rules.size)
        assertEquals(originalBefore, source.subscription.raw.toString())

        val text = stringifyLibrarySelection(selection)
        assertTrue(text.startsWith("// "))
        assertTrue(text.substringBefore('\n').contains("来源 A"))
        assertTrue(text.substringBefore('\n').contains("https://example.com/a.json5"))

        val parsed = parseJson5Value(text)
        assertEquals(selection.app.toRawJson(), parsed)
        val parsedGroup = ((parsed as JsonObject)["groups"] as JsonArray)[0] as JsonObject
        val customField = parsedGroup["customField"] as JsonObject
        assertTrue((customField["retained"] as JsonPrimitive).content == "true")
        val actionCdKey = parsedGroup["actionCdKey"] as JsonPrimitive
        assertFalse(actionCdKey.isString)
        assertEquals("10", actionCdKey.content)
        val secondRule = (parsedGroup["rules"] as JsonArray)[1] as JsonObject
        val preKeys = secondRule["preKeys"] as JsonPrimitive
        assertFalse(preKeys.isString)
        assertEquals("10", preKeys.content)
        val actionMaximumKey = secondRule["actionMaximumKey"] as JsonPrimitive
        assertFalse(actionMaximumKey.isString)
        assertEquals("30", actionMaximumKey.content)
    }

    @Test
    fun stringifyLibrarySelectionKeepsUnicodeLineSeparatorsInsideComment() {
        val source = sampleSource(subscriptionName = "来源\u2028后续\u2029文字")
        val selection = selectLibraryGroup(source, source.subscription.apps.single(), 0)
        val text = stringifyLibrarySelection(selection)
        val commentLine = text.substringBefore('\n')
        assertFalse(commentLine.contains('\u2028'))
        assertFalse(commentLine.contains('\u2029'))
        assertEquals(selection.app.raw, parseJson5Value(text))
    }

    @Test
    fun selectLibraryGroupRejectsDuplicateGroupKeysInSameApp() {
        val source = sourceFrom(
            "https://example.com/dup.json5",
            """
            {
              id: 1, name: '来源', version: 1,
              apps: [{ id: 'com.a', groups: [
                { key: 1, name: 'A', rules: 'A' },
                { key: 1, name: 'B', rules: 'B' },
              ] }],
            }
            """.trimIndent(),
        )
        val app = source.subscription.apps.single()
        assertTrue(failureMessage { selectLibraryGroup(source, app, 0) }.contains("重复"))
        assertTrue(failureMessage { selectLibraryGroup(source, app, 5) }.contains("规则组"))
    }

    @Test
    fun selectLibraryGroupFallsBackToPackageIdForMissingName() {
        val source = sourceFrom(
            "https://example.com/noname.json5",
            "{ id: 5, name: '来源', version: 3, apps: [{ id: 'com.noname', groups: [{ key: 2, name: '组', rules: 'A' }] }] }",
        )
        val selection = selectLibraryGroup(source, source.subscription.apps.single(), 0)
        assertEquals("com.noname", selection.app.name)
        val draft = prepareLibraryAppRuleDraft(selection)
        assertEquals("com.noname", draft.name)
    }

    @Test
    fun libraryContentKeyIsStableAcrossKeyOrderAndSensitiveToParameters() {
        val selection = sampleSelection()
        val reorderedRaw = JsonObject(
            linkedMapOf(
                "groups" to selection.app.raw["groups"]!!,
                "name" to selection.app.raw["name"]!!,
                "id" to selection.app.raw["id"]!!,
            ),
        )
        val reordered = selection.copy(app = selection.app.copy(raw = reorderedRaw))
        assertEquals(libraryContentKey(selection), libraryContentKey(reordered))

        val changedGroupRaw = JsonObject(
            LinkedHashMap(selection.app.groups[0].raw).apply { put("matchTime", JsonPrimitive(999)) },
        )
        val changedRaw = JsonObject(
            LinkedHashMap(selection.app.raw).apply { put("groups", JsonArray(listOf(changedGroupRaw))) },
        )
        val changed = selection.copy(
            app = selection.app.copy(
                groups = listOf(selection.app.groups[0].copy(raw = changedGroupRaw)),
                raw = changedRaw,
            ),
        )
        assertFalse(libraryContentKey(changed) == libraryContentKey(selection))

        val record = sampleRecord(selection)
        assertEquals(libraryContentKey(selection), libraryContentKey(record))

        val otherSource = selection.copy(
            id = "[\"https://example.com/b.json5\",\"com.taobao\",7]",
            sourceUrl = "https://example.com/b.json5",
        )
        assertFalse(libraryContentKey(otherSource) == libraryContentKey(selection))
    }

    @Test
    fun prepareLibraryAppRuleDraftMapsFullGroupForImportAndTesting() {
        val selection = sampleSelection()
        val draft = prepareLibraryAppRuleDraft(selection)
        assertEquals("com.taobao", draft.id)
        assertEquals("淘宝", draft.name)
        val group = draft.groups.single()
        assertEquals(7, group.key)
        assertEquals("关闭弹窗", group.name)
        assertEquals("两步操作", group.desc)
        assertEquals(false, group.enable)
        assertEquals(12000, group.matchTime)
        assertEquals("10", group.actionCdKey)
        assertEquals("30", group.actionMaximumKey)
        assertEquals(listOf("https://example.com/snapshot"), group.snapshotUrls)
        assertEquals(2, group.rules.size)

        val first = group.rules[0]
        assertEquals(10, first.key)
        assertEquals(listOf("[text=\"关闭\"]"), first.matches)
        assertEquals(2, first.actionMaximum)

        val second = group.rules[1]
        assertEquals(30, second.key)
        assertEquals(listOf(10), second.preKeys)
        assertTrue(second.matches.isEmpty())
        assertEquals(listOf("[text=\"确认\"]"), second.anyMatches)
        assertEquals("10", second.actionCdKey)
        assertEquals("30", second.actionMaximumKey)

        assertEquals(selection.app, prepareLibraryAppend(selection))
    }

    @Test
    fun mergeRefreshedLibrarySourceRejectsDifferentIdAndAppliesErrorsPerSource() {
        val first = sampleSource()
        val second = sampleSource(
            url = "https://example.com/b.json5",
            subscriptionId = 456,
            subscriptionName = "来源 B",
        )
        val refreshed = parseLibrarySubscription(
            """
            {
              id: 123, name: '来源 A', version: 2,
              apps: [{ id: 'com.taobao', name: '淘宝', groups: [{ key: 7, name: '关闭弹窗', rules: 'A' }] }],
            }
            """.trimIndent(),
        )
        val merged = mergeRefreshedLibrarySource(listOf(first, second), first.url, refreshed, 500L)
        assertEquals(2, merged.size)
        assertEquals(2L, merged[0].subscription.version)
        assertEquals(500L, merged[0].refreshedAt)
        assertNull(merged[0].error)
        assertEquals(456L, merged[1].subscription.id)

        val third = parseLibrarySubscription("{ id: 789, name: '来源 C', version: 1, apps: [] }")
        val appended = mergeRefreshedLibrarySource(merged, "https://example.com/c.json5", third, 600L)
        assertEquals(3, appended.size)
        assertEquals("https://example.com/c.json5", appended[2].url)

        val differentId = parseLibrarySubscription("{ id: 999, name: '来源 A', version: 2, apps: [] }")
        assertTrue(
            failureMessage { mergeRefreshedLibrarySource(merged, first.url, differentId, 700L) }
                .contains("不同的订阅 id"),
        )

        val errored = withSourceError(merged, first.url, "下载失败：HTTP 503")
        assertEquals("下载失败：HTTP 503", errored[0].error)
        assertEquals(2L, errored[0].subscription.version)
        assertNull(errored[1].error)
    }

    @Test
    fun officialImportTargetMatchesNewAndLegacyPackages() {
        assertTrue(isOfficialGkdImportTarget("li.songe.gkd"))
        assertTrue(isOfficialGkdImportTarget("beta"))
        assertTrue(isOfficialGkdImportTarget("stable"))
        assertFalse(isOfficialGkdImportTarget("debug"))
        assertFalse(isOfficialGkdImportTarget("com.example.fork"))
    }

    private class MemoryStorage(initial: Map<String, String> = emptyMap()) : LibraryStorage {
        val values = LinkedHashMap(initial)
        var failWrites = false

        override fun getItem(key: String): String? = values[key]

        override fun setItem(key: String, value: String) {
            if (failWrites) throw IllegalStateException("quota")
            values[key] = value
        }
    }

    @Test
    fun storeRoundTripsSourcesAndIsolatesDamagedEntries() {
        val storage = MemoryStorage()
        val first = sampleSource()
        val second = sampleSource(
            url = "https://example.com/b.json5",
            name = "Taobao",
            version = 2,
            subscriptionId = 456,
            subscriptionName = "来源 B",
        )
        saveLibrarySources(listOf(first, second), storage)
        val loaded = loadLibrarySources(storage)
        assertNull(loaded.error)
        assertEquals(listOf(first, second), loaded.sources)

        val good = JsonObject(
            linkedMapOf(
                "url" to JsonPrimitive(first.url),
                "refreshedAt" to JsonPrimitive(100L),
                "subscription" to first.subscription.raw,
            ),
        )
        storage.values[LIBRARY_SOURCES_KEY] = JsonArray(listOf(good, JsonPrimitive("bad"))).toString()
        val partial = loadLibrarySources(storage)
        assertEquals(listOf(first), partial.sources)
        assertEquals(LIBRARY_SOURCES_PARTIAL_ERROR, partial.error)

        storage.values[LIBRARY_SOURCES_KEY] = "{not valid"
        val broken = loadLibrarySources(storage)
        assertTrue(broken.sources.isEmpty())
        assertEquals(LIBRARY_SOURCES_LOAD_ERROR, broken.error)

        storage.values[LIBRARY_SOURCES_KEY] = "{\"url\":\"https://example.com/a.json5\"}"
        val notArray = loadLibrarySources(storage)
        assertTrue(notArray.sources.isEmpty())
        assertEquals(LIBRARY_SOURCES_LOAD_ERROR, notArray.error)
    }

    @Test
    fun saveSourcesFailureReportsReadableMessageAndKeepsPreviousCache() {
        val storage = MemoryStorage()
        val first = sampleSource()
        saveLibrarySources(listOf(first), storage)
        val before = storage.values[LIBRARY_SOURCES_KEY]
        storage.failWrites = true
        assertEquals(
            LIBRARY_SOURCES_SAVE_ERROR,
            failureMessage { saveLibrarySources(emptyList(), storage) },
        )
        assertEquals(before, storage.values[LIBRARY_SOURCES_KEY])
    }

    @Test
    fun importsRoundTripAcrossSourceRemovalAndReportSaveErrors() {
        val storage = MemoryStorage()
        val selection = sampleSelection()
        val record = sampleRecord(selection)
        saveLibraryImports(listOf(record), storage)
        val loaded = loadLibraryImports(storage)
        assertNull(loaded.error)
        assertEquals(listOf(record), loaded.records)

        saveLibrarySources(emptyList(), storage)
        assertEquals(listOf(record), loadLibraryImports(storage).records)

        val noComplete = record.copy(complete = null)
        saveLibraryImports(listOf(noComplete), storage)
        assertEquals(listOf(noComplete), loadLibraryImports(storage).records)

        val before = storage.values[LIBRARY_IMPORTS_KEY]
        storage.failWrites = true
        assertEquals(
            LIBRARY_IMPORTS_SAVE_ERROR,
            failureMessage { saveLibraryImports(listOf(record), storage) },
        )
        assertEquals(before, storage.values[LIBRARY_IMPORTS_KEY])
    }

    @Test
    fun malformedSavedRecordsAreRejectedWithoutOverwritingRawStorage() {
        val storage = MemoryStorage()
        val selection = sampleSelection()
        val record = sampleRecord(selection)
        val encoded = parseJson5Value(encodeLibraryImports(listOf(record))) as JsonArray
        val baseRecord = encoded[0] as JsonObject

        fun loadRaw(raw: String): LibraryImportsLoadResult {
            storage.values[LIBRARY_IMPORTS_KEY] = raw
            val result = loadLibraryImports(storage)
            assertEquals(raw, storage.values[LIBRARY_IMPORTS_KEY])
            return result
        }

        val badGroup = JsonObject(
            linkedMapOf(
                "key" to JsonPrimitive(7),
                "name" to JsonPrimitive("关闭弹窗"),
                "rules" to JsonArray(
                    listOf(
                        JsonObject(
                            linkedMapOf(
                                "key" to JsonPrimitive(10),
                                "matches" to JsonPrimitive("A"),
                                "preKeys" to JsonPrimitive(999),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val badApp = JsonObject(
            linkedMapOf(
                "id" to JsonPrimitive("com.taobao"),
                "name" to JsonPrimitive("淘宝"),
                "groups" to JsonArray(listOf(badGroup)),
            ),
        )
        val badGroupRecord = JsonObject(LinkedHashMap(baseRecord).apply { put("app", badApp) })
        val badGroupResult = loadRaw(JsonArray(listOf(badGroupRecord)).toString())
        assertTrue(badGroupResult.records.isEmpty())
        assertEquals(LIBRARY_IMPORTS_LOAD_ERROR, badGroupResult.error)

        val twoGroupsApp = JsonObject(
            linkedMapOf(
                "id" to JsonPrimitive("com.taobao"),
                "name" to JsonPrimitive("淘宝"),
                "groups" to JsonArray(listOf(selection.app.groups[0].raw, selection.app.groups[0].raw)),
            ),
        )
        val twoGroupsRecord = JsonObject(LinkedHashMap(baseRecord).apply { put("submittedApp", twoGroupsApp) })
        assertEquals(
            LIBRARY_IMPORTS_LOAD_ERROR,
            loadRaw(JsonArray(listOf(twoGroupsRecord)).toString()).error,
        )

        val badComplete = JsonObject(LinkedHashMap(baseRecord).apply { put("complete", JsonPrimitive("yes")) })
        assertEquals(
            LIBRARY_IMPORTS_LOAD_ERROR,
            loadRaw(JsonArray(listOf(badComplete)).toString()).error,
        )

        val missingOrigin = JsonObject(LinkedHashMap(baseRecord).apply { remove("deviceOrigin") })
        assertEquals(
            LIBRARY_IMPORTS_LOAD_ERROR,
            loadRaw(JsonArray(listOf(missingOrigin)).toString()).error,
        )

        assertEquals(LIBRARY_IMPORTS_LOAD_ERROR, loadRaw("{not valid").error)
        assertEquals(LIBRARY_IMPORTS_LOAD_ERROR, loadRaw("{}").error)
    }

    @Test
    fun inspectLibraryGroupReportsHasPositionAndLegacyGroupCoordWarningsWithoutMutation() {
        val normal = inspectLibraryGroup(
            parseJson5Value("{ key: 0, name: '普通广告', rules: [{ key: 0, matches: '[vid=\"skip\"]' }] }"),
        )
        assertNotNull(normal.group)
        assertFalse(normal.hasPosition)
        assertEquals(emptyList<String>(), normal.legacyGroupLevelCoordFields)
        assertEquals(emptyList<String>(), normal.compatibilityWarnings)

        val ruleLevel = inspectLibraryGroup(
            parseJson5Value(
                """
                {
                  key: 1, name: '弹窗关闭',
                  rules: [{
                    key: 0,
                    matches: '[vid="popup_card"][visibleToUser=true]',
                    action: 'clickCenter',
                    position: { right: '-width * 0.0563', top: '-height * 0.0571' },
                  }],
                }
                """.trimIndent(),
            ),
        )
        assertNotNull(ruleLevel.group)
        assertTrue(ruleLevel.hasPosition)
        assertEquals(emptyList<String>(), ruleLevel.legacyGroupLevelCoordFields)
        assertEquals(emptyList<String>(), ruleLevel.compatibilityWarnings)

        val legacyRaw = parseJson5Value(
            """
            {
              key: 2, name: '历史组级偏移',
              action: 'clickCenter',
              position: { right: '-width * 0.0563', top: '-height * 0.0571' },
              rules: [
                { key: 0, matches: '[vid="card_a"]' },
                { key: 1, matches: '[vid="card_b"]', position: { left: 'width * 0.2', top: 'height * 0.2' } },
              ],
            }
            """.trimIndent(),
        )
        val rawBefore = legacyRaw.toString()
        val legacy = inspectLibraryGroup(legacyRaw)
        assertNotNull(legacy.group)
        assertTrue(legacy.hasPosition)
        assertEquals(listOf("action", "position"), legacy.legacyGroupLevelCoordFields)
        assertEquals(1, legacy.compatibilityWarnings.size)
        assertTrue(legacy.compatibilityWarnings[0].contains("v1.13.2"))
        assertTrue(legacy.compatibilityWarnings[0].contains("action、position"))
        assertEquals(rawBefore, legacyRaw.toString())
        assertTrue(legacy.group!!.raw.containsKey("position"))

        val invalidPos = inspectLibraryGroup(
            parseJson5Value("{ key: 3, name: '空坐标', rules: [{ key: 0, matches: 'A', position: { left: null, top: null } }] }"),
        )
        assertFalse(invalidPos.hasPosition)
    }

    @Test
    fun migrateLegacyGroupCoordsToRulesSinksWithoutOverwritingAndRemovesGroupKeys() {
        val legacySource = sourceFrom(
            "https://example.com/legacy.json5",
            """
            {
              id: 99, name: '历史订阅', version: 1,
              apps: [{
                id: 'com.demo.legacy', name: 'Legacy',
                groups: [{
                  key: 5, name: '弹窗关闭', matchTime: 10000,
                  action: 'clickCenter',
                  position: { right: '-width * 0.0563', top: '-height * 0.0571' },
                  customMeta: { retained: true },
                  rules: [
                    { key: 0, matches: '[vid="card_default"]' },
                    { key: 1, matches: '[vid="card_override"]', position: { left: 'width * 0.12', top: 'height * 0.18' } },
                    {
                      key: 2, matches: '[vid="card_swipe"]', action: 'swipe',
                      swipeArg: {
                        start: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.72' },
                        end: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.28' },
                        duration: 280,
                      },
                    },
                  ],
                }],
              }],
            }
            """.trimIndent(),
        )
        val selected = selectLibraryGroup(legacySource, legacySource.subscription.apps.single(), 0)
        val originalGroup = selected.app.groups.single()
        val beforeText = originalGroup.raw.toString()

        val migrated = migrateLegacyGroupCoordsToRules(originalGroup)
        assertEquals(beforeText, originalGroup.raw.toString())

        assertFalse(migrated.raw.containsKey("action"))
        assertFalse(migrated.raw.containsKey("position"))
        assertFalse(migrated.raw.containsKey("swipeArg"))
        assertEquals(10000, migrated.raw.libraryInt("matchTime"))
        assertNotNull(migrated.raw["customMeta"])

        val rule0 = migrated.rules[0].raw
        assertEquals("clickCenter", rule0.libraryString("action"))
        assertEquals(
            parseJson5Value("{ right: '-width * 0.0563', top: '-height * 0.0571' }"),
            rule0["position"],
        )

        val rule1 = migrated.rules[1].raw
        assertEquals("clickCenter", rule1.libraryString("action"))
        assertEquals(
            parseJson5Value("{ left: 'width * 0.12', top: 'height * 0.18' }"),
            rule1["position"],
        )

        val rule2 = migrated.rules[2].raw
        assertEquals("swipe", rule2.libraryString("action"))
        assertNotNull(rule2["swipeArg"])
        assertFalse(rule2.containsKey("position"))

        val afterInspect = inspectLibraryGroup(migrated.raw)
        assertNotNull(afterInspect.group)
        assertTrue(afterInspect.hasPosition)
        assertEquals(emptyList<String>(), afterInspect.legacyGroupLevelCoordFields)
        assertEquals(emptyList<String>(), afterInspect.compatibilityWarnings)
    }

    @Test
    fun migrateLegacyGroupCoordsToRulesDoesNotSinkSwipeArgToNonSwipeChildRules() {
        val legacySource = sourceFrom(
            "https://example.com/legacy-swipe.json5",
            """
            {
              id: 100, name: '历史滑动混排订阅', version: 1,
              apps: [{
                id: 'com.demo.legacy.swipe', name: 'LegacySwipe',
                groups: [{
                  key: 6, name: '混合滑动组',
                  action: 'swipe',
                  swipeArg: {
                    start: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.72' },
                    end: { x: 'screenWidth * 0.5', y: 'screenHeight * 0.28' },
                    duration: 280,
                  },
                  rules: [
                    { key: 0, matches: '[vid="swipe_default"]' },
                    { key: 1, matches: '[vid="click_override"]', action: 'clickCenter' },
                    { key: 2, matches: '[vid="back_override"]', action: 'back' },
                  ],
                }],
              }],
            }
            """.trimIndent(),
        )
        val selected = selectLibraryGroup(legacySource, legacySource.subscription.apps.single(), 0)
        val migrated = migrateLegacyGroupCoordsToRules(selected.app.groups.single())

        assertFalse(migrated.raw.containsKey("action"))
        assertFalse(migrated.raw.containsKey("swipeArg"))

        // rule 0 继承 action: "swipe" 后应下沉 swipeArg
        val rule0 = migrated.rules[0].raw
        assertEquals("swipe", rule0.libraryString("action"))
        assertNotNull(rule0["swipeArg"])

        // rule 1/2 显式声明非滑动动作，严禁把组级 swipeArg 下沉过去
        val rule1 = migrated.rules[1].raw
        assertEquals("clickCenter", rule1.libraryString("action"))
        assertFalse(rule1.containsKey("swipeArg"))

        val rule2 = migrated.rules[2].raw
        assertEquals("back", rule2.libraryString("action"))
        assertFalse(rule2.containsKey("swipeArg"))
    }
}
