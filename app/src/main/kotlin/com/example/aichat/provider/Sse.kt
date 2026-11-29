package com.example.aichat.provider

import com.example.aichat.util.AppError
import com.example.aichat.util.HttpErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

data class SseEvent(val event: String, val data: String)

/**
 * Minimal server-sent-events reader. Emits one [SseEvent] per blank-line
 * terminated block and cancels the underlying HTTP call when the flow is
 * cancelled.
 */
fun sseFlow(client: OkHttpClient, request: Request): Flow<SseEvent> = flow {
    val call = client.newCall(request)
    val job = currentCoroutineContext().job
    val cancellation = job.invokeOnCompletion { call.cancel() }
    try {
        val response = try {
            call.execute()
        } catch (e: IOException) {
            if (!job.isActive) throw CancellationException("Cancelled")
            throw AppError.fromThrowable(e)
        }

        response.use { resp ->
            if (!resp.isSuccessful) throw HttpErrors.from(resp)
            val body = resp.body ?: throw AppError(AppError.SERVER, "The provider returned an empty response.")
            val source = body.source()
            var eventName = ""
            val data = StringBuilder()

            suspend fun flush() {
                if (data.isNotEmpty()) {
                    emit(SseEvent(eventName, data.toString().trimEnd('\n')))
                    data.setLength(0)
                }
                eventName = ""
            }

            while (true) {
                val line = try {
                    source.readUtf8Line()
                } catch (e: IOException) {
                    if (!job.isActive) throw CancellationException("Cancelled")
                    throw AppError.fromThrowable(e)
                } ?: break

                when {
                    line.isEmpty() -> flush()
                    line.startsWith(":") -> Unit // comment / keep-alive
                    line.startsWith("event:") -> eventName = line.substring(6).trim()
                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.substring(5).trimStart())
                    }
                }
            }
            flush()
        }
    } finally {
        cancellation.dispose()
    }
}.flowOn(Dispatchers.IO)

internal fun parseJsonOrNull(text: String): JSONObject? =
    runCatching { JSONObject(text) }.getOrNull()

/** Joins a user-supplied base URL with an API path, rejecting malformed URLs. */
object ProviderUrls {
    fun join(baseUrl: String, path: String) =
        "${baseUrl.trim().trimEnd('/')}/${path.trimStart('/')}".toHttpUrlOrNull()
            ?: throw AppError(AppError.CONFIG, "Invalid Base URL: $baseUrl")
}
