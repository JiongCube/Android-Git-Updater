package com.github.updatemanager.core.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.github.updatemanager.core.model.AppLogger
import java.io.File

/**
 * 安装相关工具：
 * - 引导授予「安装未知应用」权限；
 * - Shizuku 静默安装（开启且已授权时优先尝试，失败自动回退系统安装器）；
 * - 用 FileProvider 构造系统安装器 Intent；
 * - 提供卸载引导（降级安装需先卸载）。
 */
class InstallHelper(
    private val context: Context,
    private val fileProviderAuthority: String,
) {
    private val appContext = context.applicationContext

    /** 是否启用 Shizuku 静默安装；由 AppGraph 根据设置同步。 */
    @Volatile
    var useShizuku: Boolean = false

    /** 最近一次安装失败的原因（供界面提示）。 */
    @Volatile
    var lastError: String? = null

    private fun shizukuReady(): Boolean = useShizuku && ShizukuSupport.isReady()

    /**
     * 是否具备安装能力：系统「安装未知应用」已授权，或 Shizuku 已就绪可用。
     */
    fun canInstallPackages(): Boolean = shizukuReady() || appContext.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(intent) }
    }

    fun openAppDetailsSettings(packageName: String) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(intent) }
    }

    /** 构造系统安装器 Intent；若未获得「安装未知应用」权限则返回 null。 */
    fun buildInstallIntent(apkFile: File): Intent? {
        if (!apkFile.exists()) return null
        if (!appContext.packageManager.canRequestPackageInstalls()) return null
        val uri: Uri = FileProvider.getUriForFile(appContext, fileProviderAuthority, apkFile)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * 安装 APK：优先尝试 Shizuku 静默安装（成功则无需系统安装器界面），
     * 不可用/失败时回退系统安装器；返回 true 表示已成功安装或已成功调起系统安装器。
     */
    fun install(apkFile: File): Boolean {
        lastError = null
        if (!apkFile.exists()) {
            lastError = "APK 文件不存在"
            return false
        }
        if (shizukuReady()) {
            AppLogger.info("Install", "尝试 Shizuku 静默安装", apkFile.name)
            if (ShizukuSupport.install(apkFile)) return true
            lastError = "Shizuku 静默安装失败，已回退系统安装器"
            AppLogger.warn("Install", "Shizuku 静默安装失败，回退系统安装器")
        }
        val intent = buildInstallIntent(apkFile)
        if (intent == null) {
            if (lastError == null) lastError = "缺少「安装未知应用」权限"
            return false
        }
        return runCatching {
            appContext.startActivity(intent)
            true
        }.onFailure { lastError = it.message ?: "无法调起系统安装器" }.getOrDefault(false)
    }

    /**
     * 仅静默安装（不弹系统安装器）：用于充电 + Wi-Fi 自动更新场景。
     * 只在 Shizuku 已授权且安装成功时返回 true；否则返回 false 并记录原因，不打扰用户。
     */
    fun installSilently(apkFile: File): Boolean {
        lastError = null
        if (!apkFile.exists()) {
            lastError = "APK 文件不存在"
            return false
        }
        if (!shizukuReady()) {
            lastError = "Shizuku 不可用，跳过静默安装"
            AppLogger.info("Install", "自动更新跳过静默安装：Shizuku 未就绪", apkFile.name)
            return false
        }
        return ShizukuSupport.install(apkFile)
    }

    fun buildUninstallIntent(packageName: String): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun uninstall(packageName: String): Boolean = runCatching {
        appContext.startActivity(buildUninstallIntent(packageName))
        true
    }.getOrDefault(false)

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
