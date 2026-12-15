package com.example.tracker.command

import android.content.Context
import com.example.tracker.auth.AuthManager
import com.example.tracker.device.DeviceRegistrar
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/**
 * Writes the executed-ack for a command back to its own document (fix #9).
 *
 * With per-command documents, the phone can report what it actually did, so the
 * dashboard's activity log shows a real end-to-end result:
 *   pending  (dashboard created it)
 *   → sent   (relay delivered the push — see functions/relay)
 *   → done   (THIS phone carried it out) / failed (couldn't)
 *
 * Best-effort and merge-only: it queues offline, and is a no-op when there is no
 * command id (e.g. a legacy push without one). `doneAt` is stamped whenever the
 * phone finishes handling, done or failed, so the dashboard can tell the phone
 * responded regardless of which status write wins a race with the relay's "sent".
 */
object CommandAck {

    /** @param status typically "done" or "failed". */
    fun ack(context: Context, commandId: String?, status: String, error: String? = null) {
        val ref = commandRef(context, commandId) ?: return

        val data = mutableMapOf<String, Any>(
            "status" to status,
            "doneAt" to FieldValue.serverTimestamp()
        )
        if (error != null) data["error"] = error
        ref.set(data, SetOptions.merge())
    }

    /**
     * Latency-test hook (see README): stamp when the push arrived, the moment
     * onMessageReceived fired, before any handoff. Writes only its own fields,
     * so it never clobbers the relay's "sent" or the phone's "done".
     *
     * @param receivedAt  device epoch ms when the FCM message arrived.
     * @param fcmSentTime FCM server epoch ms (RemoteMessage.getSentTime), or 0.
     */
    fun markReceived(context: Context, commandId: String?, receivedAt: Long, fcmSentTime: Long) {
        val ref = commandRef(context, commandId) ?: return

        val data = mutableMapOf<String, Any>("receivedAt" to receivedAt)
        if (fcmSentTime > 0L) data["fcmSentTime"] = fcmSentTime
        ref.set(data, SetOptions.merge())
    }

    private fun commandRef(context: Context, commandId: String?) =
        if (commandId.isNullOrBlank()) null
        else AuthManager.uid?.let { uid ->
            FirebaseFirestore.getInstance()
                .collection("users").document(uid)
                .collection("devices").document(DeviceRegistrar.deviceId(context))
                .collection("commands").document(commandId)
        }
}
