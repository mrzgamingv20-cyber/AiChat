package com.example.aichat.provider

import com.example.aichat.util.AppError
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.net.URI

/** One turn of a conversation as sent to a provider. */
data class ChatMessage(val role: String, val content: String) {
    companion object {
        const val USER = "user"
        const val ASSISTANT = "assistant"
        const val SYSTEM = "system"
    }
}

/**
 * Everything a provider needs for a request. The API key travels in memory only
 * and [toString] is redacted so accidental logging cannot leak it.
 */
data class ProviderConfig(
    val providerId: String,
    val baseUrl: String,
    val model: String,
    val systemPrompt: String,
    val temperature: Double,
    val apiKey: String = ""
) {
    fun validated(): ProviderConfig {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) throw AppError(AppError.CONFIG, "Base URL is required.")

        val uri = runCatching { URI(cleanBase) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        val host = uri?.host
        if (uri == null || host.isNullOrBlank() || (scheme != "https" && scheme != "http")) {
            throw AppError(AppError.CONFIG, "Base URL must be a valid http(s) URL.")
        }
        if (scheme == "http" && host !in LOCAL_HOSTS) {
            throw AppError(
                AppError.CONFIG,
                "Cleartext http:// is only allowed for local hosts (localhost, 127.0.0.1, 10.0.2.2). " +
                    "Use https:// for remote servers."
            )
        }

        val cleanModel = model.trim()
        if (cleanModel.isEmpty()) throw AppError(AppError.CONFIG, "Model name is required.")
        if (cleanModel.length > 200) throw AppError(AppError.CONFIG, "Model name is too long.")
        if (systemPrompt.length > 8000) {
            throw AppError(AppError.CONFIG, "System prompt is too long (maximum 8000 characters).")
        }
        if (temperature.isNaN() || temperature < 0.0 || temperature > 2.0) {
            throw AppError(AppError.CONFIG, "Temperature must be between 0 and 2.")
        }
        return copy(baseUrl = cleanBase, model = cleanModel)
    }

    /** Persisted form: never includes the API key. */
    fun toJson(): JSONObject = JSONObject()
        .put("providerId", providerId)
        .put("baseUrl", baseUrl)
        .put("model", model)
        .put("systemPrompt", systemPrompt)
        .put("temperature", temperature)

    override fun toString(): String =
        "ProviderConfig(providerId=$providerId, baseUrl=$baseUrl, model=$model, " +
            "temperature=$temperature, apiKey=***)"

    companion object {
        private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

        fun fromJson(json: JSONObject, defaults: ProviderConfig): ProviderConfig = ProviderConfig(
            providerId = defaults.providerId,
            baseUrl = json.optString("baseUrl", defaults.baseUrl),
            model = json.optString("model", defaults.model),
            systemPrompt = json.optString("systemPrompt", defaults.systemPrompt),
            temperature = json.optDouble("temperature", defaults.temperature)
        )
    }
}

/**
 * A chat provider. Implement this interface and register the class in
 * [ProviderRegistry] to add a new backend.
 *
 * [streamChat] emits incremental text chunks. Failures are thrown as
 * [AppError] with a user-friendly message.
 */
interface AiProvider {
    val id: String
    val displayName: String
    val defaultBaseUrl: String
    val defaultModel: String

    fun streamChat(messages: List<ChatMessage>, config: ProviderConfig): Flow<String>

    /** Performs a minimal request to verify URL, key and model. Throws [AppError]. */
    suspend fun testConnection(config: ProviderConfig)
}
