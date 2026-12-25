package com.github.updatemanager.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.apk.ApkDetails
import com.github.updatemanager.core.apk.ApkInspector
import com.github.updatemanager.core.apk.ApkScanner
import com.github.updatemanager.core.apk.ApkSignatures
import com.github.updatemanager.core.download.DownloadCenter
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.DownloadRecord
import com.github.updatemanager.core.model.SignatureVerdict
import com.github.updatemanager.core.storage.DownloadHistoryRepository
import com.github.updatemanager.core.storage.SignatureRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class HistoryItem(
    val record: DownloadRecord,
    val exists: Boolean,
    val installedVersionName: String = "",
    val installedVersionCode: Long = 0L,
)

data class HistoryInstallPrompt(
    val apkPath: String,
    val packageName: String,
    val message: String,
    val needsUninstall: Boolean,
    val blocked: Boolean,
)

data class DownloadsHistoryUiState(
    val loading: Boolean = true,
    val items: List<HistoryItem> = emptyList(),
    val prompt: HistoryInstallPrompt? = null,
    val details: ApkDetails? = null,
    val detailsTitle: String = "",
    val message: String? = null,
)

/**
 * 下载历史与旧版回滚：列出每次下载完成记录，可对仍在磁盘上的 APK 重新校验签名并安装，
 * 实现「回到旧版本」（versionCode 更低时会引导先卸载，再安装）。
 */
class DownloadsHistoryViewModel(
    private val historyRepo: DownloadHistoryRepository,
    private val inspector: ApkInspector,
    private val scanner: ApkScanner,
    private val signatureRepo: SignatureRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(DownloadsHistoryUiState())
    val state: StateFlow<DownloadsHistoryUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val records = runCatching { historyRepo.getAll() }.getOrDefault(emptyList())
            val items = records.map { record ->
                val exists = record.filePath.isNotBlank() && File(record.filePath).exists()
                val installed = if (record.packageName.isNotBlank()) {
                    runCatching { scanner.find(record.packageName) }.getOrNull()
                } else {
                    null
                }
                HistoryItem(
                    record = record,
                    exists = exists,
                    installedVersionName = installed?.versionName.orEmpty(),
                    installedVersionCode = installed?.versionCode ?: 0L,
                )
            }
            _state.update { it.copy(loading = false, items = items) }
        }
    }

    fun prepareInstall(item: HistoryItem) {
        val record = item.record
        viewModelScope.launch {
            val file = File(record.filePath)
            if (!file.exists()) {
                _state.update { it.copy(message = "APK 文件已不存在（可能被缓存清理删除）") }
                return@launch
            }
            val summary = inspector.inspect(file)
            if (summary == null) {
                _state.update {
                    it.copy(
                        prompt = HistoryInstallPrompt(
                            apkPath = file.absolutePath,
                            packageName = record.packageName,
                            message = "无法解析该 APK，文件可能已损坏。",
                            needsUninstall = false,
                            blocked = true,
                        ),
                    )
                }
                return@launch
            }
            val bound = record.packageName.isNotBlank()
            val packageMismatch = bound && summary.packageName != record.packageName
            val verdict = if (bound && !packageMismatch) {
                runCatching { signatureRepo.verify(record.packageName, summary.signerSha256, "history:${record.id}") }
                    .getOrDefault(SignatureVerdict.NEW)
            } else {
                null
            }
            val signedMismatch = verdict == SignatureVerdict.MISMATCH
            val installed = runCatching { scanner.find(summary.packageName) }.getOrNull()
            val lower = installed != null && summary.versionCode < installed.versionCode
            val blocked = packageMismatch || signedMismatch
            val message = buildString {
                append("APK：${summary.packageName} ${summary.versionName}（versionCode=${summary.versionCode}）")
                summary.signerSha256?.let { append("\n签名 SHA-256：${ApkSignatures.formatForDisplay(it)}") }
                when (verdict) {
                    SignatureVerdict.NEW -> append("\n签名校验：首次记录该应用的签名指纹。")
                    SignatureVerdict.TRUSTED -> append("\n签名校验：与历史记录一致。")
                    SignatureVerdict.MISMATCH -> append("\n签名校验：与本机已装/历史记录不一致，已阻止安装。")
                    null -> Unit
                }
                if (packageMismatch) append("\n注意：APK 包名与下载记录中的应用（${record.packageName}）不一致，已阻止安装。")
                if (installed != null) {
                    append("\n本机当前：${installed.versionName}（versionCode=${installed.versionCode}）")
                } else {
                    append("\n本机当前：未安装")
                }
                if (lower) append("\n注意：该版本低于本机版本，属于降级回滚，系统会拒绝覆盖安装，需要先卸载现有版本（会丢失应用数据）。")
                append("\n来源仓库：${record.repoFullName}")
                append("\n文件位置：${file.absolutePath}")
            }
            AppLogger.info(
                "History",
                "准备安装历史 APK：${record.assetName}",
                "package=${summary.packageName}, versionCode=${summary.versionCode}, blocked=$blocked, downgrade=$lower, sign=$verdict",
            )
            _state.update {
                it.copy(
                    prompt = HistoryInstallPrompt(
                        apkPath = file.absolutePath,
                        packageName = summary.packageName,
                        message = message,
                        needsUninstall = lower && !blocked,
                        blocked = blocked,
                    ),
                )
            }
        }
    }

    fun confirmPrompt() {
        val prompt = _state.value.prompt ?: return
        val helper = DownloadCenter.installHelper
        when {
            prompt.blocked -> _state.update { it.copy(prompt = null) }
            prompt.needsUninstall -> {
                val launched = helper.uninstall(prompt.packageName)
                _state.update {
                    it.copy(
                        message = if (launched) "已调起系统卸载，完成后返回点击安装" else "无法调起系统卸载界面",
                        prompt = if (launched) {
                            prompt.copy(
                                needsUninstall = false,
                                message = prompt.message + "\n已请求卸载旧版本；卸载完成后点击「安装」。",
                            )
                        } else {
                            prompt
                        },
                    )
                }
            }
            !helper.canInstallPackages() -> {
                helper.openInstallPermissionSettings()
                _state.update { it.copy(message = "请先允许本应用「安装未知应用」，返回后再点击安装") }
            }
            else -> {
                val launched = helper.install(File(prompt.apkPath))
                AppLogger.info("History", "调起系统安装器安装历史 APK", "package=${prompt.packageName}, launched=$launched")
                _state.update {
                    it.copy(
                        message = if (launched) "已调起系统安装器" else "无法调起系统安装器",
                        prompt = if (launched) null else it.prompt,
                    )
                }
            }
        }
    }

    fun dismissPrompt() = _state.update { it.copy(prompt = null) }

    /** 解析 APK 的权限、导出组件、ABI、SDK 等信息，供预检面板展示。 */
    fun showDetails(item: HistoryItem) {
        viewModelScope.launch {
            val file = File(item.record.filePath)
            if (!file.exists()) {
                _state.update { it.copy(message = "APK 文件已不存在（可能被缓存清理删除）") }
                return@launch
            }
            val details = inspector.inspectDetails(file)
            if (details == null) {
                _state.update { it.copy(message = "无法解析该 APK 详情") }
                return@launch
            }
            AppLogger.info(
                "History",
                "查看 APK 详情：${item.record.assetName}",
                "权限 ${details.permissions.size} 个（危险 ${details.dangerousCount}），组件 ${details.components.size} 个（导出 ${details.exportedCount}），ABI=${details.abis.joinToString(",")}",
            )
            _state.update { it.copy(details = details, detailsTitle = item.record.assetName) }
        }
    }

    fun dismissDetails() = _state.update { it.copy(details = null, detailsTitle = "") }

    fun deleteRecord(item: HistoryItem) {
        viewModelScope.launch {
            runCatching { historyRepo.delete(item.record.id) }
            AppLogger.info("History", "删除下载历史记录", item.record.assetName)
            load()
            _state.update { it.copy(message = "已删除该条下载记录（不删除 APK 文件）") }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            runCatching { historyRepo.clear() }
            AppLogger.info("History", "清空下载历史记录")
            load()
            _state.update { it.copy(message = "已清空下载历史（不删除 APK 文件）") }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
