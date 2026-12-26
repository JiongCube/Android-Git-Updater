package com.github.updatemanager.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class MirrorKind { API, WEB, ASSET }

@Serializable
data class MirrorConfig(
    val id: String,
    val name: String,
    val kind: MirrorKind,
    /** 代理模板，使用 {url} 占位，例如 https://gh-proxy.com/{url} */
    val template: String,
    val enabled: Boolean = true,
    val priority: Int = 0,
)

@Serializable
data class MirrorSettings(
    val mirrors: List<MirrorConfig> = DEFAULT_MIRRORS,
    /** 官网/直连优先，失败后再逐个尝试镜像（未在 officialFirstByKind 中单独指定的类型使用该默认值）。 */
    val preferOfficial: Boolean = true,
    /** 按类型（API / 网页 / 资产）覆盖是否官方优先；由「测速并自动选择最快」写入。 */
    val officialFirstByKind: Map<MirrorKind, Boolean> = emptyMap(),
) {
    /**
     * 返回按顺序尝试的候选地址：官方地址（如启用优先）加上启用的镜像模板展开结果。
     * 对于 API 类型，官方地址由网络层拼接，镜像对其做整 URL 转发。
     */
    fun candidates(kind: MirrorKind, officialUrl: String): List<String> {
        val result = LinkedHashSet<String>()
        val officialFirst = officialFirstByKind[kind] ?: preferOfficial
        if (officialFirst) result += officialUrl
        mirrors.filter { it.enabled && it.kind == kind }
            .sortedBy { it.priority }
            .forEach { mirror -> result += applyTemplate(mirror.template, officialUrl) }
        if (!officialFirst) result += officialUrl
        return result.toList()
    }

    fun enabledMirrors(kind: MirrorKind): List<MirrorConfig> =
        mirrors.filter { it.enabled && it.kind == kind }.sortedBy { it.priority }

    companion object {
        fun applyTemplate(template: String, url: String): String {
            val normalized = template.trim()
            return if (normalized.contains("{url}")) normalized.replace("{url}", url) else normalized + url
        }

        val DEFAULT_MIRRORS: List<MirrorConfig> = listOf(
            MirrorConfig(
                id = "asset-ghproxy",
                name = "gh-proxy.com",
                kind = MirrorKind.ASSET,
                template = "https://gh-proxy.com/{url}",
                priority = 10,
            ),
            MirrorConfig(
                id = "asset-ghproxy-org",
                name = "gh-proxy.org",
                kind = MirrorKind.ASSET,
                template = "https://gh-proxy.org/{url}",
                priority = 15,
            ),
            MirrorConfig(
                id = "asset-ghfast",
                name = "ghfast.top",
                kind = MirrorKind.ASSET,
                template = "https://ghfast.top/{url}",
                priority = 20,
            ),
            MirrorConfig(
                id = "asset-ghproxy-vip",
                name = "ghproxy.vip",
                kind = MirrorKind.ASSET,
                template = "https://ghproxy.vip/{url}",
                priority = 25,
            ),
            MirrorConfig(
                id = "asset-ghproxy-net",
                name = "ghproxy.net",
                kind = MirrorKind.ASSET,
                template = "https://ghproxy.net/{url}",
                priority = 30,
            ),
            MirrorConfig(
                id = "web-ghproxy",
                name = "gh-proxy.com",
                kind = MirrorKind.WEB,
                template = "https://gh-proxy.com/{url}",
                priority = 10,
            ),
            MirrorConfig(
                id = "web-ghproxy-org",
                name = "gh-proxy.org",
                kind = MirrorKind.WEB,
                template = "https://gh-proxy.org/{url}",
                priority = 15,
            ),
            MirrorConfig(
                id = "api-gh-proxy-com",
                name = "gh-proxy.com（API 加速）",
                kind = MirrorKind.API,
                template = "https://gh-proxy.com/{url}",
                priority = 50,
            ),
            MirrorConfig(
                id = "api-gh-proxy-org",
                name = "gh-proxy.org（API 加速）",
                kind = MirrorKind.API,
                template = "https://gh-proxy.org/{url}",
                priority = 55,
            ),
            MirrorConfig(
                id = "api-gh-proxy-vip",
                name = "ghproxy.vip（API 加速）",
                kind = MirrorKind.API,
                template = "https://ghproxy.vip/{url}",
                priority = 60,
            ),
        )
    }
}

/** 镜像健康度统计，供设置页健康度面板展示。 */
@Serializable
data class MirrorHealth(
    val mirrorId: String,
    val kind: MirrorKind,
    val successes: Int = 0,
    val failures: Int = 0,
    val lastLatencyMs: Long? = null,
    val lastSuccessAt: Long? = null,
    val lastFailureAt: Long? = null,
    val lastError: String? = null,
) {
    val total: Int get() = successes + failures
    val successRate: Float get() = if (total == 0) 0f else successes.toFloat() / total
}

/** 镜像测速结果（由 MirrorSpeedTester 产出，供设置页展示与自动排序）。 */
@Serializable
data class MirrorProbeResult(
    val kind: MirrorKind,
    val mirrorId: String,
    val mirrorName: String,
    val url: String,
    val latencyMs: Long? = null,
    val success: Boolean = false,
    val error: String? = null,
)
