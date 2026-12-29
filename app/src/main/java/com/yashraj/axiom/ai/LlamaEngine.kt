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

/**
 * Thread-safe Kotlin bridge over native llama.cpp JNI (zero-copy mmap from device storage).
 */
class LlamaEngine {

    private var nativeLibraryReady = false
    private var initError: String? = null

    @Volatile
    var loadedModelPath: String? = null
        private set

    init {
        nativeLibraryReady = runCatching {
            System.loadLibrary("axiom_llama")
            val compiled = nativeIsCompiledWithLlama()
            if (!compiled) {
                initError = "libaxiom_llama.so loaded, but AXIOM_HAS_LLAMA was false at compile time."
                AxiomLogger.w("LlamaEngine", initError!!)
            } else {
                AxiomLogger.v("LlamaEngine", "Native llama.cpp JNI engine ready.")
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
            AxiomLogger.v("LlamaEngine", "Loaded ${file.name} in ${dt}ms")
            Result.success(Unit)
        } else {
            loadedModelPath = null
            val nativeErr = lastError().ifBlank { "llama.cpp failed to load ${file.name}." }
            AxiomLogger.e("LlamaEngine", "Model load failed in ${dt}ms", nativeErr)
            Result.failure(IllegalStateException(nativeErr))
        }
    }

    suspend fun unloadModel() = withContext(Dispatchers.IO) {
        if (nativeLibraryReady) {
            nativeUnloadModel()
        }
        loadedModelPath = null
        AxiomLogger.v("LlamaEngine", "Unloaded GGUF model from memory.")
    }

    fun stopGeneration() {
        if (nativeLibraryReady) {
            nativeStopGeneration()
            AxiomLogger.v("LlamaEngine", "Stop generation requested.")
        }
    }

    fun generateStream(
        prompt: String,
        nCtx: Int,
        nThreads: Int,
        maxTokens: Int,
        temperature: Float
    ): Flow<LlamaStreamEvent> = callbackFlow {
        if (!nativeLibraryReady || loadedModelPath == null) {
            val msg = "No on-device GGUF model is currently loaded."
            AxiomLogger.e("LlamaEngine", msg)
            close(IllegalStateException(msg))
            return@callbackFlow
        }

        val effectiveThreads = nThreads.coerceIn(1, 8)
        AxiomLogger.v(
            "LlamaEngine",
            "Starting local generation",
            "promptChars=${prompt.length}, nCtx=$nCtx, threads=$effectiveThreads, maxTokens=$maxTokens, temp=$temperature"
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

        val ok = nativeGenerate(prompt, nCtx, effectiveThreads, maxTokens, temperature, callback)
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
    private external fun nativeLoadModel(modelPath: String): Boolean
    private external fun nativeUnloadModel()
    private external fun nativeStopGeneration()
    private external fun nativeGenerate(
        prompt: String,
        nCtx: Int,
        nThreads: Int,
        maxTokens: Int,
        temperature: Float,
        callback: TokenCallback
    ): Boolean
}
