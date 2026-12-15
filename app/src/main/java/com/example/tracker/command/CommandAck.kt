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
        if (commandId.isNullOrBlank()) return
        val uid = AuthManager.uid ?: return

        val ref = FirebaseFirestore.getInstance()
            .collection("users").document(uid)
            .collection("devices").document(DeviceRegistrar.deviceId(context))
            .collection("commands").document(commandId)

        val data = mutableMapOf<String, Any>(
            "status" to status,
            "doneAt" to FieldValue.serverTimestamp()
        )
        if (error != null) data["error"] = error
        ref.set(data, SetOptions.merge())
    }
}
