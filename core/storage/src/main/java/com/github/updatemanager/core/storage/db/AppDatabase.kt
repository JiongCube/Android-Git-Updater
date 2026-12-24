package com.github.updatemanager.core.storage.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        WatchedRepoEntity::class,
        AppBindingEntity::class,
        ReleaseCacheEntity::class,
        SignatureEntity::class,
        TranslationCacheEntity::class,
        DownloadRecordEntity::class,
        FavoriteRepoEntity::class,
        AssetRuleEntity::class,
    ],
    version = 1,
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
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "github_update_manager.db")
                .build()
    }
}
