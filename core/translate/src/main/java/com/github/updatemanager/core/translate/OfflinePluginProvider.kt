package com.github.updatemanager.core.translate

import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.model.TranslatorConfig

/**
 * 离线翻译插件 Provider：对应独立安装的离线插件 APK。
 * 插件未安装、被停用或设置里关闭「启用离线翻译插件」时，isAvailable 返回 false，降级链会自动跳过。
 */
class OfflinePluginProvider(
    private val client: OfflinePluginClient,
) : TranslatorProvider {

    override val engine: TranslateEngine = TranslateEngine.OFFLINE_OPUS
    override val displayName: String = "离线翻译插件（独立 APK）"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean =
        config.offlinePluginEnabled && client.findPlugin() != null

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String = client.translate(text, targetLanguage)
}
