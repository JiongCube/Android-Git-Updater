package com.github.updatemanager.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.storage.AppVersionChange
import com.github.updatemanager.core.storage.AppVersionHistoryRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AppVersionHistoryUiState(
    val changes: List<AppVersionChange> = emptyList(),
    val message: String? = null,
)

/** 已装应用版本变更历史：展示检查更新 / 后台检查发现的本机应用版本前后变化。 */
class AppVersionHistoryViewModel(
    private val historyRepo: AppVersionHistoryRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AppVersionHistoryUiState())
    val state: StateFlow<AppVersionHistoryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            historyRepo.observeAll().collect { list ->
                _state.update { it.copy(changes = list) }
            }
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            runCatching { historyRepo.clear() }
            AppLogger.info("History", "清空应用版本变更历史")
            _state.update { it.copy(message = "已清空版本变更历史") }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }
}
