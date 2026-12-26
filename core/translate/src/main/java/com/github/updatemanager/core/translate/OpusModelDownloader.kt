package com.github.updatemanager.core.translate

import android.content.Context
import com.github.updatemanager.core.model.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 单个 Opus-MT 模型文件的下载清单：HuggingFace 源文件名 → 本地文件名 + 期望字节数（用于校验）。 */
data class OpusModelFile(
    val sourceName: String,
    val targetName: String,
    val expectedBytes: Long,
)

enum class OpusModelStatus { IDLE, DOWNLOADING, READY, FAILED }

data class OpusModelState(
    val status: OpusModelStatus = OpusModelStatus.IDLE,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val error: String? = null,
)

/**
 * 下载 Opus-MT en→zh 神经翻译模型（encoder.onnx / decoder.onnx / tokenizer.json）
 * 到应用专属目录 `filesDir/opus-mt/`，供 [OpusMtTranslator] 加载。
 *
 * 来源为 HuggingFace `Xenova/opus-mt-en-zh`；国内优先走 `hf-mirror.com`，失败自动回退官方直连。
 * 下载后按字节数精确校验，不完整/被篡改的文件会被丢弃。
 */
class OpusModelDownloader(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(OpusModelState())
    val state: StateFlow<OpusModelState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false

    @Volatile
    private var activeCall: okhttp3.Call? = null

    val modelDir: File = File(appContext.filesDir, "opus-mt")

    val isReady: Boolean
        get() = FILES.all { targetFile(it).exists() && targetFile(it).length() == it.expectedBytes }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            // 大文件下载不设整体 call 超时，避免慢网被中断
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    init {
        refresh()
    }

    private fun targetFile(f: OpusModelFile): File = File(modelDir, f.targetName)

    /** 重新检查本地模型是否就绪，并同步状态（供设置页展示与 AppGraph 判断可用性）。 */
    fun refresh() {
        _state.value = if (isReady) {
            OpusModelState(OpusModelStatus.READY, 1f, TOTAL_BYTES, TOTAL_BYTES)
        } else {
            OpusModelState(OpusModelStatus.IDLE)
        }
    }

    fun startDownload() {
        if (_state.value.status == OpusModelStatus.DOWNLOADING) return
        cancelled = false
        scope.launch { downloadAll() }
    }

    /** 取消正在进行的下载：中断当前连接并丢弃未完成的临时文件，状态回落到 IDLE。 */
    fun cancel() {
        cancelled = true
        activeCall?.cancel()
    }

    /** 删除本地模型文件并复位状态。 */
    fun delete() {
        cancelled = true
        activeCall?.cancel()
        FILES.forEach { targetFile(it).delete() }
        _state.value = OpusModelState(OpusModelStatus.IDLE)
    }

    private suspend fun downloadAll() {
        _state.value = OpusModelState(OpusModelStatus.DOWNLOADING, 0f, 0, TOTAL_BYTES)
        var downloadedBase = 0L
        for (f in FILES) {
            if (cancelled) {
                _state.value = OpusModelState(OpusModelStatus.IDLE)
                AppLogger.info("OpusModel", "模型下载已取消")
                return
            }
            val target = targetFile(f)
            if (target.exists() && target.length() == f.expectedBytes) {
                downloadedBase += f.expectedBytes
                continue
            }
            try {
                withContext(Dispatchers.IO) {
                    var lastPercent = -1
                    downloadFile(f, target) { fileBytes ->
                        val total = downloadedBase + fileBytes
                        val percent = (total.toFloat() / TOTAL_BYTES * 100).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            _state.value = OpusModelState(
                                OpusModelStatus.DOWNLOADING,
                                total.toFloat() / TOTAL_BYTES,
                                total,
                                TOTAL_BYTES,
                            )
                        }
                    }
                }
                downloadedBase += f.expectedBytes
                AppLogger.info("OpusModel", "模型分片下载完成", "${f.targetName}（${f.expectedBytes} bytes）")
            } catch (e: Exception) {
                if (cancelled) {
                    _state.value = OpusModelState(OpusModelStatus.IDLE)
                    AppLogger.info("OpusModel", "模型下载已取消")
                    return
                }
                _state.value = OpusModelState(OpusModelStatus.FAILED, error = "下载 ${f.sourceName} 失败：${e.message ?: "未知错误"}")
                AppLogger.error("OpusModel", "模型下载失败", e.message ?: "未知错误")
                return
            }
        }
        if (cancelled) {
            _state.value = OpusModelState(OpusModelStatus.IDLE)
            AppLogger.info("OpusModel", "模型下载已取消")
            return
        }
        _state.value = OpusModelState(OpusModelStatus.READY, 1f, TOTAL_BYTES, TOTAL_BYTES)
        AppLogger.info("OpusModel", "模型下载完成", "$TOTAL_BYTES bytes → ${modelDir.absolutePath}")
    }

    private fun downloadFile(f: OpusModelFile, target: File, onProgress: (Long) -> Unit) {
        val tmp = File(modelDir, "${f.targetName}.tmp")
        modelDir.mkdirs()
        var lastError: Exception? = null
        for (url in candidateUrls(f.sourceName)) {
            try {
                downloadFrom(url, tmp, onProgress)
                if (tmp.length() == f.expectedBytes) {
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    return
                }
                tmp.delete()
                lastError = IOException("大小不符：期望 ${f.expectedBytes}，实际 ${tmp.length()}")
            } catch (e: Exception) {
                tmp.delete()
                lastError = e
                if (cancelled) break
            }
        }
        throw lastError ?: IOException("所有镜像均不可用")
    }

    private fun downloadFrom(url: String, tmp: File, onProgress: (Long) -> Unit) {
        val request = Request.Builder().url(url).build()
        val call = client.newCall(request)
        activeCall = call
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("空响应体")
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            if (cancelled) throw IOException("已取消下载")
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            total += n
                            onProgress(total)
                        }
                    }
                }
            }
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun candidateUrls(sourceName: String): List<String> = listOf(
        "https://hf-mirror.com/Xenova/opus-mt-en-zh/resolve/main/$sourceName",
        "https://huggingface.co/Xenova/opus-mt-en-zh/resolve/main/$sourceName",
    )

    companion object {
        val FILES: List<OpusModelFile> = listOf(
            OpusModelFile("onnx/encoder_model_quantized.onnx", "encoder.onnx", 52_899_742),
            OpusModelFile("onnx/decoder_model_merged_quantized.onnx", "decoder.onnx", 60_212_804),
            OpusModelFile("tokenizer.json", "tokenizer.json", 6_380_952),
        )
        val TOTAL_BYTES: Long = FILES.sumOf { it.expectedBytes }
    }
}
