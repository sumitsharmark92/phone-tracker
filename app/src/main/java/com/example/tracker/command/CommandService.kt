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
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.example.tracker.R
import com.example.tracker.TrackerApp
import com.example.tracker.admin.AdminReceiver
import java.util.Locale

/**
 * Runs remote commands off the FCM callback thread (fix #4).
 *
 * Phase 5 — ring + lock:
 *  - ring(): forces the alarm stream to max and loops an alarm tone through
 *    USAGE_ALARM, so it is loud even on silent / Do Not Disturb. The player is
 *    held in a field (fix #5) so "ringstop" can stop it, and a safety timeout
 *    stops it on its own.
 *  - lock(): DevicePolicyManager.lockNow() via the active DeviceAdminReceiver.
 *
 * Phase 6 — speak(): the dashboard either records a short clip (uploaded to
 * Storage, passed here as a download URL) or sends text. A URL is streamed via
 * MediaPlayer; text is spoken via TextToSpeech. Both play on USAGE_ALARM at max
 * alarm volume, so the message is heard even on silent / DND.
 *
 * Phase 7's silent photo capture does NOT run here — it needs a camera-type
 * foreground service (PhotoCaptureService), so TrackerMessagingService routes
 * "photo" straight there.
 *
 * This is a shortService foreground service: ring/lock/speak don't need camera
 * or location permission just to start on Android 14.
 */
class CommandService : LifecycleService() {

    private val handler = Handler(Looper.getMainLooper())

    private var ringPlayer: MediaPlayer? = null
    private val ringTimeout = Runnable { stopRinging(); stopIfIdle() }

    private var speakPlayer: MediaPlayer? = null
    private val speakTimeout = Runnable { stopSpeakClip(); stopIfIdle() }

    private var tts: TextToSpeech? = null
    @Volatile private var ttsSpeaking = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startAsForeground()

        val commandId = intent?.getStringExtra(EXTRA_COMMAND_ID)
        when (intent?.getStringExtra(EXTRA_TYPE)) {
            "ring" -> { ring(); CommandAck.ack(this, commandId, "done") }
            "ringstop" -> { stopRinging(); CommandAck.ack(this, commandId, "done") }
            "lock" -> lock(commandId)
            "speak" -> speak(intent.getStringExtra("url"), intent.getStringExtra("text"), commandId)
        }

        stopIfIdle()
        return START_NOT_STICKY
    }

    // --- Ring -----------------------------------------------------------------

    private fun ring() {
        if (ringPlayer != null) return // already ringing

        maxAlarmVolume()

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

    private fun lock(commandId: String?) {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        if (dpm != null && dpm.isAdminActive(AdminReceiver.component(this))) {
            val ok = runCatching { dpm.lockNow() }.isSuccess
            CommandAck.ack(this, commandId, if (ok) "done" else "failed",
                if (ok) null else "lockNow failed")
        } else {
            // Admin isn't active — the owner enables Device Admin during
            // onboarding (HomeActivity). Report why, so the log isn't silent.
            CommandAck.ack(this, commandId, "failed", "device admin not enabled")
        }
    }

    // --- Speak (Phase 6) ------------------------------------------------------

    private fun speak(url: String?, text: String?, commandId: String?) {
        maxAlarmVolume()
        when {
            !url.isNullOrBlank() -> playClip(url, commandId)
            !text.isNullOrBlank() -> speakText(text, commandId)
            else -> CommandAck.ack(this, commandId, "failed", "no url or text")
        }
    }

    /** Stream a recorded voice clip (https URL from Firebase Storage). */
    private fun playClip(url: String, commandId: String?) {
        stopSpeakClip()
        val player = MediaPlayer()
        speakPlayer = player
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        player.setOnPreparedListener { it.start() }
        player.setOnCompletionListener {
            stopSpeakClip(); CommandAck.ack(this, commandId, "done"); stopIfIdle()
        }
        player.setOnErrorListener { _, _, _ ->
            stopSpeakClip(); CommandAck.ack(this, commandId, "failed", "playback error"); stopIfIdle(); true
        }

        try {
            player.setDataSource(url)
            player.prepareAsync()
            handler.removeCallbacks(speakTimeout)
            handler.postDelayed(speakTimeout, SPEAK_TIMEOUT_MS)
        } catch (e: Exception) {
            stopSpeakClip(); CommandAck.ack(this, commandId, "failed", "bad audio url"); stopIfIdle()
        }
    }

    /** Speak a text message via on-device TTS, on the alarm channel. */
    private fun speakText(text: String, commandId: String?) {
        // Tear down any previous engine before starting a new one.
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null

        ttsSpeaking = true // set synchronously so stopIfIdle() keeps us alive during async init
        tts = TextToSpeech(this) { status ->
            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                ttsSpeaking = false
                CommandAck.ack(this, commandId, "failed", "tts init failed")
                handler.post { stopIfIdle() }
                return@TextToSpeech
            }
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            runCatching { engine.setLanguage(Locale.getDefault()) }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    ttsSpeaking = false
                    CommandAck.ack(this@CommandService, commandId, "done")
                    handler.post { stopIfIdle() }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    ttsSpeaking = false
                    CommandAck.ack(this@CommandService, commandId, "failed", "tts error")
                    handler.post { stopIfIdle() }
                }
            })
            maxAlarmVolume()
            val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
            if (result != TextToSpeech.SUCCESS) {
                ttsSpeaking = false
                CommandAck.ack(this, commandId, "failed", "tts speak failed")
                handler.post { stopIfIdle() }
            }
            // Safety net: don't linger forever if onDone never arrives.
            handler.postDelayed({ if (ttsSpeaking) { ttsSpeaking = false; stopIfIdle() } }, SPEAK_TIMEOUT_MS)
        }
    }

    private fun stopSpeakClip() {
        handler.removeCallbacks(speakTimeout)
        speakPlayer?.runCatching { stop() }
        speakPlayer?.runCatching { release() }
        speakPlayer = null
    }

    // --- Audio helpers --------------------------------------------------------

    private fun maxAlarmVolume() {
        runCatching {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(
                AudioManager.STREAM_ALARM,
                am.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0
            )
        }
    }

    private fun stopAllAudio() {
        stopRinging()
        stopSpeakClip()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsSpeaking = false
    }

    // --- Lifecycle / foreground ----------------------------------------------

    private fun isBusy(): Boolean =
        ringPlayer != null || speakPlayer != null || ttsSpeaking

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
        stopAllAudio()
        stopIfIdle()
    }

    override fun onDestroy() {
        stopAllAudio()
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 2
        private const val EXTRA_TYPE = "cmd_type"
        private const val EXTRA_COMMAND_ID = "cmd_id"
        private const val RING_TIMEOUT_MS = 90_000L   // under the ~3-min shortService limit
        private const val SPEAK_TIMEOUT_MS = 120_000L // stall guard for clip / TTS
        private const val UTTERANCE_ID = "speak"

        fun dispatch(context: Context, type: String, data: Map<String, String>) {
            val intent = Intent(context, CommandService::class.java)
                .putExtra(EXTRA_TYPE, type)
            data["url"]?.let { intent.putExtra("url", it) }
            data["text"]?.let { intent.putExtra("text", it) }
            data["commandId"]?.let { intent.putExtra(EXTRA_COMMAND_ID, it) }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
