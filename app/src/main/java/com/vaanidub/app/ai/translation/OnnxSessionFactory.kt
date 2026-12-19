package com.vaanidub.app.ai.translation

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.util.Log
import java.io.File

/**
 * Memory-aware ONNX Runtime session builder with optional NNAPI acceleration
 * and automatic CPU/XNNPACK fallback.
 */
object OnnxSessionFactory {
    private const val TAG = "OnnxSessionFactory"

    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    fun createSession(
        modelFile: File,
        useNnapi: Boolean,
        lowRamMode: Boolean
    ): Pair<OrtSession, Boolean> {
        val threads = recommendedThreads(lowRamMode)
        if (useNnapi) {
            try {
                val opts = buildBaseOptions(threads, lowRamMode).apply {
                    addNnapi()
                }
                return env.createSession(modelFile.absolutePath, opts) to true
            } catch (t: Throwable) {
                Log.w(TAG, "NNAPI unavailable for ${modelFile.name}, falling back to CPU: ${t.message}")
            }
        }
        val cpuOpts = buildBaseOptions(threads, lowRamMode)
        return env.createSession(modelFile.absolutePath, cpuOpts) to false
    }

    private fun buildBaseOptions(threads: Int, lowRamMode: Boolean): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(true)
            setCPUArenaAllocator(!lowRamMode)
        }
    }

    private fun recommendedThreads(lowRamMode: Boolean): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val cap = if (lowRamMode) 2 else 4
        return (cores / 2).coerceIn(2, cap)
    }
}
