package com.github.updatemanager.core.apk

import java.math.BigInteger

/**
 * 版本名比较器：按数字/字母分段比较（如 1.10.0 > 1.9.2，2.0.0-beta.1 < 2.0.0）。
 * 注意它只用于 tag / 版本名的粗筛，最终是否可安装以 APK 的 versionCode 为准。
 */
object VersionComparator : Comparator<String> {

    private val tokenRegex = Regex("""\d+|[A-Za-z]+""")

    private sealed interface Token {
        val isNumber: Boolean
        val number: BigInteger
        val text: String
    }

    private data class Numeric(val value: BigInteger) : Token {
        override val isNumber: Boolean get() = true
        override val number: BigInteger get() = value
        override val text: String get() = value.toString()
    }

    private data class Text(val value: String) : Token {
        override val isNumber: Boolean get() = false
        override val number: BigInteger get() = BigInteger.ZERO
        override val text: String get() = value
    }

    override fun compare(a: String?, b: String?): Int = compareVersions(a, b)

    fun compareVersions(left: String?, right: String?): Int {
        val a = tokenize(left)
        val b = tokenize(right)
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val ta = a.getOrNull(i)
            val tb = b.getOrNull(i)
            if (ta == null) {
                // b 还有剩余分段：若为数字且非 0，则 b 更大；若为字母后缀（beta/rc），则 a 更大（正式版优先）
                if (tb!!.isNumber) {
                    if (tb.number != BigInteger.ZERO) return -1
                } else {
                    return 1
                }
                continue
            }
            if (tb == null) {
                if (ta.isNumber) {
                    if (ta.number != BigInteger.ZERO) return 1
                } else {
                    return -1
                }
                continue
            }
            val c = when {
                ta.isNumber && tb.isNumber -> ta.number.compareTo(tb.number)
                ta.isNumber -> 1
                tb.isNumber -> -1
                else -> ta.text.compareTo(tb.text, ignoreCase = true)
            }
            if (c != 0) return c
        }
        return 0
    }

    private fun tokenize(raw: String?): List<Token> {
        if (raw.isNullOrBlank()) return emptyList()
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        return tokenRegex.findAll(cleaned).map { match ->
            val value = match.value
            if (value.all { it.isDigit() }) Numeric(BigInteger(value)) else Text(value.lowercase())
        }.toList()
    }
}

object VersionExtractor {

    private val versionRegex = Regex(
        """(\d+(?:\.\d+){0,3}(?:[-_]?(?:alpha|beta|rc|pre|dev)[._-]?\d*)?)""",
        RegexOption.IGNORE_CASE,
    )

    fun fromText(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return versionRegex.find(text)?.groupValues?.getOrNull(1)?.trimEnd('.', '-', '_')
    }

    fun fromRelease(tagName: String?, name: String?, fileName: String? = null): String? =
        fromText(tagName) ?: fromText(name) ?: fromText(fileName)
}
