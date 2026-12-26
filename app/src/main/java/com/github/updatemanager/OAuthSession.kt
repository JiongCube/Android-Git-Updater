package com.github.updatemanager

import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.network.GitHubOAuthClient
import com.github.updatemanager.core.network.RefreshResult
import com.github.updatemanager.core.storage.SecureStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * OAuth 会话管理：
 * - 当前令牌优先 PAT，其次 OAuth access_token；
 * - OAuth 令牌带有 expiresAt 时，在过期前 5 分钟自动使用 refresh_token 续期
 *   （GitHub App 的设备流刷新只需要 client_id + refresh_token，不需要 Client Secret）；
 * - 后台定时检查 + OkHttp Authenticator 在 401 时强制刷新，双重保证长时间运行可用；
 * - refresh token 失效（被撤销 / 过期）时清除本地 OAuth 会话并回退匿名访问。
 */
class OAuthSession(
    private val secureStore: SecureStore,
    private val client: GitHubOAuthClient = GitHubOAuthClient(),
) {
    private val mutex = Mutex()

    fun hasPat(): Boolean = !secureStore.getString(SecureStore.KEY_PAT).isNullOrBlank()

    fun currentToken(): String? =
        secureStore.getString(SecureStore.KEY_PAT)?.takeIf { it.isNotBlank() }
            ?: secureStore.getString(SecureStore.KEY_OAUTH_TOKEN)?.takeIf { it.isNotBlank() }

    suspend fun refreshIfNeeded(force: Boolean = false): String? = mutex.withLock {
        if (hasPat()) return@withLock currentToken()
        val accessToken = secureStore.getString(SecureStore.KEY_OAUTH_TOKEN)?.takeIf { it.isNotBlank() }
            ?: return@withLock null
        val refreshToken = secureStore.getString(SecureStore.KEY_OAUTH_REFRESH_TOKEN)?.takeIf { it.isNotBlank() }
            ?: return@withLock accessToken
        val clientId = secureStore.getString(SecureStore.KEY_OAUTH_CLIENT_ID)?.takeIf { it.isNotBlank() }
            ?: return@withLock accessToken

        val now = System.currentTimeMillis()
        val expiresAt = secureStore.getString(SecureStore.KEY_OAUTH_EXPIRES_AT)?.toLongOrNull() ?: 0L
        val refreshExpiresAt = secureStore.getString(SecureStore.KEY_OAUTH_REFRESH_EXPIRES_AT)?.toLongOrNull() ?: 0L
        if (refreshExpiresAt > 0 && now >= refreshExpiresAt) {
            AppLogger.warn("Auth", "OAuth 刷新令牌已过期，需要重新登录", "expiredAt=$refreshExpiresAt")
            return@withLock accessToken
        }
        if (!force && (expiresAt <= 0L || now < expiresAt - REFRESH_BEFORE_MS)) {
            return@withLock accessToken
        }
        return@withLock when (val result = client.refreshAccessToken(clientId, refreshToken)) {
            is RefreshResult.Success -> {
                secureStore.saveOAuthSession(
                    accessToken = result.accessToken,
                    refreshToken = result.refreshToken ?: refreshToken,
                    expiresInSeconds = result.expiresInSeconds,
                    refreshExpiresInSeconds = result.refreshTokenExpiresInSeconds,
                )
                AppLogger.info(
                    "Auth",
                    "OAuth 访问令牌已自动续期",
                    result.expiresInSeconds?.let { "有效期 ${it / 3600} 小时" } ?: "长期有效",
                )
                result.accessToken
            }
            is RefreshResult.Error -> {
                AppLogger.warn("Auth", "OAuth 令牌自动续期失败", result.message)
                if (result.invalidGrant) {
                    secureStore.clearOAuthSession()
                    AppLogger.warn("Auth", "OAuth 登录已失效，已清除本地令牌并回退匿名访问", result.message)
                    null
                } else {
                    accessToken
                }
            }
        }
    }

    /** 供 OkHttp Authenticator 在阻塞线程中调用。 */
    fun refreshBlocking(force: Boolean = true): String? = runBlocking { refreshIfNeeded(force) }

    companion object {
        private const val REFRESH_BEFORE_MS = 5 * 60 * 1000L
    }
}

/**
 * 当 api.github.com 返回 401 且当前使用 OAuth 令牌时，尝试刷新令牌并重试一次请求。
 * 镜像端点与非官方 host 不触发；PAT 无效时不尝试刷新。
 */
class OAuthAuthenticator(private val session: OAuthSession) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (!response.request.url.host.equals("api.github.com", ignoreCase = true)) return null
        if (response.priorResponse != null) return null
        if (session.hasPat()) return null
        val requestToken = response.request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.trim()
            .orEmpty()
        val current = session.currentToken()
        val newToken = if (!current.isNullOrBlank() && current != requestToken) {
            current
        } else {
            session.refreshBlocking(force = true)
        }
        if (newToken.isNullOrBlank() || newToken == requestToken) return null
        return response.request.newBuilder()
            .header("Authorization", "Bearer $newToken")
            .build()
    }
}
