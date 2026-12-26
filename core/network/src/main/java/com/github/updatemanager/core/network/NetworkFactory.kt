package com.github.updatemanager.core.network

import android.content.Context
import com.github.updatemanager.core.model.MirrorSettings
import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import retrofit2.Retrofit
import java.io.File
import java.util.concurrent.TimeUnit

object NetworkFactory {

    val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }

    fun createOkHttpClient(
        context: Context,
        tokenProvider: GitHubTokenProvider,
        authenticator: Authenticator? = null,
    ): OkHttpClient {
        val cacheDir = File(context.cacheDir, "github_http_cache")
        val builder = OkHttpClient.Builder()
            .cache(Cache(cacheDir, 32L * 1024 * 1024))
            // 复用连接池 + HTTP/2 多路复用，减少国内高延迟链路上的握手次数
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor(AuthInterceptor(tokenProvider))
        if (authenticator != null) builder.authenticator(authenticator)
        return builder.build()
    }

    fun createApi(client: OkHttpClient): GitHubApi {
        val contentType = "application/json".toMediaType()
        return Retrofit.Builder()
            .baseUrl(DefaultGithubRepository.DEFAULT_API_BASE + "/")
            .client(client)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(GitHubApi::class.java)
    }

    fun createRepository(
        client: OkHttpClient,
        router: MirrorRouter,
        cacheStore: ReleaseCacheStore?,
        apiBaseUrl: String = DefaultGithubRepository.DEFAULT_API_BASE,
    ): GithubRepository = DefaultGithubRepository(
        api = createApi(client),
        mirrorRouter = router,
        apiBaseUrl = apiBaseUrl,
        cacheStore = cacheStore,
    )

    /** 供纯 JVM 单元测试使用：无缓存、无拦截器的客户端。 */
    fun createTestApi(baseUrl: String = "http://localhost:8080/"): GitHubApi {
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        val contentType = "application/json".toMediaType()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(GitHubApi::class.java)
    }

    fun defaultRouter(): MirrorRouter = MirrorRouter(MirrorSettings())
}
