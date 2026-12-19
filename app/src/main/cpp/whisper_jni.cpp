#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>

#include "whisper.h"

#define LOG_TAG "VaaniWhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct WhisperHolder {
    whisper_context* ctx = nullptr;
    std::atomic<bool> abortFlag{false};
};

struct CallbackPayload {
    JNIEnv* env = nullptr;
    jobject callbackObj = nullptr;
    jmethodID onProgressMid = nullptr;
    std::atomic<bool>* abortFlag = nullptr;
};

bool whisperAbortCallback(void* user_data) {
    auto* flag = static_cast<std::atomic<bool>*>(user_data);
    return flag != nullptr && flag->load(std::memory_order_relaxed);
}

void whisperProgressCallback(
    struct whisper_context* /*ctx*/,
    struct whisper_state* /*state*/,
    int progress,
    void* user_data
) {
    auto* payload = static_cast<CallbackPayload*>(user_data);
    if (!payload || !payload->env || !payload->callbackObj || !payload->onProgressMid) return;
    if (payload->abortFlag && payload->abortFlag->load(std::memory_order_relaxed)) return;
    payload->env->CallVoidMethod(payload->callbackObj, payload->onProgressMid, static_cast<jint>(progress));
    if (payload->env->ExceptionCheck()) {
        payload->env->ExceptionClear();
    }
}

jbyteArray stringToUtf8Bytes(JNIEnv* env, const char* text) {
    if (!text) {
        return env->NewByteArray(0);
    }
    const jsize len = static_cast<jsize>(std::strlen(text));
    jbyteArray arr = env->NewByteArray(len);
    if (arr && len > 0) {
        env->SetByteArrayRegion(arr, 0, len, reinterpret_cast<const jbyte*>(text));
    }
    return arr;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeInitContext(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring modelPath
) {
    if (!modelPath) return 0L;
    const char* pathChars = env->GetStringUTFChars(modelPath, nullptr);
    if (!pathChars) return 0L;

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    cparams.flash_attn = false;

    whisper_context* ctx = whisper_init_from_file_with_params(pathChars, cparams);
    env->ReleaseStringUTFChars(modelPath, pathChars);

    if (!ctx) {
        LOGE("Failed to load whisper context");
        return 0L;
    }

    auto* holder = new WhisperHolder();
    holder->ctx = ctx;
    holder->abortFlag.store(false);
    LOGI("Initialized whisper.cpp context %p", holder);
    return reinterpret_cast<jlong>(holder);
}

JNIEXPORT void JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeFreeContext(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder) return;
    if (holder->ctx) {
        whisper_free(holder->ctx);
        holder->ctx = nullptr;
    }
    delete holder;
    LOGI("Freed whisper.cpp context");
}

JNIEXPORT void JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeRequestAbort(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (holder) {
        holder->abortFlag.store(true, std::memory_order_relaxed);
    }
}

JNIEXPORT void JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeClearAbort(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (holder) {
        holder->abortFlag.store(false, std::memory_order_relaxed);
    }
}

JNIEXPORT jint JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeTranscribe(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jint numThreads,
    jfloatArray audioSamples,
    jstring language,
    jboolean translateToEnglish,
    jobject progressCallback
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder || !holder->ctx || !audioSamples) return -1;

    holder->abortFlag.store(false, std::memory_order_relaxed);

    const jsize nSamples = env->GetArrayLength(audioSamples);
    if (nSamples <= 0) return 0;

    jfloat* pcmPtr = env->GetFloatArrayElements(audioSamples, nullptr);
    if (!pcmPtr) return -2;

    const char* langChars = language ? env->GetStringUTFChars(language, nullptr) : nullptr;

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = numThreads > 0 ? numThreads : 2;
    params.translate = (translateToEnglish == JNI_TRUE);
    const bool isMulti = whisper_is_multilingual(holder->ctx) != 0;
    if (!isMulti) {
        params.language = "en";
    } else {
        params.language = (langChars && std::strlen(langChars) > 0) ? langChars : "en";
    }
    params.detect_language = false;
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.no_context = true;
    params.single_segment = false;
    params.token_timestamps = false;
    params.suppress_blank = true;
    params.suppress_nst = true;

    params.abort_callback = whisperAbortCallback;
    params.abort_callback_user_data = &holder->abortFlag;

    CallbackPayload payload{};
    if (progressCallback) {
        jclass cbCls = env->GetObjectClass(progressCallback);
        jmethodID mid = env->GetMethodID(cbCls, "onProgress", "(I)V");
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            mid = nullptr;
        }
        if (mid) {
            payload.env = env;
            payload.callbackObj = progressCallback;
            payload.onProgressMid = mid;
            payload.abortFlag = &holder->abortFlag;
            params.progress_callback = whisperProgressCallback;
            params.progress_callback_user_data = &payload;
        }
    }

    whisper_reset_timings(holder->ctx);
    const int rc = whisper_full(holder->ctx, params, pcmPtr, nSamples);

    if (langChars) {
        env->ReleaseStringUTFChars(language, langChars);
    }
    env->ReleaseFloatArrayElements(audioSamples, pcmPtr, JNI_ABORT);
    return static_cast<jint>(rc);
}

JNIEXPORT jbyteArray JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeGetDetectedLanguageBytes(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder || !holder->ctx) return env->NewByteArray(0);
    const int langId = whisper_full_lang_id(holder->ctx);
    const char* langStr = (langId >= 0) ? whisper_lang_str(langId) : "en";
    return stringToUtf8Bytes(env, langStr ? langStr : "en");
}

JNIEXPORT jint JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeGetSegmentCount(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder || !holder->ctx) return 0;
    return static_cast<jint>(whisper_full_n_segments(holder->ctx));
}

JNIEXPORT jbyteArray JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeGetSegmentTextBytes(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jint index
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder || !holder->ctx) return env->NewByteArray(0);
    const char* text = whisper_full_get_segment_text(holder->ctx, index);
    return stringToUtf8Bytes(env, text);
}

JNIEXPORT jlong JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeGetSegmentStartMs(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jint index
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder || !holder->ctx) return 0L;
    return static_cast<jlong>(whisper_full_get_segment_t0(holder->ctx, index) * 10L);
}

JNIEXPORT jlong JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeGetSegmentEndMs(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jint index
) {
    auto* holder = reinterpret_cast<WhisperHolder*>(handle);
    if (!holder || !holder->ctx) return 0L;
    return static_cast<jlong>(whisper_full_get_segment_t1(holder->ctx, index) * 10L);
}

JNIEXPORT jbyteArray JNICALL
Java_com_vaanidub_app_ai_asr_WhisperBridge_nativeGetSystemInfoBytes(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return stringToUtf8Bytes(env, whisper_print_system_info());
}

} // extern "C"
