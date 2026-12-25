package com.github.updatemanager.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class UpdateStatus {
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    PRERELEASE_AVAILABLE,
    NO_ASSET,
    UNKNOWN,
    ERROR,
    SKIPPED,
    /** 仅关注仓库：不绑定本机应用，只展示仓库最新 Release。 */
    TRACK_ONLY,
}

@Serializable
data class WatchedRepo(
    val owner: String,
    val name: String,
    val includePrerelease: Boolean = false,
    val addedAt: Long = 0L,
    val lastCheckedAt: Long? = null,
    val lastError: String? = null,
) {
    val fullName: String get() = "$owner/$name"
    val ref: RepoRef get() = RepoRef(owner, name)
}

@Serializable
data class AppBinding(
    val packageName: String,
    val repoFullName: String,
    val appLabel: String = "",
    val installedVersionName: String = "",
    val installedVersionCode: Long = 0L,
    val signerSha256: String? = null,
    val updatedAt: Long = 0L,
    /** 仅关注仓库（不绑定本机应用）；此时 packageName 为合成值 repo:owner/name。 */
    val trackOnly: Boolean = false,
) {
    val isTrackOnly: Boolean get() = trackOnly || packageName.startsWith("repo:")
}

@Serializable
data class UpdateCandidate(
    val packageName: String,
    val appLabel: String,
    val repoFullName: String,
    val installedVersionName: String,
    val installedVersionCode: Long,
    val installedSignerSha256: String? = null,
    val releaseId: Long? = null,
    val releaseTag: String? = null,
    val releaseTitle: String? = null,
    val releasePublishedAt: String? = null,
    val releasePrerelease: Boolean = false,
    val targetVersionName: String? = null,
    val asset: ReleaseAsset? = null,
    val assetCount: Int = 0,
    val includePrerelease: Boolean = false,
    val status: UpdateStatus = UpdateStatus.UNKNOWN,
    val message: String? = null,
    val trackOnly: Boolean = false,
    /** 目标版本更新日志正文（Markdown），用于主界面「更新内容」弹层。 */
    val releaseBody: String = "",
)

@Serializable
enum class DownloadStatus { QUEUED, RUNNING, PAUSED, VERIFYING, COMPLETED, FAILED, CANCELED }

@Serializable
data class DownloadProgress(
    val taskId: String,
    val packageName: String,
    val repoFullName: String,
    val assetName: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val filePath: String? = null,
    /** 最终保存位置：默认是应用专属下载目录的绝对路径；设置自定义目录后为自定义目录内的文件说明。 */
    val exportedPath: String? = null,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

@Serializable
data class DownloadRecord(
    val id: Long = 0,
    val packageName: String = "",
    val repoFullName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0,
    val assetName: String = "",
    val filePath: String = "",
    val sizeBytes: Long = 0,
    val sha256: String? = null,
    val completedAt: Long = 0,
)

enum class SignatureVerdict { NEW, TRUSTED, MISMATCH }

@Serializable
data class SignatureRecord(
    val packageName: String,
    val signerSha256: String,
    val firstSeenAt: Long = 0,
    val lastSeenAt: Long = 0,
    val source: String = "",
)

/** Release asset 匹配规则，支持用户自定义以及 Obtainium 众包配置导入。 */
@Serializable
data class AssetRule(
    val id: String = "",
    val label: String = "通用 APK",
    /** 仓库名正则，匹配 "owner/name"。 */
    val repoPattern: String = ".*",
    /** 资产文件名正则。 */
    val assetPattern: String = """.*\.apk$""",
    /** 需要排除的资产文件名正则。 */
    val excludePattern: String = """(?i).*(\.sha\d*|\.md5|checksums?|\.zip$|\.txt$).*""",
)
