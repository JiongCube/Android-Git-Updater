package com.github.updatemanager.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RepoRefParserTest {

    @Test
    fun parsesCommonForms() {
        assertEquals(RepoRef("octocat", "Hello-World"), RepoRefParser.parse("https://github.com/octocat/Hello-World"))
        assertEquals(RepoRef("octocat", "Hello-World"), RepoRefParser.parse("https://github.com/octocat/Hello-World/releases/latest"))
        assertEquals(RepoRef("octocat", "Hello-World"), RepoRefParser.parse("github.com/octocat/Hello-World.git"))
        assertEquals(RepoRef("octocat", "Hello-World"), RepoRefParser.parse("octocat/Hello-World"))
        assertEquals(RepoRef("octocat", "Hello-World"), RepoRefParser.parse("@octocat/Hello-World"))
        assertEquals(RepoRef("a", "b.c-d_e"), RepoRefParser.parse("  https://www.github.com/a/b.c-d_e/?tab=readme  "))
    }

    @Test
    fun rejectsGarbage() {
        assertNull(RepoRefParser.parse(""))
        assertNull(RepoRefParser.parse("not a repo"))
        assertNull(RepoRefParser.parse("https://gitlab.com/a/b"))
        assertNull(RepoRefParser.parse("onlyowner"))
    }

    @Test
    fun mirrorTemplateExpands() {
        assertEquals("https://gh-proxy.com/https://github.com/a/b", MirrorSettings.applyTemplate("https://gh-proxy.com/{url}", "https://github.com/a/b"))
        assertEquals("https://mirror/https://github.com/a/b", MirrorSettings.applyTemplate("https://mirror/", "https://github.com/a/b"))
    }

    @Test
    fun mirrorCandidatesKeepOfficialFirst() {
        val settings = MirrorSettings(
            mirrors = listOf(
                MirrorConfig("m2", "m2", MirrorKind.ASSET, "https://m2/{url}", priority = 20),
                MirrorConfig("m1", "m1", MirrorKind.ASSET, "https://m1/{url}", priority = 10),
                MirrorConfig("off", "off", MirrorKind.ASSET, "https://off/{url}", enabled = false),
                MirrorConfig("api", "api", MirrorKind.API, "https://api-mirror/{url}"),
            ),
        )
        val result = settings.candidates(MirrorKind.ASSET, "https://github.com/a/b/releases/download/v1/a.apk")
        assertEquals(
            listOf(
                "https://github.com/a/b/releases/download/v1/a.apk",
                "https://m1/https://github.com/a/b/releases/download/v1/a.apk",
                "https://m2/https://github.com/a/b/releases/download/v1/a.apk",
            ),
            result,
        )
    }

    @Test
    fun mirrorCandidatesRespectPerKindOfficialPriority() {
        val settings = MirrorSettings(
            preferOfficial = true,
            mirrors = listOf(MirrorConfig("m1", "m1", MirrorKind.ASSET, "https://m1/{url}", priority = 1)),
            officialFirstByKind = mapOf(MirrorKind.ASSET to false),
        )
        val asset = settings.candidates(MirrorKind.ASSET, "https://github.com/a/b/a.apk")
        assertEquals(
            listOf("https://m1/https://github.com/a/b/a.apk", "https://github.com/a/b/a.apk"),
            asset,
        )
        // 其他类型仍沿用 preferOfficial
        val web = settings.candidates(MirrorKind.WEB, "https://github.com/a/b")
        assertEquals(listOf("https://github.com/a/b"), web)
    }
}
