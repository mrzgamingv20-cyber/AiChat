package com.example.aichat.util

import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns a failed HTTP response into an [AppError], extracting the provider's
 * own error message when it is available.
 */
object HttpErrors {

    fun from(response: Response): AppError {
        val body = runCatching { response.peekBody(4096).string() }.getOrNull()
        return AppError.http(response.code, extractMessage(body))
    }

    fun extractMessage(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return runCatching {
            val json = JSONObject(body)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("message").takeIf { it.isNotBlank() }
                ?: json.optJSONArray("errors")?.let { errors: JSONArray ->
                    errors.optJSONObject(0)?.optString("message")?.takeIf { it.isNotBlank() }
                }
        }.getOrNull()
    }
}
