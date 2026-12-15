package com.example.tracker.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query

@Dao
interface LocDao {
    @Insert
    suspend fun add(loc: PendingLoc)

    @Query("SELECT * FROM pending ORDER BY time ASC")
    suspend fun all(): List<PendingLoc>

    @Delete
    suspend fun remove(loc: PendingLoc)

    @Query("SELECT COUNT(*) FROM pending")
    suspend fun count(): Int
}
