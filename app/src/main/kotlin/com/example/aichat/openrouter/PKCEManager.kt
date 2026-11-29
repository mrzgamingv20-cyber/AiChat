package com.example.aichat.openrouter

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Cryptographic primitives for OAuth PKCE (Proof Key for Code Exchange, S256).
 *
 * - [codeVerifier] is a high-entropy random string (32+ bytes).
 * - [codeChallenge] is the base64url(SHA-256(codeVerifier)) value used in the
 *   authorization request.
 * - [state] is a per-request CSRF token returned unchanged by OpenRouter in the
 *   callback, so the app can match the response to the request.
 *
 * All randomness comes from [SecureRandom] (CSPRNG), never from [Random].
 */
object PKCEManager {

    private val secureRandom = SecureRandom()

    private const val CODE_VERIFIER_LENGTH = 32

    /** Creates a cryptographically secure random [codeVerifier]. */
    fun generateCodeVerifier(): String {
        val bytes = ByteArray(CODE_VERIFIER_LENGTH)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    /** Computes the S256 [codeChallenge] from [codeVerifier]. */
    fun generateCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(codeVerifier.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    /** Creates a cryptographically secure random [state] for CSRF protection. */
    fun generateState(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
