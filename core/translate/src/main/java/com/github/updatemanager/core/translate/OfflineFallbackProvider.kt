package com.github.updatemanager.core.translate

import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.model.TranslatorConfig

/**
 * 离线翻译降级组合：优先神经模型（Opus-MT），模型未就绪时回退词表插件（独立 APK）。
 * 两者都不可用则 [isAvailable] 返回 false，由 TranslationManager 的降级链自动跳过。
 */
class OfflineFallbackProvider(
    private val neural: OfflineOpusProvider,
    private val glossary: OfflinePluginProvider,
) : TranslatorProvider {
    override val engine: TranslateEngine = TranslateEngine.OFFLINE_OPUS
    override val displayName: String = "离线翻译（神经 + 插件）"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean =
        neural.isAvailable(config, secrets) || glossary.isAvailable(config, secrets)

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String = if (neural.isAvailable(config, secrets)) {
        neural.translate(text, targetLanguage, config, secrets)
    } else {
        glossary.translate(text, targetLanguage, config, secrets)
    }
}
