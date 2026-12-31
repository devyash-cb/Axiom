package com.yashraj.axiom

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yashraj.axiom.data.AxiomLogger
import com.yashraj.axiom.data.LogLevel
import com.yashraj.axiom.ui.components.DevLogOverlay
import com.yashraj.axiom.ui.components.DraggableDevBall
import com.yashraj.axiom.ui.screens.AnalysisScreen
import com.yashraj.axiom.ui.screens.DevScreen
import com.yashraj.axiom.ui.screens.HomeScreen
import com.yashraj.axiom.ui.screens.ReaderScreen
import com.yashraj.axiom.ui.screens.SettingsScreen
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomIndigo
import com.yashraj.axiom.ui.theme.AxiomTheme
import com.yashraj.axiom.ui.viewmodel.AxiomViewModel

@Composable
fun AxiomApp(viewModel: AxiomViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val logs by AxiomLogger.logs.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showDevLogs by remember { mutableStateOf(false) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }

    val isDev = state.settings.isDevMode
    if (!isDev && selectedTab == 3) {
        selectedTab = 0
    }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    AxiomTheme(themeMode = state.settings.themeMode) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { rootSize = it }
        ) {
            val activeSession = state.activeSession

            if (activeSession != null) {
                ReaderScreen(
                    session = activeSession,
                    state = state,
                    kokoroTtsEngine = viewModel.kokoroTtsEngine,
                    interceptRequest = viewModel::interceptWebRequest,
                    onLoadChapterProgress = viewModel::loadRawChapterProgress,
                    onSaveChapterProgress = viewModel::onHtmlSaveChapterProgress,
                    onStartPracticeSession = viewModel::onStartPracticeSession,
                    onRecordQuestionAttempt = viewModel::onRecordQuestionAttempt,
                    onEndPracticeSession = viewModel::onEndPracticeSession,
                    onUpdatePageMetadata = viewModel::updatePageMetadata,
                    onSelectResponseMode = viewModel::setAiResponseMode,
                    onSelectTargetModel = viewModel::setAiTargetModel,
                    onSetCircledSelection = viewModel::setCircledSelection,
                    onSendAiPrompt = viewModel::sendAiPrompt,
                    onStopGeneration = viewModel::stopGeneration,
                    onNewAiSession = viewModel::startNewAiSession,
                    onOpenPastAiSession = viewModel::openPastAiSession,
                    onDeletePastAiSession = viewModel::deletePastAiSession,
                    onBack = viewModel::closeChapter
                )
            } else {
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .statusBarsPadding()
                    ) {
                        when (selectedTab) {
                            0 -> HomeScreen(
                                state = state,
                                onSelectSubject = viewModel::selectSubject,
                                onSearchChange = viewModel::updateSearchQuery,
                                onStartChapter = viewModel::openChapter,
                                onOpenChapterAnalysis = { chapterId ->
                                    viewModel.setAnalysisChapterFilter(chapterId)
                                    selectedTab = 1
                                },
                                onGoToSettings = { selectedTab = 2 }
                            )
                            1 -> AnalysisScreen(
                                state = state,
                                onSelectChapterFilter = viewModel::setAnalysisChapterFilter
                            )
                            2 -> SettingsScreen(
                                state = state,
                                onUpdateUserName = viewModel::updateUserName,
                                onAddZip = viewModel::addZipSource,
                                onRemoveZip = viewModel::removeZipSource,
                                onSelectModelFolder = viewModel::setModelFolder,
                                onRescanModels = viewModel::rescanModelFolder,
                                onSelectModel = viewModel::selectAndLoadModel,
                                onUnloadModel = viewModel::unloadModel,
                                onUpdateSubjectAdapter = viewModel::updateSubjectAdapterConfig,
                                onAddRagFile = viewModel::addRagFile,
                                onAddRagFolder = viewModel::addRagFolder,
                                onRemoveRagSource = viewModel::removeRagSource,
                                onReindexRag = { viewModel.reindexRag() },
                                onUpdateApiConfig = viewModel::updateApiConfig,
                                onSetResponseMode = viewModel::setAiResponseMode,
                                onUpdateParams = viewModel::updateInferenceParams,
                                onToggleUnloadWebView = viewModel::setUnloadWebViewForLocalAi,
                                onSetTheme = viewModel::setThemeMode,
                                onToggleStarters = viewModel::setShowStarterChapters,
                                onImportKokoroModelFolder = viewModel::importKokoroModelFolder,
                                onRemoveKokoroModel = viewModel::removeKokoroModel,
                                onUpdateKokoroDefaults = viewModel::updateKokoroDefaults,
                                onTestKokoroVoice = viewModel::testKokoroVoice
                            )
                            3 -> if (isDev) {
                                DevScreen(
                                    state = state,
                                    lastNativeError = viewModel.getLastNativeError(),
                                    onRunLocalPing = viewModel::runLocalModelPing,
                                    onToggleSimulate503 = viewModel::setSimulateApi503,
                                    onOpenLogConsole = { showDevLogs = true },
                                    onClearAnalytics = viewModel::clearAllAnalytics,
                                    onClearAiSessions = viewModel::clearAllAiSessions
                                )
                            }
                        }

                        FloatingPillNavBar(
                            selectedTab = selectedTab,
                            showDevTab = isDev,
                            onSelectTab = { selectedTab = it },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 16.dp)
                        )
                    }
                }
            }

            // Global Hovering Draggable Dev Ball (only when Name == devyash)
            if (isDev) {
                DraggableDevBall(
                    containerSize = rootSize,
                    errorCount = logs.count { it.level == LogLevel.ERROR },
                    onClick = { showDevLogs = true }
                )
            }

            if (isDev && showDevLogs) {
                DevLogOverlay(
                    logs = logs,
                    onOpenDevPage = if (activeSession == null) {
                        { selectedTab = 3 }
                    } else null,
                    onDismiss = { showDevLogs = false }
                )
            }
        }
    }
}

@Composable
private fun FloatingPillNavBar(
    selectedTab: Int,
    showDevTab: Boolean,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        shadowElevation = 10.dp,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillTabItem("Home", Icons.Rounded.Home, selectedTab == 0, AxiomIndigo) { onSelectTab(0) }
            PillTabItem("Analysis", Icons.Rounded.BarChart, selectedTab == 1, AxiomIndigo) { onSelectTab(1) }
            PillTabItem("Settings", Icons.Rounded.Settings, selectedTab == 2, AxiomIndigo) { onSelectTab(2) }
            if (showDevTab) {
                PillTabItem("Dev", Icons.Rounded.BugReport, selectedTab == 3, AxiomAmber) { onSelectTab(3) }
            }
        }
    }
}

@Composable
private fun PillTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) activeColor else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (selected) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
            }
        }
    }
}
