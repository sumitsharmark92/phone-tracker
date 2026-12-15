package com.example.tracker.sim

import android.content.Context
import com.example.tracker.auth.AuthManager
import com.example.tracker.device.DeviceRegistrar
import com.example.tracker.location.LocationService
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/**
 * Compares the SIM in the phone now against the trusted baseline and raises an
 * alert on a change. Called on boot, when protection starts, and when the OS
 * reports a SIM state change (see LocationService).
 *
 * Flow:
 *  - First SIM ever seen → adopt as the trusted baseline, no alert.
 *  - A present SIM whose fingerprint differs from the baseline (and that we
 *    haven't already alerted on) → write a `simAlert` to the device doc and ask
 *    for an immediate location fix (a swap is exactly when you want a position).
 *  - The live carrier name is written to the device doc on every check so the
 *    dashboard can show it.
 *
 * Firestore writes are best-effort and merge-only, mirroring LocationUploader:
 * if the owner isn't signed in yet (e.g. mid-boot before auth restores) we skip
 * the remote write but still keep the local baseline/alert bookkeeping correct.
 */
object SimChangeMonitor {

    suspend fun check(context: Context) {
        val snapshot = SimInfo.read(context)
        val store = SimStateStore(context)

        // First run: trust whatever SIM is present now (the owner's SIM).
        if (store.baseline == null) {
            if (snapshot.present) store.trust(snapshot.fingerprint, snapshot.label)
            writeCarrier(context, snapshot.label)
            return
        }

        writeCarrier(context, snapshot.label)

        val changed = snapshot.present &&
            snapshot.fingerprint != store.baseline &&
            snapshot.fingerprint != store.lastAlerted

        if (changed) {
            store.lastAlerted = snapshot.fingerprint
            writeAlert(
                context,
                fromCarrier = store.baselineLabel ?: "the original SIM",
                toCarrier = snapshot.label
            )
            // A SIM swap is a strong theft signal — grab a position right away.
            LocationService.locateNow(context)
        }
    }

    private fun deviceRef(context: Context) =
        AuthManager.uid?.let { uid ->
            FirebaseFirestore.getInstance()
                .collection("users").document(uid)
                .collection("devices").document(DeviceRegistrar.deviceId(context))
        }

    private fun writeCarrier(context: Context, label: String) {
        val ref = deviceRef(context) ?: return
        // Fire-and-forget; offline persistence queues it until the phone is online.
        ref.set(mapOf("simCarrier" to label), SetOptions.merge())
    }

    private fun writeAlert(context: Context, fromCarrier: String, toCarrier: String) {
        val ref = deviceRef(context) ?: return
        ref.set(
            mapOf(
                "simAlert" to mapOf(
                    "fromCarrier" to fromCarrier,
                    "toCarrier" to toCarrier,
                    "changedAt" to FieldValue.serverTimestamp()
                )
            ),
            SetOptions.merge()
        )
    }
}
