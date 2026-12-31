package com.yashraj.axiom.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.ln

/**
 * Markdown-aware SQLite RAG engine (persistent SQLite + FTS4 full-text index).
 * Parses Markdown headings (#, ##, ###) into clean semantic sections tagged by tier ("fast", "depth", "general"),
 * so Fast mode pulls fast.md sections and Thorough mode pulls depth.md sections without raw JSON noise.
 */
class SqliteRagEngine(private val context: Context) {

    private val dbHelper = RagDbHelper(context)

    private val stopWords = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "are", "was", "were",
        "will", "can", "into", "about", "what", "when", "where", "which", "your", "their",
        "there", "been", "being", "than", "then", "also", "more", "some", "only", "over",
        "explain", "tell", "give", "please", "help", "does", "how", "why"
    )

    private val supportedExtensions = setOf("md", "markdown", "txt")

    data class MdSection(
        val headingPath: String,
        val title: String,
        val content: String
    )

    suspend fun indexChapterMarkdown(
        chapterId: String,
        docs: List<ChapterRagDocument>
    ): Int = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        var inserted = 0
        db.beginTransaction()
        try {
            db.delete("rag_sections", "chapter_id = ?", arrayOf(chapterId))
            db.delete("rag_fts", "chapter_id = ?", arrayOf(chapterId))

            for (doc in docs) {
                val sections = parseMarkdownSections(doc.markdownContent, doc.sourceName)
                for (sec in sections) {
                    val cv = ContentValues().apply {
                        put("chapter_id", chapterId)
                        put("tier", doc.tier.lowercase())
                        put("source_name", doc.sourceName)
                        put("heading_path", sec.headingPath)
                        put("title", sec.title)
                        put("content", sec.content)
                    }
                    val rowId = db.insert("rag_sections", null, cv)
                    if (rowId > 0) {
                        val fts = ContentValues().apply {
                            put("docid", rowId)
                            put("chapter_id", chapterId)
                            put("tier", doc.tier.lowercase())
                            put("heading_path", sec.headingPath)
                            put("title", sec.title)
                            put("content", sec.content)
                        }
                        db.insert("rag_fts", null, fts)
                        inserted++
                    }
                }
            }
            db.setTransactionSuccessful()
        } catch (err: Throwable) {
            AxiomLogger.e("SqliteRAG", "Failed indexing chapter $chapterId", err.message)
        } finally {
            db.endTransaction()
        }
        AxiomLogger.v("SqliteRAG", "Indexed $inserted Markdown section(s) into SQLite for $chapterId")
        inserted
    }

    suspend fun indexGlobalSources(sources: List<RagSource>): Int = withContext(Dispatchers.IO) {
        val docs = mutableListOf<ChapterRagDocument>()
        for (source in sources) {
            val uri = Uri.parse(source.uriString)
            if (source.isFolder) {
                val root = DocumentFile.fromTreeUri(context, uri) ?: continue
                collectFolderMarkdown(root, docs, maxFiles = 60)
            } else {
                val text = readUriText(uri) ?: continue
                val tier = inferTierFromFilename(source.displayName)
                docs += ChapterRagDocument(tier = tier, sourceName = source.displayName, markdownContent = text)
            }
        }
        indexChapterMarkdown("__global__", docs)
    }

    fun countSections(chapterId: String? = null): Int {
        val db = dbHelper.readableDatabase
        val cursor = if (chapterId == null) {
            db.rawQuery("SELECT COUNT(*) FROM rag_sections", null)
        } else {
            db.rawQuery(
                "SELECT COUNT(*) FROM rag_sections WHERE chapter_id = ? OR chapter_id = '__global__'",
                arrayOf(chapterId)
            )
        }
        return cursor.use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    fun retrieve(
        chapterId: String,
        query: String,
        preferredTier: String, // "fast" or "depth"
        activeTopic: String = "",
        activeSubtopic: String = "",
        topK: Int = 4,
        maxTotalChars: Int = 14000
    ): List<RagHit> {
        val db = dbHelper.readableDatabase
        val queryTerms = tokenize(query)
        val topicTerms = tokenize("$activeTopic $activeSubtopic")
        val allTerms = (queryTerms + topicTerms).distinct()

        // 1. Try SQLite FTS4 candidate fetch first (fast indexed lookup)
        val candidates = mutableListOf<CandidateRow>()
        val ftsQuery = allTerms.take(10).joinToString(" OR ") { "${it}*" }
        if (ftsQuery.isNotBlank()) {
            runCatching {
                db.rawQuery(
                    """
                    SELECT s.id, s.chapter_id, s.tier, s.source_name, s.heading_path, s.title, s.content
                    FROM rag_sections s
                    JOIN rag_fts f ON s.id = f.docid
                    WHERE (s.chapter_id = ? OR s.chapter_id = '__global__')
                      AND rag_fts MATCH ?
                    LIMIT 40
                    """.trimIndent(),
                    arrayOf(chapterId, ftsQuery)
                ).use { c ->
                    while (c.moveToNext()) {
                        candidates += CandidateRow(
                            id = c.getLong(0),
                            chapterId = c.getString(1),
                            tier = c.getString(2),
                            sourceName = c.getString(3),
                            headingPath = c.getString(4),
                            title = c.getString(5),
                            content = c.getString(6)
                        )
                    }
                }
            }.onFailure { err ->
                AxiomLogger.w("SqliteRAG", "FTS query fallback triggered", err.message)
            }
        }

        // 2. If FTS returned too few rows (e.g. short/symbolic query), scan chapter sections directly
        if (candidates.size < topK) {
            val seen = candidates.map { it.id }.toMutableSet()
            db.rawQuery(
                """
                SELECT id, chapter_id, tier, source_name, heading_path, title, content
                FROM rag_sections
                WHERE chapter_id = ? OR chapter_id = '__global__'
                LIMIT 120
                """.trimIndent(),
                arrayOf(chapterId)
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (seen.add(id)) {
                        candidates += CandidateRow(
                            id = id,
                            chapterId = c.getString(1),
                            tier = c.getString(2),
                            sourceName = c.getString(3),
                            headingPath = c.getString(4),
                            title = c.getString(5),
                            content = c.getString(6)
                        )
                    }
                }
            }
        }

        if (candidates.isEmpty()) return emptyList()

        // 3. Re-rank candidates by BM25-like term overlap + Tier match + Active Topic/Subtopic boost
        val scored = candidates.map { row ->
            val hayTitle = (row.headingPath + " " + row.title).lowercase()
            val hayBody = row.content.lowercase()
            var score = 0.0

            for (t in queryTerms) {
                if (t in hayTitle) score += 4.0
                if (t in hayBody) {
                    val count = countOccurrences(hayBody, t)
                    score += 1.5 * (1.0 + ln(1.0 + count))
                }
            }
            for (t in topicTerms) {
                if (t in hayTitle) score += 3.0
                else if (t in hayBody) score += 0.8
            }

            // Tier preference boost ("fast" mode prefers fast.md, "depth" mode prefers depth.md)
            if (row.tier.equals(preferredTier, ignoreCase = true)) {
                score *= 1.45
            } else if (row.tier == "general") {
                score *= 1.1
            }

            // Current chapter beats global RAG slightly
            if (row.chapterId == chapterId) score += 1.2

            row to score
        }
            .filter { it.second > 0.2 }
            .sortedByDescending { it.second }

        val hits = mutableListOf<RagHit>()
        var usedChars = 0
        for ((row, score) in scored) {
            if (hits.size >= topK) break
            val headerPrefix = if (row.headingPath.isNotBlank()) "[${row.headingPath}]\n" else ""
            val fullChunk = (headerPrefix + row.content).trim()
            if (usedChars + fullChunk.length > maxTotalChars && hits.isNotEmpty()) {
                val remaining = maxTotalChars - usedChars
                if (remaining > 400) {
                    hits += RagHit(
                        sourceName = "${row.sourceName} (${row.tier})",
                        snippet = fullChunk.take(remaining),
                        score = score,
                        tier = row.tier,
                        headingPath = row.headingPath
                    )
                }
                break
            }
            hits += RagHit(
                sourceName = "${row.sourceName} (${row.tier})",
                snippet = fullChunk,
                score = score,
                tier = row.tier,
                headingPath = row.headingPath
            )
            usedChars += fullChunk.length
        }
        return hits
    }

    /**
     * Parses Markdown cleanly by headings (#, ##, ###, ####) so each section stays intact.
     */
    private fun parseMarkdownSections(markdown: String, fallbackTitle: String): List<MdSection> {
        val lines = markdown.replace("\r\n", "\n").lines()
        val sections = mutableListOf<MdSection>()
        val headingStack = ArrayDeque<Pair<Int, String>>()
        var currentTitle = fallbackTitle
        val buffer = StringBuilder()

        fun flush() {
            val body = buffer.toString().trim()
            if (body.length >= 25) {
                val path = headingStack.joinToString(" > ") { it.second }.ifBlank { currentTitle }
                // Split very large single sections (>3500 chars) on paragraph boundaries cleanly
                if (body.length <= 3500) {
                    sections += MdSection(headingPath = path, title = currentTitle, content = body)
                } else {
                    val paras = body.split("\n\n")
                    val part = StringBuilder()
                    var idx = 1
                    for (p in paras) {
                        if (part.length + p.length > 3000 && part.isNotEmpty()) {
                            sections += MdSection("$path (Part $idx)", currentTitle, part.toString().trim())
                            part.clear()
                            idx++
                        }
                        if (part.isNotEmpty()) part.append("\n\n")
                        part.append(p)
                    }
                    if (part.isNotEmpty()) {
                        sections += MdSection("$path (Part $idx)", currentTitle, part.toString().trim())
                    }
                }
            }
            buffer.clear()
        }

        val headingRegex = Regex("^(#{1,4})\\s+(.+)$")
        for (line in lines) {
            val m = headingRegex.matchEntire(line.trim())
            if (m != null) {
                flush()
                val level = m.groupValues[1].length
                val title = m.groupValues[2].trim()
                while (headingStack.isNotEmpty() && headingStack.last().first >= level) {
                    headingStack.removeLast()
                }
                headingStack.addLast(level to title)
                currentTitle = title
            } else {
                buffer.append(line).append('\n')
            }
        }
        flush()

        if (sections.isEmpty() && markdown.isNotBlank()) {
            sections += MdSection(fallbackTitle, fallbackTitle, markdown.trim().take(4000))
        }
        return sections
    }

    private fun collectFolderMarkdown(
        folder: DocumentFile,
        out: MutableList<ChapterRagDocument>,
        maxFiles: Int
    ) {
        if (out.size >= maxFiles) return
        for (child in folder.listFiles()) {
            if (out.size >= maxFiles) break
            if (child.isDirectory) {
                collectFolderMarkdown(child, out, maxFiles)
            } else if (child.isFile) {
                val name = child.name ?: continue
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in supportedExtensions) continue
                val text = readUriText(child.uri) ?: continue
                out += ChapterRagDocument(
                    tier = inferTierFromFilename(name),
                    sourceName = name,
                    markdownContent = text
                )
            }
        }
    }

    private fun inferTierFromFilename(name: String): String {
        val lower = name.lowercase()
        return when {
            "fast" in lower || "quick" in lower || "summary" in lower -> "fast"
            "depth" in lower || "deep" in lower || "thorough" in lower || "detail" in lower -> "depth"
            else -> "general"
        }
    }

    private fun readUriText(uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
        }
    }.getOrNull()

    private fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9_]+"))
            .filter { it.length >= 2 && it !in stopWords }

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var idx = 0
        while (true) {
            idx = haystack.indexOf(needle, idx)
            if (idx < 0) break
            count++
            idx += needle.length
            if (count >= 12) break
        }
        return count
    }

    private data class CandidateRow(
        val id: Long,
        val chapterId: String,
        val tier: String,
        val sourceName: String,
        val headingPath: String,
        val title: String,
        val content: String
    )

    private class RagDbHelper(context: Context) : SQLiteOpenHelper(context, "axiom_rag_v1.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS rag_sections (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    chapter_id TEXT NOT NULL,
                    tier TEXT NOT NULL,
                    source_name TEXT NOT NULL,
                    heading_path TEXT NOT NULL,
                    title TEXT NOT NULL,
                    content TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_rag_chapter_tier ON rag_sections(chapter_id, tier)")
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS rag_fts USING fts4(
                    chapter_id,
                    tier,
                    heading_path,
                    title,
                    content
                )
                """.trimIndent()
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            db.execSQL("DROP TABLE IF EXISTS rag_fts")
            db.execSQL("DROP TABLE IF EXISTS rag_sections")
            onCreate(db)
        }
    }
}
