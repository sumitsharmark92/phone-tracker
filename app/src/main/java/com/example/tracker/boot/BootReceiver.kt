package com.example.tracker.boot

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.tracker.auth.AuthManager
import com.example.tracker.consent.ConsentStore
import com.example.tracker.location.LocationService
import com.example.tracker.location.LocationUploadWorker

/**
 * Restarts tracking after a reboot so a thief can't stop it by power-cycling.
 *
 * Caveat (documented honestly): on Android 14+ a *location*-type foreground
 * service generally can't be started from BOOT_COMPLETED unless the location
 * grant is already satisfied. We only attempt it when consent + login +
 * permission are all already in place; otherwise we just reschedule the
 * backup uploader and wait for the user to open the app.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val consented = !ConsentStore(context).needsConsent()
        val signedIn = AuthManager.isSignedIn
        val hasLocation = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        // The WorkManager job survives reboot on its own, but re-assert it.
        LocationUploadWorker.schedule(context)

        if (consented && signedIn && hasLocation) {
            LocationService.start(context)
        }
    }
}
