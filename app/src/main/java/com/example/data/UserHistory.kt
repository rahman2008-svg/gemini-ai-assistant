package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "user_history")
data class UserHistory(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val word: String,
    val context: String? = null, // For N-gram / bigram models
    val count: Int = 1,
    val timestamp: Long = System.currentTimeMillis()
)
