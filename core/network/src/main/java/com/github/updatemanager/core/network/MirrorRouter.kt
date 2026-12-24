package com.github.updatemanager.core.network

import com.github.updatemanager.core.model.AppLogger
import com.github.updatemanager.core.model.MirrorHealth
import com.github.updatemanager.core.model.MirrorKind
import com.github.updatemanager.core.model.MirrorSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MirrorEndpoint(
    val url: String,
    val mirrorId: String,
    val mirrorName: String,
)

/**
 * 负责把「官方地址 + 镜像模板」展开成候选端点列表，并记录每个端点的健康度。
 * 三类地址（API / 网页 / 资产）使用同一套逻辑，但配置互相独立。
 */
class MirrorRouter(initialSettings: MirrorSettings = MirrorSettings()) {

    private val _settings = MutableStateFlow(initialSettings)
    val settings: StateFlow<MirrorSettings> = _settings.asStateFlow()

    private val _health = MutableStateFlow<Map<String, MirrorHealth>>(emptyMap())
    val health: StateFlow<Map<String, MirrorHealth>> = _health.asStateFlow()

    fun updateSettings(settings: MirrorSettings) {
        _settings.value = settings
    }

    fun endpoints(kind: MirrorKind, officialUrl: String): List<MirrorEndpoint> {
        val current = _settings.value
        val officialFirst = current.officialFirstByKind[kind] ?: current.preferOfficial
        val result = mutableListOf<MirrorEndpoint>()
        if (officialFirst) {
            result += MirrorEndpoint(officialUrl, OFFICIAL_ID, "官方直连")
        }
        current.mirrors
            .filter { it.enabled && it.kind == kind }
            .sortedBy { it.priority }
            .forEach { mirror ->
                result += MirrorEndpoint(
                    url = MirrorSettings.applyTemplate(mirror.template, officialUrl),
                    mirrorId = mirror.id,
                    mirrorName = mirror.name,
                )
            }
        if (!officialFirst) {
            result += MirrorEndpoint(officialUrl, OFFICIAL_ID, "官方直连")
        }
        return result.distinctBy { it.url }
    }

    /** 返回官方 + 所有启用镜像（不受先后顺序影响），供测速使用。 */
    fun allEndpoints(kind: MirrorKind, officialUrl: String): List<MirrorEndpoint> {
        val current = _settings.value
        val result = mutableListOf<MirrorEndpoint>()
        result += MirrorEndpoint(officialUrl, OFFICIAL_ID, "官方直连")
        current.mirrors
            .filter { it.enabled && it.kind == kind }
            .sortedBy { it.priority }
            .forEach { mirror ->
                result += MirrorEndpoint(
                    url = MirrorSettings.applyTemplate(mirror.template, officialUrl),
                    mirrorId = mirror.id,
                    mirrorName = mirror.name,
                )
            }
        return result.distinctBy { it.url }
    }

    fun recordSuccess(endpoint: MirrorEndpoint, kind: MirrorKind, latencyMs: Long) {
        val key = key(kind, endpoint.mirrorId)
        val now = System.currentTimeMillis()
        val updated = _health.value.toMutableMap()
        val old = updated[key]
        updated[key] = MirrorHealth(
            mirrorId = endpoint.mirrorId,
            kind = kind,
            successes = (old?.successes ?: 0) + 1,
            failures = old?.failures ?: 0,
            lastLatencyMs = latencyMs,
            lastSuccessAt = now,
            lastFailureAt = old?.lastFailureAt,
            lastError = null,
        )
        _health.value = updated
    }

    fun recordFailure(endpoint: MirrorEndpoint, kind: MirrorKind, error: String) {
        AppLogger.warn("Mirror", "端点请求失败：${endpoint.mirrorName}（$kind）", error)
        val key = key(kind, endpoint.mirrorId)
        val now = System.currentTimeMillis()
        val updated = _health.value.toMutableMap()
        val old = updated[key]
        updated[key] = MirrorHealth(
            mirrorId = endpoint.mirrorId,
            kind = kind,
            successes = old?.successes ?: 0,
            failures = (old?.failures ?: 0) + 1,
            lastLatencyMs = old?.lastLatencyMs,
            lastSuccessAt = old?.lastSuccessAt,
            lastFailureAt = now,
            lastError = error,
        )
        _health.value = updated
    }

    fun resetHealth() {
        _health.value = emptyMap()
    }

    private fun key(kind: MirrorKind, mirrorId: String): String = "${kind.name}:$mirrorId"

    companion object {
        const val OFFICIAL_ID = "official"
    }
}
