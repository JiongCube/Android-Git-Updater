package com.github.updatemanager.core.translate

import java.text.Normalizer
import java.util.regex.Pattern
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * SentencePiece Unigram 分词器（复现 OPUS-MT en→zh 的 source tokenizer）：
 * - normalizer：NFKC 归一化（与 SentencePiece 默认行为一致，不强制小写）；
 * - pre_tokenizer：WhitespaceSplit + Metaspace（空格映射为 `▁`，句首也加前缀空格）；
 * - model：Unigram Viterbi 子词分割（分数来自 tokenizer.json 的 vocab 对数概率）；
 * - post_processor：序列末尾追加 `</s>`（id 0）。
 *
 * 只依赖 JDK（[Normalizer]）与 kotlinx.serialization，可在 JVM 单元测试中验证。
 */
class UnigramTokenizer(
    private val tokenToId: Map<String, Int>,
    private val tokenToScore: Map<String, Double>,
    private val idToToken: Map<Int, String>,
) {

    /** 编码为 token id 序列（含末尾 EOS）。 */
    fun encode(text: String): IntArray {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val ids = mutableListOf<Int>()
        val words = WHITESPACE.split(normalized)
        for (word in words) {
            if (word.isEmpty()) continue
            ids.addAll(tokenizeWord("▁$word"))
        }
        ids.add(EOS_ID)
        return ids.toIntArray()
    }

    /** 解码 token id 序列为文本（去掉 `▁` 前缀与 EOS/PAD）。 */
    fun decode(ids: IntArray): String {
        val sb = StringBuilder()
        for (id in ids) {
            if (id == EOS_ID || id == PAD_ID) continue
            val token = idToToken[id] ?: continue
            if (token == UNK_TOKEN) continue
            sb.append(token)
        }
        return sb.toString().replace("▁", " ").trim()
    }

    /** 对单个 `▁word` 片段做 Unigram Viterbi 分词。 */
    private fun tokenizeWord(piece: String): List<Int> {
        val n = piece.length
        if (n == 0) return emptyList()
        val dp = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prev = IntArray(n + 1) { -1 }
        dp[0] = 0.0
        for (i in 1..n) {
            for (j in 0 until i) {
                if (dp[j] == Double.NEGATIVE_INFINITY) continue
                val score = tokenToScore[piece.substring(j, i)] ?: continue
                val candidate = dp[j] + score
                if (candidate > dp[i]) {
                    dp[i] = candidate
                    prev[i] = j
                }
            }
        }
        // 回溯得到子词；不可达位置退化为 <unk>
        val tokens = mutableListOf<String>()
        var pos = n
        while (pos > 0) {
            val j = prev[pos]
            if (j >= 0) {
                tokens.add(piece.substring(j, pos))
                pos = j
            } else {
                tokens.add(UNK_TOKEN)
                pos -= 1
            }
        }
        tokens.reverse()
        return tokens.map { tokenToId[it] ?: UNK_ID }
    }

    companion object {
        const val EOS_ID = 0
        const val UNK_ID = 1
        const val PAD_ID = 65000
        private const val UNK_TOKEN = "<unk>"
        private val WHITESPACE = Pattern.compile("\\s+")
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** 从 tokenizer.json（HuggingFace tokenizers 格式）的完整文本构建分词器。 */
        fun fromTokenizerJson(text: String): UnigramTokenizer {
            val root = json.parseToJsonElement(text).jsonObject
            val vocab = root["model"]?.jsonObject?.get("vocab")?.jsonArray
                ?: error("tokenizer.json 缺少 model.vocab")
            val tokens = ArrayList<Pair<String, Double>>(vocab.size)
            val idToToken = HashMap<Int, String>(vocab.size)
            vocab.forEachIndexed { index, element ->
                val arr = element.jsonArray
                val token = arr[0].jsonPrimitive.content
                val score = arr[1].jsonPrimitive.content.toDouble()
                tokens.add(token to score)
                idToToken[index] = token
            }
            return fromVocab(tokens, idToToken)
        }

        /** 从 [token, score] 列表构建分词器（列表下标即 token id）。 */
        fun fromVocab(vocab: List<Pair<String, Double>>, idToToken: Map<Int, String>): UnigramTokenizer {
            val tokenToId = HashMap<String, Int>(vocab.size)
            val tokenToScore = HashMap<String, Double>(vocab.size)
            vocab.forEachIndexed { index, (token, score) ->
                tokenToId[token] = index
                tokenToScore[token] = score
            }
            return UnigramTokenizer(tokenToId, tokenToScore, idToToken)
        }
    }
}
