package com.example.aichat.openrouter

import android.util.Log
import com.example.aichat.util.AppError
import com.example.aichat.provider.Http
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * fetches and caches the OpenRouter model catalog.
 *
 * The models API is public and unauthenticated:
 *   GET https://openrouter.ai/api/v1/models
 *
 * Each model in the response carries [OpenRouterModel] fields, including
 * [OpenRouterPricing] (all dollar amounts are strings), context length, and
 * supported parameters. Models whose `pricing.prompt` and `pricing.completion`
 * are both `"0"` are genuinely free.
 */
class ModelRepository {

    private val tag = "ModelRepository"
    private val cache = mutableMapOf<String, OpenRouterModel>()
    private var fetchedAtMs = 0L
    private val CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes

    /** Fetches the full model catalog. */
    suspend fun fetchModels(): Result<List<OpenRouterModel>> = runCatching {
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/models")
            .header("Accept", "application/json")
            .get()
            .build()

        val response = Http.requestClient.newCall(request).execute()
        if (!response.isSuccessful) {
            throw com.example.aichat.util.HttpErrors.from(response)
        }
        val json = response.body?.string() ?: run {
            return Result.failure(AppError(AppError.CONFIG, "Empty response."))
        }
        val root = runCatching { JSONObject(json) }.getOrDefault(JSONObject())
        val data = root.optJSONArray("data") ?: JSONArray()
        val models = mutableListOf<OpenRouterModel>()
        for (i in 0 until data.length()) {
            val raw = data.optJSONObject(i) ?: continue
            models += parseModel(raw)
        }
        cache.clear()
        fetchedAtMs = System.currentTimeMillis()
        models
    }

    /** Fetches and caches a single model's details. */
    suspend fun getModelDetails(modelId: String): Result<OpenRouterModel> = runCatching {
        val request = Request.Builder()
            .url("https://openrouter.ai/api/v1/model/$modelId")
            .header("Accept", "application/json")
            .get()
            .build()

        val response = Http.requestClient.newCall(request).execute()
        if (!response.isSuccessful) {
            throw com.example.aichat.util.HttpErrors.from(response)
        }
        val json = response.body?.string() ?: run {
            return Result.failure(AppError(AppError.CONFIG, "Empty response."))
        }
        val root = runCatching { JSONObject(json) }.getOrDefault(JSONObject())
        val data = root.optJSONObject("data") ?: run {
            return Result.failure(AppError(AppError.CONFIG, "Model not found."))
        }
        val model = parseModel(data)
        cache[modelId] = model
        model
    }

    /** Returns cached models, refreshing the cache if it is stale. */
    suspend fun getCachedModels(): List<OpenRouterModel> {
        if (cache.isEmpty() || System.currentTimeMillis() - fetchedAtMs > CACHE_TTL_MS) {
            fetchModels().getOrDefault(emptyList())
        }
        return cache.values.sortedBy { it.name }.toList()
    }

    /** Searches the catalog for models matching [query] (case-insensitive). */
    fun searchModels(models: List<OpenRouterModel>, query: String): List<OpenRouterModel> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return models
        return models.filter { model ->
            model.id.lowercase().contains(q) ||
            model.name.lowercase().contains(q) ||
            (model.architecture?.inputModalities?.any { it.lowercase().contains(q) } == true)
        }
    }

    /** Returns only genuinely free models (pricing is zero). */
    fun filterFreeModels(models: List<OpenRouterModel>): List<OpenRouterModel> =
        models.filter { it.isFree }

    /** Returns true when the built-in free-router `openrouter/free` is in the catalog. */
    fun isAutoFreeRouterSupported(models: List<OpenRouterModel>): Boolean =
        models.any { it.id == "openrouter/free" }

    private fun parseModel(raw: JSONObject): OpenRouterModel {
        val id = raw.optString("id")
        val name = raw.optString("name")
        val contextLength = raw.optInt("context_length", -1).takeIf { it > 0 }
        val pricing = parsePricing(raw.optJSONObject("pricing"))
        val architecture = parseArchitecture(raw.optJSONObject("architecture"))
        val supportedParameters = parseSupportedParams(raw.optJSONObject("top_provider"))
        val expirationDate = raw.optString("expiration_date", "").takeIf { it.isNotEmpty() }
        val isFree = pricing?.isZeroPrice == true
        val isAutoFreeRouter = FreeModelPolicy.isAutoFreeRouter(id)
        return OpenRouterModel(
            id = id,
            name = name,
            contextLength = contextLength,
            pricing = pricing,
            architecture = architecture,
            supportedParameters = supportedParameters,
            expirationDate = expirationDate,
            isFree = isFree,
            isAutoFreeRouter = isAutoFreeRouter
        )
    }

    private fun parsePricing(raw: JSONObject?): OpenRouterPricing {
        if (raw == null) return OpenRouterPricing("1", "1")
        val prompt = raw.optString("prompt", "1")
        val completion = raw.optString("completion", "1")
        val inputCacheRead = raw.optString("input_cache_read", "0").takeIf { it != "0" }
        val inputCacheWrite = raw.optString("input_cache_write", "0").takeIf { it != "0" }
        val overrides = raw.optJSONArray("overrides")?.let { arr ->
            (0 until arr.length()).map { i ->
                val o = arr.optJSONObject(i) ?: return@map null
                OpenRouterPricingOverride(
                    context = o.optLong("context", 0),
                    prompt = o.optString("prompt", "0"),
                    completion = o.optString("completion", "0")
                )
            }.filterNotNull()
        }
        return OpenRouterPricing(prompt, completion, inputCacheRead, inputCacheWrite, overrides)
    }

    private fun parseArchitecture(raw: JSONObject?): OpenRouterArchitecture? {
        if (raw == null) return null
        return OpenRouterArchitecture(
            inputModalities = parseStringList(raw.optJSONArray("input_modalities")),
            outputModalities = parseStringList(raw.optJSONArray("output_modalities")),
            modality = raw.optString("modality", ""),
            instructType = raw.optString("instruct_type", "")
        )
    }

    private fun parseSupportedParams(topProvider: JSONObject?): List<String> {
        val out = mutableListOf<String>()
        if (topProvider == null) return out
        val params = topProvider.optJSONArray("supported_parameters") ?: return out
        for (i in 0 until params.length()) {
            val p = params.optString(i)
            if (p.isNotEmpty()) out += p
        }
        return out
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (s.isNotEmpty()) list += s
        }
        return list
    }
}
