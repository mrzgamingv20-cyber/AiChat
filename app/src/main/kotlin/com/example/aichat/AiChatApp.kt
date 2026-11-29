package com.example.aichat

import android.app.Application
import com.example.aichat.data.ChatRepository
import com.example.aichat.data.SecureKeyStore
import com.example.aichat.data.SettingsStore
import com.example.aichat.data.db.AiChatDatabase
import com.example.aichat.provider.ProviderRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AiChatApp : Application() {

    lateinit var registry: ProviderRegistry
        private set

    lateinit var keyStore: SecureKeyStore
        private set

    lateinit var settingsStore: SettingsStore
        private set

    lateinit var repository: ChatRepository
        private set

    override fun onCreate() {
        super.onCreate()
        registry = ProviderRegistry()
        keyStore = SecureKeyStore(this)
        settingsStore = SettingsStore(this, registry)
        val database = AiChatDatabase.get(this)
        repository = ChatRepository(
            chatDao = database.chatDao(),
            messageDao = database.messageDao(),
            registry = registry,
            keyStore = keyStore,
            settingsStore = settingsStore
        )

        // A killed process cannot finish a stream; surface those turns as stopped.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            database.messageDao().markStreamingAsStopped()
        }
    }
}
