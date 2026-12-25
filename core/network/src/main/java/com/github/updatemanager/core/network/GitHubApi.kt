package com.github.updatemanager.core.network

import com.github.updatemanager.core.model.ContributorInfo
import com.github.updatemanager.core.model.ForkInfo
import com.github.updatemanager.core.model.GitHubUser
import com.github.updatemanager.core.model.IssueInfo
import com.github.updatemanager.core.model.ReadmePayload
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoSearchResponse
import com.github.updatemanager.core.model.RepoSummary
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Url

/**
 * 全部接口使用 @Url 传入完整地址，便于按仓库/资产级别切换镜像端点。
 */
interface GitHubApi {

    @GET
    suspend fun getRepo(@Url url: String): RepoSummary

    @GET
    suspend fun listReleases(
        @Url url: String,
        @Header("If-None-Match") ifNoneMatch: String? = null,
    ): Response<List<ReleaseInfo>>

    @GET
    suspend fun getLatestRelease(@Url url: String): ReleaseInfo

    @GET
    suspend fun getReadme(@Url url: String): ReadmePayload

    @GET
    suspend fun listForks(@Url url: String): List<ForkInfo>

    @GET
    suspend fun listContributors(@Url url: String): List<ContributorInfo>

    @GET
    suspend fun listIssues(@Url url: String): List<IssueInfo>

    @GET
    suspend fun getCurrentUser(@Url url: String): GitHubUser

    @GET
    suspend fun searchRepos(@Url url: String): RepoSearchResponse
}
