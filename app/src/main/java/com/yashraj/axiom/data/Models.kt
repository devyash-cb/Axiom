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
    FAST("fast", "Fast", "Ultra-quick concise answer"),
    THOROUGH("thorough", "Thorough", "Deep step-by-step JEE breakdown"),
    AUTO("auto", "Auto", "Instant fast reply, then thorough follow-up in background");

    companion object {
        fun fromId(id: String?): AiResponseMode = entries.firstOrNull { it.id == id } ?: AUTO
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

data class ChapterItem(
    val id: String,
    val subject: String,
    val title: String,
    val subtitle: String,
    val zipSourceId: String?,
    val entryPath: String,
    val sourceLabel: String,
    val lastMode: StartMode? = null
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
    val score: Double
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
    val isBackgroundThoroughPending: Boolean = false,
    val hasImageAttachment: Boolean = false
)

data class AppSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val showStarterChapters: Boolean = true,
    val modelFolderUri: String? = null,
    val modelFolderPath: String? = null,
    val selectedModelPath: String? = null,
    val selectedModelName: String? = null,
    val zipSources: List<ZipSource> = emptyList(),
    val ragSources: List<RagSource> = emptyList(),
    val nThreads: Int = 4,
    val nCtx: Int = 2048,
    val temperature: Float = 0.45f,
    val maxTokens: Int = 512,
    val ragTopK: Int = 4,
    val chapterLastModes: Map<String, String> = emptyMap(),
    val geminiApiKey: String = "",
    val apiModelId: String = "gemma-4-31b-it",
    val preferApiWhenOnline: Boolean = true,
    val aiResponseMode: AiResponseMode = AiResponseMode.AUTO
)
