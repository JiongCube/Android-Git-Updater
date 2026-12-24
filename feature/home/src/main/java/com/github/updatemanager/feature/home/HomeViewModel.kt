package com.github.updatemanager.feature.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.apk.ApkSignatures
import com.github.updatemanager.core.apk.UpdateResolver
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.download.DownloadRequest
import com.github.updatemanager.core.download.startDownloadNotification
import com.github.updatemanager.core.model.AppBinding
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import com.github.updatemanager.core.model.InstalledApp
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.SignatureVerdict
import com.github.updatemanager.core.model.UpdateCandidate
import com.github.updatemanager.core.model.UpdateStatus
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.storage.AssetRuleRepository
import com.github.updatemanager.core.storage.SignatureRepository
import com.github.updatemanager.core.storage.SkippedVersionRepository
import com.github.updatemanager.core.storage.WatchRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class PromptStatus { READY, DOWNGRADE, ALREADY_INSTALLED, INVALID_APK, PACKAGE_MISMATCH, SIGNATURE_MISMATCH }

data class InstallPrompt(
    val taskId: String,
    val apkPath: String,
    val packageName: String,
    val appLabel: String,
    val apkVersionName: String,
    val apkVersionCode: Long,
    val installedVersionCode: Long,
    val signatureVerdict: SignatureVerdict,
    val status: PromptStatus,
    val message: String,
)

data class HomeUiState(
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val candidates: List<UpdateCandidate> = emptyList(),
    val bindings: List<AppBinding> = emptyList(),
    val error: String? = null,
    val message: String? = null,
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val showBindDialog: Boolean = false,
    val availableApps: List<InstalledApp> = emptyList(),
    val selectedApp: InstalledApp? = null,
    val repoInput: String = "",
    val bindIncludePrerelease: Boolean = false,
    val bindError: String? = null,
    val installPrompt: InstallPrompt? = null,
) {
    val pendingCount: Int
        get() = candidates.count {
            it.status == UpdateStatus.UPDATE_AVAILABLE || it.status == UpdateStatus.PRERELEASE_AVAILABLE
        }
}

class HomeViewModel(
    private val appContext: Context,
    private val scanner: ApkScanner,
    private val inspector: ApkInspector,
    private val watchRepo: WatchRepository,
    private val github: GithubRepository,
    private val signatureRepo: SignatureRepository,
    private val assetRuleRepo: AssetRuleRepository,
    private val skippedRepo: SkippedVersionRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val processedCompletions = ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch {
            watchRepo.observeBindings().collect { bindings ->
                _state.update { it.copy(bindings = bindings) }
            }
        }
        viewModelScope.launch {
            DownloadCenter.manager.tasks.collect { tasks ->
                _state.update { it.copy(downloads = tasks) }
                tasks.values.forEach { task ->
                    when {
                        task.status == DownloadStatus.COMPLETED && !task.filePath.isNullOrBlank() -> {
                            if (processedCompletions.add(task.taskId)) {
                                launch { handleDownloaded(task, File(task.filePath)) }
                            }
                        }
                        task.status == DownloadStatus.FAILED -> {
                            processedCompletions.remove(task.taskId)
                        }
                    }
                }
            }
        }
        refresh(forceRefresh = true)
    }

    fun refresh(forceRefresh: Boolean = true) {
        if (_state.value.refreshing) return
        viewModelScope.launch {
            AppLogger.info("Home", "开始检查更新", if (forceRefresh) "强制刷新网络数据" else "优先使用本地缓存")
            _state.update { it.copy(loading = it.candidates.isEmpty(), refreshing = true, error = null) }
            try {
                val installed = scanner.scan(includeSystem = false)
                val installedByPkg = installed.associateBy { it.packageName }
                val bindings = watchRepo.observeBindings().first()
                val rules = assetRuleRepo.rules()
                val skipped = runCatching { skippedRepo.getAll() }
                    .getOrDefault(emptyList())
                    .associateBy { "${it.packageName}@${it.repoFullName}" }
                val candidates = mutableListOf<UpdateCandidate>()
                var firstError: String? = null

                for (binding in bindings) {
                    val ref = RepoRefParser.parse(binding.repoFullName) ?: continue
                    val installedApp = installedByPkg[binding.packageName]
                    if (installedApp != null) {
                        watchRepo.refreshBindingSnapshot(installedApp)
                        if (!installedApp.signerSha256.isNullOrBlank()) {
                            signatureRepo.verify(installedApp.packageName, installedApp.signerSha256, "installed")
                        }
                    }
                    val watched = watchRepo.findWatch(ref.fullName)
                    val includePrerelease = watched?.includePrerelease ?: false
                    val app = installedApp ?: InstalledApp(
                        packageName = binding.packageName,
                        label = binding.appLabel.ifBlank { binding.packageName },
                        versionName = binding.installedVersionName,
                        versionCode = binding.installedVersionCode,
                        signerSha256 = binding.signerSha256,
                    )
                    try {
                        val releases = github.getReleases(ref, forceRefresh)
                        watchRepo.markChecked(ref.fullName, null)
                        val resolved = UpdateResolver.resolve(app, ref, releases, includePrerelease, rules)
                        val skip = skipped["${app.packageName}@${ref.fullName}"]
                        candidates += when {
                            installedApp == null -> resolved.copy(
                                status = UpdateStatus.UNKNOWN,
                                message = "本机未安装该应用（或系统不可见），无法确认当前版本",
                            )
                            skip != null && resolved.releaseTag == skip.tagName &&
                                (resolved.status == UpdateStatus.UPDATE_AVAILABLE || resolved.status == UpdateStatus.PRERELEASE_AVAILABLE) ->
                                resolved.copy(
                                    status = UpdateStatus.SKIPPED,
                                    message = "已跳过版本 ${skip.tagName}（后续新版本仍会提醒，可取消跳过）",
                                )
                            else -> resolved
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        val msg = e.message ?: "拉取 Release 失败"
                        watchRepo.markChecked(ref.fullName, msg)
                        if (firstError == null) firstError = msg
                        candidates += UpdateCandidate(
                            packageName = app.packageName,
                            appLabel = app.label,
                            repoFullName = ref.fullName,
                            installedVersionName = app.versionName,
                            installedVersionCode = app.versionCode,
                            status = UpdateStatus.ERROR,
                            message = msg,
                        )
                    }
                }
                // 固定按应用名排序：切换预发布开关时不改变卡片位置，避免界面跳动
                val sorted = candidates.sortedBy { it.appLabel.lowercase() }
                AppLogger.info("Home", "检查更新完成", "绑定 ${bindings.size} 个应用，可更新 ${sorted.count { it.status == UpdateStatus.UPDATE_AVAILABLE || it.status == UpdateStatus.PRERELEASE_AVAILABLE }} 个，已跳过 ${sorted.count { it.status == UpdateStatus.SKIPPED }} 个${if (firstError != null) "，部分失败：$firstError" else ""}")
                _state.update {
                    it.copy(
                        candidates = sorted,
                        bindings = bindings,
                        loading = false,
                        refreshing = false,
                        error = firstError,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLogger.error("Home", "检查更新失败", e)
                _state.update {
                    it.copy(loading = false, refreshing = false, error = e.message ?: "检查更新失败")
                }
            }
        }
    }

    // region 绑定流程

    fun openBindDialog() {
        _state.update {
            it.copy(
                showBindDialog = true,
                selectedApp = null,
                repoInput = "",
                bindError = null,
                bindIncludePrerelease = false,
                availableApps = emptyList(),
            )
        }
        viewModelScope.launch {
            val bound = _state.value.bindings.map { it.packageName }.toSet()
            val apps = runCatching { scanner.scan(includeSystem = false) }.getOrDefault(emptyList())
                .filter { it.packageName !in bound }
            _state.update { it.copy(availableApps = apps) }
        }
    }

    fun closeBindDialog() = _state.update { it.copy(showBindDialog = false) }

    fun selectAppForBinding(app: InstalledApp) =
        _state.update { it.copy(selectedApp = app, bindError = null) }

    fun backToAppPicker() = _state.update { it.copy(selectedApp = null, bindError = null) }

    fun setRepoInput(value: String) = _state.update { it.copy(repoInput = value, bindError = null) }

    fun setBindIncludePrerelease(value: Boolean) = _state.update { it.copy(bindIncludePrerelease = value) }

    fun confirmBind() {
        val app = _state.value.selectedApp ?: return
        val ref = RepoRefParser.parse(_state.value.repoInput)
        if (ref == null) {
            _state.update { it.copy(bindError = "地址无法识别，请输入 owner/repo、@owner/repo 或完整 GitHub 链接") }
            return
        }
        AppLogger.info("Home", "绑定应用到仓库", "${app.packageName} -> ${ref.fullName}, 含预发布=${_state.value.bindIncludePrerelease}")
        viewModelScope.launch {
            watchRepo.bind(app, ref, _state.value.bindIncludePrerelease)
            _state.update {
                it.copy(
                    showBindDialog = false,
                    selectedApp = null,
                    repoInput = "",
                    message = "已绑定 ${app.label} → ${ref.fullName}",
                )
            }
            refresh(forceRefresh = true)
        }
    }

    fun unbind(candidate: UpdateCandidate) {
        viewModelScope.launch {
            watchRepo.unbindApp(candidate.packageName)
            skippedRepo.clear(candidate.packageName)
            _state.update { it.copy(message = "已解绑 ${candidate.appLabel}") }
            refresh(forceRefresh = false)
        }
    }

    fun togglePrerelease(candidate: UpdateCandidate) {
        val next = !candidate.includePrerelease
        // 立即更新开关状态，避免用户点击后等待刷新导致开关回弹/闪烁
        _state.update { state ->
            state.copy(
                candidates = state.candidates.map {
                    if (it.packageName == candidate.packageName) it.copy(includePrerelease = next) else it
                },
            )
        }
        AppLogger.info("Home", "切换预发布开关：${candidate.appLabel}", "includePrerelease=$next")
        viewModelScope.launch {
            watchRepo.setIncludePrerelease(candidate.repoFullName, next)
            _state.update {
                it.copy(message = if (next) "已开启「${candidate.appLabel}」的预发布版本" else "已关闭「${candidate.appLabel}」的预发布版本")
            }
            refresh(forceRefresh = false)
        }
    }

    // endregion

    // region 跳过版本

    /** 跳过当前候选版本：后续新版本发布时仍会提醒；可在卡片上取消跳过。 */
    fun skipCurrentVersion(candidate: UpdateCandidate) {
        val tag = candidate.releaseTag ?: return
        val waitingStatus = if (candidate.releasePrerelease) UpdateStatus.PRERELEASE_AVAILABLE else UpdateStatus.UPDATE_AVAILABLE
        _state.update { s ->
            s.copy(
                candidates = s.candidates.map {
                    if (it.packageName == candidate.packageName) {
                        it.copy(status = UpdateStatus.SKIPPED, message = "已跳过版本 $tag（后续新版本仍会提醒，可取消跳过）")
                    } else {
                        it
                    }
                },
            )
        }
        viewModelScope.launch {
            skippedRepo.skip(candidate.packageName, candidate.repoFullName, tag, candidate.targetVersionName)
            AppLogger.info("Home", "已跳过版本：${candidate.appLabel}", "repo=${candidate.repoFullName}, tag=$tag")
            _state.update { it.copy(message = "已跳过 ${candidate.appLabel} 的版本 $tag，后续新版本仍会提醒") }
            refresh(forceRefresh = false)
        }
    }

    fun unskipVersion(candidate: UpdateCandidate) {
        val restored = if (candidate.releasePrerelease) UpdateStatus.PRERELEASE_AVAILABLE else UpdateStatus.UPDATE_AVAILABLE
        _state.update { s ->
            s.copy(
                candidates = s.candidates.map {
                    if (it.packageName == candidate.packageName) it.copy(status = restored, message = null) else it
                },
            )
        }
        viewModelScope.launch {
            skippedRepo.clear(candidate.packageName)
            AppLogger.info("Home", "取消跳过版本：${candidate.appLabel}")
            _state.update { it.copy(message = "已取消跳过 ${candidate.appLabel}") }
            refresh(forceRefresh = false)
        }
    }

    // endregion

    // region 下载与安装

    fun taskId(candidate: UpdateCandidate): String =
        "home:${candidate.repoFullName}:${candidate.releaseId}:${candidate.asset?.id}"

    fun download(candidate: UpdateCandidate) {
        val asset = candidate.asset ?: return
        val taskId = taskId(candidate)
        val existing = DownloadCenter.manager.tasks.value[taskId]
        if (existing != null && existing.status == DownloadStatus.PAUSED) {
            if (DownloadCenter.manager.resume(taskId)) startDownloadNotification(appContext, taskId)
            return
        }
        if (existing != null && existing.status != DownloadStatus.FAILED) return
        val urls = github.mirrorRouter.endpoints(MirrorKind.ASSET, asset.downloadUrl).map { it.url }
        val request = DownloadRequest(
            taskId = taskId,
            packageName = candidate.packageName,
            repoFullName = candidate.repoFullName,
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

    fun dismissInstallPrompt() = _state.update { it.copy(installPrompt = null) }

    fun installPromptAction() {
        val prompt = _state.value.installPrompt ?: return
        val helper = DownloadCenter.installHelper
        when (prompt.status) {
            PromptStatus.READY -> {
                if (!helper.canInstallPackages()) {
                    AppLogger.warn("Install", "缺少安装未知应用权限，跳转授权页")
                    helper.openInstallPermissionSettings()
                    _state.update { it.copy(message = "请先允许本应用「安装未知应用」，返回后再点击安装") }
                    return
                }
                val launched = helper.install(File(prompt.apkPath))
                AppLogger.info("Install", "调起系统安装器", "apk=${prompt.appLabel} ${prompt.apkVersionName} (${prompt.apkVersionCode}), launched=$launched")
                _state.update {
                    it.copy(
                        message = if (launched) "已调起系统安装器" else "无法调起系统安装器",
                        installPrompt = if (launched) null else it.installPrompt,
                    )
                }
            }
            PromptStatus.DOWNGRADE -> {
                val launched = helper.uninstall(prompt.packageName)
                _state.update {
                    it.copy(
                        message = if (launched) "请在系统界面确认卸载，完成后返回点击「安装」" else "无法调起系统卸载界面",
                        installPrompt = if (launched) {
                            it.installPrompt?.copy(
                                status = PromptStatus.READY,
                                message = "已请求卸载旧版本。卸载完成后点击「安装」即可安装已下载的 APK（versionCode=${prompt.apkVersionCode}）。",
                            )
                        } else {
                            it.installPrompt
                        },
                    )
                }
            }
            PromptStatus.ALREADY_INSTALLED, PromptStatus.INVALID_APK, PromptStatus.PACKAGE_MISMATCH, PromptStatus.SIGNATURE_MISMATCH ->
                _state.update { it.copy(installPrompt = null) }
        }
    }

    private suspend fun handleDownloaded(task: DownloadProgress, file: File) {
        val pkg = task.packageName
        val binding = watchRepo.bindingFor(pkg)
        val installed = scanner.find(pkg)
        val installedVersionCode = installed?.versionCode ?: binding?.installedVersionCode ?: -1L
        val label = installed?.label ?: binding?.appLabel ?: pkg

        val summary = inspector.inspect(file)
        if (summary == null) {
            _state.update {
                it.copy(
                    installPrompt = InstallPrompt(
                        taskId = task.taskId,
                        apkPath = file.absolutePath,
                        packageName = pkg,
                        appLabel = label,
                        apkVersionName = "未知",
                        apkVersionCode = -1L,
                        installedVersionCode = installedVersionCode,
                        signatureVerdict = SignatureVerdict.NEW,
                        status = PromptStatus.INVALID_APK,
                        message = "无法解析该 APK，文件可能损坏或不是有效的 Android 安装包。",
                    ),
                )
            }
            return
        }
        if (summary.packageName != pkg) {
            _state.update {
                it.copy(
                    installPrompt = InstallPrompt(
                        taskId = task.taskId,
                        apkPath = file.absolutePath,
                        packageName = pkg,
                        appLabel = label,
                        apkVersionName = summary.versionName,
                        apkVersionCode = summary.versionCode,
                        installedVersionCode = installedVersionCode,
                        signatureVerdict = SignatureVerdict.NEW,
                        status = PromptStatus.PACKAGE_MISMATCH,
                        message = "下载文件的包名为 ${summary.packageName}，与绑定的 $pkg 不一致，已阻止安装。",
                    ),
                )
            }
            return
        }

        val verdict = signatureRepo.verify(pkg, summary.signerSha256, "download:${task.repoFullName}")
        val prompt = when {
            verdict == SignatureVerdict.MISMATCH -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.SIGNATURE_MISMATCH,
                message = "APK 签名指纹与本机已安装版本不一致（可能是第三方重打包或镜像篡改），已阻止安装。",
            )
            installedVersionCode > 0 && summary.versionCode < installedVersionCode -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.DOWNGRADE,
                message = "目标版本 versionCode=${summary.versionCode} 低于本机 ${installedVersionCode}，Android 会拒绝覆盖安装。需要先卸载现有版本再安装（会丢失应用数据）。",
            )
            installedVersionCode > 0 && summary.versionCode == installedVersionCode -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.ALREADY_INSTALLED,
                message = "APK 版本与本机一致（versionCode=${summary.versionCode}），无需重复安装。",
            )
            else -> InstallPrompt(
                taskId = task.taskId,
                apkPath = file.absolutePath,
                packageName = pkg,
                appLabel = label,
                apkVersionName = summary.versionName,
                apkVersionCode = summary.versionCode,
                installedVersionCode = installedVersionCode,
                signatureVerdict = verdict,
                status = PromptStatus.READY,
                message = buildString {
                    append("APK 校验通过：${summary.packageName} ${summary.versionName}（versionCode=${summary.versionCode}）")
                    append("\n签名 SHA-256：${ApkSignatures.formatForDisplay(summary.signerSha256)}")
                    append("\n签名校验：")
                    append(if (verdict == SignatureVerdict.NEW) "首次记录该应用的签名指纹" else "与历史记录一致")
                    append("\n本机当前：${installed?.versionName ?: binding?.installedVersionName?.ifBlank { "未知" } ?: "未安装"}（versionCode=$installedVersionCode）")
                    append("\n保存位置：${task.exportedPath ?: file.absolutePath}")
                },
            )
        }
        AppLogger.info(
            "Install",
            "APK 校验结果：${prompt.status.name}",
            "${prompt.packageName} ${prompt.apkVersionName}（versionCode=${prompt.apkVersionCode}），签名=${prompt.signatureVerdict.name}",
        )
        _state.update { it.copy(installPrompt = prompt) }
    }

    // endregion

    fun dismissMessage() = _state.update { it.copy(message = null) }

}
