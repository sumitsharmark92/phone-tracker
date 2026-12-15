package com.example.tracker.photo

import android.Manifest
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.tracker.R
import com.example.tracker.TrackerApp
import com.example.tracker.command.CommandAck
import com.example.tracker.media.MediaUploader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Phase 7 — silent front-camera capture.
 *
 * This is the correct home for the capture that the roadmap draft tried to do
 * inside a plain Service (fix #1): a camera-type foreground service, so
 *   (a) CameraX has a real LifecycleOwner to bind to, and
 *   (b) the app may use the camera from the background — a high-priority FCM
 *       message grants the temporary background-FGS-start exemption.
 * No preview surface and no shutter sound (ImageCapture is silent).
 *
 * Honest limit: the camera needs the screen reasonably awake and some light; a
 * shot from a dark pocket is black. If offline, the upload (via MediaUploader /
 * Firestore offline) completes when the connection returns.
 */
class PhotoCaptureService : LifecycleService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // We were started with startForegroundService(), so we MUST call
        // startForeground() promptly or the system kills us. But starting with
        // the camera FGS type without CAMERA permission throws on Android 14, so
        // only claim the camera type when we actually hold the permission.
        val commandId = intent?.getStringExtra(EXTRA_COMMAND_ID)
        val hasCam = hasCameraPermission()
        startAsForeground(hasCam)
        if (hasCam) {
            capture(startId, commandId)
        } else {
            CommandAck.ack(this, commandId, "failed", "camera permission not granted")
            stopNow(startId)
        }
        return START_NOT_STICKY
    }

    private fun capture(startId: Int, commandId: String?) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = runCatching { providerFuture.get() }.getOrNull()
            if (provider == null) {
                CommandAck.ack(this, commandId, "failed", "camera unavailable")
                stopNow(startId)
                return@addListener
            }

            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()

            try {
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, imageCapture)
            } catch (e: Exception) {
                CommandAck.ack(this, commandId, "failed", "camera bind failed")
                stopNow(startId)
                return@addListener
            }

            val file = File(cacheDir, "snap_${System.currentTimeMillis()}.jpg")
            val output = ImageCapture.OutputFileOptions.Builder(file).build()

            imageCapture.takePicture(
                output,
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val result = MediaUploader.upload(this@PhotoCaptureService, file, "photo")
                            CommandAck.ack(
                                this@PhotoCaptureService, commandId,
                                if (result.isSuccess) "done" else "failed",
                                if (result.isSuccess) null else "upload failed"
                            )
                            runCatching { file.delete() }
                            runCatching { provider.unbindAll() }
                            stopNow(startId)
                        }
                    }

                    override fun onError(exc: ImageCaptureException) {
                        CommandAck.ack(this@PhotoCaptureService, commandId, "failed", "capture failed")
                        runCatching { provider.unbindAll() }
                        stopNow(startId)
                    }
                }
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun startAsForeground(withCamera: Boolean) {
        val notification: Notification =
            NotificationCompat.Builder(this, TrackerApp.CHANNEL_PROTECTION)
                .setContentTitle(getString(R.string.command_running_title))
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .build()

        val type = if (withCamera && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
    }

    private fun stopNow(startId: Int) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    companion object {
        private const val NOTIF_ID = 3
        private const val EXTRA_COMMAND_ID = "cmd_id"

        /** @param commandId the activity-log command to ack; null for the failed-unlock auto-photo. */
        fun start(context: Context, commandId: String? = null) {
            val intent = Intent(context, PhotoCaptureService::class.java)
            if (commandId != null) intent.putExtra(EXTRA_COMMAND_ID, commandId)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
