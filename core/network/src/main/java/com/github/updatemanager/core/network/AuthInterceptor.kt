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
        val request = if (token.isNullOrBlank()) {
            original.newBuilder()
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "GitHubUpdateManager-Android")
                .build()
        } else {
            original.newBuilder()
                .header("Authorization", "Bearer ${token.trim()}")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "GitHubUpdateManager-Android")
                .build()
        }
        return chain.proceed(request)
    }
}
