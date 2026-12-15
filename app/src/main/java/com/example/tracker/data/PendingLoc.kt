package com.example.tracker.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * One location fix waiting to be uploaded. The service writes here FIRST,
 * then tries to upload. If there is no network, rows stay queued and the
 * WorkManager job drains them later. GPS needs no network; only the upload
 * waits for a connection.
 */
@Entity(tableName = "pending")
data class PendingLoc(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val lat: Double,
    val lng: Double,
    val time: Long,
    val accuracy: Float,
    val battery: Int
)
