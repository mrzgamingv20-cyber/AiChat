package com.example.aichat.data

import android.content.Context
import com.example.aichat.provider.ProviderConfig
import com.example.aichat.provider.ProviderRegistry
import org.json.JSONObject

/**
 * Non-secret settings: base URL, model, system prompt, temperature and the
 * active provider. Stored per provider so switching back restores the fields.
 * API keys never pass through here.
 */
class SettingsStore(context: Context, private val registry: ProviderRegistry) {

    private val prefs = context.applicationContext
        .getSharedPreferences("aichat_settings", Context.MODE_PRIVATE)

    fun activeProviderId(): String {
        val stored = prefs.getString(KEY_ACTIVE, null)
        return if (stored != null && registry.exists(stored)) stored else registry.defaultProviderId()
    }

    fun config(providerId: String): ProviderConfig {
        val id = if (registry.exists(providerId)) providerId else registry.defaultProviderId()
        val defaults = registry.defaults(id)
        val raw = prefs.getString(configKey(id), null) ?: return defaults
        return runCatching { ProviderConfig.fromJson(JSONObject(raw), defaults) }
            .getOrDefault(defaults)
    }

    fun activeConfig(): ProviderConfig = config(activeProviderId())

    fun save(config: ProviderConfig) {
        prefs.edit()
            .putString(configKey(config.providerId), config.toJson().toString())
            .putString(KEY_ACTIVE, config.providerId)
            .apply()
    }

    private fun configKey(providerId: String) = "config_$providerId"

    private companion object {
        const val KEY_ACTIVE = "active_provider"
    }
}
