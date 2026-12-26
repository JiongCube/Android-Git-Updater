package com.github.updatemanager.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.github.updatemanager.core.model.MirrorSettings
import com.github.updatemanager.core.model.ThemeConfig
import com.github.updatemanager.core.model.TranslatorConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** 非敏感设置存储（DataStore）。密钥类信息不在此处，见 [SecureStore]。 */
class SettingsStore(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val THEME = stringPreferencesKey("theme_config")
        val MIRRORS = stringPreferencesKey("mirror_settings")
        val TRANSLATOR = stringPreferencesKey("translator_config")
        val INCLUDE_PRERELEASE = booleanPreferencesKey("include_prerelease_default")
        val AUTO_CHECK_HOURS = intPreferencesKey("auto_check_hours")
        val DOWNLOAD_DIR = stringPreferencesKey("download_dir_uri")
        val BG_CHECK = booleanPreferencesKey("background_check_enabled")
        val SHIZUKU_INSTALL = booleanPreferencesKey("shizuku_install_enabled")
        val LAST_CHECK_AT = longPreferencesKey("last_check_at")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only_download")
        val QUIET_ENABLED = booleanPreferencesKey("quiet_hours_enabled")
        val QUIET_START = intPreferencesKey("quiet_hours_start")
        val QUIET_END = intPreferencesKey("quiet_hours_end")
        val THEME_MIGRATED_CLEAN = booleanPreferencesKey("theme_migrated_clean_default")
        val AUTO_UPDATE = booleanPreferencesKey("auto_update_wifi_charging")
    }

    val themeConfig: Flow<ThemeConfig> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.THEME]?.let { raw ->
            runCatching { json.decodeFromString<ThemeConfig>(raw) }.getOrNull()
        } ?: ThemeConfig.default()
    }

    val mirrorSettings: Flow<MirrorSettings> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.MIRRORS]?.let { raw ->
            runCatching {
                val saved = json.decodeFromString<MirrorSettings>(raw)
                // 升级时补充新增的默认镜像（不覆盖用户已有配置与开关；已删除的旧镜像不会复活）
                val knownIds = saved.mirrors.map { it.id }.toSet()
                val missing = MirrorSettings.DEFAULT_MIRRORS.filter { it.id !in knownIds }
                if (missing.isEmpty()) saved else saved.copy(mirrors = saved.mirrors + missing)
            }.getOrNull()
        } ?: MirrorSettings()
    }

    val translatorConfig: Flow<TranslatorConfig> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.TRANSLATOR]?.let { raw ->
            runCatching { json.decodeFromString<TranslatorConfig>(raw) }.getOrNull()
        } ?: TranslatorConfig()
    }

    val includePrereleaseDefault: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.INCLUDE_PRERELEASE] ?: false
    }

    val autoCheckHours: Flow<Int> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.AUTO_CHECK_HOURS] ?: 6
    }

    val backgroundCheckEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.BG_CHECK] ?: true
    }

    /** 上次检查更新的时间戳（首页/设置展示）。 */
    val lastCheckAt: Flow<Long> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.LAST_CHECK_AT] ?: 0L
    }

    /** 仅 Wi-Fi 下载开关。 */
    val wifiOnlyDownload: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.WIFI_ONLY] ?: false
    }

    val quietHoursEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.QUIET_ENABLED] ?: false
    }

    val quietStartHour: Flow<Int> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.QUIET_START] ?: 22
    }

    val quietEndHour: Flow<Int> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.QUIET_END] ?: 8
    }

    /** 是否优先尝试 Shizuku 静默安装（失败会自动回退系统安装器）。 */
    val shizukuInstallEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.SHIZUKU_INSTALL] ?: false
    }

    /** 充电 + Wi-Fi 时自动下载更新并尝试静默安装。 */
    val autoUpdateEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.AUTO_UPDATE] ?: false
    }

    /** 自定义下载目录（SAF 树 URI 字符串）；null 表示使用默认的应用专属目录。 */
    val downloadDirUri: Flow<String?> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.DOWNLOAD_DIR]
    }

    /** 一次性迁移：旧版默认的「iOS 液态玻璃」预设切换到新的默认「清爽无玻璃」预设（用户主动选的其他预设保持不变）。 */
    suspend fun migrateThemeToCleanDefaultOnce() {
        context.settingsDataStore.edit { prefs ->
            if (prefs[Keys.THEME_MIGRATED_CLEAN] == true) return@edit
            val raw = prefs[Keys.THEME]
            if (raw == null) {
                prefs[Keys.THEME_MIGRATED_CLEAN] = true
                return@edit
            }
            val current = runCatching { json.decodeFromString<ThemeConfig>(raw) }.getOrNull()
            if (current != null && current.presetId == ThemeConfig.PRESET_LIQUID_IOS) {
                prefs[Keys.THEME] = json.encodeToString(ThemeConfig.default())
            }
            prefs[Keys.THEME_MIGRATED_CLEAN] = true
        }
    }

    suspend fun setThemeConfig(config: ThemeConfig) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.THEME] = json.encodeToString(config) }
    }

    suspend fun setMirrorSettings(settings: MirrorSettings) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.MIRRORS] = json.encodeToString(settings) }
    }

    suspend fun setTranslatorConfig(config: TranslatorConfig) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.TRANSLATOR] = json.encodeToString(config) }
    }

    suspend fun setIncludePrereleaseDefault(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.INCLUDE_PRERELEASE] = enabled }
    }

    suspend fun setAutoCheckHours(hours: Int) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.AUTO_CHECK_HOURS] = hours.coerceIn(1, 168) }
    }

    suspend fun setBackgroundCheckEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.BG_CHECK] = enabled }
    }

    suspend fun setShizukuInstallEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.SHIZUKU_INSTALL] = enabled }
    }

    suspend fun setLastCheckAt(timestamp: Long) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.LAST_CHECK_AT] = timestamp }
    }

    suspend fun setWifiOnlyDownload(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setAutoUpdateEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.AUTO_UPDATE] = enabled }
    }

    suspend fun setQuietHoursEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.QUIET_ENABLED] = enabled }
    }

    suspend fun setQuietStartHour(hour: Int) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.QUIET_START] = hour.coerceIn(0, 23) }
    }

    suspend fun setQuietEndHour(hour: Int) {
        context.settingsDataStore.edit { prefs -> prefs[Keys.QUIET_END] = hour.coerceIn(0, 23) }
    }

    suspend fun setDownloadDirUri(uri: String?) {
        context.settingsDataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(Keys.DOWNLOAD_DIR) else prefs[Keys.DOWNLOAD_DIR] = uri
        }
    }

    suspend fun themeOnce(): ThemeConfig = themeConfig.first()
    suspend fun mirrorsOnce(): MirrorSettings = mirrorSettings.first()
    suspend fun translatorOnce(): TranslatorConfig = translatorConfig.first()
}
