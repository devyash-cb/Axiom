package com.yashraj.axiom.ui.screens

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomEmerald
import com.yashraj.axiom.ui.theme.AxiomRose
import com.yashraj.axiom.ui.viewmodel.AxiomUiState

@Composable
fun DevScreen(
    state: AxiomUiState,
    lastNativeError: String,
    onRunLocalPing: () -> Unit,
    onToggleSimulate503: (Boolean) -> Unit,
    onOpenLogConsole: () -> Unit,
    onClearAnalytics: () -> Unit,
    onClearAiSessions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val memInfo = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val availMb = mi.availMem / (1024 * 1024)
        val totalMb = mi.totalMem / (1024 * 1024)
        "$availMb MB free / $totalMb MB total · ${Runtime.getRuntime().availableProcessors()} CPU cores"
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Dev Tools (devyash)",
                style = MaterialTheme.typography.displaySmall,
                color = AxiomAmber
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = memInfo,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Native llama.cpp diagnostics
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, AxiomAmber.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Local Model & JNI Diagnostics", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Compiled with llama.cpp: ${state.isNativeLlamaAvailable}\nCPU: ${state.cpuTopologySummary}\nLoaded model: ${state.loadedModelName ?: "None"}\nActive Subject Adapter: ${state.activeSubjectAdapterName ?: "None"}\nThreads: ${if (state.settings.nThreads <= 0) "AUTO" else state.settings.nThreads} · n_ctx: ${state.settings.nCtx} · max_tokens: ${if (state.settings.maxTokens <= 0) "UNRESTRICTED" else state.settings.maxTokens}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (lastNativeError.isNotBlank()) {
                        Text(
                            text = "Last native error: $lastNativeError",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = AxiomRose
                        )
                    }
                    state.devPingResult?.let { res ->
                        Text(
                            text = res,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = if (res.startsWith("OK")) AxiomEmerald else AxiomRose
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onRunLocalPing,
                            enabled = !state.isDevPingRunning,
                            colors = ButtonDefaults.buttonColors(containerColor = AxiomAmber, contentColor = Color(0xFF0A0D14)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (state.isDevPingRunning) "Testing..." else "Test 16-Token Ping")
                        }
                        FilledTonalButton(onClick = onOpenLogConsole, modifier = Modifier.weight(1f)) {
                            Text("Open Log Console")
                        }
                    }
                }
            }
        }

        // API 503 Failover Simulator
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("API 503 Failover Simulator", style = MaterialTheme.typography.titleMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Force 503 on ${state.settings.apiModelId} → test ${state.settings.fallbackApiModelId}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = state.settings.simulateApi503,
                            onCheckedChange = onToggleSimulate503
                        )
                    }
                }
            }
        }

        // Last Scoped RAG Prompt Inspector
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Last Scoped RAG Prompt Sent", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = state.lastRagPromptPreview.ifBlank { "(Send an AI prompt to inspect exact scoped metadata + RAG chunks)" },
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = AxiomCyan
                    )
                }
            }
        }

        // Storage & Reset Actions
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Local Stores", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Saved Sessions: ${state.progressSnapshot.sessions.size} · Attempts: ${state.progressSnapshot.attempts.size} · AI Chats: ${state.aiSessions.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onClearAnalytics, modifier = Modifier.weight(1f)) {
                            Text("Clear Analytics")
                        }
                        OutlinedButton(onClick = onClearAiSessions, modifier = Modifier.weight(1f)) {
                            Text("Clear AI History")
                        }
                    }
                }
            }
        }
    }
}
