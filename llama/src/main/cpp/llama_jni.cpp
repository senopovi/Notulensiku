#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LlamaJNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Handle {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    int nCtx = 0;
    int nBatch = 512;
    std::atomic<bool> cancel{false};
};

Handle *toHandle(jlong h) { return reinterpret_cast<Handle *>(h); }

void throwIllegalState(JNIEnv *env, const char *msg) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    env->ThrowNew(cls, msg);
}

std::string jstr(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c);
    env->ReleaseStringUTFChars(s, c);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_notulensi_llama_LlamaLib_nativeInit(JNIEnv *env, jobject, jstring modelPath, jint nCtx,
                                             jint threads) {
    static bool backendReady = false;
    if (!backendReady) {
        llama_backend_init();
        backendReady = true;
    }
    const std::string path = jstr(env, modelPath);

    llama_model_params mp = llama_model_default_params();
    mp.use_mmap = true;
    llama_model *model = llama_model_load_from_file(path.c_str(), mp);
    if (!model) {
        LOGE("Gagal memuat model llama: %s", path.c_str());
        return 0;
    }

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(nCtx);
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) {
        llama_model_free(model);
        LOGE("Gagal membuat konteks llama");
        return 0;
    }

    auto *h = new Handle();
    h->model = model;
    h->ctx = ctx;
    h->nCtx = nCtx;
    h->nBatch = 512;
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL
Java_com_notulensi_llama_LlamaLib_nativeFree(JNIEnv *, jobject, jlong handle) {
    Handle *h = toHandle(handle);
    if (!h) return;
    llama_free(h->ctx);
    llama_model_free(h->model);
    delete h;
}

JNIEXPORT void JNICALL
Java_com_notulensi_llama_LlamaLib_nativeCancel(JNIEnv *, jobject, jlong handle) {
    if (Handle *h = toHandle(handle)) h->cancel.store(true);
}

JNIEXPORT jbyteArray JNICALL
Java_com_notulensi_llama_LlamaLib_nativeGenerate(JNIEnv *env, jobject, jlong handle,
                                                 jstring systemPrompt, jstring userPrompt,
                                                 jint maxTokens, jfloat temperature,
                                                 jobject listener) {
    Handle *h = toHandle(handle);
    if (!h) {
        throwIllegalState(env, "Model llama belum dimuat");
        return nullptr;
    }
    h->cancel.store(false);

    const std::string sys = jstr(env, systemPrompt);
    const std::string usr = jstr(env, userPrompt);

    // 1) Terapkan chat template milik model (Qwen2.5 = ChatML), fallback ke chatml.
    const char *tmpl = llama_model_chat_template(h->model, nullptr);
    if (!tmpl) tmpl = "chatml";
    llama_chat_message msgs[2] = {{"system", sys.c_str()}, {"user", usr.c_str()}};
    std::vector<char> buf(sys.size() + usr.size() + 512);
    int len = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int>(buf.size()));
    if (len > static_cast<int>(buf.size())) {
        buf.resize(static_cast<size_t>(len));
        len = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int>(buf.size()));
    }
    if (len < 0) {
        throwIllegalState(env, "Chat template tidak didukung");
        return nullptr;
    }

    // 2) Tokenisasi.
    const llama_vocab *vocab = llama_model_get_vocab(h->model);
    int nTok = -llama_tokenize(vocab, buf.data(), len, nullptr, 0, true, true);
    if (nTok <= 0) {
        throwIllegalState(env, "Tokenisasi gagal");
        return nullptr;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(nTok));
    if (llama_tokenize(vocab, buf.data(), len, tokens.data(), nTok, true, true) < 0) {
        throwIllegalState(env, "Tokenisasi gagal");
        return nullptr;
    }
    if (nTok + maxTokens > h->nCtx) {
        throwIllegalState(env, "Prompt terlalu panjang untuk konteks model");
        return nullptr;
    }

    // 3) Reset KV-cache lalu proses prompt per potongan n_batch.
    llama_memory_clear(llama_get_memory(h->ctx), true);
    for (int i = 0; i < nTok; i += h->nBatch) {
        const int n = std::min(h->nBatch, nTok - i);
        if (llama_decode(h->ctx, llama_batch_get_one(tokens.data() + i, n)) != 0) {
            throwIllegalState(env, "llama_decode gagal saat memproses prompt");
            return nullptr;
        }
        if (h->cancel.load()) return env->NewByteArray(0);
    }

    // 4) Sampling.
    llama_sampler *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(256, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jmethodID onProgress = nullptr;
    if (listener) {
        onProgress = env->GetMethodID(env->GetObjectClass(listener), "onProgress", "(I)V");
    }

    std::string out;
    char piece[256];
    int generated = 0;
    llama_token next;
    while (generated < maxTokens && !h->cancel.load()) {
        next = llama_sampler_sample(smpl, h->ctx, -1);
        if (llama_vocab_is_eog(vocab, next)) break;
        const int n = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, false);
        if (n > 0) out.append(piece, static_cast<size_t>(n));
        ++generated;
        if (onProgress && generated % 8 == 0) env->CallVoidMethod(listener, onProgress, generated);
        if (llama_decode(h->ctx, llama_batch_get_one(&next, 1)) != 0) {
            llama_sampler_free(smpl);
            throwIllegalState(env, "llama_decode gagal saat generate");
            return nullptr;
        }
    }
    llama_sampler_free(smpl);

    jbyteArray arr = env->NewByteArray(static_cast<jsize>(out.size()));
    if (!out.empty()) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(out.size()),
                                reinterpret_cast<const jbyte *>(out.data()));
    }
    return arr;
}

} // extern "C"
