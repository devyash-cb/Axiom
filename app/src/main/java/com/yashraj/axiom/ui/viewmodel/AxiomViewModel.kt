package com.yashraj.axiom.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yashraj.axiom.ai.GeminiApiClient
import com.yashraj.axiom.ai.KokoroTtsEngine
import com.yashraj.axiom.ai.LlamaEngine
import com.yashraj.axiom.ai.LlamaStreamEvent
import com.yashraj.axiom.ai.PromptTurn
import com.yashraj.axiom.data.AiChatSession
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.AiSessionRepository
import com.yashraj.axiom.data.AiTargetModel
import com.yashraj.axiom.data.AppSettings
import com.yashraj.axiom.data.AppThemeMode
import com.yashraj.axiom.data.AxiomLogger
import com.yashraj.axiom.data.ChapterItem
import com.yashraj.axiom.data.ChatContextSelector
import com.yashraj.axiom.data.ChatMessage
import com.yashraj.axiom.data.CircledSelection
import com.yashraj.axiom.data.ModelFileEntry
import com.yashraj.axiom.data.PageMetadata
import com.yashraj.axiom.data.PracticeSessionRecord
import com.yashraj.axiom.data.PreferencesRepository
import com.yashraj.axiom.data.ProgressRepository
import com.yashraj.axiom.data.ProgressStoreSnapshot
import com.yashraj.axiom.data.QuestionAttemptRecord
import com.yashraj.axiom.data.RagHit
import com.yashraj.axiom.data.RagSource
import com.yashraj.axiom.data.SqliteRagEngine
import com.yashraj.axiom.data.StartMode
import com.yashraj.axiom.data.StoragePathResolver
import com.yashraj.axiom.data.SubjectAdapterMode
import com.yashraj.axiom.data.ZipContentManager
import com.yashraj.axiom.data.ZipSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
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
    val activeSession: ActiveSession? = null,
    val pageMetadata: PageMetadata = PageMetadata(),
    val discoveredModels: List<ModelFileEntry> = emptyList(),
    val loadedModelName: String? = null,
    val activeSubjectAdapterName: String? = null,
    val cpuTopologySummary: String = "",
    val isModelLoading: Boolean = false,
    val modelStatusMessage: String? = null,
    val isNativeLlamaAvailable: Boolean = false,
    val isApiActive: Boolean = false,
    val activeEngineLabel: String = "No AI configured",
    val ragChunkCount: Int = 0,
    val isIndexingRag: Boolean = false,
    val activeAiSessionId: String? = null,
    val aiSessions: List<AiChatSession> = emptyList(),
    val chatMessages: List<ChatMessage> = emptyList(),
    val circledSelection: CircledSelection? = null,
    val isGenerating: Boolean = false,
    val generationStage: String? = null,
    val generationProgressPct: Int = 0,
    val practiceSessions: List<PracticeSessionRecord> = emptyList(),
    val allQuestionAttempts: List<QuestionAttemptRecord> = emptyList(),
    val selectedAnalysisChapterId: String? = null,
    val isDevPingRunning: Boolean = false,
    val devPingResult: String? = null,
    val hasAllFilesAccess: Boolean = false,
    val progressSnapshot: ProgressStoreSnapshot = ProgressStoreSnapshot(),
    val analysisChapterFilterId: String? = null,
    val lastRagPromptPreview: String = "",
    val snackbarMessage: String? = null
)

class AxiomViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = PreferencesRepository(application)
    private val zipManager = ZipContentManager(application)
    private val sqliteRag = SqliteRagEngine(application)
    private val llamaEngine = LlamaEngine()
    val kokoroTtsEngine = KokoroTtsEngine(application)
    private val geminiApi = GeminiApiClient(application)
    private val progressRepo = ProgressRepository(application)
    private val aiSessionRepo = AiSessionRepository(application)

    private val _uiState = MutableStateFlow(
        AxiomUiState(
            isNativeLlamaAvailable = llamaEngine.isNativeEngineAvailable,
            cpuTopologySummary = llamaEngine.cpuTopologySummary(),
            hasAllFilesAccess = StoragePathResolver.hasAllFilesAccess()
        )
    )
    val uiState: StateFlow<AxiomUiState> = _uiState.asStateFlow()

    private var generationJob: Job? = null
    private var backgroundThoroughJob: Job? = null
    private var activePracticeTracker: ActivePracticeTracker? = null

    private class ActivePracticeTracker(
        val sessionId: String,
        val chapterId: String,
        val chapterTitle: String,
        val subject: String,
        val startedAtMs: Long,
        val totalQuestions: Int,
        val attempts: MutableList<QuestionAttemptRecord> = mutableListOf()
    )

    init {
        AxiomLogger.v("AxiomVM", "Axiom v1.3.0 ViewModel initialized (${llamaEngine.cpuTopologySummary()})")
        viewModelScope.launch {
            prefsRepo.settingsFlow.collect { settings ->
                val chapters = withContext(Dispatchers.IO) {
                    zipManager.loadAllChapters(
                        zipSources = settings.zipSources,
                        showStarters = settings.showStarterChapters,
                        lastModes = settings.chapterLastModes
                    )
                }
                val canApi = settings.geminiApiKey.isNotBlank() && geminiApi.isOnline()
                val engineLabel = resolveEngineLabel(settings, canApi, _uiState.value.loadedModelName)

                _uiState.update {
                    it.copy(
                        settings = settings,
                        chapters = chapters,
                        isApiActive = canApi && settings.aiTargetModel != AiTargetModel.OFFLINE,
                        activeEngineLabel = engineLabel
                    )
                }

                if (!settings.modelFolderPath.isNullOrBlank() && _uiState.value.discoveredModels.isEmpty()) {
                    scanModelsInPath(settings.modelFolderPath, autoLoadPath = settings.selectedModelPath)
                }
                if (settings.ragSources.isNotEmpty() && _uiState.value.ragChunkCount == 0) {
                    reindexGlobalRag(settings.ragSources)
                }
            }
        }

        viewModelScope.launch {
            refreshAnalyticsState()
            refreshAiSessionsState()
        }
    }

    private fun resolveEngineLabel(
        settings: AppSettings,
        canApi: Boolean,
        loadedLocal: String?
    ): String {
        val adapterSuffix = _uiState.value.activeSubjectAdapterName?.let { " + $it" } ?: ""
        return when (settings.aiTargetModel) {
            AiTargetModel.OFFLINE -> loadedLocal?.let { "Offline · $it$adapterSuffix" } ?: "Offline (Load GGUF)"
            AiTargetModel.ONLINE_PRIMARY -> if (canApi) "Cloud · ${settings.apiModelId}" else "Cloud 31B (Offline/No Key)"
            AiTargetModel.ONLINE_FALLBACK -> if (canApi) "Cloud · ${settings.fallbackApiModelId}" else "Cloud 26B (Offline/No Key)"
            AiTargetModel.AUTO -> when {
                canApi && settings.preferApiWhenOnline -> "Auto · ${settings.apiModelId}"
                loadedLocal != null -> "Auto · $loadedLocal$adapterSuffix"
                canApi -> "Auto · ${settings.apiModelId}"
                else -> "No AI configured"
            }
        }
    }

    fun refreshEngineStatus() {
        val st = _uiState.value
        val canApi = st.settings.geminiApiKey.isNotBlank() && geminiApi.isOnline()
        _uiState.update {
            it.copy(
                isApiActive = canApi && st.settings.aiTargetModel != AiTargetModel.OFFLINE,
                activeEngineLabel = resolveEngineLabel(st.settings, canApi, st.loadedModelName)
            )
        }
    }

    fun getLastNativeError(): String = llamaEngine.lastError()

    fun selectSubject(subject: String) {
        _uiState.update { it.copy(selectedSubject = subject) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setAnalysisChapterFilter(chapterId: String?) {
        _uiState.update { it.copy(selectedAnalysisChapterId = chapterId, analysisChapterFilterId = chapterId) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    // ---- Chapter Opening, SQLite Markdown RAG & Auto Subject Adapter ----

    fun openChapter(chapter: ChapterItem, mode: StartMode) {
        AxiomLogger.v("Reader", "Opening chapter: ${chapter.title} (${chapter.subject}) in mode=${mode.id}")
        viewModelScope.launch {
            prefsRepo.recordChapterMode(chapter.id, mode)
            val mdDocs = withContext(Dispatchers.IO) {
                zipManager.extractChapterMarkdownRagDocuments(chapter, _uiState.value.settings.zipSources)
            }
            if (mdDocs.isNotEmpty()) {
                sqliteRag.indexChapterMarkdown(chapter.id, mdDocs)
            }
            val totalSections = withContext(Dispatchers.IO) {
                sqliteRag.countSections(chapter.id)
            }
            _uiState.update { it.copy(ragChunkCount = totalSections) }

            // Auto-apply Subject SVD/LoRA adapter for Qwen3-1.7B if local model is loaded
            applyAppropriateSubjectAdapter(chapter.subject)
        }
        val existingChapterSessions = _uiState.value.aiSessions.filter { it.chapterId == chapter.id }
        val latestSession = existingChapterSessions.firstOrNull()
        _uiState.update {
            it.copy(
                activeSession = ActiveSession(chapter, mode, zipManager.buildChapterUrl(chapter, mode)),
                pageMetadata = PageMetadata(),
                circledSelection = null,
                activeAiSessionId = latestSession?.id,
                chatMessages = latestSession?.messages ?: emptyList()
            )
        }
        refreshEngineStatus()
    }

    fun closeChapter() {
        stopGeneration()
        val tracker = activePracticeTracker
        if (tracker != null) {
            finalizePracticeSession("left_chapter")
        }
        _uiState.update {
            it.copy(
                activeSession = null,
                circledSelection = null,
                pageMetadata = PageMetadata()
            )
        }
    }

    fun updatePageMetadata(topic: String, subtopic: String) {
        val cleanTopic = topic.trim()
        val cleanSub = subtopic.trim()
        if (cleanTopic == _uiState.value.pageMetadata.topic && cleanSub == _uiState.value.pageMetadata.subtopic) return
        _uiState.update {
            it.copy(pageMetadata = PageMetadata(topic = cleanTopic, subtopic = cleanSub))
        }
    }

    fun interceptWebRequest(uri: Uri): WebResourceResponse? {
        val session = _uiState.value.activeSession ?: return null
        return zipManager.interceptRequest(uri, _uiState.value.settings.zipSources)
    }

    // ---- Subject SVD/LoRA Adapter Management ----

    fun updateSubjectAdapterConfig(
        mode: SubjectAdapterMode? = null,
        chemistryPath: String? = null,
        clearChemistry: Boolean = false,
        physicsPath: String? = null,
        clearPhysics: Boolean = false,
        mathsPath: String? = null,
        clearMaths: Boolean = false,
        scale: Float? = null
    ) {
        viewModelScope.launch {
            prefsRepo.updateSubjectAdapterConfig(
                mode = mode,
                chemistryPath = chemistryPath,
                clearChemistry = clearChemistry,
                physicsPath = physicsPath,
                clearPhysics = clearPhysics,
                mathsPath = mathsPath,
                clearMaths = clearMaths,
                scale = scale
            )
            // Re-apply immediately if a local model is loaded
            val activeSubj = _uiState.value.activeSession?.chapter?.subject ?: ""
            applyAppropriateSubjectAdapter(activeSubj)
        }
    }

    private suspend fun applyAppropriateSubjectAdapter(chapterSubject: String) {
        if (!llamaEngine.isModelLoaded) return
        val s = _uiState.value.settings
        val targetPath = when (s.subjectAdapterMode) {
            SubjectAdapterMode.NONE -> null
            SubjectAdapterMode.CHEMISTRY -> s.chemistryAdapterPath
            SubjectAdapterMode.PHYSICS -> s.physicsAdapterPath
            SubjectAdapterMode.MATHEMATICS -> s.mathsAdapterPath
            SubjectAdapterMode.AUTO -> {
                val lower = chapterSubject.lowercase()
                when {
                    "chem" in lower -> s.chemistryAdapterPath
                    "phys" in lower -> s.physicsAdapterPath
                    "math" in lower -> s.mathsAdapterPath
                    else -> null
                }
            }
        }
        val res = llamaEngine.setSubjectAdapter(targetPath, s.adapterScale)
        if (res.isSuccess) {
            val name = targetPath?.let { File(it).name }
            _uiState.update { it.copy(activeSubjectAdapterName = name) }
            refreshEngineStatus()
        } else {
            _uiState.update {
                it.copy(
                    activeSubjectAdapterName = null,
                    snackbarMessage = res.exceptionOrNull()?.message ?: "Adapter load failed"
                )
            }
        }
    }

    // ---- HTML Shell Progress & Practice Session Bridge ----

    fun loadRawChapterProgress(chapterId: String): String =
        progressRepo.getRawChapterPayload(chapterId)

    fun onHtmlSaveChapterProgress(chapterId: String, payloadJson: String) {
        val active = _uiState.value.activeSession?.chapter
        val title = active?.title ?: chapterId
        val subject = active?.subject ?: "General"
        viewModelScope.launch {
            progressRepo.saveChapterProgressFromBridge(chapterId, title, subject, payloadJson)
            refreshAnalyticsState()
        }
    }

    fun onStartPracticeSession(chapterId: String, totalQuestions: Int) {
        val active = _uiState.value.activeSession?.chapter
        val title = active?.title ?: chapterId
        val subject = active?.subject ?: "General"
        activePracticeTracker = ActivePracticeTracker(
            sessionId = UUID.randomUUID().toString(),
            chapterId = chapterId,
            chapterTitle = title,
            subject = subject,
            startedAtMs = System.currentTimeMillis(),
            totalQuestions = totalQuestions
        )
        AxiomLogger.v("Practice", "Practice session started for $title (total=$totalQuestions)")
    }

    fun onRecordQuestionAttempt(chapterId: String, attemptJson: String) {
        val tracker = activePracticeTracker ?: run {
            onStartPracticeSession(chapterId, 0)
            activePracticeTracker!!
        }
        runCatching {
            val obj = JSONObject(attemptJson)
            val tags = mutableListOf<String>()
            val tagsArr = obj.optJSONArray("tags")
            if (tagsArr != null) {
                for (i in 0 until tagsArr.length()) {
                    val t = tagsArr.optString(i)
                    if (t.isNotBlank()) tags += t
                }
            }
            val rec = QuestionAttemptRecord(
                questionId = obj.optString("questionId", obj.optString("id", "q_${tracker.attempts.size + 1}")),
                chapterId = chapterId,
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
        finalizePracticeSession("html_completed")
    }

    private fun finalizePracticeSession(reason: String) {
        val tracker = activePracticeTracker ?: return
        activePracticeTracker = null
        if (tracker.attempts.isEmpty()) return

        val correct = tracker.attempts.count { it.status.equals("correct", true) }
        val incorrect = tracker.attempts.count { it.status.equals("incorrect", true) }
        val skipped = tracker.attempts.count { it.status.equals("skipped", true) }
        val unattempted = (tracker.totalQuestions - tracker.attempts.size).coerceAtLeast(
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
            incorrectCount = incorrect,
            skippedCount = skipped,
            unattemptedCount = unattempted,
            attempts = tracker.attempts.toList()
        )
        viewModelScope.launch {
            progressRepo.recordPracticeSession(record)
            refreshAnalyticsState()
            _uiState.update {
                it.copy(snackbarMessage = "Practice session saved ($correct✓ · $incorrect✗ · $skipped skipped)")
            }
        }
    }

    private suspend fun refreshAnalyticsState() {
        progressRepo.load()
        val snap = progressRepo.snapshot.value
        _uiState.update {
            it.copy(
                progressSnapshot = snap,
                practiceSessions = snap.sessions,
                allQuestionAttempts = snap.attempts
            )
        }
    }

    // ---- Settings & Dev Mode ----

    fun updateUserName(name: String) {
        viewModelScope.launch {
            prefsRepo.updateUserName(name)
            if (name.trim().equals("devyash", ignoreCase = true)) {
                AxiomLogger.v("DevMode", "Developer Mode unlocked via Settings name.")
                _uiState.update { it.copy(snackbarMessage = "Developer Mode unlocked") }
            }
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefsRepo.updateThemeMode(mode) }
    }

    fun setShowStarterChapters(show: Boolean) {
        viewModelScope.launch { prefsRepo.updateShowStarterChapters(show) }
    }

    fun setUnloadWebViewForLocalAi(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.updateUnloadWebViewForLocalAi(enabled) }
    }

    fun setSimulateApi503(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.updateSimulateApi503(enabled)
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
            prefsRepo.updateApiConfig(apiKey, modelId, fallbackModelId, preferApiWhenOnline)
            _uiState.update { it.copy(snackbarMessage = "API configuration saved.") }
        }
    }

    fun setAiResponseMode(mode: AiResponseMode) {
        viewModelScope.launch { prefsRepo.updateAiResponseMode(mode) }
    }

    fun setAiTargetModel(target: AiTargetModel) {
        viewModelScope.launch {
            prefsRepo.updateAiTargetModel(target)
            AxiomLogger.v("AxiomVM", "AI Target Model switched to ${target.shortLabel}")
        }
    }

    fun updateInferenceParams(
        nThreads: Int? = null,
        nCtx: Int? = null,
        temperature: Float? = null,
        maxTokens: Int? = null,
        ragTopK: Int? = null
    ) {
        viewModelScope.launch {
            prefsRepo.updateInferenceParams(nThreads, nCtx, temperature, maxTokens, ragTopK)
        }
    }

    // ---- ZIP Management ----

    fun addZipSource(uri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = StoragePathResolver.queryDisplayName(app, uri) ?: "chapter.zip"
        val resolved = StoragePathResolver.resolveFileUriToPath(app, uri)
        val source = ZipSource(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            displayName = name,
            resolvedPath = resolved
        )
        viewModelScope.launch {
            val updated = _uiState.value.settings.zipSources + source
            prefsRepo.saveZipSources(updated)
            AxiomLogger.v("ZipManager", "Added study ZIP: $name")
            _uiState.update { it.copy(snackbarMessage = "Added study archive: $name") }
        }
    }

    fun removeZipSource(id: String) {
        viewModelScope.launch {
            val updated = _uiState.value.settings.zipSources.filterNot { it.id == id }
            prefsRepo.saveZipSources(updated)
        }
    }

    // ---- Model Folder & GGUF Direct Loading ----

    fun setModelFolder(treeUri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val resolvedPath = StoragePathResolver.resolveTreeUriToPath(treeUri)
        viewModelScope.launch {
            prefsRepo.setModelFolder(treeUri.toString(), resolvedPath)
            if (resolvedPath != null) {
                scanModelsInPath(resolvedPath, autoLoadPath = null)
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Could not resolve direct storage path for that folder.")
                }
            }
        }
    }

    fun rescanModelFolder() {
        val path = _uiState.value.settings.modelFolderPath ?: return
        scanModelsInPath(path, autoLoadPath = null)
    }

    private fun scanModelsInPath(folderPath: String, autoLoadPath: String?) {
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                val dir = File(folderPath)
                if (!dir.exists() || !dir.isDirectory) emptyList()
                else dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) }
                    ?.sortedBy { it.name.lowercase() }
                    ?.map { ModelFileEntry(it.name, it.absolutePath, it.length()) }
                    ?: emptyList()
            }
            _uiState.update { it.copy(discoveredModels = found) }
            if (autoLoadPath != null && found.any { it.absolutePath == autoLoadPath } && !llamaEngine.isModelLoaded) {
                val target = found.first { it.absolutePath == autoLoadPath }
                selectAndLoadModel(target)
            }
        }
    }

    fun selectAndLoadModel(entry: ModelFileEntry) {
        viewModelScope.launch {
            _uiState.update { it.copy(isModelLoading = true, modelStatusMessage = "Loading ${entry.name} via mmap...") }
            val result = llamaEngine.loadModel(entry.absolutePath)
            result.fold(
                onSuccess = {
                    prefsRepo.setSelectedModel(entry.absolutePath, entry.name)
                    _uiState.update {
                        it.copy(
                            isModelLoading = false,
                            loadedModelName = entry.name,
                            modelStatusMessage = "Loaded ${entry.name} (${entry.sizeFormatted})",
                            snackbarMessage = "Offline model ready: ${entry.name}"
                        )
                    }
                    val activeSubj = _uiState.value.activeSession?.chapter?.subject ?: ""
                    applyAppropriateSubjectAdapter(activeSubj)
                    refreshEngineStatus()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isModelLoading = false,
                            loadedModelName = null,
                            modelStatusMessage = err.message ?: "Failed to load model.",
                            snackbarMessage = err.message ?: "Failed to load model."
                        )
                    }
                    refreshEngineStatus()
                }
            )
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            llamaEngine.unloadModel()
            prefsRepo.setSelectedModel(null, null)
            _uiState.update {
                it.copy(
                    loadedModelName = null,
                    activeSubjectAdapterName = null,
                    modelStatusMessage = "Model unloaded from RAM."
                )
            }
            refreshEngineStatus()
        }
    }

    // ---- External Global Markdown RAG Sources ----

    fun addRagFile(uri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = StoragePathResolver.queryDisplayName(app, uri) ?: "notes.md"
        val source = RagSource(UUID.randomUUID().toString(), uri.toString(), name, isFolder = false)
        viewModelScope.launch {
            val updated = _uiState.value.settings.ragSources + source
            prefsRepo.saveRagSources(updated)
            reindexGlobalRag(updated)
        }
    }

    fun addRagFolder(treeUri: Uri) {
        val app = getApplication<Application>()
        runCatching {
            app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val path = StoragePathResolver.resolveTreeUriToPath(treeUri)
        val label = path?.substringAfterLast('/') ?: "RAG Folder"
        val source = RagSource(UUID.randomUUID().toString(), treeUri.toString(), label, isFolder = true)
        viewModelScope.launch {
            val updated = _uiState.value.settings.ragSources + source
            prefsRepo.saveRagSources(updated)
            reindexGlobalRag(updated)
        }
    }

    fun removeRagSource(id: String) {
        viewModelScope.launch {
            val updated = _uiState.value.settings.ragSources.filterNot { it.id == id }
            prefsRepo.saveRagSources(updated)
            reindexGlobalRag(updated)
        }
    }

    fun reindexRag() {
        reindexGlobalRag(_uiState.value.settings.ragSources)
    }

    private fun reindexGlobalRag(sources: List<RagSource>) {
        viewModelScope.launch {
            _uiState.update { it.copy(isIndexingRag = true) }
            sqliteRag.indexGlobalSources(sources)
            val activeChapterId = _uiState.value.activeSession?.chapter?.id
            val count = withContext(Dispatchers.IO) { sqliteRag.countSections(activeChapterId) }
            _uiState.update { it.copy(isIndexingRag = false, ragChunkCount = count) }
        }
    }

    // ---- Dev Tools Helpers ----

    fun runLocalModelPing() {
        if (_uiState.value.isDevPingRunning) return
        viewModelScope.launch {
            val settings = _uiState.value.settings
            _uiState.update { it.copy(isDevPingRunning = true, devPingResult = "Running local Qwen/GGUF ping...") }
            if (!llamaEngine.isModelLoaded) {
                val path = settings.selectedModelPath
                if (path.isNullOrBlank()) {
                    _uiState.update { it.copy(isDevPingRunning = false, devPingResult = "No GGUF model selected in Settings.") }
                    return@launch
                }
                val loaded = llamaEngine.loadModel(path)
                if (loaded.isFailure) {
                    _uiState.update { it.copy(isDevPingRunning = false, devPingResult = "Load failed: ${loaded.exceptionOrNull()?.message}") }
                    return@launch
                }
                _uiState.update { it.copy(loadedModelName = settings.selectedModelName) }
            }

            val t0 = System.currentTimeMillis()
            val out = StringBuilder()
            var tokCount = 0
            val res = runCatching {
                llamaEngine.generateChatStream(
                    turns = listOf(
                        PromptTurn("system", "Reply concisely."),
                        PromptTurn("user", "Say hello in 5 words.")
                    ),
                    nCtx = 2048,
                    nThreads = settings.nThreads,
                    maxTokens = 32,
                    temperature = 0.2f,
                    disableThinking = true
                ).collect { ev ->
                    if (ev is LlamaStreamEvent.Token) {
                        tokCount++
                        out.append(ev.text)
                    }
                }
            }
            val dt = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val tps = (tokCount * 1000.0) / dt
            res.fold(
                onSuccess = {
                    val summary = "OK in ${dt}ms (${String.format("%.1f", tps)} tok/s · ${llamaEngine.cpuTopologySummary()}): \"${out.toString().trim()}\""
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
            refreshAnalyticsState()
            _uiState.update { it.copy(snackbarMessage = "Cleared all analytics data.") }
        }
    }

    fun clearAllAiSessions() {
        viewModelScope.launch {
            aiSessionRepo.clearAll()
            refreshAiSessionsState()
            _uiState.update { it.copy(activeAiSessionId = null, chatMessages = emptyList(), snackbarMessage = "Cleared all AI chat sessions.") }
        }
    }

    // ---- AI Sessions Persistence ----

    private suspend fun refreshAiSessionsState() {
        aiSessionRepo.load()
        val list = aiSessionRepo.sessions.value
        _uiState.update { it.copy(aiSessions = list) }
    }

    fun startNewAiSession() {
        stopGeneration()
        _uiState.update { it.copy(activeAiSessionId = null, chatMessages = emptyList()) }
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
            refreshAiSessionsState()
            if (_uiState.value.activeAiSessionId == sessionId) {
                _uiState.update { it.copy(activeAiSessionId = null, chatMessages = emptyList()) }
            }
        }
    }

    private fun persistCurrentAiSession() {
        val st = _uiState.value
        val messages = st.chatMessages
        if (messages.isEmpty()) return
        val sessionId = st.activeAiSessionId ?: UUID.randomUUID().toString()
        val chapter = st.activeSession?.chapter
        val now = System.currentTimeMillis()
        val existing = st.aiSessions.firstOrNull { it.id == sessionId }
        val record = AiChatSession(
            id = sessionId,
            chapterId = chapter?.id ?: existing?.chapterId ?: "general",
            chapterTitle = chapter?.title ?: existing?.chapterTitle ?: "Study Session",
            subject = chapter?.subject ?: existing?.subject ?: "General",
            topicLabel = st.pageMetadata.topic.ifBlank { existing?.topicLabel ?: "" },
            createdAtMs = existing?.createdAtMs ?: now,
            updatedAtMs = now,
            messages = messages
        )
        viewModelScope.launch {
            aiSessionRepo.upsertSession(record)
            aiSessionRepo.load()
            val list = aiSessionRepo.sessions.value
            _uiState.update { it.copy(activeAiSessionId = sessionId, aiSessions = list) }
        }
    }

    // ---- Circle-to-Ask & Context-Aware 8K Hybrid AI Engine ----

    fun setCircledSelection(selection: CircledSelection?) {
        _uiState.update { it.copy(circledSelection = selection) }
    }

    fun stopGeneration() {
        generationJob?.cancel()
        generationJob = null
        backgroundThoroughJob?.cancel()
        backgroundThoroughJob = null
        llamaEngine.stopGeneration()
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

    fun sendAiPrompt(rawQuestion: String) {
        val question = rawQuestion.trim()
        if (question.isEmpty() || _uiState.value.isGenerating) return

        val settings = _uiState.value.settings
        val session = _uiState.value.activeSession
        val chapterId = session?.chapter?.id ?: "__global__"
        val pageMeta = _uiState.value.pageMetadata
        val circled = _uiState.value.circledSelection
        val priorMessages = _uiState.value.chatMessages
        val canUseApi = settings.geminiApiKey.isNotBlank() && geminiApi.isOnline()

        // Decide whether this request uses Cloud API or Local GGUF based on the AI Target Model button
        val target = settings.aiTargetModel
        val useApi = when (target) {
            AiTargetModel.OFFLINE -> false
            AiTargetModel.ONLINE_PRIMARY, AiTargetModel.ONLINE_FALLBACK -> true
            AiTargetModel.AUTO -> canUseApi && (settings.preferApiWhenOnline || !llamaEngine.isModelLoaded)
        }

        if (useApi && !canUseApi) {
            _uiState.update {
                it.copy(snackbarMessage = "Cloud model selected, but you're offline or API key is empty. Switch target to Offline or add your key.")
            }
            return
        }
        if (!useApi && !llamaEngine.isModelLoaded && settings.selectedModelPath.isNullOrBlank()) {
            _uiState.update {
                it.copy(snackbarMessage = "No offline GGUF model loaded. Load Qwen3-1.7B in Settings or switch to a Cloud model.")
            }
            return
        }

        // Smart Context-Aware History Filter: only include past chat if relevant to this question!
        val selectedHistory = ChatContextSelector.selectRelevantHistory(
            historyMessages = priorMessages,
            newQuestion = question,
            circledText = circled?.extractedText.orEmpty(),
            maxCharBudget = 4800
        )
        AxiomLogger.v("ChatContext", selectedHistory.reason)

        // Mode-aware SQLite Markdown RAG retrieval (Fast -> fast.md, Thorough -> depth.md)
        val ragQuery = buildString {
            if (!circled?.extractedText.isNullOrBlank()) {
                append(circled!!.extractedText).append(' ')
            }
            append(question)
        }
        val initialDepthMode = when (settings.aiResponseMode) {
            AiResponseMode.FAST, AiResponseMode.AUTO -> AiResponseMode.FAST
            AiResponseMode.THOROUGH -> AiResponseMode.THOROUGH
        }
        val preferredTier = if (initialDepthMode == AiResponseMode.FAST) "fast" else "depth"
        val ragHits = sqliteRag.retrieve(
            chapterId = chapterId,
            query = ragQuery,
            preferredTier = preferredTier,
            activeTopic = pageMeta.topic,
            activeSubtopic = pageMeta.subtopic,
            topK = settings.ragTopK.coerceIn(1, 8),
            maxTotalChars = 14000
        )
        AxiomLogger.v(
            "SqliteRAG",
            "Tier=$preferredTier · Query='${ragQuery.take(80)}' -> ${ragHits.size} section(s) (${ragHits.sumOf { it.snippet.length }} chars)"
        )

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            content = question,
            hasImageAttachment = circled?.pngBytes != null
        )

        val firstMsgId = UUID.randomUUID().toString()
        val firstAssistantMsg = ChatMessage(
            id = firstMsgId,
            isUser = false,
            content = "",
            ragHits = ragHits,
            isStreaming = true,
            modeBadge = if (initialDepthMode == AiResponseMode.FAST) "Fast" else "Thorough",
            engineBadge = resolveEngineLabel(settings, canUseApi, _uiState.value.loadedModelName),
            statusNote = if (selectedHistory.includedPairs > 0) "Using ${selectedHistory.includedPairs} relevant prior turn(s)" else null,
            isBackgroundThoroughPending = settings.aiResponseMode == AiResponseMode.AUTO
        )

        _uiState.update {
            it.copy(
                chatMessages = it.chatMessages + userMsg + firstAssistantMsg,
                circledSelection = null,
                isGenerating = true,
                generationStage = if (useApi) "Sending to Cloud AI..." else "Preparing 8K context...",
                generationProgressPct = 10
            )
        }

        generationJob = viewModelScope.launch {
            val firstSucceeded = runSinglePass(
                targetMessageId = firstMsgId,
                targetModel = target,
                useApi = useApi,
                settings = settings,
                session = session,
                pageMeta = pageMeta,
                circled = circled,
                ragHits = ragHits,
                historyTurns = selectedHistory.turns,
                userQuestion = question,
                depthMode = initialDepthMode
            )

            _uiState.update {
                it.copy(isGenerating = false, generationStage = null, generationProgressPct = 0)
            }
            persistCurrentAiSession()

            // AUTO mode: spawn Thorough pass in background using depth.md SQLite RAG
            if (settings.aiResponseMode == AiResponseMode.AUTO && firstSucceeded) {
                backgroundThoroughJob?.cancel()
                backgroundThoroughJob = viewModelScope.launch {
                    val depthHits = withContext(Dispatchers.IO) {
                        sqliteRag.retrieve(
                            chapterId = chapterId,
                            query = ragQuery,
                            preferredTier = "depth",
                            activeTopic = pageMeta.topic,
                            activeSubtopic = pageMeta.subtopic,
                            topK = settings.ragTopK.coerceIn(1, 8),
                            maxTotalChars = 16000
                        )
                    }
                    val thoroughRes = runSinglePassCapture(
                        targetModel = target,
                        useApi = useApi,
                        settings = settings,
                        session = session,
                        pageMeta = pageMeta,
                        circled = circled,
                        ragHits = depthHits,
                        historyTurns = selectedHistory.turns,
                        userQuestion = question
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
                                ragHits = depthHits,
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
                _uiState.update { st ->
                    st.copy(chatMessages = st.chatMessages.map {
                        if (it.id == firstMsgId) it.copy(isBackgroundThoroughPending = false) else it
                    })
                }
            }
        }
    }

    private suspend fun runSinglePass(
        targetMessageId: String,
        targetModel: AiTargetModel,
        useApi: Boolean,
        settings: AppSettings,
        session: ActiveSession?,
        pageMeta: PageMetadata,
        circled: CircledSelection?,
        ragHits: List<RagHit>,
        historyTurns: List<PromptTurn>,
        userQuestion: String,
        depthMode: AiResponseMode
    ): Boolean {
        val sysPrompt = buildSystemInstruction(session, pageMeta, circled, ragHits, depthMode)

        if (useApi) {
            val res = when (targetModel) {
                AiTargetModel.ONLINE_PRIMARY -> geminiApi.generateDirect(
                    apiKey = settings.geminiApiKey,
                    modelId = settings.apiModelId,
                    systemInstruction = sysPrompt,
                    historyTurns = historyTurns,
                    userPrompt = userQuestion,
                    imagePngBytes = circled?.pngBytes,
                    maxOutputTokens = settings.maxTokens,
                    temperature = settings.temperature
                )
                AiTargetModel.ONLINE_FALLBACK -> geminiApi.generateDirect(
                    apiKey = settings.geminiApiKey,
                    modelId = settings.fallbackApiModelId,
                    systemInstruction = sysPrompt,
                    historyTurns = historyTurns,
                    userPrompt = userQuestion,
                    imagePngBytes = circled?.pngBytes,
                    maxOutputTokens = settings.maxTokens,
                    temperature = settings.temperature
                )
                else -> geminiApi.generateWithFallback(
                    apiKey = settings.geminiApiKey,
                    primaryModelId = settings.apiModelId,
                    fallbackModelId = settings.fallbackApiModelId,
                    systemInstruction = sysPrompt,
                    historyTurns = historyTurns,
                    userPrompt = userQuestion,
                    imagePngBytes = circled?.pngBytes,
                    maxOutputTokens = settings.maxTokens,
                    temperature = settings.temperature,
                    simulatePrimary503 = settings.isDevMode && settings.simulateApi503
                )
            }

            return res.fold(
                onSuccess = { apiResp ->
                    val fallbackNote = if (apiResp.didFallback) {
                        "High demand on ${settings.apiModelId} (503) — answered via ${apiResp.modelUsed}"
                    } else null
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) {
                                    m.copy(
                                        content = apiResp.text,
                                        isStreaming = false,
                                        engineBadge = "Cloud · ${apiResp.modelUsed}",
                                        statusNote = listOfNotNull(m.statusNote, fallbackNote).joinToString(" · ").ifBlank { null }
                                    )
                                } else m
                            }
                        )
                    }
                    true
                },
                onFailure = { err ->
                    // In AUTO mode, silently fall back to local GGUF if loaded
                    if (targetModel == AiTargetModel.AUTO && llamaEngine.isModelLoaded) {
                        AxiomLogger.w("AxiomVM", "Cloud failed in Auto mode, falling back to local GGUF", err.message)
                        return runLocalGenerationPass(
                            targetMessageId, settings, sysPrompt, historyTurns, userQuestion, depthMode,
                            fallbackStatusNote = "Cloud unavailable — answered offline"
                        )
                    }
                    val detail = err.message ?: "Cloud request failed."
                    _uiState.update { st ->
                        st.copy(
                            chatMessages = st.chatMessages.map { m ->
                                if (m.id == targetMessageId) {
                                    m.copy(
                                        content = "Cloud AI unavailable: $detail",
                                        isStreaming = false,
                                        devErrorDetail = if (settings.isDevMode) detail else null
                                    )
                                } else m
                            }
                        )
                    }
                    false
                }
            )
        }

        // Local GGUF generation
        return runLocalGenerationPass(
            targetMessageId, settings, sysPrompt, historyTurns, userQuestion, depthMode, fallbackStatusNote = null
        )
    }

    private suspend fun runLocalGenerationPass(
        targetMessageId: String,
        settings: AppSettings,
        sysPrompt: String,
        historyTurns: List<PromptTurn>,
        userQuestion: String,
        depthMode: AiResponseMode,
        fallbackStatusNote: String?
    ): Boolean {
        if (!llamaEngine.isModelLoaded) {
            val savedPath = settings.selectedModelPath
            if (!savedPath.isNullOrBlank()) {
                _uiState.update { it.copy(generationStage = "Loading GGUF model...", generationProgressPct = 5) }
                val loaded = llamaEngine.loadModel(savedPath)
                if (loaded.isSuccess) {
                    _uiState.update { it.copy(loadedModelName = settings.selectedModelName) }
                    applyAppropriateSubjectAdapter(_uiState.value.activeSession?.chapter?.subject ?: "")
                }
            }
        }

        if (!llamaEngine.isModelLoaded) {
            val nativeErr = llamaEngine.lastError().ifBlank { "No offline GGUF model loaded." }
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == targetMessageId) {
                            m.copy(
                                content = "Offline model not ready. $nativeErr",
                                isStreaming = false,
                                devErrorDetail = if (settings.isDevMode) nativeErr else null
                            )
                        } else m
                    }
                )
            }
            return false
        }

        val turns = buildList {
            add(PromptTurn("system", sysPrompt))
            addAll(historyTurns)
            add(PromptTurn("user", userQuestion))
        }

        val accumulated = StringBuilder()
        var succeeded = true
        val adapterBadge = _uiState.value.activeSubjectAdapterName?.let { " + $it" } ?: ""

        runCatching {
            llamaEngine.generateChatStream(
                turns = turns,
                nCtx = settings.nCtx,
                nThreads = settings.nThreads,
                maxTokens = settings.maxTokens, // 0 = unrestricted!
                temperature = settings.temperature,
                disableThinking = (depthMode == AiResponseMode.FAST)
            ).collect { event ->
                when (event) {
                    is LlamaStreamEvent.Progress -> {
                        _uiState.update {
                            it.copy(
                                generationStage = event.stage,
                                generationProgressPct = event.percent
                            )
                        }
                    }
                    is LlamaStreamEvent.Token -> {
                        accumulated.append(event.text)
                        val snapshot = accumulated.toString()
                        _uiState.update { st ->
                            st.copy(
                                chatMessages = st.chatMessages.map { m ->
                                    if (m.id == targetMessageId) {
                                        m.copy(
                                            content = snapshot,
                                            engineBadge = "Offline · ${settings.selectedModelName ?: "GGUF"}$adapterBadge",
                                            statusNote = listOfNotNull(m.statusNote, fallbackStatusNote).distinct().joinToString(" · ").ifBlank { null }
                                        )
                                    } else m
                                }
                            )
                        }
                    }
                }
            }
        }.onFailure { err ->
            succeeded = false
            val nativeErr = llamaEngine.lastError().ifBlank { err.message ?: "Local inference failed." }
            AxiomLogger.e("AxiomVM", "Local inference error", nativeErr)
            _uiState.update { st ->
                st.copy(
                    chatMessages = st.chatMessages.map { m ->
                        if (m.id == targetMessageId) {
                            m.copy(
                                content = accumulated.toString().ifBlank { "Error: $nativeErr" },
                                isStreaming = false,
                                devErrorDetail = if (settings.isDevMode) nativeErr else null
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
        return succeeded && accumulated.isNotBlank()
    }

    private suspend fun runSinglePassCapture(
        targetModel: AiTargetModel,
        useApi: Boolean,
        settings: AppSettings,
        session: ActiveSession?,
        pageMeta: PageMetadata,
        circled: CircledSelection?,
        ragHits: List<RagHit>,
        historyTurns: List<PromptTurn>,
        userQuestion: String
    ): Triple<String, String, String?>? {
        val sysPrompt = buildSystemInstruction(session, pageMeta, circled, ragHits, AiResponseMode.THOROUGH)
        if (useApi) {
            val res = when (targetModel) {
                AiTargetModel.ONLINE_PRIMARY -> geminiApi.generateDirect(
                    settings.geminiApiKey, settings.apiModelId, sysPrompt, historyTurns, userQuestion, circled?.pngBytes, settings.maxTokens, settings.temperature
                )
                AiTargetModel.ONLINE_FALLBACK -> geminiApi.generateDirect(
                    settings.geminiApiKey, settings.fallbackApiModelId, sysPrompt, historyTurns, userQuestion, circled?.pngBytes, settings.maxTokens, settings.temperature
                )
                else -> geminiApi.generateWithFallback(
                    settings.geminiApiKey, settings.apiModelId, settings.fallbackApiModelId, sysPrompt, historyTurns, userQuestion, circled?.pngBytes, settings.maxTokens, settings.temperature,
                    simulatePrimary503 = settings.isDevMode && settings.simulateApi503
                )
            }.getOrNull() ?: return null
            val note = if (res.didFallback) "High demand on ${settings.apiModelId} (503) — answered via ${res.modelUsed}" else null
            return Triple(res.text, "Cloud · ${res.modelUsed}", note)
        }

        if (!llamaEngine.isModelLoaded) return null
        val turns = buildList {
            add(PromptTurn("system", sysPrompt))
            addAll(historyTurns)
            add(PromptTurn("user", userQuestion))
        }
        val sb = StringBuilder()
        runCatching {
            llamaEngine.generateChatStream(
                turns = turns,
                nCtx = settings.nCtx,
                nThreads = settings.nThreads,
                maxTokens = settings.maxTokens,
                temperature = settings.temperature,
                disableThinking = false
            ).collect { ev ->
                if (ev is LlamaStreamEvent.Token) sb.append(ev.text)
            }
        }
        val text = sb.toString().trim()
        return if (text.isNotEmpty()) Triple(text, "Offline · ${settings.selectedModelName ?: "GGUF"}", null) else null
    }

    private fun buildSystemInstruction(
        session: ActiveSession?,
        pageMeta: PageMetadata,
        circled: CircledSelection?,
        ragHits: List<RagHit>,
        depthMode: AiResponseMode
    ): String {
        return buildString {
            append("You are Axiom, an expert JEE tutor. ")
            if (depthMode == AiResponseMode.FAST) {
                append("Give a crisp, direct, easy-to-follow explanation focused on the core concept, formula, and intuition. ")
            } else {
                append("Give a complete, crystal-clear, step-by-step explanation with intuition, formulas, examples, and JEE exam traps. ")
            }
            if (session != null) {
                append("\nContext: Subject=${session.chapter.subject}; Chapter=${session.chapter.title}")
                if (pageMeta.topic.isNotBlank()) append("; Topic=${pageMeta.topic}")
                if (pageMeta.subtopic.isNotBlank()) append("; Subtopic=${pageMeta.subtopic}")
                append(".")
            }
            if (circled != null && circled.extractedText.isNotBlank()) {
                append("\nCircled excerpt from page:\n")
                append(circled.extractedText)
            }
            if (ragHits.isNotEmpty()) {
                append("\n\nGrounding Notes (Markdown RAG):\n")
                ragHits.forEachIndexed { idx, hit ->
                    append("\n--- Reference ${idx + 1} (${hit.sourceName}) ---\n")
                    append(hit.snippet)
                }
            }
        }
    }

    // ---- Kokoro Dynamic TTS Management ----

    fun importKokoroModelFolder(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        viewModelScope.launch {
            showSnackbar("Importing Kokoro TTS model folder…")
            val imported = withContext(Dispatchers.IO) {
                kokoroTtsEngine.importModelFolder(uri)
            }
            if (imported == null) {
                showSnackbar("Invalid Kokoro folder — needs model(.int8).onnx, voices.bin & tokens.txt")
                return@launch
            }
            val current = _uiState.value.settings.kokoroModels.filterNot { it.id == imported.id }
            val updated = current + imported
            prefsRepo.saveKokoroModels(updated)
            if (_uiState.value.settings.defaultKokoroModelId.isNullOrBlank()) {
                prefsRepo.updateKokoroDefaults(modelId = imported.id)
            }
            showSnackbar("Imported Kokoro model: ${imported.displayName} (${imported.sizeFormatted})")
        }
    }

    fun removeKokoroModel(modelId: String) {
        viewModelScope.launch {
            val target = _uiState.value.settings.kokoroModels.firstOrNull { it.id == modelId }
            if (target != null) {
                withContext(Dispatchers.IO) { kokoroTtsEngine.deleteModelFiles(target) }
            }
            val updated = _uiState.value.settings.kokoroModels.filterNot { it.id == modelId }
            prefsRepo.saveKokoroModels(updated)
            if (_uiState.value.settings.defaultKokoroModelId == modelId) {
                prefsRepo.updateKokoroDefaults(modelId = updated.firstOrNull()?.id ?: "")
            }
            showSnackbar("Removed Kokoro model")
        }
    }

    fun updateKokoroDefaults(modelId: String? = null, voice: String? = null, speed: Float? = null) {
        viewModelScope.launch {
            prefsRepo.updateKokoroDefaults(modelId = modelId, voice = voice, speed = speed)
        }
    }

    fun testKokoroVoice() {
        val s = _uiState.value.settings
        val cfg = JSONObject().apply {
            if (!s.defaultKokoroModelId.isNullOrBlank()) put("model", s.defaultKokoroModelId)
            put("voice", s.defaultKokoroVoice)
            put("speed", s.defaultKokoroSpeed.toDouble())
        }.toString()
        kokoroTtsEngine.speak(
            cueId = "settings_test",
            text = "Hello! Axiom dynamic Kokoro speech is ready for your JEE study session.",
            configJson = cfg
        )
    }


    fun refreshRuntimeStatus() {
        _uiState.update {
            it.copy(
                hasAllFilesAccess = StoragePathResolver.hasAllFilesAccess(),
                isNativeLlamaAvailable = llamaEngine.isNativeEngineAvailable,
                cpuTopologySummary = llamaEngine.cpuTopologySummary()
            )
        }
        val folderPath = _uiState.value.settings.modelFolderPath
        if (!folderPath.isNullOrBlank() && StoragePathResolver.hasAllFilesAccess()) {
            rescanModelFolder()
        }
    }

    private fun showSnackbar(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    override fun onCleared() {
        super.onCleared()
        llamaEngine.stopGeneration()
        kokoroTtsEngine.release()
    }
}
