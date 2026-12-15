package com.example.tracker.location

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.LifecycleService
import com.example.tracker.R
import com.example.tracker.TrackerApp
import com.example.tracker.command.CommandAck
import com.example.tracker.data.AppDatabase
import com.example.tracker.data.PendingLoc
import com.example.tracker.sim.SimChangeMonitor
import com.example.tracker.ui.RouterActivity
import com.example.tracker.util.Battery
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Keeps location tracking alive with a permanent, visible notification.
 *
 * Fixes vs. the roadmap draft:
 *  - LifecycleService (so CameraX / lifecycle-aware work can reuse this pattern).
 *  - Guards against re-registering the LocationCallback when the OS restarts
 *    the service with a null intent under START_STICKY (fix #2).
 *  - Checks the location permission before requesting updates, and starts the
 *    foreground service with the typed API so Android 14 is happy (fix #3).
 */
class LocationService : LifecycleService() {

    private lateinit var client: FusedLocationProviderClient
    private var tracking = false
    private var simChecked = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { save(it) }
        }
    }

    /** Catches a hot SIM swap (no reboot) while the service is running. */
    private val simReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            checkSim()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Runtime-registered (not manifest) so it isn't blocked by the implicit-
        // broadcast restrictions; it only needs to listen while we're running.
        // SIM_STATE_CHANGED is a protected system broadcast, so NOT_EXPORTED is fine.
        val filter = IntentFilter().apply {
            addAction("android.intent.action.SIM_STATE_CHANGED")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAction(TelephonyManager.ACTION_SIM_CARD_STATE_CHANGED)
            }
        }
        ContextCompat.registerReceiver(
            this, simReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startAsForeground()

        // A "locate now" command comes in as an intent action and asks for a
        // single immediate fix without disturbing the periodic updates.
        if (intent?.action == ACTION_LOCATE_NOW) {
            locateNow(intent.getStringExtra(EXTRA_COMMAND_ID))
        }

        // Check the SIM once per service start. This covers the main theft flow
        // (SIM swapped while the phone is off, then it boots and we start here).
        if (!simChecked) {
            simChecked = true
            checkSim()
        }

        // Only wire up location updates ONCE. A null-intent restart (START_STICKY)
        // must not stack a second callback.
        if (!tracking && hasLocationPermission()) {
            client = LocationServices.getFusedLocationProviderClient(this)
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, INTERVAL_MS)
                .setMinUpdateIntervalMillis(INTERVAL_MS / 2)
                .build()
            client.requestLocationUpdates(request, callback, mainLooper)
            tracking = true
        }
        return START_STICKY
    }

    /** Request a single immediate high-accuracy fix (used by the "locate now" command). */
    private fun locateNow(commandId: String?) {
        if (!hasLocationPermission()) {
            CommandAck.ack(this, commandId, "failed", "no location permission")
            return
        }
        val c = if (::client.isInitialized) client
        else LocationServices.getFusedLocationProviderClient(this)
        c.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
            .addOnSuccessListener { loc ->
                loc?.let { save(it) }
                // The moving map marker is the real round-trip signal; the ack
                // confirms the phone serviced the request.
                CommandAck.ack(this, commandId, "done")
            }
            .addOnFailureListener {
                CommandAck.ack(this, commandId, "failed", "location unavailable")
            }
    }

    private fun save(loc: Location) {
        val row = PendingLoc(
            lat = loc.latitude,
            lng = loc.longitude,
            time = System.currentTimeMillis(),
            accuracy = loc.accuracy,
            battery = Battery.level(this)
        )
        lifecycleScope.launch(Dispatchers.IO) {
            AppDatabase.get(this@LocationService).locDao().add(row)
            LocationUploader.flush(this@LocationService)  // best-effort; stays queued if offline
        }
    }

    private fun startAsForeground() {
        val tapIntent = PendingIntent.getActivity(
            this, 0, Intent(this, RouterActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, TrackerApp.CHANNEL_PROTECTION)
            .setContentTitle(getString(R.string.protection_active_title))
            .setContentText(getString(R.string.protection_active_text))
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(tapIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this, NOTIF_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, 0)
        }
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** Best-effort SIM check off the main thread; writes queue offline if needed. */
    private fun checkSim() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { SimChangeMonitor.check(this@LocationService) }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(simReceiver) }
        if (tracking && ::client.isInitialized) client.removeLocationUpdates(callback)
        tracking = false
        super.onDestroy()
    }

    companion object {
        private const val NOTIF_ID = 1
        private const val INTERVAL_MS = 60_000L   // one fix per minute while active
        private const val EXTRA_COMMAND_ID = "cmd_id"
        const val ACTION_LOCATE_NOW = "com.example.tracker.LOCATE_NOW"

        fun start(context: Context) {
            val intent = Intent(context, LocationService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * Trigger a one-off immediate fix (also starts the service if needed).
         * @param commandId the activity-log command to ack; null for an internal
         *                  trigger such as the SIM-change monitor.
         */
        fun locateNow(context: Context, commandId: String? = null) {
            val intent = Intent(context, LocationService::class.java)
                .setAction(ACTION_LOCATE_NOW)
            if (commandId != null) intent.putExtra(EXTRA_COMMAND_ID, commandId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationService::class.java))
        }
    }
}
