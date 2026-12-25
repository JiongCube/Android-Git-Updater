package com.github.updatemanager.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.github.updatemanager.AppGraph
import com.github.updatemanager.UpdateManagerApp
import com.github.updatemanager.core.apk.UpdateResolver
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.HomeWidgetTrigger
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.UpdateStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** 后台周期检查 Worker：通过 WorkManager 在联网时轻量拉取 Release 并发送更新通知。 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? UpdateManagerApp ?: return Result.success()
        return try {
            BackgroundUpdateChecker(app.graph).checkAndNotify()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error("Worker", "后台定时检查失败", e)
            Result.retry()
        }
    }
}

/** 调度后台定时检查：开关关闭时取消唯一周期任务；开启时按间隔（1–24h）注册联网约束任务。 */
class UpdateCheckScheduler(private val context: Context) {

    fun schedule(hours: Int, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            AppLogger.info("Worker", "已关闭后台定时检查")
            return
        }
        val interval = hours.coerceIn(1, 24).toLong()
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(interval, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        AppLogger.info(
            "Worker",
            "已调度后台定时检查",
            "每 $interval 小时（联网时执行；受系统省电/自启动/配额影响可能延后）",
        )
    }

    /** 投递一次立即执行的后台检查（用于手动验证 Worker + 通知链路），不影响周期任务。 */
    fun enqueueOneTimeNow() {
        val request = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueue(request)
        AppLogger.info("Worker", "已手动提交一次后台检查任务")
    }

    companion object {
        const val WORK_NAME = "periodic_update_check"
    }
}

/** 轻量检查逻辑：扫描已绑定应用 → 强制刷新各自仓库 Releases → 按通道与跳过版本判定 → 汇总通知。 */
class BackgroundUpdateChecker(private val graph: AppGraph) {

    suspend fun checkAndNotify(): Int {
        val bindings = graph.watchRepo.observeBindings().first()
        if (bindings.isEmpty()) {
            AppLogger.debug("Worker", "后台检查跳过：没有绑定应用")
            return 0
        }
        val installed = runCatching { graph.scanner.scan(includeSystem = false) }
            .getOrDefault(emptyList())
            .associateBy { it.packageName }
        val rules = graph.assetRuleRepo.rules()
        val skipped = graph.skippedRepo.getAll().associateBy { "${it.packageName}@${it.repoFullName}" }
        val lines = mutableListOf<String>()

        for (binding in bindings) {
            val ref = RepoRefParser.parse(binding.repoFullName) ?: continue
            val app = installed[binding.packageName] ?: continue
            // 记录后台检查发现的本机应用版本变化（例如用户通过系统/其他商店升级了应用）
            val prevCode = binding.installedVersionCode
            if (prevCode > 0L && (prevCode != app.versionCode || (binding.installedVersionName.isNotBlank() && binding.installedVersionName != app.versionName))) {
                runCatching {
                    graph.appVersionHistory.record(
                        packageName = app.packageName,
                        appLabel = app.label,
                        repoFullName = ref.fullName,
                        previousVersionName = binding.installedVersionName,
                        previousVersionCode = prevCode,
                        newVersionName = app.versionName,
                        newVersionCode = app.versionCode,
                        source = "background",
                    )
                }
                graph.watchRepo.refreshBindingSnapshot(app)
                AppLogger.info("History", "后台检查记录版本变化：${app.label}", "${binding.installedVersionName}($prevCode) → ${app.versionName}(${app.versionCode})")
            }
            val includePre = graph.watchRepo.findWatch(ref.fullName)?.includePrerelease ?: false
            try {
                val releases = graph.github.getReleases(ref, forceRefresh = true)
                graph.watchRepo.markChecked(ref.fullName, null)
                val resolved = UpdateResolver.resolve(app, ref, releases, includePre, rules)
                if (resolved.status != UpdateStatus.UPDATE_AVAILABLE && resolved.status != UpdateStatus.PRERELEASE_AVAILABLE) {
                    continue
                }
                val skip = skipped["${binding.packageName}@${ref.fullName}"]
                if (skip != null && skip.tagName == resolved.releaseTag) continue
                lines += "${app.label} ${app.versionName} → ${resolved.targetVersionName ?: resolved.releaseTag ?: resolved.releaseTitle}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                graph.watchRepo.markChecked(ref.fullName, e.message)
                AppLogger.warn("Worker", "后台检查 ${ref.fullName} 失败", e.message)
            }
        }
        AppLogger.info(
            "Worker",
            "后台定时检查完成",
            "发现 ${lines.size} 个可更新应用" + if (lines.isNotEmpty()) "：" + lines.joinToString("；") else "",
        )
        HomeWidgetTrigger.notifySummary(lines.size, bindings.size)
        runCatching { graph.settingsStore.setLastCheckAt(System.currentTimeMillis()) }
        if (lines.isNotEmpty()) {
            val quietEnabled = runCatching { graph.settingsStore.quietHoursEnabled.first() }.getOrDefault(false)
            val quietStart = runCatching { graph.settingsStore.quietStartHour.first() }.getOrDefault(22)
            val quietEnd = runCatching { graph.settingsStore.quietEndHour.first() }.getOrDefault(8)
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val quietNow = quietEnabled && quietStart != quietEnd &&
                (if (quietStart < quietEnd) hour in quietStart until quietEnd else hour >= quietStart || hour < quietEnd)
            if (quietNow) {
                AppLogger.info("Worker", "处于免打扰时段（${quietStart}–${quietEnd} 点），跳过通知", "发现 ${lines.size} 个更新")
            } else {
                notifyUpdates(lines)
            }
        }
        return lines.size
    }

    private fun notifyUpdates(lines: List<String>) {
        val context = graph.appContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            AppLogger.info("Worker", "发现 ${lines.size} 个更新，但未授予通知权限，跳过通知")
            return
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(CHANNEL_ID, "更新检查提醒", NotificationManager.IMPORTANCE_DEFAULT)
                    channel.description = "后台定时检查发现可更新应用时提醒"
                    nm.createNotificationChannel(channel)
                }
            }
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pending = launch?.let {
                PendingIntent.getActivity(
                    context,
                    1002,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("发现应用更新")
                .setContentText("${lines.size} 个应用有可用更新")
                .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            if (pending != null) builder.setContentIntent(pending)
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
        }.onFailure { AppLogger.warn("Worker", "发送更新通知失败", it.message) }
    }

    companion object {
        private const val CHANNEL_ID = "update_check"
        private const val NOTIFICATION_ID = 2001
    }
}
