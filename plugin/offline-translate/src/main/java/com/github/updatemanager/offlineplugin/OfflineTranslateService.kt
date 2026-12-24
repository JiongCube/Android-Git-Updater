package com.github.updatemanager.offlineplugin

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger

/** 供宿主应用绑定的离线翻译服务：Messenger 收发 Bundle，实际翻译在独立后台线程执行。 */
class OfflineTranslateService : Service() {

    private lateinit var workerThread: HandlerThread
    private lateinit var messenger: Messenger

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("offline-translate").also { it.start() }
        val handler = Handler(workerThread.looper) { message ->
            if (message.what == MSG_TRANSLATE) {
                handleRequest(message)
                true
            } else {
                false
            }
        }
        messenger = Messenger(handler)
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun handleRequest(message: Message) {
        val replyTo = message.replyTo
        val request = message.data
        val requestId = request?.getString("requestId").orEmpty()
        val text = request?.getString("text").orEmpty()
        val targetLanguage = request?.getString("targetLanguage") ?: "zh-Hans"
        val result = runCatching { GlossaryTranslator.translate(text, targetLanguage) }
            .getOrElse { GlossaryResult(ok = false, text = "", error = it.message ?: "离线插件内部错误") }
        val replyData = Bundle().apply {
            putString("requestId", requestId)
            putBoolean("ok", result.ok)
            putString("text", result.text)
            putString("error", result.error)
        }
        runCatching {
            replyTo?.send(Message.obtain(null, MSG_RESULT).apply { data = replyData })
        }
    }

    override fun onDestroy() {
        workerThread.quitSafely()
        super.onDestroy()
    }

    companion object {
        const val MSG_TRANSLATE = 1
        const val MSG_RESULT = 2
    }
}
