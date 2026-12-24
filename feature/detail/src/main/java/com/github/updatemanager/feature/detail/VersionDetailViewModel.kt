package com.github.updatemanager.feature.detail

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.download.DownloadRequest
import com.github.updatemanager.core.download.startDownloadNotification
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.ReleaseAsset
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.TranslationResult
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.SettingsStore
import com.github.updatemanager.core.storage.WatchRepository
import com.github.updatemanager.core.translate.TranslationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class DetailInstallPrompt(
    val apkPath: String,
    val message: String,
    val needsUninstall: Boolean,
)

data class VersionDetailUiState(
    val repoFullName: String = "",
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val includePrerelease: Boolean = false,
    val packageName: String = "",
    val appLabel: String = "",
    val installedVersionName: String = "",
    val installedVersionCode: Long = 0L,
    val title: String = "",
    val description: String = "",
    val stars: Int = 0,
    val forksCount: Int = 0,
    val repoHtmlUrl: String = "",
    val releases: List<ReleaseInfo> = emptyList(),
    val expandedIds: Set<Long> = emptySet(),
    val translations: Map<Long, TranslationResult> = emptyMap(),
    val translatingId: Long? = null,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val installPrompt: DetailInstallPrompt? = null,
    val error: String? = null,
    val message: String? = null,
)

class VersionDetailViewModel(
    private val appContext: Context,
    private val repoFullName: String,
    private val packageName: String,
    private val github: GithubRepository,
    private val scanner: ApkScanner,
    private val inspector: ApkInspector,
    private val watchRepo: WatchRepository,
    private val assetRuleRepo: AssetRuleRepository,
    private val settingsStore: SettingsStore,
    private val translationManager: TranslationManager,
) : ViewModel() {

    private val _state = MutableStateFlow(VersionDetailUiState(repoFullName = repoFullName, packageName = packageName))
    val state: StateFlow<VersionDetailUiState> = _state.asStateFlow()

    private val ref: RepoRef? = RepoRefParser.parse(repoFullName)
    private val processedCompletions = ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch {
            DownloadCenter.manager.tasks.collect { tasks ->
                _state.update { it.copy(downloads = tasks) }
                tasks.values.forEach { task ->
                    if (task.status == DownloadStatus.COMPLETED && !task.filePath.isNullOrBlank()) {
                        if (processedCompletions.add(task.taskId)) {
                            if (task.assetName.endsWith(".apk", ignoreCase = true)) {
                                launch { handleDownloaded(task, File(task.filePath)) }
                            } else {
                                _state.update { s ->
                                    s.copy(message = "已保存 ${task.assetName}：${task.exportedPath ?: task.filePath}")
                                }
                            }
                        }
                    } else if (task.status == DownloadStatus.FAILED) {
                        processedCompletions.remove(task.taskId)
                    }
                }
            }
        }
        viewModelScope.launch {
            _state.update { it.copy(includePrerelease = watchRepo.findWatch(repoFullName)?.includePrerelease ?: false) }
            load(forceRefresh = true)
        }
    }

    fun load(forceRefresh: Boolean = true) {
        val repo = ref
        if (repo == null) {
            _state.update { it.copy(loading = false, error = "仓库地址无法识别：$repoFullName") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = it.releases.isEmpty(), refreshing = true, error = null) }
            try {
                if (packageName.isNotBlank()) {
                    val installed = scanner.find(packageName)
                    _state.update {
                        it.copy(
                            installedVersionName = installed?.versionName ?: "",
                            installedVersionCode = installed?.versionCode ?: 0L,
                            appLabel = installed?.label ?: it.appLabel,
                        )
                    }
                }
                val repoInfo = runCatching { github.getRepo(repo) }.getOrNull()
                val releases = github.getReleases(repo, forceRefresh)
                val translatorConfig = settingsStore.translatorOnce()
                val cachedTranslations = releases
                    .filter { !it.draft && it.body.isNotBlank() }
                    .take(30)
                    .mapNotNull { release ->
                        translationManager.findCachedTranslation(release.body, translatorConfig)
                            ?.let { release.id to it }
                    }
                    .toMap()
                AppLogger.info(
                    "Detail",
                    "加载版本列表：${repo.fullName}",
                    "共 ${releases.size} 个 Release，恢复已缓存译文 ${cachedTranslations.size} 条",
                )
                _state.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        title = repoInfo?.fullName ?: repo.fullName,
                        description = repoInfo?.description.orEmpty(),
                        stars = repoInfo?.stargazersCount ?: 0,
                        forksCount = repoInfo?.forksCount ?: 0,
                        repoHtmlUrl = repoInfo?.htmlUrl ?: repo.htmlUrl,
                        releases = releases,
                        translations = it.translations + cachedTranslations,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogger.error("Detail", "加载版本列表失败：${repo.fullName}", e)
                _state.update {
                    it.copy(loading = false, refreshing = false, error = e.message ?: "加载版本列表失败")
                }
            }
        }
    }

    fun toggleIncludePrerelease() {
        val repo = ref ?: return
        viewModelScope.launch {
            val next = !_state.value.includePrerelease
            watchRepo.watchRepo(repo, includePrerelease = next)
            watchRepo.setIncludePrerelease(repo.fullName, next)
            _state.update { it.copy(includePrerelease = next) }
            load(forceRefresh = false)
        }
    }

    fun toggleExpand(releaseId: Long) {
        _state.update {
            val next = if (releaseId in it.expandedIds) it.expandedIds - releaseId else it.expandedIds + releaseId
            it.copy(expandedIds = next)
        }
    }

    fun translate(release: ReleaseInfo) {
        if (release.body.isBlank()) {
            _state.update { it.copy(message = "该版本没有更新日志可翻译") }
            return
        }
        if (_state.value.translatingId != null) return
        viewModelScope.launch {
            _state.update { it.copy(translatingId = release.id, message = null) }
            val config = settingsStore.translatorOnce()
            val result = translationManager.translateMarkdown(sourceText = release.body, config = config)
            result.fold(
                onSuccess = { translated ->
                    _state.update {
                        it.copy(
                            translatingId = null,
                            translations = it.translations + (release.id to translated),
                            message = if (translated.cached) {
                                "已使用本地缓存译文（${translationManager.engineDisplayName(translated.engine)}），无需联网"
                            } else {
                                "翻译完成并已缓存（${translationManager.engineDisplayName(translated.engine)}）"
                            },
                        )
                    }
                },
                onFailure = { error ->
                    _state.update { it.copy(translatingId = null, message = error.message ?: "翻译失败") }
                },
            )
        }
    }

    fun clearTranslation(releaseId: Long) {
        _state.update { it.copy(translations = it.translations - releaseId) }
    }

    fun taskIdFor(release: ReleaseInfo, asset: ReleaseAsset): String? {
        val repo = ref ?: return null
        return "detail:${repo.fullName}:${release.id}:${asset.id}"
    }

    /** 下载指定版本的任意发布产物（APK 会在完成后校验并提示安装，其他产物保存到下载目录）。 */
    fun downloadAsset(release: ReleaseInfo, asset: ReleaseAsset) {
        val repo = ref ?: return
        val taskId = taskIdFor(release, asset) ?: return
        val existing = DownloadCenter.manager.tasks.value[taskId]
        if (existing != null && existing.status == DownloadStatus.PAUSED) {
            if (DownloadCenter.manager.resume(taskId)) startDownloadNotification(appContext, taskId)
            return
        }
        if (existing != null && existing.status != DownloadStatus.FAILED) return
        val urls = github.mirrorRouter.endpoints(MirrorKind.ASSET, asset.downloadUrl).map { it.url }
        val request = DownloadRequest(
            taskId = taskId,
            packageName = packageName,
            repoFullName = repo.fullName,
            assetName = asset.name,
            urls = urls,
            expectedSha256 = asset.digest,
        )
        if (DownloadCenter.manager.enqueue(request)) {
            startDownloadNotification(appContext, taskId)
        }
    }

    fun pauseDownload(taskId: String) = DownloadCenter.manager.pause(taskId)

    fun resumeDownload(taskId: String) {
        if (DownloadCenter.manager.resume(taskId)) startDownloadNotification(appContext, taskId)
    }

    fun cancelDownload(taskId: String) = DownloadCenter.manager.cancel(taskId)

    fun recheckDownloaded(taskId: String) {
        val task = DownloadCenter.manager.tasks.value[taskId] ?: return
        val path = task.filePath ?: return
        processedCompletions.remove(taskId)
        if (processedCompletions.add(taskId)) {
            viewModelScope.launch { handleDownloaded(task, File(path)) }
        }
    }

    private suspend fun handleDownloaded(task: DownloadProgress, file: File) {
        val summary = inspector.inspect(file)
        if (summary == null) {
            _state.update { it.copy(installPrompt = DetailInstallPrompt(file.absolutePath, "无法解析该 APK，文件可能损坏或不是有效的 Android 安装包。", needsUninstall = false)) }
            return
        }
        val installedCode = _state.value.installedVersionCode
        val lower = installedCode > 0 && summary.versionCode < installedCode
        val needsUninstall = packageName.isNotBlank() && summary.packageName == packageName && lower
        val message = buildString {
            append("APK 解析完成：${summary.packageName} ${summary.versionName}（versionCode=${summary.versionCode}）。")
            summary.signerSha256?.let { append("\n签名 SHA-256：${it.take(16)}…") }
            if (lower) append("\n注意：versionCode 低于本机版本，系统会拒绝覆盖安装，需先卸载旧版本（会丢数据）。")
            if (packageName.isNotBlank() && summary.packageName != packageName) append("\n注意：该 APK 包名与当前绑定的应用不一致。")
            append("\n保存位置：${task.exportedPath ?: file.absolutePath}")
        }
        _state.update { it.copy(installPrompt = DetailInstallPrompt(file.absolutePath, message, needsUninstall)) }
    }

    fun confirmInstall() {
        val prompt = _state.value.installPrompt ?: return
        val helper = DownloadCenter.installHelper
        if (!helper.canInstallPackages()) {
            helper.openInstallPermissionSettings()
            _state.update { it.copy(message = "请先允许本应用「安装未知应用」，返回后再点击安装") }
            return
        }
        val launched = helper.install(File(prompt.apkPath))
        _state.update {
            it.copy(
                message = if (launched) "已调起系统安装器" else "无法调起系统安装器",
                installPrompt = if (launched) null else it.installPrompt,
            )
        }
    }

    fun dismissInstallPrompt() = _state.update { it.copy(installPrompt = null) }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
