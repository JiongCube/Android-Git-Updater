package com.github.updatemanager.core.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
    }

    val themeConfig: Flow<ThemeConfig> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.THEME]?.let { raw ->
            runCatching { json.decodeFromString<ThemeConfig>(raw) }.getOrNull()
        } ?: ThemeConfig.default()
    }

    val mirrorSettings: Flow<MirrorSettings> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.MIRRORS]?.let { raw ->
            runCatching { json.decodeFromString<MirrorSettings>(raw) }.getOrNull()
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

    /** 是否优先尝试 Shizuku 静默安装（失败会自动回退系统安装器）。 */
    val shizukuInstallEnabled: Flow<Boolean> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.SHIZUKU_INSTALL] ?: false
    }

    /** 自定义下载目录（SAF 树 URI 字符串）；null 表示使用默认的应用专属目录。 */
    val downloadDirUri: Flow<String?> = context.settingsDataStore.data.map { prefs ->
        prefs[Keys.DOWNLOAD_DIR]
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

    suspend fun setDownloadDirUri(uri: String?) {
        context.settingsDataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(Keys.DOWNLOAD_DIR) else prefs[Keys.DOWNLOAD_DIR] = uri
        }
    }

    suspend fun themeOnce(): ThemeConfig = themeConfig.first()
    suspend fun mirrorsOnce(): MirrorSettings = mirrorSettings.first()
    suspend fun translatorOnce(): TranslatorConfig = translatorConfig.first()
}
