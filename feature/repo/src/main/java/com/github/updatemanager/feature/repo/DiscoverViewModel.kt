package com.github.updatemanager.feature.repo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.RepoSummary
import com.github.updatemanager.core.network.GithubRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class DiscoverMode(val label: String) {
    POPULAR("热门 Android"),
    TRENDING("近期更新"),
    RISING("新星崛起"),
    NEWEST("最新收录"),
    KOTLIN("Kotlin 应用"),
    FDROID("F-Droid"),
}

enum class DiscoverCategory(val label: String, val keyword: String) {
    ALL("全部分类", ""),
    TOOLS("工具", "tools"),
    GAMES("游戏", "game"),
    MEDIA("影音", "player"),
    READING("阅读", "reader"),
    DEV("开发", "developer"),
    NETWORK("下载/网络", "network"),
    SYSTEM("启动器/系统", "launcher"),
}

data class DiscoverUiState(
    val mode: DiscoverMode = DiscoverMode.POPULAR,
    val category: DiscoverCategory = DiscoverCategory.ALL,
    val queryInput: String = "",
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val results: List<RepoSummary> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = true,
    val error: String? = null,
)

/**
 * 发现仓库：基于 GitHub Search API 提供「热门 Android / 近期更新 / 新星崛起」三个榜单与关键字搜索，
 * 结果可点击进入仓库浏览页。
 */
class DiscoverViewModel(
    private val github: GithubRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state.asStateFlow()

    private var requestToken = 0

    init {
        load(reset = true)
    }

    fun selectMode(mode: DiscoverMode) {
        if (mode == _state.value.mode) return
        _state.update { it.copy(mode = mode, queryInput = "", results = emptyList(), page = 0, hasMore = true, error = null) }
        load(reset = true)
    }

    fun selectCategory(category: DiscoverCategory) {
        if (category == _state.value.category) return
        _state.update { it.copy(category = category, results = emptyList(), page = 0, hasMore = true, error = null) }
        load(reset = true)
    }

    fun setQueryInput(value: String) = _state.update { it.copy(queryInput = value) }

    fun search() = load(reset = true)

    fun clearSearch() {
        _state.update { it.copy(queryInput = "", results = emptyList(), page = 0, hasMore = true, error = null) }
        load(reset = true)
    }

    fun retry() = load(reset = true)

    fun loadMore() {
        val current = _state.value
        if (current.loading || current.loadingMore || !current.hasMore) return
        viewModelScope.launch {
            _state.update { it.copy(loadingMore = true, error = null) }
            try {
                val nextPage = current.page + 1
                val items = fetch(current, nextPage)
                _state.update {
                    it.copy(
                        results = it.results + items,
                        page = nextPage,
                        hasMore = items.size >= PAGE_SIZE,
                        loadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(loadingMore = false, error = e.message ?: "加载更多失败") }
            }
        }
    }

    private fun load(reset: Boolean) {
        val token = ++requestToken
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val current = _state.value
                val items = fetch(current, 1)
                if (token != requestToken) return@launch
                AppLogger.info(
                    "Discover",
                    "发现仓库加载完成：${current.mode.label}",
                    "关键词=\"${effectiveQuery(current)}\"，返回 ${items.size} 个仓库",
                )
                _state.update {
                    it.copy(
                        results = items,
                        page = 1,
                        hasMore = items.size >= PAGE_SIZE,
                        loading = false,
                        loadingMore = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (token != requestToken) return@launch
                AppLogger.error("Discover", "发现仓库加载失败", e)
                _state.update { it.copy(loading = false, loadingMore = false, error = e.message ?: "加载失败") }
            }
        }
    }

    private suspend fun fetch(state: DiscoverUiState, page: Int): List<RepoSummary> {
        val query = effectiveQuery(state)
        val sort = if (state.mode == DiscoverMode.TRENDING && state.queryInput.isBlank()) "updated" else "stars"
        return github.searchRepositories(
            query = query,
            limit = PAGE_SIZE,
            sort = sort,
            order = "desc",
            page = page,
        )
    }

    private fun effectiveQuery(state: DiscoverUiState): String {
        val keyword = state.category.keyword
        val custom = state.queryInput.trim()
        if (custom.isNotBlank()) return if (keyword.isBlank()) custom else "$custom $keyword"
        val since = LocalDate.now().minusDays(30)
        val week = LocalDate.now().minusDays(7)
        val base = when (state.mode) {
            DiscoverMode.POPULAR -> "android in:name,description,topics stars:>500"
            DiscoverMode.TRENDING -> "android pushed:>$since"
            DiscoverMode.RISING -> "android created:>$since stars:>100"
            DiscoverMode.NEWEST -> "android created:>$week stars:>20"
            DiscoverMode.KOTLIN -> "android language:kotlin stars:>200"
            DiscoverMode.FDROID -> "fdroid stars:>100"
        }
        return if (keyword.isBlank()) base else "$base $keyword"
    }

    companion object {
        private const val PAGE_SIZE = 20
    }
}
