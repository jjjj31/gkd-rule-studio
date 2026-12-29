package com.gkdrulebuilder.android.nativeui.library

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gkdrulebuilder.android.ThemeBridgeHelper
import com.gkdrulebuilder.android.device.DeviceServiceException
import com.gkdrulebuilder.android.device.LocalRulesAppDraft
import com.gkdrulebuilder.android.domain.flow.InlineAiMode
import com.gkdrulebuilder.android.domain.flow.InlineRuleTestItem
import com.gkdrulebuilder.android.domain.flow.StartOfflineCandidateInput
import com.gkdrulebuilder.android.domain.library.LIBRARY_IMPORTS_SAVE_ERROR
import com.gkdrulebuilder.android.domain.library.LIBRARY_SOURCES_SAVE_ERROR
import com.gkdrulebuilder.android.domain.library.LIBRARY_TEST_CONTROL_KEY
import com.gkdrulebuilder.android.domain.library.LibraryImportRecord
import com.gkdrulebuilder.android.domain.library.LibrarySelection
import com.gkdrulebuilder.android.domain.library.LibrarySource
import com.gkdrulebuilder.android.domain.library.LibraryStorage
import com.gkdrulebuilder.android.domain.library.OFFICIAL_GKD_PACKAGE_ID
import com.gkdrulebuilder.android.domain.library.SubscriptionApp
import com.gkdrulebuilder.android.domain.library.inspectLibraryGroup
import com.gkdrulebuilder.android.domain.library.isOfficialGkdImportTarget
import com.gkdrulebuilder.android.domain.library.libraryContentKey
import com.gkdrulebuilder.android.domain.library.loadLibraryImports
import com.gkdrulebuilder.android.domain.library.loadLibrarySources
import com.gkdrulebuilder.android.domain.library.mergeRefreshedLibrarySource
import com.gkdrulebuilder.android.domain.library.migrateLegacyGroupCoordsToRules
import com.gkdrulebuilder.android.domain.library.normalizeSubscriptionUrl
import com.gkdrulebuilder.android.domain.library.parseLibrarySubscription
import com.gkdrulebuilder.android.domain.library.prepareLibraryAppRuleDraft
import com.gkdrulebuilder.android.domain.library.saveLibraryImports
import com.gkdrulebuilder.android.domain.library.saveLibrarySources
import com.gkdrulebuilder.android.domain.library.stringifyLibrarySelection
import com.gkdrulebuilder.android.domain.library.withSourceError
import com.gkdrulebuilder.android.nativeui.BackDecision
import com.gkdrulebuilder.android.nativeui.StudioAppController
import com.gkdrulebuilder.android.nativeui.StudioConnectionState
import com.gkdrulebuilder.android.nativeui.StudioMessageTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * 规则库 Tab 与「应用规则组详情」子页的页面级控制器。
 * 随 NativeStudioActivity 生命周期持有：只在创建时读一次本地缓存，
 * 列表与详情切换、切 Tab 均不重复拉取订阅。
 */
class LibraryController(
    context: Context,
    private val appController: StudioAppController,
) {
    private val appContext = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences(ThemeBridgeHelper.PREF_FILE_NAME, Context.MODE_PRIVATE)
    private val storage: LibraryStorage = object : LibraryStorage {
        override fun getItem(key: String): String? = prefs.getString(key, null)

        override fun setItem(key: String, value: String) {
            if (!prefs.edit().putString(key, value).commit()) {
                throw IllegalStateException("写入本地缓存失败")
            }
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var sources by mutableStateOf<List<LibrarySource>>(emptyList())
        private set

    var imports by mutableStateOf<List<LibraryImportRecord>>(emptyList())
        private set

    var importsLoadError by mutableStateOf<String?>(null)
        private set

    var linkInput by mutableStateOf("")
        private set

    var linkError by mutableStateOf<String?>(null)
        private set

    var linkErrorTick by mutableStateOf(0)
        private set

    var query by mutableStateOf("")
        private set

    var groupQuery by mutableStateOf("")
        private set

    var activeTask by mutableStateOf<String?>(null)
        private set

    val busy: Boolean
        get() = activeTask != null

    val connected: Boolean
        get() = appController.connectionState is StudioConnectionState.Connected

    init {
        val loadedSources = loadLibrarySources(storage)
        sources = loadedSources.sources
        val loadedImports = loadLibraryImports(storage)
        imports = loadedImports.records
        importsLoadError = loadedImports.error
        val initErrors = listOfNotNull(loadedSources.error, loadedImports.error)
        if (initErrors.isNotEmpty()) {
            appController.showMessage(initErrors.joinToString("；"), StudioMessageTone.ERROR)
        }
    }

    fun updateLinkInput(value: String) {
        linkInput = value
        if (linkError != null) linkError = null
    }

    fun updateQuery(value: String) {
        query = value
    }

    fun updateGroupQuery(value: String) {
        groupQuery = value
    }

    fun openLibraryDetail(appId: String) {
        groupQuery = ""
        appController.openLibraryDetail(appId)
    }

    fun handleBackPress(): BackDecision {
        val decision = appController.handleBackPress()
        if (decision is BackDecision.ReturnToLibraryRoot) groupQuery = ""
        return decision
    }

    /** 从输入框添加或更新一个订阅来源；校验失败保留输入并把焦点移回字段。 */
    fun submitLink() {
        if (busy) return
        val url = try {
            normalizeSubscriptionUrl(linkInput)
        } catch (e: Exception) {
            showLinkError(e.message ?: "请输入完整的 HTTP(S) 订阅文件链接")
            return
        }
        linkError = null
        runTask(TASK_ADD) {
            try {
                val subscription = withContext(Dispatchers.IO) {
                    val text = fetchSubscriptionText(url)
                    parseLibrarySubscription(text)
                }
                val updated = mergeRefreshedLibrarySource(
                    sources = sources,
                    url = url,
                    subscription = subscription,
                    refreshedAt = System.currentTimeMillis(),
                )
                saveLibrarySources(updated, storage)
                sources = updated
                linkInput = ""
                appController.showMessage("订阅已保存", StudioMessageTone.SUCCESS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "下载失败"
                val current = sources
                if (current.any { it.url == url }) {
                    val failed = withSourceError(current, url, message)
                    sources = failed
                    runCatching { saveLibrarySources(failed, storage) }
                }
                showLinkError(message)
            }
        }
    }

    /** 手动刷新一个已保存来源；失败时保留旧内容与版本，只记录错误。 */
    fun refreshSource(source: LibrarySource) {
        if (busy) return
        val url = source.url
        runTask("refresh:$url") {
            try {
                val subscription = withContext(Dispatchers.IO) {
                    val text = fetchSubscriptionText(url)
                    parseLibrarySubscription(text)
                }
                val updated = mergeRefreshedLibrarySource(
                    sources = sources,
                    url = url,
                    subscription = subscription,
                    refreshedAt = System.currentTimeMillis(),
                )
                saveLibrarySources(updated, storage)
                sources = updated
                appController.showMessage("订阅已保存", StudioMessageTone.SUCCESS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "下载失败"
                val failed = withSourceError(sources, url, message)
                sources = failed
                runCatching { saveLibrarySources(failed, storage) }
                appController.showMessage(message, StudioMessageTone.ERROR)
            }
        }
    }

    fun deleteSource(source: LibrarySource) {
        if (busy) return
        val updated = sources.filter { it.url != source.url }
        try {
            saveLibrarySources(updated, storage)
        } catch (e: Exception) {
            appController.showMessage(
                e.message ?: LIBRARY_SOURCES_SAVE_ERROR,
                StudioMessageTone.ERROR,
            )
            return
        }
        sources = updated
        appController.showMessage("来源已删除", StudioMessageTone.SUCCESS)
    }

    /** 将指定规则组中的历史组级 action/position/swipeArg 一键下沉迁移至子规则级并持久化缓存。 */
    fun migrateLegacyGroupToRuleLevel(
        source: LibrarySource,
        appId: String,
        groupIndex: Int,
    ) {
        if (busy || appId.isBlank()) return
        val (updated, changed) = applyLegacyGroupMigrationToSources(
            sources = sources,
            sourceUrl = source.url,
            appId = appId,
            groupIndex = groupIndex,
        )
        if (!changed) {
            appController.showMessage("该规则组无需迁移或结构不支持")
            return
        }
        try {
            saveLibrarySources(updated, storage)
        } catch (e: Exception) {
            appController.showMessage(
                e.message ?: LIBRARY_SOURCES_SAVE_ERROR,
                StudioMessageTone.ERROR,
            )
            return
        }
        sources = updated
        appController.showMessage(
            "已将该规则组的历史组级字段迁移至子规则级",
            StudioMessageTone.SUCCESS,
        )
    }

    fun copyJson5(selection: LibrarySelection) {
        appController.copyToClipboard(stringifyLibrarySelection(selection))
    }

    fun startTest(selection: LibrarySelection) {
        if (busy) return
        if (!connected) {
            appController.showMessage("请先连接 GKD 1.13+ HTTP 服务", StudioMessageTone.ERROR)
            return
        }
        val prepared = prepareLibraryAppRuleDraft(selection)
        val testDraft = prepared.copy(
            groups = prepared.groups.map { group -> group.copy(enable = true) },
        )
        val groupName = selection.app.groups.firstOrNull()?.name ?: selection.app.name
        appController.startOfflineCandidateTest(
            StartOfflineCandidateInput(
                mode = InlineAiMode.SINGLE,
                sourceKey = libraryContentKey(selection),
                title = groupName,
                summary = "${selection.subscriptionName} · v${selection.version}",
                app = testDraft,
                controlKey = LIBRARY_TEST_CONTROL_KEY,
                appName = selection.app.name,
            ),
        )
    }

    fun testItemFor(selection: LibrarySelection): InlineRuleTestItem? {
        val key = libraryContentKey(selection)
        return appController.inlineTestingState.items.firstOrNull { it.sourceKey == key }
    }

    fun importRecordFor(selection: LibrarySelection): LibraryImportRecord? {
        val origin = (appController.connectionState as? StudioConnectionState.Connected)?.origin
            ?: return null
        val content = libraryContentKey(selection)
        val records = imports
        return records.firstOrNull { record ->
            record.deviceOrigin == origin &&
                isOfficialGkdImportTarget(record.targetPackage) &&
                libraryContentKey(record) == content
        }
    }

    fun importToGkd(selection: LibrarySelection) {
        if (busy) return
        val origin = (appController.connectionState as? StudioConnectionState.Connected)?.origin
        if (origin == null) {
            appController.showMessage("请先连接 GKD 1.13+ HTTP 服务", StudioMessageTone.ERROR)
            return
        }
        val loadError = importsLoadError
        if (loadError != null) {
            appController.showMessage(loadError, StudioMessageTone.ERROR)
            return
        }
        if (importRecordFor(selection) != null) {
            appController.showMessage("已导入")
            return
        }
        val contentKey = libraryContentKey(selection)
        runTask("import:${selection.id}") {
            val result = try {
                appController.importAppRuleDraftToGkd(prepareLibraryAppRuleDraft(selection))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: DeviceServiceException) {
                val detail = "${e.error.message}。修正指引：${e.error.hint}"
                appController.showMessage(
                    "$detail。可使用“复制”手动添加；请求中断时请先在 GKD 核对是否已写入。",
                    StudioMessageTone.ERROR,
                )
                return@runTask
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() } ?: "导入请求失败"
                appController.showMessage(
                    "$detail。可使用“复制”手动添加；请求中断时请先在 GKD 核对是否已写入。",
                    StudioMessageTone.ERROR,
                )
                return@runTask
            }

            val addedGroups = result.result.addedGroups
            val addedRules = result.result.addedRules
            val skippedDuplicates = result.result.skippedDuplicates
            if (addedRules == 0) {
                appController.showMessage(
                    "没有新增规则，跳过 $skippedDuplicates 条。请在 GKD 核对；新版追加不会覆盖旧副本。",
                    StudioMessageTone.ERROR,
                )
                return@runTask
            }

            val importedApp = importedSubscriptionApp(result.app, selection)
            val importedRuleCount = importedApp.groups.firstOrNull()?.rules?.size ?: 0
            val complete = addedGroups == 1 &&
                addedRules == importedRuleCount &&
                skippedDuplicates == 0
            val record = LibraryImportRecord(
                id = selection.id,
                sourceUrl = selection.sourceUrl,
                subscriptionId = selection.subscriptionId,
                subscriptionName = selection.subscriptionName,
                version = selection.version,
                app = selection.app,
                importedAt = System.currentTimeMillis(),
                deviceOrigin = origin,
                targetPackage = OFFICIAL_GKD_PACKAGE_ID,
                submittedApp = importedApp,
                complete = complete,
            )
            val updated = imports.filterNot { item ->
                item.deviceOrigin == origin &&
                    isOfficialGkdImportTarget(item.targetPackage) &&
                    libraryContentKey(item) == contentKey
            } + record
            imports = updated
            try {
                saveLibraryImports(updated, storage)
            } catch (e: Exception) {
                appController.showMessage(
                    e.message ?: LIBRARY_IMPORTS_SAVE_ERROR,
                    StudioMessageTone.ERROR,
                )
                return@runTask
            }
            if (!complete) {
                appController.showMessage(
                    "GKD 只写入 $addedGroups 组 / $addedRules 条，跳过 $skippedDuplicates 条；" +
                        "请核对规则完整性，勿盲目再次追加。",
                    StudioMessageTone.ERROR,
                )
                return@runTask
            }
            val renameNote = if (result.renamedGroups.isNotEmpty()) {
                "（同名已自动命名为「${result.renamedGroups.joinToString("、") { it.to }}」）"
            } else {
                ""
            }
            val defaultDisabledNote = if (importedApp.groups.firstOrNull()?.enable == false) {
                " · 默认禁用"
            } else {
                ""
            }
            appController.showMessage(
                "已导入 $addedGroups 组 · $addedRules 条$defaultDisabledNote$renameNote",
                StudioMessageTone.SUCCESS,
            )
        }
    }

    fun close() {
        scope.cancel()
    }

    private fun showLinkError(message: String) {
        linkError = "$message。请检查订阅文件链接后重试。"
        linkErrorTick += 1
    }

    private fun runTask(taskId: String, block: suspend () -> Unit) {
        if (activeTask != null) return
        activeTask = taskId
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Throwable) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "操作失败，请重试"
                appController.showMessage(message, StudioMessageTone.ERROR)
            } finally {
                activeTask = null
            }
        }
    }

    private fun fetchSubscriptionText(url: String): String {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as? HttpURLConnection)
                ?: throw IllegalArgumentException("订阅链接不是 HTTP(S) 链接，请检查后重试")
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            connection.connectTimeout = DOWNLOAD_TIMEOUT_MS
            connection.readTimeout = DOWNLOAD_TIMEOUT_MS
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json, application/json5, text/plain, */*")
            connection.setRequestProperty("Accept-Encoding", "identity")
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IllegalArgumentException("下载失败：HTTP $status")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: SocketTimeoutException) {
            throw IllegalArgumentException("订阅下载超时（15 秒），已保留原缓存，请检查网络后重试")
        } catch (e: UnknownHostException) {
            throw IllegalArgumentException("无法解析订阅域名，请检查链接或网络后重试")
        } catch (e: SSLException) {
            throw IllegalArgumentException("HTTPS 证书校验失败，请检查网络环境或改用可信链接")
        } catch (e: java.net.MalformedURLException) {
            throw IllegalArgumentException("订阅链接格式不正确，请检查后重试")
        } catch (e: java.io.IOException) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: "网络异常，请检查网络后重试"
            throw IllegalArgumentException("下载失败：$detail")
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * 把写入结果还原为可持久化的固定副本。
     * [prepareLibraryAppRuleDraft] 受现有草稿模型约束，把数值型 key 引用转成了字符串；
     * 记录里恢复为整数，保证规则组校验与再次读取保持一致。
     */
    private fun importedSubscriptionApp(
        local: LocalRulesAppDraft,
        selection: LibrarySelection,
    ): SubscriptionApp {
        val normalizedGroups = local.groups.map(::restoreNumericKeyReferences)
        val inspectedGroups = normalizedGroups.mapNotNull { inspectLibraryGroup(it).group }
        val groups = if (inspectedGroups.size == normalizedGroups.size && inspectedGroups.isNotEmpty()) {
            inspectedGroups
        } else {
            selection.app.groups
        }
        val appName = local.name ?: selection.app.name
        val raw = buildJsonObject {
            put("id", local.id)
            put("name", appName)
            put("groups", JsonArray(groups.map { it.raw }))
        }
        return SubscriptionApp(
            id = local.id,
            name = appName,
            groups = groups,
            raw = raw,
        )
    }

    private fun restoreNumericKeyReferences(raw: JsonObject): JsonObject {
        fun restoreFields(obj: JsonObject): JsonObject {
            val map = LinkedHashMap(obj)
            for (field in KEY_REFERENCE_FIELDS) {
                val primitive = obj[field] as? JsonPrimitive ?: continue
                if (primitive is JsonNull || !primitive.isString) continue
                val numeric = primitive.content.toIntOrNull() ?: continue
                map[field] = JsonPrimitive(numeric)
            }
            return JsonObject(map)
        }

        val group = restoreFields(raw)
        val rules = group["rules"] as? JsonArray ?: return group
        val restoredRules = rules.map { item ->
            (item as? JsonObject)?.let(::restoreFields) ?: item
        }
        return JsonObject(LinkedHashMap(group).apply { put("rules", JsonArray(restoredRules)) })
    }

    private companion object {
        const val TASK_ADD = "add"
        const val DOWNLOAD_TIMEOUT_MS = 15_000
        val KEY_REFERENCE_FIELDS = listOf("actionCdKey", "actionMaximumKey")
    }
}

/**
 * 纯函数迁移辅助：把指定来源/应用/规则组中的历史组级 `action`/`position`/`swipeArg`
 * 下沉迁移至未显式覆盖的子规则中，并重建不可变 `LibrarySource` 列表。
 */
internal fun applyLegacyGroupMigrationToSources(
    sources: List<LibrarySource>,
    sourceUrl: String,
    appId: String,
    groupIndex: Int,
): Pair<List<LibrarySource>, Boolean> {
    var changed = false
    val nextSources = sources.map { source ->
        if (source.url != sourceUrl) return@map source
        val nextApps = source.subscription.apps.map { app ->
            if (app.id != appId) return@map app
            val rawGroup = app.groups.getOrNull(groupIndex) ?: return@map app
            val inspected = inspectLibraryGroup(rawGroup)
            val group = inspected.group ?: return@map app
            if (inspected.legacyGroupLevelCoordFields.isEmpty()) return@map app

            val migrated = migrateLegacyGroupCoordsToRules(group)
            val nextGroups = app.groups.mapIndexed { idx, existing ->
                if (idx == groupIndex) migrated.raw else existing
            }
            val nextAppRaw = JsonObject(
                LinkedHashMap(app.raw).apply {
                    put("groups", JsonArray(nextGroups))
                },
            )
            changed = true
            app.copy(groups = nextGroups, raw = nextAppRaw)
        }
        if (!changed) return@map source
        val nextSubRaw = JsonObject(
            LinkedHashMap(source.subscription.raw).apply {
                put("apps", JsonArray(nextApps.map { it.raw }))
            },
        )
        source.copy(
            subscription = source.subscription.copy(
                apps = nextApps,
                raw = nextSubRaw,
            ),
        )
    }
    return nextSources to changed
}
