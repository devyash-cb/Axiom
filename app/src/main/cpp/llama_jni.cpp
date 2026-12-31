#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <algorithm>
#include <chrono>
#include <fstream>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <vector>
#include <sched.h>
#include <unistd.h>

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

    struct CpuTopology {
        int totalCores = 4;
        std::vector<int> bigCoreIds;
        std::vector<int> littleCoreIds;
        long maxBigKHz = 0;
        long maxLittleKHz = 0;
        int decodeThreads = 2;
        int prefillThreads = 4;
        std::string summary;
    };

    CpuTopology detectCpuTopology() {
        CpuTopology topo;
        int hw = static_cast<int>(std::thread::hardware_concurrency());
        if (hw <= 0) hw = static_cast<int>(sysconf(_SC_NPROCESSORS_CONF));
        if (hw <= 0) hw = 4;
        topo.totalCores = hw;

        std::vector<std::pair<int, long>> coreFreqs;
        long maxFreq = 0;
        long minFreq = 0;

        for (int cpu = 0; cpu < hw; ++cpu) {
            std::string path = "/sys/devices/system/cpu/cpu" + std::to_string(cpu) + "/cpufreq/cpuinfo_max_freq";
            std::ifstream f(path);
            long khz = 0;
            if (f.is_open() && (f >> khz) && khz > 0) {
                coreFreqs.push_back({cpu, khz});
                if (khz > maxFreq) maxFreq = khz;
                if (minFreq == 0 || khz < minFreq) minFreq = khz;
            }
        }

        if (!coreFreqs.empty() && maxFreq > minFreq) {
            // Treat cores within 90% of peak frequency as Performance (Big/Prime) cores
            long threshold = static_cast<long>(maxFreq * 0.90);
            for (const auto& kv : coreFreqs) {
                if (kv.second >= threshold) {
                    topo.bigCoreIds.push_back(kv.first);
                    if (kv.second > topo.maxBigKHz) topo.maxBigKHz = kv.second;
                } else {
                    topo.littleCoreIds.push_back(kv.first);
                    if (kv.second > topo.maxLittleKHz) topo.maxLittleKHz = kv.second;
                }
            }
        }

        if (topo.bigCoreIds.empty()) {
            // Uniform cores or sysfs restricted
            int half = std::max(2, std::min(4, hw / 2));
            for (int c = 0; c < half; ++c) topo.bigCoreIds.push_back(c);
            for (int c = half; c < hw; ++c) topo.littleCoreIds.push_back(c);
        }

        // Optimal decode threads = Big cores (avoids slow A55 barrier stalls on 2+6 big.LITTLE chips)
        topo.decodeThreads = std::clamp<int>(static_cast<int>(topo.bigCoreIds.size()), 1, 6);
        // Prefill is compute-bound, so use Big + Little cores (leave 1-2 cores for Android OS/UI)
        int maxPrefill = (hw >= 8) ? (hw - 2) : std::max(topo.decodeThreads, hw - 1);
        topo.prefillThreads = std::clamp<int>(maxPrefill, topo.decodeThreads, 8);

        std::ostringstream oss;
        oss << topo.bigCoreIds.size() << " Big";
        if (topo.maxBigKHz > 0) oss << " (" << (topo.maxBigKHz / 1000) << " MHz)";
        if (!topo.littleCoreIds.empty()) {
            oss << " + " << topo.littleCoreIds.size() << " Little";
            if (topo.maxLittleKHz > 0) oss << " (" << (topo.maxLittleKHz / 1000) << " MHz)";
        }
        oss << " · Auto Decode: " << topo.decodeThreads << "T, Prefill: " << topo.prefillThreads << "T";
        topo.summary = oss.str();
        return topo;
    }

    void pinCallingThreadToBigCores(const CpuTopology& topo) {
        if (topo.bigCoreIds.empty()) return;
        cpu_set_t mask;
        CPU_ZERO(&mask);
        for (int cpu : topo.bigCoreIds) {
            if (cpu >= 0 && cpu < CPU_SETSIZE) {
                CPU_SET(cpu, &mask);
            }
        }
        sched_setaffinity(0, sizeof(mask), &mask);
    }
}

#if AXIOM_HAS_LLAMA
#include "llama.h"

namespace {
    std::mutex g_model_mutex;
    llama_model* g_model = nullptr;
    llama_context* g_ctx = nullptr;
    llama_adapter_lora* g_adapter = nullptr;
    std::string g_loaded_path;
    std::string g_loaded_adapter_path;
    float g_loaded_adapter_scale = 1.0f;
    int g_ctx_n_ctx = 0;
    int g_ctx_n_threads = 0;
    int g_ctx_n_threads_batch = 0;
    std::vector<llama_token> g_cached_tokens;
    std::atomic<bool> g_backend_ready{false};
    std::atomic<bool> g_stop_requested{false};

    void freeContextLocked() {
        if (g_ctx != nullptr) {
            llama_free(g_ctx);
            g_ctx = nullptr;
        }
        g_ctx_n_ctx = 0;
        g_ctx_n_threads = 0;
        g_ctx_n_threads_batch = 0;
        g_cached_tokens.clear();
    }

    void freeAdapterLocked() {
        if (g_ctx != nullptr && g_adapter != nullptr) {
            llama_clear_adapter_lora(g_ctx);
            g_cached_tokens.clear();
        }
        if (g_adapter != nullptr) {
            llama_adapter_lora_free(g_adapter);
            g_adapter = nullptr;
        }
        g_loaded_adapter_path.clear();
    }

    bool ensureContextLocked(int safeCtx, int decodeThreads, int prefillThreads) {
        if (g_model == nullptr) return false;
        if (g_ctx != nullptr && g_ctx_n_ctx == safeCtx) {
            if (g_ctx_n_threads != decodeThreads || g_ctx_n_threads_batch != prefillThreads) {
                llama_set_n_threads(g_ctx, decodeThreads, prefillThreads);
                g_ctx_n_threads = decodeThreads;
                g_ctx_n_threads_batch = prefillThreads;
            }
            return true;
        }

        freeContextLocked();

        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = static_cast<uint32_t>(safeCtx);
        cparams.n_batch = 512;
        cparams.n_ubatch = 256;
        cparams.n_threads = decodeThreads;
        cparams.n_threads_batch = prefillThreads;
        // Quantized Q8_0 KV cache halves RAM bandwidth & footprint at 8K context
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

        g_ctx = llama_init_from_model(g_model, cparams);
        if (g_ctx == nullptr) {
            // Fallback to default F16 KV cache if architecture doesn't support Q8_0 KV
            cparams.type_k = GGML_TYPE_F16;
            cparams.type_v = GGML_TYPE_F16;
            g_ctx = llama_init_from_model(g_model, cparams);
        }
        if (g_ctx == nullptr) {
            setLastError("llama_init_from_model failed for n_ctx=" + std::to_string(safeCtx) +
                         ". Try enabling Unload WebView or lowering context window.");
            return false;
        }

        g_ctx_n_ctx = safeCtx;
        g_ctx_n_threads = decodeThreads;
        g_ctx_n_threads_batch = prefillThreads;
        g_cached_tokens.clear();

        if (g_adapter != nullptr) {
            int rc = llama_set_adapter_lora(g_ctx, g_adapter, g_loaded_adapter_scale);
            if (rc != 0) {
                LOGE("llama_set_adapter_lora failed with rc=%d", rc);
            }
        }
        return true;
    }

    std::string formatWithModelChatTemplate(
            const llama_model* model,
            const std::vector<std::pair<std::string, std::string>>& messages,
            bool disableThinking) {
        const char* tmpl = llama_model_chat_template(model, nullptr);
        if (tmpl != nullptr && tmpl[0] != '\0') {
            std::vector<llama_chat_message> cmsgs;
            cmsgs.reserve(messages.size());
            for (const auto& m : messages) {
                cmsgs.push_back({m.first.c_str(), m.second.c_str()});
            }
            int32_t needed = llama_chat_apply_template(tmpl, cmsgs.data(), cmsgs.size(), true, nullptr, 0);
            if (needed > 0) {
                std::vector<char> buf(static_cast<size_t>(needed) + 64, 0);
                int32_t written = llama_chat_apply_template(tmpl, cmsgs.data(), cmsgs.size(), true, buf.data(), static_cast<int32_t>(buf.size()));
                if (written > 0) {
                    std::string formatted(buf.data(), static_cast<size_t>(written));
                    if (disableThinking && formatted.find("<|im_start|>assistant") != std::string::npos) {
                        // Qwen3 fast empty-think bypass so Fast mode answers immediately
                        formatted += "<think>\n\n</think>\n";
                    }
                    return formatted;
                }
            }
        }

        // Clean ChatML fallback (Qwen2.5 / Qwen3 standard)
        std::ostringstream oss;
        for (const auto& m : messages) {
            oss << "<|im_start|>" << m.first << "\n" << m.second << "<|im_end|>\n";
        }
        oss << "<|im_start|>assistant\n";
        if (disableThinking) {
            oss << "<think>\n\n</think>\n";
        }
        return oss.str();
    }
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

JNIEXPORT jstring JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeGetCpuTopologySummary(JNIEnv* env, jobject) {
    CpuTopology topo = detectCpuTopology();
    return env->NewStringUTF(topo.summary.c_str());
}

JNIEXPORT jint JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeGetRecommendedDecodeThreads(JNIEnv*, jobject) {
    CpuTopology topo = detectCpuTopology();
    return static_cast<jint>(topo.decodeThreads);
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
        freeAdapterLocked();
        freeContextLocked();
        llama_model_free(g_model);
        g_model = nullptr;
        g_loaded_path.clear();
    }

    LOGI("Loading GGUF model via mmap: %s", modelPath.c_str());
    llama_model_params mparams = llama_model_default_params();
    mparams.use_mmap = true;
    mparams.use_mlock = false;
    mparams.n_gpu_layers = 0;

    g_model = llama_model_load_from_file(modelPath.c_str(), mparams);
    if (g_model == nullptr) {
        setLastError("llama_model_load_from_file returned null for: " + modelPath);
        return JNI_FALSE;
    }

    g_loaded_path = modelPath;
    LOGI("Loaded GGUF model successfully: %s", modelPath.c_str());
    return JNI_TRUE;
#else
    (void)env;
    (void)jModelPath;
    setLastError("Native llama.cpp was not compiled into this APK build.");
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeSetSubjectAdapter(
        JNIEnv* env,
        jobject,
        jstring jAdapterPath,
        jfloat scale) {
#if AXIOM_HAS_LLAMA
    setLastError("");
    std::lock_guard<std::mutex> lock(g_model_mutex);
    if (g_model == nullptr) {
        setLastError("Load the base GGUF model (e.g. Qwen3-1.7B) before attaching a subject adapter.");
        return JNI_FALSE;
    }
    if (jAdapterPath == nullptr) {
        freeAdapterLocked();
        return JNI_TRUE;
    }
    const char* cPath = env->GetStringUTFChars(jAdapterPath, nullptr);
    if (cPath == nullptr) {
        setLastError("Invalid adapter path string.");
        return JNI_FALSE;
    }
    std::string adapterPath(cPath);
    env->ReleaseStringUTFChars(jAdapterPath, cPath);

    if (adapterPath.empty()) {
        freeAdapterLocked();
        return JNI_TRUE;
    }

    if (g_adapter != nullptr && g_loaded_adapter_path == adapterPath) {
        g_loaded_adapter_scale = scale;
        if (g_ctx != nullptr) {
            llama_set_adapter_lora(g_ctx, g_adapter, scale);
            g_cached_tokens.clear();
        }
        return JNI_TRUE;
    }

    freeAdapterLocked();
    LOGI("Loading subject SVD/LoRA GGUF adapter: %s (scale=%.2f)", adapterPath.c_str(), scale);
    g_adapter = llama_adapter_lora_init(g_model, adapterPath.c_str());
    if (g_adapter == nullptr) {
        setLastError("Failed to load subject adapter GGUF: " + adapterPath + " (ensure it matches base model architecture).");
        return JNI_FALSE;
    }
    g_loaded_adapter_path = adapterPath;
    g_loaded_adapter_scale = scale;
    if (g_ctx != nullptr) {
        int rc = llama_set_adapter_lora(g_ctx, g_adapter, scale);
        g_cached_tokens.clear();
        if (rc != 0) {
            setLastError("llama_set_adapter_lora returned error code " + std::to_string(rc));
            return JNI_FALSE;
        }
    }
    return JNI_TRUE;
#else
    (void)env;
    (void)jAdapterPath;
    (void)scale;
    return JNI_FALSE;
#endif
}

JNIEXPORT void JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeClearSubjectAdapter(JNIEnv*, jobject) {
#if AXIOM_HAS_LLAMA
    std::lock_guard<std::mutex> lock(g_model_mutex);
    freeAdapterLocked();
#endif
}

JNIEXPORT void JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeUnloadModel(JNIEnv*, jobject) {
#if AXIOM_HAS_LLAMA
    g_stop_requested.store(true);
    std::lock_guard<std::mutex> lock(g_model_mutex);
    freeAdapterLocked();
    freeContextLocked();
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

static jboolean runNativeGeneration(
        JNIEnv* env,
        const std::string& formattedPrompt,
        int nCtx,
        int nThreads,
        int maxTokens,
        float temperature,
        jobject callback) {
#if AXIOM_HAS_LLAMA
    setLastError("");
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

    CpuTopology topo = detectCpuTopology();
    pinCallingThreadToBigCores(topo);

    // nThreads <= 0 means Auto big.LITTLE topology detection
    const int decodeThreads = (nThreads <= 0) ? topo.decodeThreads : std::clamp<int>(nThreads, 1, 8);
    const int prefillThreads = std::max(decodeThreads, topo.prefillThreads);
    const int safeCtx = std::clamp<int>(nCtx, 2048, 16384);

    emitProgress("Preparing 8K KV cache", 5);
    if (!ensureContextLocked(safeCtx, decodeThreads, prefillThreads)) {
        return JNI_FALSE;
    }

    emitProgress("Tokenizing prompt", 12);
    int nPrompt = -llama_tokenize(
            vocab, formattedPrompt.c_str(), static_cast<int32_t>(formattedPrompt.size()),
            nullptr, 0, true, true);
    if (nPrompt <= 0) {
        setLastError("llama_tokenize failed with count=" + std::to_string(nPrompt));
        return JNI_FALSE;
    }

    std::vector<llama_token> promptTokens(static_cast<size_t>(nPrompt));
    if (llama_tokenize(
            vocab, formattedPrompt.c_str(), static_cast<int32_t>(formattedPrompt.size()),
            promptTokens.data(), nPrompt, true, true) < 0) {
        setLastError("llama_tokenize second pass failed.");
        return JNI_FALSE;
    }

    // Allow up to 8K input tokens (leaving room for output inside safeCtx)
    const int maxPromptTokens = std::max<int>(512, safeCtx - 256);
    if (static_cast<int>(promptTokens.size()) > maxPromptTokens) {
        promptTokens.erase(
            promptTokens.begin(),
            promptTokens.begin() + (promptTokens.size() - maxPromptTokens)
        );
    }

    // KV Cache Prefix Reuse: keep matching prefix tokens from previous turn
    size_t commonPrefix = 0;
    size_t minLen = std::min(g_cached_tokens.size(), promptTokens.size());
    while (commonPrefix < minLen && g_cached_tokens[commonPrefix] == promptTokens[commonPrefix]) {
        ++commonPrefix;
    }
    // Always re-evaluate at least the final token so logits are populated cleanly
    if (commonPrefix == promptTokens.size() && commonPrefix > 0) {
        --commonPrefix;
    }

    llama_memory_t mem = llama_get_memory(g_ctx);
    if (commonPrefix == 0) {
        llama_memory_clear(mem, true);
    } else {
        bool okRm = llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(commonPrefix), -1);
        if (!okRm) {
            llama_memory_clear(mem, true);
            commonPrefix = 0;
        }
    }

    const int batchSize = 512;
    const size_t totalPrompt = promptTokens.size();
    const size_t toEval = totalPrompt - commonPrefix;
    for (size_t i = commonPrefix; i < totalPrompt; i += static_cast<size_t>(batchSize)) {
        if (g_stop_requested.load()) {
            g_cached_tokens.assign(promptTokens.begin(), promptTokens.begin() + static_cast<long>(i));
            return JNI_TRUE;
        }
        int chunk = std::min<int>(batchSize, static_cast<int>(totalPrompt - i));
        llama_batch batch = llama_batch_get_one(promptTokens.data() + i, chunk);
        int rc = llama_decode(g_ctx, batch);
        if (rc != 0) {
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
            setLastError("llama_decode failed during prefill (rc=" + std::to_string(rc) + ").");
            return JNI_FALSE;
        }
        int pct = 15 + static_cast<int>((75.0 * (i + chunk - commonPrefix)) / std::max<size_t>(1, toEval));
        emitProgress("Reading context", std::min(90, pct));
    }

    g_cached_tokens = promptTokens;
    emitProgress("Generating reply", 95);

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, 1.08f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.92f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(std::max<float>(0.05f, temperature)));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    // maxTokens <= 0 means UNRESTRICTED output (up to remaining context window)
    const int remainingCtx = std::max<int>(64, safeCtx - static_cast<int>(totalPrompt) - 4);
    const int limit = (maxTokens <= 0) ? remainingCtx : std::min<int>(maxTokens, remainingCtx);

    char pieceBuf[256];
    std::string tailWindow;
    for (int step = 0; step < limit; ++step) {
        if (g_stop_requested.load()) break;

        llama_token nextToken = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, nextToken)) {
            break;
        }

        int nBytes = llama_token_to_piece(vocab, nextToken, pieceBuf, sizeof(pieceBuf), 0, true);
        if (nBytes > 0) {
            std::string piece(pieceBuf, static_cast<size_t>(nBytes));
            tailWindow += piece;
            if (tailWindow.size() > 36) {
                tailWindow.erase(0, tailWindow.size() - 36);
            }
            if (tailWindow.find("<|im_end|>") != std::string::npos ||
                tailWindow.find("<end_of_turn>") != std::string::npos ||
                tailWindow.find("<|eot_id|>") != std::string::npos) {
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
        int rc = llama_decode(g_ctx, nextBatch);
        if (rc != 0) {
            setLastError("llama_decode failed at token step " + std::to_string(step) + " (rc=" + std::to_string(rc) + ").");
            break;
        }
        g_cached_tokens.push_back(nextToken);
    }

    llama_sampler_free(smpl);
    emitProgress("Done", 100);
    return JNI_TRUE;
#else
    (void)env;
    (void)formattedPrompt;
    (void)nCtx;
    (void)nThreads;
    (void)maxTokens;
    (void)temperature;
    (void)callback;
    setLastError("Native llama.cpp was not compiled into this APK build.");
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_yashraj_axiom_ai_LlamaEngine_nativeGenerateChat(
        JNIEnv* env,
        jobject,
        jobjectArray jRoles,
        jobjectArray jContents,
        jint nCtx,
        jint nThreads,
        jint maxTokens,
        jfloat temperature,
        jboolean disableThinking,
        jobject callback) {
#if AXIOM_HAS_LLAMA
    if (jRoles == nullptr || jContents == nullptr || callback == nullptr) {
        setLastError("Chat messages or callback was null.");
        return JNI_FALSE;
    }
    jsize count = env->GetArrayLength(jRoles);
    if (count <= 0 || count != env->GetArrayLength(jContents)) {
        setLastError("Mismatched chat roles/contents array lengths.");
        return JNI_FALSE;
    }

    std::vector<std::pair<std::string, std::string>> messages;
    messages.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto jRole = static_cast<jstring>(env->GetObjectArrayElement(jRoles, i));
        auto jText = static_cast<jstring>(env->GetObjectArrayElement(jContents, i));
        const char* cRole = jRole ? env->GetStringUTFChars(jRole, nullptr) : nullptr;
        const char* cText = jText ? env->GetStringUTFChars(jText, nullptr) : nullptr;
        messages.emplace_back(cRole ? cRole : "user", cText ? cText : "");
        if (cRole) env->ReleaseStringUTFChars(jRole, cRole);
        if (cText) env->ReleaseStringUTFChars(jText, cText);
        if (jRole) env->DeleteLocalRef(jRole);
        if (jText) env->DeleteLocalRef(jText);
    }

    std::string formatted;
    {
        std::lock_guard<std::mutex> lock(g_model_mutex);
        if (g_model == nullptr) {
            setLastError("No GGUF model is loaded.");
            return JNI_FALSE;
        }
        formatted = formatWithModelChatTemplate(g_model, messages, disableThinking == JNI_TRUE);
    }
    return runNativeGeneration(env, formatted, nCtx, nThreads, maxTokens, temperature, callback);
#else
    (void)env; (void)jRoles; (void)jContents; (void)nCtx; (void)nThreads;
    (void)maxTokens; (void)temperature; (void)disableThinking; (void)callback;
    setLastError("Native llama.cpp was not compiled into this APK build.");
    return JNI_FALSE;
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
    return runNativeGeneration(env, prompt, nCtx, nThreads, maxTokens, temperature, callback);
}

} // extern "C"
