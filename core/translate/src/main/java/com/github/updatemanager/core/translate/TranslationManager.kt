package com.github.updatemanager.core.translate

import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.model.TranslationResult
import com.github.updatemanager.core.model.TranslatorConfig
import com.github.updatemanager.core.storage.TranslationCacheRepository
import kotlinx.coroutines.CancellationException

/**
 * 多引擎翻译调度：
 * - 按设置的首选引擎 + 降级顺序依次尝试（Azure → 自定义端点 → 离线 → ML Kit）；
 * - 命中缓存（releaseId + 语言 + 引擎）时不重复消耗额度；
 * - 代码块（``` 包裹）原样保留不翻译；长文本按段落分块。
 */
class TranslationManager(
    private val cache: TranslationCacheRepository,
    private val secrets: SecretReader,
    providers: List<TranslatorProvider> = defaultProviders(),
) {
    private val providers: Map<TranslateEngine, TranslatorProvider> = providers.associateBy { it.engine }

    fun engineDisplayName(engine: TranslateEngine): String =
        when (engine) {
            TranslateEngine.AUTO -> "自动（按降级顺序）"
            TranslateEngine.LIBRE -> "自定义端点（LibreTranslate 协议）"
            else -> providers[engine]?.displayName ?: engine.name
        }

    fun availableEngines(): List<TranslateEngine> = providers.keys.toList()

    /**
     * 翻译一段 Release 更新日志（Markdown）。
     * 返回的译文按 (releaseId, targetLanguage, 实际使用的引擎) 缓存。
     */
    suspend fun translateMarkdown(
        releaseId: Long,
        markdown: String,
        config: TranslatorConfig,
        preferred: TranslateEngine = config.preferred,
    ): Result<TranslationResult> {
        if (markdown.isBlank()) {
            return Result.success(TranslationResult("", preferred, cached = true))
        }
        val chain = buildChain(preferred)

        // 1) 先查缓存
        for (engine in chain) {
            val cached = runCatching { cache.get(releaseId, config.targetLanguage, engine.name) }.getOrNull()
            if (!cached.isNullOrBlank()) {
                return Result.success(TranslationResult(cached, engine, cached = true))
            }
        }

        // 2) 依次尝试可用引擎
        val errors = mutableListOf<String>()
        for (engine in chain) {
            val provider = providers[engine] ?: continue
            val available = runCatching { provider.isAvailable(config, secrets) }.getOrDefault(false)
            if (!available) {
                errors += "${provider.displayName} 未配置"
                continue
            }
            try {
                val translated = translateWithCodeBlocks(provider, markdown, config.targetLanguage, config)
                runCatching { cache.put(releaseId, config.targetLanguage, engine.name, translated) }
                return Result.success(TranslationResult(translated, engine, cached = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += "${provider.displayName}：${e.message ?: "调用失败"}"
            }
        }
        return Result.failure(IllegalStateException("没有可用的翻译引擎。${errors.joinToString("；")}"))
    }

    private fun buildChain(preferred: TranslateEngine): List<TranslateEngine> {
        val base = listOf(
            TranslateEngine.AZURE,
            TranslateEngine.GOOGLE,
            TranslateEngine.LIBRE,
            TranslateEngine.OFFLINE_OPUS,
            TranslateEngine.ML_KIT,
        )
        return if (preferred == TranslateEngine.AUTO) base else listOf(preferred) + base.filter { it != preferred }
    }

    private suspend fun translateWithCodeBlocks(
        provider: TranslatorProvider,
        markdown: String,
        targetLanguage: String,
        config: TranslatorConfig,
    ): String {
        val parts = markdown.split("```")
        return parts.mapIndexed { index, part ->
            if (index % 2 == 1) {
                "```$part```"
            } else {
                translateLongText(provider, part, targetLanguage, config)
            }
        }.joinToString("")
    }

    private suspend fun translateLongText(
        provider: TranslatorProvider,
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
    ): String {
        if (text.isBlank()) return text
        val chunks = chunkText(text)
        val translated = chunks.map { chunk ->
            provider.translate(chunk, targetLanguage, config, secrets)
        }
        return translated.joinToString("\n\n")
    }

    private fun chunkText(text: String): List<String> {
        val normalized = text.replace("\r\n", "\n")
        if (normalized.length <= MAX_CHUNK_CHARS) return listOf(normalized)
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                chunks += current.toString()
                current.clear()
            }
        }
        normalized.split("\n\n").forEach { paragraph ->
            if (paragraph.length > MAX_CHUNK_CHARS) {
                flush()
                paragraph.chunked(MAX_CHUNK_CHARS).forEach { chunks += it }
            } else {
                if (current.isNotEmpty() && current.length + paragraph.length + 2 > MAX_CHUNK_CHARS) flush()
                if (current.isNotEmpty()) current.append("\n\n")
                current.append(paragraph)
            }
        }
        flush()
        return chunks.ifEmpty { listOf(normalized) }
    }

    companion object {
        private const val MAX_CHUNK_CHARS = 3000

        fun defaultProviders(): List<TranslatorProvider> = listOf(
            AzureTranslatorProvider(),
            GoogleTranslateProvider(),
            LibreTranslateProvider(),
            OfflineOpusProvider(),
            MlKitProvider(),
        )
    }
}
