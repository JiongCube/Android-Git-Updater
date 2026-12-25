package com.github.updatemanager.core.storage.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WatchedRepoEntity::class,
        AppBindingEntity::class,
        ReleaseCacheMetaEntity::class,
        ReleaseCacheEntryEntity::class,
        AppVersionHistoryEntity::class,
        DownloadTaskEntity::class,
        SignatureEntity::class,
        TranslationCacheEntity::class,
        TranslationContentEntity::class,
        DownloadRecordEntity::class,
        FavoriteRepoEntity::class,
        AssetRuleEntity::class,
        SkippedVersionEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun watchDao(): WatchDao
    abstract fun bindingDao(): BindingDao
    abstract fun releaseCacheDao(): ReleaseCacheDao
    abstract fun appVersionHistoryDao(): AppVersionHistoryDao
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun signatureDao(): SignatureDao
    abstract fun translationDao(): TranslationDao
    abstract fun downloadDao(): DownloadDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun assetRuleDao(): AssetRuleDao
    abstract fun skippedDao(): SkippedDao

    companion object {
        /** v1 → v2：新增按「原文内容哈希」索引的翻译缓存表，保留旧表与全部用户数据。 */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `translation_content_cache` (" +
                        "`contentHash` TEXT NOT NULL, `language` TEXT NOT NULL, `engine` TEXT NOT NULL, " +
                        "`text` TEXT NOT NULL, `preview` TEXT NOT NULL, `sourceLength` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, PRIMARY KEY(`contentHash`, `language`, `engine`))",
                )
            }
        }

        /** v2 → v3：新增「跳过版本」表，记录每个应用在对应仓库下忽略的 Release tag。 */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `skipped_versions` (" +
                        "`packageName` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `tagName` TEXT NOT NULL, " +
                        "`versionName` TEXT, `skippedAt` INTEGER NOT NULL, PRIMARY KEY(`packageName`, `repoFullName`))",
                )
            }
        }

        /** v3 → v4：绑定表新增「仅关注仓库（不绑定应用）」标记。 */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `app_bindings` ADD COLUMN `trackOnly` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v4 → v5：
         * - Release 缓存从「整仓单行 JSON」改为「每 Release 一行」，修复大仓库缓存超 CursorWindow 上限；
         *   旧缓存直接丢弃（可重新拉取）；
         * - 新增已装应用版本变更历史表。
         */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `release_cache`")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `release_cache_meta` (" +
                        "`repoFullName` TEXT NOT NULL, `etag` TEXT, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`repoFullName`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `release_cache_entries` (" +
                        "`repoFullName` TEXT NOT NULL, `position` INTEGER NOT NULL, `payload` TEXT NOT NULL, " +
                        "PRIMARY KEY(`repoFullName`, `position`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `app_version_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `packageName` TEXT NOT NULL, " +
                        "`appLabel` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, `previousVersionName` TEXT NOT NULL, " +
                        "`previousVersionCode` INTEGER NOT NULL, `newVersionName` TEXT NOT NULL, " +
                        "`newVersionCode` INTEGER NOT NULL, `changedAt` INTEGER NOT NULL, `source` TEXT NOT NULL)",
                )
            }
        }

        /** v5 → v6：新增进行中下载任务表，用于进程被杀后的任务恢复。 */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `download_tasks` (" +
                        "`taskId` TEXT NOT NULL, `packageName` TEXT NOT NULL, `repoFullName` TEXT NOT NULL, " +
                        "`assetName` TEXT NOT NULL, `urlsJson` TEXT NOT NULL, `expectedSha256` TEXT, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`taskId`))",
                )
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "github_update_manager.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build()
    }
}
