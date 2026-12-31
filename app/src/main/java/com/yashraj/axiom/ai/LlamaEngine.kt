package com.yashraj.axiom.ai

import com.yashraj.axiom.data.AxiomLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

interface TokenCallback {
    fun onTokenBytes(bytes: ByteArray)
    fun onProgress(stage: String, percent: Int)
}

sealed class LlamaStreamEvent {
    data class Progress(val stage: String, val percent: Int) : LlamaStreamEvent()
    data class Token(val text: String) : LlamaStreamEvent()
}

data class PromptTurn(
    val role: String, // "system", "user", "assistant"
    val content: String
)

/**
 * Thread-safe Kotlin bridge over native llama.cpp JNI:
 * - Zero-copy mmap GGUF loading
 * - Auto big.LITTLE CPU core detection & optimal decode/prefill split
 * - 8K+ context with Q8_0 KV cache & prefix reuse
 * - Native GGUF chat template formatting (Qwen3 / Qwen2.5 / Gemma / Llama)
 * - Hot-swappable Subject SVD/LoRA GGUF adapters
 */
class LlamaEngine {

    private var nativeLibraryReady = false
    private var initError: String? = null

    @Volatile
    var loadedModelPath: String? = null
        private set

    @Volatile
    var activeAdapterPath: String? = null
        private set

    init {
        nativeLibraryReady = runCatching {
            System.loadLibrary("axiom_llama")
            val compiled = nativeIsCompiledWithLlama()
            if (!compiled) {
                initError = "libaxiom_llama.so loaded, but AXIOM_HAS_LLAMA was false at compile time."
                AxiomLogger.w("LlamaEngine", initError!!)
            } else {
                val topo = runCatching { nativeGetCpuTopologySummary() }.getOrDefault("Unknown CPU")
                AxiomLogger.v("LlamaEngine", "Native llama.cpp JNI ready · $topo")
            }
            compiled
        }.getOrElse { err ->
            initError = "Failed to load libaxiom_llama.so: ${err.message}"
            AxiomLogger.e("LlamaEngine", "Native library load failed", err.stackTraceToString().take(600))
            false
        }
    }

    val isNativeEngineAvailable: Boolean
        get() = nativeLibraryReady

    val isModelLoaded: Boolean
        get() = loadedModelPath != null

    fun cpuTopologySummary(): String {
        if (!nativeLibraryReady) return "Native engine unavailable"
        return runCatching { nativeGetCpuTopologySummary() }.getOrDefault("Unknown CPU")
    }

    fun recommendedDecodeThreads(): Int {
        if (!nativeLibraryReady) return 2
        return runCatching { nativeGetRecommendedDecodeThreads() }.getOrDefault(2).coerceIn(1, 6)
    }

    fun lastError(): String {
        if (!nativeLibraryReady) return initError ?: "Native engine unavailable."
        return runCatching { nativeGetLastError() }.getOrDefault("")
    }

    suspend fun loadModel(modelPath: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!nativeLibraryReady) {
            val msg = initError ?: "Native llama.cpp engine was not bundled in this build."
            AxiomLogger.e("LlamaEngine", msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val file = File(modelPath)
        if (!file.exists() || !file.canRead()) {
            val msg = "Cannot read model file at $modelPath. Grant All-Files Access in Settings."
            AxiomLogger.e("LlamaEngine", msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        AxiomLogger.v("LlamaEngine", "Loading GGUF via mmap: ${file.name} (${file.length() / (1024 * 1024)} MB)")
        val t0 = System.currentTimeMillis()
        val ok = nativeLoadModel(modelPath)
        val dt = System.currentTimeMillis() - t0
        if (ok) {
            loadedModelPath = modelPath
            activeAdapterPath = null
            AxiomLogger.v("LlamaEngine", "Loaded ${file.name} in ${dt}ms")
            Result.success(Unit)
        } else {
            loadedModelPath = null
            activeAdapterPath = null
            val nativeErr = lastError().ifBlank { "llama.cpp failed to load ${file.name}." }
            AxiomLogger.e("LlamaEngine", "Model load failed in ${dt}ms", nativeErr)
            Result.failure(IllegalStateException(nativeErr))
        }
    }

    suspend fun setSubjectAdapter(adapterPath: String?, scale: Float = 1.0f): Result<Unit> = withContext(Dispatchers.IO) {
        if (!nativeLibraryReady || loadedModelPath == null) {
            return@withContext Result.failure(IllegalStateException("Load the base GGUF model first."))
        }
        if (adapterPath.isNullOrBlank()) {
            nativeClearSubjectAdapter()
            activeAdapterPath = null
            AxiomLogger.v("LlamaEngine", "Cleared active subject adapter (using base model).")
            return@withContext Result.success(Unit)
        }
        val file = File(adapterPath)
        if (!file.exists() || !file.canRead()) {
            val msg = "Cannot read subject adapter at $adapterPath"
            AxiomLogger.w("LlamaEngine", msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val ok = nativeSetSubjectAdapter(adapterPath, scale.coerceIn(0.1f, 2.0f))
        if (ok) {
            activeAdapterPath = adapterPath
            AxiomLogger.v("LlamaEngine", "Applied subject adapter ${file.name} (scale=$scale)")
            Result.success(Unit)
        } else {
            val err = lastError().ifBlank { "Failed to apply subject adapter ${file.name}" }
            AxiomLogger.e("LlamaEngine", err)
            Result.failure(IllegalStateException(err))
        }
    }

    suspend fun unloadModel() = withContext(Dispatchers.IO) {
        if (nativeLibraryReady) {
            nativeUnloadModel()
        }
        loadedModelPath = null
        activeAdapterPath = null
        AxiomLogger.v("LlamaEngine", "Unloaded GGUF model and adapters from memory.")
    }

    fun stopGeneration() {
        if (nativeLibraryReady) {
            nativeStopGeneration()
            AxiomLogger.v("LlamaEngine", "Stop generation requested.")
        }
    }

    fun generateChatStream(
        turns: List<PromptTurn>,
        nCtx: Int,
        nThreads: Int,
        maxTokens: Int,
        temperature: Float,
        disableThinking: Boolean = false
    ): Flow<LlamaStreamEvent> = callbackFlow {
        if (!nativeLibraryReady || loadedModelPath == null) {
            val msg = "No on-device GGUF model is currently loaded."
            AxiomLogger.e("LlamaEngine", msg)
            close(IllegalStateException(msg))
            return@callbackFlow
        }

        val roles = turns.map { it.role }.toTypedArray()
        val contents = turns.map { it.content }.toTypedArray()
        val totalChars = contents.sumOf { it.length }
        AxiomLogger.v(
            "LlamaEngine",
            "Starting local chat generation",
            "turns=${turns.size}, chars=$totalChars, nCtx=$nCtx, threads=${if (nThreads <= 0) "AUTO" else nThreads}, maxTokens=${if (maxTokens <= 0) "UNRESTRICTED" else maxTokens}, noThink=$disableThinking"
        )

        val pendingBytes = ByteArrayOutputStream()
        val startMs = System.currentTimeMillis()
        var tokenCount = 0

        val callback = object : TokenCallback {
            override fun onTokenBytes(bytes: ByteArray) {
                tokenCount++
                pendingBytes.write(bytes)
                val current = pendingBytes.toByteArray()
                val text = String(current, Charsets.UTF_8)
                if (!text.endsWith('\uFFFD') || current.size >= 4) {
                    pendingBytes.reset()
                    trySend(LlamaStreamEvent.Token(text))
                }
            }

            override fun onProgress(stage: String, percent: Int) {
                trySend(LlamaStreamEvent.Progress(stage, percent))
            }
        }

        val ok = nativeGenerateChat(roles, contents, nCtx, nThreads, maxTokens, temperature, disableThinking, callback)
        if (pendingBytes.size() > 0) {
            trySend(LlamaStreamEvent.Token(String(pendingBytes.toByteArray(), Charsets.UTF_8)))
        }
        val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val tps = (tokenCount * 1000.0) / elapsedMs

        if (!ok) {
            val err = lastError().ifBlank { "On-device generation failed." }
            AxiomLogger.e("LlamaEngine", "Generation failed after ${elapsedMs}ms", err)
            close(IllegalStateException(err))
        } else {
            AxiomLogger.v(
                "LlamaEngine",
                "Generation finished: $tokenCount chunks in ${elapsedMs}ms (${String.format("%.1f", tps)} tok/s)"
            )
            close()
        }

        awaitClose {
            nativeStopGeneration()
        }
    }.flowOn(Dispatchers.IO)

    private external fun nativeIsCompiledWithLlama(): Boolean
    private external fun nativeGetLastError(): String
    private external fun nativeGetCpuTopologySummary(): String
    private external fun nativeGetRecommendedDecodeThreads(): Int
    private external fun nativeLoadModel(modelPath: String): Boolean
    private external fun nativeSetSubjectAdapter(adapterPath: String, scale: Float): Boolean
    private external fun nativeClearSubjectAdapter()
    private external fun nativeUnloadModel()
    private external fun nativeStopGeneration()
    private external fun nativeGenerateChat(
        roles: Array<String>,
        contents: Array<String>,
        nCtx: Int,
        nThreads: Int,
        maxTokens: Int,
        temperature: Float,
        disableThinking: Boolean,
        callback: TokenCallback
    ): Boolean
    private external fun nativeGenerate(
        prompt: String,
        nCtx: Int,
        nThreads: Int,
        maxTokens: Int,
        temperature: Float,
        callback: TokenCallback
    ): Boolean
}
