package com.yashraj.axiom.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class AiSessionRepository(private val context: Context) {

    private val storeFile = File(context.filesDir, "axiom_ai_sessions_v1.json")
    private val lock = Any()

    private val _sessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val sessions: StateFlow<List<AiChatSession>> = _sessions.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        val loaded = synchronized(lock) { readFromDisk() }
        _sessions.value = loaded
    }

    suspend fun upsertSession(session: AiChatSession) = withContext(Dispatchers.IO) {
        if (session.messages.isEmpty()) return@withContext
        synchronized(lock) {
            val cur = readFromDisk().filterNot { it.id == session.id }
            val updated = (listOf(session) + cur).sortedByDescending { it.updatedAtMs }.take(80)
            writeToDisk(updated)
            _sessions.value = updated
        }
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val updated = readFromDisk().filterNot { it.id == sessionId }
            writeToDisk(updated)
            _sessions.value = updated
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            writeToDisk(emptyList())
            _sessions.value = emptyList()
        }
    }

    private fun readFromDisk(): List<AiChatSession> {
        if (!storeFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storeFile.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val msgsArr = o.optJSONArray("messages") ?: JSONArray()
                val msgs = (0 until msgsArr.length()).mapNotNull { j ->
                    val m = msgsArr.optJSONObject(j) ?: return@mapNotNull null
                    ChatMessage(
                        id = m.optString("id"),
                        isUser = m.optBoolean("isUser", false),
                        content = m.optString("content", ""),
                        modeBadge = m.optString("modeBadge").takeIf { it.isNotBlank() },
                        engineBadge = m.optString("engineBadge").takeIf { it.isNotBlank() },
                        statusNote = m.optString("statusNote").takeIf { it.isNotBlank() },
                        hasImageAttachment = m.optBoolean("hasImageAttachment", false)
                    )
                }
                AiChatSession(
                    id = o.optString("id"),
                    chapterId = o.optString("chapterId"),
                    chapterTitle = o.optString("chapterTitle"),
                    subject = o.optString("subject"),
                    topicLabel = o.optString("topicLabel", ""),
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    updatedAtMs = o.optLong("updatedAtMs", 0L),
                    messages = msgs
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun writeToDisk(list: List<AiChatSession>) {
        val arr = JSONArray()
        list.forEach { s ->
            val mArr = JSONArray()
            s.messages.forEach { m ->
                mArr.put(JSONObject().apply {
                    put("id", m.id)
                    put("isUser", m.isUser)
                    put("content", m.content)
                    m.modeBadge?.let { put("modeBadge", it) }
                    m.engineBadge?.let { put("engineBadge", it) }
                    m.statusNote?.let { put("statusNote", it) }
                    put("hasImageAttachment", m.hasImageAttachment)
                })
            }
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("chapterId", s.chapterId)
                put("chapterTitle", s.chapterTitle)
                put("subject", s.subject)
                put("topicLabel", s.topicLabel)
                put("createdAtMs", s.createdAtMs)
                put("updatedAtMs", s.updatedAtMs)
                put("messages", mArr)
            })
        }
        storeFile.writeText(arr.toString(), Charsets.UTF_8)
    }
}
