package com.yashraj.axiom.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yashraj.axiom.data.AxiomLogEntry
import com.yashraj.axiom.data.AxiomLogger
import com.yashraj.axiom.data.LogLevel
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomRose

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DevLogOverlay(
    logs: List<AxiomLogEntry>,
    onOpenDevPage: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var selectedFilter by remember { mutableStateOf(LogLevel.VERBOSE) }

    val filtered = remember(logs, selectedFilter) {
        when (selectedFilter) {
            LogLevel.VERBOSE -> logs
            LogLevel.WARNING -> logs.filter { it.level == LogLevel.WARNING || it.level == LogLevel.ERROR }
            LogLevel.ERROR -> logs.filter { it.level == LogLevel.ERROR }
        }.reversed()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0A0F1C),
            border = BorderStroke(1.dp, AxiomAmber.copy(alpha = 0.45f)),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.82f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BugReport,
                        contentDescription = null,
                        tint = AxiomAmber,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Axiom Dev Console",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White
                        )
                        Text(
                            text = "${filtered.size} log(s) · Long-press any line to copy",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    IconButton(onClick = {
                        val allText = filtered.reversed().joinToString("\n") { it.formatForCopy() }
                        copyToClipboard(context, "Axiom Logs", allText.ifBlank { "(empty)" })
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy all logs", tint = AxiomCyan)
                    }
                    IconButton(onClick = { AxiomLogger.clear() }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Clear logs", tint = Color(0xFF94A3B8))
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close dev console", tint = Color.White)
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Filter Chips: Verbose / Warning / Errors Only
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LogLevel.entries.forEach { lvl ->
                        val active = selectedFilter == lvl
                        val color = when (lvl) {
                            LogLevel.VERBOSE -> AxiomCyan
                            LogLevel.WARNING -> AxiomAmber
                            LogLevel.ERROR -> AxiomRose
                        }
                        Surface(
                            onClick = { selectedFilter = lvl },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) color.copy(alpha = 0.22f) else Color(0xFF141C2E),
                            border = BorderStroke(1.dp, if (active) color else Color(0xFF28334A)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = lvl.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) color else Color(0xFF94A3B8)
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Log List
                if (filtered.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No ${selectedFilter.label.lowercase()} logs recorded yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF64748B)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(Color(0xFF060A12), RoundedCornerShape(14.dp)),
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.id }) { entry ->
                            val badgeColor = when (entry.level) {
                                LogLevel.VERBOSE -> AxiomCyan
                                LogLevel.WARNING -> AxiomAmber
                                LogLevel.ERROR -> AxiomRose
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0F1626),
                                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.28f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            copyToClipboard(context, "Axiom Log Entry", entry.formatForCopy())
                                        }
                                    )
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = entry.level.shortTag,
                                            color = badgeColor,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp
                                        )
                                        Text(
                                            text = "${entry.timestamp} · ${entry.tag}",
                                            color = Color(0xFF94A3B8),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = entry.message,
                                        color = Color(0xFFF1F5F9),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                    if (!entry.details.isNullOrBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = entry.details,
                                            color = badgeColor.copy(alpha = 0.9f),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (onOpenDevPage != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = {
                            onDismiss()
                            onOpenDevPage()
                        }) {
                            Text("Open Full Dev Tools Page", color = AxiomAmber)
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Close", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
}
