package com.github.updatemanager.core.translate

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class UnigramTokenizerTest {

    private val tokenizer: UnigramTokenizer by lazy {
        val resource = File("src/test/resources/tokenizer.json")
        UnigramTokenizer.fromTokenizerJson(resource.readText())
    }

    @Test
    fun encodesKnownSentence() {
        // 参考输出由 HuggingFace tokenizers / sentencepiece 在同一词表上生成
        assertArrayEquals(
            intArrayOf(46904, 13, 27647, 346, 5182, 14482, 11, 12544, 18160, 6, 0),
            tokenizer.encode("Fixed a crash when opening settings in dark mode."),
        )
    }

    @Test
    fun encodesAndroidSupport() {
        assertArrayEquals(
            intArrayOf(4476, 258, 125, 15, 309, 48164, 1491, 0),
            tokenizer.encode("Added support for Android 14."),
        )
    }

    @Test
    fun encodesHelloWorld() {
        assertArrayEquals(
            intArrayOf(23675, 431, 0),
            tokenizer.encode("hello world"),
        )
    }

    @Test
    fun encodesEmpty() {
        assertArrayEquals(intArrayOf(0), tokenizer.encode(""))
    }

    @Test
    fun decodesRoundTrip() {
        val text = "Fixed a crash when opening settings in dark mode."
        val ids = tokenizer.encode(text)
        // 解码把 ▁ 还原为空格；EOS 被丢弃
        val decoded = tokenizer.decode(ids)
        assertEquals(text, decoded)
    }
}
