package com.github.updatemanager.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

@Serializable
enum class LogLevel { DEBUG, INFO, WARN, ERROR }

@Serializable
data class LogEntry(
    val timestamp: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val detail: String? = null,
) {
    fun formatLine(): String {
        val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(Date(timestamp))
        val base = "$time [${level.name}] [$tag] $message"
        return if (detail.isNullOrBlank()) base else "$base | ${detail.replace("\n", " ")}"
    }

    fun formatFull(): String =
        if (detail.isNullOrBlank()) formatLine() else formatLine() + "\n    " + detail.replace("\n", "\n    ")
}

/**
 * 应用内日志中心：内存环形缓冲（最近 1000 条）+ StateFlow 供界面实时展示。
 * [com.github.updatemanager.core.storage.LogStore] 会注册 sink 把日志追加到文件并负责恢复历史。
 * 严禁写入 PAT、翻译 API Key 等敏感信息。
 */
object AppLogger {

    private const val MAX_ENTRIES = 1000

    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()
    private val sinks = mutableListOf<(LogEntry) -> Unit>()

    fun debug(tag: String, message: String, detail: String? = null) = log(LogLevel.DEBUG, tag, message, detail)

    fun info(tag: String, message: String, detail: String? = null) = log(LogLevel.INFO, tag, message, detail)

    fun warn(tag: String, message: String, detail: String? = null) = log(LogLevel.WARN, tag, message, detail)

    fun error(tag: String, message: String, throwable: Throwable? = null) =
        log(LogLevel.ERROR, tag, message, throwable?.let { "${it.javaClass.simpleName}: ${it.message}" })

    fun error(tag: String, message: String, detail: String) = log(LogLevel.ERROR, tag, message, detail)

    fun log(level: LogLevel, tag: String, message: String, detail: String? = null) {
        val entry = LogEntry(System.currentTimeMillis(), level, tag, message, detail)
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) buffer.removeFirst()
            buffer.addLast(entry)
            _logs.value = buffer.toList()
            sinks.forEach { sink -> runCatching { sink(entry) } }
        }
    }

    fun restore(entries: List<LogEntry>) {
        if (entries.isEmpty()) return
        synchronized(lock) {
            entries.takeLast(MAX_ENTRIES).forEach { buffer.addLast(it) }
            while (buffer.size > MAX_ENTRIES) buffer.removeFirst()
            _logs.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _logs.value = emptyList()
        }
    }

    fun addSink(sink: (LogEntry) -> Unit) {
        synchronized(lock) { sinks.add(sink) }
    }

    fun exportText(entries: List<LogEntry> = logs.value): String = entries.joinToString("\n") { it.formatFull() }

    fun recent(limit: Int = 300): List<LogEntry> = logs.value.takeLast(limit)
}

/**
 * 后台检查「立即执行」触发点：由 app 模块在初始化时注册真实实现（WorkManager 一次性任务），
 * Feature 模块通过它触发，避免反向依赖 app 模块。
 */
object BackgroundCheckTrigger {
    @Volatile
    var runNow: (() -> Unit)? = null

    fun trigger(): Boolean {
        val action = runNow ?: return false
        return runCatching { action() }.isSuccess
    }
}
