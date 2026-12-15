package com.example.tracker.consent

import android.content.Context

/**
 * Records that the owner has read the first-run disclosure and agreed.
 * No tracking, service start, or permission request happens until
 * [hasConsented] is true. This is the gate that keeps the app on the
 * legitimate / consented side of the line.
 */
class ConsentStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var hasConsented: Boolean
        get() = prefs.getBoolean(KEY_CONSENT, false)
        set(value) = prefs.edit().putBoolean(KEY_CONSENT, value).apply()

    /** Version of the disclosure the user agreed to, so we can re-prompt if it changes. */
    var consentVersion: Int
        get() = prefs.getInt(KEY_VERSION, 0)
        set(value) = prefs.edit().putInt(KEY_VERSION, value).apply()

    fun needsConsent(): Boolean = !hasConsented || consentVersion < CURRENT_VERSION

    fun grant() {
        hasConsented = true
        consentVersion = CURRENT_VERSION
    }

    companion object {
        private const val FILE = "consent"
        private const val KEY_CONSENT = "granted"
        private const val KEY_VERSION = "version"
        /** Bump when the disclosure text materially changes. */
        const val CURRENT_VERSION = 1
    }
}
