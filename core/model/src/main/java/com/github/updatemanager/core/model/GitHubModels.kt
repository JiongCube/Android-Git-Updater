package com.github.updatemanager.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val signerSha256: String? = null,
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,
    val isSystem: Boolean = false,
)

@Serializable
data class RepoRef(val owner: String, val name: String) {
    val fullName: String get() = "$owner/$name"
    val htmlUrl: String get() = "https://github.com/$owner/$name"
}

@Serializable
data class GitHubUser(
    val login: String = "",
    val name: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
)

@Serializable
data class RepoSummary(
    val id: Long = 0,
    @SerialName("full_name") val fullName: String = "",
    val name: String = "",
    val owner: GitHubUser = GitHubUser(),
    val description: String? = null,
    @SerialName("stargazers_count") val stargazersCount: Int = 0,
    @SerialName("forks_count") val forksCount: Int = 0,
    @SerialName("open_issues_count") val openIssuesCount: Int = 0,
    @SerialName("default_branch") val defaultBranch: String = "main",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("updated_at") val updatedAt: String? = null,
    val language: String? = null,
    val topics: List<String> = emptyList(),
    val archived: Boolean = false,
    val fork: Boolean = false,
)

@Serializable
data class RepoSearchResponse(
    @SerialName("total_count") val totalCount: Int = 0,
    val items: List<RepoSummary> = emptyList(),
)

@Serializable
data class ReleaseAuthor(
    val login: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
)

@Serializable
data class ReleaseAsset(
    val id: Long = 0,
    val name: String = "",
    val size: Long = 0,
    @SerialName("browser_download_url") val downloadUrl: String = "",
    @SerialName("content_type") val contentType: String = "",
    @SerialName("download_count") val downloadCount: Int = 0,
    val digest: String? = null,
)

@Serializable
data class ReleaseInfo(
    val id: Long = 0,
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val author: ReleaseAuthor? = null,
    val assets: List<ReleaseAsset> = emptyList(),
) {
    val isStable: Boolean get() = !prerelease && !draft
    val displayTitle: String get() = name.ifBlank { tagName }
}

@Serializable
data class ForkInfo(
    val id: Long = 0,
    @SerialName("full_name") val fullName: String = "",
    val owner: GitHubUser = GitHubUser(),
    val description: String? = null,
    @SerialName("stargazers_count") val stargazersCount: Int = 0,
    @SerialName("forks_count") val forksCount: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
)

@Serializable
data class ContributorInfo(
    val login: String = "",
    val contributions: Int = 0,
    @SerialName("avatar_url") val avatarUrl: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
)

@Serializable
data class IssueInfo(
    val id: Long = 0,
    val number: Int = 0,
    val title: String = "",
    val state: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("comments") val comments: Int = 0,
    val user: GitHubUser = GitHubUser(),
    @SerialName("pull_request") val pullRequest: PullRequestMarker? = null,
) {
    val isPullRequest: Boolean get() = pullRequest != null
}

@Serializable
data class PullRequestMarker(val url: String = "")

@Serializable
data class ReadmeInfo(
    val repoFullName: String,
    val markdown: String,
    val htmlUrl: String = "",
)

@Serializable
data class ReadmePayload(
    val name: String = "",
    val path: String = "",
    val content: String = "",
    val encoding: String = "base64",
    @SerialName("html_url") val htmlUrl: String = "",
)

/** 仓库数据来源标记，用于离线时区分实时与缓存内容。 */
enum class DataOrigin { NETWORK, CACHE }
