package com.yashraj.axiom.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File

/**
 * Resolves SAF tree/document URIs directly to POSIX paths on device storage so
 * large GGUF models are mmap-ed in place with zero copying.
 */
object StoragePathResolver {

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun resolveTreeUriToPath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return null
        return resolveDocumentIdToPath(docId)
    }

    fun resolveDocumentUriToPath(context: Context, docUri: Uri): String? {
        if (docUri.scheme == "file") return docUri.path
        val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
            ?: return null
        return resolveDocumentIdToPath(docId)
    }

    private fun resolveDocumentIdToPath(docId: String): String? {
        if (docId.startsWith("raw:")) {
            return docId.removePrefix("raw:")
        }
        val parts = docId.split(":", limit = 2)
        if (parts.isEmpty()) return null
        val volume = parts[0]
        val relPath = if (parts.size > 1) parts[1].trimStart('/') else ""

        return when {
            volume.equals("primary", ignoreCase = true) -> {
                val base = Environment.getExternalStorageDirectory().absolutePath
                if (relPath.isEmpty()) base else "$base/$relPath"
            }
            volume.equals("home", ignoreCase = true) -> {
                val base = "${Environment.getExternalStorageDirectory().absolutePath}/Documents"
                if (relPath.isEmpty()) base else "$base/$relPath"
            }
            else -> {
                val base = "/storage/$volume"
                if (relPath.isEmpty()) base else "$base/$relPath"
            }
        }
    }

    fun scanGgufModels(folderPath: String): List<ModelFileEntry> {
        val root = File(folderPath)
        if (!root.exists() || !root.isDirectory) return emptyList()

        val found = mutableListOf<ModelFileEntry>()
        fun walk(dir: File, depth: Int) {
            if (depth > 3) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.isDirectory && !child.name.startsWith(".")) {
                    walk(child, depth + 1)
                } else if (child.isFile && child.name.endsWith(".gguf", ignoreCase = true)) {
                    found += ModelFileEntry(
                        name = child.name,
                        absolutePath = child.absolutePath,
                        sizeBytes = child.length()
                    )
                }
            }
        }
        walk(root, 0)
        return found.sortedBy { it.name.lowercase() }
    }

    fun queryDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    fun resolveFileUriToPath(context: Context, uri: Uri): String? {
        return resolveDocumentUriToPath(context, uri)
    }
}
