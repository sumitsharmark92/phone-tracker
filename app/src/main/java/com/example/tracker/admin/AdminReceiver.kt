package com.example.tracker.admin

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.UserHandle
import com.example.tracker.photo.PhotoCaptureService

/**
 * Device Admin receiver. Enabling it grants the app:
 *  - `force-lock`  → a remote "lock" command can call lockNow().
 *  - `watch-login` → the system calls onPasswordFailed() on each wrong unlock,
 *    which we use for Phase 7's "snap a photo after repeated failed unlocks"
 *    (disclosed in the consent screen).
 *
 * It is also the documented anti-removal measure: while the app is an active
 * device administrator, it can't be uninstalled until admin is disabled first.
 * Honest limit (state this in the report): it slows a casual thief, it does NOT
 * survive a factory reset.
 *
 * The owner enables this ONCE, during first-run onboarding (see HomeActivity),
 * with a plain-language explanation — never as a surprise later.
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fails = prefs.getInt(KEY_FAILS, 0) + 1
        prefs.edit().putInt(KEY_FAILS, fails).apply()

        if (fails >= FAIL_THRESHOLD) {
            prefs.edit().putInt(KEY_FAILS, 0).apply()
            // Best-effort: Android may suppress a background FGS start from this
            // callback (no FCM exemption here). The reliable capture path is the
            // owner's "Take photo" command, which arrives via high-priority FCM.
            runCatching { PhotoCaptureService.start(context) }
        }
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent, user: UserHandle) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_FAILS, 0).apply()
    }

    companion object {
        private const val PREFS = "admin_prefs"
        private const val KEY_FAILS = "failed_unlocks"
        private const val FAIL_THRESHOLD = 3

        fun component(context: Context): ComponentName =
            ComponentName(context.applicationContext, AdminReceiver::class.java)
    }
}
