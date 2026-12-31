package com.yashraj.axiom.data

enum class StartMode(
    val id: String,
    val title: String,
    val subtitle: String,
    val badgeLabel: String
) {
    ALL_OVER(
        id = "all_over",
        title = "All Over",
        subtitle = "Fresh start from line one — full walkthrough, derivations & exercises.",
        badgeLabel = "All Over"
    ),
    REVISE_COMPLETELY(
        id = "revise_completely",
        title = "Revise Completely",
        subtitle = "Full-chapter sweep — review every concept, formula & solved example.",
        badgeLabel = "Full Revision"
    ),
    SMART_FOCUS(
        id = "smart_focus",
        title = "Smart Focus",
        subtitle = "High-yield sprint — target weak spots, key traps & marked doubts.",
        badgeLabel = "Smart Focus"
    );

    companion object {
        fun fromId(id: String?): StartMode = entries.firstOrNull { it.id == id } ?: ALL_OVER
    }
}

enum class AiResponseMode(
    val id: String,
    val label: String,
    val subtitle: String
) {
    FAST("fast", "Fast", "Ultra-quick concise answer (fast.md RAG)"),
    THOROUGH("thorough", "Thorough", "Deep step-by-step JEE breakdown (depth.md RAG)"),
    AUTO("auto", "Auto", "Instant fast reply, then thorough follow-up in background");

    companion object {
        fun fromId(id: String?): AiResponseMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class AiTargetModel(
    val id: String,
    val shortLabel: String,
    val description: String
) {
    AUTO("auto", "Auto", "Hybrid: Online + 503 failover + Offline"),
    OFFLINE("offline", "Offline", "On-device GGUF (Qwen3-1.7B + Subject SVD)"),
    ONLINE_PRIMARY("online_primary", "31B Cloud", "Force Primary Online Model (Gemma 4 31B)"),
    ONLINE_FALLBACK("online_fallback", "26B Cloud", "Force Fast Online Model (Gemma 4 26B MoE)");

    companion object {
        fun fromId(id: String?): AiTargetModel = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class SubjectAdapterMode(
    val id: String,
    val label: String
) {
    AUTO("auto", "Auto (By Chapter)"),
    CHEMISTRY("chemistry", "Chemistry"),
    PHYSICS("physics", "Physics"),
    MATHEMATICS("mathematics", "Mathematics"),
    NONE("none", "Base Only");

    companion object {
        fun fromId(id: String?): SubjectAdapterMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class AppThemeMode(val id: String, val label: String) {
    DARK("dark", "Dark"),
    LIGHT("light", "Light"),
    SYSTEM("system", "System");

    companion object {
        fun fromId(id: String?): AppThemeMode = entries.firstOrNull { it.id == id } ?: DARK
    }
}

data class ZipSource(
    val id: String,
    val uriString: String,
    val displayName: String,
    val resolvedPath: String? = null
)

data class RagSource(
    val id: String,
    val uriString: String,
    val displayName: String,
    val isFolder: Boolean = false
)

data class ChapterRagDocument(
    val tier: String, // "fast", "depth", "general"
    val sourceName: String,
    val markdownContent: String
)

data class ChapterItem(
    val id: String,
    val subject: String,
    val title: String,
    val subtitle: String,
    val zipSourceId: String?,
    val entryPath: String,
    val sourceLabel: String,
    val lastMode: StartMode? = null,
    val branch: String = "",
    val ragFastPaths: List<String> = emptyList(),
    val ragDepthPaths: List<String> = emptyList(),
    val ragExtraPaths: List<String> = emptyList(),
    val sqliteDbPath: String? = null,
    val questionsPath: String? = null
)

data class ModelFileEntry(
    val name: String,
    val absolutePath: String,
    val sizeBytes: Long
) {
    val sizeFormatted: String
        get() {
            val gb = sizeBytes / (1024.0 * 1024.0 * 1024.0)
            if (gb >= 1.0) return String.format("%.2f GB", gb)
            val mb = sizeBytes / (1024.0 * 1024.0)
            return String.format("%.1f MB", mb)
        }
}

data class RagChunk(
    val id: String,
    val sourceName: String,
    val text: String,
    val tokens: Map<String, Int>,
    val length: Int
)

data class RagHit(
    val sourceName: String,
    val snippet: String,
    val score: Double,
    val tier: String = "general",
    val headingPath: String = ""
)

data class PageMetadata(
    val topic: String = "",
    val subtopic: String = ""
)

data class CircledSelection(
    val extractedText: String,
    val pngBytes: ByteArray?
)

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val content: String,
    val ragHits: List<RagHit> = emptyList(),
    val isStreaming: Boolean = false,
    val modeBadge: String? = null,
    val engineBadge: String? = null,
    val statusNote: String? = null,
    val devErrorDetail: String? = null,
    val isBackgroundThoroughPending: Boolean = false,
    val hasImageAttachment: Boolean = false
)

data class AiChatSession(
    val id: String,
    val chapterId: String,
    val chapterTitle: String,
    val subject: String,
    val topicLabel: String = "",
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val messages: List<ChatMessage>
)

// ---- Analytics & Practice Session Tracking ----

enum class AttemptClass(
    val label: String,
    val description: String,
    val isPositive: Boolean
) {
    PERFECT("Perfect Attempt", "Correct within ideal time", true),
    SLOW_WIN("Slow Win", "Correct, but took >1.5x ideal time", true),
    LUCKY_GUESS("Lucky / Fast Guess", "Correct in <25% ideal time on medium/tough", true),
    RUSHED_MISTAKE("Rushed Mistake", "Wrong in <40% ideal time on easy/trap", false),
    CONFUSED("Confused Attempt", "Wrong after spending 1.0x–1.8x ideal time", false),
    WASTED_TIME_SINK("Wasted Attempt", "Wrong or skipped after >1.8x ideal time", false),
    SMART_SKIP("Smart Skip", "Skipped early (<35% ideal) on tough/lengthy", true),
    KNOWLEDGE_GAP("Knowledge Gap", "Skipped quickly on easy/memory question", false),
    UNREVIEWED_ERROR("Unreviewed Error", "Wrong/skipped with <5s solution review", false),
    SOLID("Solid Attempt", "Correct within 1.0x–1.5x ideal time", true),
    STANDARD_MISS("Standard Miss", "Wrong or skipped within normal time", false)
}

data class QuestionAttemptRecord(
    val questionId: String,
    val chapterId: String,
    val topicId: String = "",
    val subtopicId: String = "",
    val subtopicName: String = "",
    val difficulty: String = "medium",
    val tags: List<String> = emptyList(),
    val idealTimeSec: Int = 60,
    val answerTimeMs: Long = 0L,
    val afterAnswerTimeMs: Long = 0L,
    val status: String = "unattempted",
    val timestampMs: Long = System.currentTimeMillis()
) {
    val answerSec: Double get() = answerTimeMs / 1000.0
    val reviewSec: Double get() = afterAnswerTimeMs / 1000.0

    fun classify(): AttemptClass {
        val ideal = idealTimeSec.coerceAtLeast(10).toDouble()
        val ratio = answerSec / ideal
        val diff = difficulty.lowercase()
        val tagSet = tags.map { it.lowercase() }.toSet()

        return when (status.lowercase()) {
            "correct" -> when {
                ratio < 0.25 && (diff in setOf("medium", "tough") || "numerical" in tagSet || "lengthy" in tagSet) -> AttemptClass.LUCKY_GUESS
                ratio <= 1.0 -> AttemptClass.PERFECT
                ratio > 1.5 -> AttemptClass.SLOW_WIN
                else -> AttemptClass.SOLID
            }
            "incorrect" -> when {
                afterAnswerTimeMs in 1..4999 -> AttemptClass.UNREVIEWED_ERROR
                ratio > 1.8 -> AttemptClass.WASTED_TIME_SINK
                ratio >= 1.0 -> AttemptClass.CONFUSED
                ratio < 0.40 && (diff == "easy" || "trap_heavy" in tagSet) -> AttemptClass.RUSHED_MISTAKE
                else -> AttemptClass.STANDARD_MISS
            }
            "skipped", "unattempted" -> when {
                ratio > 1.8 -> AttemptClass.WASTED_TIME_SINK
                ratio < 0.35 && (diff == "tough" || "lengthy" in tagSet) -> AttemptClass.SMART_SKIP
                ratio < 0.20 && (diff == "easy" || "memory_based" in tagSet) -> AttemptClass.KNOWLEDGE_GAP
                afterAnswerTimeMs in 1..4999 && status.equals("skipped", true) -> AttemptClass.UNREVIEWED_ERROR
                else -> AttemptClass.STANDARD_MISS
            }
            else -> AttemptClass.STANDARD_MISS
        }
    }
}

data class PracticeSessionRecord(
    val sessionId: String,
    val chapterId: String,
    val chapterTitle: String,
    val subject: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val correctCount: Int,
    val incorrectCount: Int,
    val skippedCount: Int,
    val unattemptedCount: Int,
    val attempts: List<QuestionAttemptRecord>
)


data class KokoroModelEntry(
    val id: String,
    val displayName: String,
    val dirPath: String,
    val modelFile: String,
    val sizeBytes: Long
) {
    val sizeFormatted: String
        get() {
            val mb = sizeBytes / (1024.0 * 1024.0)
            return String.format("%.1f MB", mb)
        }
}

data class AppSettings(
    val userName: String = "",
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val showStarterChapters: Boolean = true,
    val modelFolderUri: String? = null,
    val modelFolderPath: String? = null,
    val selectedModelPath: String? = null,
    val selectedModelName: String? = null,
    // Subject SVD / LoRA GGUF adapters for Qwen3-1.7B
    val subjectAdapterMode: SubjectAdapterMode = SubjectAdapterMode.AUTO,
    val chemistryAdapterPath: String? = null,
    val physicsAdapterPath: String? = null,
    val mathsAdapterPath: String? = null,
    val adapterScale: Float = 1.0f,
    val zipSources: List<ZipSource> = emptyList(),
    val ragSources: List<RagSource> = emptyList(),
    // 0 = Auto big.LITTLE core detection
    val nThreads: Int = 0,
    // Default 8K input+RAG context window
    val nCtx: Int = 8192,
    val temperature: Float = 0.45f,
    // 0 = Unrestricted output (stops naturally on EOS)
    val maxTokens: Int = 0,
    val ragTopK: Int = 4,
    val chapterLastModes: Map<String, String> = emptyMap(),
    val geminiApiKey: String = "",
    val apiModelId: String = "gemma-4-31b-it",
    val fallbackApiModelId: String = "gemma-4-26b-a4b-it",
    val preferApiWhenOnline: Boolean = true,
    val aiResponseMode: AiResponseMode = AiResponseMode.AUTO,
    val aiTargetModel: AiTargetModel = AiTargetModel.AUTO,
    val unloadWebViewForLocalAi: Boolean = true,
    val simulateApi503: Boolean = false,
    // Dynamic Kokoro ONNX TTS models & defaults
    val kokoroModels: List<KokoroModelEntry> = emptyList(),
    val defaultKokoroModelId: String? = null,
    val defaultKokoroVoice: String = "af_heart",
    val defaultKokoroSpeed: Float = 1.0f
) {
    val isDevMode: Boolean
        get() = userName.trim().equals("devyash", ignoreCase = true)
}
