package com.yashraj.axiom.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ln

/**
 * Two-layer 100% offline BM25 retrieval engine:
 *  1. Global RAG sources configured in Settings
 *  2. Active chapter-bundled RAG files inside the chapter ZIP's rag/ and questions/metadata.json
 */
class RagEngine(private val context: Context) {

    @Volatile
    private var globalChunks: List<RagChunk> = emptyList()

    @Volatile
    private var chapterChunks: List<RagChunk> = emptyList()

    @Volatile
    private var combinedChunks: List<RagChunk> = emptyList()

    @Volatile
    private var docFreq: Map<String, Int> = emptyMap()

    @Volatile
    private var avgDocLen: Double = 1.0

    val chunkCount: Int get() = combinedChunks.size

    private val supportedExtensions = setOf("txt", "md", "markdown", "json", "jsonl", "csv", "html", "htm")

    private val stopWords = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "are", "was", "were",
        "will", "can", "into", "about", "what", "when", "where", "which", "your", "their",
        "there", "been", "being", "than", "then", "also", "more", "some", "only", "over"
    )

    suspend fun rebuildIndex(sources: List<RagSource>): Int = withContext(Dispatchers.IO) {
        val newGlobal = mutableListOf<RagChunk>()

        for (source in sources) {
            val uri = Uri.parse(source.uriString)
            if (source.isFolder) {
                val tree = DocumentFile.fromTreeUri(context, uri)
                if (tree != null && tree.isDirectory) {
                    collectFromFolder(tree, newGlobal, depth = 0)
                }
            } else {
                val text = readTextFromUri(uri, source.displayName)
                if (!text.isNullOrBlank()) {
                    chunkAndAdd(source.displayName, text, newGlobal)
                }
            }
        }

        globalChunks = newGlobal
        recomputeStats()
        combinedChunks.size
    }

    suspend fun setChapterRagDocuments(docs: List<Pair<String, String>>): Int = withContext(Dispatchers.IO) {
        val newChapter = mutableListOf<RagChunk>()
        for ((name, text) in docs) {
            chunkAndAdd(name, text, newChapter)
        }
        chapterChunks = newChapter
        recomputeStats()
        combinedChunks.size
    }

    private fun recomputeStats() {
        val all = ArrayList<RagChunk>(globalChunks.size + chapterChunks.size).apply {
            addAll(chapterChunks)
            addAll(globalChunks)
        }
        val df = mutableMapOf<String, Int>()
        var totalLen = 0L
        for (chunk in all) {
            totalLen += chunk.length
            for (term in chunk.tokens.keys) {
                df[term] = (df[term] ?: 0) + 1
            }
        }
        combinedChunks = all
        docFreq = df
        avgDocLen = if (all.isEmpty()) 1.0 else totalLen.toDouble() / all.size
    }

    private fun collectFromFolder(dir: DocumentFile, out: MutableList<RagChunk>, depth: Int) {
        if (depth > 3 || out.size > 4000) return
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            if (child.isDirectory && !name.startsWith(".")) {
                collectFromFolder(child, out, depth + 1)
            } else if (child.isFile) {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext in supportedExtensions) {
                    val text = readTextFromUri(child.uri, name)
                    if (!text.isNullOrBlank()) {
                        chunkAndAdd(name, text, out)
                    }
                }
            }
        }
    }

    private fun readTextFromUri(uri: Uri, name: String): String? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readNBytesCompat(4 * 1024 * 1024)
                val raw = String(bytes, Charsets.UTF_8)
                if (name.endsWith(".html", true) || name.endsWith(".htm", true)) {
                    stripHtml(raw)
                } else {
                    raw
                }
            }
        }.getOrNull()
    }

    private fun java.io.InputStream.readNBytesCompat(maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun stripHtml(html: String): String {
        return html
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun chunkAndAdd(sourceName: String, text: String, out: MutableList<RagChunk>) {
        val cleaned = text.replace(Regex("\\r\\n?"), "\n").trim()
        if (cleaned.isEmpty()) return

        val chunkSize = 480
        val overlap = 80
        var start = 0
        var idx = 0
        while (start < cleaned.length && out.size < 4500) {
            val end = minOf(cleaned.length, start + chunkSize)
            val slice = cleaned.substring(start, end).trim()
            if (slice.length >= 24) {
                val tokens = tokenize(slice)
                val len = tokens.values.sum()
                if (len > 0) {
                    out += RagChunk(
                        id = "${sourceName}_$idx",
                        sourceName = sourceName,
                        text = slice,
                        tokens = tokens,
                        length = len
                    )
                    idx++
                }
            }
            if (end >= cleaned.length) break
            start = (end - overlap).coerceAtLeast(start + 1)
        }
    }

    fun search(query: String, topK: Int = 4): List<RagHit> {
        val snapshot = combinedChunks
        if (snapshot.isEmpty()) return emptyList()

        val qTokens = tokenize(query).keys
        if (qTokens.isEmpty()) return emptyList()

        val n = snapshot.size.toDouble()
        val k1 = 1.5
        val b = 0.75

        val scored = ArrayList<RagHit>()
        for (chunk in snapshot) {
            var score = 0.0
            for (term in qTokens) {
                val tf = chunk.tokens[term] ?: continue
                val df = docFreq[term] ?: 1
                val idf = ln((n - df + 0.5) / (df + 0.5) + 1.0)
                val denom = tf + k1 * (1.0 - b + b * (chunk.length / avgDocLen))
                score += idf * ((tf * (k1 + 1.0)) / denom)
            }
            if (score > 0.05) {
                scored += RagHit(
                    sourceName = chunk.sourceName,
                    snippet = chunk.text,
                    score = score
                )
            }
        }
        return scored.sortedByDescending { it.score }.take(topK)
    }

    private fun tokenize(text: String): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        val matcher = Regex("[a-zA-Z0-9]+")
        for (m in matcher.findAll(text.lowercase())) {
            val token = m.value
            if (token.length < 2 || token in stopWords) continue
            counts[token] = (counts[token] ?: 0) + 1
        }
        return counts
    }
}
