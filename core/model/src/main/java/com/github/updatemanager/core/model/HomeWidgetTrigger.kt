package com.github.updatemanager.core.model

/**
 * 桌面小组件 / 快捷磁贴刷新触发点：由 app 模块注册真实实现（写 SharedPreferences 并更新 Widget / Tile），
 * Feature 模块只上报「待更新数 + 已绑定数」，避免反向依赖 app 模块。
 */
object HomeWidgetTrigger {
    @Volatile
    var update: ((pending: Int, bound: Int) -> Unit)? = null

    fun notifySummary(pending: Int, bound: Int) {
        runCatching { update?.invoke(pending, bound) }
    }
}
