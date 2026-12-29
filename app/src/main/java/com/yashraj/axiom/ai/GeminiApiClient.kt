package com.yashraj.axiom.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import com.yashraj.axiom.data.AxiomLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class ApiResponse(
    val text: String,
    val modelUsed: String,
    val didFallback: Boolean = false,
    val fallbackReason: String? = null
)

class ApiHttpException(
    val httpCode: Int,
    val modelId: String,
    override val message: String
) : IllegalStateException(message)

/**
 * Lightweight zero-dependency REST client for Google AI Studio.
 * Handles HTTP 503/429 gracefully by failing over immediately from primary (e.g., gemma-4-31b-it)
 * to fallback (e.g., gemma-3-27b-it) without burning extra RPM/RPD on an overloaded model.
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

    suspend fun generateWithFallback(
        apiKey: String,
        primaryModelId: String,
        fallbackModelId: String,
        systemInstruction: String,
        userPrompt: String,
        imagePngBytes: ByteArray?,
        maxOutputTokens: Int,
        temperature: Float,
        simulatePrimary503: Boolean = false
    ): Result<ApiResponse> = withContext(Dispatchers.IO) {
        val primary = primaryModelId.trim().removePrefix("models/").ifBlank { "gemma-4-31b-it" }
        val secondary = fallbackModelId.trim().removePrefix("models/").ifBlank { "gemma-3-27b-it" }

        val firstAttempt = if (simulatePrimary503) {
            AxiomLogger.w("GeminiAPI", "Dev Simulate 503 active on $primary -> triggering immediate failover to $secondary")
            Result.failure(ApiHttpException(503, primary, "Simulated 503 UNAVAILABLE (High Demand)"))
        } else {
            callSingleModel(apiKey, primary, systemInstruction, userPrompt, imagePngBytes, maxOutputTokens, temperature)
        }

        if (firstAttempt.isSuccess) {
            return@withContext Result.success(
                ApiResponse(text = firstAttempt.getOrThrow(), modelUsed = primary, didFallback = false)
            )
        }

        val err = firstAttempt.exceptionOrNull()
        val httpCode = (err as? ApiHttpException)?.httpCode ?: 0
        val shouldFailover = (httpCode == 503 || httpCode == 429 || httpCode == 500 || httpCode == 504) &&
            !primary.equals(secondary, ignoreCase = true)

        if (!shouldFailover) {
            return@withContext Result.failure(err ?: IllegalStateException("API request failed."))
        }

        val reason = if (httpCode == 503) "$primary high demand (503)" else "$primary unavailable ($httpCode)"
        AxiomLogger.w("GeminiAPI", "Failing over immediately: $reason -> switching to $secondary")

        val secondAttempt = callSingleModel(
            apiKey, secondary, systemInstruction, userPrompt, imagePngBytes, maxOutputTokens, temperature
        )

        secondAttempt.fold(
            onSuccess = { text ->
                Result.success(
                    ApiResponse(
                        text = text,
                        modelUsed = secondary,
                        didFallback = true,
                        fallbackReason = reason
                    )
                )
            },
            onFailure = { err2 ->
                AxiomLogger.e("GeminiAPI", "Fallback model $secondary also failed", err2.message)
                Result.failure(
                    IllegalStateException(
                        "Both $primary ($httpCode) and fallback $secondary failed: ${err2.message}"
                    )
                )
            }
        )
    }

    private fun callSingleModel(
        apiKey: String,
        modelId: String,
        systemInstruction: String,
        userPrompt: String,
        imagePngBytes: ByteArray?,
        maxOutputTokens: Int,
        temperature: Float
    ): Result<String> {
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("API key is empty."))
        }
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent?key=${apiKey.trim()}"
        val t0 = System.currentTimeMillis()

        return runCatching {
            AxiomLogger.v("GeminiAPI", "POST $modelId (maxOut=$maxOutputTokens, img=${imagePngBytes != null})")
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 75_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val combinedText = buildString {
                if (systemInstruction.isNotBlank()) {
                    append(systemInstruction)
                    append("\n\nUser Question:\n")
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

            val dt = System.currentTimeMillis() - t0
            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code"
                AxiomLogger.e("GeminiAPI", "HTTP $code from $modelId in ${dt}ms", errMsg)
                throw ApiHttpException(code, modelId, "HTTP $code ($modelId): $errMsg")
            }

            val root = JSONObject(responseText)
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("Empty candidates from $modelId.")
            val first = candidates.optJSONObject(0)
                ?: throw IllegalStateException("No response candidate from $modelId.")
            val contentParts = first.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("No text parts in response from $modelId.")

            val sb = StringBuilder()
            for (i in 0 until contentParts.length()) {
                val p = contentParts.optJSONObject(i)
                val t = p?.optString("text")
                if (!t.isNullOrEmpty()) sb.append(t)
            }
            val result = sb.toString().trim()
            if (result.isEmpty()) {
                throw IllegalStateException("Model $modelId returned an empty response.")
            }
            AxiomLogger.v("GeminiAPI", "200 OK from $modelId in ${dt}ms (${result.length} chars)")
            result
        }
    }
}
