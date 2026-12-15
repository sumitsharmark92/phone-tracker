package com.example.tracker.sim

import android.content.Context
import android.os.Build
import android.telephony.TelephonyManager

/**
 * Reads a best-effort fingerprint of the SIM currently in the phone.
 *
 * IMPORTANT honest limitation (state this in the report):
 * The stable, unique SIM identifiers — ICCID (`getSimSerialNumber`) and IMSI
 * (`getSubscriberId`) — require `READ_PRIVILEGED_PHONE_STATE`, a signature/system
 * permission that normal apps CANNOT hold since Android 10 (API 29). So this
 * uses only fields a normal app may still read without a privileged grant:
 *   - SIM operator code (MCC+MNC, `getSimOperator()`)
 *   - carrier id (`getSimCarrierId()`, API 28+)
 *   - SIM state (present / absent)
 * None of these need the READ_PHONE_STATE runtime permission either, so the
 * feature adds no new permission.
 *
 * What this reliably catches: a SIM swapped for one on a DIFFERENT carrier (the
 * common theft case — thief drops in their own SIM). What it may MISS: a swap to
 * another SIM on the SAME carrier with the same carrier id. On a dual-SIM phone
 * it reflects the default SIM only. That trade-off is the price of staying a
 * normal, non-privileged app — which is the right side of the line for this.
 */
object SimInfo {

    /**
     * @param present   true only when a SIM is actually READY (not absent/locked).
     * @param fingerprint stable-ish identity used for change detection.
     * @param label     human-readable carrier name for the dashboard.
     */
    data class Snapshot(
        val present: Boolean,
        val fingerprint: String,
        val label: String,
    )

    fun read(context: Context): Snapshot {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return Snapshot(false, "no-telephony", "No telephony")

        val state = runCatching { tm.simState }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
        if (state != TelephonyManager.SIM_STATE_READY) {
            // Absent / locked / unknown. Fingerprint by state so "no SIM" is a
            // distinct, stable value (and never mistaken for a specific SIM).
            return Snapshot(false, "state:$state", labelForState(state))
        }

        val operator = runCatching { tm.simOperator }.getOrNull().orEmpty()        // MCC+MNC
        val operatorName = runCatching { tm.simOperatorName }.getOrNull().orEmpty()
        val carrierId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            runCatching { tm.simCarrierId }.getOrDefault(TelephonyManager.UNKNOWN_CARRIER_ID).toString()
        else "na"

        val fingerprint = "op:$operator|cid:$carrierId"
        val label = operatorName.ifBlank { operator.ifBlank { "Unknown carrier" } }
        return Snapshot(present = true, fingerprint = fingerprint, label = label)
    }

    private fun labelForState(state: Int): String = when (state) {
        TelephonyManager.SIM_STATE_ABSENT -> "No SIM"
        TelephonyManager.SIM_STATE_PIN_REQUIRED,
        TelephonyManager.SIM_STATE_PUK_REQUIRED,
        TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "SIM locked"
        else -> "SIM unavailable"
    }
}
