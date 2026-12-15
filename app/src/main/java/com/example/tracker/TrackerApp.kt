package com.example.tracker

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

/**
 * Application entry point. Creates the notification channel the foreground
 * location service posts into ("Device protection active"). The channel is
 * deliberately LOW importance so it is quiet but always visible — visibility
 * is the point: this is consented anti-theft software, not covert.
 */
class TrackerApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createProtectionChannel()
    }

    private fun createProtectionChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_PROTECTION,
                getString(R.string.channel_protection_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_protection_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_PROTECTION = "protection"
    }
}
