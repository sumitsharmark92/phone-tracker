package com.example.tracker.location

import android.content.Context
import com.example.tracker.auth.AuthManager
import com.example.tracker.data.AppDatabase
import com.example.tracker.device.DeviceRegistrar
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await

/**
 * Drains the Room queue to Firestore. Shared by the foreground service
 * (after each fix) and the WorkManager backup job. Each row is deleted only
 * after its upload succeeds, so a mid-flush failure just leaves the rest
 * queued for next time — that is the offline guarantee.
 */
object LocationUploader {

    /** @return number of rows successfully uploaded. */
    suspend fun flush(context: Context): Int {
        val uid = AuthManager.uid ?: return 0
        val deviceId = DeviceRegistrar.deviceId(context)
        val db = AppDatabase.get(context)
        val dao = db.locDao()

        val pending = dao.all()
        if (pending.isEmpty()) return 0

        val firestore = FirebaseFirestore.getInstance()
        val deviceRef = firestore
            .collection("users").document(uid)
            .collection("devices").document(deviceId)

        var uploaded = 0
        for (row in pending) {
            try {
                deviceRef.collection("locations").add(
                    mapOf(
                        "lat" to row.lat,
                        "lng" to row.lng,
                        "time" to row.time,
                        "accuracy" to row.accuracy
                    )
                ).await()
                dao.remove(row)
                uploaded++
            } catch (e: Exception) {
                // No network / transient error: stop; keep this and remaining rows queued.
                break
            }
        }

        // Update the device's live summary (map marker, battery, last seen) from the newest fix.
        // Queue is ordered oldest-first, so the newest is the last element.
        if (uploaded > 0) {
            val newest = pending.last()
            runCatching {
                deviceRef.set(
                    mapOf(
                        "lastLocation" to mapOf(
                            "lat" to newest.lat,
                            "lng" to newest.lng,
                            "time" to newest.time
                        ),
                        "battery" to newest.battery,
                        "lastSeen" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).await()
            }
        }
        return uploaded
    }
}
