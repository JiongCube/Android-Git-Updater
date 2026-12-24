package com.github.updatemanager.core.storage

import com.github.updatemanager.core.model.MirrorSettings
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.core.model.TranslatorConfig
import com.github.updatemanager.core.storage.db.AppBindingEntity
import com.github.updatemanager.core.storage.db.AppDatabase
import com.github.updatemanager.core.storage.db.AssetRuleEntity
import com.github.updatemanager.core.storage.db.DownloadRecordEntity
import com.github.updatemanager.core.storage.db.FavoriteRepoEntity
import com.github.updatemanager.core.storage.db.WatchedRepoEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class ImportResult(val success: Boolean, val message: String)

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAt: Long = 0L,
    val watched: List<WatchedRepoEntity> = emptyList(),
    val bindings: List<AppBindingEntity> = emptyList(),
    val favorites: List<FavoriteRepoEntity> = emptyList(),
    val assetRules: List<AssetRuleEntity> = emptyList(),
    val downloadHistory: List<DownloadRecordEntity> = emptyList(),
    val theme: ThemeConfig? = null,
    val mirrors: MirrorSettings? = null,
    val translator: TranslatorConfig? = null,
)

/**
 * JSON 导入导出。仅包含关注仓库、绑定、收藏、规则、下载记录与主题/镜像/翻译配置，
 * 不包含 PAT、翻译服务 Key 等任何密钥。
 */
class BackupManager(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    suspend fun exportJson(): String {
        val payload = BackupPayload(
            exportedAt = clock(),
            watched = db.watchDao().getAll(),
            bindings = db.bindingDao().getAll(),
            favorites = db.favoriteDao().getAll(),
            assetRules = db.assetRuleDao().getAll().filter { !it.builtIn },
            downloadHistory = db.downloadDao().getAll(),
            theme = settingsStore.themeOnce(),
            mirrors = settingsStore.mirrorsOnce(),
            translator = settingsStore.translatorOnce(),
        )
        return json.encodeToString(payload)
    }

    suspend fun importJson(text: String): ImportResult {
        val payload = runCatching { json.decodeFromString<BackupPayload>(text) }.getOrElse {
            return ImportResult(false, "备份文件格式无法识别：${it.message ?: "解析失败"}")
        }
        payload.watched.forEach { db.watchDao().upsert(it) }
        payload.bindings.forEach { db.bindingDao().upsert(it) }
        payload.favorites.forEach { db.favoriteDao().upsert(it) }
        payload.assetRules.forEach { db.assetRuleDao().upsert(it) }
        payload.downloadHistory.forEach { db.downloadDao().insert(it.copy(id = 0)) }
        payload.theme?.let { settingsStore.setThemeConfig(it) }
        payload.mirrors?.let { settingsStore.setMirrorSettings(it) }
        payload.translator?.let { settingsStore.setTranslatorConfig(it) }
        return ImportResult(
            success = true,
            message = "已导入 ${payload.watched.size} 个关注仓库、${payload.bindings.size} 个应用绑定、${payload.favorites.size} 个收藏",
        )
    }
}
