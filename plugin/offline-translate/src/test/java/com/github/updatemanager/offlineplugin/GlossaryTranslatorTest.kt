package com.github.updatemanager.offlineplugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossaryTranslatorTest {

    private fun tr(text: String): String = GlossaryTranslator.translate(text, "zh-Hans").text

    @Test
    fun `translates common release note sentences`() {
        assertEquals("新增对 Android 16 的支持", tr("Added support for Android 16"))
        assertEquals("修复启动时的崩溃", tr("Fixed a crash on startup"))
        assertEquals("修复在深色模式中打开设置的问题", tr("Fixed a bug where opening settings in dark mode"))
        assertEquals("优化性能和稳定性", tr("Improved performance and stability"))
        assertEquals("修复缓存相关的问题", tr("Fixed an issue with cache"))
        assertEquals("将依赖升级至最新版本", tr("Bumped dependencies to latest versions"))
        assertEquals("将 Kotlin 从 2.0.0 升级至 2.1.0", tr("Upgraded Kotlin from 2.0.0 to 2.1.0"))
        assertEquals("将 Room 更新至 2.8.5", tr("Updated Room to 2.8.5"))
        assertEquals("移除已弃用接口", tr("Removed deprecated APIs"))
        assertEquals("用 OkHttp 替换旧网络栈", tr("Replaced old network stack with OkHttp"))
    }

    @Test
    fun `preserves markdown structure and code`() {
        val source = """
            ## What's Changed
            - Added support for `foo_bar` API
            - Fixed crash when using [Shizuku](https://shizuku.rikka.app/)
            - Updated version v1.2.3 #456 by @alice
        """.trimIndent()
        val out = tr(source)
        assertTrue(out.contains("## 更新内容"))
        assertTrue(out.contains("- 新增对 `foo_bar` 接口的支持"))
        assertTrue(out.contains("[Shizuku](https://shizuku.rikka.app/)"))
        assertTrue(out.contains("v1.2.3"))
        assertTrue(out.contains("#456"))
        assertTrue(out.contains("@alice"))
        assertFalse(out.contains("Added support"))
    }

    @Test
    fun `preserves fenced code blocks and unknown lines`() {
        val source = "```kotlin\nval answer = 42\n```\nzzzqqq xxxyyy."
        val out = tr(source)
        assertTrue(out.contains("```kotlin\nval answer = 42\n```"))
        assertEquals("zzzqqq xxxyyy.", out.lines().last())
    }

    @Test
    fun `handles lists headings and separators`() {
        val source = "### Bug Fixes\n- Fixed an issue with cache\n- [x] Updated README.md\n---"
        val out = tr(source)
        assertTrue(out.contains("### 问题修复"))
        assertTrue(out.contains("- 修复缓存相关的问题"))
        assertTrue(out.contains("README.md"))
        assertTrue(out.endsWith("---"))
    }

    @Test
    fun `target language other than chinese is untouched`() {
        val src = "Added support for Android 16"
        assertEquals(src, GlossaryTranslator.translate(src, "en").text)
    }

    @Test
    fun `dictionary is reasonably comprehensive`() {
        assertTrue(GlossaryTranslator.entryCount > 500)
    }
}
