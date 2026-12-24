package com.github.updatemanager.core.apk

import com.github.updatemanager.core.model.InstalledApp
import com.github.updatemanager.core.model.ReleaseAsset
import com.github.updatemanager.core.model.ReleaseInfo
import com.github.updatemanager.core.model.RepoRef
import com.github.updatemanager.core.model.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateResolverTest {

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(VersionComparator.compareVersions("1.10.0", "1.9.2") > 0)
        assertTrue(VersionComparator.compareVersions("v2.0.0", "1.99.99") > 0)
        assertTrue(VersionComparator.compareVersions("2.0.0", "2.0.0-beta.1") > 0)
        assertEquals(0, VersionComparator.compareVersions("1.2.3", "1.2.3"))
        assertTrue(VersionComparator.compareVersions("1.0.0-rc1", "1.0.0-rc2") < 0)
    }

    @Test
    fun extractsVersionFromTagAndFileName() {
        assertEquals("3.4.1", VersionExtractor.fromText("v3.4.1"))
        assertEquals("2.0.0", VersionExtractor.fromRelease("release-2.0.0", "Release 2.0.0"))
        assertEquals("1.5.2", VersionExtractor.fromText("app-fdroid-1.5.2-arm64-v8a.apk"))
    }

    @Test
    fun picksApkAssetAndMarksUpdate() {
        val release = ReleaseInfo(
            id = 1,
            tagName = "v2.1.0",
            name = "v2.1.0",
            publishedAt = "2026-12-01T00:00:00Z",
            assets = listOf(
                ReleaseAsset(1, "app-2.1.0.apk.sha256", 100, "https://example.com/a.sha256"),
                ReleaseAsset(2, "app-2.1.0-universal.apk", 12_000_000, "https://example.com/app.apk"),
                ReleaseAsset(3, "app-2.1.0-arm64-v8a.apk", 8_000_000, "https://example.com/app64.apk"),
                ReleaseAsset(4, "app-2.1.0-x86_64.apk", 8_000_000, "https://example.com/appx86.apk"),
            ),
        )
        val app = InstalledApp("com.example.app", "Example", "2.0.0", 200, "abc")
        val candidate = UpdateResolver.resolve(app, RepoRef("owner", "app"), listOf(release), includePrerelease = false)
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, candidate.status)
        assertNotNull(candidate.asset)
        assertEquals("app-2.1.0-arm64-v8a.apk", candidate.asset?.name)
        assertEquals("2.1.0", candidate.targetVersionName)
    }

    @Test
    fun ignoresPrereleaseUnlessEnabled() {
        val stable = ReleaseInfo(id = 1, tagName = "v2.0.0", publishedAt = "2026-01-01T00:00:00Z", assets = apk("app-2.0.0.apk"))
        val pre = ReleaseInfo(id = 2, tagName = "v2.1.0-beta.1", prerelease = true, publishedAt = "2026-02-01T00:00:00Z", assets = apk("app-2.1.0-beta.1.apk"))
        val app = InstalledApp("com.example.app", "Example", "1.0.0", 100, null)
        val repo = RepoRef("owner", "app")

        val disabled = UpdateResolver.resolve(app, repo, listOf(pre, stable), includePrerelease = false)
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, disabled.status)
        assertEquals("2.0.0", disabled.targetVersionName)

        val enabled = UpdateResolver.resolve(app, repo, listOf(pre, stable), includePrerelease = true)
        assertEquals(UpdateStatus.PRERELEASE_AVAILABLE, enabled.status)
        assertEquals("2.1.0-beta.1", enabled.targetVersionName)
    }

    @Test
    fun reportsNoAssetWhenReleaseHasNoApk() {
        val release = ReleaseInfo(id = 1, tagName = "v2.0.0", assets = listOf(ReleaseAsset(1, "source.zip", 100, "https://example.com/s.zip")))
        val app = InstalledApp("com.example.app", "Example", "1.0.0", 100, null)
        val candidate = UpdateResolver.resolve(app, RepoRef("owner", "app"), listOf(release), includePrerelease = false)
        assertEquals(UpdateStatus.NO_ASSET, candidate.status)
    }

    @Test
    fun marksUpToDateWhenInstalledIsNewer() {
        val release = ReleaseInfo(id = 1, tagName = "v2.0.0", assets = apk("app-2.0.0.apk"))
        val app = InstalledApp("com.example.app", "Example", "2.5.0", 250, null)
        val candidate = UpdateResolver.resolve(app, RepoRef("owner", "app"), listOf(release), includePrerelease = false)
        assertEquals(UpdateStatus.UP_TO_DATE, candidate.status)
    }

    private fun apk(name: String) = listOf(ReleaseAsset(1, name, 10_000_000, "https://example.com/$name"))
}
