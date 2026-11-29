package com.example.aichat.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ChatEntity::class, MessageEntity::class],
    version = 1,
    exportSchema = true
)
abstract class AiChatDatabase : RoomDatabase() {

    abstract fun chatDao(): ChatDao

    abstract fun messageDao(): MessageDao

    companion object {
        @Volatile
        private var instance: AiChatDatabase? = null

        fun get(context: Context): AiChatDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AiChatDatabase::class.java,
                "aichat.db"
            ).build().also { instance = it }
        }
    }
}
