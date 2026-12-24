package com.github.updatemanager.core.model

/** 解析用户输入的仓库地址，支持 URL、github.com/owner/repo、owner/repo、@owner/repo。 */
object RepoRefParser {

    private val schemeUrl = Regex(
        """^https?://(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?/?(?:[?#].*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val bareHost = Regex(
        """^(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?/?$""",
        RegexOption.IGNORE_CASE,
    )
    private val short = Regex("""^@?([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$""")

    fun parse(input: String): RepoRef? {
        val text = input.trim().trimEnd('/')
        if (text.isEmpty()) return null
        for (regex in listOf(schemeUrl, bareHost, short)) {
            val match = regex.find(text) ?: continue
            val owner = match.groupValues[1]
            val name = match.groupValues[2].removeSuffix(".git")
            if (isValid(owner) && isValid(name) && name != "." && name != "..") {
                return RepoRef(owner, name)
            }
        }
        // 支持直接输入 "github.com/owner/repo/releases" 之类的子页面地址
        val withPath = Regex(
            """^(?:https?://)?(?:www\.)?github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)(?:/.*)?$""",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (withPath != null) {
            val owner = withPath.groupValues[1]
            val name = withPath.groupValues[2].removeSuffix(".git")
            if (isValid(owner) && isValid(name)) return RepoRef(owner, name)
        }
        return null
    }

    private fun isValid(part: String): Boolean =
        part.isNotBlank() && part.length <= 100 && part != "." && part != ".."
}
