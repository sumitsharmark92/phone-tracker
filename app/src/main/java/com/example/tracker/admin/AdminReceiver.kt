package com.example.tracker.admin

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context

/**
 * Device Admin receiver. Enabling it grants the app the `force-lock` policy so
 * a remote "lock" command can call DevicePolicyManager.lockNow().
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
    companion object {
        fun component(context: Context): ComponentName =
            ComponentName(context.applicationContext, AdminReceiver::class.java)
    }
}
