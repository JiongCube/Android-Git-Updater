package com.github.updatemanager.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 系统安装/卸载广播事件总线：AppGraph 接收系统广播后通知首页刷新。 */
object PackageEventBus {
    private val _events = MutableStateFlow(0L)
    val events: StateFlow<Long> = _events.asStateFlow()

    fun notifyChanged() {
        _events.value = System.currentTimeMillis()
    }
}
