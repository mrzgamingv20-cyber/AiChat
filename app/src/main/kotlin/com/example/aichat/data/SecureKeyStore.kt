package com.example.aichat.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.aichat.util.AppError

/**
 * The only place API keys are stored. Keys live in EncryptedSharedPreferences
 * (AES256-GCM values, AES256-SIV keys) and are never exposed to JavaScript or
 * written to logs.
 */
class SecureKeyStore(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (t: Throwable) {
            throw AppError(
                AppError.UNKNOWN,
                "Secure storage is unavailable on this device. Reinstall the app and try again."
            )
        }
    }

    fun saveKey(providerId: String, apiKey: String) {
        val clean = apiKey.trim()
        if (clean.isEmpty()) {
            deleteKey(providerId)
            return
        }
        prefs.edit().putString(keyName(providerId), clean).apply()
    }

    fun getKey(providerId: String): String? =
        prefs.getString(keyName(providerId), null)?.takeIf { it.isNotBlank() }

    fun hasKey(providerId: String): Boolean = getKey(providerId) != null

    fun deleteKey(providerId: String) {
        prefs.edit().remove(keyName(providerId)).apply()
    }

    private fun keyName(providerId: String) = "api_key_$providerId"

    private companion object {
        const val FILE_NAME = "aichat_secure_keys"
    }
}
