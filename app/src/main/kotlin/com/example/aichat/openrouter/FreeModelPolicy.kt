package com.example.aichat.openrouter

import org.json.JSONArray
import org.json.JSONObject

/** Metadata for a single model returned by [ModelRepository]. */
data class OpenRouterModel(
    val id: String,
    val name: String,
    val contextLength: Int?,
    val pricing: OpenRouterPricing,
    val architecture: OpenRouterArchitecture?,
    val supportedParameters: List<String>,
    val expirationDate: String?,
    val isFree: Boolean,
    val isAutoFreeRouter: Boolean
) {
    val free = isFree
    val autoFreeRouter = isAutoFreeRouter

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("contextLength", contextLength)
        .put("pricing", pricing.toJson())
        .put("architecture", architecture?.toJson() ?: JSONObject.NULL)
        .put("supportedParameters", JSONArray().apply { supportedParameters.forEach { put(it) } })
        .put("expirationDate", expirationDate)
        .put("isFree", isFree)
        .put("isAutoFreeRouter", isAutoFreeRouter)
}

data class OpenRouterPricing(
    val prompt: String,
    val completion: String,
    val inputCacheRead: String? = null,
    val inputCacheWrite: String? = null,
    val overrides: List<OpenRouterPricingOverride>? = null
) {
    val isZeroPrice: Boolean = prompt == "0" && completion == "0"

    fun toJson(): JSONObject = JSONObject()
        .put("prompt", prompt)
        .put("completion", completion)
        .put("inputCacheRead", inputCacheRead)
        .put("inputCacheWrite", inputCacheWrite)
        .put("overrides", overrides?.let {
            JSONArray().apply { overrides.forEach { put(it.toJson()) } }
        } ?: JSONObject.NULL)
}

data class OpenRouterPricingOverride(
    val context: Long,
    val prompt: String,
    val completion: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("context", context)
        .put("prompt", prompt)
        .put("completion", completion)
}

data class OpenRouterArchitecture(
    val inputModalities: List<String>,
    val outputModalities: List<String>,
    val modality: String,
    val instructType: String?
) {
    fun toJson(): JSONObject = JSONObject()
        .put("inputModalities", JSONArray().apply { inputModalities.forEach { put(it) } })
        .put("outputModalities", JSONArray().apply { outputModalities.forEach { put(it) } })
        .put("modality", modality)
        .put("instructType", instructType)
}

/** Rules for deciding whether a model is genuinely free. */
object FreeModelPolicy {

    /** A model is free only when both its prompt and completion prices are exactly `\"0\"` (zero dollars per million tokens), per the OpenRouter models API documentation. */
    fun isFree(pricing: OpenRouterPricing): Boolean = pricing.isZeroPrice

    /** True when the model is the OpenRouter built-in free-router (`openrouter/free`). */
    fun isAutoFreeRouter(modelId: String): Boolean = modelId == "openrouter/free"
}
