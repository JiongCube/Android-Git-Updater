package com.github.updatemanager.core.storage

import android.content.Context
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.LogEntry
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 日志持久化：把 [AppLogger] 的每条日志以 JSON Lines 追加到 files/logs/app.log，
 * 超过 512KB 时轮转为 app.log.1；应用启动时回读最近 400 条到内存环形缓冲。
 */
class LogStore(private val context: Context) {

    private val logDir = File(context.applicationContext.filesDir, "logs")
    private val logFile = File(logDir, "app.log")
    private val backupFile = File(logDir, "app.log.1")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile
    private var initialized = false

    fun initialize() {
        if (initialized) return
        initialized = true
        runCatching {
            logDir.mkdirs()
            if (logFile.exists()) {
                val entries = logFile.readLines().takeLast(400).mapNotNull { line ->
                    runCatching { json.decodeFromString<LogEntry>(line) }.getOrNull()
                }
                AppLogger.restore(entries)
            }
        }
        AppLogger.addSink { entry -> append(entry) }
        AppLogger.info("Log", "日志系统已启动", "内存上限 1000 条，文件轮转 512KB")
    }

    @Synchronized
    private fun append(entry: LogEntry) {
        runCatching {
            logDir.mkdirs()
            if (logFile.exists() && logFile.length() > MAX_FILE_BYTES) {
                if (backupFile.exists()) backupFile.delete()
                logFile.renameTo(backupFile)
            }
            logFile.appendText(json.encodeToString(entry) + "\n")
        }
    }

    fun exportText(): String = AppLogger.exportText()

    fun fileBytes(): Long =
        (if (logFile.exists()) logFile.length() else 0L) + (if (backupFile.exists()) backupFile.length() else 0L)

    fun logFilePath(): String = logFile.absolutePath

    fun clear() {
        runCatching { logFile.delete() }
        runCatching { backupFile.delete() }
        AppLogger.clear()
        AppLogger.info("Log", "日志已清空")
    }

    companion object {
        private const val MAX_FILE_BYTES = 512 * 1024L
    }
}
