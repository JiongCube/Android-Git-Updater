package com.github.updatemanager.ui.theme

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "未知大小"
    return when {
        bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
        bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

/** 将 GitHub 的 ISO-8601 时间（如 2026-12-01T08:30:00Z）转为本地日期。 */
fun formatIsoDate(iso: String?): String {
    if (iso.isNullOrBlank()) return "未知时间"
    return runCatching {
        val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val date: Date = parser.parse(iso) ?: return iso.take(10)
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(date)
    }.getOrDefault(iso.take(10))
}

fun formatEpochDate(epochMillis: Long): String {
    if (epochMillis <= 0) return "未知"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
}
