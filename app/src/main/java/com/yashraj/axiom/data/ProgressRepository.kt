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
import java.util.UUID

data class ProgressStoreSnapshot(
    val rawChapterPayloads: Map<String, String> = emptyMap(),
    val sessions: List<PracticeSessionRecord> = emptyList(),
    val attempts: List<QuestionAttemptRecord> = emptyList()
)

class ProgressRepository(private val context: Context) {

    private val storeFile = File(context.filesDir, "axiom_progress_v2.json")
    private val lock = Any()

    private val _snapshot = MutableStateFlow(ProgressStoreSnapshot())
    val snapshot: StateFlow<ProgressStoreSnapshot> = _snapshot.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        val loaded = synchronized(lock) { readFromDisk() }
        _snapshot.value = loaded
        AxiomLogger.v(
            "ProgressRepo",
            "Loaded progress store: ${loaded.sessions.size} session(s), ${loaded.attempts.size} attempt(s), ${loaded.rawChapterPayloads.size} raw chapter blob(s)"
        )
    }

    fun getRawChapterPayload(chapterId: String): String {
        return _snapshot.value.rawChapterPayloads[chapterId] ?: ""
    }

    suspend fun saveChapterProgressFromBridge(
        chapterId: String,
        chapterTitle: String,
        subject: String,
        jsonPayload: String
    ) = withContext(Dispatchers.IO) {
        val parsedAttempts = parseAttemptsFromHtmlPayload(chapterId, jsonPayload)
        synchronized(lock) {
            val cur = readFromDisk()
            val updatedPayloads = cur.rawChapterPayloads.toMutableMap()
            updatedPayloads[chapterId] = jsonPayload

            // Merge attempts by (chapterId + questionId + timestampMs) to avoid duplicates
            val existingKeys = cur.attempts.map { "${it.chapterId}|${it.questionId}|${it.answerTimeMs}|${it.status}" }.toMutableSet()
            val mergedAttempts = cur.attempts.toMutableList()
            for (att in parsedAttempts) {
                val k = "${att.chapterId}|${att.questionId}|${att.answerTimeMs}|${att.status}"
                if (existingKeys.add(k)) {
                    mergedAttempts += att
                }
            }

            val updated = cur.copy(
                rawChapterPayloads = updatedPayloads,
                attempts = mergedAttempts
            )
            writeToDisk(updated)
            _snapshot.value = updated
        }
        AxiomLogger.v("ProgressRepo", "Saved HTML progress for $chapterTitle ($chapterId): ${parsedAttempts.size} attempt(s) parsed")
    }

    suspend fun recordPracticeSession(session: PracticeSessionRecord) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val cur = readFromDisk()
            val updatedSessions = (cur.sessions.filterNot { it.sessionId == session.sessionId } + session)
                .sortedByDescending { it.endedAtMs }
            val existingKeys = cur.attempts.map { "${it.chapterId}|${it.questionId}|${it.answerTimeMs}|${it.status}" }.toMutableSet()
            val mergedAttempts = cur.attempts.toMutableList()
            for (att in session.attempts) {
                val k = "${att.chapterId}|${att.questionId}|${att.answerTimeMs}|${att.status}"
                if (existingKeys.add(k)) {
                    mergedAttempts += att
                }
            }
            val updated = cur.copy(sessions = updatedSessions, attempts = mergedAttempts)
            writeToDisk(updated)
            _snapshot.value = updated
        }
        AxiomLogger.v(
            "ProgressRepo",
            "Saved practice session for ${session.chapterTitle}: ${session.correctCount}C / ${session.incorrectCount}W / ${session.skippedCount}S / ${session.unattemptedCount}U"
        )
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val empty = ProgressStoreSnapshot()
            writeToDisk(empty)
            _snapshot.value = empty
        }
        AxiomLogger.w("ProgressRepo", "Cleared all saved practice progress and analytics.")
    }

    /**
     * Parses the JSON payload emitted by Biomolecules v2 HTML (and any future Axiom chapter archive).
     */
    fun parseAttemptsFromHtmlPayload(chapterId: String, jsonPayload: String): List<QuestionAttemptRecord> {
        if (jsonPayload.isBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(jsonPayload)
            val list = mutableListOf<QuestionAttemptRecord>()
            val recordsObj = root.optJSONObject("attempts") ?: root.optJSONObject("questions")
            if (recordsObj != null) {
                val keys = recordsObj.keys()
                while (keys.hasNext()) {
                    val qId = keys.next()
                    val rec = recordsObj.optJSONObject(qId) ?: continue
                    list += parseSingleRecord(chapterId, qId, rec)
                }
            } else {
                val arr = root.optJSONArray("attempts") ?: root.optJSONArray("records")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val rec = arr.optJSONObject(i) ?: continue
                        val qId = rec.optString("questionId", rec.optString("id", "q_$i"))
                        list += parseSingleRecord(chapterId, qId, rec)
                    }
                }
            }
            list
        }.getOrElse { err ->
            AxiomLogger.w("ProgressRepo", "Could not parse attempts from HTML payload", err.message)
            emptyList()
        }
    }

    private fun parseSingleRecord(chapterId: String, qId: String, rec: JSONObject): QuestionAttemptRecord {
        val tagsArr = rec.optJSONArray("tags")
        val tags = mutableListOf<String>()
        if (tagsArr != null) {
            for (i in 0 until tagsArr.length()) {
                val t = tagsArr.optString(i)
                if (t.isNotBlank()) tags += t
            }
        }
        val status = rec.optString("status", "unattempted").ifBlank { "unattempted" }
        return QuestionAttemptRecord(
            questionId = qId,
            chapterId = chapterId,
            topicId = rec.optString("topicId", rec.optString("topic", "")),
            subtopicId = rec.optString("subtopicId", rec.optString("subtopic", "")),
            subtopicName = rec.optString("subtopicName", rec.optString("subtopic", "")),
            difficulty = rec.optString("difficulty", "medium").ifBlank { "medium" },
            tags = tags,
            idealTimeSec = rec.optInt("idealTimeSec", rec.optInt("ideal_time_sec", 60)).coerceAtLeast(10),
            answerTimeMs = rec.optLong("answerTimeMs", rec.optLong("answer_time_ms", 0L)),
            afterAnswerTimeMs = rec.optLong("afterAnswerTimeMs", rec.optLong("after_answer_time_ms", 0L)),
            status = status,
            timestampMs = rec.optLong("timestampMs", rec.optLong("ts", System.currentTimeMillis()))
        )
    }

    private fun readFromDisk(): ProgressStoreSnapshot {
        if (!storeFile.exists()) return ProgressStoreSnapshot()
        return runCatching {
            val root = JSONObject(storeFile.readText(Charsets.UTF_8))
            val payloads = mutableMapOf<String, String>()
            root.optJSONObject("rawChapterPayloads")?.let { pObj ->
                val keys = pObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    payloads[k] = pObj.optString(k, "")
                }
            }
            val attempts = decodeAttempts(root.optJSONArray("attempts"))
            val sessions = mutableListOf<PracticeSessionRecord>()
            root.optJSONArray("sessions")?.let { sArr ->
                for (i in 0 until sArr.length()) {
                    val o = sArr.optJSONObject(i) ?: continue
                    sessions += PracticeSessionRecord(
                        sessionId = o.optString("sessionId", UUID.randomUUID().toString()),
                        chapterId = o.optString("chapterId", ""),
                        chapterTitle = o.optString("chapterTitle", "Chapter"),
                        subject = o.optString("subject", "General"),
                        startedAtMs = o.optLong("startedAtMs", 0L),
                        endedAtMs = o.optLong("endedAtMs", 0L),
                        correctCount = o.optInt("correctCount", 0),
                        incorrectCount = o.optInt("incorrectCount", 0),
                        skippedCount = o.optInt("skippedCount", 0),
                        unattemptedCount = o.optInt("unattemptedCount", 0),
                        attempts = decodeAttempts(o.optJSONArray("attempts"))
                    )
                }
            }
            ProgressStoreSnapshot(payloads, sessions, attempts)
        }.getOrElse { err ->
            AxiomLogger.e("ProgressRepo", "Failed to read progress store", err.message)
            ProgressStoreSnapshot()
        }
    }

    private fun writeToDisk(snap: ProgressStoreSnapshot) {
        val root = JSONObject()
        val pObj = JSONObject()
        snap.rawChapterPayloads.forEach { (k, v) -> pObj.put(k, v) }
        root.put("rawChapterPayloads", pObj)
        root.put("attempts", encodeAttempts(snap.attempts))
        val sArr = JSONArray()
        snap.sessions.forEach { s ->
            sArr.put(JSONObject().apply {
                put("sessionId", s.sessionId)
                put("chapterId", s.chapterId)
                put("chapterTitle", s.chapterTitle)
                put("subject", s.subject)
                put("startedAtMs", s.startedAtMs)
                put("endedAtMs", s.endedAtMs)
                put("correctCount", s.correctCount)
                put("incorrectCount", s.incorrectCount)
                put("skippedCount", s.skippedCount)
                put("unattemptedCount", s.unattemptedCount)
                put("attempts", encodeAttempts(s.attempts))
            })
        }
        root.put("sessions", sArr)
        storeFile.writeText(root.toString(), Charsets.UTF_8)
    }

    private fun encodeAttempts(list: List<QuestionAttemptRecord>): JSONArray {
        val arr = JSONArray()
        list.forEach { a ->
            arr.put(JSONObject().apply {
                put("questionId", a.questionId)
                put("chapterId", a.chapterId)
                put("topicId", a.topicId)
                put("subtopicId", a.subtopicId)
                put("subtopicName", a.subtopicName)
                put("difficulty", a.difficulty)
                put("tags", JSONArray(a.tags))
                put("idealTimeSec", a.idealTimeSec)
                put("answerTimeMs", a.answerTimeMs)
                put("afterAnswerTimeMs", a.afterAnswerTimeMs)
                put("status", a.status)
                put("timestampMs", a.timestampMs)
            })
        }
        return arr
    }

    private fun decodeAttempts(arr: JSONArray?): List<QuestionAttemptRecord> {
        if (arr == null) return emptyList()
        val out = mutableListOf<QuestionAttemptRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tArr = o.optJSONArray("tags")
            val tags = mutableListOf<String>()
            if (tArr != null) {
                for (j in 0 until tArr.length()) tags += tArr.optString(j)
            }
            out += QuestionAttemptRecord(
                questionId = o.optString("questionId", ""),
                chapterId = o.optString("chapterId", ""),
                topicId = o.optString("topicId", ""),
                subtopicId = o.optString("subtopicId", ""),
                subtopicName = o.optString("subtopicName", ""),
                difficulty = o.optString("difficulty", "medium"),
                tags = tags,
                idealTimeSec = o.optInt("idealTimeSec", 60),
                answerTimeMs = o.optLong("answerTimeMs", 0L),
                afterAnswerTimeMs = o.optLong("afterAnswerTimeMs", 0L),
                status = o.optString("status", "unattempted"),
                timestampMs = o.optLong("timestampMs", 0L)
            )
        }
        return out
    }
}
