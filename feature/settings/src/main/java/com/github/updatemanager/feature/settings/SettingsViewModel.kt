package com.github.updatemanager.feature.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.apk.ApkSignatures
import com.github.updatemanager.core.apk.AssetMatcher
import com.github.updatemanager.core.apk.VersionComparator
import com.github.updatemanager.core.apk.VersionExtractor
import com.github.updatemanager.core.download.CachedDownloadFile
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.download.DownloadManager
import com.github.updatemanager.core.download.DownloadRequest
import com.github.updatemanager.core.download.startDownloadNotification
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.BackgroundCheckTrigger
import com.github.updatemanager.core.model.AssetRule
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.LogEntry
import com.github.updatemanager.core.model.MirrorConfig
import com.github.updatemanager.core.model.MirrorHealth
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.MirrorProbeResult
import com.github.updatemanager.core.model.MirrorSettings
import com.github.updatemanager.core.model.ReleaseAsset
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.core.model.TranslatorConfig
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.network.GitHubOAuthClient
import com.github.updatemanager.core.network.MirrorRouter
import com.github.updatemanager.core.network.OAuthPollResult
import com.github.updatemanager.core.network.MirrorSpeedTester
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.BackupManager
import com.github.updatemanager.core.storage.CachedTranslationItem
import com.github.updatemanager.core.storage.LogStore
import com.github.updatemanager.core.storage.ReleaseCacheRepository
import com.github.updatemanager.core.storage.SecureStore
import com.github.updatemanager.core.storage.SettingsStore
import com.github.updatemanager.core.storage.TranslationCacheRepository
import com.github.updatemanager.core.storage.WatchRepository
import com.github.updatemanager.core.storage.db.AppDatabase
import com.github.updatemanager.core.translate.OfflinePluginClient
import com.github.updatemanager.core.translate.OpusModelDownloader
import com.github.updatemanager.core.translate.OpusModelState
import com.github.updatemanager.core.translate.OpusModelStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** OAuth Device Flow 进行中的界面状态。 */
data class OAuthDeviceUi(
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String?,
    val expiresAt: Long,
    val statusText: String,
    val slowPolling: Boolean = false,
)

data class SettingsUiState(
    val theme: ThemeConfig = ThemeConfig.default(),
    val mirrorSettings: MirrorSettings = MirrorSettings(),
    val translator: TranslatorConfig = TranslatorConfig(),
    val includePrereleaseDefault: Boolean = false,
    val backgroundCheckEnabled: Boolean = true,
    val autoCheckHours: Int = 6,
    val shizukuEnabled: Boolean = false,
    val autoUpdateEnabled: Boolean = false,
    val trackedRepoCount: Int = 0,
    val lastCheckAt: Long = 0L,
    val wifiOnlyDownload: Boolean = false,
    val quietHoursEnabled: Boolean = false,
    val quietStartHour: Int = 22,
    val quietEndHour: Int = 8,
    val offlinePluginInstalled: Boolean = false,
    val offlinePluginLabel: String = "",
    val offlinePluginVersion: String = "",
    val opusModel: OpusModelState = OpusModelState(),
    val rules: List<AssetRule> = emptyList(),
    val hasPat: Boolean = false,
    val patHint: String = "",
    val hasOAuth: Boolean = false,
    val oauthHint: String = "",
    val oauthClientId: String = "",
    val oauthDevice: OAuthDeviceUi? = null,
    val oauthPending: Boolean = false,
    val oauthError: String? = null,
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
    val versionHistoryCount: Int = 0,
    val downloadFiles: List<CachedDownloadFile> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val logFileBytes: Long = 0L,
    val backupExport: String? = null,
    val repoExport: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val appVersionName: String = "",
    val selfUpdateChecking: Boolean = false,
    val selfUpdateResult: String? = null,
    val selfUpdateHasNew: Boolean = false,
    val selfUpdateAsset: ReleaseAsset? = null,
    val selfDownloadTaskId: String? = null,
    val selfDownload: DownloadProgress? = null,
    val selfApkPath: String? = null,
    val selfApkVersion: String = "",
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
    private val opusModelDownloader: OpusModelDownloader,
    private val github: GithubRepository,
    private val appContext: Context,
    private val inspector: ApkInspector,
    private val signatureRepo: com.github.updatemanager.core.storage.SignatureRepository,
    private val watchRepo: WatchRepository,
    private val scanner: ApkScanner,
    private val appVersionName: String = "",
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState(appVersionName = appVersionName))
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    private val releaseCache = ReleaseCacheRepository(db)
    private val translationCache = TranslationCacheRepository(db)
    private val assetRuleRepo = AssetRuleRepository(db)
    private val speedTester = MirrorSpeedTester.create()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val processedSelfTasks = ConcurrentHashMap.newKeySet<String>()
    private val oauthClient = GitHubOAuthClient()
    private var oauthJob: Job? = null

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
            settingsStore.shizukuInstallEnabled.collect { enabled ->
                _state.update { it.copy(shizukuEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            settingsStore.autoUpdateEnabled.collect { enabled ->
                _state.update { it.copy(autoUpdateEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            watchRepo.observeWatched().collect { watched ->
                _state.update { it.copy(trackedRepoCount = watched.size) }
            }
        }
        viewModelScope.launch {
            settingsStore.lastCheckAt.collect { at -> _state.update { it.copy(lastCheckAt = at) } }
        }
        viewModelScope.launch {
            settingsStore.wifiOnlyDownload.collect { enabled -> _state.update { it.copy(wifiOnlyDownload = enabled) } }
        }
        viewModelScope.launch {
            settingsStore.quietHoursEnabled.collect { enabled -> _state.update { it.copy(quietHoursEnabled = enabled) } }
        }
        viewModelScope.launch {
            settingsStore.quietStartHour.collect { hour -> _state.update { it.copy(quietStartHour = hour) } }
        }
        viewModelScope.launch {
            settingsStore.quietEndHour.collect { hour -> _state.update { it.copy(quietEndHour = hour) } }
        }
        viewModelScope.launch {
            assetRuleRepo.observeRules().collect { rules ->
                _state.update { it.copy(rules = rules) }
            }
        }
        viewModelScope.launch {
            opusModelDownloader.state.collect { model ->
                _state.update { it.copy(opusModel = model) }
            }
        }
        // 自身更新下载任务进度与完成校验
        viewModelScope.launch {
            downloadManager.tasks.collect { tasks ->
                val taskId = _state.value.selfDownloadTaskId
                _state.update { it.copy(selfDownload = taskId?.let { tasks[it] }) }
                if (taskId == null) return@collect
                val task = tasks[taskId] ?: return@collect
                if (task.status == DownloadStatus.COMPLETED && !task.filePath.isNullOrBlank()) {
                    if (processedSelfTasks.add(taskId)) handleSelfDownloaded(task)
                } else if (task.status == DownloadStatus.FAILED) {
                    processedSelfTasks.remove(taskId)
                }
            }
        }
        refreshSecrets()
        refreshCacheStats()
        refreshPluginStatus()
    }

    private fun refreshSecrets() {
        val pat = secureStore.getString(SecureStore.KEY_PAT)
        val oauth = secureStore.getString(SecureStore.KEY_OAUTH_TOKEN)
        val oauthClientId = secureStore.getString(SecureStore.KEY_OAUTH_CLIENT_ID).orEmpty()
        val azure = secureStore.getString(SecureStore.KEY_AZURE_KEY)
        val google = secureStore.getString(SecureStore.KEY_GOOGLE_KEY)
        val custom = secureStore.getString(SecureStore.KEY_CUSTOM_API_KEY)
        _state.update {
            it.copy(
                hasPat = !pat.isNullOrBlank(),
                patHint = maskHint(pat),
                hasOAuth = !oauth.isNullOrBlank(),
                oauthHint = maskHint(oauth),
                oauthClientId = oauthClientId,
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
        if (value.isNotBlank()) {
            val hadOAuth = !secureStore.getString(SecureStore.KEY_OAUTH_TOKEN).isNullOrBlank()
            secureStore.clearOAuthSession()
            oauthJob?.cancel()
            _state.update { it.copy(oauthDevice = null, oauthPending = false, oauthError = null) }
            if (hadOAuth) AppLogger.info("Auth", "已保存 PAT，OAuth 会话已清除")
        }
        refreshSecrets()
        val oauthActive = !secureStore.getString(SecureStore.KEY_OAUTH_TOKEN).isNullOrBlank()
        AppLogger.info(
            "Auth",
            when {
                value.isNotBlank() -> "PAT 已更新并加密保存"
                oauthActive -> "已清除 PAT，继续使用 OAuth 令牌"
                else -> "已清除 PAT，恢复匿名访问"
            },
        )
        _state.update {
            it.copy(
                message = when {
                    value.isNotBlank() -> "PAT 已加密保存"
                    oauthActive -> "已清除 PAT，当前使用 OAuth 令牌"
                    else -> "已清除 PAT，将使用匿名访问"
                },
            )
        }
    }

    fun clearPat() = savePat("")

    /**
     * 发起 OAuth Device Flow 登录：
     * 获取设备码后在界面展示 user_code，并按 interval 轮询授权状态，
     * 成功后把 access_token 写入 Keystore 加密存储并切换为 OAuth 认证（清除旧 PAT）。
     */
    fun startOAuthLogin(clientIdInput: String) {
        val clientId = clientIdInput.trim()
        if (clientId.isBlank()) {
            _state.update { it.copy(oauthError = "请先填写 OAuth App 的 Client ID") }
            return
        }
        if (_state.value.oauthPending) return
        oauthJob?.cancel()
        oauthJob = viewModelScope.launch {
            _state.update { it.copy(oauthPending = true, oauthError = null, oauthDevice = null) }
            try {
                val device = oauthClient.requestDeviceCode(clientId)
                secureStore.putString(SecureStore.KEY_OAUTH_CLIENT_ID, clientId)
                var interval = device.interval.coerceIn(5, 60)
                val expiresAt = System.currentTimeMillis() + device.expiresIn.coerceAtLeast(60) * 1000L
                _state.update {
                    it.copy(
                        oauthClientId = clientId,
                        oauthDevice = OAuthDeviceUi(
                            userCode = device.userCode,
                            verificationUri = device.verificationUri,
                            verificationUriComplete = device.verificationUriComplete,
                            expiresAt = expiresAt,
                            statusText = "等待在浏览器中完成授权…",
                        ),
                    )
                }
                AppLogger.info("Auth", "已获取 OAuth 设备码", "userCode=${device.userCode}，有效期 ${device.expiresIn} 秒")
                var transientErrors = 0
                while (isActive) {
                    if (System.currentTimeMillis() >= expiresAt) {
                        _state.update {
                            it.copy(
                                oauthPending = false,
                                oauthError = "设备码已过期，请重新发起登录",
                                oauthDevice = it.oauthDevice?.copy(statusText = "设备码已过期"),
                            )
                        }
                        return@launch
                    }
                    delay(interval * 1000L)
                    when (val result = oauthClient.pollAccessToken(clientId, device.deviceCode)) {
                        is OAuthPollResult.Success -> {
                            secureStore.saveOAuthSession(
                                accessToken = result.accessToken,
                                refreshToken = result.refreshToken,
                                expiresInSeconds = result.expiresInSeconds,
                                refreshExpiresInSeconds = result.refreshTokenExpiresInSeconds,
                            )
                            secureStore.putString(SecureStore.KEY_PAT, null)
                            refreshSecrets()
                            val autoRenew = !result.refreshToken.isNullOrBlank()
                            _state.update {
                                it.copy(
                                    oauthPending = false,
                                    oauthDevice = null,
                                    oauthError = null,
                                    message = if (autoRenew) {
                                        "OAuth 登录成功，已开启访问令牌自动续期"
                                    } else {
                                        "OAuth 登录成功，已切换为 OAuth 令牌认证"
                                    },
                                )
                            }
                            AppLogger.info(
                                "Auth",
                                "OAuth 登录成功",
                                buildString {
                                    append("scope=${result.scope.ifBlank { "-" }}")
                                    if (autoRenew) append("，已保存刷新令牌（自动续期）")
                                    val expires = result.expiresInSeconds
                                    if (expires != null) append("，访问令牌有效期 ${expires / 3600} 小时")
                                },
                            )
                            return@launch
                        }
                        is OAuthPollResult.Pending -> {
                            transientErrors = 0
                            _state.update { s ->
                                s.copy(oauthDevice = s.oauthDevice?.copy(statusText = "等待在浏览器中完成授权…"))
                            }
                        }
                        is OAuthPollResult.SlowDown -> {
                            interval = result.intervalSeconds.coerceAtLeast(interval + 5)
                            _state.update { s ->
                                s.copy(oauthDevice = s.oauthDevice?.copy(statusText = "授权等待中（已放慢轮询频率）…", slowPolling = true))
                            }
                        }
                        OAuthPollResult.Expired -> {
                            _state.update {
                                it.copy(
                                    oauthPending = false,
                                    oauthError = "设备码已过期，请重新发起登录",
                                    oauthDevice = it.oauthDevice?.copy(statusText = "设备码已过期"),
                                )
                            }
                            return@launch
                        }
                        OAuthPollResult.Denied -> {
                            _state.update {
                                it.copy(
                                    oauthPending = false,
                                    oauthError = "你已拒绝授权",
                                    oauthDevice = null,
                                )
                            }
                            return@launch
                        }
                        is OAuthPollResult.Error -> {
                            transientErrors++
                            if (transientErrors >= 3) {
                                _state.update {
                                    it.copy(
                                        oauthPending = false,
                                        oauthError = result.message,
                                        oauthDevice = it.oauthDevice?.copy(statusText = "登录失败：${result.message}"),
                                    )
                                }
                                AppLogger.warn("Auth", "OAuth 登录失败", result.message)
                                return@launch
                            }
                            _state.update { s ->
                                s.copy(oauthDevice = s.oauthDevice?.copy(statusText = "网络波动，正在重试（${result.message}）…"))
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogger.warn("Auth", "OAuth 登录发起失败", e.message)
                _state.update { it.copy(oauthPending = false, oauthError = e.message ?: "OAuth 登录失败", oauthDevice = null) }
            }
        }
    }

    fun cancelOAuthLogin() {
        oauthJob?.cancel()
        oauthJob = null
        _state.update { it.copy(oauthPending = false, oauthDevice = null, oauthError = null) }
        AppLogger.info("Auth", "已取消 OAuth 登录")
    }

    fun logoutOAuth() {
        secureStore.clearOAuthSession()
        oauthJob?.cancel()
        refreshSecrets()
        _state.update { it.copy(message = "已退出 OAuth 登录", oauthDevice = null, oauthPending = false, oauthError = null) }
        AppLogger.info("Auth", "已退出 OAuth 登录并清除令牌")
    }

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

    fun downloadOpusModel() {
        if (_state.value.opusModel.status == OpusModelStatus.DOWNLOADING) return
        opusModelDownloader.startDownload()
    }

    fun cancelOpusModel() {
        opusModelDownloader.cancel()
        AppLogger.info("Translate", "已取消离线神经翻译模型下载")
    }

    fun deleteOpusModel() {
        opusModelDownloader.delete()
        AppLogger.info("Translate", "已删除离线神经翻译模型")
        _state.update { it.copy(message = "已删除离线神经翻译模型") }
    }

    fun refreshOpusModel() {
        opusModelDownloader.refresh()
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

    fun setWifiOnlyDownload(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setWifiOnlyDownload(enabled)
            AppLogger.info("Settings", if (enabled) "已开启仅 Wi-Fi 下载" else "已关闭仅 Wi-Fi 下载")
        }
    }

    fun setQuietHoursEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setQuietHoursEnabled(enabled)
            AppLogger.info("Settings", if (enabled) "已开启通知免打扰时段" else "已关闭通知免打扰时段")
        }
    }

    fun setQuietStartHour(hour: Int) {
        viewModelScope.launch { settingsStore.setQuietStartHour(hour) }
    }

    fun setQuietEndHour(hour: Int) {
        viewModelScope.launch { settingsStore.setQuietEndHour(hour) }
    }

    fun setShizukuInstallEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setShizukuInstallEnabled(enabled)
            AppLogger.info(
                "Settings",
                if (enabled) "已开启 Shizuku 静默安装" else "已关闭 Shizuku 静默安装",
                if (enabled) "安装时会先尝试 Shizuku，不可用或失败自动回退系统安装器" else "仅使用系统安装器",
            )
        }
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setAutoUpdateEnabled(enabled)
            AppLogger.info(
                "Settings",
                if (enabled) "已开启「充电 + Wi-Fi 自动更新」" else "已关闭「充电 + Wi-Fi 自动更新」",
                if (enabled) "插电且连接未计费网络时自动下载更新并尝试 Shizuku 静默安装" else null,
            )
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

    /** 导出镜像配置 JSON（用于分享给其他设备或备份）。 */
    fun exportMirrorsJson(): String = json.encodeToString(_state.value.mirrorSettings)

    /** 从剪贴板/文本导入镜像配置并立即生效；自动过滤非法模板。 */
    fun importMirrorsJson(text: String) {
        if (text.isBlank()) {
            _state.update { it.copy(message = "镜像配置为空") }
            return
        }
        val parsed = runCatching { json.decodeFromString<MirrorSettings>(text) }.getOrNull()
        if (parsed == null) {
            _state.update { it.copy(message = "导入失败：无法识别镜像配置 JSON") }
            return
        }
        val valid = parsed.mirrors.filter {
            it.template.startsWith("http://") || it.template.startsWith("https://")
        }
        if (parsed.mirrors.isNotEmpty() && valid.isEmpty()) {
            _state.update { it.copy(message = "导入失败：没有合法的镜像模板（需以 http(s):// 开头）") }
            return
        }
        val merged = parsed.copy(mirrors = valid)
        saveMirrors(merged)
        AppLogger.info("Mirror", "导入镜像配置", "共 ${valid.size} 个镜像（跳过非法 ${parsed.mirrors.size - valid.size} 个）")
        _state.update { it.copy(message = "已导入 ${valid.size} 个镜像配置") }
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

    /** 导出所有关注/绑定仓库为 JSON（用于迁移到新设备或分享给他人），结果放入 [SettingsUiState.repoExport] 供弹窗展示/复制。 */
    fun exportRepos() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val json = runCatching { watchRepo.exportRepos() }.getOrNull()
            AppLogger.info("Repo", if (json == null) "导出仓库列表失败" else "已导出仓库列表（${json.length} 字符）")
            _state.update {
                it.copy(busy = false, repoExport = json, message = if (json == null) "导出失败" else null)
            }
        }
    }

    fun dismissRepoExport() = _state.update { it.copy(repoExport = null) }

    /** 从 JSON 批量导入仓库：本机已安装对应应用则自动绑定，其余按「仅关注」导入。 */
    fun importRepos(text: String) {
        if (text.isBlank()) {
            _state.update { it.copy(message = "请粘贴仓库列表 JSON") }
            return
        }
        viewModelScope.launch {
            val installed = runCatching { scanner.scan(includeSystem = false) }
                .getOrDefault(emptyList())
                .associateBy { it.packageName }
            val count = runCatching { watchRepo.importRepos(text, installed) }.getOrDefault(0)
            AppLogger.info("Repo", "批量导入仓库", "成功 $count 个")
            _state.update {
                it.copy(message = if (count > 0) "已导入 $count 个仓库" else "导入失败：无法识别的仓库列表")
            }
        }
    }

    /** 检查本应用自身在 GitHub 仓库的最新 Release，与当前安装的 versionName 对比。 */
    fun checkSelfUpdate() {
        if (_state.value.selfUpdateChecking) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    selfUpdateChecking = true,
                    selfUpdateResult = null,
                    selfUpdateHasNew = false,
                    selfUpdateAsset = null,
                    selfApkPath = null,
                    selfApkVersion = "",
                )
            }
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
                val newer = isNewerVersion(target.tagName, target.name, appVersionName)
                val asset = if (newer) AssetMatcher.select(target, ref.fullName, appContext.packageName, emptyList()) else null
                val message = when {
                    newer && asset == null -> "发现新版本 ${targetVersion ?: target.tagName}（当前 $appVersionName），但该 Release 没有匹配到可安装的 APK 附件，可打开版本详情手动选择。"
                    newer -> "发现新版本 ${targetVersion ?: target.tagName}（当前 $appVersionName）：${target.displayTitle}"
                    else -> "已是最新版本 $appVersionName（仓库最新 ${targetVersion ?: target.tagName}）"
                }
                AppLogger.info(
                    "Update",
                    "自身更新检查完成",
                    "newer=$newer, asset=${asset?.name ?: "-"}，$message",
                )
                _state.update {
                    it.copy(
                        selfUpdateChecking = false,
                        selfUpdateResult = message,
                        selfUpdateHasNew = newer,
                        selfUpdateAsset = asset,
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

    /** 下载自身新版本 APK（走镜像路由与 SHA-256 校验），完成后解析签名并等待用户确认安装。 */
    fun downloadSelfUpdate() {
        val current = _state.value
        val asset = current.selfUpdateAsset ?: run {
            _state.update { it.copy(message = "没有可下载的新版本 APK，请先检查更新或到版本详情手动选择") }
            return
        }
        val taskId = "self:${appContext.packageName}:${asset.id}"
        val existing = downloadManager.tasks.value[taskId]
        if (existing != null && existing.status == DownloadStatus.PAUSED) {
            if (downloadManager.resume(taskId)) startDownloadNotification(appContext, taskId)
            return
        }
        if (existing != null && existing.status == DownloadStatus.COMPLETED && _state.value.selfApkPath == null) {
            // 上次下载完成但校验未通过：清掉旧任务后重新下载
            downloadManager.cancel(taskId)
            processedSelfTasks.remove(taskId)
        }
        if (existing != null && existing.status != DownloadStatus.FAILED && existing.status != DownloadStatus.COMPLETED) {
            _state.update { it.copy(selfDownloadTaskId = taskId) }
            return
        }
        val urls = github.mirrorRouter.endpoints(MirrorKind.ASSET, asset.downloadUrl).map { it.url }
        val request = DownloadRequest(
            taskId = taskId,
            packageName = appContext.packageName,
            repoFullName = SELF_REPO_FULL_NAME,
            assetName = asset.name,
            urls = urls,
            expectedSha256 = asset.digest,
        )
        if (downloadManager.enqueue(request)) {
            processedSelfTasks.remove(taskId)
            _state.update { it.copy(selfDownloadTaskId = taskId, selfApkPath = null, selfApkVersion = "") }
            AppLogger.info("Update", "开始下载自身新版本", "${asset.name}（${asset.size}B），候选线路 ${urls.size} 个")
            startDownloadNotification(appContext, taskId)
        }
    }

    fun cancelSelfDownload() {
        val taskId = _state.value.selfDownloadTaskId ?: return
        downloadManager.cancel(taskId)
        _state.update { it.copy(selfDownloadTaskId = null, selfDownload = null) }
    }

    private fun handleSelfDownloaded(task: DownloadProgress) {
        val path = task.filePath ?: return
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val file = File(path)
                val summary = inspector.inspect(file)
                if (summary == null) return@withContext Triple<Boolean, String, String>(false, "", "新版本 APK 解析失败，文件可能损坏，请重试")
                val packageOk = summary.packageName == appContext.packageName
                val installedSigner = runCatching {
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        PackageManager.GET_SIGNING_CERTIFICATES
                    } else {
                        @Suppress("DEPRECATION")
                        PackageManager.GET_SIGNATURES
                    }
                    ApkSignatures.sha256(appContext.packageManager.getPackageInfo(appContext.packageName, flags))
                }.getOrNull()
                val signerOk = installedSigner.isNullOrBlank() || summary.signerSha256.equals(installedSigner, ignoreCase = true)
                val verdict = runCatching {
                    signatureRepo.verify(appContext.packageName, summary.signerSha256, "self-ota")
                }.getOrNull()
                AppLogger.info(
                    "Update",
                    "自身更新 APK 校验",
                    "pkg=${summary.packageName} ${summary.versionName}(${summary.versionCode}), packageOk=$packageOk, signerOk=$signerOk, verdict=$verdict",
                )
                when {
                    !packageOk -> Triple(false, summary.versionName, "APK 包名（${summary.packageName}）与本应用不一致，已阻止安装")
                    !signerOk -> Triple(false, summary.versionName, "APK 签名与本机当前版本不一致，已阻止安装")
                    else -> Triple(true, summary.versionName, "新版本 ${summary.versionName}（versionCode ${summary.versionCode}）下载完成并通过签名校验，可点击安装")
                }
            }
            val (ok, version, message) = outcome
            _state.update {
                it.copy(
                    selfApkPath = if (ok) path else null,
                    selfApkVersion = version,
                    message = message,
                )
            }
        }
    }

    /** 调起系统安装器安装已校验的新版本 APK。 */
    fun installSelfUpdate() {
        val path = _state.value.selfApkPath ?: return
        val helper = DownloadCenter.installHelper
        if (!helper.canInstallPackages()) {
            helper.openInstallPermissionSettings()
            _state.update { it.copy(message = "请先允许本应用「安装未知应用」，返回后再点击安装新版本") }
            return
        }
        val launched = helper.install(File(path))
        AppLogger.info("Update", "调起系统安装器安装自身新版本", "path=$path, launched=$launched")
        _state.update { it.copy(message = if (launched) "已调起系统安装器" else "无法调起系统安装器") }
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
            val versionHistory = runCatching { db.appVersionHistoryDao().count() }.getOrDefault(0)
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
                    versionHistoryCount = versionHistory,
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

    /** 自身版本比较：先比基础版本号，基础相同再按完整 tag（含 -pN 后缀）判断，避免同版本误报。 */
    private fun isNewerVersion(targetTag: String, targetName: String, currentVersion: String): Boolean {
        if (currentVersion.isBlank()) return false
        val normalizedTag = targetTag.trim().removePrefix("v").removePrefix("V")
        if (normalizedTag.equals(currentVersion, ignoreCase = true)) return false
        val targetVersion = VersionExtractor.fromRelease(targetTag, targetName) ?: return false
        val currentBase = VersionExtractor.fromText(currentVersion) ?: currentVersion
        val baseCompare = VersionComparator.compareVersions(targetVersion, currentBase)
        if (baseCompare != 0) return baseCompare > 0
        val hasSuffix = normalizedTag.length > targetVersion.length
        return hasSuffix && VersionComparator.compareVersions(normalizedTag, currentVersion) > 0
    }

    companion object {
        const val SELF_OWNER = "JiongCube"
        const val SELF_REPO = "Android-Git-Updater"
        const val SELF_REPO_FULL_NAME = "JiongCube/Android-Git-Updater"
    }
}
