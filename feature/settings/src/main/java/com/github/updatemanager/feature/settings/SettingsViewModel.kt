package com.github.updatemanager.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.VersionComparator
import com.github.updatemanager.core.apk.VersionExtractor
import com.github.updatemanager.core.download.CachedDownloadFile
import com.github.updatemanager.core.download.DownloadManager
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.BackgroundCheckTrigger
import com.github.updatemanager.core.model.AssetRule
import com.github.updatemanager.core.model.LogEntry
import com.github.updatemanager.core.model.MirrorConfig
import com.github.updatemanager.core.model.MirrorHealth
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.MirrorProbeResult
import com.github.updatemanager.core.model.MirrorSettings
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.core.model.TranslatorConfig
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.network.MirrorRouter
import com.github.updatemanager.core.network.MirrorSpeedTester
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.BackupManager
import com.github.updatemanager.core.storage.CachedTranslationItem
import com.github.updatemanager.core.storage.LogStore
import com.github.updatemanager.core.storage.ReleaseCacheRepository
import com.github.updatemanager.core.storage.SecureStore
import com.github.updatemanager.core.storage.SettingsStore
import com.github.updatemanager.core.storage.TranslationCacheRepository
import com.github.updatemanager.core.storage.db.AppDatabase
import com.github.updatemanager.core.translate.OfflinePluginClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val theme: ThemeConfig = ThemeConfig.default(),
    val mirrorSettings: MirrorSettings = MirrorSettings(),
    val translator: TranslatorConfig = TranslatorConfig(),
    val includePrereleaseDefault: Boolean = false,
    val backgroundCheckEnabled: Boolean = true,
    val autoCheckHours: Int = 6,
    val offlinePluginInstalled: Boolean = false,
    val offlinePluginLabel: String = "",
    val offlinePluginVersion: String = "",
    val rules: List<AssetRule> = emptyList(),
    val hasPat: Boolean = false,
    val patHint: String = "",
    val hasAzureKey: Boolean = false,
    val azureKeyHint: String = "",
    val hasGoogleKey: Boolean = false,
    val googleKeyHint: String = "",
    val hasCustomKey: Boolean = false,
    val customKeyHint: String = "",
    val mirrorHealth: Map<String, MirrorHealth> = emptyMap(),
    val testingMirrors: Boolean = false,
    val mirrorProbeResults: List<MirrorProbeResult> = emptyList(),
    val downloadDirUri: String? = null,
    val translationCacheCount: Int = 0,
    val translationCacheItems: List<CachedTranslationItem> = emptyList(),
    val releaseCacheCount: Int = 0,
    val releaseCacheBytes: Long = 0L,
    val downloadHistoryCount: Int = 0,
    val signatureCount: Int = 0,
    val skippedCount: Int = 0,
    val downloadFiles: List<CachedDownloadFile> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val logFileBytes: Long = 0L,
    val backupExport: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val appVersionName: String = "",
    val selfUpdateChecking: Boolean = false,
    val selfUpdateResult: String? = null,
    val selfUpdateHasNew: Boolean = false,
)

private data class SettingsCore(
    val theme: ThemeConfig,
    val mirrors: MirrorSettings,
    val translator: TranslatorConfig,
    val includePrereleaseDefault: Boolean,
)

class SettingsViewModel(
    private val settingsStore: SettingsStore,
    private val secureStore: SecureStore,
    private val mirrorRouter: MirrorRouter,
    private val backupManager: BackupManager,
    private val db: AppDatabase,
    private val downloadManager: DownloadManager,
    private val logStore: LogStore,
    private val offlinePluginClient: OfflinePluginClient,
    private val github: GithubRepository,
    private val appVersionName: String = "",
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState(appVersionName = appVersionName))
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val releaseCache = ReleaseCacheRepository(db)
    private val translationCache = TranslationCacheRepository(db)
    private val assetRuleRepo = AssetRuleRepository(db)
    private val speedTester = MirrorSpeedTester.create()

    init {
        viewModelScope.launch {
            combine(
                settingsStore.themeConfig,
                settingsStore.mirrorSettings,
                settingsStore.translatorConfig,
                settingsStore.includePrereleaseDefault,
            ) { theme, mirrors, translator, includePre ->
                SettingsCore(theme, mirrors, translator, includePre)
            }.collect { core ->
                _state.update {
                    it.copy(
                        theme = core.theme,
                        mirrorSettings = core.mirrors,
                        translator = core.translator,
                        includePrereleaseDefault = core.includePrereleaseDefault,
                    )
                }
            }
        }
        viewModelScope.launch {
            mirrorRouter.health.collect { health ->
                _state.update { it.copy(mirrorHealth = health) }
            }
        }
        viewModelScope.launch {
            settingsStore.downloadDirUri.collect { uri ->
                _state.update { it.copy(downloadDirUri = uri) }
            }
        }
        viewModelScope.launch {
            AppLogger.logs.collect { logs ->
                _state.update { it.copy(logs = logs) }
            }
        }
        viewModelScope.launch {
            settingsStore.backgroundCheckEnabled.collect { enabled ->
                _state.update { it.copy(backgroundCheckEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settingsStore.autoCheckHours.collect { hours ->
                _state.update { it.copy(autoCheckHours = hours) }
            }
        }
        viewModelScope.launch {
            assetRuleRepo.observeRules().collect { rules ->
                _state.update { it.copy(rules = rules) }
            }
        }
        refreshSecrets()
        refreshCacheStats()
        refreshPluginStatus()
    }

    private fun refreshSecrets() {
        val pat = secureStore.getString(SecureStore.KEY_PAT)
        val azure = secureStore.getString(SecureStore.KEY_AZURE_KEY)
        val google = secureStore.getString(SecureStore.KEY_GOOGLE_KEY)
        val custom = secureStore.getString(SecureStore.KEY_CUSTOM_API_KEY)
        _state.update {
            it.copy(
                hasPat = !pat.isNullOrBlank(),
                patHint = maskHint(pat),
                hasAzureKey = !azure.isNullOrBlank(),
                azureKeyHint = maskHint(azure),
                hasGoogleKey = !google.isNullOrBlank(),
                googleKeyHint = maskHint(google),
                hasCustomKey = !custom.isNullOrBlank(),
                customKeyHint = maskHint(custom),
            )
        }
    }

    private fun maskHint(secret: String?): String =
        if (secret.isNullOrBlank()) "未设置" else "已加密保存（尾号 ${secret.takeLast(4)}）"

    // region 主题

    fun selectPreset(presetId: String) {
        viewModelScope.launch {
            settingsStore.setThemeConfig(ThemeConfig.preset(presetId))
        }
    }

    fun updateTheme(transform: (ThemeConfig) -> ThemeConfig) {
        viewModelScope.launch {
            settingsStore.setThemeConfig(transform(_state.value.theme))
        }
    }

    // endregion

    // region 密钥

    fun savePat(token: String) {
        val value = token.trim()
        if (value.isNotEmpty() && !value.startsWith("ghp_") && !value.startsWith("github_pat_")) {
            _state.update { it.copy(message = "PAT 通常以 ghp_ 或 github_pat_ 开头，请确认粘贴完整") }
        }
        secureStore.putString(SecureStore.KEY_PAT, value.ifBlank { null })
        refreshSecrets()
        AppLogger.info("Auth", if (value.isBlank()) "已清除 PAT，恢复匿名访问" else "PAT 已更新并加密保存")
        _state.update { it.copy(message = if (value.isBlank()) "已清除 PAT，将使用匿名访问" else "PAT 已加密保存") }
    }

    fun clearPat() = savePat("")

    fun saveAzureKey(key: String) {
        secureStore.putString(SecureStore.KEY_AZURE_KEY, key.trim().ifBlank { null })
        refreshSecrets()
        AppLogger.info("Translate", if (key.isBlank()) "已清除 Azure Key" else "Azure Key 已更新")
        _state.update { it.copy(message = "Azure Key 已更新") }
    }

    fun saveCustomKey(key: String) {
        secureStore.putString(SecureStore.KEY_CUSTOM_API_KEY, key.trim().ifBlank { null })
        refreshSecrets()
        AppLogger.info("Translate", if (key.isBlank()) "已清除自定义端点 Key" else "自定义端点 Key 已更新")
        _state.update { it.copy(message = "自定义端点 Key 已更新") }
    }

    fun refreshPluginStatus() {
        viewModelScope.launch {
            val info = runCatching { offlinePluginClient.findPlugin() }.getOrNull()
            _state.update {
                it.copy(
                    offlinePluginInstalled = info != null,
                    offlinePluginLabel = info?.label.orEmpty(),
                    offlinePluginVersion = info?.versionName.orEmpty(),
                )
            }
            AppLogger.info(
                "Translate",
                if (info != null) "已检测到离线翻译插件" else "未安装离线翻译插件",
                info?.let { "${it.label} ${it.versionName}（${it.packageName}）" } ?: "主应用将继续使用在线/内置占位引擎",
            )
        }
    }

    fun saveGoogleKey(key: String) {
        secureStore.putString(SecureStore.KEY_GOOGLE_KEY, key.trim().ifBlank { null })
        refreshSecrets()
        AppLogger.info("Translate", if (key.isBlank()) "已清除 Google Key" else "Google Key 已更新")
        _state.update { it.copy(message = "Google 翻译 API Key 已更新") }
    }

    fun setDownloadDir(uri: String?) {
        viewModelScope.launch {
            settingsStore.setDownloadDirUri(uri?.takeIf { it.isNotBlank() })
            _state.update { it.copy(message = if (uri.isNullOrBlank()) "已恢复默认下载目录" else "自定义下载目录已保存，新下载的文件会保存到该目录") }
        }
    }

    // endregion

    // region 翻译与策略

    fun updateTranslator(transform: (TranslatorConfig) -> TranslatorConfig) {
        viewModelScope.launch {
            settingsStore.setTranslatorConfig(transform(_state.value.translator))
        }
    }

    fun setIncludePrereleaseDefault(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setIncludePrereleaseDefault(enabled)
        }
    }

    fun setBackgroundCheckEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setBackgroundCheckEnabled(enabled)
            AppLogger.info("Settings", if (enabled) "已开启后台定时检查" else "已关闭后台定时检查")
        }
    }

    fun setAutoCheckHours(hours: Int) {
        viewModelScope.launch {
            settingsStore.setAutoCheckHours(hours)
            AppLogger.info("Settings", "后台检查间隔调整为 ${hours.coerceIn(1, 168)} 小时")
        }
    }

    /** 立即投递一次后台检查任务（用于验证 WorkManager + 通知链路，不影响周期调度）。 */
    fun runBackgroundCheckNow() {
        if (BackgroundCheckTrigger.trigger()) {
            _state.update { it.copy(message = "已提交后台检查任务，稍后查看通知或运行日志") }
        } else {
            AppLogger.error("Worker", "提交后台检查任务失败：触发点未注册")
            _state.update { it.copy(message = "提交失败：后台检查组件未初始化") }
        }
    }

    // endregion

    // region Asset 匹配规则

    /** 校验并保存一条自定义 Asset 匹配规则；正则无效时提示并返回 false。 */
    fun saveAssetRule(label: String, repoPattern: String, assetPattern: String, excludePattern: String): Boolean {
        val repoP = repoPattern.trim().ifBlank { ".*" }
        val assetP = assetPattern.trim()
        val excludeP = excludePattern.trim()
        val valid = runCatching {
            Regex(repoP)
            if (assetP.isNotBlank()) Regex(assetP)
            if (excludeP.isNotBlank()) Regex(excludeP)
        }.isSuccess
        if (!valid) {
            _state.update { it.copy(message = "正则表达式无效，请检查仓库/文件名/排除正则") }
            return false
        }
        viewModelScope.launch {
            assetRuleRepo.save(
                AssetRule(
                    id = "",
                    label = label.trim().ifBlank { "自定义规则" },
                    repoPattern = repoP,
                    assetPattern = assetP,
                    excludePattern = excludeP,
                ),
            )
            AppLogger.info("Settings", "新增 Asset 匹配规则", "repo=$repoP, asset=${assetP.ifBlank { "默认 .apk" }}")
            _state.update { it.copy(message = "已保存 Asset 匹配规则") }
        }
        return true
    }

    fun deleteAssetRule(id: String) {
        viewModelScope.launch {
            runCatching { assetRuleRepo.delete(id) }
            AppLogger.info("Settings", "删除 Asset 匹配规则", "id=$id")
            _state.update { it.copy(message = "已删除规则") }
        }
    }

    // endregion

    // region 镜像

    fun addMirror(kind: MirrorKind, name: String, template: String): Boolean {
        val trimmedName = name.trim()
        val trimmedTemplate = template.trim()
        if (trimmedName.isEmpty() || trimmedTemplate.isEmpty()) {
            _state.update { it.copy(message = "请填写镜像名称与 URL 模板") }
            return false
        }
        if (!trimmedTemplate.startsWith("http://") && !trimmedTemplate.startsWith("https://")) {
            _state.update { it.copy(message = "URL 模板需以 http:// 或 https:// 开头") }
            return false
        }
        val normalized = if (trimmedTemplate.contains("{url}")) trimmedTemplate else trimmedTemplate.trimEnd('/') + "/{url}"
        val current = _state.value.mirrorSettings
        val newMirror = MirrorConfig(
            id = "${kind.name.lowercase()}-custom-${System.currentTimeMillis()}",
            name = trimmedName,
            kind = kind,
            template = normalized,
            enabled = true,
            priority = 100 + current.mirrors.count { it.kind == kind },
        )
        saveMirrors(current.copy(mirrors = current.mirrors + newMirror))
        _state.update { it.copy(message = "已添加镜像「$trimmedName」") }
        return true
    }

    fun toggleMirror(id: String) {
        val current = _state.value.mirrorSettings
        saveMirrors(current.copy(mirrors = current.mirrors.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }))
    }

    fun removeMirror(id: String) {
        val current = _state.value.mirrorSettings
        saveMirrors(current.copy(mirrors = current.mirrors.filterNot { it.id == id }))
    }

    private fun saveMirrors(settings: MirrorSettings) {
        viewModelScope.launch {
            settingsStore.setMirrorSettings(settings)
            mirrorRouter.updateSettings(settings)
        }
    }

    fun resetMirrorHealth() {
        mirrorRouter.resetHealth()
        _state.update { it.copy(message = "镜像健康度已重置") }
    }

    /**
     * 对 API / 网页 / 资产三类端点分别测速（官方 + 所有启用镜像并行探测），
     * 然后按实测延迟重排镜像优先级，并逐类决定官方是否优先。
     */
    fun testMirrors() {
        if (_state.value.testingMirrors) return
        viewModelScope.launch {
            _state.update { it.copy(testingMirrors = true, message = null) }
            try {
                val current = _state.value.mirrorSettings
                val results = mutableListOf<MirrorProbeResult>()
                for (kind in MirrorKind.entries) {
                    val probeUrl = MirrorSpeedTester.probeUrl(kind)
                    val endpoints = mirrorRouter.allEndpoints(kind, probeUrl)
                    results += speedTester.probe(kind, endpoints)
                }
                val officialFirstByKind = current.officialFirstByKind.toMutableMap()
                var updatedMirrors = current.mirrors
                for (kind in MirrorKind.entries) {
                    val kindResults = results.filter { it.kind == kind }
                    val official = kindResults.firstOrNull { it.mirrorId == MirrorRouter.OFFICIAL_ID }
                    val mirrorResults = kindResults
                        .filter { it.mirrorId != MirrorRouter.OFFICIAL_ID }
                        .sortedWith(
                            compareBy<MirrorProbeResult> { if (it.success) 0 else 1 }
                                .thenBy { it.latencyMs ?: Long.MAX_VALUE },
                        )
                    val fastestMirror = mirrorResults.firstOrNull { it.success }
                    val officialFastest = official?.success == true &&
                        (fastestMirror == null || (official.latencyMs ?: Long.MAX_VALUE) <= (fastestMirror.latencyMs ?: Long.MAX_VALUE))
                    officialFirstByKind[kind] = officialFastest
                    mirrorResults.forEachIndexed { index, result ->
                        updatedMirrors = updatedMirrors.map { mirror ->
                            if (mirror.id == result.mirrorId) mirror.copy(priority = 10 * (index + 1)) else mirror
                        }
                    }
                }
                val updated = current.copy(
                    mirrors = updatedMirrors,
                    officialFirstByKind = officialFirstByKind,
                )
                saveMirrors(updated)
                AppLogger.info(
                    "Mirror",
                    "镜像测速完成并自动排序",
                    MirrorKind.entries.joinToString("；") { kind ->
                        val list = results.filter { it.kind == kind }.sortedWith(
                            compareBy<MirrorProbeResult> { if (it.success) 0 else 1 }.thenBy { it.latencyMs ?: Long.MAX_VALUE },
                        )
                        val best = list.firstOrNull()
                        "$kind 最快=${best?.mirrorName ?: "-"}(${best?.latencyMs ?: "失败"}ms)，官方优先=${officialFirstByKind[kind]}"
                    },
                )
                _state.update {
                    it.copy(
                        testingMirrors = false,
                        mirrorProbeResults = results,
                        message = "测速完成：已按实测延迟自动选择最快镜像",
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.error("Mirror", "镜像测速失败", e)
                _state.update { it.copy(testingMirrors = false, message = "测速失败：${e.message ?: "网络异常"}") }
            }
        }
    }

    // endregion

    // region 数据与备份

    fun exportBackup() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val json = runCatching { backupManager.exportJson() }.getOrNull()
            AppLogger.info("Backup", if (json == null) "导出备份失败" else "已导出 JSON 备份（${json.length} 字符）")
            _state.update {
                it.copy(
                    busy = false,
                    backupExport = json,
                    message = if (json == null) "导出失败" else null,
                )
            }
        }
    }

    fun dismissExport() = _state.update { it.copy(backupExport = null) }

    fun importBackup(text: String) {
        if (text.isBlank()) {
            _state.update { it.copy(message = "请粘贴备份 JSON") }
            return
        }
        viewModelScope.launch {
            val result = backupManager.importJson(text)
            AppLogger.info("Backup", "导入 JSON 备份", "${if (result.success) "成功" else "失败"}：${result.message}")
            refreshCacheStats()
            _state.update { it.copy(message = result.message) }
        }
    }

    fun importObtainium(text: String) {
        if (text.isBlank()) {
            _state.update { it.copy(message = "请粘贴 Obtainium 配置 JSON") }
            return
        }
        viewModelScope.launch {
            val count = runCatching { assetRuleRepo.importObtainium(text) }.getOrElse { -1 }
            AppLogger.info("Backup", "导入 Obtainium 配置", "识别规则 $count 条")
            _state.update { it.copy(message = if (count < 0) "导入失败：配置格式无法识别" else "已导入 $count 条 Obtainium 规则") }
        }
    }

    /** 检查本应用自身在 GitHub 仓库的最新 Release，与当前安装的 versionName 对比。 */
    fun checkSelfUpdate() {
        if (_state.value.selfUpdateChecking) return
        viewModelScope.launch {
            _state.update { it.copy(selfUpdateChecking = true, selfUpdateResult = null, selfUpdateHasNew = false) }
            try {
                val ref = RepoRef(SELF_OWNER, SELF_REPO)
                val releases = github.getReleases(ref, forceRefresh = true)
                val target = releases.firstOrNull { !it.draft }
                if (target == null) {
                    AppLogger.info("Update", "自身更新检查：仓库暂无 Release", "repo=${ref.fullName}")
                    _state.update { it.copy(selfUpdateChecking = false, selfUpdateResult = "仓库还没有发布 Release（当前版本 $appVersionName）") }
                    return@launch
                }
                val targetVersion = VersionExtractor.fromRelease(target.tagName, target.name)
                val newer = targetVersion != null && appVersionName.isNotBlank() &&
                    VersionComparator.compareVersions(targetVersion, appVersionName) > 0
                val message = if (newer) {
                    "发现新版本 ${targetVersion ?: target.tagName}（当前 $appVersionName）：${target.displayTitle}"
                } else {
                    "已是最新版本 $appVersionName（仓库最新 ${targetVersion ?: target.tagName}）"
                }
                AppLogger.info("Update", "自身更新检查完成", "newer=$newer，$message")
                _state.update {
                    it.copy(
                        selfUpdateChecking = false,
                        selfUpdateResult = message,
                        selfUpdateHasNew = newer,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.warn("Update", "自身更新检查失败", e.message)
                _state.update { it.copy(selfUpdateChecking = false, selfUpdateResult = "检查失败：${e.message ?: "网络异常"}") }
            }
        }
    }

    // region 缓存管理与日志

    fun refreshCacheStats() {
        viewModelScope.launch {
            val tCount = runCatching { translationCache.count() }.getOrDefault(0)
            val tItems = runCatching { translationCache.recent(50) }.getOrDefault(emptyList())
            val rCount = runCatching { releaseCache.count() }.getOrDefault(0)
            val rBytes = runCatching { releaseCache.sizeBytes() }.getOrDefault(0L)
            val history = runCatching { db.downloadDao().count() }.getOrDefault(0)
            val signatures = runCatching { db.signatureDao().count() }.getOrDefault(0)
            val skippedCount = runCatching { db.skippedDao().getAll().size }.getOrDefault(0)
            val files = runCatching { downloadManager.listCachedFiles() }.getOrDefault(emptyList())
            val logBytes = runCatching { logStore.fileBytes() }.getOrDefault(0L)
            _state.update {
                it.copy(
                    translationCacheCount = tCount,
                    translationCacheItems = tItems,
                    releaseCacheCount = rCount,
                    releaseCacheBytes = rBytes,
                    downloadHistoryCount = history,
                    signatureCount = signatures,
                    skippedCount = skippedCount,
                    downloadFiles = files,
                    logFileBytes = logBytes,
                )
            }
        }
    }

    fun clearReleaseCache() {
        viewModelScope.launch {
            runCatching { releaseCache.clear() }
            AppLogger.info("Cache", "已清空 Release 缓存")
            refreshCacheStats()
            _state.update { it.copy(message = "已清空 Release 缓存") }
        }
    }

    fun clearTranslationCache() {
        viewModelScope.launch {
            runCatching { translationCache.clear() }
            AppLogger.info("Cache", "已清空译文缓存")
            refreshCacheStats()
            _state.update { it.copy(message = "已清空译文缓存，下次翻译将重新联网请求") }
        }
    }

    fun deleteTranslationCacheItem(hash: String, language: String) {
        viewModelScope.launch {
            runCatching { translationCache.deleteContent(hash, language) }
            refreshCacheStats()
            _state.update { it.copy(message = "已删除该条译文缓存") }
        }
    }

    fun deleteDownloadFile(path: String) {
        val deleted = runCatching { downloadManager.deleteCachedFile(path) }.getOrDefault(false)
        refreshCacheStats()
        _state.update { it.copy(message = if (deleted) "已删除缓存文件" else "无法删除：文件正在下载或不存在") }
    }

    fun clearDownloadFiles() {
        val count = runCatching { downloadManager.clearCachedFiles() }.getOrDefault(0)
        refreshCacheStats()
        _state.update { it.copy(message = "已清理 $count 个下载缓存文件") }
    }

    fun clearDownloadHistory() {
        viewModelScope.launch {
            runCatching { db.downloadDao().clear() }
            AppLogger.info("Cache", "已清空下载历史")
            refreshCacheStats()
            _state.update { it.copy(message = "已清空下载历史") }
        }
    }

    fun clearSignatures() {
        viewModelScope.launch {
            runCatching { db.signatureDao().clear() }
            AppLogger.warn("Cache", "已清空签名指纹库（签名信任链将重新建立）")
            refreshCacheStats()
            _state.update { it.copy(message = "已清空签名指纹库，首次安装会重新记录签名") }
        }
    }

    fun clearSkippedVersions() {
        viewModelScope.launch {
            runCatching { db.skippedDao().clear() }
            AppLogger.info("Cache", "已清空跳过版本记录")
            refreshCacheStats()
            _state.update { it.copy(message = "已清空跳过版本记录，下次检查会重新提示这些版本") }
        }
    }

    fun clearLogs() {
        runCatching { logStore.clear() }
        refreshCacheStats()
        _state.update { it.copy(message = "日志已清空") }
    }

    fun exportLogsText(): String = runCatching { logStore.exportText() }.getOrDefault("")

    /** 一键清理缓存：Release 缓存、译文缓存、下载目录文件与下载历史（保留签名指纹库与日志）。 */
    fun clearCaches() {
        viewModelScope.launch {
            val removedFiles = runCatching { downloadManager.clearCachedFiles() }.getOrDefault(0)
            runCatching {
                releaseCache.clear()
                translationCache.clear()
                db.downloadDao().clear()
            }
            AppLogger.info("Cache", "一键清理缓存完成", "删除下载文件 $removedFiles 个，并清空 Release/译文缓存与下载历史")
            refreshCacheStats()
            _state.update { it.copy(message = "已清空 Release 缓存、译文缓存、下载文件与下载历史") }
        }
    }

    // endregion

    fun dismissMessage() = _state.update { it.copy(message = null) }

    companion object {
        const val SELF_OWNER = "JiongCube"
        const val SELF_REPO = "Android-Git-Updater"
        const val SELF_REPO_FULL_NAME = "JiongCube/Android-Git-Updater"
    }
}
