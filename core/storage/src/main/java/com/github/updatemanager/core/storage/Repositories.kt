package com.github.updatemanager.core.storage

import com.github.updatemanager.core.model.AppBinding
import com.github.updatemanager.core.model.AssetRule
import com.github.updatemanager.core.model.DownloadRecord
import com.github.updatemanager.core.model.InstalledApp
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.SignatureRecord
import com.github.updatemanager.core.model.SignatureVerdict
import com.github.updatemanager.core.model.WatchedRepo
import com.github.updatemanager.core.network.CachedReleases
import com.github.updatemanager.core.network.ReleaseCacheStore
import com.github.updatemanager.core.storage.db.AppBindingEntity
import com.github.updatemanager.core.storage.db.AppDatabase
import com.github.updatemanager.core.storage.db.AssetRuleEntity
import com.github.updatemanager.core.storage.db.DownloadRecordEntity
import com.github.updatemanager.core.storage.db.FavoriteRepoEntity
import androidx.room.withTransaction
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.storage.db.AppVersionHistoryEntity
import com.github.updatemanager.core.storage.db.ReleaseCacheEntryEntity
import com.github.updatemanager.core.storage.db.ReleaseCacheMetaEntity
import com.github.updatemanager.core.storage.db.SignatureEntity
import com.github.updatemanager.core.storage.db.SkippedVersionEntity
import com.github.updatemanager.core.storage.db.TranslationContentEntity
import com.github.updatemanager.core.storage.db.WatchedRepoEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class WatchRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val watchDao = db.watchDao()
    private val bindingDao = db.bindingDao()

    fun observeWatched(): Flow<List<WatchedRepo>> =
        watchDao.observeAll().map { list -> list.map { it.toModel() } }

    fun observeBindings(): Flow<List<AppBinding>> =
        bindingDao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun getWatched(): List<WatchedRepo> = watchDao.getAll().map { it.toModel() }

    suspend fun findWatch(repoFullName: String): WatchedRepo? = watchDao.find(repoFullName)?.toModel()

    suspend fun watchRepo(ref: RepoRef, includePrerelease: Boolean = false) {
        val existing = watchDao.find(ref.fullName)
        watchDao.upsert(
            WatchedRepoEntity(
                repoFullName = ref.fullName,
                owner = ref.owner,
                name = ref.name,
                includePrerelease = includePrerelease || existing?.includePrerelease == true,
                addedAt = existing?.addedAt ?: clock(),
                lastCheckedAt = existing?.lastCheckedAt,
                lastError = existing?.lastError,
            ),
        )
    }

    suspend fun bind(app: InstalledApp, ref: RepoRef, includePrerelease: Boolean = false) {
        watchRepo(ref, includePrerelease)
        bindingDao.upsert(
            AppBindingEntity(
                packageName = app.packageName,
                repoFullName = ref.fullName,
                appLabel = app.label,
                installedVersionName = app.versionName,
                installedVersionCode = app.versionCode,
                signerSha256 = app.signerSha256,
                updatedAt = clock(),
            ),
        )
    }

    suspend fun setIncludePrerelease(repoFullName: String, include: Boolean) =
        watchDao.setIncludePrerelease(repoFullName, include)

    suspend fun markChecked(repoFullName: String, error: String?) =
        watchDao.markChecked(repoFullName, clock(), error)

    suspend fun unbindApp(packageName: String) = bindingDao.delete(packageName)

    suspend fun unbindRepo(repoFullName: String) {
        bindingDao.findByRepo(repoFullName).forEach { bindingDao.delete(it.packageName) }
        watchDao.delete(repoFullName)
    }

    /** 仅关注仓库：不绑定本机应用，packageName 使用合成值 repo:owner/name。 */
    suspend fun bindTrackOnly(ref: RepoRef, includePrerelease: Boolean = false) {
        watchRepo(ref, includePrerelease)
        bindingDao.upsert(
            AppBindingEntity(
                packageName = trackOnlyPackage(ref.fullName),
                repoFullName = ref.fullName,
                appLabel = ref.name,
                installedVersionName = "",
                installedVersionCode = 0L,
                signerSha256 = null,
                updatedAt = clock(),
                trackOnly = true,
            ),
        )
    }

    suspend fun unbindTrackOnly(repoFullName: String) {
        bindingDao.delete(trackOnlyPackage(repoFullName))
        val remaining = bindingDao.findByRepo(repoFullName)
        if (remaining.isEmpty()) watchDao.delete(repoFullName)
    }

    suspend fun bindingFor(packageName: String): AppBinding? = bindingDao.find(packageName)?.toModel()

    /** 导出所有关注/绑定仓库为 JSON 文本（用于备份、迁移到新设备或分享给他人）。 */
    suspend fun exportRepos(): String {
        val watched = watchDao.getAll()
        val bindings = bindingDao.getAll()
        val items = watched.map { w ->
            val binding = bindings.firstOrNull { it.repoFullName == w.repoFullName }
            RepoExportItem(
                repo = w.repoFullName,
                includePrerelease = w.includePrerelease,
                trackOnly = binding?.trackOnly == true,
                packageName = binding?.packageName?.takeIf { binding.trackOnly != true },
                appLabel = binding?.appLabel?.takeIf { binding.trackOnly != true },
            )
        }
        return json.encodeToString(RepoExport(repos = items))
    }

    /**
     * 从 JSON 批量导入仓库：解析每个条目，本机已安装对应应用则绑定应用，否则按「仅关注」导入。
     * 返回成功导入的仓库数量。
     */
    suspend fun importRepos(text: String, installedByPkg: Map<String, InstalledApp>): Int {
        val parsed = runCatching { json.decodeFromString<RepoExport>(text) }.getOrNull() ?: return 0
        var count = 0
        for (item in parsed.repos) {
            val ref = RepoRefParser.parse(item.repo) ?: continue
            val pkg = item.packageName
            val app = if (!item.trackOnly && pkg != null) installedByPkg[pkg] else null
            if (app != null) {
                bind(app, ref, item.includePrerelease)
            } else {
                bindTrackOnly(ref, item.includePrerelease)
            }
            count++
        }
        return count
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 用最新的设备状态刷新绑定记录，返回更新后的绑定。 */
    suspend fun refreshBindingSnapshot(app: InstalledApp): AppBinding? {
        val binding = bindingDao.find(app.packageName) ?: return null
        val updated = binding.copy(
            appLabel = app.label,
            installedVersionName = app.versionName,
            installedVersionCode = app.versionCode,
            signerSha256 = app.signerSha256,
            updatedAt = clock(),
        )
        bindingDao.upsert(updated)
        return updated.toModel()
    }

    private fun WatchedRepoEntity.toModel() = WatchedRepo(
        owner = owner,
        name = name,
        includePrerelease = includePrerelease,
        addedAt = addedAt,
        lastCheckedAt = lastCheckedAt,
        lastError = lastError,
    )

    private fun AppBindingEntity.toModel() = AppBinding(
        packageName = packageName,
        repoFullName = repoFullName,
        appLabel = appLabel,
        installedVersionName = installedVersionName,
        installedVersionCode = installedVersionCode,
        signerSha256 = signerSha256,
        updatedAt = updatedAt,
        trackOnly = trackOnly,
    )
}

@Serializable
data class RepoExport(
    val format: String = "github-update-manager",
    val version: Int = 1,
    val repos: List<RepoExportItem> = emptyList(),
)

@Serializable
data class RepoExportItem(
    val repo: String,
    val includePrerelease: Boolean = false,
    val trackOnly: Boolean = false,
    val packageName: String? = null,
    val appLabel: String? = null,
)

const val TRACK_ONLY_PREFIX = "repo:"

fun trackOnlyPackage(repoFullName: String): String = "$TRACK_ONLY_PREFIX$repoFullName"

fun isTrackOnlyBinding(binding: AppBinding): Boolean =
    binding.trackOnly || binding.packageName.startsWith(TRACK_ONLY_PREFIX)

class ReleaseCacheRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : ReleaseCacheStore {

    private val dao = db.releaseCacheDao()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * 读取 Release 缓存：meta 与每个 Release 分表存储，单行体积受控，不会再因整仓 JSON 过大触发
     * CursorWindow 上限（Row too big to fit into CursorWindow）。
     */
    override suspend fun getCachedReleases(repoFullName: String): CachedReleases? {
        return runCatching {
            val meta = dao.findMeta(repoFullName) ?: return null
            val entries = dao.entries(repoFullName)
            val releases = entries.mapNotNull { entry ->
                runCatching { json.decodeFromString<ReleaseInfo>(entry.payload) }.getOrNull()
            }
            CachedReleases(releases = releases, etag = meta.etag, fetchedAt = meta.fetchedAt)
        }.onFailure { e ->
            AppLogger.warn("Cache", "读取 Release 缓存失败，已忽略该缓存", "${repoFullName}：${e.message}")
            runCatching { dao.deleteEntries(repoFullName); dao.deleteMeta(repoFullName) }
        }.getOrNull()
    }

    override suspend fun putCachedReleases(repoFullName: String, etag: String?, releases: List<ReleaseInfo>) {
        runCatching {
            val entries = releases.mapIndexedNotNull { index, release ->
                encodeEntry(repoFullName, index, release)
            }
            db.withTransaction {
                dao.deleteEntries(repoFullName)
                if (entries.isNotEmpty()) dao.insertEntries(entries)
                dao.upsertMeta(ReleaseCacheMetaEntity(repoFullName, etag, clock()))
            }
        }.onFailure { e ->
            AppLogger.warn("Cache", "写入 Release 缓存失败（不影响本次展示）", "${repoFullName}：${e.message}")
        }
    }

    /** 单条缓存行控制在约 30 万字符内（UTF-8 下 ≤ ~1MB）；超长更新日志截断后仍可离线查看开头。 */
    private fun encodeEntry(repoFullName: String, index: Int, release: ReleaseInfo): ReleaseCacheEntryEntity? {
        var payload = runCatching { json.encodeToString(release) }.getOrNull() ?: return null
        if (payload.length > MAX_ENTRY_CHARS) {
            val overflow = payload.length - MAX_ENTRY_CHARS
            val keep = (release.body.length - overflow).coerceAtLeast(0)
            val truncated = release.copy(body = release.body.take(keep) + "\n\n…（更新日志过长，缓存已截断，联网后可查看完整内容）")
            payload = runCatching { json.encodeToString(truncated) }.getOrNull() ?: return null
            if (payload.length > MAX_ENTRY_CHARS) return null
        }
        return ReleaseCacheEntryEntity(repoFullName = repoFullName, position = index, payload = payload)
    }

    suspend fun count(): Int = dao.count()

    suspend fun entryCount(): Int = dao.entryCount()

    suspend fun sizeBytes(): Long = dao.sizeBytes()

    suspend fun clear() {
        dao.clearEntries()
        dao.clearMeta()
    }

    companion object {
        private const val MAX_ENTRY_CHARS = 300_000
    }
}

class SignatureRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val dao = db.signatureDao()

    suspend fun list(packageName: String): List<SignatureRecord> =
        dao.byPackage(packageName).map { SignatureRecord(it.packageName, it.signerSha256, it.firstSeenAt, it.lastSeenAt, it.source) }

    /**
     * 校验 APK 签名指纹：
     * - 首次见到该包名：记录并返回 NEW；
     * - 指纹命中历史记录：返回 TRUSTED；
     * - 包名已有其他指纹：返回 MISMATCH（必须阻止安装）。
     */
    suspend fun verify(packageName: String, signerSha256: String?, source: String): SignatureVerdict {
        val normalized = signerSha256?.lowercase()?.takeIf { it.isNotBlank() } ?: return SignatureVerdict.NEW
        val now = clock()
        val existing = dao.byPackage(packageName)
        val matched = existing.firstOrNull { it.signerSha256.equals(normalized, ignoreCase = true) }
        if (matched != null) {
            dao.upsert(matched.copy(lastSeenAt = now, source = source.ifBlank { matched.source }))
            return SignatureVerdict.TRUSTED
        }
        if (existing.isEmpty()) {
            dao.upsert(SignatureEntity(packageName, normalized, now, now, source))
            return SignatureVerdict.NEW
        }
        return SignatureVerdict.MISMATCH
    }

    suspend fun record(packageName: String, signerSha256: String, source: String) {
        val normalized = signerSha256.lowercase()
        val now = clock()
        val existing = dao.byPackage(packageName).firstOrNull { it.signerSha256 == normalized }
        dao.upsert(
            existing?.copy(lastSeenAt = now, source = source)
                ?: SignatureEntity(packageName, normalized, now, now, source),
        )
    }

    suspend fun forget(packageName: String) = dao.deleteByPackage(packageName)

    suspend fun count(): Int = dao.count()

    /** 清空全部签名指纹记录（会重置「首次见到即信任」的信任链，请谨慎使用）。 */
    suspend fun clearAll() = dao.clear()
}

data class CachedTranslation(
    val text: String,
    val engine: String,
)

data class CachedTranslationItem(
    val contentHash: String,
    val language: String,
    val engine: String,
    val text: String,
    val preview: String,
    val sourceLength: Int,
    val createdAt: Long,
)

/**
 * 译文缓存以「原文内容哈希 + 目标语言 + 引擎」为键：
 * 相同内容再次出现（甚至换了一个仓库 / Release）时可直接复用，无需联网也不消耗翻译额度。
 */
class TranslationCacheRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val dao = db.translationDao()

    suspend fun get(contentHash: String, language: String, engine: String): String? =
        dao.find(contentHash, language, engine)

    suspend fun getAny(contentHash: String, language: String): CachedTranslation? =
        dao.findAny(contentHash, language)?.let { CachedTranslation(it.text, it.engine) }

    suspend fun put(
        contentHash: String,
        language: String,
        engine: String,
        text: String,
        preview: String = "",
        sourceLength: Int = 0,
    ) {
        dao.upsert(
            TranslationContentEntity(
                contentHash = contentHash,
                language = language,
                engine = engine,
                text = text,
                preview = preview.take(80),
                sourceLength = sourceLength,
                createdAt = clock(),
            ),
        )
    }

    suspend fun recent(limit: Int = 50): List<CachedTranslationItem> =
        dao.recent(limit).map {
            CachedTranslationItem(it.contentHash, it.language, it.engine, it.text, it.preview, it.sourceLength, it.createdAt)
        }

    suspend fun count(): Int = dao.count()

    suspend fun deleteContent(contentHash: String, language: String) = dao.deleteContent(contentHash, language)

    suspend fun clear() = dao.clear()
}

class DownloadHistoryRepository(private val db: AppDatabase) {
    private val dao = db.downloadDao()

    fun observeAll(): Flow<List<DownloadRecord>> = dao.observeAll().map { list ->
        list.map {
            DownloadRecord(
                id = it.id,
                packageName = it.packageName,
                repoFullName = it.repoFullName,
                versionName = it.versionName,
                versionCode = it.versionCode,
                assetName = it.assetName,
                filePath = it.filePath,
                sizeBytes = it.sizeBytes,
                sha256 = it.sha256,
                completedAt = it.completedAt,
            )
        }
    }

    suspend fun getAll(): List<DownloadRecord> = dao.getAll().map {
        DownloadRecord(
            id = it.id,
            packageName = it.packageName,
            repoFullName = it.repoFullName,
            versionName = it.versionName,
            versionCode = it.versionCode,
            assetName = it.assetName,
            filePath = it.filePath,
            sizeBytes = it.sizeBytes,
            sha256 = it.sha256,
            completedAt = it.completedAt,
        )
    }

    suspend fun delete(id: Long) = dao.deleteById(id)

    suspend fun clear() = dao.clear()

    suspend fun count(): Int = dao.count()

    suspend fun record(record: DownloadRecord): Long = dao.insert(
        DownloadRecordEntity(
            packageName = record.packageName,
            repoFullName = record.repoFullName,
            versionName = record.versionName,
            versionCode = record.versionCode,
            assetName = record.assetName,
            filePath = record.filePath,
            sizeBytes = record.sizeBytes,
            sha256 = record.sha256,
            completedAt = record.completedAt,
        ),
    )
}

class FavoriteRepository(private val db: AppDatabase, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val dao = db.favoriteDao()

    fun observeAll(): Flow<List<FavoriteRepoEntity>> = dao.observeAll()

    suspend fun toggle(repoFullName: String, note: String = "") {
        val existing = dao.getAll().firstOrNull { it.repoFullName == repoFullName }
        if (existing != null) {
            dao.delete(repoFullName)
        } else {
            dao.upsert(FavoriteRepoEntity(repoFullName = repoFullName, note = note, createdAt = clock()))
        }
    }

    suspend fun isFavorite(repoFullName: String): Boolean =
        dao.getAll().any { it.repoFullName == repoFullName }

    suspend fun get(repoFullName: String): FavoriteRepoEntity? =
        dao.getAll().firstOrNull { it.repoFullName == repoFullName }

    /** 更新收藏的备注与分组标签；尚无收藏时顺带创建。 */
    suspend fun setMeta(repoFullName: String, note: String, groupLabel: String) {
        val existing = get(repoFullName)
        dao.upsert(
            FavoriteRepoEntity(
                repoFullName = repoFullName,
                note = note.trim().take(200),
                groupLabel = groupLabel.trim().take(30),
                createdAt = existing?.createdAt ?: clock(),
            ),
        )
    }

    suspend fun delete(repoFullName: String) = dao.delete(repoFullName)
}

class AssetRuleRepository(private val db: AppDatabase) {
    private val dao = db.assetRuleDao()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun observeRules(): Flow<List<AssetRule>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    suspend fun rules(): List<AssetRule> = dao.getAll().map { it.toModel() }

    suspend fun save(rule: AssetRule) {
        dao.upsert(
            AssetRuleEntity(
                id = rule.id.ifBlank { "rule-${System.currentTimeMillis()}" },
                label = rule.label,
                repoPattern = rule.repoPattern,
                assetPattern = rule.assetPattern,
                excludePattern = rule.excludePattern,
            ),
        )
    }

    suspend fun delete(id: String) = dao.delete(id)

    /**
     * 导入 Obtainium 格式的配置（导出 JSON 数组，或包含 apps 数组的对象）。
     * 仅提取仓库地址与可选的资产正则，生成仓库↔包名↔asset 的匹配规则。
     */
    suspend fun importObtainium(text: String): Int {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return 0
        val array: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["apps"] ?: root["app"] ?: root["data"]) as? JsonArray ?: return 0
            else -> return 0
        }
        val entities = array.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val url = obj.stringField("url", "repoUrl", "repo", "htmlUrl", "github", "repo_url") ?: return@mapIndexedNotNull null
            val ref = RepoRefParser.parse(url) ?: return@mapIndexedNotNull null
            val assetRegex = obj.stringField("assetRegex", "apkRegex", "apkPattern", "assetPattern") ?: ""
            val label = obj.stringField("name", "appName", "id") ?: ref.fullName
            AssetRuleEntity(
                id = "obtainium-${index}-${ref.fullName}",
                label = label,
                repoPattern = Regex.escape(ref.fullName),
                assetPattern = assetRegex,
                excludePattern = "",
                builtIn = false,
            )
        }
        if (entities.isNotEmpty()) dao.insertAll(entities)
        return entities.size
    }

    private fun JsonObject.stringField(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key] as? JsonPrimitive ?: continue
            if (value.isString && value.content.isNotBlank()) return value.content
        }
        return null
    }

    private fun AssetRuleEntity.toModel() = AssetRule(
        id = id,
        label = label,
        repoPattern = repoPattern,
        assetPattern = assetPattern,
        excludePattern = excludePattern,
    )
}

/** 每个应用在对应仓库下被「跳过此版本」的 Release tag；后续新版本仍会正常提醒。 */
class SkippedVersionRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val dao = db.skippedDao()

    suspend fun get(packageName: String, repoFullName: String): SkippedVersionEntity? =
        dao.find(packageName, repoFullName)

    suspend fun getAll(): List<SkippedVersionEntity> = dao.getAll()

    suspend fun skip(packageName: String, repoFullName: String, tagName: String, versionName: String?) {
        dao.upsert(SkippedVersionEntity(packageName, repoFullName, tagName, versionName, clock()))
    }

    suspend fun clear(packageName: String) = dao.deleteByPackage(packageName)

    suspend fun clearForRepo(repoFullName: String) = dao.deleteByRepo(repoFullName)

    suspend fun clearAll() = dao.clear()
}

data class AppVersionChange(
    val id: Long,
    val packageName: String,
    val appLabel: String,
    val repoFullName: String,
    val previousVersionName: String,
    val previousVersionCode: Long,
    val newVersionName: String,
    val newVersionCode: Long,
    val changedAt: Long,
    val source: String,
)

/** 已装应用版本变更历史：检查更新/后台检查发现本机应用版本变化时记录前后版本。 */
class AppVersionHistoryRepository(
    private val db: AppDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val dao = db.appVersionHistoryDao()

    fun observeAll(): Flow<List<AppVersionChange>> = dao.observeAll().map { list ->
        list.map {
            AppVersionChange(
                id = it.id,
                packageName = it.packageName,
                appLabel = it.appLabel,
                repoFullName = it.repoFullName,
                previousVersionName = it.previousVersionName,
                previousVersionCode = it.previousVersionCode,
                newVersionName = it.newVersionName,
                newVersionCode = it.newVersionCode,
                changedAt = it.changedAt,
                source = it.source,
            )
        }
    }

    suspend fun recent(limit: Int = 200): List<AppVersionChange> = dao.recent(limit).map {
        AppVersionChange(
            id = it.id,
            packageName = it.packageName,
            appLabel = it.appLabel,
            repoFullName = it.repoFullName,
            previousVersionName = it.previousVersionName,
            previousVersionCode = it.previousVersionCode,
            newVersionName = it.newVersionName,
            newVersionCode = it.newVersionCode,
            changedAt = it.changedAt,
            source = it.source,
        )
    }

    suspend fun record(
        packageName: String,
        appLabel: String,
        repoFullName: String,
        previousVersionName: String,
        previousVersionCode: Long,
        newVersionName: String,
        newVersionCode: Long,
        source: String,
    ) {
        dao.insert(
            AppVersionHistoryEntity(
                packageName = packageName,
                appLabel = appLabel,
                repoFullName = repoFullName,
                previousVersionName = previousVersionName,
                previousVersionCode = previousVersionCode,
                newVersionName = newVersionName,
                newVersionCode = newVersionCode,
                changedAt = clock(),
                source = source,
            ),
        )
    }

    suspend fun count(): Int = dao.count()

    suspend fun clear() = dao.clear()
}
