package com.yashraj.axiom

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yashraj.axiom.ui.screens.HomeScreen
import com.yashraj.axiom.ui.screens.ReaderScreen
import com.yashraj.axiom.ui.screens.SettingsScreen
import com.yashraj.axiom.ui.theme.AxiomIndigo
import com.yashraj.axiom.ui.theme.AxiomTheme
import com.yashraj.axiom.ui.viewmodel.AxiomViewModel

@Composable
fun AxiomApp(viewModel: AxiomViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    AxiomTheme(themeMode = state.settings.themeMode) {
        val activeSession = state.activeSession

        if (activeSession != null) {
            BackHandler { viewModel.closeChapter() }
            ReaderScreen(
                session = activeSession,
                state = state,
                interceptRequest = viewModel::interceptWebRequest,
                onPageContextExtracted = viewModel::updateCurrentPageContext,
                onTogglePageContext = viewModel::toggleUsePageContext,
                onSelectResponseMode = viewModel::setAiResponseMode,
                onSetCircledSelection = viewModel::setCircledSelection,
                onSendAiPrompt = viewModel::sendAiPrompt,
                onStopGeneration = viewModel::stopGeneration,
                onClearChat = viewModel::clearChat,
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
                    if (selectedTab == 0) {
                        HomeScreen(
                            state = state,
                            onSelectSubject = viewModel::selectSubject,
                            onSearchChange = viewModel::updateSearchQuery,
                            onStartChapter = viewModel::openChapter,
                            onGoToSettings = { selectedTab = 1 }
                        )
                    } else {
                        SettingsScreen(
                            state = state,
                            onAddZip = viewModel::addZipSource,
                            onRemoveZip = viewModel::removeZipSource,
                            onSelectModelFolder = viewModel::setModelFolder,
                            onRescanModels = viewModel::rescanModelFolder,
                            onSelectModel = viewModel::selectAndLoadModel,
                            onUnloadModel = viewModel::unloadModel,
                            onAddRagFile = viewModel::addRagFile,
                            onAddRagFolder = viewModel::addRagFolder,
                            onRemoveRagSource = viewModel::removeRagSource,
                            onReindexRag = { viewModel.reindexRag() },
                            onUpdateApiConfig = viewModel::updateApiConfig,
                            onSetResponseMode = viewModel::setAiResponseMode,
                            onUpdateParams = viewModel::updateInferenceParams,
                            onSetTheme = viewModel::setThemeMode,
                            onToggleStarters = viewModel::setShowStarterChapters
                        )
                    }

                    FloatingPillNavBar(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingPillNavBar(
    selectedTab: Int,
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
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillTabItem(
                label = "Home",
                icon = Icons.Rounded.Home,
                selected = selectedTab == 0,
                onClick = { onSelectTab(0) }
            )
            PillTabItem(
                label = "Settings",
                icon = Icons.Rounded.Settings,
                selected = selectedTab == 1,
                onClick = { onSelectTab(1) }
            )
        }
    }
}

@Composable
private fun PillTabItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) AxiomIndigo else Color.Transparent
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
