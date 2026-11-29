package com.example.aichat.provider

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared HTTP clients. There is deliberately no logging interceptor: request
 * headers carry credentials and must never be written to logcat.
 */
object Http {

    val JSON = "application/json; charset=utf-8".toMediaType()

    /** Long-lived client for server-sent events. */
    val streamingClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Short-lived client for one-shot calls such as "Test connection". */
    val requestClient: OkHttpClient = streamingClient.newBuilder()
        .callTimeout(45, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
}
