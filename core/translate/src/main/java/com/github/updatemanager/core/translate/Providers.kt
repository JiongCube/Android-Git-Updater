package com.github.updatemanager.core.translate

import com.github.updatemanager.core.model.TranslateEngine
import com.github.updatemanager.core.model.TranslatorConfig
import com.github.updatemanager.core.storage.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

private val translateJson = Json { ignoreUnknownKeys = true; isLenient = true }
private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

/** Azure AI Translator（官方 REST API，用户自填 Key 与 Region）。 */
class AzureTranslatorProvider(
    private val client: OkHttpClient = defaultClient(),
) : TranslatorProvider {

    override val engine: TranslateEngine = TranslateEngine.AZURE
    override val displayName: String = "Azure AI Translator"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean =
        config.azureEndpoint.isNotBlank() && !secrets.read(SecureStore.KEY_AZURE_KEY).isNullOrBlank()

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String = withContext(Dispatchers.IO) {
        val key = secrets.read(SecureStore.KEY_AZURE_KEY)?.trim().orEmpty()
        if (key.isBlank()) throw IOException("未填写 Azure Translator Key")
        val endpoint = config.azureEndpoint.ifBlank { "https://api.cognitive.microsofttranslator.com" }.trimEnd('/')
        val url = "$endpoint/translate?api-version=3.0&to=${URLEncoder.encode(targetLanguage, "UTF-8")}"
        val payload = buildJsonArray {
            add(buildJsonObject { put("Text", text) })
        }.toString()
        val requestBuilder = Request.Builder()
            .url(url)
            .header("Ocp-Apim-Subscription-Key", key)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
        if (config.azureRegion.isNotBlank()) {
            requestBuilder.header("Ocp-Apim-Subscription-Region", config.azureRegion.trim())
        }
        client.newCall(requestBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    translateJson.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw IOException("Azure 翻译失败（${response.code}）：${message ?: body.take(120)}")
            }
            parseAzureResponse(body)
        }
    }

    private fun parseAzureResponse(body: String): String {
        val root = translateJson.parseToJsonElement(body) as? JsonArray
            ?: throw IOException("Azure 响应格式异常")
        val first = root.firstOrNull() as? JsonObject ?: throw IOException("Azure 响应为空")
        val translations = first["translations"]?.jsonArray ?: throw IOException("Azure 响应缺少 translations")
        val text = translations.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
        return text ?: throw IOException("Azure 未返回译文")
    }
}

/**
 * 兼容 LibreTranslate 协议的自建/第三方端点（POST {endpoint}/translate）。
 * 对应设置项「自定义端点」，第三方免费实例不作为默认，由用户自行填写。
 */
class LibreTranslateProvider(
    private val client: OkHttpClient = defaultClient(),
) : TranslatorProvider {

    override val engine: TranslateEngine = TranslateEngine.LIBRE
    override val displayName: String = "自定义 LibreTranslate 端点"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean =
        config.customEndpoint.isNotBlank()

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String = withContext(Dispatchers.IO) {
        val endpoint = config.customEndpoint.trim().trimEnd('/')
        if (endpoint.isBlank()) throw IOException("未配置自定义翻译端点")
        val key = secrets.read(SecureStore.KEY_CUSTOM_API_KEY)?.trim().orEmpty()
        val payload = buildJsonObject {
            put("q", text)
            put("source", "auto")
            put("target", targetLanguage.substringBefore('-'))
            put("format", "text")
            if (key.isNotBlank()) put("api_key", key)
        }.toString()
        val request = Request.Builder()
            .url(if (endpoint.endsWith("/translate")) endpoint else "$endpoint/translate")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("自定义翻译端点失败（${response.code}）：${body.take(120)}")
            }
            val obj = translateJson.parseToJsonElement(body).jsonObject
            val translated = obj["translatedText"]?.jsonPrimitive?.contentOrNull
                ?: obj["translation"]?.jsonPrimitive?.contentOrNull
            translated ?: throw IOException("自定义端点响应缺少 translatedText")
        }
    }
}

/**
 * Google Cloud Translation（官方 v2 REST API，用户自填 API Key）。
 * 仅调用官方 translation.googleapis.com，不使用 translate.googleapis.com 等非官方端点。
 */
class GoogleTranslateProvider(
    private val client: OkHttpClient = defaultClient(),
) : TranslatorProvider {

    override val engine: TranslateEngine = TranslateEngine.GOOGLE
    override val displayName: String = "Google Cloud Translation"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean =
        !secrets.read(SecureStore.KEY_GOOGLE_KEY).isNullOrBlank()

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String = withContext(Dispatchers.IO) {
        val key = secrets.read(SecureStore.KEY_GOOGLE_KEY)?.trim().orEmpty()
        if (key.isBlank()) throw IOException("未填写 Google Cloud Translation API Key")
        val url = "https://translation.googleapis.com/language/translate/v2?key=${URLEncoder.encode(key, "UTF-8")}"
        val payload = buildJsonObject {
            put("q", text)
            put("target", targetLanguage.substringBefore('-'))
            put("format", "text")
        }.toString()
        val request = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    translateJson.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw IOException("Google 翻译失败（${response.code}）：${message ?: body.take(120)}")
            }
            val root = translateJson.parseToJsonElement(body).jsonObject
            val translated = root["data"]?.jsonObject
                ?.get("translations")?.jsonArray
                ?.firstOrNull()?.jsonObject
                ?.get("translatedText")?.jsonPrimitive?.contentOrNull
            translated ?: throw IOException("Google 响应缺少译文")
        }
    }
}

/**
 * 离线 Opus-MT 神经翻译（ONNX Runtime）：真正端侧推理，不联网。
 * [translator] 为 null（默认占位）时不可用；模型下载就绪后由 AppGraph 注入可用实例。
 */
class OfflineOpusProvider(
    private val translator: OpusMtTranslator? = null,
) : TranslatorProvider {
    override val engine: TranslateEngine = TranslateEngine.OFFLINE_OPUS
    override val displayName: String = "离线神经翻译（Opus-MT）"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean =
        translator?.isModelReady == true

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String {
        val t = translator ?: throw IOException("离线神经翻译未集成")
        if (!t.isModelReady) throw IOException("离线翻译模型尚未下载")
        return withContext(Dispatchers.IO) { t.translate(text) }
    }
}

/** ML Kit 端侧翻译占位：P2 阶段集成。 */
class MlKitProvider : TranslatorProvider {
    override val engine: TranslateEngine = TranslateEngine.ML_KIT
    override val displayName: String = "ML Kit 端侧翻译（待集成）"

    override suspend fun isAvailable(config: TranslatorConfig, secrets: SecretReader): Boolean = false

    override suspend fun translate(
        text: String,
        targetLanguage: String,
        config: TranslatorConfig,
        secrets: SecretReader,
    ): String = throw IOException("ML Kit 翻译尚未集成（规划在 P2 阶段）")
}
