package com.github.updatemanager.core.apk

import com.github.updatemanager.core.model.AssetRule
import com.github.updatemanager.core.model.InstalledApp
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.UpdateCandidate
import com.github.updatemanager.core.model.UpdateStatus

/**
 * 根据本机已安装版本与仓库 Release 列表计算更新候选。
 * 判定基于 tag / 名称里的版本号做粗筛，最终安装前仍会用 ApkInspector 读取 APK 的 versionCode 复核。
 */
object UpdateResolver {

    fun resolve(
        app: InstalledApp,
        repo: RepoRef,
        releases: List<ReleaseInfo>,
        includePrerelease: Boolean,
        rules: List<AssetRule> = emptyList(),
    ): UpdateCandidate {
        val base = UpdateCandidate(
            packageName = app.packageName,
            appLabel = app.label,
            repoFullName = repo.fullName,
            installedVersionName = app.versionName,
            installedVersionCode = app.versionCode,
            installedSignerSha256 = app.signerSha256,
            includePrerelease = includePrerelease,
        )
        val usable = releases.filter { !it.draft && (includePrerelease || !it.prerelease) }
        if (usable.isEmpty()) {
            val message = if (releases.any { !it.draft }) {
                "当前仅存在预发布版本，已按设置忽略"
            } else {
                "仓库还没有发布 Release"
            }
            return base.copy(status = UpdateStatus.UNKNOWN, message = message)
        }

        val target = pickTarget(usable)
        val targetVersion = VersionExtractor.fromRelease(target.tagName, target.name)
        val asset = AssetMatcher.select(target, repo.fullName, app.packageName, rules)

        val hasUpdate = when {
            targetVersion != null && app.versionName.isNotBlank() ->
                VersionComparator.compareVersions(targetVersion, app.versionName) > 0
            else -> target.tagName != app.versionName
        }
        val versionUnknown = targetVersion == null || app.versionName.isBlank()

        val status = when {
            !hasUpdate -> UpdateStatus.UP_TO_DATE
            asset == null -> UpdateStatus.NO_ASSET
            target.prerelease -> UpdateStatus.PRERELEASE_AVAILABLE
            else -> UpdateStatus.UPDATE_AVAILABLE
        }
        val message = when {
            status == UpdateStatus.UP_TO_DATE && versionUnknown -> "已是最新（版本名与标签相同：${target.tagName}）"
            status == UpdateStatus.UP_TO_DATE -> "已是最新（$targetVersion）"
            status == UpdateStatus.NO_ASSET -> "找到 ${target.displayTitle}，但没有匹配到可下载的 APK 附件"
            versionUnknown -> "tag 无法直接比较版本，下载后将校验 APK 的 versionCode"
            else -> null
        }

        return base.copy(
            releaseId = target.id,
            releaseTag = target.tagName,
            releaseTitle = target.displayTitle,
            releasePublishedAt = target.publishedAt ?: target.createdAt,
            releasePrerelease = target.prerelease,
            targetVersionName = targetVersion,
            asset = asset,
            assetCount = target.assets.size,
            releaseBody = target.body,
            status = status,
            message = message,
        )
    }

    private fun pickTarget(releases: List<ReleaseInfo>): ReleaseInfo {
        val withVersion = releases.map { it to VersionExtractor.fromRelease(it.tagName, it.name) }
        if (withVersion.none { it.second != null }) {
            return releases.maxByOrNull { it.publishedAt ?: it.createdAt ?: "" } ?: releases.first()
        }
        val comparator = Comparator<Pair<ReleaseInfo, String?>> { a, b ->
            val va = a.second
            val vb = b.second
            when {
                va != null && vb != null -> {
                    val c = VersionComparator.compareVersions(va, vb)
                    if (c != 0) c else comparePublished(a.first, b.first)
                }
                va != null -> 1
                vb != null -> -1
                else -> comparePublished(a.first, b.first)
            }
        }
        // 取版本最高者；版本相同取发布时间较新者
        return withVersion.sortedWith(comparator).last().first
    }

    private fun comparePublished(a: ReleaseInfo, b: ReleaseInfo): Int {
        val pa = a.publishedAt ?: a.createdAt ?: ""
        val pb = b.publishedAt ?: b.createdAt ?: ""
        return pa.compareTo(pb)
    }
}
