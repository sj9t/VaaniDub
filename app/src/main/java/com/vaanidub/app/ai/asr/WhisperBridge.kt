package com.vaanidub.app.ai.asr

import androidx.annotation.Keep

/**
 * Low-level JNI bridge to native `whisper.cpp` (v1.9.6) compiled via Android NDK.
 */
@Keep
object WhisperBridge {
    init {
        System.loadLibrary("vaanidub_whisper")
    }

    @Keep
    interface ProgressCallback {
        @Keep
        fun onProgress(progressPercent: Int)
    }

    external fun nativeInitContext(modelPath: String): Long
    external fun nativeFreeContext(handle: Long)
    external fun nativeRequestAbort(handle: Long)
    external fun nativeClearAbort(handle: Long)

    external fun nativeTranscribe(
        handle: Long,
        numThreads: Int,
        audioSamples: FloatArray,
        language: String,
        translateToEnglish: Boolean,
        progressCallback: ProgressCallback?
    ): Int

    external fun nativeGetDetectedLanguageBytes(handle: Long): ByteArray
    external fun nativeGetSegmentCount(handle: Long): Int
    external fun nativeGetSegmentTextBytes(handle: Long, index: Int): ByteArray
    external fun nativeGetSegmentStartMs(handle: Long, index: Int): Long
    external fun nativeGetSegmentEndMs(handle: Long, index: Int): Long
    external fun nativeGetSystemInfoBytes(): ByteArray

    fun getDetectedLanguage(handle: Long): String =
        nativeGetDetectedLanguageBytes(handle).toString(Charsets.UTF_8).ifBlank { "en" }

    fun getSegmentText(handle: Long, index: Int): String =
        nativeGetSegmentTextBytes(handle, index).toString(Charsets.UTF_8)

    fun getSystemInfo(): String =
        nativeGetSystemInfoBytes().toString(Charsets.UTF_8)
}
