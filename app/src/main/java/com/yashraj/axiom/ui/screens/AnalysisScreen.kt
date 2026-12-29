package com.yashraj.axiom.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.data.AttemptClass
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomEmerald
import com.yashraj.axiom.ui.theme.AxiomIndigo
import com.yashraj.axiom.ui.theme.AxiomRose
import com.yashraj.axiom.ui.theme.AxiomViolet
import com.yashraj.axiom.ui.viewmodel.AxiomUiState

@Composable
fun AnalysisScreen(
    state: AxiomUiState,
    onSelectChapterFilter: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val allAttempts = state.progressSnapshot.attempts
    val allSessions = state.progressSnapshot.sessions
    val selectedChapterId = state.analysisChapterFilterId

    val filteredAttempts = remember(allAttempts, selectedChapterId) {
        if (selectedChapterId == null) allAttempts
        else allAttempts.filter { it.chapterId == selectedChapterId }
    }
    val filteredSessions = remember(allSessions, selectedChapterId) {
        if (selectedChapterId == null) allSessions
        else allSessions.filter { it.chapterId == selectedChapterId }
    }

    val total = filteredAttempts.size
    val correct = filteredAttempts.count { it.status.equals("correct", true) }
    val incorrect = filteredAttempts.count { it.status.equals("incorrect", true) }
    val skipped = filteredAttempts.count { it.status.equals("skipped", true) || it.status.equals("unattempted", true) }
    val accuracyPct = if (total > 0) (correct * 100) / total else 0
    val avgAnswerSec = if (total > 0) filteredAttempts.map { it.answerSec }.average() else 0.0
    val avgReviewSec = if (total > 0) filteredAttempts.map { it.reviewSec }.average() else 0.0

    val classCounts = remember(filteredAttempts) {
        filteredAttempts.groupingBy { it.classify() }.eachCount()
    }

    val subtopicStats = remember(filteredAttempts) {
        filteredAttempts
            .filter { it.subtopicName.isNotBlank() || it.subtopicId.isNotBlank() }
            .groupBy { it.subtopicName.ifBlank { it.subtopicId } }
            .map { (name, list) ->
                val c = list.count { it.status.equals("correct", true) }
                val pct = (c * 100) / list.size.coerceAtLeast(1)
                Triple(name, pct, list.size)
            }
            .sortedBy { it.second }
    }

    val tagTimingStats = remember(filteredAttempts) {
        val map = mutableMapOf<String, MutableList<Pair<Double, Double>>>()
        filteredAttempts.forEach { a ->
            val keys = (listOf(a.difficulty.lowercase()) + a.tags.map { it.lowercase() }).distinct()
            keys.forEach { tag ->
                map.getOrPut(tag) { mutableListOf() }.add(a.answerSec to a.idealTimeSec.toDouble())
            }
        }
        map.map { (tag, pairs) ->
            val avgActual = pairs.map { it.first }.average()
            val avgIdeal = pairs.map { it.second }.average()
            Triple(tag, avgActual, avgIdeal)
        }.sortedByDescending { it.second }
    }

    val chapterFilterOptions = remember(state.chapters, allAttempts) {
        val fromChapters = state.chapters.map { it.id to it.title }
        val extraIds = allAttempts.map { it.chapterId }.distinct()
            .filter { id -> fromChapters.none { it.first == id } }
            .map { it to it }
        fromChapters + extraIds
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Performance Analysis",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (selectedChapterId == null) "Overall JEE readiness across all chapters"
                else "Focused chapter diagnostics",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Chapter Filter Pills
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    val sel = selectedChapterId == null
                    Surface(
                        onClick = { onSelectChapterFilter(null) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (sel) AxiomIndigo else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, if (sel) AxiomIndigo else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "Overall",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
                items(chapterFilterOptions) { (id, title) ->
                    val sel = selectedChapterId == id
                    Surface(
                        onClick = { onSelectChapterFilter(id) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (sel) AxiomCyan else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, if (sel) AxiomCyan else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (sel) Color(0xFF0A0D14) else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        if (total == 0) {
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(22.dp)) {
                        Text("No practice attempts recorded yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Open any chapter (like Biomolecules) and practice questions. Every session automatically tracks answer time, review time, accuracy, and attempt behavior.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            // Top KPI Strip
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    KpiBox("Accuracy", "$accuracyPct%", "$correct/$total correct", AxiomEmerald, Modifier.weight(1f))
                    KpiBox("Avg Answer", "${String.format("%.1f", avgAnswerSec)}s", "Review ${String.format("%.1f", avgReviewSec)}s", AxiomCyan, Modifier.weight(1f))
                    KpiBox("Sessions", "${filteredSessions.size}", "${incorrect}W · ${skipped}S", AxiomViolet, Modifier.weight(1f))
                }
            }

            // 9-Class Attempt Archetype Breakdown
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Attempt Behavior Breakdown", style = MaterialTheme.typography.titleMedium)
                        AttemptClass.entries.forEach { cls ->
                            val count = classCounts[cls] ?: 0
                            if (count > 0) {
                                val accent = when (cls) {
                                    AttemptClass.PERFECT, AttemptClass.SOLID, AttemptClass.SMART_SKIP -> AxiomEmerald
                                    AttemptClass.SLOW_WIN, AttemptClass.LUCKY_GUESS -> AxiomAmber
                                    else -> AxiomRose
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(cls.label, style = MaterialTheme.typography.labelLarge, color = accent)
                                        Text(cls.description, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = accent.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "$count",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = accent,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Weak vs Strong Subtopics
            if (subtopicStats.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Subtopic Strength (Weakest First)", style = MaterialTheme.typography.titleMedium)
                            subtopicStats.forEach { (name, pct, cnt) ->
                                val barColor = when {
                                    pct >= 75 -> AxiomEmerald
                                    pct >= 45 -> AxiomAmber
                                    else -> AxiomRose
                                }
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.width(8.dp))
                                        Text("$pct% ($cnt Q)", style = MaterialTheme.typography.labelMedium, color = barColor)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    LinearProgressIndicator(
                                        progress = { (pct / 100f).coerceIn(0f, 1f) },
                                        color = barColor,
                                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Tag-wise Timing vs Ideal Time
            if (tagTimingStats.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Time Spent by Question Tag", style = MaterialTheme.typography.titleMedium)
                            tagTimingStats.take(10).forEach { (tag, actual, ideal) ->
                                val over = actual > ideal * 1.25
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = tag.replace('_', ' '),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${String.format("%.1f", actual)}s avg (ideal ${String.format("%.0f", ideal)}s)",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (over) AxiomRose else AxiomCyan
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpiBox(
    title: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, color = accent)
            Spacer(Modifier.height(2.dp))
            Text(sub, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
