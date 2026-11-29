package com.example.aichat.provider

import com.example.aichat.util.AppError
import com.example.aichat.util.HttpErrors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Google Gemini API (generativelanguage) with SSE streaming. */
class GeminiProvider : AiProvider {

    companion object {
        const val ID = "gemini"
        private const val MAX_OUTPUT_TOKENS = 4096
    }

    override val id = ID
    override val displayName = "Google Gemini"
    override val defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta"
    override val defaultModel = "gemini-2.5-flash"

    override fun streamChat(messages: List<ChatMessage>, config: ProviderConfig): Flow<String> = flow {
        val model = config.model.removePrefix("models/").trim()
        val url = (config.baseUrl.trimEnd('/') + "/models/" + model + ":streamGenerateContent")
            .toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("alt", "sse")
            ?.build()
            ?: throw AppError(AppError.CONFIG, "Invalid Base URL: ${config.baseUrl}")

        val payload = JSONObject().apply {
            put("contents", buildContents(messages))
            if (config.systemPrompt.isNotBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", config.systemPrompt)))
                )
            }
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", config.temperature.coerceIn(0.0, 2.0))
                    .put("maxOutputTokens", MAX_OUTPUT_TOKENS)
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", config.apiKey)
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(Http.JSON))
            .build()

        sseFlow(Http.streamingClient, request).collect { event ->
            val json = parseJsonOrNull(event.data) ?: return@collect

            json.optJSONObject("error")?.let { error ->
                throw AppError(
                    AppError.SERVER,
                    error.optString("message").takeIf { it.isNotBlank() } ?: "Gemini returned an error."
                )
            }

            json.optJSONObject("promptFeedback")?.optString("blockReason")?.takeIf { it.isNotBlank() }?.let {
                throw AppError(AppError.SERVER, "The prompt was blocked by Gemini's safety filters.")
            }

            val candidate = json.optJSONArray("candidates")?.optJSONObject(0) ?: return@collect
            candidate.optJSONObject("content")?.optJSONArray("parts")?.let { parts ->
                for (index in 0 until parts.length()) {
                    val part = parts.optJSONObject(index) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val text = part.optString("text")
                    if (text.isNotEmpty()) emit(text)
                }
            }
        }
    }

    override suspend fun testConnection(config: ProviderConfig) = withContext(Dispatchers.IO) {
        val model = config.model.removePrefix("models/").trim()
        val url = (config.baseUrl.trimEnd('/') + "/models/" + model + ":generateContent")
            .toHttpUrlOrNull()
            ?: throw AppError(AppError.CONFIG, "Invalid Base URL: ${config.baseUrl}")

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "ping")))
                )
            )
            put("generationConfig", JSONObject().put("maxOutputTokens", 8))
        }

        val request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", config.apiKey)
            .post(payload.toString().toRequestBody(Http.JSON))
            .build()

        Http.requestClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpErrors.from(response)
        }
    }

    private fun buildContents(messages: List<ChatMessage>): JSONArray {
        val contents = JSONArray()
        messages
            .filter { it.content.isNotBlank() && it.role != ChatMessage.SYSTEM }
            .forEach { message ->
                val role = if (message.role == ChatMessage.ASSISTANT) "model" else "user"
                contents.put(
                    JSONObject()
                        .put("role", role)
                        .put("parts", JSONArray().put(JSONObject().put("text", message.content)))
                )
            }
        return contents
    }
}
