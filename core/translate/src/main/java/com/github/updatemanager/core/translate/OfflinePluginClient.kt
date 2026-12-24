package com.github.updatemanager.core.translate

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class OfflinePluginInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val component: ComponentName,
)

/**
 * 离线翻译插件（独立 APK）客户端：
 * 通过隐式 Action `com.github.updatemanager.action.OFFLINE_TRANSLATE` 发现已安装插件，
 * 绑定其 Service 后用 Messenger + Bundle 通信（请求：requestId/text/targetLanguage；响应：requestId/ok/text/error）。
 * 主应用清单已声明对应 <queries>，无需 QUERY_ALL_PACKAGES。
 */
class OfflinePluginClient(context: Context) {

    private val appContext = context.applicationContext

    fun findPlugin(): OfflinePluginInfo? {
        val pm = appContext.packageManager
        val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(Intent(ACTION), PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(Intent(ACTION), 0)
        }
        val info = services.firstOrNull { resolve ->
            val serviceInfo = resolve.serviceInfo ?: return@firstOrNull false
            serviceInfo.packageName != appContext.packageName
        }?.serviceInfo ?: return null
        val appInfo = info.applicationInfo
        val label = runCatching { appInfo.loadLabel(pm).toString() }.getOrDefault(info.packageName)
        val versionName = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(info.packageName, 0).versionName
        }.getOrNull().orEmpty()
        return OfflinePluginInfo(
            packageName = info.packageName,
            label = label,
            versionName = versionName,
            component = ComponentName(info.packageName, info.name),
        )
    }

    suspend fun translate(text: String, targetLanguage: String): String {
        val plugin = findPlugin() ?: throw IOException("未安装离线翻译插件 APK")
        return try {
            withTimeout(PLUGIN_TIMEOUT_MS) { translateWithService(plugin, text, targetLanguage) }
        } catch (e: TimeoutCancellationException) {
            throw IOException("离线翻译插件响应超时")
        }
    }

    private suspend fun translateWithService(
        plugin: OfflinePluginInfo,
        text: String,
        targetLanguage: String,
    ): String = suspendCancellableCoroutine { continuation ->
        val requestId = UUID.randomUUID().toString()
        var connection: ServiceConnection? = null
        val cleanup = {
            connection?.let { conn -> runCatching { appContext.unbindService(conn) } }
            connection = null
        }
        val replyHandler = Handler(Looper.getMainLooper()) { message ->
            val data = message.data
            if (message.what == MSG_RESULT && data?.getString("requestId") == requestId) {
                cleanup()
                if (continuation.isActive) {
                    if (data.getBoolean("ok", false)) {
                        continuation.resume(data.getString("text").orEmpty())
                    } else {
                        continuation.resumeWithException(IOException(data.getString("error") ?: "离线插件翻译失败"))
                    }
                }
            }
            true
        }
        val replyMessenger = Messenger(replyHandler)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (!continuation.isActive || binder == null) return
                runCatching {
                    val request = Message.obtain(null, MSG_TRANSLATE).apply {
                        data = Bundle().apply {
                            putString("requestId", requestId)
                            putString("text", text)
                            putString("targetLanguage", targetLanguage)
                        }
                        replyTo = replyMessenger
                    }
                    Messenger(binder).send(request)
                }.onFailure { error ->
                    cleanup()
                    if (continuation.isActive) {
                        continuation.resumeWithException(IOException("向离线插件发送请求失败：${error.message}"))
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit

            override fun onBindingDied(name: ComponentName?) {
                cleanup()
                if (continuation.isActive) continuation.resumeWithException(IOException("离线插件连接已断开"))
            }

            override fun onNullBinding(name: ComponentName?) {
                cleanup()
                if (continuation.isActive) continuation.resumeWithException(IOException("离线插件服务未返回 Binder"))
            }
        }
        connection = conn
        val bound = runCatching {
            appContext.bindService(Intent(ACTION).setComponent(plugin.component), conn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) {
            connection = null
            if (continuation.isActive) continuation.resumeWithException(IOException("无法绑定离线翻译插件（可能未安装或被停用）"))
            return@suspendCancellableCoroutine
        }
        continuation.invokeOnCancellation { cleanup() }
    }

    companion object {
        const val ACTION = "com.github.updatemanager.action.OFFLINE_TRANSLATE"
        const val MSG_TRANSLATE = 1
        const val MSG_RESULT = 2
        private const val PLUGIN_TIMEOUT_MS = 20_000L
    }
}
