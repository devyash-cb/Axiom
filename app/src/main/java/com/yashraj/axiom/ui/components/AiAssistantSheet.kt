package com.yashraj.axiom.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.data.AiChatSession
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.AiTargetModel
import com.yashraj.axiom.data.ChatMessage
import com.yashraj.axiom.data.CircledSelection
import com.yashraj.axiom.data.PageMetadata
import com.yashraj.axiom.data.RagHit
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomEmerald
import com.yashraj.axiom.ui.theme.AxiomIndigo
import com.yashraj.axiom.ui.theme.AxiomRose
import com.yashraj.axiom.ui.theme.AxiomViolet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantSheet(
    chapterTitle: String,
    pageMetadata: PageMetadata,
    activeEngineLabel: String,
    isApiActive: Boolean,
    ragChunkCount: Int,
    responseMode: AiResponseMode,
    targetModel: AiTargetModel,
    primaryCloudModelName: String,
    fallbackCloudModelName: String,
    circledSelection: CircledSelection?,
    messages: List<ChatMessage>,
    pastSessions: List<AiChatSession>,
    isGenerating: Boolean,
    generationStage: String?,
    generationProgressPct: Int,
    onSelectResponseMode: (AiResponseMode) -> Unit,
    onSelectTargetModel: (AiTargetModel) -> Unit,
    onClearCircledSelection: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onNewSession: () -> Unit,
    onOpenPastSession: (AiChatSession) -> Unit,
    onDeletePastSession: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var input by remember { mutableStateOf("") }
    var showHistory by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty() && !showHistory) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(AxiomIndigo, AxiomCyan))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }

                Spacer(Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (showHistory) "Past AI Sessions (${pastSessions.size})" else "Axiom Hybrid AI",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = activeEngineLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isApiActive) AxiomCyan else AxiomEmerald,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(onClick = { showHistory = !showHistory }) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = "Past sessions",
                        tint = if (showHistory) AxiomCyan else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = {
                    showHistory = false
                    onNewSession()
                }) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "New AI session",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (showHistory) {
                Spacer(Modifier.height(10.dp))
                if (pastSessions.isEmpty()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No past AI sessions saved yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(pastSessions, key = { it.id }) { sess ->
                            Surface(
                                onClick = {
                                    onOpenPastSession(sess)
                                    showHistory = false
                                },
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${sess.chapterTitle}${if (sess.topicLabel.isNotBlank()) " · ${sess.topicLabel}" else ""}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = AxiomCyan,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = sess.messages.firstOrNull { it.isUser }?.content ?: "AI Session",
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${sess.messages.size} messages · ${fmt.format(Date(sess.updatedAtMs))}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { onDeletePastSession(sess.id) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Delete session")
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(8.dp))

                // Fast / Thorough / Auto Segmented Control
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AiResponseMode.entries.forEach { mode ->
                            val selected = responseMode == mode
                            Surface(
                                onClick = { onSelectResponseMode(mode) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) AxiomIndigo else Color.Transparent,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(modifier = Modifier.padding(vertical = 7.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Scoped Context Pill (Chapter + Active Topic/Subtopic + RAG count)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.weight(1f)
                    ) {
                        val scopeText = buildString {
                            append(chapterTitle)
                            if (pageMetadata.topic.isNotBlank()) append(" · ${pageMetadata.topic}")
                            if (pageMetadata.subtopic.isNotBlank()) append(" / ${pageMetadata.subtopic}")
                        }
                        Text(
                            text = scopeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(
                            text = "RAG: $ragChunkCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ragChunkCount > 0) AxiomCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                // Live Local Prefill / Progress Bar
                if (isGenerating && !generationStage.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(generationStage, style = MaterialTheme.typography.labelMedium, color = AxiomCyan)
                            if (generationProgressPct > 0) {
                                Text("$generationProgressPct%", style = MaterialTheme.typography.labelMedium, color = AxiomCyan)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { (generationProgressPct / 100f).coerceIn(0.05f, 1f) },
                            color = AxiomCyan,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp))
                        )
                    }
                }

                // Circled Region Preview
                if (circledSelection != null) {
                    Spacer(Modifier.height(8.dp))
                    CircledPreviewBanner(selection = circledSelection, onClear = onClearCircledSelection)
                }

                Spacer(Modifier.height(8.dp))

                // Messages
                if (messages.isEmpty()) {
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (circledSelection != null) "Ask about your circled region"
                            else "Ask anything about $chapterTitle",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(responseMode.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(14.dp))
                        val suggestions = if (circledSelection != null) {
                            listOf("Explain what I circled step-by-step", "What is the JEE trap here?", "Summarize this part in 3 bullets")
                        } else {
                            listOf("Explain this topic simply", "Give 2 JEE Mains traps here", "Key formulas to memorize")
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(suggestions) { prompt ->
                                Surface(
                                    onClick = { onSendPrompt(prompt) },
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                                ) {
                                    Text(prompt, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            ChatBubble(msg)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Model Target Selector Bar (Offline / 31B Cloud / 26B Cloud / Auto)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AiTargetModel.entries.forEach { target ->
                        val selected = target == targetModel
                        val label = when (target) {
                            AiTargetModel.AUTO -> "Auto"
                            AiTargetModel.OFFLINE -> "Offline"
                            AiTargetModel.ONLINE_PRIMARY -> primaryCloudModelName.substringAfterLast('/').removeSuffix("-it").replace("gemma-", "G")
                            AiTargetModel.ONLINE_FALLBACK -> fallbackCloudModelName.substringAfterLast('/').removeSuffix("-it").replace("gemma-", "G")
                        }
                        Surface(
                            onClick = { onSelectTargetModel(target) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) AxiomIndigo else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            border = BorderStroke(
                                1.dp,
                                if (selected) AxiomIndigo else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Input Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = {
                            Text(if (circledSelection != null) "Ask about the circled part..." else "Ask Axiom (${responseMode.label})...")
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(18.dp),
                        maxLines = 3
                    )

                    Surface(
                        onClick = {
                            if (isGenerating) {
                                onStopGeneration()
                            } else if (input.isNotBlank()) {
                                val prompt = input
                                input = ""
                                onSendPrompt(prompt)
                            }
                        },
                        shape = CircleShape,
                        color = if (isGenerating) MaterialTheme.colorScheme.error else AxiomIndigo,
                        modifier = Modifier.size(50.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isGenerating) Icons.Rounded.Stop else Icons.Rounded.Send,
                                contentDescription = if (isGenerating) "Stop" else "Send",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CircledPreviewBanner(selection: CircledSelection, onClear: () -> Unit) {
    val bitmap = remember(selection.pngBytes) {
        selection.pngBytes?.let { bytes -> runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() }
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AxiomCyan.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, AxiomCyan.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Circled crop",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(10.dp))
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Circled Region + Targeted RAG", style = MaterialTheme.typography.labelLarge, color = AxiomCyan)
                Text(
                    text = selection.extractedText.ifBlank { "Image crop ready for visual AI" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onClear) {
                Icon(Icons.Rounded.Close, contentDescription = "Remove circled crop")
            }
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val isUser = message.isUser
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = if (isUser) AxiomIndigo else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(0.92f)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                if (!isUser && (message.modeBadge != null || message.engineBadge != null)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        message.modeBadge?.let { badge ->
                            val badgeColor = when (badge) {
                                "Fast" -> AxiomAmber
                                "Thorough" -> AxiomViolet
                                else -> AxiomCyan
                            }
                            Surface(shape = RoundedCornerShape(999.dp), color = badgeColor.copy(alpha = 0.18f)) {
                                Text(badge, style = MaterialTheme.typography.labelMedium, color = badgeColor, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                            }
                        }
                        message.engineBadge?.let { eng ->
                            Text(eng, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (!isUser && !message.statusNote.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = AxiomAmber.copy(alpha = 0.16f),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Text(
                            text = message.statusNote,
                            style = MaterialTheme.typography.labelMedium,
                            color = AxiomAmber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (isUser && message.hasImageAttachment) {
                    Text("[Circled region attached]", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(bottom = 4.dp))
                }

                Text(
                    text = message.content.ifEmpty { if (message.isStreaming) "Thinking..." else "" } +
                        if (message.isStreaming && message.content.isNotEmpty()) " ▍" else "",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isUser) Color.White else MaterialTheme.colorScheme.onSurface
                )

                if (!isUser && !message.devErrorDetail.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AxiomRose.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, AxiomRose.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "DEV ERROR: ${message.devErrorDetail}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = AxiomRose,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                if (message.isBackgroundThoroughPending) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("Preparing thorough explanation in background…", style = MaterialTheme.typography.labelMedium, color = AxiomViolet)
                    }
                }

                if (message.ragHits.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    RagSourcesAccordion(hits = message.ragHits)
                }
            }
        }
    }
}

@Composable
private fun RagSourcesAccordion(hits: List<RagHit>) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.Description, contentDescription = null, tint = AxiomCyan, modifier = Modifier.size(15.dp))
            Text(
                text = if (expanded) "Hide ${hits.size} targeted RAG source(s)" else "Used ${hits.size} targeted RAG source(s)",
                style = MaterialTheme.typography.labelMedium,
                color = AxiomCyan
            )
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                hits.forEach { hit ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(hit.sourceName, style = MaterialTheme.typography.labelMedium, color = AxiomCyan)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = hit.snippet.take(220) + if (hit.snippet.length > 220) "…" else "",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
