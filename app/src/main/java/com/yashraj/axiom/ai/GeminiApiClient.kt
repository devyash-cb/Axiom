package com.yashraj.axiom.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight zero-dependency REST client for Google AI Studio (e.g., gemma-4-31b-it).
 * Supports text + optional PNG image attachment for Circle-to-Ask.
 */
class GeminiApiClient(private val context: Context) {

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    suspend fun generateContent(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        userPrompt: String,
        imagePngBytes: ByteArray?,
        maxOutputTokens: Int,
        temperature: Float
    ): Result<String> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("API key is empty."))
        }

        val cleanModel = modelId.trim().removePrefix("models/")
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=${apiKey.trim()}"

        runCatching {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 90_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            // Note: Gemma models on AI Studio work most reliably when system instructions
            // are prepended cleanly to the user turn (some Gemma endpoints reject system_instruction).
            val combinedText = buildString {
                if (systemInstruction.isNotBlank()) {
                    append(systemInstruction)
                    append("\n\n---\nUser Question:\n")
                }
                append(userPrompt)
            }

            val parts = JSONArray().apply {
                put(JSONObject().put("text", combinedText))
                if (imagePngBytes != null && imagePngBytes.isNotEmpty()) {
                    val b64 = Base64.encodeToString(imagePngBytes, Base64.NO_WRAP)
                    put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/png")
                                .put("data", b64)
                        )
                    )
                }
            }

            val payload = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", parts)
                    )
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", temperature.toDouble())
                        .put("maxOutputTokens", maxOutputTokens)
                )
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.use { s ->
                BufferedReader(InputStreamReader(s, Charsets.UTF_8)).readText()
            }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                }.getOrNull() ?: "HTTP $code"
                throw IllegalStateException("API error ($code): $errMsg")
            }

            val root = JSONObject(responseText)
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("Empty candidates from API.")
            val first = candidates.optJSONObject(0)
                ?: throw IllegalStateException("No response candidate.")
            val contentParts = first.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("No text parts in response.")

            val sb = StringBuilder()
            for (i in 0 until contentParts.length()) {
                val p = contentParts.optJSONObject(i)
                val t = p?.optString("text")
                if (!t.isNullOrEmpty()) sb.append(t)
            }
            sb.toString().trim().ifEmpty {
                throw IllegalStateException("Model returned an empty response.")
            }
        }
    }
}
