package com.example.aichat.provider

import com.example.aichat.util.AppError
import com.example.aichat.provider.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenRouter provider. OpenRouter is an OpenAI-compatible chat completions
 * endpoint, so this class reuses the same streaming and testing logic as the
 * OpenAI-compatible providers. Only the defaults (base URL, default model)
 * differ. The user's [apiKey] is the OpenRouter API key obtained through the
 * OAuth PKCE flow.
 */
class OpenRouterProvider : AiProvider {

     companion object {
         const val ID = "openrouter"
     }

     override val id: String = ID
     override val displayName = "OpenRouter"
     override val defaultBaseUrl = "https://openrouter.ai/api/v1"
     override val defaultModel = "openai/gpt-4o-mini"

     override fun streamChat(messages: List<ChatMessage>, config: ProviderConfig): Flow<String> = flow {
             val payload = JSONObject().apply {
                 put("model", config.model)
                 put("stream", true)
                 put("temperature", config.temperature)
                 put("messages", buildMessages(messages, config.systemPrompt))
             }

             val request = Request.Builder()
                 .url(ProviderUrls.join(config.baseUrl, "chat/completions"))
                 .header("Authorization", "Bearer ${config.apiKey}")
                 .header("Accept", "text/event-stream")
                 .post(payload.toString().toRequestBody(Http.JSON))
                 .build()

             sseFlow(Http.streamingClient, request).collect { event ->
                 if (event.data == "[DONE]") return@collect
                 val json = parseJsonOrNull(event.data) ?: return@collect

                 json.optJSONObject("error")?.let { error ->
                     throw AppError(
                         AppError.SERVER,
                         error.optString("message").takeIf { it.isNotBlank() }
                             ?: "The provider returned an error."
                     )
                 }

                 val delta = json.optJSONArray("choices")
                     ?.optJSONObject(0)
                     ?.optJSONObject("delta")
                     ?.optString("content")
                     .orEmpty()
                 if (delta.isNotEmpty()) emit(delta)
             }
         }

     override suspend fun testConnection(config: ProviderConfig) = withContext(Dispatchers.IO) {
         val payload = JSONObject().apply {
             put("model", config.model)
             put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
             put("max_tokens", 8)
             put("stream", false)
         }
         val request = Request.Builder()
             .url(ProviderUrls.join(config.baseUrl, "chat/completions"))
             .header("Authorization", "Bearer ${config.apiKey}")
             .post(payload.toString().toRequestBody(Http.JSON))
             .build()

         Http.requestClient.newCall(request).execute().use { response ->
             if (!response.isSuccessful) throw com.example.aichat.util.HttpErrors.from(response)
         }
     }

     private fun buildMessages(messages: List<ChatMessage>, systemPrompt: String): JSONArray {
         val array = JSONArray()
         if (systemPrompt.isNotBlank()) {
             array.put(JSONObject().put("role", "system").put("content", systemPrompt))
         }
         messages.forEach { message ->
             if (message.content.isNotBlank()) {
                 array.put(JSONObject().put("role", message.role).put("content", message.content))
             }
         }
         return array
     }
 }
