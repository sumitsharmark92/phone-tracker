package com.example.tracker.messaging

import android.util.Log
import com.example.tracker.command.CommandAck
import com.example.tracker.command.CommandService
import com.example.tracker.device.DeviceRegistrar
import com.example.tracker.location.LocationService
import com.example.tracker.photo.PhotoCaptureService
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Receives push commands from the backend. This callback has a short
 * execution window and inherits background restrictions, so it does NOT do
 * the actual work — it parses the command and hands off to a foreground
 * service (fix #4).
 *
 * Note: for these data messages to wake the app promptly in Doze, the SERVER
 * (Cloud Function) must send them with android priority "high". The client
 * cannot force that.
 */
class TrackerMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        // Latency test hook: capture receive time the instant the push lands,
        // before any handoff, and record it on the command doc. receivedAt is
        // device-clock ms; message.sentTime is FCM server-clock ms.
        val receivedAt = System.currentTimeMillis()

        val type = message.data["type"] ?: return
        val commandId = message.data["commandId"]  // fix #9: ack goes back to this doc

        CommandAck.markReceived(this, commandId, receivedAt, message.sentTime)
        Log.i(
            "FcmLatency",
            "recv type=$type id=$commandId receivedAt=$receivedAt fcmSentTime=${message.sentTime}"
        )

        when (type) {
            // Lightweight: a one-off location fix can go straight to the location service.
            "locate" -> LocationService.locateNow(this, commandId)

            // Silent photo needs a CAMERA-type foreground service (Phase 7), so
            // it goes to its own service rather than the shortService one.
            "photo" -> PhotoCaptureService.start(this, commandId)

            // Ring / lock / speak run on a short-lived foreground service (audio/
            // lock can't run from this callback). A high-priority FCM message
            // grants the background-FGS-start exemption this relies on.
            // CommandService.dispatch reads commandId out of message.data.
            "ring", "ringstop", "lock", "speak" ->
                CommandService.dispatch(this, type, message.data)
        }
    }

    override fun onNewToken(token: String) {
        // Token rotated — re-register so the backend keeps a reachable address.
        CoroutineScope(Dispatchers.IO).launch {
            DeviceRegistrar.register(applicationContext)
        }
    }
}
