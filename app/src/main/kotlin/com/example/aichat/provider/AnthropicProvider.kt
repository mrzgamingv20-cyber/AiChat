package com.example.aichat.provider

import com.example.aichat.util.AppError
import com.example.aichat.util.HttpErrors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Anthropic Messages API with server-sent streaming. */
class AnthropicProvider : AiProvider {

    companion object {
        const val ID = "anthropic"
        private const val API_VERSION = "2023-06-01"
        private const val MAX_TOKENS = 4096
    }

    override val id = ID
    override val displayName = "Anthropic"
    override val defaultBaseUrl = "https://api.anthropic.com/v1"
    override val defaultModel = "claude-3-5-sonnet-latest"

    override fun streamChat(messages: List<ChatMessage>, config: ProviderConfig): Flow<String> = flow {
        val payload = JSONObject().apply {
            put("model", config.model)
            put("max_tokens", MAX_TOKENS)
            put("stream", true)
            put("temperature", config.temperature.coerceIn(0.0, 1.0))
            if (config.systemPrompt.isNotBlank()) put("system", config.systemPrompt)
            put("messages", buildMessages(messages))
        }

        val request = Request.Builder()
            .url(ProviderUrls.join(config.baseUrl, "messages"))
            .header("x-api-key", config.apiKey)
            .header("anthropic-version", API_VERSION)
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody(Http.JSON))
            .build()

        sseFlow(Http.streamingClient, request).collect { event ->
            val json = parseJsonOrNull(event.data) ?: return@collect

            json.optJSONObject("error")?.let { error ->
                throw AppError(
                    AppError.SERVER,
                    error.optString("message").takeIf { it.isNotBlank() } ?: "Anthropic returned an error."
                )
            }

            when (json.optString("type")) {
                "content_block_delta" -> {
                    val text = json.optJSONObject("delta")?.optString("text").orEmpty()
                    if (text.isNotEmpty()) emit(text)
                }
                "error" -> throw AppError(
                    AppError.SERVER,
                    json.optJSONObject("error")?.optString("message") ?: "Anthropic returned an error."
                )
            }
        }
    }

    override suspend fun testConnection(config: ProviderConfig) = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("model", config.model)
            put("max_tokens", 8)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
        }
        val request = Request.Builder()
            .url(ProviderUrls.join(config.baseUrl, "messages"))
            .header("x-api-key", config.apiKey)
            .header("anthropic-version", API_VERSION)
            .post(payload.toString().toRequestBody(Http.JSON))
            .build()

        Http.requestClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw HttpErrors.from(response)
        }
    }

    private fun buildMessages(messages: List<ChatMessage>): JSONArray {
        val array = JSONArray()
        messages
            .filter { it.content.isNotBlank() && it.role != ChatMessage.SYSTEM }
            .forEach { message ->
                val role = if (message.role == ChatMessage.ASSISTANT) "assistant" else "user"
                array.put(JSONObject().put("role", role).put("content", message.content))
            }
        return array
    }
}
