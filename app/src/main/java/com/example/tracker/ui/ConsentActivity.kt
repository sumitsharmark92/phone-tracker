package com.example.tracker.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.tracker.auth.AuthManager
import com.example.tracker.consent.ConsentStore
import com.example.tracker.databinding.ActivityConsentBinding

/**
 * First-run disclosure. Spells out, in plain language, exactly what the app
 * collects and does — background location, camera for theft photos, audio
 * playback, SIM-change detection — and that the owner is turning it on for
 * their OWN device. Nothing is requested or started until the owner agrees.
 */
class ConsentActivity : AppCompatActivity() {

    private lateinit var binding: ActivityConsentBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConsentBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // "Agree" stays disabled until the owner ticks the acknowledgement box,
        // so consent is an explicit action, not a default.
        binding.agreeButton.isEnabled = false
        binding.ackCheckbox.setOnCheckedChangeListener { _, checked ->
            binding.agreeButton.isEnabled = checked
        }

        binding.agreeButton.setOnClickListener {
            ConsentStore(this).grant()
            val next = if (AuthManager.isSignedIn) HomeActivity::class.java
            else LoginActivity::class.java
            startActivity(Intent(this, next))
            finish()
        }

        binding.declineButton.setOnClickListener { finish() }
    }
}
