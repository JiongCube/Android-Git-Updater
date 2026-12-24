package com.github.updatemanager.core.apk

import com.github.updatemanager.core.model.AssetRule
import com.github.updatemanager.core.model.ReleaseAsset
import com.github.updatemanager.core.model.ReleaseInfo

/**
 * 从 Release 的资产列表中挑选最可能的安装包。
 * 规则：优先用户/众包规则；否则按 APK 后缀、包名/仓库名相关度、arm64/universal 关键词打分。
 */
object AssetMatcher {

    private val apkNameRegex = Regex(""".*\.apk$""", RegexOption.IGNORE_CASE)
    private val defaultExclude = Regex("""(?i).*(\.sha\d*|\.md5|checksums?|\.zip$|\.txt$|\.json$).*""")

    fun matchRule(repoFullName: String, rules: List<AssetRule>): AssetRule? {
        return rules.firstOrNull { rule ->
            val regex = runCatching { Regex(rule.repoPattern) }.getOrNull() ?: return@firstOrNull false
            regex.matches(repoFullName)
        }
    }

    fun rank(
        assets: List<ReleaseAsset>,
        repoName: String,
        packageName: String?,
        rule: AssetRule? = null,
    ): List<ReleaseAsset> {
        val customPattern = rule?.assetPattern?.takeIf { it.isNotBlank() }?.let { runCatching { Regex(it) }.getOrNull() }
        val customExclude = rule?.excludePattern?.takeIf { it.isNotBlank() }?.let { runCatching { Regex(it) }.getOrNull() }
        return assets
            .filter { asset ->
                val nameOk = if (customPattern != null) customPattern.matches(asset.name) else apkNameRegex.matches(asset.name)
                val excluded = (customExclude ?: defaultExclude).matches(asset.name)
                nameOk && !excluded
            }
            .sortedByDescending { score(it, repoName, packageName) }
    }

    fun select(
        release: ReleaseInfo,
        repoFullName: String,
        packageName: String?,
        rules: List<AssetRule> = emptyList(),
    ): ReleaseAsset? {
        val rule = matchRule(repoFullName, rules)
        return rank(release.assets, repoFullName.substringAfterLast('/'), packageName, rule).firstOrNull()
    }

    private fun score(asset: ReleaseAsset, repoName: String, packageName: String?): Int {
        val name = asset.name.lowercase()
        var score = 0
        if (name.endsWith(".apk")) score += 10
        val pkgShort = packageName?.substringAfterLast('.')?.lowercase()
        if (!pkgShort.isNullOrBlank() && name.contains(pkgShort)) score += 6
        if (repoName.isNotBlank() && name.contains(repoName.lowercase())) score += 4
        if (name.contains("arm64") || name.contains("aarch64")) score += 6
        if (name.contains("universal")) score += 5
        if (name.contains("armeabi") || name.contains("v7a")) score += 2
        if (name.contains("x86") || name.contains("x64")) score -= 3
        if (name.contains("debug") || name.contains("test")) score -= 2
        if (asset.size > 1_000_000) score += 2
        if (asset.size in 1..200_000) score -= 4
        return score
    }
}
