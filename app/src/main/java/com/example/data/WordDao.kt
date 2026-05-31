package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface WordDao {
    @Query("SELECT * FROM user_history ORDER BY count DESC, timestamp DESC")
    fun getAllHistoryFlow(): Flow<List<UserHistory>>

    @Query("SELECT * FROM user_history WHERE word = :word AND (context = :context OR (context IS NULL AND :context IS NULL)) LIMIT 1")
    suspend fun getWordWithContext(word: String, context: String?): UserHistory?

    @Query("SELECT * FROM user_history WHERE context = :context ORDER BY count DESC LIMIT 5")
    suspend fun getPredictionsForContext(context: String): List<UserHistory>

    @Query("SELECT * FROM user_history WHERE word LIKE :prefix || '%' ORDER BY count DESC LIMIT 5")
    suspend fun getPredictionsForPrefix(prefix: String): List<UserHistory>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(userHistory: UserHistory)

    @Update
    suspend fun update(userHistory: UserHistory)

    @Query("DELETE FROM user_history")
    suspend fun clearHistory()
}
