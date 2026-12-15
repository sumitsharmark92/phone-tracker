package com.example.tracker.ui

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.tracker.R
import com.example.tracker.admin.AdminReceiver
import com.example.tracker.auth.AuthManager
import com.example.tracker.databinding.ActivityHomeBinding
import com.example.tracker.location.LocationService
import com.example.tracker.location.LocationUploadWorker

/**
 * Status + control screen. Drives the runtime permission sequence (each with
 * a plain-language rationale) and then starts the foreground protection
 * service. Background location and camera are requested ONE AT A TIME, in the
 * order the OS requires, each after a short explanation.
 */
class HomeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHomeBinding

    // --- Permission launchers -------------------------------------------------

    private val foregroundLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            requestBackgroundLocation()
        } else {
            toastDenied(R.string.perm_location_required)
        }
    }

    private val backgroundLocation = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> requestNotifications() }  // proceed regardless; background is best-effort

    private val notifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> requestCamera() }

    private val camera = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> requestDeviceAdmin() }

    // Device Admin enable is part of first-run onboarding, not a later surprise.
    private val deviceAdmin = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ -> startProtection() }  // proceed regardless; lock just won't work without it

    // --- Lifecycle ------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.startButton.setOnClickListener { beginPermissionFlow() }
        binding.stopButton.setOnClickListener {
            LocationService.stop(this)
            LocationUploadWorker.cancel(this)
            refreshStatus()
        }
        binding.signOutButton.setOnClickListener {
            LocationService.stop(this)
            AuthManager.signOut()
            startActivity(Intent(this, RouterActivity::class.java))
            finish()
        }
        refreshStatus()
    }

    // --- Permission sequence --------------------------------------------------

    private fun beginPermissionFlow() {
        rationale(R.string.perm_location_title, R.string.perm_location_body) {
            foregroundLocation.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            rationale(R.string.perm_background_title, R.string.perm_background_body) {
                backgroundLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
        } else {
            requestNotifications()
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !granted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            rationale(R.string.perm_notif_title, R.string.perm_notif_body) {
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            requestCamera()
        }
    }

    private fun requestCamera() {
        if (!granted(Manifest.permission.CAMERA)) {
            rationale(R.string.perm_camera_title, R.string.perm_camera_body) {
                camera.launch(Manifest.permission.CAMERA)
            }
        } else {
            requestDeviceAdmin()
        }
    }

    private fun requestDeviceAdmin() {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val admin = AdminReceiver.component(this)
        if (dpm != null && dpm.isAdminActive(admin)) {
            startProtection()
            return
        }
        rationale(R.string.perm_admin_title, R.string.perm_admin_body) {
            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    getString(R.string.admin_explanation)
                )
            deviceAdmin.launch(intent)
        }
    }

    private fun startProtection() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            toastDenied(R.string.perm_location_required)
            return
        }
        LocationService.start(this)
        LocationUploadWorker.schedule(this)
        refreshStatus()
    }

    // --- Helpers --------------------------------------------------------------

    private fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun rationale(titleRes: Int, bodyRes: Int, onContinue: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(bodyRes)
            .setPositiveButton(R.string.perm_continue) { _, _ -> onContinue() }
            .setNegativeButton(R.string.perm_not_now, null)
            .show()
    }

    private fun toastDenied(bodyRes: Int) {
        AlertDialog.Builder(this)
            .setMessage(bodyRes)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun refreshStatus() {
        val running = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        binding.statusText.text = getString(
            if (running) R.string.status_ready else R.string.status_needs_setup
        )
    }
}
