package com.github.updatemanager.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TranslateEngine { AUTO, AZURE, GOOGLE, LIBRE, OFFLINE_OPUS, ML_KIT }

@Serializable
data class TranslatorConfig(
    val preferred: TranslateEngine = TranslateEngine.AUTO,
    val targetLanguage: String = "zh-Hans",
    val azureEndpoint: String = "https://api.cognitive.microsofttranslator.com",
    val azureRegion: String = "",
    val customEndpoint: String = "",
    /** 是否启用独立安装的离线翻译插件（未安装时自动忽略）。 */
    val offlinePluginEnabled: Boolean = true,
)

data class TranslationResult(
    val text: String,
    val engine: TranslateEngine,
    val cached: Boolean = false,
    val detectedLanguage: String? = null,
)

@Serializable
sealed interface AuthMode {
    @Serializable
    data object Anonymous : AuthMode

    @Serializable
    data class Pat(val token: String) : AuthMode

    /** GitHub OAuth App 的 Device Flow（无 Client Secret，使用设备码在浏览器中授权）。 */
    @Serializable
    data class OAuthDeviceFlow(val clientId: String) : AuthMode
}
