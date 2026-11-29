package com.example.aichat.util

import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * A user-facing error. [message] is safe to show in the UI; it never contains
 * credentials. [code] lets the web layer react (for example, send the user to
 * Settings when [AUTH] is reported).
 */
class AppError(val code: String, message: String) : Exception(message) {

    fun toJson(): JSONObject = JSONObject()
        .put("code", code)
        .put("message", message ?: "Unknown error")

    companion object {
        const val AUTH = "auth"
        const val RATE_LIMIT = "rate_limit"
        const val NETWORK = "network"
        const val TIMEOUT = "timeout"
        const val SERVER = "server"
        const val CONFIG = "config"
        const val NOT_FOUND = "not_found"
        const val CANCELLED = "cancelled"
        const val UNKNOWN = "unknown"

        fun http(status: Int, providerMessage: String?): AppError {
            val detail = providerMessage
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(300)
                ?.takeIf { it.isNotEmpty() }
            val suffix = if (detail != null) " $detail" else ""
            return when {
                status == 401 || status == 403 ->
                    AppError(AUTH, "Authentication failed ($status). Check your API key in Settings.$suffix")
                status == 404 ->
                    AppError(NOT_FOUND, "Endpoint not found (404). Check the Base URL and the model name.$suffix")
                status == 429 ->
                    AppError(RATE_LIMIT, "Rate limit or quota reached (429). Wait a moment and try again.$suffix")
                status == 400 || status == 422 ->
                    AppError(CONFIG, "The provider rejected the request ($status).$suffix")
                status >= 500 ->
                    AppError(SERVER, "The provider had a server error ($status). Try again later.$suffix")
                else ->
                    AppError(SERVER, "The request failed ($status).$suffix")
            }
        }

        fun fromThrowable(t: Throwable): AppError {
            if (t is AppError) return t
            return when (t) {
                is SocketTimeoutException ->
                    AppError(TIMEOUT, "The request timed out. Check your connection and try again.")
                is InterruptedIOException ->
                    AppError(TIMEOUT, "The request timed out. Check your connection and try again.")
                is UnknownHostException ->
                    AppError(NETWORK, "Cannot reach the server. Check your internet connection and the Base URL.")
                is ConnectException ->
                    AppError(NETWORK, "Cannot connect to the server. Check the Base URL and your network.")
                is SSLException ->
                    AppError(NETWORK, "The secure connection failed. The server certificate could not be verified.")
                is IOException ->
                    AppError(NETWORK, "Network error: ${t.message ?: "connection failed"}")
                else ->
                    AppError(UNKNOWN, "Something went wrong: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }
}
