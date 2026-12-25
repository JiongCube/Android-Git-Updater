package com.github.updatemanager.core.storage.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "watched_repos")
data class WatchedRepoEntity(
    @PrimaryKey val repoFullName: String,
    val owner: String,
    val name: String,
    val includePrerelease: Boolean = false,
    val addedAt: Long = 0L,
    val lastCheckedAt: Long? = null,
    val lastError: String? = null,
)

@Serializable
@Entity(tableName = "app_bindings")
data class AppBindingEntity(
    @PrimaryKey val packageName: String,
    val repoFullName: String,
    val appLabel: String = "",
    val installedVersionName: String = "",
    val installedVersionCode: Long = 0L,
    val signerSha256: String? = null,
    val updatedAt: Long = 0L,
    val trackOnly: Boolean = false,
)

@Serializable
@Entity(tableName = "release_cache_meta")
data class ReleaseCacheMetaEntity(
    @PrimaryKey val repoFullName: String,
    val etag: String? = null,
    val fetchedAt: Long = 0L,
)

/** 每个 Release 单独一行存储，避免整仓 releasesJson 单行超过 CursorWindow 上限（约 2MB）导致读取失败。 */
@Serializable
@Entity(tableName = "release_cache_entries", primaryKeys = ["repoFullName", "position"])
data class ReleaseCacheEntryEntity(
    val repoFullName: String,
    val position: Int,
    val payload: String,
)

/** 已安装应用的版本变更记录（由检查更新/后台检查发现版本变化时写入）。 */
@Serializable
@Entity(tableName = "app_version_history")
data class AppVersionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String = "",
    val appLabel: String = "",
    val repoFullName: String = "",
    val previousVersionName: String = "",
    val previousVersionCode: Long = 0L,
    val newVersionName: String = "",
    val newVersionCode: Long = 0L,
    val changedAt: Long = 0L,
    val source: String = "",
)

@Serializable
@Entity(tableName = "signatures", primaryKeys = ["packageName", "signerSha256"])
data class SignatureEntity(
    val packageName: String,
    val signerSha256: String,
    val firstSeenAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val source: String = "",
)

@Serializable
@Entity(tableName = "translation_cache", primaryKeys = ["releaseId", "language", "engine"])
data class TranslationCacheEntity(
    val releaseId: Long,
    val language: String,
    val engine: String,
    val text: String,
    val createdAt: Long = 0L,
)

@Serializable
@Entity(tableName = "translation_content_cache", primaryKeys = ["contentHash", "language", "engine"])
data class TranslationContentEntity(
    /** 原文（规范化后）的 SHA-256，相同原文在不同仓库/版本之间共享译文缓存。 */
    val contentHash: String,
    val language: String,
    val engine: String,
    val text: String,
    val preview: String = "",
    val sourceLength: Int = 0,
    val createdAt: Long = 0L,
)

@Serializable
@Entity(tableName = "download_history")
data class DownloadRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String = "",
    val repoFullName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val assetName: String = "",
    val filePath: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val completedAt: Long = 0L,
)

@Serializable
@Entity(tableName = "favorite_repos")
data class FavoriteRepoEntity(
    @PrimaryKey val repoFullName: String,
    val note: String = "",
    val groupLabel: String = "",
    val createdAt: Long = 0L,
)

@Serializable
@Entity(tableName = "skipped_versions", primaryKeys = ["packageName", "repoFullName"])
data class SkippedVersionEntity(
    val packageName: String,
    val repoFullName: String,
    val tagName: String,
    val versionName: String? = null,
    val skippedAt: Long = 0L,
)

@Serializable
@Entity(tableName = "asset_rules")
data class AssetRuleEntity(
    @PrimaryKey val id: String,
    val label: String = "",
    val repoPattern: String = ".*",
    val assetPattern: String = "",
    val excludePattern: String = "",
    val builtIn: Boolean = false,
)

/** 进行中的下载任务（用于进程被杀后恢复断点续传）。 */
@Serializable
@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey val taskId: String,
    val packageName: String = "",
    val repoFullName: String = "",
    val assetName: String = "",
    /** URL 列表，按换行分隔。 */
    val urlsJson: String = "",
    val expectedSha256: String? = null,
    val updatedAt: Long = 0L,
)
