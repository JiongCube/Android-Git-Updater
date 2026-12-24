package com.github.updatemanager.core.translate

import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.model.TranslationResult
import com.github.updatemanager.core.model.TranslatorConfig
import com.github.updatemanager.core.storage.TranslationCacheRepository
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest

/**
 * 多引擎翻译调度：
 * - 译文以「原文内容 SHA-256 + 目标语言 + 引擎」为键持久化缓存，相同内容再次出现直接复用，
 *   无需联网、也不消耗翻译接口额度；
 * - 按设置的首选引擎 + 降级顺序依次尝试（Azure → Google → 自定义端点 → 离线 → ML Kit）；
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

    /** 规范化原文并计算 SHA-256，作为译文缓存键（忽略首尾空白与换行差异）。 */
    fun contentHash(markdown: String): String {
        val normalized = markdown.replace("\r\n", "\n").trim()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 仅查询本地缓存、不联网：用于进入版本页时自动恢复之前翻译过的内容。
     * 若首选指定了具体引擎则优先该引擎的缓存，否则取任意已缓存引擎。
     */
    suspend fun findCachedTranslation(
        sourceText: String,
        config: TranslatorConfig,
        preferred: TranslateEngine = config.preferred,
    ): TranslationResult? {
        if (sourceText.isBlank()) return null
        val hash = contentHash(sourceText)
        if (preferred != TranslateEngine.AUTO) {
            val exact = runCatching { cache.get(hash, config.targetLanguage, preferred.name) }.getOrNull()
            if (!exact.isNullOrBlank()) return TranslationResult(exact, preferred, cached = true)
        }
        val any = runCatching { cache.getAny(hash, config.targetLanguage) }.getOrNull() ?: return null
        val engine = runCatching { TranslateEngine.valueOf(any.engine) }.getOrDefault(TranslateEngine.AUTO)
        return TranslationResult(any.text, engine, cached = true)
    }

    /**
     * 翻译一段 Markdown。先查缓存（forceRefresh=false 时命中直接返回 cached=true），
     * 未命中再按引擎链请求并写回缓存。
     */
    suspend fun translateMarkdown(
        sourceText: String,
        config: TranslatorConfig,
        preferred: TranslateEngine = config.preferred,
        forceRefresh: Boolean = false,
    ): Result<TranslationResult> {
        if (sourceText.isBlank()) {
            return Result.success(TranslationResult("", preferred, cached = true))
        }
        val hash = contentHash(sourceText)
        val chain = buildChain(preferred)

        if (!forceRefresh) {
            for (engine in chain) {
                val cached = runCatching { cache.get(hash, config.targetLanguage, engine.name) }.getOrNull()
                if (!cached.isNullOrBlank()) {
                    AppLogger.info("Translate", "命中译文缓存，无需联网（${engine.name}）", "hash=${hash.take(12)}")
                    return Result.success(TranslationResult(cached, engine, cached = true))
                }
            }
        }

        val errors = mutableListOf<String>()
        for (engine in chain) {
            val provider = providers[engine] ?: continue
            val available = runCatching { provider.isAvailable(config, secrets) }.getOrDefault(false)
            if (!available) {
                errors += "${provider.displayName} 未配置"
                continue
            }
            try {
                val translated = translateWithCodeBlocks(provider, sourceText, config.targetLanguage, config)
                runCatching {
                    cache.put(
                        contentHash = hash,
                        language = config.targetLanguage,
                        engine = engine.name,
                        text = translated,
                        preview = sourceText.trim(),
                        sourceLength = sourceText.length,
                    )
                }
                AppLogger.info(
                    "Translate",
                    "翻译完成并写入缓存（${provider.displayName}）",
                    "hash=${hash.take(12)}, 译文 ${translated.length} 字符",
                )
                return Result.success(TranslationResult(translated, engine, cached = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += "${provider.displayName}：${e.message ?: "调用失败"}"
                AppLogger.warn("Translate", "翻译失败（${provider.displayName}）", e.message)
            }
        }
        AppLogger.error("Translate", "没有可用的翻译引擎", errors.joinToString("；"))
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
