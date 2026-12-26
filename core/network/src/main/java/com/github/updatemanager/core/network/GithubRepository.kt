package com.github.updatemanager.core.network

import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.ContributorInfo
import com.github.updatemanager.core.model.ForkInfo
import com.github.updatemanager.core.model.GitHubUser
import com.github.updatemanager.core.model.IssueInfo
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.ReadmeInfo
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.RepoSearchResponse
import com.github.updatemanager.core.model.RepoSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64

data class CachedReleases(
    val releases: List<ReleaseInfo>,
    val etag: String?,
    val fetchedAt: Long,
)

/** 由核心存储层实现，网络层只依赖这个接口以保持分层清晰。 */
interface ReleaseCacheStore {
    suspend fun getCachedReleases(repoFullName: String): CachedReleases?
    suspend fun putCachedReleases(repoFullName: String, etag: String?, releases: List<ReleaseInfo>)
}

interface GithubRepository {
    suspend fun getRepo(ref: RepoRef): RepoSummary
    suspend fun getReleases(ref: RepoRef, forceRefresh: Boolean = false): List<ReleaseInfo>
    /** 仅从本地缓存读取 Releases（不联网、忽略 TTL）；无缓存返回 null。 */
    suspend fun getCachedReleases(ref: RepoRef): List<ReleaseInfo>?
    suspend fun getLatestRelease(ref: RepoRef): ReleaseInfo
    suspend fun getReadme(ref: RepoRef): ReadmeInfo
    suspend fun getForks(ref: RepoRef, page: Int = 1): List<ForkInfo>
    suspend fun getContributors(ref: RepoRef): List<ContributorInfo>
    suspend fun getIssues(ref: RepoRef, page: Int = 1, state: String = "all"): List<IssueInfo>
    suspend fun getCurrentUser(): GitHubUser
    /** 通过 GitHub Search API 搜索仓库（用于「已装应用反查仓库」与「发现仓库」）。 */
    suspend fun searchRepositories(
        query: String,
        limit: Int = 6,
        sort: String = "stars",
        order: String = "desc",
        page: Int = 1,
    ): List<RepoSummary>
    val mirrorRouter: MirrorRouter
}

class DefaultGithubRepository(
    private val api: GitHubApi,
    override val mirrorRouter: MirrorRouter,
    private val apiBaseUrl: String = DEFAULT_API_BASE,
    private val cacheStore: ReleaseCacheStore? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : GithubRepository {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun getRepo(ref: RepoRef): RepoSummary =
        request("/repos/${ref.owner}/${ref.name}") { api.getRepo(it) }

    override suspend fun getReleases(ref: RepoRef, forceRefresh: Boolean): List<ReleaseInfo> {
        val cached = runCatching { cacheStore?.getCachedReleases(ref.fullName) }.getOrNull()
        if (!forceRefresh && cached != null && clock() - cached.fetchedAt < CACHE_TTL_MS) {
            AppLogger.debug("Github", "使用本地 Release 缓存（TTL 内）", "${ref.fullName}，${cached.releases.size} 条")
            return cached.releases
        }
        return try {
            val first = fetchReleasesPage(ref, 1, cached?.etag)
            if (first.notModified) {
                AppLogger.info("Github", "Release 未变化（ETag / 304）", "${ref.fullName}，复用缓存 ${cached?.releases?.size ?: 0} 条")
                cached?.releases ?: emptyList()
            } else {
                val all = first.items.toMutableList()
                var page = 2
                while (first.items.size >= PAGE_SIZE && page <= MAX_PAGES) {
                    val next = fetchReleasesPage(ref, page, null)
                    if (next.notModified || next.items.isEmpty()) break
                    all += next.items
                    if (next.items.size < PAGE_SIZE) break
                    page++
                }
                runCatching { cacheStore?.putCachedReleases(ref.fullName, first.etag, all) }
                    .onFailure { AppLogger.warn("Github", "写入 Release 缓存失败", "${ref.fullName}：${it.message}") }
                AppLogger.info("Github", "拉取 Releases 成功", "${ref.fullName}，共 ${all.size} 条")
                all
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 网络失败时降级为缓存内容（离线可看更新日志）
            if (cached != null) {
                AppLogger.warn("Github", "网络失败，降级使用 Release 缓存", "${ref.fullName}：${e.message}")
                cached.releases
            } else {
                throw mapThrowable(e)
            }
        }
    }

    override suspend fun getCachedReleases(ref: RepoRef): List<ReleaseInfo>? =
        runCatching { cacheStore?.getCachedReleases(ref.fullName)?.releases }.getOrNull()

    override suspend fun getLatestRelease(ref: RepoRef): ReleaseInfo =
        request("/repos/${ref.owner}/${ref.name}/releases/latest") { api.getLatestRelease(it) }

    override suspend fun getReadme(ref: RepoRef): ReadmeInfo {
        val payload = request("/repos/${ref.owner}/${ref.name}/readme") { api.getReadme(it) }
        val markdown = if (payload.encoding.equals("base64", ignoreCase = true) && payload.content.isNotBlank()) {
            runCatching {
                String(Base64.getMimeDecoder().decode(payload.content), Charsets.UTF_8)
            }.getOrDefault("")
        } else {
            ""
        }
        val text = markdown.ifBlank { "_README 内容为空或体积过大，无法在应用内展示，请打开仓库主页查看。_" }
        return ReadmeInfo(
            repoFullName = ref.fullName,
            markdown = text,
            htmlUrl = payload.htmlUrl.ifBlank { "${ref.htmlUrl}#readme" },
        )
    }

    override suspend fun getForks(ref: RepoRef, page: Int): List<ForkInfo> =
        request("/repos/${ref.owner}/${ref.name}/forks?per_page=30&page=$page&sort=newest") { api.listForks(it) }

    override suspend fun getContributors(ref: RepoRef): List<ContributorInfo> =
        request("/repos/${ref.owner}/${ref.name}/contributors?per_page=50") { api.listContributors(it) }

    override suspend fun getIssues(ref: RepoRef, page: Int, state: String): List<IssueInfo> {
        val safeState = state.takeIf { it in setOf("all", "open", "closed") } ?: "all"
        return request("/repos/${ref.owner}/${ref.name}/issues?state=$safeState&per_page=30&page=$page") { api.listIssues(it) }
    }

    override suspend fun getCurrentUser(): GitHubUser = request("/user") { api.getCurrentUser(it) }

    override suspend fun searchRepositories(
        query: String,
        limit: Int,
        sort: String,
        order: String,
        page: Int,
    ): List<RepoSummary> {
        val cleaned = query.trim()
        if (cleaned.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(cleaned, "UTF-8")
        val safeSort = sort.takeIf { it in setOf("stars", "forks", "updated", "help-wanted-issues") } ?: "stars"
        val safeOrder = order.takeIf { it == "asc" || it == "desc" } ?: "desc"
        val path = "/search/repositories?q=$encoded&per_page=${limit.coerceIn(1, 30)}&page=${page.coerceAtLeast(1)}&sort=$safeSort&order=$safeOrder"
        val response: RepoSearchResponse = request(path) { api.searchRepos(it) }
        return response.items
    }

    private data class ReleasesPage(
        val items: List<ReleaseInfo>,
        val etag: String?,
        val notModified: Boolean,
    )

    private class ApiAttemptException(
        val error: GithubException,
        val retryable: Boolean,
        cause: Throwable? = null,
    ) : Exception(error.message, cause)

    private suspend fun fetchReleasesPage(ref: RepoRef, page: Int, etag: String?): ReleasesPage {
        val path = "/repos/${ref.owner}/${ref.name}/releases?per_page=$PAGE_SIZE&page=$page"
        val endpoints = mirrorRouter.endpoints(MirrorKind.API, apiBaseUrl + path)
        return hedgedApiCall(path, endpoints) { endpoint ->
            val started = clock()
            try {
                val response: Response<List<ReleaseInfo>> = api.listReleases(endpoint.url, etag)
                val latency = clock() - started
                when {
                    response.code() == 304 -> {
                        mirrorRouter.recordSuccess(endpoint, MirrorKind.API, latency)
                        ReleasesPage(emptyList(), etag, notModified = true)
                    }
                    response.isSuccessful -> {
                        mirrorRouter.recordSuccess(endpoint, MirrorKind.API, latency)
                        ReleasesPage(
                            items = response.body().orEmpty(),
                            etag = response.headers()["ETag"],
                            notModified = false,
                        )
                    }
                    else -> {
                        val error = buildHttpError(response.code(), response.headers(), response.errorBody()?.string())
                        mirrorRouter.recordFailure(endpoint, MirrorKind.API, error.message)
                        throw ApiAttemptException(error, isRetryable(endpoint, error))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiAttemptException) {
                throw e
            } catch (e: IOException) {
                val mapped = if (e is GithubException) e else GithubException.network(e)
                mirrorRouter.recordFailure(endpoint, MirrorKind.API, mapped.message)
                throw ApiAttemptException(mapped, retryable = true, cause = e)
            }
        }
    }

    /**
     * 国内网络优化（请求对冲 / Hedged Requests）：
     * 先请求首选端点；若 [HEDGE_DELAY_MS] 内没有返回，立即并行启动下一个镜像（官方与镜像竞速），
     * 采用最先成功的结果并取消其余请求。某端点快速失败时立即尝试下一个。
     * 非可重试错误（例如官方 API 限额/认证失败）直接结束，避免无效请求。
     * 认证请求只会由 [AuthInterceptor] 发给官方 api.github.com。
     */
    private suspend fun <T> hedgedApiCall(
        path: String,
        endpoints: List<MirrorEndpoint>,
        attempt: suspend (MirrorEndpoint) -> T,
    ): T = coroutineScope {
        if (endpoints.isEmpty()) throw GithubException(-1, "没有可用的 GitHub API 地址")
        if (endpoints.size == 1) {
            return@coroutineScope try {
                attempt(endpoints[0])
            } catch (e: ApiAttemptException) {
                AppLogger.error("Github", "请求失败（全部端点）", "$path -> ${e.error.message}")
                throw e.error
            }
        }
        val results = Channel<Pair<Int, Result<T>>>(Channel.UNLIMITED)
        val jobs = mutableListOf<Job>()
        var nextIndex = 0
        var active = 0
        fun launchNext() {
            if (nextIndex >= endpoints.size) return
            val index = nextIndex
            val endpoint = endpoints[nextIndex++]
            active++
            jobs += launch {
                val outcome = try {
                    Result.success(attempt(endpoint))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiAttemptException) {
                    Result.failure(e)
                } catch (e: Throwable) {
                    val mapped = mapThrowable(e)
                    Result.failure(ApiAttemptException(mapped, isRetryable(endpoint, mapped)))
                }
                results.send(index to outcome)
            }
        }
        launchNext()
        var lastError: GithubException? = null
        try {
            while (active > 0) {
                val pair = if (active == 1 && nextIndex < endpoints.size) {
                    withTimeoutOrNull(HEDGE_DELAY_MS) { results.receive() }
                } else {
                    results.receive()
                }
                if (pair == null) {
                    // 当前端点响应偏慢，启动备用端点并行竞速
                    AppLogger.debug("Github", "首选端点响应较慢，启动备用镜像并行请求", "$path -> ${endpoints.getOrNull(nextIndex)?.mirrorName ?: "备用"}")
                    launchNext()
                    continue
                }
                active--
                val (index, outcome) = pair
                if (outcome.isSuccess) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope outcome.getOrThrow()
                }
                val failure = outcome.exceptionOrNull() as ApiAttemptException
                lastError = failure.error
                if (!failure.retryable) {
                    jobs.forEach { it.cancel() }
                    AppLogger.error("Github", "请求失败（不可重试）：${endpoints.getOrNull(index)?.mirrorName ?: "未知端点"}", "$path -> ${failure.error.message}")
                    throw failure.error
                }
                if (active == 0 && nextIndex < endpoints.size) launchNext()
            }
            val error = lastError ?: GithubException(-1, "没有可用的 GitHub API 地址")
            AppLogger.error("Github", "请求失败（全部端点）", "$path -> ${error.message}")
            throw error
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    /** 官方端点遵守限流/认证错误不重试；镜像端点失败一律视为可切换到下一个端点。 */
    private fun isRetryable(endpoint: MirrorEndpoint, error: GithubException): Boolean =
        endpoint.mirrorId != MirrorRouter.OFFICIAL_ID || (error.retryable && !error.rateLimited)

    private suspend fun <T> request(path: String, block: suspend (String) -> T): T {
        val endpoints = mirrorRouter.endpoints(MirrorKind.API, apiBaseUrl + path)
        return hedgedApiCall(path, endpoints) { endpoint ->
            val started = clock()
            try {
                val result = block(endpoint.url)
                mirrorRouter.recordSuccess(endpoint, MirrorKind.API, clock() - started)
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                val error = buildHttpError(
                    code = e.code(),
                    headers = e.response()?.headers(),
                    errorBody = e.response()?.errorBody()?.string(),
                )
                mirrorRouter.recordFailure(endpoint, MirrorKind.API, error.message)
                throw ApiAttemptException(error, isRetryable(endpoint, error), e)
            } catch (e: IOException) {
                val mapped = if (e is GithubException) e else GithubException.network(e)
                mirrorRouter.recordFailure(endpoint, MirrorKind.API, mapped.message)
                throw ApiAttemptException(mapped, retryable = true, cause = e)
            }
        }
    }

    private fun buildHttpError(code: Int, headers: Headers?, errorBody: String?): GithubException {
        val remaining = headers?.get("x-ratelimit-remaining")?.toIntOrNull()
        val reset = headers?.get("x-ratelimit-reset")?.toLongOrNull()
        val rawMessage = errorBody?.let { body ->
            runCatching {
                json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
        }
        val rateLimited = (code == 403 || code == 429) &&
            (remaining == 0 || rawMessage?.contains("rate limit", ignoreCase = true) == true)
        val message = ErrorMessages.userFacing(code, rawMessage ?: "HTTP $code", rateLimited, reset)
        return GithubException(code, message, rateLimited, remaining, reset)
    }

    private fun mapThrowable(t: Throwable): GithubException = when (t) {
        is GithubException -> t
        is HttpException -> buildHttpError(t.code(), t.response()?.headers(), t.response()?.errorBody()?.string())
        is IOException -> GithubException.network(t)
        else -> GithubException(-1, t.message ?: t.javaClass.simpleName)
    }

    companion object {
        const val DEFAULT_API_BASE = "https://api.github.com"
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 5
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        /** 首选端点超过该耗时后，并行启动备用镜像竞速。 */
        const val HEDGE_DELAY_MS = 800L
    }
}
