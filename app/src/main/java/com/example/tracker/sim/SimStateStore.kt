package com.example.tracker.sim

import android.content.Context

/**
 * Remembers which SIM is "trusted" (the owner's own) and which changed SIM we
 * last alerted on, so a single swap raises exactly one alert instead of one on
 * every boot.
 *
 * - [baseline]      : fingerprint of the trusted SIM. Adopted silently the first
 *                     time a SIM is seen (the owner's SIM at setup time).
 * - [lastAlerted]   : fingerprint of the most recent SIM we alerted about.
 */
class SimStateStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var baseline: String?
        get() = prefs.getString(KEY_BASELINE, null)
        set(value) = prefs.edit().putString(KEY_BASELINE, value).apply()

    var baselineLabel: String?
        get() = prefs.getString(KEY_BASELINE_LABEL, null)
        set(value) = prefs.edit().putString(KEY_BASELINE_LABEL, value).apply()

    var lastAlerted: String?
        get() = prefs.getString(KEY_LAST_ALERTED, null)
        set(value) = prefs.edit().putString(KEY_LAST_ALERTED, value).apply()

    /** Adopt the current SIM as the trusted baseline (first run, or owner re-trust). */
    fun trust(fingerprint: String, label: String) {
        prefs.edit()
            .putString(KEY_BASELINE, fingerprint)
            .putString(KEY_BASELINE_LABEL, label)
            .remove(KEY_LAST_ALERTED)
            .apply()
    }

    companion object {
        private const val FILE = "sim_state"
        private const val KEY_BASELINE = "baseline"
        private const val KEY_BASELINE_LABEL = "baseline_label"
        private const val KEY_LAST_ALERTED = "last_alerted"
    }
}
