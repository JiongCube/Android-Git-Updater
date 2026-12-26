package com.github.updatemanager.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.github.updatemanager.AppGraph
import com.github.updatemanager.UpdateManagerApp
import com.github.updatemanager.core.apk.UpdateResolver
import com.github.updatemanager.core.download.DownloadRequest
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.RepoRefParser
import com.github.updatemanager.core.model.UpdateStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * 充电 + 未计费网络（近似 Wi-Fi）时自动下载更新并尝试静默安装。
 * 通过 WorkManager 周期任务 + 约束（[Constraints.requiresCharging]、[NetworkType.UNMETERED]）触发，
 * 只在插电且连 Wi-Fi 的时段执行，避免耗电与流量；安装仅走 Shizuku 静默通道，不弹系统安装器。
 */
class AutoUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? UpdateManagerApp ?: return Result.success()
        return try {
            AutoUpdater(app.graph).checkDownloadAndInstall()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error("AutoUpdate", "自动更新检查/下载失败", e)
            Result.retry()
        }
    }
}

/** 调度充电 + Wi-Fi 自动更新：关闭时取消周期任务，开启时注册约束任务。 */
class AutoUpdateScheduler(private val context: Context) {

    fun schedule(enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            AppLogger.info("AutoUpdate", "已关闭「充电 + Wi-Fi 自动更新」")
            return
        }
        val request = PeriodicWorkRequestBuilder<AutoUpdateWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(true)
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        AppLogger.info("AutoUpdate", "已调度「充电 + Wi-Fi 自动更新」", "每 $INTERVAL_HOURS 小时，仅充电且连接未计费网络时执行")
    }

    companion object {
        const val WORK_NAME = "auto_update_wifi_charging"
        const val INTERVAL_HOURS = 6L
    }
}

/** 轻量自动更新逻辑：扫描绑定应用 → 判定可更新 → 提交下载（autoInstall=true）→ 完成后静默安装。 */
class AutoUpdater(private val graph: AppGraph) {

    suspend fun checkDownloadAndInstall(): Int {
        val bindings = graph.watchRepo.observeBindings().first()
        if (bindings.isEmpty()) {
            AppLogger.debug("AutoUpdate", "自动更新跳过：没有绑定应用")
            return 0
        }
        val installed = runCatching { graph.scanner.scan(includeSystem = false) }
            .getOrDefault(emptyList())
            .associateBy { it.packageName }
        val rules = graph.assetRuleRepo.rules()
        val skipped = graph.skippedRepo.getAll().associateBy { "${it.packageName}@${it.repoFullName}" }
        var enqueued = 0

        for (binding in bindings) {
            if (binding.trackOnly) continue
            val ref = RepoRefParser.parse(binding.repoFullName) ?: continue
            val app = installed[binding.packageName] ?: continue
            val includePre = graph.watchRepo.findWatch(ref.fullName)?.includePrerelease ?: false
            try {
                val releases = graph.github.getReleases(ref, forceRefresh = true)
                graph.watchRepo.markChecked(ref.fullName, null)
                val resolved = UpdateResolver.resolve(app, ref, releases, includePre, rules)
                if (resolved.status != UpdateStatus.UPDATE_AVAILABLE &&
                    resolved.status != UpdateStatus.PRERELEASE_AVAILABLE
                ) {
                    continue
                }
                val asset = resolved.asset ?: continue
                val skip = skipped["${binding.packageName}@${ref.fullName}"]
                if (skip != null && skip.tagName == resolved.releaseTag) continue
                val urls = graph.mirrorRouter.endpoints(MirrorKind.ASSET, asset.downloadUrl).map { it.url }
                val request = DownloadRequest(
                    taskId = "auto:${ref.fullName}:${resolved.releaseId}:${asset.id}",
                    packageName = app.packageName,
                    repoFullName = ref.fullName,
                    assetName = asset.name,
                    urls = urls,
                    expectedSha256 = asset.digest,
                    autoInstall = true,
                )
                if (graph.downloadManager.enqueue(request)) {
                    enqueued++
                    AppLogger.info("AutoUpdate", "已提交自动下载", "${app.label} -> ${asset.name}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                graph.watchRepo.markChecked(ref.fullName, e.message)
                AppLogger.warn("AutoUpdate", "自动检查 ${ref.fullName} 失败", e.message)
            }
        }
        AppLogger.info("AutoUpdate", "自动更新检查完成", "提交 $enqueued 个下载任务")
        return enqueued
    }
}
