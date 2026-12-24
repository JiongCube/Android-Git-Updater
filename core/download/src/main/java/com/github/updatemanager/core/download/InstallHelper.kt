package com.github.updatemanager.core.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * 安装相关工具：
 * - 引导授予「安装未知应用」权限；
 * - 用 FileProvider 构造系统安装器 Intent；
 * - 提供卸载引导（降级安装需先卸载）。
 */
class InstallHelper(
    private val context: Context,
    private val fileProviderAuthority: String,
) {
    private val appContext = context.applicationContext

    fun canInstallPackages(): Boolean = appContext.packageManager.canRequestPackageInstalls()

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

    /** 构造系统安装器 Intent；若未获得安装未知应用权限则返回 null。 */
    fun buildInstallIntent(apkFile: File): Intent? {
        if (!apkFile.exists()) return null
        if (!canInstallPackages()) return null
        val uri: Uri = FileProvider.getUriForFile(appContext, fileProviderAuthority, apkFile)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** 启动系统安装器；返回 true 表示已成功发出 Intent，false 表示缺少权限或文件不存在。 */
    fun install(apkFile: File): Boolean {
        val intent = buildInstallIntent(apkFile) ?: return false
        return runCatching {
            appContext.startActivity(intent)
            true
        }.getOrDefault(false)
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
