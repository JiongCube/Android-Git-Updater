package com.github.updatemanager.core.network

import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.MirrorProbeResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 镜像测速器：对官方地址与每个启用镜像并行发起轻量探测（HEAD，405/501 时降级 Range GET），
 * 记录握手 + 首包耗时与成功状态，供设置页展示并自动选出最快镜像。
 * 测速关闭自动重定向：用户手工配置的镜像多为「一键代理整条 GitHub URL」，跟随 302 会测到
 * 最终对象存储而不是镜像入口本身。
 */
class MirrorSpeedTester(private val client: OkHttpClient) {

    suspend fun probe(kind: MirrorKind, endpoints: List<MirrorEndpoint>): List<MirrorProbeResult> = coroutineScope {
        endpoints.map { endpoint ->
            async(Dispatchers.IO) { probeOne(kind, endpoint) }
        }.awaitAll()
    }

    private suspend fun probeOne(kind: MirrorKind, endpoint: MirrorEndpoint): MirrorProbeResult {
        val started = System.nanoTime()
        return try {
            val code = withContext(Dispatchers.IO) {
                var result = executeProbe(endpoint.url, head = true)
                if (result == 405 || result == 501 || result == 400) {
                    result = executeProbe(endpoint.url, head = false)
                }
                result
            }
            val latency = (System.nanoTime() - started) / 1_000_000
            val ok = code in 200..399
            MirrorProbeResult(
                kind = kind,
                mirrorId = endpoint.mirrorId,
                mirrorName = endpoint.mirrorName,
                url = endpoint.url,
                latencyMs = if (ok) latency else null,
                success = ok,
                error = if (ok) null else "HTTP $code",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MirrorProbeResult(
                kind = kind,
                mirrorId = endpoint.mirrorId,
                mirrorName = endpoint.mirrorName,
                url = endpoint.url,
                latencyMs = null,
                success = false,
                error = e.message ?: e.javaClass.simpleName,
            )
        }
    }

    private fun executeProbe(url: String, head: Boolean): Int {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "GitHubUpdateManager-Android")
            .header("Cache-Control", "no-cache")
        if (head) builder.head() else builder.get().header("Range", "bytes=0-0")
        client.newCall(builder.build()).execute().use { response ->
            response.body?.close()
            return response.code
        }
    }

    companion object {
        const val PROBE_API = "https://api.github.com/rate_limit"
        const val PROBE_WEB = "https://github.com/github/gitignore"
        const val PROBE_ASSET = "https://github.com/github/gitignore/archive/refs/heads/main.zip"

        fun probeUrl(kind: MirrorKind): String = when (kind) {
            MirrorKind.API -> PROBE_API
            MirrorKind.WEB -> PROBE_WEB
            MirrorKind.ASSET -> PROBE_ASSET
        }

        fun create(): MirrorSpeedTester {
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            return MirrorSpeedTester(client)
        }
    }
}
