package com.yashraj.axiom.data

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Indexes modular chapter ZIP archives (Root/index.html + html/, svg/, assets/, rag/, questions/)
 * and multi-chapter ZIPs, serving all assets offline over https://axiom.local/.
 */
class ZipContentManager(private val context: Context) {

    private val starterChapters = listOf(
        ChapterItem(
            id = "starter_chem_bonding",
            subject = "Chemistry",
            title = "Chemical Bonding & Molecular Structure",
            subtitle = "Born–Landé lattice enthalpy, VSEPR, Bent's rule & MOT",
            zipSourceId = null,
            entryPath = "starter_chapters/chemistry_chemical_bonding.html",
            sourceLabel = "Built-in Starter"
        ),
        ChapterItem(
            id = "starter_phys_rotation",
            subject = "Physics",
            title = "Rotational Motion & Rigid Body Dynamics",
            subtitle = "IAOR, pure rolling on inclines & angular momentum traps",
            zipSourceId = null,
            entryPath = "starter_chapters/physics_rotational_motion.html",
            sourceLabel = "Built-in Starter"
        ),
        ChapterItem(
            id = "starter_math_def_int",
            subject = "Mathematics",
            title = "Definite Integration & King's Property",
            subtitle = "King's & Queen's properties, Newton–Leibniz & Walli's formula",
            zipSourceId = null,
            entryPath = "starter_chapters/maths_definite_integration.html",
            sourceLabel = "Built-in Starter"
        )
    )

    fun loadAllChapters(
        zipSources: List<ZipSource>,
        showStarters: Boolean,
        lastModes: Map<String, String>
    ): List<ChapterItem> {
        val result = mutableListOf<ChapterItem>()
        for (source in zipSources) {
            result += indexZipSource(source)
        }
        if (showStarters || result.isEmpty()) {
            result += starterChapters
        }
        return result.map { ch ->
            ch.copy(lastMode = lastModes[ch.id]?.let { StartMode.fromId(it) })
        }
    }

    /**
     * Reads chapter-bundled Markdown RAG files using metadata.json fast/depth paths (falling back to markdown files in rag/).
     */
    fun extractChapterMarkdownRagDocuments(
        chapter: ChapterItem,
        zipSources: List<ZipSource>
    ): List<ChapterRagDocument> {
        val zipId = chapter.zipSourceId ?: return emptyList()
        val source = zipSources.firstOrNull { it.id == zipId } ?: return emptyList()
        val entries = listZipEntries(source)
        if (entries.isEmpty()) return emptyList()

        val baseDir = chapter.entryPath.substringBeforeLast('/', "").let {
            if (it.isEmpty()) "" else "$it/"
        }

        val docs = mutableListOf<ChapterRagDocument>()
        val loadedEntries = mutableSetOf<String>()

        fun loadByRelPath(relPath: String, tier: String) {
            val clean = relPath.trimStart('/')
            val match = entries.firstOrNull { e ->
                val n = e.trimStart('/')
                n.equals(clean, ignoreCase = true) ||
                    n.equals(baseDir + clean, ignoreCase = true)
            } ?: return
            if (!loadedEntries.add(match.lowercase())) return
            val bytes = readZipEntry(source, match) ?: return
            if (bytes.size > 4 * 1024 * 1024) return
            val text = String(bytes, Charsets.UTF_8).trim()
            if (text.isNotEmpty()) {
                docs += ChapterRagDocument(
                    tier = tier,
                    sourceName = match.substringAfterLast('/'),
                    markdownContent = text
                )
            }
        }

        // 1. Honor explicit metadata.json paths first
        chapter.ragFastPaths.forEach { loadByRelPath(it, "fast") }
        chapter.ragDepthPaths.forEach { loadByRelPath(it, "depth") }
        chapter.ragExtraPaths.forEach { loadByRelPath(it, "general") }

        // 2. Auto-discover any Markdown/text files inside rag/ not already listed
        val ragEntries = entries.filter { raw ->
            val name = raw.trimStart('/')
            if (!name.startsWith(baseDir, ignoreCase = true)) return@filter false
            val rel = name.substring(baseDir.length).lowercase()
            rel.startsWith("rag/") && (rel.endsWith(".md") || rel.endsWith(".markdown") || rel.endsWith(".txt"))
        }
        for (entry in ragEntries.take(30)) {
            if (!loadedEntries.add(entry.lowercase())) continue
            val bytes = readZipEntry(source, entry) ?: continue
            if (bytes.size > 4 * 1024 * 1024) continue
            val text = String(bytes, Charsets.UTF_8).trim()
            if (text.isNotEmpty()) {
                val lower = entry.lowercase()
                val tier = when {
                    "fast" in lower || "quick" in lower -> "fast"
                    "depth" in lower || "thorough" in lower || "deep" in lower -> "depth"
                    else -> "general"
                }
                docs += ChapterRagDocument(
                    tier = tier,
                    sourceName = entry.substringAfterLast('/'),
                    markdownContent = text
                )
            }
        }
        return docs
    }

    /**
     * Reads chapter-bundled RAG files inside rag/ and questions/metadata.json from the chapter's ZIP.
     */
    fun extractChapterRagDocuments(
        chapter: ChapterItem,
        zipSources: List<ZipSource>
    ): List<Pair<String, String>> {
        val zipId = chapter.zipSourceId ?: return emptyList()
        val source = zipSources.firstOrNull { it.id == zipId } ?: return emptyList()
        val entries = listZipEntries(source)
        if (entries.isEmpty()) return emptyList()

        // Base directory of the chapter ("" if entryPath is "index.html", or "Subject/Chapter/")
        val baseDir = chapter.entryPath.substringBeforeLast('/', "").let {
            if (it.isEmpty()) "" else "$it/"
        }

        val ragEntries = entries.filter { raw ->
            val name = raw.trimStart('/')
            if (!name.startsWith(baseDir, ignoreCase = true)) return@filter false
            val rel = name.substring(baseDir.length).lowercase()
            val isRagFolder = rel.startsWith("rag/") &&
                (rel.endsWith(".md") || rel.endsWith(".txt") || rel.endsWith(".json") || rel.endsWith(".jsonl") || rel.endsWith(".csv"))
            val isQuestionsMeta = rel == "questions/metadata.json"
            isRagFolder || isQuestionsMeta
        }

        val docs = mutableListOf<Pair<String, String>>()
        for (entry in ragEntries.take(25)) {
            val bytes = readZipEntry(source, entry) ?: continue
            if (bytes.size > 2 * 1024 * 1024) continue
            val text = String(bytes, Charsets.UTF_8).trim()
            if (text.isNotEmpty()) {
                val label = "Chapter ZIP · ${entry.substringAfterLast('/')}"
                docs += label to text
            }
        }
        return docs
    }

    private fun indexZipSource(source: ZipSource): List<ChapterItem> {
        val entries = listZipEntries(source)
        if (entries.isEmpty()) return emptyList()

        // 1. Prefer root metadata.json (v1.3.0 standard) if present
        val metaEntry = entries.firstOrNull {
            val clean = it.trimStart('/')
            clean.equals("metadata.json", ignoreCase = true)
        }
        if (metaEntry != null) {
            val metaBytes = readZipEntry(source, metaEntry)
            if (metaBytes != null) {
                val parsed = parseChapterMetadataJson(source, String(metaBytes, Charsets.UTF_8), entries)
                if (parsed != null) return listOf(parsed)
            }
        }

        // 1b. Fallback to manifest.json if present
        val manifestEntry = entries.firstOrNull {
            it.equals("manifest.json", ignoreCase = true) || it.endsWith("/manifest.json", ignoreCase = true)
        }
        if (manifestEntry != null) {
            val manifestBytes = readZipEntry(source, manifestEntry)
            if (manifestBytes != null) {
                val parsed = parseManifest(source, String(manifestBytes, Charsets.UTF_8))
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 2. Single-chapter archive convention: Root/index.html (ignore partials under html/ or rag/)
        val rootIndex = entries.firstOrNull {
            it.trimStart('/').equals("index.html", ignoreCase = true)
        }
        if (rootIndex != null) {
            val cleanBase = source.displayName.substringBeforeLast('.')
            return listOf(
                ChapterItem(
                    id = "${source.id}::$rootIndex",
                    subject = inferSubjectFromName(source.displayName),
                    title = prettifyName(cleanBase),
                    subtitle = "Modular Chapter Archive (${source.displayName})",
                    zipSourceId = source.id,
                    entryPath = rootIndex.trimStart('/'),
                    sourceLabel = source.displayName
                )
            )
        }

        // 3. Multi-chapter archive convention: <Subject>/<Chapter>/index.html or <Subject>/<Chapter>.html
        val htmlEntries = entries.filter { name ->
            val lower = name.lowercase()
            !lower.startsWith("__macosx/") &&
                !lower.contains("/._") &&
                !lower.contains("/html/") &&
                !lower.startsWith("html/") &&
                (lower.endsWith(".html") || lower.endsWith(".htm"))
        }.sorted()

        return htmlEntries.map { entry ->
            val segments = entry.trim('/').split('/')
            val subject: String
            val title: String
            when {
                segments.size >= 3 && segments.last().equals("index.html", ignoreCase = true) -> {
                    subject = prettifyName(segments[segments.size - 3])
                    title = prettifyName(segments[segments.size - 2])
                }
                segments.size >= 2 -> {
                    subject = prettifyName(segments[segments.size - 2])
                    val leaf = segments.last().substringBeforeLast('.')
                    title = if (leaf.equals("index", ignoreCase = true)) {
                        prettifyName(segments[segments.size - 2])
                    } else {
                        prettifyName(leaf)
                    }
                }
                else -> {
                    subject = inferSubjectFromName(source.displayName)
                    title = prettifyName(segments.last().substringBeforeLast('.'))
                }
            }
            ChapterItem(
                id = "${source.id}::$entry",
                subject = subject,
                title = title,
                subtitle = entry,
                zipSourceId = source.id,
                entryPath = entry,
                sourceLabel = source.displayName
            )
        }
    }

    private fun parseChapterMetadataJson(
        source: ZipSource,
        jsonText: String,
        entries: List<String>
    ): ChapterItem? = runCatching {
        val obj = JSONObject(jsonText)
        val chapterId = obj.optString("chapter_id", obj.optString("id", ""))
            .ifBlank { "${source.id}::root" }
        val chapterName = obj.optString("chapter_name", obj.optString("title", ""))
            .ifBlank { prettifyName(source.displayName.substringBeforeLast('.')) }
        val subject = obj.optString("subject", "")
            .ifBlank { inferSubjectFromName(source.displayName) }
        val branch = obj.optString("branch", "")
        val subtitle = obj.optString("subtitle", obj.optString("description", ""))
            .ifBlank {
                if (branch.isNotBlank()) "$subject ($branch) · ${source.displayName}"
                else "Modular Chapter Archive (${source.displayName})"
            }

        // Resolve index HTML path from metadata (index_path / index_html / entry_path / entry)
        val rawIndex = obj.optString("index_path",
            obj.optString("index_html",
                obj.optString("entry_path",
                    obj.optString("entry", "index.html")
                )
            )
        ).trimStart('/').ifBlank { "index.html" }

        val resolvedEntry = entries.firstOrNull {
            it.trimStart('/').equals(rawIndex, ignoreCase = true)
        }?.trimStart('/') ?: rawIndex

        fun readPathList(parent: JSONObject?, key: String): List<String> {
            if (parent == null || !parent.has(key)) return emptyList()
            val v = parent.opt(key) ?: return emptyList()
            return when (v) {
                is String -> if (v.isNotBlank()) listOf(v.trim()) else emptyList()
                is org.json.JSONArray -> (0 until v.length()).mapNotNull { i ->
                    v.optString(i).takeIf { it.isNotBlank() }
                }
                else -> emptyList()
            }
        }

        val ragObj = obj.optJSONObject("rag")
        val ragFast = (readPathList(ragObj, "fast") + readPathList(obj, "rag_fast_path") + readPathList(obj, "rag_fast")).distinct()
        val ragDepth = (readPathList(ragObj, "depth") + readPathList(obj, "rag_depth_path") + readPathList(obj, "rag_depth")).distinct()
        val ragExtra = (readPathList(ragObj, "extra") + readPathList(ragObj, "general") + readPathList(obj, "rag_paths")).distinct()
        val sqliteDb = (ragObj?.optString("sqlite_db", "") ?: "").ifBlank { obj.optString("sqlite_db", "") }.takeIf { it.isNotBlank() }
        val questionsPath = obj.optString("questions_path", obj.optString("questions_dir", "")).takeIf { it.isNotBlank() }

        ChapterItem(
            id = chapterId,
            subject = subject,
            title = chapterName,
            subtitle = subtitle,
            zipSourceId = source.id,
            entryPath = resolvedEntry,
            sourceLabel = source.displayName,
            branch = branch,
            ragFastPaths = ragFast,
            ragDepthPaths = ragDepth,
            ragExtraPaths = ragExtra,
            sqliteDbPath = sqliteDb,
            questionsPath = questionsPath
        )
    }.getOrNull()

    private fun parseManifest(source: ZipSource, jsonText: String): List<ChapterItem> {
        return runCatching {
            val root = JSONObject(jsonText)
            val chaptersArr = root.optJSONArray("chapters") ?: return emptyList()
            (0 until chaptersArr.length()).mapNotNull { i ->
                val obj = chaptersArr.optJSONObject(i) ?: return@mapNotNull null
                val entryPath = obj.optString("path").ifBlank { obj.optString("html") }
                if (entryPath.isBlank()) return@mapNotNull null
                ChapterItem(
                    id = "${source.id}::$entryPath",
                    subject = obj.optString("subject", "General").ifBlank { "General" },
                    title = obj.optString("title", prettifyName(entryPath.substringAfterLast('/'))),
                    subtitle = obj.optString("subtitle", entryPath),
                    zipSourceId = source.id,
                    entryPath = entryPath.trimStart('/'),
                    sourceLabel = source.displayName
                )
            }
        }.getOrDefault(emptyList())
    }

    fun buildChapterUrl(chapter: ChapterItem, mode: StartMode): String {
        return if (chapter.zipSourceId == null) {
            "https://axiom.local/assets/${chapter.entryPath}?mode=${mode.id}"
        } else {
            "https://axiom.local/zip/${chapter.zipSourceId}/${chapter.entryPath}?mode=${mode.id}"
        }
    }

    fun interceptRequest(url: Uri, zipSources: List<ZipSource>): WebResourceResponse? {
        if (url.host != "axiom.local") return null
        val rawPath = url.encodedPath ?: return null
        val decodedPath = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)

        return when {
            decodedPath.startsWith("/assets/") -> {
                val assetPath = decodedPath.removePrefix("/assets/")
                runCatching {
                    val stream = context.assets.open(assetPath)
                    WebResourceResponse(guessMimeType(assetPath), "UTF-8", stream)
                }.getOrNull()
            }
            decodedPath.startsWith("/zip/") -> {
                val remainder = decodedPath.removePrefix("/zip/")
                val slashIdx = remainder.indexOf('/')
                if (slashIdx <= 0) return null
                val zipId = remainder.substring(0, slashIdx)
                val entryPath = remainder.substring(slashIdx + 1).trimStart('/')
                val source = zipSources.firstOrNull { it.id == zipId } ?: return null
                val bytes = readZipEntry(source, entryPath) ?: return null
                WebResourceResponse(guessMimeType(entryPath), "UTF-8", ByteArrayInputStream(bytes))
            }
            else -> null
        }
    }

    private fun listZipEntries(source: ZipSource): List<String> {
        val directFile = source.resolvedPath?.let { File(it) }
        if (directFile != null && directFile.exists() && directFile.canRead()) {
            return runCatching {
                ZipFile(directFile).use { zf ->
                    zf.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                }
            }.getOrDefault(emptyList())
        }
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(source.uriString))?.use { input ->
                ZipInputStream(input).use { zis ->
                    val names = mutableListOf<String>()
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) names += entry.name
                        entry = zis.nextEntry
                    }
                    names
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private fun readZipEntry(source: ZipSource, targetEntry: String): ByteArray? {
        val normalized = targetEntry.trimStart('/')
        val directFile = source.resolvedPath?.let { File(it) }
        if (directFile != null && directFile.exists() && directFile.canRead()) {
            return runCatching {
                ZipFile(directFile).use { zf ->
                    val entry = zf.getEntry(normalized)
                        ?: zf.entries().asSequence().firstOrNull {
                            it.name.trimStart('/').equals(normalized, ignoreCase = true)
                        }
                    entry?.let { zf.getInputStream(it).use(InputStream::readBytes) }
                }
            }.getOrNull()
        }
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(source.uriString))?.use { input ->
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.trimStart('/').equals(normalized, ignoreCase = true)) {
                            return@use zis.readBytes()
                        }
                        entry = zis.nextEntry
                    }
                    null
                }
            }
        }.getOrNull()
    }

    private fun guessMimeType(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js", "mjs" -> "application/javascript"
            "svg" -> "image/svg+xml"
            "json", "jsonl" -> "application/json"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun prettifyName(raw: String): String {
        return raw.replace('_', ' ')
            .replace('-', ' ')
            .trim()
            .split(Regex("\\s+"))
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
    }

    private fun inferSubjectFromName(zipName: String): String {
        val lower = zipName.lowercase()
        return when {
            "phys" in lower -> "Physics"
            "chem" in lower -> "Chemistry"
            "math" in lower -> "Mathematics"
            else -> "Study Pack"
        }
    }
}
