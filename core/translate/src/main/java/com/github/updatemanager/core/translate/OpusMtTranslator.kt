package com.github.updatemanager.core.translate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * 基于 ONNX Runtime 的 Opus-MT en→zh 离线神经翻译引擎。
 *
 * 模型目录需包含：
 * - `encoder.onnx`（encoder_model_quantized.onnx，输入 input_ids/attention_mask，输出 last_hidden_state）
 * - `decoder.onnx`（decoder_model_merged_quantized.onnx，输入 encoder_attention_mask/input_ids/encoder_hidden_states/use_cache_branch/past…，输出 logits）
 * - `tokenizer.json`（HuggingFace tokenizers 格式，Unigram 词表）
 *
 * 生成采用「无 KV 缓存 + 完整序列」的贪心解码：每步重新计算 attention（O(n²)），
 * 规避 Xenova merged 模型在 onnxruntime CPU 上 KV 缓存分支的 Reshape 兼容问题；
 * 更新日志类短文本（目标序列通常 < 80 token）性能可接受。
 */
class OpusMtTranslator(private val modelDir: File) {

    @Volatile
    private var env: OrtEnvironment? = null

    @Volatile
    private var encoderSession: OrtSession? = null

    @Volatile
    private var decoderSession: OrtSession? = null

    @Volatile
    private var tokenizer: UnigramTokenizer? = null

    val isModelReady: Boolean
        get() = encoderFile().exists() && decoderFile().exists() && tokenizerFile().exists()

    fun modelSizeBytes(): Long =
        listOf(encoderFile(), decoderFile(), tokenizerFile()).sumOf { if (it.exists()) it.length() else 0L }

    private fun encoderFile(): File = File(modelDir, "encoder.onnx")
    private fun decoderFile(): File = File(modelDir, "decoder.onnx")
    private fun tokenizerFile(): File = File(modelDir, "tokenizer.json")

    @Synchronized
    private fun ensureLoaded() {
        if (tokenizer != null && encoderSession != null && decoderSession != null) return
        val e = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val opts = OrtSession.SessionOptions().apply {
            // 关键：关闭图优化，避免 merged quantized 模型在 Reshape 上的 0 维度兼容问题
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
        }
        tokenizer = UnigramTokenizer.fromTokenizerJson(tokenizerFile().readText())
        encoderSession = e.createSession(encoderFile().absolutePath, opts)
        decoderSession = e.createSession(decoderFile().absolutePath, opts)
    }

    /** 翻译单段英文文本为中文。模型未下载或加载失败时抛异常。 */
    @Synchronized
    fun translate(text: String, maxLength: Int = 80): String {
        ensureLoaded()
        val e = env ?: throw IllegalStateException("ONNX 环境不可用")
        val enc = encoderSession ?: throw IllegalStateException("编码器未加载")
        val dec = decoderSession ?: throw IllegalStateException("解码器未加载")
        val tok = tokenizer ?: throw IllegalStateException("分词器未加载")

        val inputIds = tok.encode(text)
        val encLen = inputIds.size

        val encOut = runCatching { runEncoder(e, enc, inputIds) }
            .getOrElse { throw IllegalStateException("编码器推理失败：${it.message}", it) }

        val generated = runCatching { generate(e, dec, encOut, encLen, maxLength) }
            .getOrElse { throw IllegalStateException("解码生成失败：${it.message}", it) }

        return tok.decode(generated)
    }

    /** 编码器推理，返回 [1, enc_len, 512] 的扁平 float 数据。 */
    private fun runEncoder(e: OrtEnvironment, session: OrtSession, inputIds: IntArray): FloatArray {
        val n = inputIds.size
        val idsTensor = OnnxTensor.createTensor(e, LongBuffer.wrap(inputIds.map { it.toLong() }.toLongArray()), longArrayOf(1L, n.toLong()))
        val maskTensor = OnnxTensor.createTensor(e, LongBuffer.wrap(LongArray(n) { 1L }), longArrayOf(1L, n.toLong()))
        try {
            val result = session.run(mapOf("input_ids" to idsTensor, "attention_mask" to maskTensor))
            try {
                val tensor = result.get("last_hidden_state").get() as OnnxTensor
                val buf = tensor.floatBuffer
                val out = FloatArray(buf.remaining())
                buf.get(out)
                return out
            } finally {
                result.close()
            }
        } finally {
            idsTensor.close()
            maskTensor.close()
        }
    }

    private fun generate(e: OrtEnvironment, session: OrtSession, encOutArr: FloatArray, encLen: Int, maxLength: Int): IntArray {
        val vocabSize = VOCAB_SIZE
        val encOut = OnnxTensor.createTensor(e, FloatBuffer.wrap(encOutArr), longArrayOf(1L, encLen.toLong(), HIDDEN_SIZE.toLong()))
        val attnMask = OnnxTensor.createTensor(e, LongBuffer.wrap(LongArray(encLen) { 1L }), longArrayOf(1L, encLen.toLong()))
        val useCacheFalse = OnnxTensor.createTensor(e, booleanArrayOf(false))
        val emptyPast = PAST_INPUT_NAMES.map {
            OnnxTensor.createTensor(e, FloatBuffer.wrap(FloatArray(0)), longArrayOf(1L, 8L, 0L, 64L))
        }
        val decIds = mutableListOf<Long>(PAD_ID.toLong())
        val generated = mutableListOf<Int>()
        try {
            for (step in 0 until maxLength) {
                val inputIds = OnnxTensor.createTensor(
                    e,
                    LongBuffer.wrap(decIds.toLongArray()),
                    longArrayOf(1L, decIds.size.toLong()),
                )
                var nextId = EOS_ID
                try {
                    val feed = HashMap<String, OnnxTensor>()
                    feed["encoder_attention_mask"] = attnMask
                    feed["input_ids"] = inputIds
                    feed["encoder_hidden_states"] = encOut
                    feed["use_cache_branch"] = useCacheFalse
                    PAST_INPUT_NAMES.forEachIndexed { i, name -> feed[name] = emptyPast[i] }
                    val result = session.run(feed)
                    try {
                        val logits = result.get("logits").get() as OnnxTensor
                        val buf = logits.floatBuffer
                        val offset = (decIds.size - 1) * vocabSize
                        var maxId = 0
                        var maxVal = Float.NEGATIVE_INFINITY
                        for (i in 0 until vocabSize) {
                            val v = buf.get(offset + i)
                            if (v > maxVal) {
                                maxVal = v
                                maxId = i
                            }
                        }
                        nextId = maxId
                    } finally {
                        result.close()
                    }
                } finally {
                    inputIds.close()
                }

                if (nextId == EOS_ID) break
                generated.add(nextId)
                decIds.add(nextId.toLong())
            }
            return generated.toIntArray()
        } finally {
            attnMask.close()
            useCacheFalse.close()
            emptyPast.forEach { it.close() }
            encOut.close()
        }
    }

    companion object {
        const val VOCAB_SIZE = 65001
        const val EOS_ID = 0
        const val PAD_ID = 65000
        const val HIDDEN_SIZE = 512

        private val PAST_INPUT_NAMES: List<String> = (0 until 6).flatMap { l ->
            listOf(
                "past_key_values.$l.decoder.key",
                "past_key_values.$l.decoder.value",
                "past_key_values.$l.encoder.key",
                "past_key_values.$l.encoder.value",
            )
        }
    }
}
