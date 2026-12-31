package com.yashraj.axiom.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.BuildConfig
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.AppThemeMode
import com.yashraj.axiom.data.SubjectAdapterMode
import com.yashraj.axiom.data.ModelFileEntry
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomEmerald
import com.yashraj.axiom.ui.theme.AxiomIndigo
import com.yashraj.axiom.ui.theme.AxiomViolet
import com.yashraj.axiom.ui.viewmodel.AxiomUiState
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: AxiomUiState,
    onUpdateUserName: (String) -> Unit,
    onAddZip: (Uri) -> Unit,
    onRemoveZip: (String) -> Unit,
    onSelectModelFolder: (Uri) -> Unit,
    onRescanModels: () -> Unit,
    onSelectModel: (ModelFileEntry) -> Unit,
    onUnloadModel: () -> Unit,
    onUpdateSubjectAdapter: (SubjectAdapterMode?, String?, Boolean, String?, Boolean, String?, Boolean, Float?) -> Unit,
    onAddRagFile: (Uri) -> Unit,
    onAddRagFolder: (Uri) -> Unit,
    onRemoveRagSource: (String) -> Unit,
    onReindexRag: () -> Unit,
    onUpdateApiConfig: (String?, String?, String?, Boolean?) -> Unit,
    onSetResponseMode: (AiResponseMode) -> Unit,
    onUpdateParams: (Int?, Int?, Float?, Int?, Int?) -> Unit,
    onToggleUnloadWebView: (Boolean) -> Unit,
    onSetTheme: (AppThemeMode) -> Unit,
    onToggleStarters: (Boolean) -> Unit,
    onImportKokoroModelFolder: (Uri) -> Unit,
    onRemoveKokoroModel: (String) -> Unit,
    onUpdateKokoroDefaults: (String?, String?, Float?) -> Unit,
    onTestKokoroVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var nameInput by remember(state.settings.userName) { mutableStateOf(state.settings.userName) }
    var apiKeyInput by remember(state.settings.geminiApiKey) { mutableStateOf(state.settings.geminiApiKey) }
    var modelIdInput by remember(state.settings.apiModelId) { mutableStateOf(state.settings.apiModelId) }
    var fallbackModelInput by remember(state.settings.fallbackApiModelId) { mutableStateOf(state.settings.fallbackApiModelId) }
    var showApiKey by remember { mutableStateOf(false) }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onAddZip(uri) }
    val modelFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onSelectModelFolder(uri) }
    val ragFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) onAddRagFile(uri) }
    val ragFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onAddRagFolder(uri) }
    val kokoroFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) onImportKokoroModelFolder(uri) }
    var kokoroVoiceInput by remember(state.settings.defaultKokoroVoice) { mutableStateOf(state.settings.defaultKokoroVoice) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Profile · Hybrid 31B/27B API · Fast On-Device GGUF · Modular ZIPs",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // 0. Profile & Display Name (unlocks Dev Mode when set to devyash)
        item {
            SettingsSectionCard(
                title = "Profile",
                subtitle = "Personalize your study workspace.",
                icon = Icons.Rounded.Person,
                accent = AxiomCyan
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Your Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(onClick = { onUpdateUserName(nameInput) }) {
                        Text("Save")
                    }
                }
                if (state.settings.isDevMode) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Developer Mode active — Dev tab & hovering Dev Ball enabled.",
                        style = MaterialTheme.typography.labelMedium,
                        color = AxiomAmber
                    )
                }
            }
        }

        // 1. Storage Permission Banner
        if (!state.hasAllFilesAccess) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = AxiomAmber.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AxiomAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = AxiomAmber)
                            Spacer(Modifier.width(10.dp))
                            Text("Grant Storage Access for Zero-Copy Models", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Allow All-Files Access so Axiom can memory-map GGUF models directly from device storage without copying.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                    context.startActivity(intent)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AxiomAmber, contentColor = Color(0xFF0A0D14))
                        ) {
                            Icon(Icons.Rounded.Storage, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Grant Storage Permission")
                        }
                    }
                }
            }
        }

        // 2. Hybrid AI & 503 Dual-Model Fallback
        item {
            SettingsSectionCard(
                title = "Hybrid AI & 503 Fallback",
                subtitle = "Uses primary API model online; immediately fails over to fallback model on 503 high demand.",
                icon = Icons.Rounded.AutoAwesome,
                accent = AxiomIndigo
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (state.isApiActive) AxiomCyan.copy(alpha = 0.14f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Active: ${state.activeEngineLabel}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (state.isApiActive) AxiomCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Auto-use API when online", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.settings.preferApiWhenOnline,
                        onCheckedChange = { onUpdateApiConfig(null, null, null, it) }
                    )
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    label = { Text("Google AI Studio API Key") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = null)
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = modelIdInput,
                    onValueChange = { modelIdInput = it },
                    label = { Text("Primary API Model (e.g. gemma-4-31b-it)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = fallbackModelInput,
                    onValueChange = { fallbackModelInput = it },
                    label = { Text("503 Fallback Model (e.g. gemma-4-26b-a4b-it)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = { onUpdateApiConfig(apiKeyInput, modelIdInput, fallbackModelInput, null) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save API Settings")
                }

                Spacer(Modifier.height(14.dp))
                Text("Default Response Mode", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiResponseMode.entries.forEach { mode ->
                        val selected = state.settings.aiResponseMode == mode
                        Surface(
                            onClick = { onSetResponseMode(mode) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) AxiomIndigo else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. On-Device AI Model Folder (Zero-Copy) + WebView Unload Power Mode
        item {
            SettingsSectionCard(
                title = "On-Device AI Model (Zero-Copy)",
                subtitle = "Reads .gguf directly from storage via mmap. Use 4 threads on 8-core phones to avoid efficiency-core stalls.",
                icon = Icons.Rounded.Memory,
                accent = AxiomCyan
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Unload WebView for Max AI Power", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Caches page state & frees WebView RAM while AI is open",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.unloadWebViewForLocalAi,
                        onCheckedChange = onToggleUnloadWebView
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { modelFolderPicker.launch(null) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Choose Model Folder")
                    }
                    if (state.settings.modelFolderPath != null) {
                        IconButton(onClick = onRescanModels) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Rescan folder")
                        }
                    }
                }

                state.settings.modelFolderPath?.let { path ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = path,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = AxiomCyan,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (state.isModelLoading) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(state.modelStatusMessage ?: "Loading model...", style = MaterialTheme.typography.bodyMedium)
                    }
                } else if (state.modelStatusMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = state.modelStatusMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (state.loadedModelName != null) AxiomEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (state.discoveredModels.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.discoveredModels.forEach { entry ->
                            val isLoaded = state.loadedModelName == entry.name
                            Surface(
                                onClick = { if (!state.isModelLoading) onSelectModel(entry) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isLoaded) AxiomEmerald.copy(alpha = 0.14f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                border = BorderStroke(1.dp, if (isLoaded) AxiomEmerald else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(entry.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${entry.sizeFormatted} · Direct Storage", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (isLoaded) Icon(Icons.Rounded.CheckCircle, contentDescription = "Loaded", tint = AxiomEmerald)
                                }
                            }
                        }
                    }
                    if (state.loadedModelName != null) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = onUnloadModel, modifier = Modifier.fillMaxWidth()) {
                            Text("Unload Active Model")
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                if (state.cpuTopologySummary.isNotBlank()) {
                    Text(
                        text = "CPU: ${state.cpuTopologySummary}",
                        style = MaterialTheme.typography.labelMedium,
                        color = AxiomCyan
                    )
                    Spacer(Modifier.height(6.dp))
                }

                val threadLabel = if (state.settings.nThreads <= 0) "Auto (Optimal Big Cores)" else "${state.settings.nThreads} threads"
                Text("CPU Decode Threads: $threadLabel", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = state.settings.nThreads.coerceIn(0, 8).toFloat(),
                    onValueChange = { onUpdateParams(it.roundToInt(), null, null, null, null) },
                    valueRange = 0f..8f,
                    steps = 7
                )

                Text("Context Window: ${state.settings.nCtx} tokens (8K+ input & RAG)", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = state.settings.nCtx.coerceIn(2048, 16384).toFloat(),
                    onValueChange = { onUpdateParams(null, (it / 2048f).roundToInt() * 2048, null, null, null) },
                    valueRange = 2048f..16384f,
                    steps = 6
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Unrestricted Output Length", style = MaterialTheme.typography.labelLarge)
                        Text(
                            text = if (state.settings.maxTokens <= 0) "No token cap (stops naturally on EOS)" else "Capped at ${state.settings.maxTokens} tokens",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.settings.maxTokens <= 0,
                        onCheckedChange = { unrestricted ->
                            onUpdateParams(null, null, null, if (unrestricted) 0 else 1024, null)
                        }
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text("Temperature: ${String.format("%.2f", state.settings.temperature)}", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = state.settings.temperature,
                    onValueChange = { onUpdateParams(null, null, it, null, null) },
                    valueRange = 0.1f..1.1f
                )

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Subject SVD / LoRA Adapters (Qwen3-1.7B)",
                    style = MaterialTheme.typography.titleSmall,
                    color = AxiomViolet
                )
                Text(
                    text = "Hot-swap subject adapter GGUFs on top of your base model without reloading.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SubjectAdapterMode.entries.forEach { m ->
                        val active = state.settings.subjectAdapterMode == m
                        Surface(
                            onClick = { onUpdateSubjectAdapter(m, null, false, null, false, null, false, null) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (active) AxiomViolet else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = when (m) {
                                    SubjectAdapterMode.AUTO -> "Auto"
                                    SubjectAdapterMode.CHEMISTRY -> "Chem"
                                    SubjectAdapterMode.PHYSICS -> "Phys"
                                    SubjectAdapterMode.MATHEMATICS -> "Math"
                                    SubjectAdapterMode.NONE -> "Base"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                val adapters = state.discoveredModels
                listOf(
                    Triple("Chemistry", state.settings.chemistryAdapterPath, 0),
                    Triple("Physics", state.settings.physicsAdapterPath, 1),
                    Triple("Mathematics", state.settings.mathsAdapterPath, 2)
                ).forEach { (subj, currentPath, idx) ->
                    val currentName = currentPath?.substringAfterLast('/') ?: "Not assigned"
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("$subj Adapter", style = MaterialTheme.typography.labelLarge)
                            Text(
                                text = currentName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (currentPath != null) AxiomEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (adapters.isNotEmpty()) {
                            OutlinedButton(
                                onClick = {
                                    val nextIdx = (adapters.indexOfFirst { it.absolutePath == currentPath } + 1) % adapters.size
                                    val picked = adapters[nextIdx].absolutePath
                                    when (idx) {
                                        0 -> onUpdateSubjectAdapter(null, picked, false, null, false, null, false, null)
                                        1 -> onUpdateSubjectAdapter(null, null, false, picked, false, null, false, null)
                                        else -> onUpdateSubjectAdapter(null, null, false, null, false, picked, false, null)
                                    }
                                }
                            ) {
                                Text("Cycle GGUF")
                            }
                        }
                        if (currentPath != null) {
                            IconButton(
                                onClick = {
                                    when (idx) {
                                        0 -> onUpdateSubjectAdapter(null, null, true, null, false, null, false, null)
                                        1 -> onUpdateSubjectAdapter(null, null, false, null, true, null, false, null)
                                        else -> onUpdateSubjectAdapter(null, null, false, null, false, null, true, null)
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear $subj adapter")
                            }
                        }
                    }
                }

                Text("Adapter Scale: ${String.format("%.2f", state.settings.adapterScale)}", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = state.settings.adapterScale,
                    onValueChange = { onUpdateSubjectAdapter(null, null, false, null, false, null, false, it) },
                    valueRange = 0.2f..1.5f
                )
            }
        }

        // 4. Study Content ZIPs
        item {
            SettingsSectionCard(
                title = "Study Content ZIPs",
                subtitle = "Attach modular chapter ZIPs (index.html + html/, svg/, assets/, rag/, questions/).",
                icon = Icons.Rounded.FolderZip,
                accent = AxiomViolet
            ) {
                FilledTonalButton(
                    onClick = { zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Study ZIP")
                }

                if (state.settings.zipSources.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.settings.zipSources.forEach { src ->
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(src.displayName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        src.resolvedPath?.let { p ->
                                            Text(p, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    IconButton(onClick = { onRemoveZip(src.id) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Remove ZIP")
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Show built-in starter chapters", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.settings.showStarterChapters, onCheckedChange = onToggleStarters)
                }
            }
        }

        // 5. RAG Knowledge Base
        item {
            SettingsSectionCard(
                title = "Scoped RAG Knowledge Base",
                subtitle = "Targeted retrieval: only top chunks matching your question or circled part are sent.",
                icon = Icons.Rounded.LibraryBooks,
                accent = AxiomEmerald
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { ragFilePicker.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add File")
                    }
                    FilledTonalButton(onClick = { ragFolderPicker.launch(null) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Folder")
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (state.isIndexingRag) "Indexing RAG..." else "${state.ragChunkCount} chunks indexed",
                        style = MaterialTheme.typography.labelLarge,
                        color = AxiomEmerald
                    )
                    OutlinedButton(onClick = onReindexRag, enabled = !state.isIndexingRag) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Re-index")
                    }
                }

                if (state.settings.ragSources.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.settings.ragSources.forEach { src ->
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(src.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = { onRemoveRagSource(src.id) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Remove RAG source")
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text("Top-K RAG Passages: ${state.settings.ragTopK} (lean default: 2)", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = state.settings.ragTopK.toFloat(),
                    onValueChange = { onUpdateParams(null, null, null, null, it.roundToInt()) },
                    valueRange = 1f..4f,
                    steps = 2
                )
            }
        }

        // 5b. Kokoro Dynamic TTS (On-Device ONNX Speech)
        item {
            SettingsSectionCard(
                title = "Kokoro Dynamic TTS (On-Device)",
                subtitle = "Import extracted Kokoro ONNX folders so HTML pages can switch models, voices & speed live mid-speech",
                icon = Icons.Rounded.RecordVoiceOver,
                accent = AxiomCyan
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { kokoroFolderPicker.launch(null) },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = AxiomCyan)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import Kokoro Folder")
                    }
                    FilledTonalButton(onClick = onTestKokoroVoice) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Test")
                    }
                }

                if (state.settings.kokoroModels.isEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "No Kokoro model imported yet (using Android TTS fallback). Extract kokoro-int8-multi-lang-v1_0.tar.bz2 and select the folder containing model.int8.onnx, voices.bin, tokens.txt & espeak-ng-data.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                    state.settings.kokoroModels.forEach { model ->
                        val isSelected = state.settings.defaultKokoroModelId == model.id ||
                            (state.settings.defaultKokoroModelId.isNullOrBlank() && state.settings.kokoroModels.first().id == model.id)
                        Surface(
                            onClick = { onUpdateKokoroDefaults(model.id, null, null) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) AxiomCyan.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = if (isSelected) BorderStroke(1.dp, AxiomCyan) else null,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = model.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${model.modelFile} · ${model.sizeFormatted}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isSelected) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = "Default", tint = AxiomCyan, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onRemoveKokoroModel(model.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Quick Default Voice (HTML pages can override live)", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                val quickVoices = listOf("af_heart", "af_bella", "am_adam", "bf_emma", "hf_alpha", "hm_omega")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quickVoices.take(3).forEach { v ->
                        val active = state.settings.defaultKokoroVoice.equals(v, ignoreCase = true)
                        Surface(
                            onClick = {
                                kokoroVoiceInput = v
                                onUpdateKokoroDefaults(null, v, null)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) AxiomCyan else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(v, style = MaterialTheme.typography.labelMedium, color = if (active) Color.White else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quickVoices.drop(3).forEach { v ->
                        val active = state.settings.defaultKokoroVoice.equals(v, ignoreCase = true)
                        Surface(
                            onClick = {
                                kokoroVoiceInput = v
                                onUpdateKokoroDefaults(null, v, null)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) AxiomCyan else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(v, style = MaterialTheme.typography.labelMedium, color = if (active) Color.White else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = kokoroVoiceInput,
                        onValueChange = { kokoroVoiceInput = it },
                        label = { Text("Custom Voice ID (0–53 or name)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(onClick = { onUpdateKokoroDefaults(null, kokoroVoiceInput, null) }) {
                        Text("Apply")
                    }
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Default Speech Speed: ${String.format("%.2fx", state.settings.defaultKokoroSpeed)}",
                    style = MaterialTheme.typography.labelLarge
                )
                Slider(
                    value = state.settings.defaultKokoroSpeed,
                    onValueChange = { onUpdateKokoroDefaults(null, null, it) },
                    valueRange = 0.6f..1.8f
                )
            }
        }

        // 6. Appearance & Version
        item {
            SettingsSectionCard(
                title = "Appearance & Build",
                subtitle = "Axiom v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                icon = Icons.Rounded.Storage,
                accent = AxiomIndigo
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        val selected = state.settings.themeMode == mode
                        Surface(
                            onClick = { onSetTheme(mode) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) AxiomIndigo else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}
