package com.example.tracker.media

import android.content.Context
import android.net.Uri
import com.example.tracker.auth.AuthManager
import com.example.tracker.device.DeviceRegistrar
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * Uploads a captured file (photo, later voice) to Firebase Storage under the
 * owner's own path, then records a `media` doc the dashboard can show.
 *
 * Storage layout: {uid}/{type}/{filename}  — matches storage.rules, which lets
 * each owner read/write only their own {uid} subtree.
 */
object MediaUploader {

    /** @return the download URL on success. */
    suspend fun upload(context: Context, file: File, type: String): Result<String> = try {
        val uid = AuthManager.uid
            ?: return Result.failure(IllegalStateException("not signed in"))
        val deviceId = DeviceRegistrar.deviceId(context)

        val ref = FirebaseStorage.getInstance().reference.child("$uid/$type/${file.name}")
        ref.putFile(Uri.fromFile(file)).await()
        val url = ref.downloadUrl.await().toString()

        FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("devices").document(deviceId)
            .collection("media")
            .add(
                mapOf(
                    "type" to type,
                    "url" to url,
                    "time" to FieldValue.serverTimestamp()
                )
            ).await()

        Result.success(url)
    } catch (e: Exception) {
        Result.failure(e)
    }
}
