package com.github.updatemanager.core.network

import java.io.IOException

open class GithubException(
    val code: Int,
    override val message: String,
    val rateLimited: Boolean = false,
    val remaining: Int? = null,
    val resetAtEpochSeconds: Long? = null,
) : IOException(message) {

    val retryable: Boolean get() = code < 0 || code == 429 || code >= 500 || code == 408

    companion object {
        fun network(cause: Throwable): GithubException =
            GithubException(-1, "网络不可用：${cause.message ?: cause.javaClass.simpleName}")
    }
}

object ErrorMessages {
    fun userFacing(code: Int, message: String, rateLimited: Boolean, resetAtEpochSeconds: Long?): String {
        if (rateLimited) {
            val reset = resetAtEpochSeconds?.let { "，约 " + formatReset(it) } ?: ""
            return "GitHub API 匿名限额已用尽（60 次/小时）$reset。可在设置中填写 PAT 提额至 5000 次/小时。"
        }
        return when (code) {
            401 -> "认证失败：PAT 无效或已过期。"
            403 -> "访问被拒绝（403）：$message"
            404 -> "未找到仓库或资源（404），请检查地址/私有仓库权限。"
            422 -> "请求无法处理（422）：$message"
            else -> "请求失败（$code）：$message"
        }
    }

    private fun formatReset(epochSeconds: Long): String {
        val diff = epochSeconds * 1000 - System.currentTimeMillis()
        if (diff <= 0) return "稍后重试"
        val minutes = diff / 60_000
        return if (minutes > 0) "$minutes 分钟后重置" else "${diff / 1000} 秒后重置"
    }
}
