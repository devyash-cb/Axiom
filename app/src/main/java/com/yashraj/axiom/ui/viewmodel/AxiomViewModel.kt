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
import com.yashraj.axiom.ai.LlamaStreamEvent
import com.yashraj.axiom.data.AiChatSession
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.AiSessionRepository
import com.yashraj.axiom.data.AppSettings
import com.yashraj.axiom.data.AppThemeMode
import com.yashraj.axiom.data.AxiomLogger
import com.yashraj.axiom.data.ChapterItem
import com.yashraj.axiom.data.ChatMessage
import com.yashraj.axiom.data.CircledSelection
import com.yashraj.axiom.data.ModelFileEntry
import com.yashraj.axiom.data.PageMetadata
import com.yashraj.axiom.data.PracticeSessionRecord
import com.yashraj.axiom.data.PreferencesRepository
import com.yashraj.axiom.data.ProgressRepository
import com.yashraj.axiom.data.ProgressStoreSnapshot
import com.yashraj.axiom.data.QuestionAttemptRecord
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
import org.json.JSONObject
import java.util.UUID

data class ActiveSession(
    val chapter: ChapterItem,
    val mode: StartMode,
    val url: String
)

data class ActivePracticeTracker(
    val sessionId: String,
    val chapterId: String,
    val chapterTitle: String,
    val subject: String,
    val startedAtMs: Long,
    val totalQuestions: Int,
    val attempts: MutableList<QuestionAttemptRecord> = mutableListOf()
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
    val pageMetadata: PageMetadata = PageMetadata(),
    val circledSelection: CircledSelection? = null,
    val activeAiSessionId: String? = null,
    val chatMessages: List<ChatMessage> = emptyList(),
    val aiSessions: List<AiChatSession> = emptyList(),
    val isGenerating: Boolean = false,
    val generationStage: String? = null,
    val generationProgressPct: Int = 0,
    val lastRagPromptPreview: String = "",
    val progressSnapshot: ProgressStoreSnapshot = ProgressStoreSnapshot(),
    val analysisChapterFilterId: String? = null,
    val devPingResult: String? = null,
    val isDevPingRunning: Boolean = false,
    val snackbarMessage: String? = null
) {
    val isApiActive: Boolean
        get() = settings.preferApiWhenOnline && isOnline && settings.geminiApiKey.isNotBlank()

    val activeEngineLabel: String
        get() = when {
            isApiActive -> "API · ${settings.apiModelId} (Fallback: ${settings.fallbackApiModelId})"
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
    private val progressRepo = ProgressRepository(application)
    private val aiSessionRepo = AiSessionRepository(application)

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
    private var activePractice: ActivePracticeTracker? = null

    init {
        AxiomLogger.v("AxiomVM", "Axiom v1.2.0 ViewModel initialized.")
        viewModelScope.launch { progressRepo.load() }
        viewModelScope.launch { aiSessionRepo.load() }

        viewModelScope.launch {
            progressRepo.snapshot.collectLatest { snap ->
                _uiState.update { it.copy(progressSnapshot = snap) }
            }
        }
        viewModelScope.launch {
            aiSessionRepo.sessions.collectLatest { list ->
                _uiState.update { it.copy(aiSessions = list) }
            }
        }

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

    fun setAnalysisChapterFilter(chapterId: String?) {
        _uiState.update { it.copy(analysisChapterFilterId = chapterId) }
    }

    fun showSnackbar(msg: String) {
        _uiState.update { it.copy(snackbarMessage = msg) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun openChapter(chapter: ChapterItem, mode: StartMode) {
        val url = zipManager.buildChapterUrl(chapter, mode)
        AxiomLogger.v("Reader", "Opening chapter: ${chapter.title} (${chapter.subject}) in mode=${mode.id}")
        viewModelScope.launch {
            prefs.recordChapterMode(chapter.id, mode)
            val chapterDocs = withContext(Dispatchers.IO) {
                zipManager.extractChapterRagDocuments(chapter, _uiState.value.settings.zipSources)
            }
            val totalChunks = ragEngine.setChapterRagDocuments(chapterDocs)
            AxiomLogger.v("RAG", "Indexed ${chapterDocs.size} chapter RAG doc(s); total chunks=$totalChunks")
            _uiState.update { it.copy(ragChunkCount = totalChunks) }
        }
        // Start a fresh AI session id when entering a chapter (stays alive while inside the chapter)
        val newAiSessionId = UUID.randomUUID().toString()
        activePractice = null
        _uiState.update {
            it.copy(
                activeSession = ActiveSession(chapter = chapter, mode = mode, url = url),
                pageMetadata = PageMetadata(),
                circledSelection = null,
                activeAiSessionId = newAiSessionId,
                chatMessages = emptyList(),
                isOnline = geminiApi.isOnline()
            )
        }
    }

    fun closeChapter() {
        stopGeneration()
        finalizeActivePracticeSessionIfOpen(reason = "chapter_exit")
        viewModelScope.launch {
            val count = ragEngine.setChapterRagDocuments(emptyList())
            _uiState.update { it.copy(ragChunkCount = count) }
        }
        _uiState.update {
            it.copy(
                activeSession = null,
                circledSelection = null,
                pageMetadata = PageMetadata(),
                activeAiSessionId = null,
                chatMessages = emptyList()
            )
        }
    }

    fun updatePageMetadata(topic: String, subtopic: String) {
        val cleanTopic = topic.trim().take(120)
        val cleanSub = subtopic.trim().take(120)
        if (cleanTopic.isBlank() && cleanSub.isBlank()) return
        _uiState.update { st ->
            if (st.pageMetadata.topic == cleanTopic && st.pageMetadata.subtopic == cleanSub) st
            else st.copy(pageMetadata = PageMetadata(topic = cleanTopic, subtopic = cleanSub))
        }
    }

    fun setCircledSelection(selection: CircledSelection?) {
        _uiState.update { it.copy(circledSelection = selection) }
    }

    fun interceptWebRequest(uri: Uri): WebResourceResponse? {
        return zipManager.interceptRequest(uri, _uiState.value.settings.zipSources)
    }

    // ---- HTML Shell Progress & Practice Session Lifecycle ----

    fun loadRawChapterProgress(chapterId: String): String {
        return progressRepo.getRawChapterPayload(chapterId)
    }

    fun onHtmlSaveChapterProgress(chapterId: String, jsonPayload: String) {
        val session = _uiState.value.activeSession
        val resolvedId = chapterId.ifBlank { session?.chapter?.id ?: "unknown_chapter" }
        val title = session?.chapter?.title ?: resolvedId
        val subject = session?.chapter?.subject ?: "General"
        viewModelScope.launch {
            progressRepo.saveChapterProgressFromBridge(resolvedId, title, subject, jsonPayload)
        }
    }

    fun onStartPracticeSession(chapterId: String, totalQuestions: Int) {
        val session = _uiState.value.activeSession
        val resolvedId = chapterId.ifBlank { session?.chapter?.id ?: "unknown_chapter" }
        val title = session?.chapter?.title ?: resolvedId
        val subject = session?.chapter?.subject ?: "General"
        activePractice = ActivePracticeTracker(
            sessionId = UUID.randomUUID().toString(),
            chapterId = resolvedId,
            chapterTitle = title,
            subject = subject,
            startedAtMs = System.currentTimeMillis(),
            totalQuestions = totalQuestions.coerceAtLeast(0)
        )
        AxiomLogger.v("Practice", "Practice session started for $title (total=$totalQuestions)")
    }

    fun onRecordQuestionAttempt(chapterId: String, jsonAttempt: String) {
        val session = _uiState.value.activeSession
        val resolvedId = chapterId.ifBlank { session?.chapter?.id ?: "unknown_chapter" }
        val tracker = activePractice ?: ActivePracticeTracker(
            sessionId = UUID.randomUUID().toString(),
            chapterId = resolvedId,
            chapterTitle = session?.chapter?.title ?: resolvedId,
            subject = session?.chapter?.subject ?: "General",
            startedAtMs = System.currentTimeMillis(),
            totalQuestions = 0
        ).also { activePractice = it }

        runCatching {
            val obj = JSONObject(jsonAttempt)
            val tagsArr = obj.optJSONArray("tags")
            val tags = mutableListOf<String>()
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) tags += tagsArr.optString(i)
            }
            val rec = QuestionAttemptRecord(
                questionId = obj.optString("questionId", obj.optString("id", "q_${tracker.attempts.size + 1}")),
                chapterId = resolvedId,
                topicId = obj.optString("topicId", obj.optString("topic", "")),
                subtopicId = obj.optString("subtopicId", obj.optString("subtopic", "")),
                subtopicName = obj.optString("subtopicName", obj.optString("subtopic", "")),
                difficulty = obj.optString("difficulty", "medium"),
                tags = tags,
                idealTimeSec = obj.optInt("idealTimeSec", obj.optInt("ideal_time_sec", 60)).coerceAtLeast(10),
                answerTimeMs = obj.optLong("answerTimeMs", obj.optLong("answer_time_ms", 0L)),
                afterAnswerTimeMs = obj.optLong("afterAnswerTimeMs", obj.optLong("after_answer_time_ms", 0L)),
                status = obj.optString("status", "unattempted"),
                timestampMs = System.currentTimeMillis()
            )
            tracker.attempts.removeAll { it.questionId == rec.questionId }
            tracker.attempts += rec
        }.onFailure { err ->
            AxiomLogger.w("Practice", "Failed to parse attempt JSON", err.message)
        }
    }

    fun onEndPracticeSession(chapterId: String, summaryJson: String?) {
        if (!summaryJson.isNullOrBlank()) {
            onHtmlSaveChapterProgress(chapterId, summaryJson)
        }
        finalizeActivePracticeSessionIfOpen(reason = "explicit_end")
    }

    fun finalizeActivePracticeSessionIfOpen(reason: String = "exit") {
        val tracker = activePractice ?: return
        activePractice = null
        if (tracker.attempts.isEmpty()) {
            AxiomLogger.v("Practice", "Ended empty practice session ($reason); skipping save.")
            return
        }
        val correct = tracker.attempts.count { it.status.equals("correct", true) }
        val wrong = tracker.attempts.count { it.status.equals("incorrect", true) }
        val skipped = tracker.attempts.count { it.status.equals("skipped", true) }
        val unattempted = (tracker.totalQuestions - (correct + wrong + skipped)).coerceAtLeast(
            tracker.attempts.count { it.status.equals("unattempted", true) }
        )
        val record = PracticeSessionRecord(
            sessionId = tracker.sessionId,
            chapterId = tracker.chapterId,
            chapterTitle = tracker.chapterTitle,
            subject = tracker.subject,
            startedAtMs = tracker.startedAtMs,
            endedAtMs = System.currentTimeMillis(),
            correctCount = correct,
            incorrectCount = wrong,
            skippedCount = skipped,
            unattemptedCount = unattempted,
            attempts = tracker.attempts.toList()
        )
        viewModelScope.launch {
            progressRepo.recordPracticeSession(record)
        }
    }

    // ---- Settings ----

    fun updateUserName(name: String) {
        viewModelScope.launch {
            prefs.updateUserName(name)
            val unlocked = name.trim().equals("devyash", ignoreCase = true)
            if (unlocked) {
                AxiomLogger.v("DevMode", "Developer Mode unlocked via Settings name.")
                _uiState.update { it.copy(snackbarMessage = "Developer Mode unlocked") }
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefs.updateThemeMode(mode) }
    }

    fun setShowStarterChapters(show: Boolean) {
        viewModelScope.launch { prefs.updateShowStarterChapters(show) }
    }

    fun setUnloadWebViewForLocalAi(enabled: Boolean) {
        viewModelScope.launch { prefs.updateUnloadWebViewForLocalAi(enabled) }
    }

    fun setSimulateApi503(enabled: Boolean) {
        viewModelScope.launch {
            prefs.updateSimulateApi503(enabled)
            AxiomLogger.w("DevMode", "Simulate 503 failover set to $enabled")
        }
    }

    fun updateApiConfig(
        apiKey: String? = null,
        modelId: String? = null,
        fallbackModelId: String? = null,
        preferApiWhenOnline: Boolean? = null
    ) {
        viewModelScope.launch {
            prefs.updateApiConfig(apiKey, modelId, fallbackModelId, preferApiWhenOnline)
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
            AxiomLogger.v("ZipManager", "Added study ZIP: $name")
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
                AxiomLogger.v("ModelScan", "Linked model folder $resolvedPath: ${found.size} GGUF(s)")
                _uiState.update {
                    it.copy(
                        discoveredModels = found,
                        snackbarMessage = "Linked folder (zero-copy): ${found.size} GGUF model(s) found."
                    )
                }
            } else {
                AxiomLogger.w("ModelScan", "Could not resolve direct storage path for $treeUri")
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

    // ---- Dev Tools Diagnostics ----

    fun runLocalModelPing() {
        if (_uiState.value.isDevPingRunning) return
        val settings = _uiState.value.settings
        viewModelScope.launch {
            _uiState.update { it.copy(isDevPingRunning = true, devPingResult = "Running 16-token local ping...") }
            if (!llamaEngine.isModelLoaded) {
                val path = settings.selectedModelPath
                if (path == null) {
                    _uiState.update { it.copy(isDevPingRunning = false, devPingResult = "ERROR: No GGUF model selected in Settings.") }
                    return@launch
                }
                val loadRes = llamaEngine.loadModel(path)
                if (loadRes.isFailure) {
                    val err = loadRes.exceptionOrNull()?.message ?: "Load failed"
                    _uiState.update { it.copy(isDevPingRunning = false, devPingResult = "LOAD ERROR: $err") }
                    return@launch
                }
                _uiState.update { it.copy(loadedModelName = settings.selectedModelName) }
            }

            val t0 = System.currentTimeMillis()
            val out = StringBuilder()
            val res = runCatching {
                llamaEngine.generateStream(
                    prompt = "<|im_start|>user\nSay hello in 5 words.<|im_end|>\n<|im_start|>assistant\n",
                    nCtx = 512,
                    nThreads = settings.nThreads.coerceAtMost(4),
                    maxTokens = 24,
                    temperature = 0.2f
                ).collect { ev ->
                    if (ev is LlamaStreamEvent.Token) out.append(ev.text)
                }
            }
            val dt = System.currentTimeMillis() - t0
            res.fold(
                onSuccess = {
                    val summary = "OK in ${dt}ms (threads=${settings.nThreads.coerceAtMost(4)}): \"${out.toString().trim()}\""
                    AxiomLogger.v("DevPing", summary)
                    _uiState.update { it.copy(isDevPingRunning = false, devPingResult = summary) }
                },
                onFailure = { err ->
                    val summary = "FAIL in ${dt}ms: ${err.message}"
                    AxiomLogger.e("DevPing", summary)
                    _uiState.update { it.copy(isDevPingRunning = false, devPingResult = summary) }
                }
            )
        }
    }

    fun clearAllAnalytics() {
        viewModelScope.launch {
            progressRepo.clearAll()
            _uiState.update { it.copy(snackbarMessage = "Cleared all analytics & progress.") }
        }
    }

    fun clearAllAiSessions() {
        viewModelScope.launch {
            aiSessionRepo.clearAll()
            _uiState.update { it.copy(snackbarMessage = "Cleared all saved AI sessions.") }
        }
    }

    fun getLastNativeError(): String = llamaEngine.lastError()

    // ---- Persistent AI Sessions ----

    fun startNewAiSession() {
        stopGeneration()
        _uiState.update {
            it.copy(
                activeAiSessionId = UUID.randomUUID().toString(),
                chatMessages = emptyList()
            )
        }
    }

    fun openPastAiSession(session: AiChatSession) {
        stopGeneration()
        _uiState.update {
            it.copy(
                activeAiSessionId = session.id,
                chatMessages = session.messages
            )
        }
    }

    fun deletePastAiSession(sessionId: String) {
        viewModelScope.launch {
            aiSessionRepo.deleteSession(sessionId)
            if (_uiState.value.activeAiSessionId == sessionId) {
                startNewAiSession()
            }
        }
    }

    private fun persistCurrentAiSession() {
        val st = _uiState.value
        val msgs = st.chatMessages
        if (msgs.isEmpty()) return
        val id = st.activeAiSessionId ?: UUID.randomUUID().toString()
        val ch = st.activeSession?.chapter
        val now = System.currentTimeMillis()
        val existing = st.aiSessions.firstOrNull { it.id == id }
        val record = AiChatSession(
            id = id,
            chapterId = ch?.id ?: existing?.chapterId ?: "general",
            chapterTitle = ch?.title ?: existing?.chapterTitle ?: "General Study",
            subject = ch?.subject ?: existing?.subject ?: "JEE",
            topicLabel = st.pageMetadata.topic.ifBlank { existing?.topicLabel ?: "" },
            createdAtMs = existing?.createdAtMs ?: now,
            updatedAtMs = now,
            messages = msgs
        )
        viewModelScope.launch {
            aiSessionRepo.upsertSession(record)
        }
    }

    // ---- Hybrid AI Chat (503 31B->27B Fallback + Lean Scoped RAG + Fast Local) ----

    fun stopGeneration() {
        llamaEngine.stopGeneration()
        generationJob?.cancel()
        generationJob = null
        backgroundThoroughJob?.cancel()
        backgroundThoroughJob = null
        _uiState.update { state ->
            state.copy(
                isGenerating = false,
                generationStage = null,
                generationProgressPct = 0,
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
        val pageMeta = stateSnapshot.pageMetadata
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

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + placeholderMsg,
                isGenerating = true,
                generationStage = if (useApi) "Contacting ${settings.apiModelId}..." else "Preparing local model...",
                generationProgressPct = 10,
                circledSelection = null
            )
        }

        generationJob = viewModelScope.launch {
            // Precision Scoped RAG: target ONLY circled content (if circled) OR the user's exact question (+ active subtopic)
            val ragQuery = if (circled != null && circled.extractedText.isNotBlank()) {
                "${circled.extractedText.take(260)} $trimmed"
            } else {
                buildString {
                    append(trimmed)
                    if (pageMeta.subtopic.isNotBlank()) append(" ").append(pageMeta.subtopic)
                    else if (pageMeta.topic.isNotBlank()) append(" ").append(pageMeta.topic)
                }
            }
            val topK = settings.ragTopK.coerceIn(1, 3)
            val ragHits = withContext(Dispatchers.Default) {
                ragEngine.search(ragQuery, topK = topK)
            }
            AxiomLogger.v("RAG", "Query='${ragQuery.take(90)}' -> ${ragHits.size} hit(s) (topK=$topK)")

            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == firstMsgId) m.copy(ragHits = ragHits) else m
                    }
                )
            }

            val firstOk = runSinglePass(
                targetMessageId = firstMsgId,
                useApi = useApi,
                settings = settings,
                session = session,
                pageMeta = pageMeta,
                userQuestion = trimmed,
                circled = circled,
                ragHits = ragHits,
                depthMode = firstPassMode
            )

            persistCurrentAiSession()

            if (firstOk && responseMode == AiResponseMode.AUTO) {
                _uiState.update { st ->
                    st.copy(
                        isGenerating = false,
                        generationStage = null,
                        generationProgressPct = 0,
                        chatMessages = st.chatMessages.map { m ->
                            if (m.id == firstMsgId) m.copy(isBackgroundThoroughPending = true) else m
                        }
                    )
                }

                backgroundThoroughJob?.cancel()
                backgroundThoroughJob = viewModelScope.launch {
                    val thoroughRes = runSinglePassCapture(
                        useApi = useApi,
                        settings = settings,
                        session = session,
                        pageMeta = pageMeta,
                        userQuestion = trimmed,
                        circled = circled,
                        ragHits = ragHits
                    )
                    _uiState.update { st ->
                        val updated = st.chatMessages.map { m ->
                            if (m.id == firstMsgId) m.copy(isBackgroundThoroughPending = false) else m
                        }
                        if (thoroughRes != null && thoroughRes.first.isNotBlank()) {
                            val followUp = ChatMessage(
                                id = UUID.randomUUID().toString(),
                                isUser = false,
                                content = "That response was fast — here is a thorough explanation:\n\n${thoroughRes.first}",
                                ragHits = ragHits,
                                isStreaming = false,
                                modeBadge = "Thorough",
                                engineBadge = thoroughRes.second,
                                statusNote = thoroughRes.third
                            )
                            st.copy(chatMessages = updated + followUp)
                        } else {
                            st.copy(chatMessages = updated)
                        }
                    }
                    persistCurrentAiSession()
                }
            } else {
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        generationStage = null,
                        generationProgressPct = 0
                    )
                }
            }
        }
    }

    private suspend fun runSinglePass(
        targetMessageId: String,
        useApi: Boolean,
        settings: AppSettings,
        session: ActiveSession?,
        pageMeta: PageMetadata,
        userQuestion: String,
        circled: CircledSelection?,
        ragHits: List<RagHit>,
        depthMode: AiResponseMode
    ): Boolean {
        val sysPrompt = buildLeanSystemInstruction(session, pageMeta, circled, ragHits, depthMode)
        _uiState.update { it.copy(lastRagPromptPreview = sysPrompt) }
        val maxOut = if (depthMode == AiResponseMode.FAST) 200 else maxOf(settings.maxTokens, 900)
        val temp = if (depthMode == AiResponseMode.FAST) 0.25f else settings.temperature

        if (useApi) {
            val res = geminiApi.generateWithFallback(
                apiKey = settings.geminiApiKey,
                primaryModelId = settings.apiModelId,
                fallbackModelId = settings.fallbackApiModelId,
                systemInstruction = sysPrompt,
                userPrompt = userQuestion,
                imagePngBytes = circled?.pngBytes,
                maxOutputTokens = maxOut,
                temperature = temp,
                simulatePrimary503 = settings.isDevMode && settings.simulateApi503
            )
            return res.fold(
                onSuccess = { apiRes ->
                    val note = if (apiRes.didFallback) {
                        "High demand on ${settings.apiModelId} (503) — answered via ${apiRes.modelUsed}"
                    } else null
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) {
                                    m.copy(
                                        content = apiRes.text,
                                        isStreaming = false,
                                        engineBadge = "API · ${apiRes.modelUsed}",
                                        statusNote = note
                                    )
                                } else m
                            }
                        )
                    }
                    true
                },
                onFailure = { err ->
                    val rawErr = err.message ?: "Unknown API error"
                    val friendly = "Both cloud models are currently busy or unreachable. Try again in a moment, or switch to your offline GGUF model."
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) {
                                    m.copy(
                                        content = friendly,
                                        isStreaming = false,
                                        devErrorDetail = if (settings.isDevMode) rawErr else null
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
                _uiState.update { it.copy(generationStage = "Memory-mapping GGUF...", generationProgressPct = 5) }
                val loadRes = llamaEngine.loadModel(savedPath)
                if (loadRes.isSuccess) {
                    _uiState.update { it.copy(loadedModelName = settings.selectedModelName) }
                } else {
                    val loadErr = loadRes.exceptionOrNull()?.message ?: "Failed to load local model"
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) {
                                    m.copy(
                                        content = "Could not load the selected local GGUF model.",
                                        isStreaming = false,
                                        devErrorDetail = if (settings.isDevMode) loadErr else null
                                    )
                                } else m
                            }
                        )
                    }
                    return false
                }
            }
        }

        if (!llamaEngine.isModelLoaded) {
            val fallback = "No active AI engine. Add a Google AI Studio API key in Settings, or select a local .gguf model folder."
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == targetMessageId) {
                            m.copy(
                                content = fallback,
                                isStreaming = false,
                                devErrorDetail = if (settings.isDevMode) llamaEngine.lastError().ifBlank { "No model loaded" } else null
                            )
                        } else m
                    }
                )
            }
            return false
        }

        // Compact ChatML prompt & mobile-safe n_ctx / thread cap to eliminate 5-min stalls
        val chatMlPrompt = "<|im_start|>system\n$sysPrompt<|im_end|>\n<|im_start|>user\n$userQuestion<|im_end|>\n<|im_start|>assistant\n"
        val localCtx = if (depthMode == AiResponseMode.FAST) minOf(settings.nCtx, 1024) else settings.nCtx
        val localMaxTok = if (depthMode == AiResponseMode.FAST) 160 else settings.maxTokens
        val safeThreads = settings.nThreads.coerceIn(1, 6)

        val accumulated = StringBuilder()
        var succeeded = true
        runCatching {
            llamaEngine.generateStream(
                prompt = chatMlPrompt,
                nCtx = localCtx,
                nThreads = safeThreads,
                maxTokens = localMaxTok,
                temperature = temp
            ).collect { ev ->
                when (ev) {
                    is LlamaStreamEvent.Progress -> {
                        _uiState.update {
                            it.copy(generationStage = ev.stage, generationProgressPct = ev.percent)
                        }
                    }
                    is LlamaStreamEvent.Token -> {
                        accumulated.append(ev.text)
                        val currentText = accumulated.toString()
                        _uiState.update { st ->
                            st.copy(
                                chatMessages = st.chatMessages.map { m ->
                                    if (m.id == targetMessageId) m.copy(content = currentText) else m
                                }
                            )
                        }
                    }
                }
            }
        }.onFailure { err ->
            succeeded = false
            val rawErr = err.message ?: llamaEngine.lastError().ifBlank { "Unknown native inference error" }
            val msgText = if (accumulated.isNotEmpty()) accumulated.toString()
            else "On-device inference stopped before finishing."
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == targetMessageId) {
                            m.copy(
                                content = msgText,
                                isStreaming = false,
                                devErrorDetail = if (settings.isDevMode) rawErr else null
                            )
                        } else m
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
        pageMeta: PageMetadata,
        userQuestion: String,
        circled: CircledSelection?,
        ragHits: List<RagHit>
    ): Triple<String, String, String?>? {
        val sysPrompt = buildLeanSystemInstruction(session, pageMeta, circled, ragHits, AiResponseMode.THOROUGH)
        if (useApi) {
            val res = geminiApi.generateWithFallback(
                apiKey = settings.geminiApiKey,
                primaryModelId = settings.apiModelId,
                fallbackModelId = settings.fallbackApiModelId,
                systemInstruction = sysPrompt,
                userPrompt = userQuestion,
                imagePngBytes = circled?.pngBytes,
                maxOutputTokens = maxOf(settings.maxTokens, 1100),
                temperature = settings.temperature,
                simulatePrimary503 = settings.isDevMode && settings.simulateApi503
            ).getOrNull() ?: return null
            val note = if (res.didFallback) "High demand on ${settings.apiModelId} (503) — answered via ${res.modelUsed}" else null
            return Triple(res.text, "API · ${res.modelUsed}", note)
        }
        if (!llamaEngine.isModelLoaded) return null
        val chatMlPrompt = "<|im_start|>system\n$sysPrompt<|im_end|>\n<|im_start|>user\n$userQuestion<|im_end|>\n<|im_start|>assistant\n"
        val sb = StringBuilder()
        runCatching {
            llamaEngine.generateStream(
                prompt = chatMlPrompt,
                nCtx = settings.nCtx,
                nThreads = settings.nThreads.coerceIn(1, 6),
                maxTokens = settings.maxTokens,
                temperature = settings.temperature
            ).collect { ev ->
                if (ev is LlamaStreamEvent.Token) sb.append(ev.text)
            }
        }
        val text = sb.toString().trim()
        return if (text.isNotEmpty()) Triple(text, settings.selectedModelName ?: "Offline", null) else null
    }

    /**
     * Lean, meaningful context ONLY:
     * - Subject, Chapter, active Topic, active Subtopic (no bulky raw HTML page dumps!)
     * - Circled snippet (when Circle-to-Ask is used)
     * - Top 1-2 tightly matched RAG excerpts for the circled part or question
     */
    private fun buildLeanSystemInstruction(
        session: ActiveSession?,
        pageMeta: PageMetadata,
        circled: CircledSelection?,
        ragHits: List<RagHit>,
        depthMode: AiResponseMode
    ): String {
        return buildString {
            append("You are Axiom, a JEE tutor. ")
            if (depthMode == AiResponseMode.FAST) {
                append("Reply concisely in 2-4 crisp bullets with the core intuition/formula. ")
            } else {
                append("Explain deeply and clearly step-by-step with intuition, key formulas, and JEE traps. ")
            }
            if (session != null) {
                append("\nContext: Subject=${session.chapter.subject}; Chapter=${session.chapter.title}")
                if (pageMeta.topic.isNotBlank()) append("; Topic=${pageMeta.topic}")
                if (pageMeta.subtopic.isNotBlank()) append("; Subtopic=${pageMeta.subtopic}")
                append(".")
            }
            if (circled != null && circled.extractedText.isNotBlank()) {
                append("\nCircled excerpt: ")
                append(circled.extractedText.take(450))
            }
            if (ragHits.isNotEmpty()) {
                append("\nTargeted RAG:")
                ragHits.forEachIndexed { idx, hit ->
                    append("\n[${idx + 1}] ${hit.snippet.take(360)}")
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        llamaEngine.stopGeneration()
    }
}
