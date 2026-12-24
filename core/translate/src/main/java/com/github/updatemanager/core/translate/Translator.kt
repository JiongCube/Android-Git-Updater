package com.github.updatemanager.core.translate

import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.model.TranslatorConfig

/** 读取加密存储中的密钥（Azure Key、自定义端点 Key 等）。 */
fun interface SecretReader {
    fun read(key: String): String?
}

interface TranslatorProvider {
    val engine: TranslateEngine

    /** 展示名称 */
    val displayName: String

    suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean

    suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String
}
