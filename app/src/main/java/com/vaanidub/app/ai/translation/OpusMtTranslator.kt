package com.vaanidub.app.ai.translation

import java.io.Closeable
import java.io.File

/**
 * Offline English -> Hindi translation engine powered by `Xenova/opus-mt-en-hi`
 * quantized ONNX encoder/decoder models via ONNX Runtime.
 */
class OpusMtTranslator(
    modelDir: File,
    @Suppress("UNUSED_PARAMETER") useNnapi: Boolean,
    lowRamMode: Boolean
) : Closeable {

    private val coreEngine: OpusMtCoreEngine
    val nnapiActive: Boolean = false

    init {
        val encFile = File(modelDir, "encoder_model_quantized.onnx")
        val decFile = File(modelDir, "decoder_model_quantized.onnx")

        require(encFile.exists() && encFile.length() > 100_000L && decFile.exists() && decFile.length() > 100_000L) {
            "Missing or incomplete OPUS-MT en->hi ONNX weights in ${modelDir.absolutePath}"
        }

        // Dynamic-shape INT8 quantized seq2seq transformers run deterministically and fast on CPU/XNNPACK;
        // device NNAPI drivers frequently fail or yield NaN hidden states on variable seqLen.
        val (enc, _) = OnnxSessionFactory.createSession(encFile, useNnapi = false, lowRamMode = lowRamMode)
        val (dec, _) = OnnxSessionFactory.createSession(decFile, useNnapi = false, lowRamMode = lowRamMode)
        coreEngine = OpusMtCoreEngine(
            modelDir = modelDir,
            env = OnnxSessionFactory.env,
            encoderSession = enc,
            decoderSession = dec
        )
    }

    @Synchronized
    fun translateToNaturalHindi(
        englishText: String,
        numBeams: Int = 2,
        maxNewTokens: Int = 180,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): String = coreEngine.translateToNaturalHindi(
        englishText = englishText,
        numBeams = numBeams,
        maxNewTokens = maxNewTokens,
        isCancelled = isCancelled,
        onProgress = onProgress
    )

    override fun close() {
        coreEngine.close()
    }
}
