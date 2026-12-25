package com.github.updatemanager.core.storage.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchDao {
    @Query("SELECT * FROM watched_repos ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<WatchedRepoEntity>>

    @Query("SELECT * FROM watched_repos ORDER BY addedAt DESC")
    suspend fun getAll(): List<WatchedRepoEntity>

    @Query("SELECT * FROM watched_repos WHERE repoFullName = :repo")
    suspend fun find(repo: String): WatchedRepoEntity?

    @Upsert
    suspend fun upsert(entity: WatchedRepoEntity)

    @Query("DELETE FROM watched_repos WHERE repoFullName = :repo")
    suspend fun delete(repo: String)

    @Query("UPDATE watched_repos SET includePrerelease = :include WHERE repoFullName = :repo")
    suspend fun setIncludePrerelease(repo: String, include: Boolean)

    @Query("UPDATE watched_repos SET lastCheckedAt = :checkedAt, lastError = :error WHERE repoFullName = :repo")
    suspend fun markChecked(repo: String, checkedAt: Long, error: String?)

    @Query("DELETE FROM watched_repos")
    suspend fun clear()
}

@Dao
interface BindingDao {
    @Query("SELECT * FROM app_bindings ORDER BY appLabel COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<AppBindingEntity>>

    @Query("SELECT * FROM app_bindings ORDER BY appLabel COLLATE NOCASE ASC")
    suspend fun getAll(): List<AppBindingEntity>

    @Query("SELECT * FROM app_bindings WHERE packageName = :packageName")
    suspend fun find(packageName: String): AppBindingEntity?

    @Query("SELECT * FROM app_bindings WHERE repoFullName = :repo")
    suspend fun findByRepo(repo: String): List<AppBindingEntity>

    @Upsert
    suspend fun upsert(entity: AppBindingEntity)

    @Query("DELETE FROM app_bindings WHERE packageName = :packageName")
    suspend fun delete(packageName: String)

    @Query("DELETE FROM app_bindings WHERE packageName = :packageName AND repoFullName = :repo")
    suspend fun deleteBinding(packageName: String, repo: String)

    @Query("DELETE FROM app_bindings")
    suspend fun clear()
}

@Dao
interface ReleaseCacheDao {
    @Query("SELECT * FROM release_cache_meta WHERE repoFullName = :repo")
    suspend fun findMeta(repo: String): ReleaseCacheMetaEntity?

    @Query("SELECT * FROM release_cache_entries WHERE repoFullName = :repo ORDER BY position ASC")
    suspend fun entries(repo: String): List<ReleaseCacheEntryEntity>

    @Upsert
    suspend fun upsertMeta(entity: ReleaseCacheMetaEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<ReleaseCacheEntryEntity>)

    @Query("DELETE FROM release_cache_entries WHERE repoFullName = :repo")
    suspend fun deleteEntries(repo: String)

    @Query("DELETE FROM release_cache_meta WHERE repoFullName = :repo")
    suspend fun deleteMeta(repo: String)

    @Query("DELETE FROM release_cache_entries")
    suspend fun clearEntries()

    @Query("DELETE FROM release_cache_meta")
    suspend fun clearMeta()

    @Query("SELECT COUNT(*) FROM release_cache_meta")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM release_cache_entries")
    suspend fun entryCount(): Int

    @Query("SELECT COALESCE(SUM(LENGTH(CAST(payload AS BLOB))), 0) FROM release_cache_entries")
    suspend fun sizeBytes(): Long
}

@Dao
interface SignatureDao {
    @Query("SELECT * FROM signatures WHERE packageName = :packageName")
    suspend fun byPackage(packageName: String): List<SignatureEntity>

    @Upsert
    suspend fun upsert(entity: SignatureEntity)

    @Query("DELETE FROM signatures WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("SELECT * FROM signatures")
    suspend fun getAll(): List<SignatureEntity>

    @Query("SELECT COUNT(*) FROM signatures")
    suspend fun count(): Int

    @Query("DELETE FROM signatures")
    suspend fun clear()
}

data class TranslationTextRow(
    val text: String,
    val engine: String,
)

@Dao
interface TranslationDao {
    @Query("SELECT text FROM translation_content_cache WHERE contentHash = :contentHash AND language = :language AND engine = :engine")
    suspend fun find(contentHash: String, language: String, engine: String): String?

    @Query("SELECT text, engine FROM translation_content_cache WHERE contentHash = :contentHash AND language = :language ORDER BY createdAt DESC LIMIT 1")
    suspend fun findAny(contentHash: String, language: String): TranslationTextRow?

    @Query("SELECT * FROM translation_content_cache ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<TranslationContentEntity>

    @Query("SELECT COUNT(*) FROM translation_content_cache")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(entity: TranslationContentEntity)

    @Query("DELETE FROM translation_content_cache WHERE contentHash = :contentHash AND language = :language")
    suspend fun deleteContent(contentHash: String, language: String)

    @Query("DELETE FROM translation_content_cache")
    suspend fun clear()
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM download_history ORDER BY completedAt DESC")
    fun observeAll(): Flow<List<DownloadRecordEntity>>

    @Query("SELECT * FROM download_history ORDER BY completedAt DESC")
    suspend fun getAll(): List<DownloadRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadRecordEntity): Long

    @Query("DELETE FROM download_history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM download_history")
    suspend fun count(): Int

    @Query("DELETE FROM download_history")
    suspend fun clear()
}

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorite_repos ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<FavoriteRepoEntity>>

    @Query("SELECT * FROM favorite_repos ORDER BY createdAt DESC")
    suspend fun getAll(): List<FavoriteRepoEntity>

    @Upsert
    suspend fun upsert(entity: FavoriteRepoEntity)

    @Query("DELETE FROM favorite_repos WHERE repoFullName = :repo")
    suspend fun delete(repo: String)

    @Query("DELETE FROM favorite_repos")
    suspend fun clear()
}

@Dao
interface AssetRuleDao {
    @Query("SELECT * FROM asset_rules ORDER BY builtIn DESC, label ASC")
    fun observeAll(): Flow<List<AssetRuleEntity>>

    @Query("SELECT * FROM asset_rules")
    suspend fun getAll(): List<AssetRuleEntity>

    @Upsert
    suspend fun upsert(entity: AssetRuleEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<AssetRuleEntity>)

    @Query("DELETE FROM asset_rules WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM asset_rules")
    suspend fun clear()
}

@Dao
interface SkippedDao {
    @Query("SELECT * FROM skipped_versions WHERE packageName = :packageName AND repoFullName = :repoFullName")
    suspend fun find(packageName: String, repoFullName: String): SkippedVersionEntity?

    @Query("SELECT * FROM skipped_versions")
    suspend fun getAll(): List<SkippedVersionEntity>

    @Upsert
    suspend fun upsert(entity: SkippedVersionEntity)

    @Query("DELETE FROM skipped_versions WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)

    @Query("DELETE FROM skipped_versions WHERE repoFullName = :repoFullName")
    suspend fun deleteByRepo(repoFullName: String)

    @Query("DELETE FROM skipped_versions")
    suspend fun clear()
}

@Dao
interface AppVersionHistoryDao {
    @Query("SELECT * FROM app_version_history ORDER BY changedAt DESC, id DESC")
    fun observeAll(): Flow<List<AppVersionHistoryEntity>>

    @Query("SELECT * FROM app_version_history ORDER BY changedAt DESC, id DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<AppVersionHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: AppVersionHistoryEntity): Long

    @Query("SELECT COUNT(*) FROM app_version_history")
    suspend fun count(): Int

    @Query("DELETE FROM app_version_history")
    suspend fun clear()
}

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks")
    suspend fun getAll(): List<DownloadTaskEntity>

    @Upsert
    suspend fun upsert(entity: DownloadTaskEntity)

    @Query("DELETE FROM download_tasks WHERE taskId = :taskId")
    suspend fun delete(taskId: String)

    @Query("DELETE FROM download_tasks")
    suspend fun clear()
}
