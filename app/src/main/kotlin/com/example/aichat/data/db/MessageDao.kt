package com.example.aichat.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY createdAt ASC, rowid ASC")
    suspend fun list(chatId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY createdAt DESC, rowid DESC LIMIT 1")
    suspend fun last(chatId: String): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: MessageEntity)

    @Query("UPDATE messages SET content = :content, status = :status, error = :error WHERE id = :id")
    suspend fun update(id: String, content: String, status: String, error: String?)

    @Query("DELETE FROM messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteForChat(chatId: String)

    /** Recovers messages left mid-stream when the process was killed. */
    @Query("UPDATE messages SET status = 'stopped' WHERE status = 'streaming'")
    suspend fun markStreamingAsStopped()
}
