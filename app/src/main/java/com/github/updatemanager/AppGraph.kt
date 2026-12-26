package com.github.updatemanager

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.download.DownloadManager
import com.github.updatemanager.core.download.DownloadRequest
import com.github.updatemanager.core.download.InstallHelper
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.BackgroundCheckTrigger
import com.github.updatemanager.core.model.DownloadRecord
import com.github.updatemanager.core.model.HomeWidgetTrigger
import com.github.updatemanager.core.model.MirrorSettings
import com.github.updatemanager.core.model.PackageEventBus
import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.network.GitHubOAuthClient
import com.github.updatemanager.core.network.GitHubTokenProvider
import com.github.updatemanager.core.network.MirrorRouter
import com.github.updatemanager.core.network.NetworkFactory
import com.github.updatemanager.core.storage.AppVersionHistoryRepository
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.BackupManager
import com.github.updatemanager.core.storage.DownloadHistoryRepository
import com.github.updatemanager.core.storage.FavoriteRepository
import com.github.updatemanager.core.storage.LogStore
import com.github.updatemanager.core.storage.ReleaseCacheRepository
import com.github.updatemanager.core.storage.SecureStore
import com.github.updatemanager.core.storage.SettingsStore
import com.github.updatemanager.core.storage.SignatureRepository
import com.github.updatemanager.core.storage.SkippedVersionRepository
import com.github.updatemanager.core.storage.TranslationCacheRepository
import com.github.updatemanager.core.storage.WatchRepository
import com.github.updatemanager.core.storage.db.AppDatabase
import com.github.updatemanager.core.storage.db.DownloadTaskEntity
import com.github.updatemanager.core.translate.OfflineFallbackProvider
import com.github.updatemanager.core.translate.OfflineOpusProvider
import com.github.updatemanager.core.translate.OfflinePluginClient
import com.github.updatemanager.core.translate.OfflinePluginProvider
import com.github.updatemanager.core.translate.OpusModelDownloader
import com.github.updatemanager.core.translate.OpusMtTranslator
import com.github.updatemanager.core.translate.SecretReader
import com.github.updatemanager.core.translate.TranslationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.github.updatemanager.widget.WidgetState
import com.github.updatemanager.work.AutoUpdateScheduler
import com.github.updatemanager.work.UpdateCheckScheduler
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 手动依赖容器（P0 不引入 Hilt，保持构建速度与可读性）。
 * 所有跨模块依赖都在这里组装，Feature 模块只通过构造函数接收依赖。
 */
class AppGraph(context: Context) {

    val appContext: Context = context.applicationContext

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase = AppDatabase.create(appContext)
    val settingsStore = SettingsStore(appContext)
    val secureStore = SecureStore(appContext)
    val logStore = LogStore(appContext).also { it.initialize() }
    val mirrorRouter = MirrorRouter(MirrorSettings())

    private val oauthSession = OAuthSession(secureStore, GitHubOAuthClient())
    private val tokenProvider = GitHubTokenProvider { oauthSession.currentToken() }
    private val githubClient = NetworkFactory.createOkHttpClient(
        appContext,
        tokenProvider,
        authenticator = OAuthAuthenticator(oauthSession),
    )

    val releaseCache = ReleaseCacheRepository(database)
    val github: GithubRepository = NetworkFactory.createRepository(githubClient, mirrorRouter, releaseCache)

    val watchRepo = WatchRepository(database)
    val signatureRepo = SignatureRepository(database)
    val skippedRepo = SkippedVersionRepository(database)
    val assetRuleRepo = AssetRuleRepository(database)
    val favoriteRepo = FavoriteRepository(database)
    val translationCache = TranslationCacheRepository(database)
    val downloadHistory = DownloadHistoryRepository(database)
    val appVersionHistory = AppVersionHistoryRepository(database)
    val backupManager = BackupManager(database, settingsStore)
    val offlinePluginClient = OfflinePluginClient(appContext)

    /** 离线神经翻译模型下载器（Opus-MT），模型落地到 filesDir/opus-mt/。 */
    val opusModelDownloader = OpusModelDownloader(appContext)
    private val opusTranslator = OpusMtTranslator(opusModelDownloader.modelDir)

    val translationManager = TranslationManager(
        cache = translationCache,
        secrets = SecretReader { key -> secureStore.getString(key) },
        providers = TranslationManager.defaultProviders().map { provider ->
            if (provider.engine == TranslateEngine.OFFLINE_OPUS) {
                // 神经模型优先，未下载时自动降级到词表插件（独立 APK）
                OfflineFallbackProvider(
                    neural = OfflineOpusProvider(opusTranslator),
                    glossary = OfflinePluginProvider(offlinePluginClient),
                )
            } else {
                provider
            }
        },
    )

    val scanner = ApkScanner(appContext)
    val inspector = ApkInspector(appContext)

    val downloadManager = DownloadManager(
        context = appContext,
        client = OkHttpClient.Builder()
            .connectionPool(okhttp3.ConnectionPool(6, 5, TimeUnit.MINUTES))
            .protocols(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build(),
    )
    val installHelper = InstallHelper(appContext, "${appContext.packageName}.fileprovider")
    private val updateCheckScheduler = UpdateCheckScheduler(appContext)

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val pkg = intent.data?.schemeSpecificPart ?: return
            if (action == Intent.ACTION_PACKAGE_REMOVED && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            AppLogger.info("Install", "收到系统包广播：$action", pkg)
            appScope.launch {
                runCatching {
                    if (action != Intent.ACTION_PACKAGE_REMOVED) {
                        val installed = scanner.find(pkg)
                        if (installed != null) {
                            val binding = watchRepo.bindingFor(pkg)
                            if (binding != null && !binding.isTrackOnly) {
                                val prevCode = binding.installedVersionCode
                                if (prevCode > 0L && (prevCode != installed.versionCode || binding.installedVersionName != installed.versionName)) {
                                    appVersionHistory.record(
                                        packageName = installed.packageName,
                                        appLabel = installed.label,
                                        repoFullName = binding.repoFullName,
                                        previousVersionName = binding.installedVersionName,
                                        previousVersionCode = prevCode,
                                        newVersionName = installed.versionName,
                                        newVersionCode = installed.versionCode,
                                        source = "install",
                                    )
                                    AppLogger.info(
                                        "Install",
                                        "安装广播记录版本变化：${installed.label}",
                                        "${binding.installedVersionName}($prevCode) → ${installed.versionName}(${installed.versionCode})",
                                    )
                                }
                                watchRepo.refreshBindingSnapshot(installed)
                            }
                            if (!installed.signerSha256.isNullOrBlank()) {
                                signatureRepo.verify(installed.packageName, installed.signerSha256, "system-install")
                            }
                        }
                    }
                    PackageEventBus.notifyChanged()
                    WidgetState.refresh(appContext)
                }.onFailure { AppLogger.warn("Install", "处理系统安装广播失败", it.message) }
            }
        }
    }

    init {
        DownloadCenter.init(downloadManager, installHelper)
        // 监听系统安装/卸载广播：记录版本变更、刷新首页
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(appContext, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure { AppLogger.warn("Install", "注册安装广播失败", it.message) }
        // 下载任务持久化：入队/恢复时写表，完成/失败/暂停/取消时移除
        downloadManager.onTaskChanged = { request, persist ->
            appScope.launch {
                runCatching {
                    if (persist) {
                        database.downloadTaskDao().upsert(
                            DownloadTaskEntity(
                                taskId = request.taskId,
                                packageName = request.packageName,
                                repoFullName = request.repoFullName,
                                assetName = request.assetName,
                                urlsJson = request.urls.joinToString("\n"),
                                expectedSha256 = request.expectedSha256,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    } else {
                        database.downloadTaskDao().delete(request.taskId)
                    }
                }.onFailure { AppLogger.warn("Download", "持久化下载任务失败", it.message) }
            }
        }
        // 恢复上次进程被杀时未完成的下载任务（自动断点续传）
        appScope.launch {
            runCatching {
                val saved = database.downloadTaskDao().getAll()
                saved.forEach { entity ->
                    val urls = entity.urlsJson.split("\n").filter { it.isNotBlank() }
                    if (urls.isEmpty()) {
                        database.downloadTaskDao().delete(entity.taskId)
                    } else {
                        val request = DownloadRequest(
                            taskId = entity.taskId,
                            packageName = entity.packageName,
                            repoFullName = entity.repoFullName,
                            assetName = entity.assetName,
                            urls = urls,
                            expectedSha256 = entity.expectedSha256,
                        )
                        AppLogger.info("Download", "恢复未完成下载任务：${entity.assetName}", "taskId=${entity.taskId}")
                        downloadManager.enqueue(request)
                    }
                }
            }.onFailure { AppLogger.warn("Download", "恢复下载任务失败", it.message) }
        }
        // 仅 Wi-Fi 下载开关
        appScope.launch {
            settingsStore.wifiOnlyDownload.collectLatest { enabled -> downloadManager.wifiOnly = enabled }
        }
        // 旧版默认液态玻璃主题一次性迁移到新的「清爽无玻璃」默认主题
        appScope.launch { runCatching { settingsStore.migrateThemeToCleanDefaultOnce() } }
        // 首页刷新 / 后台检查上报「待更新数 + 绑定数」，同步刷新桌面小组件与快捷磁贴
        HomeWidgetTrigger.update = { pending, bound -> WidgetState.update(appContext, pending, bound) }
        // 下载完成即归档到下载历史（记录 APK 实际版本、签名结果与文件路径），供「历史与回滚」使用
        downloadManager.onCompleted = { request, file ->
            appScope.launch {
                runCatching {
                    val info = if (request.assetName.endsWith(".apk", ignoreCase = true)) inspector.inspect(file) else null
                    downloadHistory.record(
                        DownloadRecord(
                            packageName = request.packageName,
                            repoFullName = request.repoFullName,
                            versionName = info?.versionName.orEmpty(),
                            versionCode = info?.versionCode ?: 0L,
                            assetName = request.assetName,
                            filePath = file.absolutePath,
                            sizeBytes = file.length(),
                            sha256 = request.expectedSha256,
                            completedAt = System.currentTimeMillis(),
                        ),
                    )
                    AppLogger.info(
                        "Download",
                        "已记录下载历史：${request.assetName}",
                        "repo=${request.repoFullName}, 版本=${info?.versionName ?: "-"}（${info?.versionCode ?: "-"}）",
                    )
                }.onFailure { AppLogger.warn("Download", "记录下载历史失败", it.message) }
            }
            if (request.autoInstall) {
                appScope.launch {
                    val ok = runCatching { installHelper.installSilently(file) }.getOrDefault(false)
                    AppLogger.info(
                        "Install",
                        if (ok) "自动更新：静默安装成功" else "自动更新：静默安装未执行",
                        "${request.assetName}（${installHelper.lastError ?: "Shizuku 未就绪"}）",
                    )
                }
            }
        }
        // 设置中的镜像配置变化时同步到路由层
        appScope.launch {
            settingsStore.mirrorSettings.collectLatest { mirrorRouter.updateSettings(it) }
        }
        // 自定义下载目录变化时同步到下载器
        appScope.launch {
            settingsStore.downloadDirUri.collectLatest { downloadManager.updateExportDirectory(it) }
        }
        // Shizuku 静默安装开关
        appScope.launch {
            settingsStore.shizukuInstallEnabled.collectLatest { enabled ->
                installHelper.useShizuku = enabled
                AppLogger.info("Install", if (enabled) "已启用 Shizuku 静默安装（可用时优先，失败回退系统安装器）" else "已关闭 Shizuku 静默安装")
            }
        }
        // 充电 + Wi-Fi 自动更新：开关变化时调度/取消 WorkManager 约束周期任务
        appScope.launch {
            settingsStore.autoUpdateEnabled.collectLatest { enabled ->
                AutoUpdateScheduler(appContext).schedule(enabled)
            }
        }
        BackgroundCheckTrigger.runNow = { updateCheckScheduler.enqueueOneTimeNow() }
        // OAuth 令牌定时检查：过期前 5 分钟自动用 refresh_token 续期（无刷新令牌时立即返回）
        appScope.launch {
            while (isActive) {
                runCatching { oauthSession.refreshIfNeeded() }
                    .onFailure { AppLogger.warn("Auth", "OAuth 定时续期检查异常", it.message) }
                delay(60_000L)
            }
        }
        // 后台定时检查：开关/间隔变化时重新调度 WorkManager 唯一周期任务
        appScope.launch {
            combine(
                settingsStore.backgroundCheckEnabled,
                settingsStore.autoCheckHours,
            ) { enabled, hours -> enabled to hours }.collectLatest { (enabled, hours) ->
                updateCheckScheduler.schedule(hours, enabled)
            }
        }
    }
}
