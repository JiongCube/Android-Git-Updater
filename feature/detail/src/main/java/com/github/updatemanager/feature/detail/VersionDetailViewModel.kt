package com.github.updatemanager.feature.detail

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.apk.VersionComparator
import com.github.updatemanager.core.apk.VersionExtractor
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
import com.github.updatemanager.core.model.SignatureVerdict
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.TranslationResult
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.SettingsStore
import com.github.updatemanager.core.storage.SignatureRepository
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
    /** 解析失败 / 包名不符 / 签名不一致时阻止安装，只展示失败原因。 */
    val blocked: Boolean = false,
    val packageName: String = "",
)

/** 下载前预检：在真正占用流量与磁盘之前展示版本对比、签名历史与下载线路。 */
enum class PrecheckRelation { NEWER, SAME, OLDER, UNKNOWN, NOT_BOUND }

data class AssetPrecheck(
    val releaseId: Long,
    val releaseTag: String,
    val releaseTitle: String,
    val asset: ReleaseAsset,
    val isApk: Boolean,
    val targetVersionName: String?,
    val installedVersionName: String,
    val installedVersionCode: Long,
    val knownSigners: List<String>,
    val relation: PrecheckRelation,
    val warning: String?,
    val mirrorNames: List<String>,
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
    val precheck: AssetPrecheck? = null,
    val lastCheckedAt: Long? = null,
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
    private val signatureRepo: SignatureRepository,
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
                val checkedAt = System.currentTimeMillis()
                runCatching { watchRepo.markChecked(repo.fullName, null) }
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
                        lastCheckedAt = checkedAt,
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

    /**
     * 下载前预检：先计算「标签版本 vs 本机版本」、已知签名指纹、SHA-256 摘要、候选镜像线路，
     * 由界面弹出确认框后再真正入队下载。
     */
    fun openPrecheck(release: ReleaseInfo, asset: ReleaseAsset) {
        val repo = ref ?: return
        val taskId = taskIdFor(release, asset) ?: return
        val existing = DownloadCenter.manager.tasks.value[taskId]
        if (existing != null && existing.status == DownloadStatus.PAUSED) {
            if (DownloadCenter.manager.resume(taskId)) startDownloadNotification(appContext, taskId)
            return
        }
        if (existing != null && existing.status != DownloadStatus.FAILED) return
        viewModelScope.launch {
            val state = _state.value
            val isApk = asset.name.endsWith(".apk", ignoreCase = true)
            val targetVersion = VersionExtractor.fromRelease(release.tagName, release.name, asset.name)
            val installedName = state.installedVersionName
            val installedCode = state.installedVersionCode
            val bound = packageName.isNotBlank()
            val relation = when {
                !bound -> PrecheckRelation.NOT_BOUND
                targetVersion == null || installedName.isBlank() -> PrecheckRelation.UNKNOWN
                else -> when {
                    VersionComparator.compareVersions(targetVersion, installedName) > 0 -> PrecheckRelation.NEWER
                    VersionComparator.compareVersions(targetVersion, installedName) == 0 -> PrecheckRelation.SAME
                    else -> PrecheckRelation.OLDER
                }
            }
            val knownSigners = if (bound) {
                runCatching { signatureRepo.list(packageName).map { it.signerSha256 } }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val warning = buildList {
                if (!isApk) add("非 APK 产物：下载后仅保存到下载目录，不会触发安装。")
                if (isApk) {
                    when (relation) {
                        PrecheckRelation.OLDER -> add("标签版本 $targetVersion 低于本机 $installedName：系统可能拒绝覆盖安装，需要先卸载现有版本（会丢失应用数据）。")
                        PrecheckRelation.SAME -> add("标签版本与本机相同（$installedName），安装后可能提示已安装。")
                        PrecheckRelation.NOT_BOUND -> add("未绑定本机应用：仅下载保存，不会自动安装。")
                        PrecheckRelation.UNKNOWN -> if (installedCode > 0L) add("无法从标签判断新旧，下载后会读取 APK 内 versionCode 与本机 $installedCode 复核。")
                        PrecheckRelation.NEWER -> Unit
                    }
                }
                if (asset.digest.isNullOrBlank()) add("Release 未提供 SHA-256 摘要：下载完成后仍会校验 APK 签名一致性。")
                if (bound && knownSigners.isEmpty()) add("尚未记录该应用的签名指纹：首次校验通过后会记录，后续签名不一致会被阻止。")
            }.joinToString(" ").ifBlank { null }
            val mirrors = github.mirrorRouter.endpoints(MirrorKind.ASSET, asset.downloadUrl).map { it.mirrorName }
            AppLogger.info(
                "Detail",
                "打开下载预检：${asset.name}",
                "${repo.fullName} ${release.tagName}，关系=${relation.name}，已知签名=${knownSigners.size} 个，线路=${mirrors.joinToString(">")}",
            )
            _state.update {
                it.copy(
                    precheck = AssetPrecheck(
                        releaseId = release.id,
                        releaseTag = release.tagName,
                        releaseTitle = release.displayTitle,
                        asset = asset,
                        isApk = isApk,
                        targetVersionName = targetVersion,
                        installedVersionName = installedName,
                        installedVersionCode = installedCode,
                        knownSigners = knownSigners,
                        relation = relation,
                        warning = warning,
                        mirrorNames = mirrors,
                    ),
                )
            }
        }
    }

    fun confirmPrecheck() {
        val pre = _state.value.precheck ?: return
        _state.update { it.copy(precheck = null) }
        startDownload(pre.releaseId, pre.asset)
    }

    fun dismissPrecheck() = _state.update { it.copy(precheck = null) }

    /** 下载指定版本的任意发布产物（APK 会在完成后校验并提示安装，其他产物保存到下载目录）。 */
    private fun startDownload(releaseId: Long, asset: ReleaseAsset) {
        val repo = ref ?: return
        val taskId = "detail:${repo.fullName}:$releaseId:${asset.id}"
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
            _state.update {
                it.copy(
                    installPrompt = DetailInstallPrompt(
                        apkPath = file.absolutePath,
                        message = "无法解析该 APK，文件可能损坏或不是有效的 Android 安装包。",
                        needsUninstall = false,
                        blocked = true,
                    ),
                )
            }
            return
        }
        val installedCode = _state.value.installedVersionCode
        val bound = packageName.isNotBlank()
        val packageMismatch = bound && summary.packageName != packageName
        val verdict = if (bound && !packageMismatch) {
            runCatching { signatureRepo.verify(packageName, summary.signerSha256, "download:${task.repoFullName}") }
                .getOrDefault(SignatureVerdict.NEW)
        } else {
            null
        }
        val signedMismatch = verdict == SignatureVerdict.MISMATCH
        val lower = installedCode > 0 && summary.versionCode < installedCode
        val needsUninstall = bound && !packageMismatch && !signedMismatch && lower
        val blocked = packageMismatch || signedMismatch
        val message = buildString {
            append("APK 解析完成：${summary.packageName} ${summary.versionName}（versionCode=${summary.versionCode}）。")
            summary.signerSha256?.let { append("\n签名 SHA-256：${it.chunked(8).joinToString(":")}") }
            when (verdict) {
                SignatureVerdict.NEW -> append("\n签名校验：首次记录该应用的签名指纹。")
                SignatureVerdict.TRUSTED -> append("\n签名校验：与历史记录一致。")
                SignatureVerdict.MISMATCH -> append("\n签名校验：与本机已装/历史记录不一致，已阻止安装。")
                null -> Unit
            }
            if (packageMismatch) append("\n注意：该 APK 包名与当前绑定的应用（$packageName）不一致，已阻止安装。")
            if (needsUninstall) append("\n注意：versionCode 低于本机版本，系统会拒绝覆盖安装，需先卸载旧版本（会丢数据）。")
            if (bound && !packageMismatch && installedCode > 0 && summary.versionCode == installedCode) append("\n提示：versionCode 与本机相同，无需重复安装。")
            append("\n保存位置：${task.exportedPath ?: file.absolutePath}")
        }
        AppLogger.info(
            "Detail",
            "APK 校验：blocked=$blocked, needsUninstall=$needsUninstall",
            "${summary.packageName} ${summary.versionName}（${summary.versionCode}），签名=$verdict",
        )
        _state.update {
            it.copy(
                installPrompt = DetailInstallPrompt(
                    apkPath = file.absolutePath,
                    message = message,
                    needsUninstall = needsUninstall,
                    blocked = blocked,
                    packageName = summary.packageName,
                ),
            )
        }
    }

    fun confirmInstall() {
        val prompt = _state.value.installPrompt ?: return
        if (prompt.blocked) {
            _state.update { it.copy(installPrompt = null) }
            return
        }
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

    /** 降级安装：调起系统卸载旧版本，返回后用户再点安装。 */
    fun uninstallOldVersion() {
        val prompt = _state.value.installPrompt ?: return
        if (prompt.packageName.isBlank()) return
        val launched = DownloadCenter.installHelper.uninstall(prompt.packageName)
        _state.update {
            it.copy(
                message = if (launched) "已调起系统卸载，完成后返回点击「安装」" else "无法调起系统卸载界面",
                installPrompt = if (launched) {
                    prompt.copy(
                        needsUninstall = false,
                        message = prompt.message + "\n已请求卸载旧版本，完成后点击「安装」。",
                    )
                } else {
                    prompt
                },
            )
        }
    }

    fun dismissInstallPrompt() = _state.update { it.copy(installPrompt = null) }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
