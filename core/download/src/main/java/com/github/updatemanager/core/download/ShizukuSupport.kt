package com.github.updatemanager.core.download

import android.content.pm.PackageManager
import com.github.updatemanager.core.model.AppLogger
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit

enum class ShizukuState {
    /** 未安装 Shizuku 或服务未运行 */
    UNAVAILABLE,

    /** Shizuku 服务可用，但尚未授权本应用 */
    PERMISSION_DENIED,

    /** 已授权，可调用 Shizuku 执行 pm install */
    READY,
}

/**
 * Shizuku 静默安装封装（实验性）：
 * - 通过 Shizuku 的远程进程能力以 shell（uid 2000）执行 `pm install-create / install-write / install-commit`；
 * - APK 通过远程进程 stdin 流式写入，避免应用私有目录对 shell 不可读的问题；
 * - 未安装 Shizuku、服务未运行、未授权、任何步骤失败时都返回 false，由 [InstallHelper] 回退系统安装器。
 */
object ShizukuSupport {

    const val PERMISSION_REQUEST_CODE = 4321

    fun state(): ShizukuState {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return ShizukuState.UNAVAILABLE
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
            .getOrDefault(false)
        return if (granted) ShizukuState.READY else ShizukuState.PERMISSION_DENIED
    }

    fun isReady(): Boolean = state() == ShizukuState.READY

    /** 弹出 Shizuku 授权提示（需在主线程调用）；结果通过监听器或 onResume 后的 state() 查询。 */
    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
            .onFailure { AppLogger.warn("Shizuku", "请求 Shizuku 授权失败", it.message ?: it.javaClass.simpleName) }
    }

    /** 注册授权结果监听，返回可关闭句柄（页面销毁时 close）。 */
    fun addPermissionListener(onResult: (Boolean) -> Unit): AutoCloseable? = runCatching {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == PERMISSION_REQUEST_CODE) {
                onResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        AutoCloseable { runCatching { Shizuku.removeRequestPermissionResultListener(listener) } }
    }.getOrNull()

    /**
     * 通过 Shizuku 静默安装 APK（允许同签名降级，带 `-d -r`）。
     * 成功返回 true；任一步骤失败都会放弃会话并返回 false。
     */
    fun install(apkFile: File): Boolean = runCatching {
        if (state() != ShizukuState.READY) return false
        if (!apkFile.exists() || apkFile.length() <= 0L) return false
        val size = apkFile.length()

        val createOutput = runCommand("pm", "install-create", "-r", "-d", "-S", size.toString())
        val sessionId = Regex("""\[(\d+)]""").find(createOutput)?.groupValues?.getOrNull(1)
        if (sessionId == null) {
            AppLogger.warn("Shizuku", "静默安装：创建安装会话失败", createOutput.take(200))
            return false
        }

        val writeOutput = runCatching {
            val process = newProcess(arrayOf("pm", "install-write", "-S", size.toString(), sessionId, "base"))
            apkFile.inputStream().use { input ->
                process.outputStream.use { output -> input.copyTo(output) }
            }
            val stdout = process.inputStream.bufferedReader().use { it.readText() }
            val stderr = process.errorStream.bufferedReader().use { it.readText() }
            val exit = process.waitFor(120, TimeUnit.SECONDS)
            if (!exit) process.destroy()
            (stdout + "\n" + stderr).trim()
        }.getOrElse { error ->
            AppLogger.warn("Shizuku", "静默安装：写入 APK 失败", error.message)
            ""
        }

        if (!writeOutput.contains("Success")) {
            runCatching { runCommand("pm", "install-abandon", sessionId) }
            AppLogger.warn("Shizuku", "静默安装：install-write 失败", writeOutput.take(200))
            return false
        }

        val commitOutput = runCommand("pm", "install-commit", sessionId)
        val success = commitOutput.contains("Success")
        AppLogger.info(
            "Shizuku",
            if (success) "Shizuku 静默安装成功：${apkFile.name}" else "Shizuku 静默安装失败：${apkFile.name}",
            "session=$sessionId, output=${commitOutput.take(160)}",
        )
        if (!success) runCatching { runCommand("pm", "install-abandon", sessionId) }
        success
    }.onFailure { error ->
        AppLogger.error("Shizuku", "Shizuku 静默安装异常", error.message ?: error.javaClass.simpleName)
    }.getOrDefault(false)

    private fun runCommand(vararg command: String): String {
        val process = newProcess(arrayOf(*command))
        val stdout = process.inputStream.bufferedReader().use { it.readText() }
        val stderr = process.errorStream.bufferedReader().use { it.readText() }
        val finished = process.waitFor(60, TimeUnit.SECONDS)
        if (!finished) process.destroy()
        return (stdout + "\n" + stderr).trim()
    }

    /**
     * Shizuku API 13.1.5 仍提供私有静态 newProcess(cmd, env, dir)（API 14 计划移除，故固定版本）；
     * 通过反射调用，避免依赖其非公开签名。
     */
    private fun newProcess(command: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, command, null, null) as Process
    }
}
