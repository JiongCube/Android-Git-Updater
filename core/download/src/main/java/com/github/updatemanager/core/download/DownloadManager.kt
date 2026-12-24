package com.github.updatemanager.core.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.github.updatemanager.core.model.DownloadProgress
import com.github.updatemanager.core.model.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class DownloadRequest(
    val taskId: String,
    val packageName: String,
    val repoFullName: String,
    val assetName: String,
    /** 按优先级排列的候选下载地址（官方 + 已启用镜像）。 */
    val urls: List<String>,
    /** release 提供的 checksums，若存在则下载后校验。 */
    val expectedSha256: String? = null,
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
        if (request.urls.isEmpty()) return false
        requests[request.taskId] = request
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
        jobs[taskId]?.cancel()
        jobs.remove(taskId)
        _tasks.update { current ->
            val old = current[taskId] ?: return@update current
            current + (taskId to old.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0))
        }
    }

    fun resume(taskId: String): Boolean {
        val request = requests[taskId] ?: return false
        if (jobs[taskId]?.isActive == true) return false
        if (_tasks.value[taskId]?.status == DownloadStatus.COMPLETED) return false
        _tasks.update { current ->
            val old = current[taskId] ?: return@update current
            current + (taskId to old.copy(status = DownloadStatus.QUEUED, error = null))
        }
        val job = scope.launch { runDownload(request, resumeFromScratch = false) }
        jobs[taskId] = job
        return true
    }

    fun cancel(taskId: String) {
        jobs.remove(taskId)?.cancel()
        val request = requests.remove(taskId)
        if (request != null && _tasks.value[taskId]?.status != DownloadStatus.COMPLETED) {
            partFile(request).delete()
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
        val taskId = request.taskId
        if (resumeFromScratch) partFile(request).delete()
        var lastError: String? = null
        for (url in request.urls) {
            currentCoroutineContext().ensureActive()
            try {
                update(taskId) { it.copy(status = DownloadStatus.RUNNING, error = null) }
                downloadFromUrl(taskId, url, partFile(request), targetFile(request))
                verifyShaIfNeeded(request, targetFile(request), taskId)
                val file = targetFile(request)
                val exportedPath = exportToUserDirectory(request.assetName, file)
                _completed.update { it + (taskId to file.absolutePath) }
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
                // 如果服务端不支持 Range 或校验失败，清掉半成品，下一个镜像从头开始
                if (e is RangeNotSupportedException || e is ChecksumMismatchException) {
                    partFile(request).delete()
                    update(taskId) { it.copy(downloadedBytes = 0, totalBytes = -1) }
                }
            }
        }
        jobs.remove(taskId)
        update(taskId) {
            it.copy(
                status = DownloadStatus.FAILED,
                speedBytesPerSec = 0,
                error = lastError ?: "所有下载地址均失败",
            )
        }
    }

    private suspend fun downloadFromUrl(taskId: String, url: String, part: File, target: File) {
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
                        val buffer = ByteArray(64 * 1024)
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

    /**
     * 完成后的文件会额外复制到用户通过系统目录选择器指定的目录（SAF），
     * 这样用户能在文件管理器中直接看到下载产物；安装仍使用应用内部路径，不受影响。
     */
    private fun exportToUserDirectory(assetName: String, internalFile: File): String {
        val tree = exportDirectoryUri
        if (tree.isNullOrBlank()) return internalFile.absolutePath
        return runCatching { copyToTree(Uri.parse(tree), assetName, internalFile) }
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
    }
}
