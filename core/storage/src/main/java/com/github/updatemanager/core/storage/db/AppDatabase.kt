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
        ReleaseCacheEntity::class,
        SignatureEntity::class,
        TranslationCacheEntity::class,
        TranslationContentEntity::class,
        DownloadRecordEntity::class,
        FavoriteRepoEntity::class,
        AssetRuleEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun watchDao(): WatchDao
    abstract fun bindingDao(): BindingDao
    abstract fun releaseCacheDao(): ReleaseCacheDao
    abstract fun signatureDao(): SignatureDao
    abstract fun translationDao(): TranslationDao
    abstract fun downloadDao(): DownloadDao
    abstract fun favoriteDao(): FavoriteDao
    abstract fun assetRuleDao(): AssetRuleDao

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

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "github_update_manager.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
