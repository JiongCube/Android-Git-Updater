package com.github.updatemanager

import android.content.Context
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.download.DownloadManager
import com.github.updatemanager.core.download.InstallHelper
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.BackgroundCheckTrigger
import com.github.updatemanager.core.model.DownloadRecord
import com.github.updatemanager.core.model.HomeWidgetTrigger
import com.github.updatemanager.core.model.MirrorSettings
import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.network.GithubRepository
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
import com.github.updatemanager.core.translate.OfflinePluginClient
import com.github.updatemanager.core.translate.OfflinePluginProvider
import com.github.updatemanager.core.translate.SecretReader
import com.github.updatemanager.core.translate.TranslationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import com.github.updatemanager.widget.WidgetState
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

    private val tokenProvider = GitHubTokenProvider { secureStore.getString(SecureStore.KEY_PAT) }
    private val githubClient = NetworkFactory.createOkHttpClient(appContext, tokenProvider)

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

    val translationManager = TranslationManager(
        cache = translationCache,
        secrets = SecretReader { key -> secureStore.getString(key) },
        providers = TranslationManager.defaultProviders().map { provider ->
            if (provider.engine == TranslateEngine.OFFLINE_OPUS) {
                OfflinePluginProvider(offlinePluginClient)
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
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build(),
    )
    val installHelper = InstallHelper(appContext, "${appContext.packageName}.fileprovider")
    private val updateCheckScheduler = UpdateCheckScheduler(appContext)

    init {
        DownloadCenter.init(downloadManager, installHelper)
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
        BackgroundCheckTrigger.runNow = { updateCheckScheduler.enqueueOneTimeNow() }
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
