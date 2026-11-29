package com.example.aichat.provider

import com.example.aichat.util.AppError

/** Single registry of available providers. Add a provider here to expose it. */
class ProviderRegistry {

    private val providers: Map<String, AiProvider> = listOf(
        OpenAiCompatProvider(),
        OpenRouterProvider(),
        AnthropicProvider(),
        GeminiProvider()
    ).associateBy { it.id }

    fun get(id: String): AiProvider =
        providers[id] ?: throw AppError(AppError.CONFIG, "Unknown provider \"$id\".")

    fun exists(id: String): Boolean = providers.containsKey(id)

    fun all(): List<AiProvider> = providers.values.toList()

    fun defaultProviderId(): String = OpenAiCompatProvider.ID

    fun defaults(id: String): ProviderConfig {
        val provider = get(id)
        return ProviderConfig(
            providerId = provider.id,
            baseUrl = provider.defaultBaseUrl,
            model = provider.defaultModel,
            systemPrompt = "",
            temperature = 0.7
        )
    }
}
