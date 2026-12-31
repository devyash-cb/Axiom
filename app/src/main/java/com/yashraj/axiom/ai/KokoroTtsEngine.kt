package com.yashraj.axiom.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.documentfile.provider.DocumentFile
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.yashraj.axiom.data.AxiomLogger
import com.yashraj.axiom.data.KokoroModelEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Dynamic On-Device Kokoro TTS Engine (powered by sherpa-onnx + AudioTrack)
 * with live mid-speech model/voice/speed switching, app-triggered auto-pause,
 * and automatic Android TextToSpeech fallback when no Kokoro model is imported.
 */
class KokoroTtsEngine(private val context: Context) {

    companion object {
        const val ANDROID_FALLBACK_ID = "android-tts"

        // Official Kokoro v1.0 speaker table (sherpa-onnx kokoro-multi-lang-v1_0: IDs 0..53)
        val KOKORO_V1_VOICES: List<String> = listOf(
            // 0..10: American English Female (11)
            "af_alloy", "af_aoede", "af_bella", "af_heart", "af_jessica",
            "af_kore", "af_nicole", "af_nova", "af_river", "af_sarah", "af_sky",
            // 11..19: American English Male (9)
            "am_adam", "am_echo", "am_eric", "am_fenrir", "am_liam",
            "am_michael", "am_onyx", "am_puck", "am_santa",
            // 20..23: British English Female (4)
            "bf_alice", "bf_emma", "bf_isabella", "bf_lily",
            // 24..27: British English Male (4)
            "bm_daniel", "bm_fable", "bm_george", "bm_lewis",
            // 28..29: Spanish (ef_dora, em_alex; em_santa at 53 in updated table)
            "ef_dora", "em_alex",
            // 30: French (1)
            "ff_siwis",
            // 31..34: Hindi (2F, 2M)
            "hf_alpha", "hf_beta", "hm_omega", "hm_psi",
            // 35..36: Italian (1F, 1M)
            "if_sara", "im_nicola",
            // 37..41: Japanese (4F, 1M)
            "jf_alpha", "jf_gongitsune", "jf_nezumi", "jf_tebukuro", "jm_kumo",
            // 42..44: Brazilian Portuguese (1F, 2M)
            "pf_dora", "pm_alex", "pm_santa",
            // 45..52: Mandarin Chinese (4F, 4M)
            "zf_xiaobei", "zf_xiaoni", "zf_xiaoxiao", "zf_xiaoyi",
            "zm_yunjian", "zm_yunxi", "zm_yunxia", "zm_yunyang",
            // 53: Spanish Male Santa
            "em_santa"
        )

        // Kokoro v0.19 English-only speaker table (IDs 0..10)
        val KOKORO_EN_V019_VOICES: List<String> = listOf(
            "af_bella", "af_nicole", "af_sarah", "af_sky",
            "am_adam", "am_michael",
            "bf_emma", "bf_isabella",
            "bm_george", "bm_lewis",
            "af"
        )
    }

    private data class SentenceChunk(
        val text: String,
        val startChar: Int,
        val length: Int
    )

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "AxiomKokoroTts").apply { isDaemon = true }
    }

    private val taskSeq = AtomicInteger(0)

    @Volatile private var registeredModels: List<KokoroModelEntry> = emptyList()
    @Volatile private var defaultModelId: String? = null
    @Volatile private var activeModelId: String = ANDROID_FALLBACK_ID
    @Volatile private var activeVoice: String = "af_heart"
    @Volatile private var activeSpeed: Float = 1.0f
    @Volatile private var activeLang: String = "en-us"

    @Volatile private var currentState: String = "idle" // idle, speaking, paused
    @Volatile private var currentCueId: String = ""
    @Volatile private var currentFullText: String = ""
    @Volatile private var currentChunks: List<SentenceChunk> = emptyList()
    @Volatile private var currentChunkIdx: Int = 0
    @Volatile private var currentCharIndex: Int = 0

    @Volatile private var isPaused: Boolean = false
    @Volatile private var stopRequested: Boolean = false
    @Volatile private var configChangedMidSpeech: Boolean = false

    @Volatile private var eventListener: ((String) -> Unit)? = null

    private var loadedModelId: String? = null
    private var offlineTts: OfflineTts? = null
    private var activeTrack: AudioTrack? = null

    private var androidTts: TextToSpeech? = null
    @Volatile private var androidTtsReady: Boolean = false

    fun setEventListener(listener: ((String) -> Unit)?) {
        eventListener = listener
    }

    fun syncSettings(
        models: List<KokoroModelEntry>,
        defaultModel: String?,
        defaultVoice: String,
        defaultSpeed: Float
    ) {
        registeredModels = models
        defaultModelId = defaultModel
        if (currentState == "idle") {
            activeModelId = resolveModelId(defaultModel)
            activeVoice = defaultVoice.ifBlank { "af_heart" }
            activeSpeed = defaultSpeed.coerceIn(0.5f, 2.5f)
        }
    }

    /**
     * Copies an extracted Kokoro model folder selected via SAF into internal storage
     * so native sherpa-onnx C++ can open model.onnx/voices.bin/tokens.txt/espeak-ng-data directly.
     */
    fun importModelFolder(treeUri: Uri): KokoroModelEntry? {
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        val folderName = (rootDoc.name ?: "kokoro_model").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val baseDir = File(context.filesDir, "kokoro_models")
        baseDir.mkdirs()
        val targetDir = File(baseDir, folderName)
        if (targetDir.exists()) targetDir.deleteRecursively()
        targetDir.mkdirs()

        val copiedBytes = copyDocumentTree(rootDoc, targetDir)
        val modelFile = findOnnxModelFile(targetDir)
        val voicesFile = File(targetDir, "voices.bin")
        val tokensFile = File(targetDir, "tokens.txt")

        if (modelFile == null || !voicesFile.exists() || !tokensFile.exists()) {
            AxiomLogger.e(
                "KokoroTTS",
                "Invalid Kokoro folder '$folderName' — needs model(.int8).onnx, voices.bin & tokens.txt"
            )
            targetDir.deleteRecursively()
            return null
        }

        AxiomLogger.v(
            "KokoroTTS",
            "Imported Kokoro model '$folderName' (${modelFile.name}, ${copiedBytes / (1024 * 1024)} MB)"
        )
        return KokoroModelEntry(
            id = folderName,
            displayName = folderName,
            dirPath = targetDir.absolutePath,
            modelFile = modelFile.name,
            sizeBytes = copiedBytes
        )
    }

    fun deleteModelFiles(entry: KokoroModelEntry) {
        if (loadedModelId == entry.id) {
            releaseLoadedKokoro()
        }
        runCatching { File(entry.dirPath).deleteRecursively() }
    }

    fun listModelsJson(): String {
        val arr = JSONArray()
        registeredModels.forEach { m ->
            arr.put(m.id)
        }
        arr.put(ANDROID_FALLBACK_ID)
        return arr.toString()
    }

    fun listVoicesJson(modelId: String?): String {
        val target = resolveModelId(modelId)
        val voices = when {
            target == ANDROID_FALLBACK_ID -> listOf("system_default")
            target.contains("v0_19", ignoreCase = true) -> KOKORO_EN_V019_VOICES
            else -> KOKORO_V1_VOICES
        }
        val arr = JSONArray()
        voices.forEach { arr.put(it) }
        return arr.toString()
    }

    fun getStateJson(): String {
        return JSONObject().apply {
            put("state", currentState)
            put("cueId", currentCueId)
            put("model", activeModelId)
            put("voice", activeVoice)
            put("speed", activeSpeed.toDouble())
            put("lang", activeLang)
            put("charIndex", currentCharIndex)
        }.toString()
    }

    fun speak(cueId: String, text: String, configJson: String?) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return

        applyConfigJson(configJson)
        val chunks = splitIntoSentences(cleanText)
        if (chunks.isEmpty()) return

        val resumeChar = runCatching {
            if (!configJson.isNullOrBlank()) JSONObject(configJson).optInt("resumeFromChar", 0) else 0
        }.getOrDefault(0)

        val startIdx = if (resumeChar > 0) {
            chunks.indexOfFirst { it.startChar + it.length > resumeChar }.coerceAtLeast(0)
        } else 0

        stopCurrentAudioOnly()
        currentCueId = cueId
        currentFullText = cleanText
        currentChunks = chunks
        currentChunkIdx = startIdx
        currentCharIndex = chunks[startIdx].startChar
        isPaused = false
        stopRequested = false
        configChangedMidSpeech = false
        currentState = "speaking"

        val seq = taskSeq.incrementAndGet()
        worker.execute { runPlaybackLoop(seq) }
    }

    /**
     * Live mid-speech or between-cue config update (model, voice, speed, lang).
     * If currently speaking, interrupts active audio and seamlessly continues from
     * the current sentence with the newly selected model/voice/speed.
     */
    fun updateConfig(configJson: String?) {
        if (configJson.isNullOrBlank()) return
        val wasSpeaking = currentState == "speaking" && !isPaused
        applyConfigJson(configJson)

        if (wasSpeaking && currentChunks.isNotEmpty()) {
            configChangedMidSpeech = true
            stopCurrentAudioOnly()
            val seq = taskSeq.incrementAndGet()
            worker.execute { runPlaybackLoop(seq) }
        }
    }

    fun pause() {
        pauseInternal(reason = null)
    }

    fun pauseForApp(reason: String) {
        pauseInternal(reason = reason)
    }

    private fun pauseInternal(reason: String?) {
        if (currentState != "speaking") return
        isPaused = true
        currentState = "paused"
        runCatching { activeTrack?.pause() }
        runCatching { androidTts?.stop() }
        emitEvent("paused", reason = reason)
    }

    fun resume() {
        if (currentState != "paused" || currentChunks.isEmpty()) return
        isPaused = false
        stopRequested = false
        currentState = "speaking"
        emitEvent("resumed")

        val track = activeTrack
        if (track != null && track.playState == AudioTrack.PLAYSTATE_PAUSED) {
            runCatching { track.play() }
        } else {
            val seq = taskSeq.incrementAndGet()
            worker.execute { runPlaybackLoop(seq) }
        }
    }

    fun stop() {
        taskSeq.incrementAndGet()
        stopRequested = true
        isPaused = false
        currentState = "idle"
        stopCurrentAudioOnly()
        emitEvent("stopped")
    }

    fun release() {
        stop()
        releaseLoadedKokoro()
        runCatching { androidTts?.shutdown() }
        androidTts = null
        worker.shutdownNow()
    }

    private fun applyConfigJson(configJson: String?) {
        if (configJson.isNullOrBlank()) return
        runCatching {
            val obj = JSONObject(configJson)
            if (obj.has("model") && !obj.isNull("model")) {
                val requested = obj.optString("model", "").trim()
                if (requested.isNotEmpty()) {
                    activeModelId = resolveModelId(requested)
                }
            }
            if (obj.has("voice") && !obj.isNull("voice")) {
                val v = obj.optString("voice", "").trim()
                if (v.isNotEmpty()) activeVoice = v
            }
            if (obj.has("speed") && !obj.isNull("speed")) {
                val sp = obj.optDouble("speed", activeSpeed.toDouble()).toFloat()
                if (sp in 0.4f..3.0f) activeSpeed = sp
            }
            if (obj.has("lang") && !obj.isNull("lang")) {
                val lg = obj.optString("lang", "").trim()
                if (lg.isNotEmpty()) activeLang = lg
            }
        }
    }

    private fun resolveModelId(requested: String?): String {
        if (requested.equals(ANDROID_FALLBACK_ID, ignoreCase = true)) return ANDROID_FALLBACK_ID
        val models = registeredModels
        if (models.isEmpty()) return ANDROID_FALLBACK_ID
        if (!requested.isNullOrBlank()) {
            models.firstOrNull { it.id.equals(requested, ignoreCase = true) }?.let { return it.id }
            models.firstOrNull { it.id.contains(requested, ignoreCase = true) }?.let { return it.id }
        }
        val def = defaultModelId
        if (!def.isNullOrBlank()) {
            models.firstOrNull { it.id.equals(def, ignoreCase = true) }?.let { return it.id }
        }
        return models.first().id
    }

    private fun runPlaybackLoop(seq: Int) {
        if (seq != taskSeq.get() || stopRequested) return

        val modelEntry = registeredModels.firstOrNull { it.id == activeModelId }
        if (modelEntry == null || activeModelId == ANDROID_FALLBACK_ID) {
            runAndroidTtsFallback(seq)
            return
        }

        val tts = ensureKokoroLoaded(modelEntry)
        if (tts == null) {
            AxiomLogger.w("KokoroTTS", "Falling back to Android TTS because Kokoro failed to load")
            runAndroidTtsFallback(seq)
            return
        }

        emitEvent("started")
        val sampleRate = runCatching { tts.sampleRate() }.getOrDefault(24000).coerceIn(16000, 48000)

        while (currentChunkIdx < currentChunks.size) {
            if (seq != taskSeq.get() || stopRequested) return
            while (isPaused && !stopRequested && seq == taskSeq.get()) {
                try { Thread.sleep(60) } catch (_: InterruptedException) { return }
            }
            if (seq != taskSeq.get() || stopRequested) return

            val chunk = currentChunks[currentChunkIdx]
            currentCharIndex = chunk.startChar
            emitEvent("sentence", charIndex = chunk.startChar, charLength = chunk.length)

            val sid = resolveSpeakerId(activeVoice, modelEntry.id, runCatching { tts.numSpeakers() }.getOrDefault(54))
            val audio = runCatching {
                tts.generate(text = chunk.text, sid = sid, speed = activeSpeed)
            }.onFailure { err ->
                AxiomLogger.e("KokoroTTS", "Synthesis failed on chunk $currentChunkIdx", err.message)
                emitEvent("error", errorMsg = err.message ?: "Synthesis error")
            }.getOrNull() ?: return

            if (seq != taskSeq.get() || stopRequested) return
            playFloatPcmBlocking(audio.samples, audio.sampleRate.takeIf { it > 0 } ?: sampleRate, seq)
            if (seq != taskSeq.get() || stopRequested) return

            currentChunkIdx++
        }

        if (seq == taskSeq.get() && !stopRequested && !isPaused) {
            currentState = "idle"
            emitEvent("ended")
        }
    }

    private fun playFloatPcmBlocking(samples: FloatArray, sampleRate: Int, seq: Int) {
        if (samples.isEmpty()) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeTrack = track
        track.play()

        val blockSize = 2048
        var offset = 0
        try {
            while (offset < samples.size) {
                if (seq != taskSeq.get() || stopRequested) break
                while (isPaused && !stopRequested && seq == taskSeq.get()) {
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                }
                if (seq != taskSeq.get() || stopRequested) break
                val count = minOf(blockSize, samples.size - offset)
                val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                offset += written
            }
            if (seq == taskSeq.get() && !stopRequested) {
                track.stop()
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { track.release() }
            if (activeTrack === track) activeTrack = null
        }
    }

    private fun ensureKokoroLoaded(entry: KokoroModelEntry): OfflineTts? {
        if (loadedModelId == entry.id && offlineTts != null) return offlineTts
        releaseLoadedKokoro()

        val dir = File(entry.dirPath)
        val modelPath = File(dir, entry.modelFile).absolutePath
        val voicesPath = File(dir, "voices.bin").absolutePath
        val tokensPath = File(dir, "tokens.txt").absolutePath
        val dataDir = File(dir, "espeak-ng-data").let { if (it.exists()) it.absolutePath else "" }
        val dictDir = File(dir, "dict").let { if (it.exists()) it.absolutePath else "" }

        val lexicons = listOf("lexicon-us-en.txt", "lexicon-gb-en.txt", "lexicon-zh.txt")
            .map { File(dir, it) }
            .filter { it.exists() }
            .joinToString(",") { it.absolutePath }

        val ruleFsts = listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
            .map { File(dir, it) }
            .filter { it.exists() }
            .joinToString(",") { it.absolutePath }

        val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)

        return runCatching {
            val kokoroCfg = OfflineTtsKokoroModelConfig(
                model = modelPath,
                voices = voicesPath,
                tokens = tokensPath,
                dataDir = dataDir,
                dictDir = dictDir,
                lexicon = lexicons
            )
            val modelCfg = OfflineTtsModelConfig(
                kokoro = kokoroCfg,
                numThreads = threads,
                debug = false,
                provider = "cpu"
            )
            val cfg = OfflineTtsConfig(
                model = modelCfg,
                ruleFsts = ruleFsts
            )
            val created = OfflineTts(assetManager = null, config = cfg)
            offlineTts = created
            loadedModelId = entry.id
            AxiomLogger.v("KokoroTTS", "Loaded Kokoro model '${entry.id}' (${created.numSpeakers()} voices, ${created.sampleRate()} Hz)")
            created
        }.onFailure { err ->
            AxiomLogger.e("KokoroTTS", "Failed loading Kokoro model '${entry.id}'", err.message)
        }.getOrNull()
    }

    private fun releaseLoadedKokoro() {
        runCatching { offlineTts?.release() }
        offlineTts = null
        loadedModelId = null
    }

    private fun resolveSpeakerId(voice: String, modelId: String, numSpeakers: Int): Int {
        voice.toIntOrNull()?.let { id ->
            return id.coerceIn(0, (numSpeakers - 1).coerceAtLeast(0))
        }
        val list = if (modelId.contains("v0_19", ignoreCase = true)) KOKORO_EN_V019_VOICES else KOKORO_V1_VOICES
        val idx = list.indexOfFirst { it.equals(voice, ignoreCase = true) }
        val resolved = if (idx >= 0) idx else 3 // default af_heart
        return resolved.coerceIn(0, (numSpeakers - 1).coerceAtLeast(0))
    }

    private fun runAndroidTtsFallback(seq: Int) {
        ensureAndroidTtsInitialized()
        var waitMs = 0
        while (!androidTtsReady && waitMs < 2500) {
            try { Thread.sleep(50) } catch (_: InterruptedException) { return }
            waitMs += 50
        }
        val tts = androidTts ?: return
        if (seq != taskSeq.get() || stopRequested) return

        tts.setSpeechRate(activeSpeed.coerceIn(0.5f, 2.5f))
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (seq == taskSeq.get()) emitEvent("started")
            }
            override fun onDone(utteranceId: String?) {
                if (seq == taskSeq.get() && !isPaused && !stopRequested) {
                    currentState = "idle"
                    emitEvent("ended")
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (seq == taskSeq.get()) {
                    currentState = "idle"
                    emitEvent("error", errorMsg = "Android TTS error")
                }
            }
        })

        val remaining = currentChunks.drop(currentChunkIdx).joinToString(" ") { it.text }
        val params = Bundle()
        tts.speak(remaining, TextToSpeech.QUEUE_FLUSH, params, "axiom_cue_$seq")
    }

    private fun ensureAndroidTtsInitialized() {
        if (androidTts != null) return
        androidTts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                androidTts?.language = Locale.US
                androidTtsReady = true
            }
        }
    }

    private fun stopCurrentAudioOnly() {
        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        runCatching { androidTts?.stop() }
    }

    private fun emitEvent(
        type: String,
        charIndex: Int = currentCharIndex,
        charLength: Int = 0,
        reason: String? = null,
        errorMsg: String? = null
    ) {
        val payload = JSONObject().apply {
            put("type", type)
            put("cueId", currentCueId)
            put("charIndex", charIndex)
            put("charLength", charLength)
            put("model", activeModelId)
            put("voice", activeVoice)
            put("speed", activeSpeed.toDouble())
            if (reason != null) put("reason", reason)
            if (errorMsg != null) put("error", errorMsg)
        }.toString()
        eventListener?.invoke(payload)
    }

    private fun splitIntoSentences(text: String): List<SentenceChunk> {
        val out = mutableListOf<SentenceChunk>()
        val regex = Regex("[^.!?\\n]+[.!?\\n]*")
        for (m in regex.findAll(text)) {
            val s = m.value.trim()
            if (s.isNotEmpty()) {
                out += SentenceChunk(text = s, startChar = m.range.first, length = s.length)
            }
        }
        if (out.isEmpty() && text.isNotBlank()) {
            out += SentenceChunk(text = text.trim(), startChar = 0, length = text.trim().length)
        }
        return out
    }

    private fun copyDocumentTree(src: DocumentFile, destDir: File): Long {
        var total = 0L
        for (child in src.listFiles()) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                val sub = File(destDir, name)
                sub.mkdirs()
                total += copyDocumentTree(child, sub)
            } else if (child.isFile) {
                val outFile = File(destDir, name)
                runCatching {
                    context.contentResolver.openInputStream(child.uri)?.use { inp ->
                        outFile.outputStream().use { out ->
                            total += inp.copyTo(out)
                        }
                    }
                }
            }
        }
        return total
    }

    private fun findOnnxModelFile(dir: File): File? {
        val preferred = listOf("model.int8.onnx", "model.onnx")
        preferred.forEach { name ->
            val f = File(dir, name)
            if (f.exists() && f.isFile) return f
        }
        return dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".onnx", ignoreCase = true) }
    }
}
