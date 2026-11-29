package com.example.aichat.bridge

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.example.aichat.BuildConfig
import com.example.aichat.data.ChatRepository
import com.example.aichat.data.SecureKeyStore
import com.example.aichat.data.SettingsStore
import com.example.aichat.data.StreamSink
import com.example.aichat.openrouter.ModelRepository
import com.example.aichat.openrouter.OpenRouterOAuth
import com.example.aichat.openrouter.OpenRouterOAuth.ExchangeResult
import com.example.aichat.openrouter.OpenRouterModel
import com.example.aichat.openrouter.OpenRouterPricing
import com.example.aichat.openrouter.PKCEManager
import com.example.aichat.provider.OpenRouterProvider
import com.example.aichat.provider.ProviderConfig
import com.example.aichat.provider.ProviderRegistry
import com.example.aichat.util.AppError
import com.example.aichat.util.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The single JavaScript <-> Kotlin entry point.
 *
 * JS calls `AndroidHost.postMessage(JSON)` with `{id, method, params}`. Every
 * call is answered asynchronously through `window.NativeBridge.onMessage(...)`;
 * streaming updates arrive through `window.NativeBridge.onEvent(...)`.
 *
 * API keys are read from [SecureKeyStore] here and never leave Kotlin: the
 * bridge only reports whether a key exists.
 */
class NativeBridge(
    private val activity: android.app.Activity,
    private val webView: WebView,
    private val repository: ChatRepository,
    private val keyStore: SecureKeyStore,
    private val settingsStore: SettingsStore,
    private val registry: ProviderRegistry
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private val streams = ConcurrentHashMap<String, Job>()
    private val streamChats = ConcurrentHashMap<String, String>()

    @Volatile
    private var disposed = false

    @JavascriptInterface
    fun postMessage(raw: String) {
        if (disposed) return
        val message = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val id = message.optString("id")
        val method = message.optString("method")
        val params = message.optJSONObject("params") ?: JSONObject()

        scope.launch {
            try {
                respond(id, dispatch(method, params))
            } catch (cancelled: CancellationException) {
                // The page or the activity went away; no reply is needed.
            } catch (t: Throwable) {
                respondError(id, t)
            }
        }
    }

    fun dispose() {
        disposed = true
        streams.values.forEach { it.cancel() }
        streams.clear()
        streamChats.clear()
        scope.cancel()
    }

    // ---------------------------------------------------------------- dispatch

    private suspend fun dispatch(method: String, params: JSONObject): JSONObject = when (method) {
        "app.info" -> appInfo()
        "settings.get" -> settingsGet(params)
        "settings.save" -> settingsSave(params)
        "settings.deleteKey" -> settingsDeleteKey(params)
        "settings.test" -> settingsTest(params)
        "settings.pasteKey" -> settingsPasteKey(params)
        "app.openKeyPage" -> openKeyPage()
        "chats.list" -> chatsList()
        "chats.create" -> chatsCreate()
        "chats.rename" -> chatsRename(params)
        "chats.delete" -> chatsDelete(params)
        "chats.messages" -> chatsMessages(params)
        "chat.send" -> chatSend(params)
        "chat.stop" -> chatStop(params)
        "chat.regenerate" -> chatRegenerate(params)
        "chat.editLast" -> chatEditLast(params)
        "oauth.start" -> oauthStart(params)
        "oauth.exchange" -> oauthExchange(params)
        "oauth.disconnect" -> oauthDisconnect(params)
        "oauth.isConnected" -> JSONObject().put("connected", keyStore.hasKey(OpenRouterProvider.ID))
        "models.fetch" -> modelsFetch(params)
        "models.search" -> modelsSearch(params)
        "models.getDetails" -> modelsGetDetails(params)
        "chats.export" -> chatsExport()
        "chats.deleteAll" -> chatsDeleteAll()
        "credentials.clearAll" -> credentialsClearAll()
        "log" -> {
            Logger.d("JS", params.optString("message"))
            JSONObject()
        }
        else -> throw AppError(AppError.UNKNOWN, "Unknown bridge method: $method")
    }

    private fun appInfo(): JSONObject {
        val providers = JSONArray()
        registry.all().forEach { provider ->
            providers.put(
                JSONObject()
                    .put("id", provider.id)
                    .put("name", provider.displayName)
                    .put("defaultBaseUrl", provider.defaultBaseUrl)
                    .put("defaultModel", provider.defaultModel)
            )
        }
        return JSONObject()
            .put("name", "AiChat")
            .put("version", BuildConfig.VERSION_NAME)
            .put("providers", providers)
            .put("activeProvider", settingsStore.activeProviderId())
    }

    // ---------------------------------------------------------------- settings

    private fun settingsGet(params: JSONObject): JSONObject {
        val requested = params.optString("providerId").takeIf { it.isNotBlank() }
        val providerId = requested?.takeIf { registry.exists(it) } ?: settingsStore.activeProviderId()
        return JSONObject()
            .put("config", settingsStore.config(providerId).toJson())
            .put("hasKey", keyStore.hasKey(providerId))
            .put("activeProvider", settingsStore.activeProviderId())
    }

    private suspend fun settingsSave(params: JSONObject): JSONObject {
        val providerId = params.optString("providerId").ifBlank { settingsStore.activeProviderId() }
        if (!registry.exists(providerId)) throw AppError(AppError.CONFIG, "Unknown provider.")
        val current = settingsStore.config(providerId)
        val config = ProviderConfig(
            providerId = providerId,
            baseUrl = params.optString("baseUrl", current.baseUrl),
            model = params.optString("model", current.model),
            systemPrompt = params.optString("systemPrompt", current.systemPrompt),
            temperature = params.optDouble("temperature", current.temperature)
        ).validated()

        val apiKey = params.optString("apiKey", "")
        if (apiKey.isNotBlank()) keyStore.saveKey(providerId, apiKey)
        settingsStore.save(config)

        return settingsGet(JSONObject().put("providerId", providerId))
    }

    private fun settingsDeleteKey(params: JSONObject): JSONObject {
        val providerId = params.optString("providerId").ifBlank { settingsStore.activeProviderId() }
        keyStore.deleteKey(providerId)
        return settingsGet(JSONObject().put("providerId", providerId))
    }

    /**
     * Reads a Gemini key straight from the clipboard and stores it without it
     * ever passing through the web layer. Only called from a user tap, so the
     * app is in the foreground and Android allows the clipboard read.
     */
    private fun settingsPasteKey(params: JSONObject): JSONObject {
        val providerId = params.optString("providerId").ifBlank { settingsStore.activeProviderId() }
        if (!registry.exists(providerId)) throw AppError(AppError.CONFIG, "Unknown provider.")

        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(activity)
            ?.toString()
            ?.trim()
            .orEmpty()

        if (!KEY_PATTERN.matches(text)) {
            throw AppError(
                AppError.CONFIG,
                "The clipboard does not contain an API key. Copy the key from Google AI Studio first."
            )
        }
        keyStore.saveKey(providerId, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { clipboard.clearPrimaryClip() }
        }
        return settingsGet(JSONObject().put("providerId", providerId))
    }

    /** Opens the Google AI Studio key page (Google sign-in happens there). */
    private fun openKeyPage(): JSONObject {
        val uri = Uri.parse(KEY_PAGE_URL)
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            try {
                activity.startActivity(intent)
            } catch (anfe: ActivityNotFoundException) {
                val chooser = Intent.createChooser(intent, "Open with").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                activity.startActivity(chooser)
            }
            JSONObject().put("opened", true)
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to open key page: ${e.message}", e)
            throw AppError(AppError.UNKNOWN, "No browser is available to open the page.")
        }
    }

    private suspend fun settingsTest(params: JSONObject): JSONObject {
        val providerId = params.optString("providerId").ifBlank { settingsStore.activeProviderId() }
        if (!registry.exists(providerId)) throw AppError(AppError.CONFIG, "Unknown provider.")
        val current = settingsStore.config(providerId)
        val config = ProviderConfig(
            providerId = providerId,
            baseUrl = params.optString("baseUrl", current.baseUrl),
            model = params.optString("model", current.model),
            systemPrompt = params.optString("systemPrompt", current.systemPrompt),
            temperature = params.optDouble("temperature", current.temperature)
        ).validated()

        val typedKey = params.optString("apiKey").trim()
        val apiKey = typedKey.ifBlank {
            keyStore.getKey(providerId)
                ?: throw AppError(AppError.AUTH, "Enter an API key first.")
        }
        val provider = registry.get(providerId)

        return try {
            provider.testConnection(config.copy(apiKey = apiKey))
            JSONObject()
                .put("ok", true)
                .put("message", "Connected to ${provider.displayName} (${config.model}).")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val error = AppError.fromThrowable(t)
            JSONObject().put("ok", false).put("error", error.toJson())
        }
    }

    // ------------------------------------------------------------------- chats

    private suspend fun chatsList(): JSONObject {
        val array = JSONArray()
        repository.listChats().forEach { array.put(it.toJson()) }
        return JSONObject().put("chats", array)
    }

    private suspend fun chatsCreate(): JSONObject =
        JSONObject().put("chat", repository.createChat().toJson())

    private suspend fun chatsRename(params: JSONObject): JSONObject {
        val chatId = params.optString("chatId")
        val title = params.optString("title")
        return JSONObject().put("chat", repository.renameChat(chatId, title).toJson())
    }

    private suspend fun chatsDelete(params: JSONObject): JSONObject {
        val chatId = params.optString("chatId")
        streamChats.entries.filter { it.value == chatId }.forEach { entry ->
            streams.remove(entry.key)?.cancel()
        }
        repository.deleteChat(chatId)
        return JSONObject().put("deleted", true)
    }

    private suspend fun chatsMessages(params: JSONObject): JSONObject {
        val chatId = params.optString("chatId")
        val array = JSONArray()
        repository.messages(chatId).forEach { array.put(it.toJson()) }
        return JSONObject().put("messages", array)
    }

    // -------------------------------------------------------------------- chat

    private suspend fun chatSend(params: JSONObject): JSONObject {
        val chatId = params.optString("chatId")
        val text = params.optString("text")
        val result = repository.sendUserMessage(chatId, text)
        val requestId = UUID.randomUUID().toString()
        launchStream(requestId, chatId, result.assistantMessage.id)
        return JSONObject()
            .put("requestId", requestId)
            .put("chat", result.chat.toJson())
            .put("userMessage", result.userMessage?.toJson() ?: JSONObject.NULL)
            .put("assistantMessage", result.assistantMessage.toJson())
    }

    private fun chatStop(params: JSONObject): JSONObject {
        val requestId = params.optString("requestId")
        val job = streams.remove(requestId)
        job?.cancel()
        return JSONObject().put("stopped", job != null)
    }

    private suspend fun chatRegenerate(params: JSONObject): JSONObject {
        val chatId = params.optString("chatId")
        val result = repository.prepareRegenerate(chatId)
        val requestId = UUID.randomUUID().toString()
        launchStream(requestId, chatId, result.assistantMessage.id)
        return JSONObject()
            .put("requestId", requestId)
            .put("chat", result.chat.toJson())
            .put("assistantMessage", result.assistantMessage.toJson())
    }

    private suspend fun chatEditLast(params: JSONObject): JSONObject {
        val chatId = params.optString("chatId")
        val messageId = params.optString("messageId")
        val text = params.optString("text")
        val result = repository.editAndResend(chatId, messageId, text)
        val requestId = UUID.randomUUID().toString()
        launchStream(requestId, chatId, result.assistantMessage.id)
        return JSONObject()
            .put("requestId", requestId)
            .put("chat", result.chat.toJson())
            .put("userMessage", result.userMessage?.toJson() ?: JSONObject.NULL)
            .put("assistantMessage", result.assistantMessage.toJson())
    }

    // -------------------------------------------------------------------- oauth

    private fun oauthStart(params: JSONObject): JSONObject {
        val callbackUrl = params.optString("callbackUrl")
        val state = PKCEManager.generateState()
        val authRequest = OpenRouterOAuth.startAuth(callbackUrl, state)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authRequest.authUrl))
        if (intent.resolveActivity(activity.packageManager) != null) {
            activity.startActivity(intent)
        } else {
            Logger.w(TAG, "No browser activity found for OAuth URL")
        }
        return JSONObject()
            .put("ok", true)
            .put("authUrl", authRequest.authUrl)
            .put("state", authRequest.state)
            .put("codeVerifier", authRequest.codeVerifier)
            .put("codeChallenge", authRequest.codeChallenge)
    }

    private suspend fun oauthExchange(params: JSONObject): JSONObject {
        val code = params.optString("code")
        val codeVerifier = params.optString("codeVerifier")
        val state = params.optString("state")
        if (state.isBlank()) {
            return JSONObject().put("ok", false).put("error", AppError(AppError.CONFIG, "Missing state."))
        }
        val result = runCatching {
            OpenRouterOAuth.exchangeCode(code, codeVerifier, "S256")
        }.getOrDefault(ExchangeResult(null, null))
        if (result.key.isNullOrBlank()) {
            return JSONObject().put("ok", false).put("error", AppError(AppError.CONFIG, "No key returned by OpenRouter."))
        }
        keyStore.saveKey(OpenRouterProvider.ID, result.key)
        return JSONObject()
            .put("ok", true)
            .put("userId", result.userId)
    }

    private fun oauthDisconnect(params: JSONObject): JSONObject {
        val providerId = params.optString("providerId").ifBlank { OpenRouterProvider.ID }
        keyStore.deleteKey(providerId)
        return JSONObject().put("ok", true)
    }

    // ------------------------------------------------------------------- models

    private suspend fun modelsFetch(params: JSONObject): JSONObject {
        val repo = ModelRepository()
        val models = repo.getCachedModels()
        val list = JSONArray()
        models.forEach { list.put(it.toJson()) }
        return JSONObject().put("ok", true).put("models", list)
    }

    private suspend fun modelsSearch(params: JSONObject): JSONObject {
        val query = params.optString("query").trim()
        val repo = ModelRepository()
        val models = repo.getCachedModels()
        val results = repo.searchModels(models, query)
        val list = JSONArray()
        results.forEach { list.put(it.toJson()) }
        return JSONObject().put("ok", true).put("models", list)
    }

    private suspend fun modelsGetDetails(params: JSONObject): JSONObject {
        val modelId = params.optString("modelId")
        val repo = ModelRepository()
        val result = repo.getModelDetails(modelId)
        return if (result.isSuccess) {
            JSONObject().put("ok", true).put("model", result.getOrDefault(OpenRouterModel("", "", -1, OpenRouterPricing("1", "1"), null, emptyList(), "", false, false)).toJson())
        } else {
            JSONObject().put("ok", false).put("error", AppError(AppError.CONFIG, "Failed to fetch model details."))
        }
    }

    // --------------------------------------------------------------------- chats

    private suspend fun chatsExport(): JSONObject {
        val chats = repository.listChats()
        val messages = chats.flatMap { chat ->
            repository.messages(chat.id).map { m ->
                """{"chatId":"${m.chatId}","role":"${m.role}","content":"${m.content}","status":"${m.status}"}"""
            }
        }
        val chatJson = chats.joinToString(",") {
            """{"id":"${it.id}","title":"${it.title}","updatedAt":${it.updatedAt}}"""
        }
        val msgJson = messages.joinToString(",")
        val bundle = """{"chats":[%s],"messages":[%s]}""".format(chatJson, msgJson)
        return JSONObject()
            .put("ok", true)
            .put("exportedAt", System.currentTimeMillis())
            .put("data", bundle)
    }

    private suspend fun chatsDeleteAll(): JSONObject {
        repository.listChats().forEach { repository.deleteChat(it.id) }
        streamChats.entries.filter { it.value != null }.forEach { (id, _) -> streams.remove(id) }
        return JSONObject().put("ok", true)
    }

    private fun credentialsClearAll(): JSONObject {
        keyStore.deleteKey(OpenRouterProvider.ID)
        return JSONObject().put("ok", true)
    }

    // ---------------------------------------------------------------- streaming

    private fun launchStream(requestId: String, chatId: String, assistantId: String) {
        val job = scope.launch(Dispatchers.Main) {
            repository.streamReply(chatId, assistantId, object : StreamSink {
                override fun onStart(messageId: String) {
                    sendEvent("stream.start") {
                        put("requestId", requestId)
                        put("chatId", chatId)
                        put("messageId", messageId)
                    }
                }

                override fun onDelta(messageId: String, delta: String) {
                    sendEvent("stream.delta") {
                        put("requestId", requestId)
                        put("chatId", chatId)
                        put("messageId", messageId)
                        put("delta", delta)
                    }
                }

                override fun onDone(messageId: String, content: String, stopped: Boolean) {
                    sendEvent("stream.done") {
                        put("requestId", requestId)
                        put("chatId", chatId)
                        put("messageId", messageId)
                        put("content", content)
                        put("stopped", stopped)
                    }
                }

                override fun onError(messageId: String, error: AppError) {
                    sendEvent("stream.error") {
                        put("requestId", requestId)
                        put("chatId", chatId)
                        put("messageId", messageId)
                        put("error", error.toJson())
                    }
                }
            })
        }
        streams[requestId] = job
        streamChats[requestId] = chatId
        job.invokeOnCompletion {
            streams.remove(requestId)
            streamChats.remove(requestId)
        }
    }

    // ---------------------------------------------------------------- plumbing

    private fun respond(id: String, result: JSONObject) {
        val payload = JSONObject()
            .put("id", id)
            .put("ok", true)
            .put("result", result)
        evaluate("window.NativeBridge && window.NativeBridge.onMessage(${jsJson(payload)});")
    }

    private fun respondError(id: String, throwable: Throwable) {
        val error = AppError.fromThrowable(throwable)
        Logger.e(TAG, "Bridge call failed: ${error.code}")
        val payload = JSONObject()
            .put("id", id)
            .put("ok", false)
            .put("error", error.toJson())
        evaluate("window.NativeBridge && window.NativeBridge.onMessage(${jsJson(payload)});")
    }

    private fun sendEvent(type: String, block: JSONObject.() -> Unit) {
        if (disposed) return
        val event = JSONObject().put("type", type).apply(block)
        evaluate("window.NativeBridge && window.NativeBridge.onEvent(${jsJson(event)});")
    }

    private fun evaluate(script: String) {
        if (disposed) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            webView.evaluateJavascript(script, null)
        } else {
            handler.post {
                if (!disposed) webView.evaluateJavascript(script, null)
            }
        }
    }

    private fun jsJson(json: JSONObject): String =
        json.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

    private companion object {
        const val TAG = "NativeBridge"
        const val KEY_PAGE_URL = "https://aistudio.google.com/apikey"
        // Google keys start with "AIza" (classic) or "AQ." (newer format).
        val KEY_PATTERN = Regex("^(AIza[0-9A-Za-z_-]{20,}|AQ\\.[0-9A-Za-z_.-]{20,})$")
    }
}
