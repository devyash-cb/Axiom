package com.yashraj.axiom.data

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class LogLevel(val label: String, val shortTag: String) {
    VERBOSE("Verbose", "V"),
    WARNING("Warning", "W"),
    ERROR("Errors Only", "E")
}

data class AxiomLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val details: String? = null
) {
    fun formatForCopy(): String = buildString {
        append("[$timestamp] [${level.shortTag}/$tag] $message")
        if (!details.isNullOrBlank()) {
            append("\n  ").append(details)
        }
    }
}

object AxiomLogger {
    private const val MAX_ENTRIES = 450
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _logs = MutableStateFlow<List<AxiomLogEntry>>(emptyList())
    val logs: StateFlow<List<AxiomLogEntry>> = _logs.asStateFlow()

    fun v(tag: String, message: String, details: String? = null) {
        Log.d("Axiom/$tag", if (details != null) "$message | $details" else message)
        append(LogLevel.VERBOSE, tag, message, details)
    }

    fun w(tag: String, message: String, details: String? = null) {
        Log.w("Axiom/$tag", if (details != null) "$message | $details" else message)
        append(LogLevel.WARNING, tag, message, details)
    }

    fun e(tag: String, message: String, details: String? = null) {
        Log.e("Axiom/$tag", if (details != null) "$message | $details" else message)
        append(LogLevel.ERROR, tag, message, details)
    }

    fun clear() {
        _logs.value = emptyList()
    }

    private fun append(level: LogLevel, tag: String, message: String, details: String?) {
        val entry = AxiomLogEntry(
            timestamp = synchronized(timeFmt) { timeFmt.format(Date()) },
            level = level,
            tag = tag,
            message = message,
            details = details
        )
        _logs.update { current ->
            val next = current + entry
            if (next.size > MAX_ENTRIES) next.takeLast(MAX_ENTRIES) else next
        }
    }
}
