package com.github.updatemanager.core.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 敏感信息（PAT、翻译服务 Key）使用 Android Keystore 加密存储。
 * 不进入日志、不进入 JSON 导出与系统备份。
 */
class SecureStore(context: Context) {

    private val prefs: SharedPreferences = runCatching {
        val appContext = context.applicationContext
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrElse {
        // 个别机型 Keystore 异常时降级为私有 SharedPreferences，避免启动崩溃
        context.applicationContext.getSharedPreferences("${FILE_NAME}_fallback", Context.MODE_PRIVATE)
    }

    fun getString(key: String): String? = prefs.getString(key, null)

    fun putString(key: String, value: String?) {
        val editor = prefs.edit()
        if (value.isNullOrBlank()) editor.remove(key) else editor.putString(key, value)
        editor.apply()
    }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun has(key: String): Boolean = !getString(key).isNullOrBlank()

    /** 保存 OAuth 登录会话（访问令牌 + 可选的刷新令牌与过期时间；过期时间为空表示长期有效）。 */
    fun saveOAuthSession(
        accessToken: String,
        refreshToken: String?,
        expiresInSeconds: Long?,
        refreshExpiresInSeconds: Long?,
    ) {
        val now = System.currentTimeMillis()
        putString(KEY_OAUTH_TOKEN, accessToken)
        putString(KEY_OAUTH_REFRESH_TOKEN, refreshToken)
        if (expiresInSeconds != null && expiresInSeconds > 0) {
            putString(KEY_OAUTH_EXPIRES_AT, (now + expiresInSeconds * 1000L).toString())
        } else {
            remove(KEY_OAUTH_EXPIRES_AT)
        }
        if (refreshExpiresInSeconds != null && refreshExpiresInSeconds > 0) {
            putString(KEY_OAUTH_REFRESH_EXPIRES_AT, (now + refreshExpiresInSeconds * 1000L).toString())
        } else {
            remove(KEY_OAUTH_REFRESH_EXPIRES_AT)
        }
    }

    /** 清除 OAuth 访问令牌、刷新令牌及过期时间（保留 Client ID 方便下次登录）。 */
    fun clearOAuthSession() {
        remove(KEY_OAUTH_TOKEN)
        remove(KEY_OAUTH_REFRESH_TOKEN)
        remove(KEY_OAUTH_EXPIRES_AT)
        remove(KEY_OAUTH_REFRESH_EXPIRES_AT)
    }

    companion object {
        private const val FILE_NAME = "secure_store"
        const val KEY_PAT = "github_pat"
        const val KEY_OAUTH_TOKEN = "github_oauth_token"
        const val KEY_OAUTH_REFRESH_TOKEN = "github_oauth_refresh_token"
        const val KEY_OAUTH_EXPIRES_AT = "github_oauth_expires_at"
        const val KEY_OAUTH_REFRESH_EXPIRES_AT = "github_oauth_refresh_expires_at"
        const val KEY_OAUTH_CLIENT_ID = "github_oauth_client_id"
        const val KEY_AZURE_KEY = "azure_translator_key"
        const val KEY_CUSTOM_API_KEY = "custom_translate_key"
        const val KEY_GOOGLE_KEY = "google_translate_key"
    }
}
