package com.example.aichat.util

import android.util.Log

/**
 * Central logging facade. Every message passes through [redact] so an API key
 * can never end up in logcat, even by accident.
 */
object Logger {

    private val bearer = Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val openAiKey = Regex("(?i)sk-[A-Za-z0-9_-]{10,}")
    private val googleKey = Regex("AIza[0-9A-Za-z_-]{20,}")
    private val keyValue = Regex("(?i)(x-api-key|api[_-]?key|authorization|access_token)(\"?\\s*[:=]\\s*\"?)([^\"'\\s,}]+)")

    fun redact(message: String): String {
        var out = message
        out = bearer.replace(out) { "Bearer ***" }
        out = openAiKey.replace(out, "sk-***")
        out = googleKey.replace(out, "AIza***")
        out = keyValue.replace(out) { match -> "${match.groupValues[1]}${match.groupValues[2]}***" }
        return out
    }

    fun d(tag: String, message: String) = Log.d(tag, redact(message))

    fun i(tag: String, message: String) = Log.i(tag, redact(message))

    fun w(tag: String, message: String) = Log.w(tag, redact(message))

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable == null) {
            Log.e(tag, redact(message))
        } else {
            Log.e(tag, redact(message), throwable)
        }
    }
}
