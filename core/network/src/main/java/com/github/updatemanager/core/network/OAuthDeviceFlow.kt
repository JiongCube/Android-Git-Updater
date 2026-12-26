package com.github.updatemanager.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DeviceCodeResponse(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String?,
    val expiresIn: Int,
    val interval: Int,
)

sealed interface OAuthPollResult {
    data class Success(val accessToken: String, val scope: String, val tokenType: String) : OAuthPollResult
    data object Pending : OAuthPollResult
    data class SlowDown(val intervalSeconds: Int) : OAuthPollResult
    data object Expired : OAuthPollResult
    data object Denied : OAuthPollResult
    data class Error(val message: String) : OAuthPollResult
}

/**
 * GitHub OAuth App 的 Device Flow（设备码流程）客户端。
 * 不需要 Client Secret，适用于无浏览器回调的 Android 应用：
 * 1. [requestDeviceCode] 获取 user_code 与 device_code；
 * 2. 用户在浏览器打开 verification_uri 并输入 user_code；
 * 3. 按 interval 轮询 [pollAccessToken]，直到授权成功或过期。
 * 文档：https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow
 */
class GitHubOAuthClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun requestDeviceCode(clientId: String, scope: String = "read:user"): DeviceCodeResponse =
        withContext(Dispatchers.IO) {
            val body = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("scope", scope)
                .build()
            val request = Request.Builder()
                .url(DEVICE_CODE_URL)
                .header("Accept", "application/json")
                .header("User-Agent", "GitHubUpdateManager-Android")
                .post(body)
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val detail = parseMessage(raw) ?: "HTTP ${response.code}"
                    throw IOException("获取设备码失败：$detail")
                }
                val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse {
                    throw IOException("设备码响应格式异常：${it.message}")
                }
                val error = obj["error"]?.jsonPrimitive?.contentOrNull
                if (!error.isNullOrBlank()) {
                    val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull
                    throw IOException(desc ?: oauthErrorText(error))
                }
                val deviceCode = obj["device_code"]?.jsonPrimitive?.contentOrNull
                val userCode = obj["user_code"]?.jsonPrimitive?.contentOrNull
                if (deviceCode.isNullOrBlank() || userCode.isNullOrBlank()) {
                    throw IOException("设备码响应缺少必要字段，请确认 OAuth App 已启用 Device Flow")
                }
                DeviceCodeResponse(
                    deviceCode = deviceCode,
                    userCode = userCode,
                    verificationUri = obj["verification_uri"]?.jsonPrimitive?.contentOrNull
                        ?: "https://github.com/login/device",
                    verificationUriComplete = obj["verification_uri_complete"]?.jsonPrimitive?.contentOrNull,
                    expiresIn = obj["expires_in"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 900,
                    interval = obj["interval"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 5,
                )
            }
        }

    suspend fun pollAccessToken(clientId: String, deviceCode: String): OAuthPollResult =
        withContext(Dispatchers.IO) {
            val body = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("device_code", deviceCode)
                .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                .build()
            val request = Request.Builder()
                .url(ACCESS_TOKEN_URL)
                .header("Accept", "application/json")
                .header("User-Agent", "GitHubUpdateManager-Android")
                .post(body)
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    if (obj == null) {
                        return@use OAuthPollResult.Error("响应解析失败（HTTP ${response.code}）")
                    }
                    val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull
                    if (!accessToken.isNullOrBlank()) {
                        return@use OAuthPollResult.Success(
                            accessToken = accessToken,
                            scope = obj["scope"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            tokenType = obj["token_type"]?.jsonPrimitive?.contentOrNull ?: "bearer",
                        )
                    }
                    when (val error = obj["error"]?.jsonPrimitive?.contentOrNull) {
                        "authorization_pending" -> OAuthPollResult.Pending
                        "slow_down" -> OAuthPollResult.SlowDown(
                            obj["interval"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 10,
                        )
                        "expired_token" -> OAuthPollResult.Expired
                        "access_denied" -> OAuthPollResult.Denied
                        else -> {
                            val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull
                            OAuthPollResult.Error(desc ?: oauthErrorText(error ?: "HTTP ${response.code}"))
                        }
                    }
                }
            } catch (e: IOException) {
                OAuthPollResult.Error("网络错误：${e.message ?: e.javaClass.simpleName}")
            }
        }

    private fun parseMessage(raw: String): String? = runCatching {
        val obj = json.parseToJsonElement(raw).jsonObject
        obj["error_description"]?.jsonPrimitive?.contentOrNull
            ?: obj["message"]?.jsonPrimitive?.contentOrNull
            ?: obj["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun oauthErrorText(code: String?): String = when (code) {
        "device_flow_disabled" -> "该 OAuth App 未启用 Device Flow，请在 GitHub 应用设置中勾选 Enable Device Flow"
        "incorrect_client_credentials" -> "Client ID 不正确，请检查是否复制完整"
        "unauthorized_client" -> "该应用无权使用设备码登录"
        "unsupported_grant_type" -> "不支持的授权类型"
        "access_denied" -> "用户拒绝了授权"
        "expired_token" -> "设备码已过期，请重新发起登录"
        "slow_down" -> "请求过于频繁"
        else -> code ?: "未知错误"
    }

    companion object {
        const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        const val ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
    }
}
