package com.github.updatemanager.feature.repo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.model.ContributorInfo
import com.github.updatemanager.core.model.ForkInfo
import com.github.updatemanager.core.model.IssueInfo
import com.github.updatemanager.core.model.ReadmeInfo
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.RepoSummary
import com.github.updatemanager.core.network.GithubRepository
import com.github.updatemanager.core.storage.FavoriteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RepoTab(val label: String) {
    OVERVIEW("概览"),
    README("README"),
    RELEASES("Releases"),
    FORKS("Forks"),
    CONTRIBUTORS("贡献者"),
    ISSUES("Issues"),
}

data class RepoBrowserUiState(
    val repoFullName: String = "",
    val ref: RepoRef? = null,
    val tab: RepoTab = RepoTab.OVERVIEW,
    val loadingTab: RepoTab? = null,
    val loadingMore: Boolean = false,
    val repo: RepoSummary? = null,
    val readme: ReadmeInfo? = null,
    val releases: List<ReleaseInfo> = emptyList(),
    val forks: List<ForkInfo> = emptyList(),
    val contributors: List<ContributorInfo> = emptyList(),
    val issues: List<IssueInfo> = emptyList(),
    val forksPage: Int = 0,
    val issuesPage: Int = 0,
    val hasMoreForks: Boolean = true,
    val hasMoreIssues: Boolean = true,
    val isFavorite: Boolean = false,
    val loadedTabs: Set<RepoTab> = emptySet(),
    val issueStateFilter: String = "all",
    val issueTypeFilter: String = "all",
    val issueQuery: String = "",
    val forkQuery: String = "",
    val forkSort: String = "newest",
    val error: String? = null,
    val message: String? = null,
)

class RepoBrowserViewModel(
    repoFullName: String,
    private val github: GithubRepository,
    private val favoriteRepo: FavoriteRepository,
    initialTab: RepoTab = RepoTab.OVERVIEW,
) : ViewModel() {

    private val initialTab: RepoTab = initialTab
    private val _state = MutableStateFlow(
        RepoBrowserUiState(
            repoFullName = repoFullName,
            ref = RepoRefParser.parse(repoFullName),
            tab = initialTab,
        ),
    )
    val state: StateFlow<RepoBrowserUiState> = _state.asStateFlow()

    private val loadingTabs = mutableSetOf<RepoTab>()

    init {
        viewModelScope.launch {
            val favorite = runCatching { favoriteRepo.isFavorite(repoFullName) }.getOrDefault(false)
            _state.update { it.copy(isFavorite = favorite) }
        }
        loadTab(this.initialTab, force = false)
    }

    fun selectTab(tab: RepoTab) {
        _state.update { it.copy(tab = tab, error = null) }
        loadTab(tab, force = false)
    }

    fun refresh() {
        val tab = _state.value.tab
        loadTab(tab, force = true)
    }

    fun retryCurrentTab() {
        loadTab(_state.value.tab, force = true)
    }

    fun toggleFavorite() {
        val fullName = _state.value.repoFullName
        viewModelScope.launch {
            runCatching { favoriteRepo.toggle(fullName) }.onSuccess {
                val next = !_state.value.isFavorite
                _state.update { it.copy(isFavorite = next, message = if (next) "已加入收藏" else "已取消收藏") }
            }.onFailure { e ->
                _state.update { it.copy(message = "收藏操作失败：${e.message}") }
            }
        }
    }

    private fun loadTab(tab: RepoTab, force: Boolean) {
        val ref = _state.value.ref
        if (ref == null) {
            _state.update { it.copy(error = "仓库地址无法识别：${it.repoFullName}") }
            return
        }
        val current = _state.value
        if (!force && tab in current.loadedTabs) return
        if (!loadingTabs.add(tab)) return
        viewModelScope.launch {
            _state.update { it.copy(loadingTab = tab, error = null) }
            try {
                when (tab) {
                    RepoTab.OVERVIEW -> {
                        val repo = github.getRepo(ref)
                        _state.update { it.copy(repo = repo, loadedTabs = it.loadedTabs + tab) }
                    }
                    RepoTab.README -> {
                        val readme = github.getReadme(ref)
                        _state.update { it.copy(readme = readme, loadedTabs = it.loadedTabs + tab) }
                    }
                    RepoTab.RELEASES -> {
                        val releases = github.getReleases(ref, force)
                        _state.update { it.copy(releases = releases, loadedTabs = it.loadedTabs + tab) }
                    }
                    RepoTab.FORKS -> {
                        val page = 1
                        val forks = github.getForks(ref, page)
                        _state.update {
                            it.copy(
                                forks = forks,
                                forksPage = page,
                                hasMoreForks = forks.size >= PAGE_SIZE,
                                loadedTabs = it.loadedTabs + tab,
                            )
                        }
                    }
                    RepoTab.CONTRIBUTORS -> {
                        val contributors = github.getContributors(ref)
                        _state.update { it.copy(contributors = contributors, loadedTabs = it.loadedTabs + tab) }
                    }
                    RepoTab.ISSUES -> {
                        val issues = github.getIssues(ref, 1, _state.value.issueStateFilter)
                        _state.update {
                            it.copy(
                                issues = issues,
                                issuesPage = 1,
                                hasMoreIssues = issues.size >= PAGE_SIZE,
                                loadedTabs = it.loadedTabs + tab,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: "加载失败") }
            } finally {
                loadingTabs.remove(tab)
                _state.update { if (it.loadingTab == tab) it.copy(loadingTab = null) else it }
            }
        }
    }

    fun loadMoreForks() {
        val state = _state.value
        val ref = state.ref ?: return
        if (state.loadingMore || !state.hasMoreForks) return
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            try {
                val nextPage = state.forksPage + 1
                val more = github.getForks(ref, nextPage)
                _state.update {
                    it.copy(
                        forks = it.forks + more,
                        forksPage = nextPage,
                        hasMoreForks = more.size >= PAGE_SIZE,
                        loadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loadingMore = false, message = e.message ?: "加载更多 Forks 失败") }
            }
        }
    }

    fun loadMoreIssues() {
        val state = _state.value
        val ref = state.ref ?: return
        if (state.loadingMore || !state.hasMoreIssues) return
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            try {
                val nextPage = state.issuesPage + 1
                val more = github.getIssues(ref, nextPage, _state.value.issueStateFilter)
                _state.update {
                    it.copy(
                        issues = it.issues + more,
                        issuesPage = nextPage,
                        hasMoreIssues = more.size >= PAGE_SIZE,
                        loadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loadingMore = false, message = e.message ?: "加载更多 Issues 失败") }
            }
        }
    }

    fun selectIssueState(state: String) {
        if (state == _state.value.issueStateFilter) return
        _state.update {
            it.copy(
                issueStateFilter = state,
                issues = emptyList(),
                issuesPage = 0,
                hasMoreIssues = true,
                loadedTabs = it.loadedTabs - RepoTab.ISSUES,
                error = null,
            )
        }
        loadTab(RepoTab.ISSUES, force = true)
    }

    fun setIssueTypeFilter(type: String) = _state.update { it.copy(issueTypeFilter = type) }

    fun setIssueQuery(query: String) = _state.update { it.copy(issueQuery = query) }

    fun setForkQuery(query: String) = _state.update { it.copy(forkQuery = query) }

    fun setForkSort(sort: String) = _state.update { it.copy(forkSort = sort) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    companion object {
        private const val PAGE_SIZE = 30
    }
}
