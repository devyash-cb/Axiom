package com.yashraj.axiom.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Functions
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.R
import com.yashraj.axiom.data.ChapterItem
import com.yashraj.axiom.data.StartMode
import com.yashraj.axiom.ui.components.StartChapterSheet
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomEmerald
import com.yashraj.axiom.ui.theme.AxiomIndigo
import com.yashraj.axiom.ui.theme.subjectAccentColor
import com.yashraj.axiom.ui.viewmodel.AxiomUiState

@Composable
fun HomeScreen(
    state: AxiomUiState,
    onSelectSubject: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onStartChapter: (ChapterItem, StartMode) -> Unit,
    onOpenChapterAnalysis: (String) -> Unit,
    onGoToSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingChapter by remember { mutableStateOf<ChapterItem?>(null) }

    val subjects = remember(state.chapters) {
        listOf("All") + state.chapters.map { it.subject }.distinct().sorted()
    }

    val filteredChapters = remember(state.chapters, state.selectedSubject, state.searchQuery) {
        state.chapters.filter { ch ->
            val matchSubject = state.selectedSubject == "All" || ch.subject.equals(state.selectedSubject, true)
            val q = state.searchQuery.trim()
            val matchQuery = q.isEmpty() ||
                ch.title.contains(q, ignoreCase = true) ||
                ch.subject.contains(q, ignoreCase = true) ||
                ch.subtitle.contains(q, ignoreCase = true)
            matchSubject && matchQuery
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Header Card with Custom SVG Logo
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                AxiomIndigo.copy(alpha = 0.24f),
                                AxiomCyan.copy(alpha = 0.12f),
                                MaterialTheme.colorScheme.surface
                            )
                        )
                    )
                    .padding(20.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_axiom_logo),
                                contentDescription = "Axiom Logo",
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Column {
                                Text(
                                    text = "Axiom",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                val greet = state.settings.userName.trim()
                                if (greet.isNotEmpty()) {
                                    Text(
                                        text = "Hi, $greet",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = AxiomCyan
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = onGoToSettings,
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (state.isApiActive) AxiomCyan else if (state.loadedModelName != null) AxiomEmerald else AxiomAmber)
                                )
                                Text(
                                    text = when {
                                        state.isApiActive -> "API Ready"
                                        state.loadedModelName != null -> "Local AI"
                                        else -> "Setup AI"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Text(
                        text = "${state.chapters.size} chapters · ${state.progressSnapshot.sessions.size} practice session(s) · ${state.ragChunkCount} RAG chunks",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Search Bar
        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Search chapters or topics...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Subject Selector Pills
        item {
            Column {
                Text(
                    text = "Select Subject",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(subjects) { subject ->
                        val selected = state.selectedSubject == subject
                        val accent = if (subject == "All") AxiomIndigo else subjectAccentColor(subject)
                        val count = if (subject == "All") state.chapters.size
                        else state.chapters.count { it.subject == subject }

                        Surface(
                            onClick = { onSelectSubject(subject) },
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) accent else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, if (selected) accent else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = subject,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) Color.White.copy(alpha = 0.22f) else accent.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = count.toString(),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) Color.White else accent,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Section Label
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (state.selectedSubject == "All") "All Chapters" else "${state.selectedSubject} Chapters",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${filteredChapters.size} shown",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Chapter Cards (with direct Analysis shortcut button!)
        if (filteredChapters.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("No matching chapters", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Try a different search or attach your study HTML ZIPs in Settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredChapters, key = { it.id }) { chapter ->
                val attemptCount = state.progressSnapshot.attempts.count { it.chapterId == chapter.id }
                ChapterCard(
                    chapter = chapter,
                    attemptCount = attemptCount,
                    onClick = { pendingChapter = chapter },
                    onOpenAnalysis = { onOpenChapterAnalysis(chapter.id) }
                )
            }
        }
    }

    pendingChapter?.let { chapter ->
        StartChapterSheet(
            chapter = chapter,
            onDismiss = { pendingChapter = null },
            onSelectMode = { mode ->
                pendingChapter = null
                onStartChapter(chapter, mode)
            }
        )
    }
}

@Composable
private fun ChapterCard(
    chapter: ChapterItem,
    attemptCount: Int,
    onClick: () -> Unit,
    onOpenAnalysis: () -> Unit
) {
    val accent = subjectAccentColor(chapter.subject)
    val icon: ImageVector = when {
        "chem" in chapter.subject.lowercase() -> Icons.Rounded.Science
        "math" in chapter.subject.lowercase() -> Icons.Rounded.Functions
        else -> Icons.Rounded.MenuBook
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(chapter.subject, style = MaterialTheme.typography.labelMedium, color = accent)
                    chapter.lastMode?.let { mode ->
                        Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(
                                text = mode.badgeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = chapter.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (attemptCount > 0) "$attemptCount Q analyzed · ${chapter.subtitle}" else chapter.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Direct Chapter Analysis Shortcut Button
            IconButton(onClick = onOpenAnalysis) {
                Icon(
                    imageVector = Icons.Rounded.BarChart,
                    contentDescription = "Open chapter analysis",
                    tint = if (attemptCount > 0) AxiomCyan else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "Open chapter",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
