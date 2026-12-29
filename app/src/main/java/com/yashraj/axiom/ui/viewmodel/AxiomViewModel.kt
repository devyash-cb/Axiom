package com.yashraj.axiom.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yashraj.axiom.ai.GeminiApiClient
import com.yashraj.axiom.ai.LlamaEngine
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.AppSettings
import com.yashraj.axiom.data.AppThemeMode
import com.yashraj.axiom.data.ChapterItem
import com.yashraj.axiom.data.ChatMessage
import com.yashraj.axiom.data.CircledSelection
import com.yashraj.axiom.data.ModelFileEntry
import com.yashraj.axiom.data.PreferencesRepository
import com.yashraj.axiom.data.RagEngine
import com.yashraj.axiom.data.RagHit
import com.yashraj.axiom.data.RagSource
import com.yashraj.axiom.data.StartMode
import com.yashraj.axiom.data.StoragePathResolver
import com.yashraj.axiom.data.ZipContentManager
import com.yashraj.axiom.data.ZipSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class ActiveSession(
    val chapter: ChapterItem,
    val mode: StartMode,
    val url: String
)

data class AxiomUiState(
    val settings: AppSettings = AppSettings(),
    val chapters: List<ChapterItem> = emptyList(),
    val selectedSubject: String = "All",
    val searchQuery: String = "",
    val hasAllFilesAccess: Boolean = false,
    val isOnline: Boolean = false,
    val discoveredModels: List<ModelFileEntry> = emptyList(),
    val isModelLoading: Boolean = false,
    val loadedModelName: String? = null,
    val modelStatusMessage: String? = null,
    val isNativeLlamaAvailable: Boolean = false,
    val ragChunkCount: Int = 0,
    val isIndexingRag: Boolean = false,
    val activeSession: ActiveSession? = null,
    val currentPageContext: String = "",
    val circledSelection: CircledSelection? = null,
    val chatMessages: List<ChatMessage> = emptyList(),
    val isGenerating: Boolean = false,
    val usePageContextInAi: Boolean = true,
    val snackbarMessage: String? = null
) {
    val isApiActive: Boolean
        get() = settings.preferApiWhenOnline && isOnline && settings.geminiApiKey.isNotBlank()

    val activeEngineLabel: String
        get() = when {
            isApiActive -> "API · ${settings.apiModelId} (Online)"
            loadedModelName != null -> "On-Device · $loadedModelName"
            else -> "No API key or GGUF model active"
        }
}

class AxiomViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = PreferencesRepository(application)
    private val zipManager = ZipContentManager(application)
    private val ragEngine = RagEngine(application)
    private val llamaEngine = LlamaEngine()
    private val geminiApi = GeminiApiClient(application)

    private val _uiState = MutableStateFlow(
        AxiomUiState(
            hasAllFilesAccess = StoragePathResolver.hasAllFilesAccess(),
            isOnline = geminiApi.isOnline(),
            isNativeLlamaAvailable = llamaEngine.isNativeEngineAvailable
        )
    )
    val uiState: StateFlow<AxiomUiState> = _uiState.asStateFlow()

    private var generationJob: Job? = null
    private var backgroundThoroughJob: Job? = null
    private var lastIndexedRagKey: String = ""

    init {
        viewModelScope.launch {
            prefs.settingsFlow.collectLatest { settings ->
                val chapters = withContext(Dispatchers.IO) {
                    zipManager.loadAllChapters(
                        zipSources = settings.zipSources,
                        showStarters = settings.showStarterChapters,
                        lastModes = settings.chapterLastModes
                    )
                }
                val models = withContext(Dispatchers.IO) {
                    settings.modelFolderPath?.let { StoragePathResolver.scanGgufModels(it) } ?: emptyList()
                }
                _uiState.update { state ->
                    state.copy(
                        settings = settings,
                        chapters = chapters,
                        discoveredModels = models,
                        hasAllFilesAccess = StoragePathResolver.hasAllFilesAccess(),
                        isOnline = geminiApi.isOnline()
                    )
                }

                val ragKey = settings.ragSources.joinToString("|") { it.uriString }
                if (ragKey != lastIndexedRagKey) {
                    lastIndexedRagKey = ragKey
                    reindexRag(settings.ragSources)
                }
            }
        }
    }

    fun refreshRuntimeStatus() {
        val granted = StoragePathResolver.hasAllFilesAccess()
        val online = geminiApi.isOnline()
        _uiState.update { it.copy(hasAllFilesAccess = granted, isOnline = online) }
        val folderPath = _uiState.value.settings.modelFolderPath
        if (granted && folderPath != null) {
            rescanModelFolder()
        }
    }

    fun selectSubject(subject: String) {
        _uiState.update { it.copy(selectedSubject = subject) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun openChapter(chapter: ChapterItem, mode: StartMode) {
        val url = zipManager.buildChapterUrl(chapter, mode)
        viewModelScope.launch {
            prefs.recordChapterMode(chapter.id, mode)
            // Automatically load chapter-bundled rag/ and questions/metadata.json into RAG
            val chapterDocs = withContext(Dispatchers.IO) {
                zipManager.extractChapterRagDocuments(chapter, _uiState.value.settings.zipSources)
            }
            val totalChunks = ragEngine.setChapterRagDocuments(chapterDocs)
            _uiState.update { it.copy(ragChunkCount = totalChunks) }
        }
        _uiState.update {
            it.copy(
                activeSession = ActiveSession(chapter = chapter, mode = mode, url = url),
                currentPageContext = "",
                circledSelection = null,
                isOnline = geminiApi.isOnline()
            )
        }
    }

    fun closeChapter() {
        stopGeneration()
        viewModelScope.launch {
            val count = ragEngine.setChapterRagDocuments(emptyList())
            _uiState.update { it.copy(ragChunkCount = count) }
        }
        _uiState.update { it.copy(activeSession = null, circledSelection = null) }
    }

    fun updateCurrentPageContext(text: String) {
        _uiState.update { it.copy(currentPageContext = text.take(2200)) }
    }

    fun setCircledSelection(selection: CircledSelection?) {
        _uiState.update { it.copy(circledSelection = selection) }
    }

    fun toggleUsePageContext(enabled: Boolean) {
        _uiState.update { it.copy(usePageContextInAi = enabled) }
    }

    fun interceptWebRequest(uri: Uri): WebResourceResponse? {
        return zipManager.interceptRequest(uri, _uiState.value.settings.zipSources)
    }

    // ---- Settings ----

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefs.updateThemeMode(mode) }
    }

    fun setShowStarterChapters(show: Boolean) {
        viewModelScope.launch { prefs.updateShowStarterChapters(show) }
    }

    fun updateApiConfig(
        apiKey: String? = null,
        modelId: String? = null,
        preferApiWhenOnline: Boolean? = null
    ) {
        viewModelScope.launch {
            prefs.updateApiConfig(apiKey, modelId, preferApiWhenOnline)
            _uiState.update { it.copy(isOnline = geminiApi.isOnline()) }
        }
    }

    fun setAiResponseMode(mode: AiResponseMode) {
        viewModelScope.launch { prefs.updateAiResponseMode(mode) }
    }

    fun updateInferenceParams(
        nThreads: Int? = null,
        nCtx: Int? = null,
        temperature: Float? = null,
        maxTokens: Int? = null,
        ragTopK: Int? = null
    ) {
        viewModelScope.launch {
            prefs.updateInferenceParams(nThreads, nCtx, temperature, maxTokens, ragTopK)
        }
    }

    fun addZipSource(uri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val doc = DocumentFile.fromSingleUri(app, uri)
        val name = doc?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "study_pack.zip"
        val resolvedPath = StoragePathResolver.resolveDocumentUriToPath(app, uri)

        val current = _uiState.value.settings.zipSources
        if (current.any { it.uriString == uri.toString() }) {
            _uiState.update { it.copy(snackbarMessage = "$name is already added.") }
            return
        }

        val updated = current + ZipSource(
            id = UUID.randomUUID().toString().take(8),
            uriString = uri.toString(),
            displayName = name,
            resolvedPath = resolvedPath
        )
        viewModelScope.launch {
            prefs.saveZipSources(updated)
            _uiState.update { it.copy(snackbarMessage = "Added study ZIP: $name") }
        }
    }

    fun removeZipSource(id: String) {
        val updated = _uiState.value.settings.zipSources.filterNot { it.id == id }
        viewModelScope.launch { prefs.saveZipSources(updated) }
    }

    fun setModelFolder(treeUri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val resolvedPath = StoragePathResolver.resolveTreeUriToPath(treeUri)
        viewModelScope.launch {
            prefs.setModelFolder(treeUri.toString(), resolvedPath)
            if (resolvedPath != null) {
                val found = withContext(Dispatchers.IO) {
                    StoragePathResolver.scanGgufModels(resolvedPath)
                }
                _uiState.update {
                    it.copy(
                        discoveredModels = found,
                        snackbarMessage = "Linked folder (zero-copy): ${found.size} GGUF model(s) found."
                    )
                }
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Folder saved, but direct storage path could not be resolved.")
                }
            }
        }
    }

    fun rescanModelFolder() {
        val folderPath = _uiState.value.settings.modelFolderPath ?: return
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                StoragePathResolver.scanGgufModels(folderPath)
            }
            _uiState.update {
                it.copy(
                    discoveredModels = found,
                    snackbarMessage = "Found ${found.size} GGUF model(s) in storage."
                )
            }
        }
    }

    fun selectAndLoadModel(entry: ModelFileEntry) {
        viewModelScope.launch {
            prefs.setSelectedModel(entry.absolutePath, entry.name)
            _uiState.update {
                it.copy(isModelLoading = true, modelStatusMessage = "Memory-mapping ${entry.name}...")
            }
            val result = llamaEngine.loadModel(entry.absolutePath)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isModelLoading = false,
                            loadedModelName = entry.name,
                            modelStatusMessage = "Loaded directly from storage (0 MB copied)",
                            snackbarMessage = "Local AI Ready: ${entry.name}"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isModelLoading = false,
                            loadedModelName = null,
                            modelStatusMessage = err.message ?: "Failed to load model",
                            snackbarMessage = err.message ?: "Failed to load model"
                        )
                    }
                }
            )
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            llamaEngine.unloadModel()
            _uiState.update {
                it.copy(loadedModelName = null, modelStatusMessage = "Model unloaded from memory")
            }
        }
    }

    fun addRagFile(uri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val doc = DocumentFile.fromSingleUri(app, uri)
        val name = doc?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "notes.txt"
        val current = _uiState.value.settings.ragSources
        if (current.any { it.uriString == uri.toString() }) return

        val updated = current + RagSource(
            id = UUID.randomUUID().toString().take(8),
            uriString = uri.toString(),
            displayName = name,
            isFolder = false
        )
        viewModelScope.launch { prefs.saveRagSources(updated) }
    }

    fun addRagFolder(treeUri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val doc = DocumentFile.fromTreeUri(app, treeUri)
        val name = doc?.name ?: "RAG Folder"
        val current = _uiState.value.settings.ragSources
        if (current.any { it.uriString == treeUri.toString() }) return

        val updated = current + RagSource(
            id = UUID.randomUUID().toString().take(8),
            uriString = treeUri.toString(),
            displayName = "$name/",
            isFolder = true
        )
        viewModelScope.launch { prefs.saveRagSources(updated) }
    }

    fun removeRagSource(id: String) {
        val updated = _uiState.value.settings.ragSources.filterNot { it.id == id }
        viewModelScope.launch { prefs.saveRagSources(updated) }
    }

    fun reindexRag(sources: List<RagSource> = _uiState.value.settings.ragSources) {
        viewModelScope.launch {
            _uiState.update { it.copy(isIndexingRag = true) }
            val count = ragEngine.rebuildIndex(sources)
            _uiState.update { it.copy(isIndexingRag = false, ragChunkCount = count) }
        }
    }

    // ---- Hybrid AI Chat (API when online + key, else On-Device GGUF; Fast / Thorough / Auto) ----

    fun clearChat() {
        stopGeneration()
        _uiState.update { it.copy(chatMessages = emptyList()) }
    }

    fun stopGeneration() {
        llamaEngine.stopGeneration()
        generationJob?.cancel()
        generationJob = null
        backgroundThoroughJob?.cancel()
        backgroundThoroughJob = null
        _uiState.update { state ->
            state.copy(
                isGenerating = false,
                chatMessages = state.chatMessages.map {
                    it.copy(isStreaming = false, isBackgroundThoroughPending = false)
                }
            )
        }
    }

    fun sendAiPrompt(userText: String) {
        val trimmed = userText.trim()
        if (trimmed.isEmpty() || _uiState.value.isGenerating) return

        val onlineNow = geminiApi.isOnline()
        _uiState.update { it.copy(isOnline = onlineNow) }

        val stateSnapshot = _uiState.value
        val settings = stateSnapshot.settings
        val session = stateSnapshot.activeSession
        val circled = stateSnapshot.circledSelection
        val responseMode = settings.aiResponseMode
        val useApi = settings.preferApiWhenOnline && onlineNow && settings.geminiApiKey.isNotBlank()

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            content = trimmed,
            hasImageAttachment = circled != null
        )
        val firstPassMode = if (responseMode == AiResponseMode.THOROUGH) AiResponseMode.THOROUGH else AiResponseMode.FAST
        val firstMsgId = UUID.randomUUID().toString()
        val engineLabel = if (useApi) "API · ${settings.apiModelId}" else (stateSnapshot.loadedModelName ?: "Offline")

        val placeholderMsg = ChatMessage(
            id = firstMsgId,
            isUser = false,
            content = "",
            isStreaming = true,
            modeBadge = firstPassMode.label,
            engineBadge = engineLabel
        )

        // Consume circled attachment on send
        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + placeholderMsg,
                isGenerating = true,
                circledSelection = null
            )
        }

        generationJob = viewModelScope.launch {
            val ragQuery = buildString {
                append(trimmed)
                if (circled != null && circled.extractedText.isNotBlank()) {
                    append(" ").append(circled.extractedText.take(300))
                }
                if (session != null) {
                    append(" ").append(session.chapter.title)
                }
            }
            val ragHits = withContext(Dispatchers.Default) {
                ragEngine.search(ragQuery, topK = settings.ragTopK)
            }

            // Attach retrieved RAG hits immediately
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == firstMsgId) m.copy(ragHits = ragHits) else m
                    }
                )
            }

            val pageCtx = if (stateSnapshot.usePageContextInAi) stateSnapshot.currentPageContext else ""

            val firstOk = runSinglePass(
                targetMessageId = firstMsgId,
                useApi = useApi,
                settings = settings,
                session = session,
                userQuestion = trimmed,
                circled = circled,
                pageContext = pageCtx,
                ragHits = ragHits,
                depthMode = firstPassMode
            )

            // If Auto mode succeeded on Fast pass, automatically launch Thorough pass in background!
            if (firstOk && responseMode == AiResponseMode.AUTO) {
                _uiState.update { st ->
                    st.copy(
                        isGenerating = false,
                        chatMessages = st.chatMessages.map { m ->
                            if (m.id == firstMsgId) m.copy(isBackgroundThoroughPending = true) else m
                        }
                    )
                }

                backgroundThoroughJob?.cancel()
                backgroundThoroughJob = viewModelScope.launch {
                    val thoroughText = runSinglePassCapture(
                        useApi = useApi,
                        settings = settings,
                        session = session,
                        userQuestion = trimmed,
                        circled = circled,
                        pageContext = pageCtx,
                        ragHits = ragHits,
                        depthMode = AiResponseMode.THOROUGH
                    )
                    _uiState.update { st ->
                        val updated = st.chatMessages.map { m ->
                            if (m.id == firstMsgId) m.copy(isBackgroundThoroughPending = false) else m
                        }
                        if (!thoroughText.isNullOrBlank()) {
                            val followUp = ChatMessage(
                                id = UUID.randomUUID().toString(),
                                isUser = false,
                                content = "That response was fast — here is a thorough explanation:\n\n$thoroughText",
                                ragHits = ragHits,
                                isStreaming = false,
                                modeBadge = "Thorough",
                                engineBadge = engineLabel
                            )
                            st.copy(chatMessages = updated + followUp)
                        } else {
                            st.copy(chatMessages = updated)
                        }
                    }
                }
            } else {
                _uiState.update { it.copy(isGenerating = false) }
            }
        }
    }

    private suspend fun runSinglePass(
        targetMessageId: String,
        useApi: Boolean,
        settings: AppSettings,
        session: ActiveSession?,
        userQuestion: String,
        circled: CircledSelection?,
        pageContext: String,
        ragHits: List<RagHit>,
        depthMode: AiResponseMode
    ): Boolean {
        val sysPrompt = buildSystemInstruction(session, pageContext, circled, ragHits, depthMode)
        val maxOut = if (depthMode == AiResponseMode.FAST) 220 else maxOf(settings.maxTokens, 1024)
        val temp = if (depthMode == AiResponseMode.FAST) 0.25f else settings.temperature

        if (useApi) {
            val res = geminiApi.generateContent(
                apiKey = settings.geminiApiKey,
                modelId = settings.apiModelId,
                systemInstruction = sysPrompt,
                userPrompt = userQuestion,
                imagePngBytes = circled?.pngBytes,
                maxOutputTokens = maxOut,
                temperature = temp
            )
            return res.fold(
                onSuccess = { text ->
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) m.copy(content = text, isStreaming = false) else m
                            }
                        )
                    }
                    true
                },
                onFailure = { err ->
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) {
                                    m.copy(
                                        content = "API request failed (${err.message}). Check your key or switch to offline GGUF in Settings.",
                                        isStreaming = false
                                    )
                                } else m
                            }
                        )
                    }
                    false
                }
            )
        }

        // On-device llama.cpp path
        if (!llamaEngine.isModelLoaded) {
            val savedPath = settings.selectedModelPath
            if (savedPath != null && llamaEngine.isNativeEngineAvailable) {
                val loadRes = llamaEngine.loadModel(savedPath)
                if (loadRes.isSuccess) {
                    _uiState.update { it.copy(loadedModelName = settings.selectedModelName) }
                }
            }
        }

        if (!llamaEngine.isModelLoaded) {
            val fallback = buildString {
                append("No active AI engine. Add a Google AI Studio API key in **Settings → Hybrid AI** (auto-used when online), or pick a local `.gguf` folder for offline mode.")
                if (ragHits.isNotEmpty()) {
                    append("\n\nYour offline RAG index still found ${ragHits.size} relevant passage(s) below:")
                }
            }
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == targetMessageId) m.copy(content = fallback, isStreaming = false) else m
                    }
                )
            }
            return false
        }

        val chatMlPrompt = "<|im_start|>system\n$sysPrompt<|im_end|>\n<|im_start|>user\n$userQuestion<|im_end|>\n<|im_start|>assistant\n"
        val accumulated = StringBuilder()
        var succeeded = true
        runCatching {
            llamaEngine.generateStream(
                prompt = chatMlPrompt,
                nCtx = settings.nCtx,
                nThreads = settings.nThreads,
                maxTokens = if (depthMode == AiResponseMode.FAST) 180 else settings.maxTokens,
                temperature = temp
            ).collect { chunk ->
                accumulated.append(chunk)
                val currentText = accumulated.toString()
                _uiState.update { st ->
                    st.copy(
                        chatMessages = st.chatMessages.map { m ->
                            if (m.id == targetMessageId) m.copy(content = currentText) else m
                        }
                    )
                }
            }
        }.onFailure { err ->
            succeeded = false
            val msgText = if (accumulated.isNotEmpty()) accumulated.toString()
            else "On-device inference interrupted: ${err.message ?: "unknown error"}"
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == targetMessageId) m.copy(content = msgText, isStreaming = false) else m
                    }
                )
            }
        }

        _uiState.update { st ->
            st.copy(
                chatMessages = st.chatMessages.map { m ->
                    if (m.id == targetMessageId) m.copy(isStreaming = false) else m
                }
            )
        }
        return succeeded && accumulated.isNotEmpty()
    }

    private suspend fun runSinglePassCapture(
        useApi: Boolean,
        settings: AppSettings,
        session: ActiveSession?,
        userQuestion: String,
        circled: CircledSelection?,
        pageContext: String,
        ragHits: List<RagHit>,
        depthMode: AiResponseMode
    ): String? {
        val sysPrompt = buildSystemInstruction(session, pageContext, circled, ragHits, depthMode)
        if (useApi) {
            return geminiApi.generateContent(
                apiKey = settings.geminiApiKey,
                modelId = settings.apiModelId,
                systemInstruction = sysPrompt,
                userPrompt = userQuestion,
                imagePngBytes = circled?.pngBytes,
                maxOutputTokens = maxOf(settings.maxTokens, 1200),
                temperature = settings.temperature
            ).getOrNull()
        }
        if (!llamaEngine.isModelLoaded) return null
        val chatMlPrompt = "<|im_start|>system\n$sysPrompt<|im_end|>\n<|im_start|>user\n$userQuestion<|im_end|>\n<|im_start|>assistant\n"
        val sb = StringBuilder()
        runCatching {
            llamaEngine.generateStream(
                prompt = chatMlPrompt,
                nCtx = settings.nCtx,
                nThreads = settings.nThreads,
                maxTokens = settings.maxTokens,
                temperature = settings.temperature
            ).collect { sb.append(it) }
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun buildSystemInstruction(
        session: ActiveSession?,
        pageContext: String,
        circled: CircledSelection?,
        ragHits: List<RagHit>,
        depthMode: AiResponseMode
    ): String {
        return buildString {
            append("You are Axiom, a sharp JEE Physics, Chemistry, and Mathematics tutor. ")
            if (depthMode == AiResponseMode.FAST) {
                append("MODE: FAST. Reply in 2 to 4 crisp sentences or short bullets with the core intuition/formula immediately. No fluff. ")
            } else {
                append("MODE: THOROUGH. Give a deep, crystal-clear, step-by-step conceptual explanation with underlying intuition, key formulas, common JEE Mains/Advanced traps, and a concrete example. ")
            }
            if (session != null) {
                append("Active chapter: ${session.chapter.title} (${session.chapter.subject}), Study Mode: ${session.mode.title}. ")
            }
            if (circled != null && circled.extractedText.isNotBlank()) {
                append("\n\nText extracted from user's circled region:\n")
                append(circled.extractedText)
            }
            if (ragHits.isNotEmpty()) {
                append("\n\nRelevant retrieved notes (RAG):\n")
                ragHits.forEachIndexed { idx, hit ->
                    append("[${idx + 1}: ${hit.sourceName}] ${hit.snippet}\n")
                }
            }
            if (pageContext.isNotBlank()) {
                append("\n\nCurrent HTML page excerpt:\n")
                append(pageContext.take(1100))
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        llamaEngine.stopGeneration()
    }
}
