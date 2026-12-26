package com.github.updatemanager.core.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.DocumentsContract
import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class DownloadRequest(
    val taskId: String,
    val packageName: String,
    val repoFullName: String,
    val assetName: String,
    /** 按优先级排列的候选下载地址（官方 + 已启用镜像）。 */
    val urls: List<String>,
    /** release 提供的 checksums，若存在则下载后校验。 */
    val expectedSha256: String? = null,
    /** 下载完成后是否自动尝试静默安装（充电+Wi-Fi 自动更新场景，仅 Shizuku，不弹系统安装器）。 */
    val autoInstall: Boolean = false,
)

/**
 * APK 下载引擎：Range 断点续传、暂停/恢复、失败自动切换下一个镜像重试、可选 SHA-256 校验。
 * 必须在应用启动时通过 [DownloadCenter.init] 注入单例。
 */
class DownloadManager(
    context: Context,
    private val client: OkHttpClient,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val requests = ConcurrentHashMap<String, DownloadRequest>()

    /** 自定义下载目录（SAF 树 URI 字符串）；为 null 时保存到应用专属目录。 */
    @Volatile
    var exportDirectoryUri: String? = null

    /** 下载完成回调（参数：请求、最终文件）；由 AppGraph 注册用于写入下载历史，便于旧版回滚。 */
    @Volatile
    var onCompleted: ((DownloadRequest, File) -> Unit)? = null

    /** 任务状态变化回调（persist=true 写入任务表用于进程恢复；false 表示移除）。 */
    @Volatile
    var onTaskChanged: ((DownloadRequest, Boolean) -> Unit)? = null

    /** 仅 Wi-Fi 下载（由 AppGraph 根据设置同步）。 */
    @Volatile
    var wifiOnly: Boolean = false

    /** 并发下载上限：同时最多 2 个任务下载，其余排队。 */
    private val downloadSemaphore = Semaphore(2)

    /** 专门用于多镜像并发探测的客户端：单次探测总超时 6 秒，避免慢镜像拖住选路。 */
    private val probeClient: OkHttpClient by lazy {
        client.newBuilder().callTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    private val _tasks = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val tasks: StateFlow<Map<String, DownloadProgress>> = _tasks.asStateFlow()

    private val _completed = MutableStateFlow<Map<String, String>>(emptyMap())
    /** taskId -> 完成后的 APK 绝对路径 */
    val completedFiles: StateFlow<Map<String, String>> = _completed.asStateFlow()

    fun updateExportDirectory(uri: String?) {
        exportDirectoryUri = uri?.takeIf { it.isNotBlank() }
    }

    fun downloadDir(): File {
        val base = appContext.getExternalFilesDir("apk") ?: File(appContext.filesDir, "apk")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun enqueue(request: DownloadRequest): Boolean {
        if (request.urls.isEmpty()) {
            AppLogger.warn("Download", "无法开始下载：没有可用地址", request.assetName)
            return false
        }
        requests[request.taskId] = request
        runCatching { onTaskChanged?.invoke(request, true) }
        AppLogger.info("Download", "加入下载队列：${request.assetName}", "repo=${request.repoFullName}, 候选地址 ${request.urls.size} 个")
        val existing = jobs[request.taskId]
        if (existing?.isActive == true) return false
        _tasks.update { current ->
            current + (request.taskId to DownloadProgress(
                taskId = request.taskId,
                packageName = request.packageName,
                repoFullName = request.repoFullName,
                assetName = request.assetName,
                status = DownloadStatus.QUEUED,
            ))
        }
        val job = scope.launch { runDownload(request) }
        jobs[request.taskId] = job
        return true
    }

    fun pause(taskId: String) {
        AppLogger.info("Download", "暂停下载", "taskId=$taskId")
        jobs[taskId]?.cancel()
        jobs.remove(taskId)
        requests[taskId]?.let { req -> runCatching { onTaskChanged?.invoke(req, false) } }
        _tasks.update { current ->
            val old = current[taskId] ?: return@update current
            current + (taskId to old.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0))
        }
    }

    fun resume(taskId: String): Boolean {
        val request = requests[taskId] ?: return false
        if (jobs[taskId]?.isActive == true) return false
        if (_tasks.value[taskId]?.status == DownloadStatus.COMPLETED) return false
        AppLogger.info("Download", "继续下载：${request.assetName}", "taskId=$taskId")
        runCatching { onTaskChanged?.invoke(request, true) }
        _tasks.update { current ->
            val old = current[taskId] ?: return@update current
            current + (taskId to old.copy(status = DownloadStatus.QUEUED, error = null))
        }
        val job = scope.launch { runDownload(request, resumeFromScratch = false) }
        jobs[taskId] = job
        return true
    }

    fun cancel(taskId: String) {
        AppLogger.info("Download", "取消下载", "taskId=$taskId")
        jobs.remove(taskId)?.cancel()
        val request = requests.remove(taskId)
        if (request != null) {
            runCatching { onTaskChanged?.invoke(request, false) }
            if (_tasks.value[taskId]?.status != DownloadStatus.COMPLETED) {
                partFile(request).delete()
                deleteSegmentParts(targetFile(request))
            }
        }
        _tasks.update { it - taskId }
    }

    fun clearFinished() {
        _tasks.update { current ->
            current.filterValues {
                it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED
            }.let { finished -> current - finished.keys }
        }
        _completed.update { current ->
            current.filterKeys { key -> _tasks.value[key]?.status == DownloadStatus.COMPLETED }
        }
    }

    private fun safeKey(taskId: String): String = taskId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)

    private fun partFile(request: DownloadRequest): File {
        val dir = downloadDir()
        val safeName = request.assetName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "${safeKey(request.taskId)}_$safeName.part")
    }

    private fun targetFile(request: DownloadRequest): File {
        val dir = downloadDir()
        val safeName = request.assetName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "${safeKey(request.taskId)}_$safeName")
    }

    private suspend fun runDownload(request: DownloadRequest, resumeFromScratch: Boolean = false) {
        downloadSemaphore.withPermit { runDownloadInner(request, resumeFromScratch) }
    }

    private suspend fun runDownloadInner(request: DownloadRequest, resumeFromScratch: Boolean = false) {
        val taskId = request.taskId
        if (resumeFromScratch) partFile(request).delete()
        if (wifiOnly && !isOnWifi()) {
            val msg = "已开启仅 Wi-Fi 下载，当前网络不是 Wi-Fi"
            jobs.remove(taskId)
            AppLogger.warn("Download", "跳过下载：$msg", request.assetName)
            runCatching { onTaskChanged?.invoke(request, false) }
            update(taskId) { it.copy(status = DownloadStatus.FAILED, speedBytesPerSec = 0, error = msg) }
            return
        }
        var lastError: String? = null
        val orderedUrls = if (request.urls.size > 1) orderByRaceSpeed(request.urls) else request.urls
        for (url in orderedUrls) {
            currentCoroutineContext().ensureActive()
            try {
                update(taskId) { it.copy(status = DownloadStatus.RUNNING, error = null) }
                AppLogger.debug("Download", "开始连接下载地址", url.take(160))
                downloadFromUrl(taskId, url, partFile(request), targetFile(request))
                verifyShaIfNeeded(request, targetFile(request), taskId)
                val file = targetFile(request)
                val exportedPath = exportToUserDirectory(request.assetName, file)
                AppLogger.info("Download", "下载完成：${request.assetName}", "大小=${file.length()}B, 保存位置=$exportedPath")
                _completed.update { it + (taskId to file.absolutePath) }
                runCatching { onCompleted?.invoke(request, file) }
                    .onFailure { AppLogger.warn("Download", "下载完成回调失败", it.message) }
                runCatching { onTaskChanged?.invoke(request, false) }
                update(taskId) {
                    it.copy(
                        status = DownloadStatus.COMPLETED,
                        downloadedBytes = file.length(),
                        totalBytes = file.length(),
                        speedBytesPerSec = 0,
                        filePath = file.absolutePath,
                        exportedPath = exportedPath,
                        error = null,
                    )
                }
                jobs.remove(taskId)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                AppLogger.warn("Download", "下载地址失败，尝试下一个", "$url -> $lastError")
                // 如果服务端不支持 Range 或校验失败，清掉半成品，下一个镜像从头开始
                if (e is RangeNotSupportedException || e is ChecksumMismatchException) {
                    partFile(request).delete()
                    deleteSegmentParts(targetFile(request))
                    update(taskId) { it.copy(downloadedBytes = 0, totalBytes = -1) }
                }
            }
        }
        jobs.remove(taskId)
        runCatching { onTaskChanged?.invoke(request, false) }
        AppLogger.error("Download", "下载失败：${request.assetName}", lastError ?: "未知错误")
        update(taskId) {
            it.copy(
                status = DownloadStatus.FAILED,
                speedBytesPerSec = 0,
                error = lastError ?: "所有下载地址均失败",
            )
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /**
     * 多镜像并发竞速选路：对所有候选地址同时发起 `Range: bytes=0-0` 轻量探测，
     * 按首包耗时从快到慢重排；失败地址排到末尾，全部失败时保持原顺序。
     * 之后下载仍按该顺序单路进行，失败继续自动降级到下一个地址。
     */
    private suspend fun orderByRaceSpeed(urls: List<String>): List<String> {
        if (urls.size <= 1) return urls
        val candidates = urls.take(MAX_RACE_CANDIDATES)
        val results = coroutineScope {
            candidates.map { url ->
                async(Dispatchers.IO) {
                    val started = System.nanoTime()
                    val ok = runCatching {
                        val probe = Request.Builder()
                            .url(url)
                            .header("User-Agent", "GitHubUpdateManager-Android")
                            .header("Accept", "application/octet-stream")
                            .header("Range", "bytes=0-0")
                            .build()
                        probeClient.newCall(probe).execute().use { response ->
                            runCatching { response.peekBody(1) }
                            response.code in 200..399 || response.code == 416
                        }
                    }.getOrDefault(false)
                    val latencyMs = (System.nanoTime() - started) / 1_000_000
                    RaceResult(url, ok, latencyMs)
                }
            }.awaitAll()
        }
        val fastest = results.filter { it.ok }.sortedBy { it.latencyMs }.map { it.url }
        val failed = results.filterNot { it.ok }.map { it.url }
        val rest = urls.drop(candidates.size)
        val sorted = (fastest + failed + rest).distinct()
        if (fastest.isNotEmpty()) {
            val summary = results.filter { it.ok }
                .sortedBy { it.latencyMs }
                .joinToString("；") { "${it.url.take(70)} ${it.latencyMs}ms" }
            AppLogger.info("Download", "多镜像并发测速完成，优先使用最快线路", summary)
        } else {
            AppLogger.warn("Download", "多镜像并发测速全部失败，按原顺序尝试", "共 ${urls.size} 个地址")
        }
        return sorted
    }

    private data class RaceResult(val url: String, val ok: Boolean, val latencyMs: Long)

    /**
     * 下载单条地址：先探测资源是否支持 Range 且体积足够大，满足条件则分片多线程下载，
     * 否则退化为单流下载（带断点续传）。
     */
    private suspend fun downloadFromUrl(taskId: String, url: String, part: File, target: File) {
        val probe = probeSize(url)
        if (probe != null && probe.supportsRange && probe.total >= SEGMENT_THRESHOLD) {
            if (part.exists()) part.delete()
            deleteSegmentParts(target)
            downloadSegmented(taskId, url, target, probe.total)
            return
        }
        downloadSingleStream(taskId, url, part, target)
    }

    private data class SizeProbe(val total: Long, val supportsRange: Boolean)

    private fun probeSize(url: String): SizeProbe? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "GitHubUpdateManager-Android")
            .header("Accept", "application/octet-stream")
            .header("Range", "bytes=0-0")
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (response.code == 206) {
                    val total = response.header("Content-Range")
                        ?.substringAfterLast('/')
                        ?.toLongOrNull()
                        ?.takeIf { it > 0 } ?: -1L
                    SizeProbe(total, true)
                } else if (response.isSuccessful) {
                    val total = response.body?.contentLength()?.takeIf { it > 0 }
                        ?: response.header("Content-Length")?.toLongOrNull() ?: -1L
                    val supportsRange = response.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                    SizeProbe(total, supportsRange)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private suspend fun downloadSingleStream(taskId: String, url: String, part: File, target: File) {
        val existing = if (part.exists()) part.length() else 0L
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "GitHubUpdateManager-Android")
            .header("Accept", "application/octet-stream")
        if (existing > 0) builder.header("Range", "bytes=$existing-")

        withContext(Dispatchers.IO) {
            client.newCall(builder.build()).execute().use { response ->
                if (response.code == 416) {
                    throw RangeNotSupportedException("服务端拒绝续传（416）")
                }
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }
                val append = response.code == 206 && existing > 0
                val body = response.body ?: throw IOException("响应为空")
                val total = when {
                    append -> existing + body.contentLength().coerceAtLeast(0)
                    else -> body.contentLength().coerceAtLeast(-1)
                }
                val out = if (append) {
                    FileOutputStream(part, true)
                } else {
                    if (part.exists()) part.delete()
                    FileOutputStream(part)
                }
                var downloaded = if (append) existing else 0L
                out.use { fos ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var lastEmit = 0L
                        var windowStart = clock()
                        var windowBytes = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                            downloaded += read
                            windowBytes += read
                            val now = clock()
                            if (now - lastEmit >= EMIT_INTERVAL_MS) {
                                val elapsed = (now - windowStart).coerceAtLeast(1)
                                val speed = windowBytes * 1000 / elapsed
                                emitProgress(taskId, downloaded, if (total > 0) total else -1, speed)
                                lastEmit = now
                                windowBytes = 0
                                windowStart = now
                            }
                        }
                    }
                }
                if (total > 0 && downloaded < total) {
                    // 保留 .part 文件，下次可续传
                    throw IOException("连接中断（$downloaded/$total）")
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                emitProgress(taskId, downloaded, downloaded, 0)
            }
        }
    }

    /** 分片多线程下载：每片独立连接 + 独立重试，全部完成后按序合并。 */
    private suspend fun downloadSegmented(taskId: String, url: String, target: File, total: Long) {
        val segSize = (total + SEGMENT_COUNT - 1) / SEGMENT_COUNT
        val downloaded = AtomicLong(0)
        val windowBytes = AtomicLong(0)
        val windowStart = AtomicLong(clock())
        val lastEmit = AtomicLong(0)

        val onBytes: (Int) -> Unit = { n ->
            val done = downloaded.addAndGet(n.toLong())
            windowBytes.addAndGet(n.toLong())
            val now = clock()
            val last = lastEmit.get()
            if (now - last >= EMIT_INTERVAL_MS && lastEmit.compareAndSet(last, now)) {
                val ws = windowStart.get()
                val elapsed = (now - ws).coerceAtLeast(1)
                val speed = windowBytes.get() * 1000 / elapsed
                emitProgress(taskId, done, total, speed)
                windowBytes.set(0)
                windowStart.set(now)
            }
        }

        coroutineScope {
            (0 until SEGMENT_COUNT).map { index ->
                async(Dispatchers.IO) {
                    val start = index.toLong() * segSize
                    if (start >= total) return@async
                    val end = minOf(start + segSize - 1, total - 1)
                    val segFile = File(target.parentFile, target.name + ".part$index")
                    var attempt = 0
                    while (attempt < 2) {
                        try {
                            downloadSegment(url, segFile, start, end, onBytes)
                            return@async
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            attempt++
                            segFile.delete()
                            if (attempt >= 2) throw e
                        }
                    }
                    throw IOException("分片 $index 下载失败")
                }
            }.awaitAll()
        }
        AppLogger.info("Download", "分片下载完成，开始合并", "target=${target.name}, size=$total")
        withContext(Dispatchers.IO) { mergeSegments(target) }
    }

    private suspend fun downloadSegment(url: String, segFile: File, start: Long, end: Long, onBytes: (Int) -> Unit) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "GitHubUpdateManager-Android")
            .header("Accept", "application/octet-stream")
            .header("Range", "bytes=$start-$end")
            .build()
        withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (response.code != 206 && response.code != 200) {
                    throw IOException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("响应为空")
                FileOutputStream(segFile).use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            onBytes(read)
                        }
                    }
                }
                if (response.code == 206 && segFile.length() != end - start + 1) {
                    throw IOException("分片不完整（${segFile.length()}/${end - start + 1}）")
                }
            }
        }
    }

    private fun mergeSegments(target: File) {
        if (target.exists()) target.delete()
        FileOutputStream(target).use { out ->
            for (i in 0 until SEGMENT_COUNT) {
                val seg = File(target.parentFile, target.name + ".part$i")
                if (!seg.exists()) continue
                seg.inputStream().use { it.copyTo(out) }
            }
        }
        deleteSegmentParts(target)
    }

    private fun deleteSegmentParts(target: File) {
        for (i in 0 until SEGMENT_COUNT) {
            File(target.parentFile, target.name + ".part$i").delete()
        }
    }

    private suspend fun verifyShaIfNeeded(request: DownloadRequest, file: File, taskId: String) {
        val expected = request.expectedSha256?.substringAfter("sha256:", "")?.trim()?.lowercase()
        if (expected.isNullOrBlank()) return
        update(taskId) { it.copy(status = DownloadStatus.VERIFYING, speedBytesPerSec = 0) }
        val actual = sha256Of(file)
        if (!actual.equals(expected, ignoreCase = true)) {
            file.delete()
            throw ChecksumMismatchException("SHA-256 校验失败：期望 ${expected.take(12)}…，实际 ${actual.take(12)}…")
        }
    }

    /** 列出应用下载目录中的文件（含未完成的 .part），供设置页缓存管理展示与清理。 */
    fun listCachedFiles(): List<CachedDownloadFile> {
        val dir = downloadDir()
        return dir.listFiles()
            ?.filter { it.isFile }
            ?.map {
                CachedDownloadFile(
                    name = it.name,
                    path = it.absolutePath,
                    sizeBytes = it.length(),
                    lastModified = it.lastModified(),
                    isPartial = it.name.endsWith(".part") || it.name.matches(Regex(".*\\.part\\d+$")),
                )
            }
            ?.sortedByDescending { it.lastModified }
            ?: emptyList()
    }

    /** 删除单个已缓存文件；若文件属于进行中的任务则拒绝。 */
    fun deleteCachedFile(path: String): Boolean {
        if (isActivePath(path)) return false
        val dir = downloadDir()
        val file = File(path)
        if (file.parentFile?.absolutePath != dir.absolutePath) return false
        val deleted = runCatching { file.delete() }.getOrDefault(false)
        if (deleted) {
            dropTasksForMissingFiles()
            AppLogger.info("Download", "已删除缓存文件", file.name)
        }
        return deleted
    }

    /** 清理下载目录中所有非活跃文件，返回删除数量。 */
    fun clearCachedFiles(): Int {
        val dir = downloadDir()
        val candidates = dir.listFiles()?.filter { it.isFile && !isActivePath(it.absolutePath) } ?: return 0
        var count = 0
        candidates.forEach { file ->
            if (runCatching { file.delete() }.getOrDefault(false)) count++
        }
        dropTasksForMissingFiles()
        AppLogger.info("Download", "清理下载缓存", "删除 $count 个文件")
        return count
    }

    private fun isActivePath(path: String): Boolean {
        val active = _tasks.value.values.filter {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING ||
                it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.VERIFYING
        }
        return active.any { task ->
            val prefix = safeKey(task.taskId)
            File(path).name.startsWith(prefix)
        }
    }

    private fun dropTasksForMissingFiles() {
        _tasks.update { current ->
            current.filterValues { it.filePath?.let { path -> File(path).exists() } ?: true }
        }
        _completed.update { current ->
            current.filterValues { path -> File(path).exists() }
        }
    }

    /**
     * 完成后的文件会额外复制到用户通过系统目录选择器指定的目录（SAF），
     * 这样用户能在文件管理器中直接看到下载产物；安装仍使用应用内部路径，不受影响。
     */
    private fun exportToUserDirectory(assetName: String, internalFile: File): String {
        val tree = exportDirectoryUri
        if (tree.isNullOrBlank()) return internalFile.absolutePath
        return runCatching { copyToTree(Uri.parse(tree), assetName, internalFile) }
            .onFailure { AppLogger.warn("Download", "导出到自定义目录失败，保留应用目录文件", it.message) }
            .getOrElse { "导出到自定义目录失败，已保存在应用目录：${internalFile.absolutePath}" }
    }

    private fun copyToTree(treeUri: Uri, assetName: String, source: File): String {
        val resolver = appContext.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val mime = mimeTypeFor(assetName)
        var docUri = DocumentsContract.createDocument(resolver, parent, mime, assetName)
        if (docUri == null) {
            docUri = DocumentsContract.createDocument(resolver, parent, mime, "${System.currentTimeMillis()}_$assetName")
        }
        if (docUri == null) throw IOException("无法在自定义目录创建文件（可能无写入权限或目录已被移除）")
        resolver.openOutputStream(docUri)?.use { output ->
            source.inputStream().use { input -> input.copyTo(output) }
        } ?: throw IOException("无法打开自定义目录输出流")
        return "自定义目录/$assetName"
    }

    private fun mimeTypeFor(name: String): String = when {
        name.endsWith(".apk", ignoreCase = true) -> "application/vnd.android.package-archive"
        name.endsWith(".zip", ignoreCase = true) -> "application/zip"
        name.endsWith(".txt", ignoreCase = true) -> "text/plain"
        else -> "application/octet-stream"
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun emitProgress(taskId: String, downloaded: Long, total: Long, speed: Long) {
        update(taskId) { it.copy(downloadedBytes = downloaded, totalBytes = total, speedBytesPerSec = speed, status = DownloadStatus.RUNNING) }
    }

    private fun update(taskId: String, transform: (DownloadProgress) -> DownloadProgress) {
        _tasks.update { current ->
            val old = current[taskId] ?: return@update current
            current + (taskId to transform(old))
        }
    }

    private class RangeNotSupportedException(message: String) : IOException(message)
    private class ChecksumMismatchException(message: String) : IOException(message)

    companion object {
        private const val EMIT_INTERVAL_MS = 200L
        private const val MAX_RACE_CANDIDATES = 5
        private const val PROBE_TIMEOUT_SECONDS = 5L

        /** 超过该体积才启用分片多线程下载。 */
        private const val SEGMENT_THRESHOLD = 8L * 1024 * 1024

        /** 分片数量（每片一个独立连接，下载后按序合并）。 */
        private const val SEGMENT_COUNT = 4
    }
}

/** 下载目录中的缓存文件信息。 */
data class CachedDownloadFile(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val isPartial: Boolean,
)
