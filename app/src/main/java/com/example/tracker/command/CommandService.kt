package com.example.tracker.command

import android.app.Notification
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.example.tracker.R
import com.example.tracker.TrackerApp
import com.example.tracker.admin.AdminReceiver

/**
 * Runs remote commands off the FCM callback thread (fix #4).
 *
 * Phase 5 — ring + lock are real:
 *  - ring(): forces the alarm stream to max and loops an alarm tone through
 *    USAGE_ALARM, so it is loud even on silent / Do Not Disturb. The player is
 *    held in a field (fix #5) so "ringstop" can stop it, and a safety timeout
 *    stops it on its own.
 *  - lock(): DevicePolicyManager.lockNow() via the active DeviceAdminReceiver.
 *
 * photo/speak remain Phase 6–7 stubs. This is a shortService foreground service
 * (ring/lock don't need camera/location to start); Phase 7's capture gets its
 * own camera-type service.
 */
class CommandService : LifecycleService() {

    private val handler = Handler(Looper.getMainLooper())
    private var ringPlayer: MediaPlayer? = null
    private val ringTimeout = Runnable { stopRinging(); stopIfIdle() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startAsForeground()

        when (intent?.getStringExtra(EXTRA_TYPE)) {
            "ring" -> ring()
            "ringstop" -> stopRinging()
            "lock" -> lock()
            "photo" -> photo()
            "speak" -> speak(intent.getStringExtra("url"))
        }

        stopIfIdle()
        return START_NOT_STICKY
    }

    // --- Ring -----------------------------------------------------------------

    private fun ring() {
        if (ringPlayer != null) return // already ringing

        // Make it loud even if the phone was turned down.
        runCatching {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(
                AudioManager.STREAM_ALARM,
                am.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0
            )
        }

        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return

        // Assign the field first so any cleanup path releases this exact player.
        val player = MediaPlayer()
        ringPlayer = player
        // USAGE_ALARM plays on the alarm channel, which is exempt from silent
        // mode and Do Not Disturb — it rings even when the phone is quiet.
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        player.isLooping = true
        player.setOnPreparedListener { it.start() }
        player.setOnErrorListener { _, _, _ -> stopRinging(); true }

        try {
            player.setDataSource(this, uri)
            player.prepareAsync()
            // Never ring forever (battery + nuisance). Owner can also send "ringstop".
            handler.removeCallbacks(ringTimeout)
            handler.postDelayed(ringTimeout, RING_TIMEOUT_MS)
        } catch (e: Exception) {
            stopRinging()
        }
    }

    private fun stopRinging() {
        handler.removeCallbacks(ringTimeout)
        ringPlayer?.runCatching { stop() }
        ringPlayer?.runCatching { release() }
        ringPlayer = null
    }

    // --- Lock -----------------------------------------------------------------

    private fun lock() {
        val dpm = getSystemService(DevicePolicyManager::class.java) ?: return
        if (dpm.isAdminActive(AdminReceiver.component(this))) {
            runCatching { dpm.lockNow() }
        }
        // If admin isn't active there's nothing to do here — the owner enables
        // Device Admin during onboarding (HomeActivity).
    }

    // --- Later phases ---------------------------------------------------------

    private fun photo() { /* TODO Phase 7: dedicated camera-type capture service */ }
    private fun speak(url: String?) { /* TODO Phase 6: download + play at max volume */ }

    // --- Lifecycle / foreground ----------------------------------------------

    private fun isBusy(): Boolean = ringPlayer != null

    private fun stopIfIdle() {
        if (!isBusy()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startAsForeground() {
        val notification: Notification =
            NotificationCompat.Builder(this, TrackerApp.CHANNEL_PROTECTION)
                .setContentTitle(getString(R.string.command_running_title))
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setOngoing(true)
                .build()

        val type =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    /** API 34+: the system is about to end this short service — stop cleanly. */
    override fun onTimeout(startId: Int) {
        stopRinging()
        stopIfIdle()
    }

    override fun onDestroy() {
        stopRinging()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 2
        private const val EXTRA_TYPE = "cmd_type"
        private const val RING_TIMEOUT_MS = 90_000L // under the ~3-min shortService limit

        fun dispatch(context: Context, type: String, data: Map<String, String>) {
            val intent = Intent(context, CommandService::class.java)
                .putExtra(EXTRA_TYPE, type)
            data["url"]?.let { intent.putExtra("url", it) }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
