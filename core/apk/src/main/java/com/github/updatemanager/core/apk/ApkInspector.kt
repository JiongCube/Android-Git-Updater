package com.github.updatemanager.core.apk

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

data class ApkSummary(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signerSha256: String?,
)

/** 解析已下载到本地的 APK，读取 Manifest 中的真实版本与签名指纹。 */
class ApkInspector(private val context: Context) {

    @Suppress("DEPRECATION")
    fun inspect(file: File): ApkSummary? {
        if (!file.exists()) return null
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val info = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: return null
        return ApkSummary(
            packageName = info.packageName,
            versionName = info.versionName ?: "",
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            signerSha256 = ApkSignatures.sha256(info),
        )
    }
}
