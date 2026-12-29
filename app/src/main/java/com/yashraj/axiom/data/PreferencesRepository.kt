package com.yashraj.axiom.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.axiomDataStore by preferencesDataStore(name = "axiom_settings_v1")

class PreferencesRepository(private val context: Context) {

    private object Keys {
        val USER_NAME = stringPreferencesKey("user_name")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SHOW_STARTERS = booleanPreferencesKey("show_starter_chapters")
        val MODEL_FOLDER_URI = stringPreferencesKey("model_folder_uri")
        val MODEL_FOLDER_PATH = stringPreferencesKey("model_folder_path")
        val SELECTED_MODEL_PATH = stringPreferencesKey("selected_model_path")
        val SELECTED_MODEL_NAME = stringPreferencesKey("selected_model_name")
        val ZIP_SOURCES_JSON = stringPreferencesKey("zip_sources_json")
        val RAG_SOURCES_JSON = stringPreferencesKey("rag_sources_json")
        val N_THREADS = intPreferencesKey("n_threads")
        val N_CTX = intPreferencesKey("n_ctx")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val RAG_TOP_K = intPreferencesKey("rag_top_k")
        val CHAPTER_MODES_JSON = stringPreferencesKey("chapter_modes_json")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val API_MODEL_ID = stringPreferencesKey("api_model_id")
        val FALLBACK_API_MODEL_ID = stringPreferencesKey("fallback_api_model_id")
        val PREFER_API_ONLINE = booleanPreferencesKey("prefer_api_online")
        val AI_RESPONSE_MODE = stringPreferencesKey("ai_response_mode")
        val UNLOAD_WEBVIEW_LOCAL_AI = booleanPreferencesKey("unload_webview_local_ai")
        val SIMULATE_API_503 = booleanPreferencesKey("simulate_api_503")
    }

    val settingsFlow: Flow<AppSettings> = context.axiomDataStore.data.map { prefs ->
        AppSettings(
            userName = prefs[Keys.USER_NAME] ?: "",
            themeMode = AppThemeMode.fromId(prefs[Keys.THEME_MODE]),
            showStarterChapters = prefs[Keys.SHOW_STARTERS] ?: true,
            modelFolderUri = prefs[Keys.MODEL_FOLDER_URI],
            modelFolderPath = prefs[Keys.MODEL_FOLDER_PATH],
            selectedModelPath = prefs[Keys.SELECTED_MODEL_PATH],
            selectedModelName = prefs[Keys.SELECTED_MODEL_NAME],
            zipSources = decodeZipSources(prefs[Keys.ZIP_SOURCES_JSON]),
            ragSources = decodeRagSources(prefs[Keys.RAG_SOURCES_JSON]),
            nThreads = prefs[Keys.N_THREADS] ?: 4,
            nCtx = prefs[Keys.N_CTX] ?: 2048,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.45f,
            maxTokens = prefs[Keys.MAX_TOKENS] ?: 384,
            ragTopK = prefs[Keys.RAG_TOP_K] ?: 2,
            chapterLastModes = decodeStringMap(prefs[Keys.CHAPTER_MODES_JSON]),
            geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: "",
            apiModelId = prefs[Keys.API_MODEL_ID]?.ifBlank { "gemma-4-31b-it" } ?: "gemma-4-31b-it",
            fallbackApiModelId = prefs[Keys.FALLBACK_API_MODEL_ID]?.ifBlank { "gemma-3-27b-it" } ?: "gemma-3-27b-it",
            preferApiWhenOnline = prefs[Keys.PREFER_API_ONLINE] ?: true,
            aiResponseMode = AiResponseMode.fromId(prefs[Keys.AI_RESPONSE_MODE]),
            unloadWebViewForLocalAi = prefs[Keys.UNLOAD_WEBVIEW_LOCAL_AI] ?: true,
            simulateApi503 = prefs[Keys.SIMULATE_API_503] ?: false
        )
    }

    suspend fun updateUserName(name: String) {
        context.axiomDataStore.edit { it[Keys.USER_NAME] = name.trim() }
    }

    suspend fun updateThemeMode(mode: AppThemeMode) {
        context.axiomDataStore.edit { it[Keys.THEME_MODE] = mode.id }
    }

    suspend fun updateShowStarterChapters(show: Boolean) {
        context.axiomDataStore.edit { it[Keys.SHOW_STARTERS] = show }
    }

    suspend fun updateUnloadWebViewForLocalAi(enabled: Boolean) {
        context.axiomDataStore.edit { it[Keys.UNLOAD_WEBVIEW_LOCAL_AI] = enabled }
    }

    suspend fun updateSimulateApi503(enabled: Boolean) {
        context.axiomDataStore.edit { it[Keys.SIMULATE_API_503] = enabled }
    }

    suspend fun updateApiConfig(
        apiKey: String? = null,
        modelId: String? = null,
        fallbackModelId: String? = null,
        preferApiWhenOnline: Boolean? = null
    ) {
        context.axiomDataStore.edit { prefs ->
            apiKey?.let { prefs[Keys.GEMINI_API_KEY] = it.trim() }
            modelId?.let { prefs[Keys.API_MODEL_ID] = it.trim().ifBlank { "gemma-4-31b-it" } }
            fallbackModelId?.let { prefs[Keys.FALLBACK_API_MODEL_ID] = it.trim().ifBlank { "gemma-3-27b-it" } }
            preferApiWhenOnline?.let { prefs[Keys.PREFER_API_ONLINE] = it }
        }
    }

    suspend fun updateAiResponseMode(mode: AiResponseMode) {
        context.axiomDataStore.edit { it[Keys.AI_RESPONSE_MODE] = mode.id }
    }

    suspend fun setModelFolder(uriString: String, resolvedPath: String?) {
        context.axiomDataStore.edit {
            it[Keys.MODEL_FOLDER_URI] = uriString
            if (resolvedPath != null) it[Keys.MODEL_FOLDER_PATH] = resolvedPath
            else it.remove(Keys.MODEL_FOLDER_PATH)
        }
    }

    suspend fun setSelectedModel(path: String?, name: String?) {
        context.axiomDataStore.edit {
            if (path != null && name != null) {
                it[Keys.SELECTED_MODEL_PATH] = path
                it[Keys.SELECTED_MODEL_NAME] = name
            } else {
                it.remove(Keys.SELECTED_MODEL_PATH)
                it.remove(Keys.SELECTED_MODEL_NAME)
            }
        }
    }

    suspend fun saveZipSources(sources: List<ZipSource>) {
        context.axiomDataStore.edit { it[Keys.ZIP_SOURCES_JSON] = encodeZipSources(sources) }
    }

    suspend fun saveRagSources(sources: List<RagSource>) {
        context.axiomDataStore.edit { it[Keys.RAG_SOURCES_JSON] = encodeRagSources(sources) }
    }

    suspend fun updateInferenceParams(
        nThreads: Int? = null,
        nCtx: Int? = null,
        temperature: Float? = null,
        maxTokens: Int? = null,
        ragTopK: Int? = null
    ) {
        context.axiomDataStore.edit { prefs ->
            nThreads?.let { prefs[Keys.N_THREADS] = it }
            nCtx?.let { prefs[Keys.N_CTX] = it }
            temperature?.let { prefs[Keys.TEMPERATURE] = it }
            maxTokens?.let { prefs[Keys.MAX_TOKENS] = it }
            ragTopK?.let { prefs[Keys.RAG_TOP_K] = it }
        }
    }

    suspend fun recordChapterMode(chapterId: String, mode: StartMode) {
        context.axiomDataStore.edit { prefs ->
            val current = decodeStringMap(prefs[Keys.CHAPTER_MODES_JSON]).toMutableMap()
            current[chapterId] = mode.id
            prefs[Keys.CHAPTER_MODES_JSON] = encodeStringMap(current)
        }
    }

    private fun encodeZipSources(list: List<ZipSource>): String {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("uriString", s.uriString)
                put("displayName", s.displayName)
                if (s.resolvedPath != null) put("resolvedPath", s.resolvedPath)
            })
        }
        return arr.toString()
    }

    private fun decodeZipSources(raw: String?): List<ZipSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                ZipSource(
                    id = obj.getString("id"),
                    uriString = obj.getString("uriString"),
                    displayName = obj.getString("displayName"),
                    resolvedPath = obj.optString("resolvedPath").takeIf { it.isNotBlank() }
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeRagSources(list: List<RagSource>): String {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("id", s.id)
                put("uriString", s.uriString)
                put("displayName", s.displayName)
                put("isFolder", s.isFolder)
            })
        }
        return arr.toString()
    }

    private fun decodeRagSources(raw: String?): List<RagSource> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                RagSource(
                    id = obj.getString("id"),
                    uriString = obj.getString("uriString"),
                    displayName = obj.getString("displayName"),
                    isFolder = obj.optBoolean("isFolder", false)
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeStringMap(map: Map<String, String>): String {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    private fun decodeStringMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val result = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                result[k] = obj.getString(k)
            }
            result
        }.getOrDefault(emptyMap())
    }
}
