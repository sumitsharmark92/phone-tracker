package com.example.tracker.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.tracker.auth.AuthManager
import com.example.tracker.databinding.ActivityLoginBinding
import com.example.tracker.device.DeviceRegistrar
import kotlinx.coroutines.launch

/**
 * The owner signs in with the same email + password used on the web
 * dashboard. On success we register this device (stores its FCM token) and
 * move to Home, where permissions are requested and protection is started.
 */
class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.signInButton.setOnClickListener { signIn() }
    }

    private fun signIn() {
        val email = binding.emailField.text?.toString().orEmpty()
        val pass = binding.passwordField.text?.toString().orEmpty()
        if (email.isBlank() || pass.isBlank()) {
            Toast.makeText(this, "Enter email and password", Toast.LENGTH_SHORT).show()
            return
        }

        setBusy(true)
        lifecycleScope.launch {
            val result = AuthManager.signIn(email, pass)
            if (result.isSuccess) {
                DeviceRegistrar.register(applicationContext)  // best-effort; retried on token refresh
                startActivity(Intent(this@LoginActivity, HomeActivity::class.java))
                finish()
            } else {
                setBusy(false)
                Toast.makeText(
                    this@LoginActivity,
                    result.exceptionOrNull()?.localizedMessage ?: "Sign-in failed",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun setBusy(busy: Boolean) {
        binding.signInButton.isEnabled = !busy
        binding.progress.visibility = if (busy) android.view.View.VISIBLE else android.view.View.GONE
    }
}
