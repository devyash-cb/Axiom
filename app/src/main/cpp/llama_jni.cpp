#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <algorithm>
#include <chrono>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "AxiomLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
    std::mutex g_err_mutex;
    std::string g_last_error;

    void setLastError(const std::string& msg) {
        std::lock_guard<std::mutex> lock(g_err_mutex);
        g_last_error = msg;
        if (!msg.empty()) {
            LOGE("%s", msg.c_str());
        }
    }
}

#if AXIOM_HAS_LLAMA
#include "llama.h"

namespace {
    std::mutex g_model_mutex;
    llama_model* g_model = nullptr;
    std::atomic<bool> g_backend_ready{false};
    std::atomic<bool> g_stop_requested{false};
    std::string g_loaded_path;
}
#endif

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeIsCompiledWithLlama(JNIEnv*, jobject) {
#if AXIOM_HAS_LLAMA
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeGetLastError(JNIEnv* env, jobject) {
    std::lock_guard<std::mutex> lock(g_err_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeLoadModel(
        JNIEnv* env,
        jobject,
        jstring jModelPath) {
#if AXIOM_HAS_LLAMA
    setLastError("");
    if (jModelPath == nullptr) {
        setLastError("Model path was null.");
        return JNI_FALSE;
    }
    const char* cPath = env->GetStringUTFChars(jModelPath, nullptr);
    if (cPath == nullptr) {
        setLastError("Failed to read model path UTF-8 string.");
        return JNI_FALSE;
    }
    std::string modelPath(cPath);
    env->ReleaseStringUTFChars(jModelPath, cPath);

    std::lock_guard<std::mutex> lock(g_model_mutex);

    if (!g_backend_ready.exchange(true)) {
        llama_backend_init();
    }

    if (g_model != nullptr) {
        if (g_loaded_path == modelPath) {
            return JNI_TRUE;
        }
        llama_model_free(g_model);
        g_model = nullptr;
        g_loaded_path.clear();
    }

    LOGI("Loading GGUF model via mmap (zero-copy): %s", modelPath.c_str());
    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = true;
    mparams.use_mlock = false;
    mparams.n_gpu_layers = 0;

    g_model = llama_model_load_from_file(modelPath.c_str(), mparams);
    if (g_model == nullptr) {
        setLastError("llama_model_load_from_file returned null for: " + modelPath + " (check GGUF quantization/architecture compatibility and file permissions).");
        return JNI_FALSE;
    }

    g_loaded_path = modelPath;
    LOGI("Successfully loaded GGUF model: %s", modelPath.c_str());
    return JNI_TRUE;
#else
    (void)env;
    (void)jModelPath;
    setLastError("Native llama.cpp was not compiled into this APK build.");
    return JNI_FALSE;
#endif
}

JNIEXPORT void JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeUnloadModel(JNIEnv*, jobject) {
#if AXIOM_HAS_LLAMA
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_model_mutex);
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
        g_loaded_path.clear();
        LOGI("Unloaded GGUF model");
    }
#endif
}

JNIEXPORT void JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeStopGeneration(JNIEnv*, jobject) {
#if AXIOM_HAS_LLAMA
    g_stop_requested.store(true);
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeGenerate(
        JNIEnv* env,
        jobject,
        jstring jPrompt,
        jint nCtx,
        jint nThreads,
        jint maxTokens,
        jfloat temperature,
        jobject callback) {
#if AXIOM_HAS_LLAMA
    setLastError("");
    if (jPrompt == nullptr || callback == nullptr) {
        setLastError("Prompt or callback was null.");
        return JNI_FALSE;
    }

    const char* cPrompt = env->GetStringUTFChars(jPrompt, nullptr);
    if (cPrompt == nullptr) {
        setLastError("Failed to read prompt UTF-8 string.");
        return JNI_FALSE;
    }
    std::string prompt(cPrompt);
    env->ReleaseStringUTFChars(jPrompt, cPrompt);

    std::lock_guard<std::mutex> lock(g_model_mutex);
    if (g_model == nullptr) {
        setLastError("nativeGenerate called without a loaded GGUF model.");
        return JNI_FALSE;
    }

    g_stop_requested.store(false);

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onBytesMethod = env->GetMethodID(cbClass, "onTokenBytes", "([B)V");
    jmethodID onProgressMethod = env->GetMethodID(cbClass, "onProgress", "(Ljava/lang/String;I)V");
    if (onBytesMethod == nullptr) {
        setLastError("JNI error: Could not find onTokenBytes([B)V on callback.");
        return JNI_FALSE;
    }

    auto emitProgress = [&](const char* stage, int pct) {
        if (onProgressMethod == nullptr) return;
        jstring jStage = env->NewStringUTF(stage);
        if (jStage != nullptr) {
            env->CallVoidMethod(callback, onProgressMethod, jStage, pct);
            env->DeleteLocalRef(jStage);
        }
    };

    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    if (vocab == nullptr) {
        setLastError("llama_model_get_vocab returned null.");
        return JNI_FALSE;
    }

    emitProgress("Initializing KV cache", 5);

    // Clamp context & batch sizes to avoid mobile RAM thrashing and big.LITTLE stalls
    const int safeCtx = std::clamp<int>(nCtx, 512, 4096);
    const int safeThreads = std::clamp<int>(nThreads, 1, 8);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(safeCtx);
    cparams.n_batch = 128;
    cparams.n_ubatch = 128;
    cparams.n_threads = safeThreads;
    cparams.n_threads_batch = safeThreads;

    llama_context* ctx = llama_init_from_model(g_model, cparams);
    if (ctx == nullptr) {
        setLastError("llama_init_from_model failed (likely out of RAM for n_ctx=" + std::to_string(safeCtx) + "). Try lowering Context Window or enabling Unload WebView.");
        return JNI_FALSE;
    }

    emitProgress("Tokenizing prompt", 12);

    int nPrompt = -llama_tokenize(
            vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            nullptr, 0, true, true);
    if (nPrompt <= 0) {
        llama_free(ctx);
        setLastError("llama_tokenize failed with count=" + std::to_string(nPrompt));
        return JNI_FALSE;
    }

    std::vector<llama_token> promptTokens(static_cast<size_t>(nPrompt));
    if (llama_tokenize(
            vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            promptTokens.data(), nPrompt, true, true) < 0) {
        llama_free(ctx);
        setLastError("llama_tokenize second pass failed.");
        return JNI_FALSE;
    }

    // Keep room for generation inside n_ctx
    const int maxPromptTokens = std::max<int>(192, safeCtx - 160);
    if (static_cast<int>(promptTokens.size()) > maxPromptTokens) {
        promptTokens.erase(
            promptTokens.begin(),
            promptTokens.begin() + (promptTokens.size() - maxPromptTokens)
        );
    }

    // Evaluate prompt in responsive 128-token chunks with progress updates
    const int batchSize = static_cast<int>(cparams.n_batch);
    const size_t totalPrompt = promptTokens.size();
    for (size_t i = 0; i < totalPrompt; i += static_cast<size_t>(batchSize)) {
        if (g_stop_requested.load()) {
            llama_free(ctx);
            return JNI_TRUE;
        }
        int chunk = std::min<int>(batchSize, static_cast<int>(totalPrompt - i));
        llama_batch batch = llama_batch_get_one(promptTokens.data() + i, chunk);
        int rc = llama_decode(ctx, batch);
        if (rc != 0) {
            llama_free(ctx);
            setLastError("llama_decode failed during prompt prefill (rc=" + std::to_string(rc) + ", offset=" + std::to_string(i) + "/" + std::to_string(totalPrompt) + ").");
            return JNI_FALSE;
        }
        int pct = 15 + static_cast<int>((75.0 * (i + chunk)) / std::max<size_t>(1, totalPrompt));
        emitProgress("Reading context", std::min(90, pct));
    }

    emitProgress("Generating reply", 95);

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(std::max<float>(0.05f, temperature)));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    const int limit = std::min<int>(
        std::max<int>(32, maxTokens),
        std::max<int>(64, safeCtx - static_cast<int>(totalPrompt) - 8)
    );

    char pieceBuf[256];
    std::string tailWindow;
    for (int step = 0; step < limit; ++step) {
        if (g_stop_requested.load()) break;

        llama_token nextToken = llama_sampler_sample(smpl, ctx, -1);
        if (llama_vocab_is_eog(vocab, nextToken)) {
            break;
        }

        int nBytes = llama_token_to_piece(vocab, nextToken, pieceBuf, sizeof(pieceBuf), 0, true);
        if (nBytes > 0) {
            std::string piece(pieceBuf, static_cast<size_t>(nBytes));
            tailWindow += piece;
            if (tailWindow.size() > 32) {
                tailWindow.erase(0, tailWindow.size() - 32);
            }
            if (tailWindow.find("<|im_end|>") != std::string::npos ||
                tailWindow.find("<end_of_turn>") != std::string::npos) {
                break;
            }

            jbyteArray jBytes = env->NewByteArray(nBytes);
            if (jBytes != nullptr) {
                env->SetByteArrayRegion(jBytes, 0, nBytes, reinterpret_cast<const jbyte*>(pieceBuf));
                env->CallVoidMethod(callback, onBytesMethod, jBytes);
                env->DeleteLocalRef(jBytes);
            }
        }

        llama_batch nextBatch = llama_batch_get_one(&nextToken, 1);
        int rc = llama_decode(ctx, nextBatch);
        if (rc != 0) {
            setLastError("llama_decode failed at token step " + std::to_string(step) + " (rc=" + std::to_string(rc) + ").");
            break;
        }
    }

    llama_sampler_free(smpl);
    llama_free(ctx);
    emitProgress("Done", 100);
    return JNI_TRUE;
#else
    (void)env;
    (void)jPrompt;
    (void)nCtx;
    (void)nThreads;
    (void)maxTokens;
    (void)temperature;
    (void)callback;
    setLastError("Native llama.cpp was not compiled into this APK build.");
    return JNI_FALSE;
#endif
}

} // extern "C"
