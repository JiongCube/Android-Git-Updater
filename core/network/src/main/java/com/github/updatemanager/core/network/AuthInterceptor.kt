package com.github.updatemanager.core.network

import okhttp3.Interceptor
import okhttp3.Response

/** 由存储层提供当前令牌；匿名模式返回 null。 */
fun interface GitHubTokenProvider {
    fun currentToken(): String?
}

class AuthInterceptor(private val tokenProvider: GitHubTokenProvider) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val token = tokenProvider.currentToken()
        // 安全底线：认证令牌只发送给 GitHub 官方 API，绝不发送给第三方加速镜像
        val isOfficialApi = original.url.host.equals("api.github.com", ignoreCase = true)
        val builder = original.newBuilder()
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "GitHubUpdateManager-Android")
        if (!token.isNullOrBlank() && isOfficialApi) {
            builder.header("Authorization", "Bearer ${token.trim()}")
        } else {
            builder.removeHeader("Authorization")
        }
        return chain.proceed(builder.build())
    }
}
