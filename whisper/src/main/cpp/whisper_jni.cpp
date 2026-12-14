#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>

#include "whisper.h"

#define LOG_TAG "WhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Handle {
    whisper_context *ctx = nullptr;
    std::atomic<bool> cancel{false};
};

struct ProgressBridge {
    JNIEnv *env = nullptr;
    jobject listener = nullptr;
    jmethodID method = nullptr;
};

Handle *toHandle(jlong h) { return reinterpret_cast<Handle *>(h); }

jbyteArray toBytes(JNIEnv *env, const char *s) {
    // Dikirim sebagai byte[] (UTF-8 standar) karena NewStringUTF memakai "modified UTF-8".
    const size_t n = s ? strlen(s) : 0;
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(n));
    if (n > 0) env->SetByteArrayRegion(arr, 0, static_cast<jsize>(n), reinterpret_cast<const jbyte *>(s));
    return arr;
}

void onProgress(whisper_context *, whisper_state *, int progress, void *user_data) {
    auto *b = static_cast<ProgressBridge *>(user_data);
    if (b && b->listener && b->method) b->env->CallVoidMethod(b->listener, b->method, progress);
}

bool onAbort(void *user_data) {
    return static_cast<Handle *>(user_data)->cancel.load();
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeInit(JNIEnv *env, jobject, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    env->ReleaseStringUTFChars(modelPath, path);
    if (!ctx) {
        LOGE("Gagal memuat model whisper");
        return 0;
    }
    auto *h = new Handle();
    h->ctx = ctx;
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeFree(JNIEnv *, jobject, jlong handle) {
    Handle *h = toHandle(handle);
    if (!h) return;
    whisper_free(h->ctx);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeCancel(JNIEnv *, jobject, jlong handle) {
    if (Handle *h = toHandle(handle)) h->cancel.store(true);
}

JNIEXPORT jint JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeTranscribe(JNIEnv *env, jobject, jlong handle,
                                                       jfloatArray samples, jstring language,
                                                       jstring prompt, jint threads,
                                                       jobject listener) {
    Handle *h = toHandle(handle);
    if (!h) return -1;
    h->cancel.store(false);

    const jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(static_cast<size_t>(n));
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    const char *lang = env->GetStringUTFChars(language, nullptr);
    const char *prm = env->GetStringUTFChars(prompt, nullptr);
    std::string langStr(lang), promptStr(prm);
    env->ReleaseStringUTFChars(language, lang);
    env->ReleaseStringUTFChars(prompt, prm);

    ProgressBridge bridge;
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        bridge.env = env;
        bridge.listener = listener;
        bridge.method = env->GetMethodID(cls, "onProgress", "(I)V");
    }

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.n_threads = threads;
    wp.language = langStr.c_str();
    wp.detect_language = false;
    wp.translate = false;
    wp.no_context = true;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_timestamps = false;
    wp.print_special = false;
    wp.initial_prompt = promptStr.empty() ? nullptr : promptStr.c_str();
    wp.progress_callback = onProgress;
    wp.progress_callback_user_data = &bridge;
    wp.abort_callback = onAbort;
    wp.abort_callback_user_data = h;

    const int rc = whisper_full(h->ctx, wp, pcm.data(), static_cast<int>(pcm.size()));
    if (env->ExceptionCheck()) env->ExceptionClear();
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeSegmentCount(JNIEnv *, jobject, jlong handle) {
    Handle *h = toHandle(handle);
    return h ? whisper_full_n_segments(h->ctx) : 0;
}

JNIEXPORT jbyteArray JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeSegmentText(JNIEnv *env, jobject, jlong handle, jint i) {
    return toBytes(env, whisper_full_get_segment_text(toHandle(handle)->ctx, i));
}

// whisper memakai satuan 10 ms; dikonversi ke milidetik.
JNIEXPORT jlong JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeSegmentStartMs(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_t0(toHandle(handle)->ctx, i) * 10;
}

JNIEXPORT jlong JNICALL
Java_com_notulensi_whisper_WhisperLib_nativeSegmentEndMs(JNIEnv *, jobject, jlong handle, jint i) {
    return whisper_full_get_segment_t1(toHandle(handle)->ctx, i) * 10;
}

} // extern "C"
