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
    @Query("SELECT * FROM release_cache WHERE repoFullName = :repo")
    suspend fun find(repo: String): ReleaseCacheEntity?

    @Upsert
    suspend fun upsert(entity: ReleaseCacheEntity)

    @Query("DELETE FROM release_cache")
    suspend fun clear()

    @Query("SELECT * FROM release_cache")
    suspend fun getAll(): List<ReleaseCacheEntity>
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
}

@Dao
interface TranslationDao {
    @Query("SELECT text FROM translation_cache WHERE releaseId = :releaseId AND language = :language AND engine = :engine")
    suspend fun find(releaseId: Long, language: String, engine: String): String?

    @Upsert
    suspend fun upsert(entity: TranslationCacheEntity)

    @Query("DELETE FROM translation_cache")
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
