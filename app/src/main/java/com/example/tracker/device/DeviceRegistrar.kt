package com.example.tracker.device

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.example.tracker.auth.AuthManager
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

/**
 * Links this phone to the owner's account and stores its FCM push token so
 * the backend can reach it. Called after login and whenever the token
 * refreshes (TrackerMessagingService.onNewToken).
 */
object DeviceRegistrar {

    /** Stable per-device id. ANDROID_ID is stable per app-signing-key per device. */
    @SuppressLint("HardwareIds")
    fun deviceId(context: Context): String =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "unknown"

    suspend fun register(context: Context): Result<Unit> = try {
        val uid = AuthManager.uid ?: return Result.failure(IllegalStateException("not signed in"))
        val deviceId = deviceId(context)
        val token = FirebaseMessaging.getInstance().token.await()  // modern suspend form

        val data = mapOf(
            "name" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "fcmToken" to token,
            "lastSeen" to FieldValue.serverTimestamp()
        )

        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("devices").document(deviceId)
            .set(data, SetOptions.merge())
            .await()

        Result.success(Unit)
    } catch (e: Exception) {
        Result.failure(e)
    }
}
