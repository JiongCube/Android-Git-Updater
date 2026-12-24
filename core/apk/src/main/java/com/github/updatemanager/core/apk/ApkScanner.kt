package com.github.updatemanager.core.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.github.updatemanager.core.model.InstalledApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ApkScanner(private val context: Context) {

    suspend fun scan(includeSystem: Boolean = false): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
        }
        packages.mapNotNull { info ->
            val appInfo: ApplicationInfo = info.applicationInfo ?: return@mapNotNull null
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSystem && !includeSystem) return@mapNotNull null
            val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(info.packageName)
            InstalledApp(
                packageName = info.packageName,
                label = label,
                versionName = info.versionName ?: "",
                versionCode = PackageInfoCompat.getLongVersionCode(info),
                signerSha256 = ApkSignatures.sha256(info),
                firstInstallTime = info.firstInstallTime,
                lastUpdateTime = info.lastUpdateTime,
                isSystem = isSystem,
            )
        }.sortedBy { it.label.lowercase() }
    }

    suspend fun find(packageName: String): InstalledApp? {
        val pm = context.packageManager
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            val appInfo = info.applicationInfo ?: return@runCatching null
            InstalledApp(
                packageName = info.packageName,
                label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(info.packageName),
                versionName = info.versionName ?: "",
                versionCode = PackageInfoCompat.getLongVersionCode(info),
                signerSha256 = ApkSignatures.sha256(info),
                firstInstallTime = info.firstInstallTime,
                lastUpdateTime = info.lastUpdateTime,
                isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            )
        }.getOrNull()
    }
}
