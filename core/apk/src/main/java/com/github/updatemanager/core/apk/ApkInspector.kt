package com.github.updatemanager.core.apk

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.util.zip.ZipFile

data class ApkSummary(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signerSha256: String?,
)

/** 单个权限的展示信息：名称、系统标签、保护级别（普通/危险/签名/特殊）。 */
data class ApkPermission(
    val name: String,
    val label: String,
    val protection: String,
    val dangerous: Boolean,
)

/** 四大组件之一：类型、完整类名、是否导出。 */
data class ApkComponent(
    val type: String,
    val name: String,
    val exported: Boolean,
)

/** 本地 APK 的完整分析结果（不安装即可读取，用于预检面板）。 */
data class ApkDetails(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val signerSha256: String?,
    val label: String,
    val minSdk: Int,
    val targetSdk: Int,
    val debuggable: Boolean,
    val installLocation: String,
    val abis: List<String>,
    val permissions: List<ApkPermission>,
    val components: List<ApkComponent>,
    val activityCount: Int,
    val serviceCount: Int,
    val receiverCount: Int,
    val providerCount: Int,
) {
    val dangerousCount: Int get() = permissions.count { it.dangerous }
    val exportedCount: Int get() = components.count { it.exported }
}

/** 解析本地 APK，读取 Manifest 中的真实版本、签名指纹，以及权限 / 组件 / ABI / SDK 等安装前预检信息。 */
class ApkInspector(private val context: Context) {

    @Suppress("DEPRECATION")
    fun inspect(file: File): ApkSummary? {
        if (!file.exists()) return null
        val info = archiveInfo(file, signOnlyFlags()) ?: return null
        return ApkSummary(
            packageName = info.packageName,
            versionName = info.versionName ?: "",
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            signerSha256 = ApkSignatures.sha256(info),
        )
    }

    /**
     * 深度解析 APK：权限按保护级别分类（危险权限单独标出）、导出的组件清单、原生库 ABI，
     * 以及 minSdk / targetSdk / 调试标记 / 安装位置等信息。解析失败返回 null。
     */
    @Suppress("DEPRECATION")
    fun inspectDetails(file: File): ApkDetails? {
        if (!file.exists()) return null
        val flags = signOnlyFlags() or
            PackageManager.GET_PERMISSIONS or
            PackageManager.GET_ACTIVITIES or
            PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS
        val info = archiveInfo(file, flags) ?: return null
        val pm = context.packageManager
        val appInfo = info.applicationInfo
        val path = file.absolutePath
        appInfo?.sourceDir = path
        appInfo?.publicSourceDir = path
        val label = runCatching { appInfo?.loadLabel(pm)?.toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: info.packageName

        val permissionNames = info.requestedPermissions?.toList().orEmpty()
        val permissions = permissionNames.map { name ->
            val permInfo = runCatching { pm.getPermissionInfo(name, 0) }.getOrNull()
            val protectionLevel = permInfo?.protectionLevel ?: 0
            val base = protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
            val protection = when (base) {
                PermissionInfo.PROTECTION_NORMAL -> "普通"
                PermissionInfo.PROTECTION_DANGEROUS -> "危险"
                PermissionInfo.PROTECTION_SIGNATURE -> "签名"
                else -> "特殊"
            }
            val permLabel = runCatching { permInfo?.loadLabel(pm)?.toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() && it != name } ?: name.substringAfterLast('.')
            ApkPermission(
                name = name,
                label = permLabel,
                protection = protection,
                dangerous = base == PermissionInfo.PROTECTION_DANGEROUS,
            )
        }.sortedWith(compareBy<ApkPermission> { if (it.dangerous) 0 else 1 }.thenBy { it.name })

        val activities = info.activities.orEmpty()
        val services = info.services.orEmpty()
        val receivers = info.receivers.orEmpty()
        val providers = info.providers.orEmpty()
        val components = buildList {
            activities.forEach { add(ApkComponent("Activity", it.name ?: "", it.exported)) }
            services.forEach { add(ApkComponent("Service", it.name ?: "", it.exported)) }
            receivers.forEach { add(ApkComponent("Receiver", it.name ?: "", it.exported)) }
            providers.forEach { add(ApkComponent("Provider", it.name ?: "", it.exported)) }
        }
        val installLocation = when (info.installLocation) {
            PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY -> "仅内部存储"
            PackageInfo.INSTALL_LOCATION_PREFER_EXTERNAL -> "优先外部存储"
            PackageInfo.INSTALL_LOCATION_AUTO -> "自动（默认）"
            else -> "未知"
        }
        return ApkDetails(
            packageName = info.packageName,
            versionName = info.versionName ?: "",
            versionCode = PackageInfoCompat.getLongVersionCode(info),
            signerSha256 = ApkSignatures.sha256(info),
            label = label,
            minSdk = appInfo?.minSdkVersion ?: 0,
            targetSdk = appInfo?.targetSdkVersion ?: 0,
            debuggable = ((appInfo?.flags ?: 0) and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            installLocation = installLocation,
            abis = readAbis(file),
            permissions = permissions,
            components = components,
            activityCount = activities.size,
            serviceCount = services.size,
            receiverCount = receivers.size,
            providerCount = providers.size,
        )
    }

    private fun signOnlyFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

    private fun archiveInfo(file: File, flags: Int): PackageInfo? {
        val pm = context.packageManager
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(file.absolutePath, flags)
            }
        }.getOrNull()
    }

    /** 读取 APK 内 lib 目录下各 ABI 子目录中的 .so 文件，判断其支持的原生 ABI。 */
    private fun readAbis(file: File): List<String> = runCatching {
        ZipFile(file).use { zip ->
            zip.entries().asSequence().mapNotNull { entry ->
                val name = entry.name
                if (name.startsWith("lib/") && name.endsWith(".so")) name.split('/').getOrNull(1) else null
            }.filter { it.isNotBlank() }.toSet().sorted()
        }
    }.getOrDefault(emptyList())
}
