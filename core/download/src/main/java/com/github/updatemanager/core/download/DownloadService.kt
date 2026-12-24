package com.github.updatemanager.core.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.github.updatemanager.core.model.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** 前台下载服务：仅负责在下载期间维持进程存活并展示进度通知，实际下载由 [DownloadManager] 执行。 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var currentTaskId: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID) ?: return START_NOT_STICKY
        val manager = DownloadCenter.managerOrNull() ?: run { stopSelf(); return START_NOT_STICKY }
        currentTaskId = taskId
        createChannel()
        startForegroundCompat(buildNotification("准备下载…", null, 0, 0))

        collectJob?.cancel()
        collectJob = scope.launch {
            manager.tasks.collectLatest { all ->
                val task = all[taskId]
                if (task == null) {
                    stopSelfSafely()
                    return@collectLatest
                }
                when (task.status) {
                    DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELED, DownloadStatus.PAUSED -> {
                        val text = when (task.status) {
                            DownloadStatus.COMPLETED -> "下载完成，点击返回应用安装"
                            DownloadStatus.PAUSED -> "下载已暂停"
                            DownloadStatus.CANCELED -> "下载已取消"
                            else -> task.error ?: "下载失败"
                        }
                        notify(NOTIFICATION_ID, buildNotification(text, task.assetName, task.downloadedBytes, task.totalBytes, indeterminate = false))
                        stopSelfSafely()
                    }
                    else -> {
                        val text = buildString {
                            append(task.assetName)
                            if (task.totalBytes > 0) {
                                append("（${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}）")
                            } else if (task.downloadedBytes > 0) {
                                append("（${formatBytes(task.downloadedBytes)}）")
                            }
                            if (task.speedBytesPerSec > 0) append(" · ${formatBytes(task.speedBytesPerSec)}/s")
                        }
                        notify(
                            NOTIFICATION_ID,
                            buildNotification(text, task.assetName, task.downloadedBytes, task.totalBytes, indeterminate = task.totalBytes <= 0, status = task.status),
                        )
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        collectJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun stopSelfSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(false)
        }
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(CHANNEL_ID, "APK 下载", NotificationManager.IMPORTANCE_LOW)
                channel.description = "显示更新包下载进度"
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(
        text: String,
        title: String?,
        downloaded: Long,
        total: Long,
        indeterminate: Boolean = false,
        status: DownloadStatus = DownloadStatus.RUNNING,
    ): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pending = if (launchIntent != null) {
            PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            null
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title ?: "GitHub 更新管理器")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(status == DownloadStatus.RUNNING || status == DownloadStatus.QUEUED || status == DownloadStatus.VERIFYING)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (pending != null) builder.setContentIntent(pending)
        if (status == DownloadStatus.RUNNING || status == DownloadStatus.QUEUED || status == DownloadStatus.VERIFYING) {
            if (indeterminate || total <= 0) {
                builder.setProgress(0, 0, true)
            } else {
                builder.setProgress(100, ((downloaded * 100) / total).toInt().coerceIn(0, 100), false)
            }
        }
        return builder.build()
    }

    private fun notify(id: Int, notification: Notification) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id, notification)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format("%.2f GB", bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> String.format("%.1f MB", bytes / 1024.0 / 1024)
        bytes >= 1024 -> String.format("%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    companion object {
        private const val CHANNEL_ID = "apk_download"
        private const val NOTIFICATION_ID = 1001
        const val EXTRA_TASK_ID = "extra_task_id"

        fun intent(context: Context, taskId: String): Intent =
            Intent(context, DownloadService::class.java).putExtra(EXTRA_TASK_ID, taskId)
    }
}

/** 启动前台下载服务以展示进度通知；若系统限制后台启动前台服务则忽略（下载本身仍会继续）。 */
fun startDownloadNotification(context: Context, taskId: String) {
    runCatching {
        val intent = DownloadService.intent(context, taskId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }
}

/** 下载引擎与安装辅助工具的全局访问点，由 Application 启动时初始化。 */
object DownloadCenter {
    @Volatile
    private var instance: DownloadManager? = null

    @Volatile
    private var installer: InstallHelper? = null

    fun init(manager: DownloadManager, installHelper: InstallHelper) {
        instance = manager
        installer = installHelper
    }

    val manager: DownloadManager
        get() = instance ?: error("DownloadCenter 尚未初始化")

    fun managerOrNull(): DownloadManager? = instance

    val installHelper: InstallHelper
        get() = installer ?: error("DownloadCenter 尚未初始化")
}
