package com.github.updatemanager.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.storage.FavoriteRepository
import com.github.updatemanager.core.storage.db.FavoriteRepoEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FavoritesUiState(
    val favorites: List<FavoriteRepoEntity> = emptyList(),
    val editing: FavoriteRepoEntity? = null,
    val message: String? = null,
)

/** 我的收藏：按分组标签展示收藏的 GitHub 仓库，可编辑备注/分组并跳转仓库浏览。 */
class FavoritesViewModel(
    private val favoriteRepo: FavoriteRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(FavoritesUiState())
    val state: StateFlow<FavoritesUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            favoriteRepo.observeAll().collect { list ->
                _state.update { it.copy(favorites = list) }
            }
        }
    }

    fun startEdit(favorite: FavoriteRepoEntity) = _state.update { it.copy(editing = favorite) }

    fun dismissEdit() = _state.update { it.copy(editing = null) }

    fun saveMeta(repoFullName: String, note: String, groupLabel: String) {
        viewModelScope.launch {
            runCatching { favoriteRepo.setMeta(repoFullName, note, groupLabel) }
                .onSuccess {
                    AppLogger.info("Favorites", "更新收藏备注/分组", "$repoFullName, 分组=${groupLabel.ifBlank { "未分组" }}")
                    _state.update { it.copy(editing = null, message = "已保存备注与分组") }
                }
                .onFailure { e -> _state.update { it.copy(editing = null, message = "保存失败：${e.message}") } }
        }
    }

    fun remove(repoFullName: String) {
        viewModelScope.launch {
            runCatching { favoriteRepo.delete(repoFullName) }
            AppLogger.info("Favorites", "移除收藏", repoFullName)
            _state.update { it.copy(message = "已移除收藏 $repoFullName") }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
