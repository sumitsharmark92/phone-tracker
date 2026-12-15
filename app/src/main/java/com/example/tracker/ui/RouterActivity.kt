package com.example.tracker.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.tracker.auth.AuthManager
import com.example.tracker.consent.ConsentStore

/**
 * Launcher. Sends the user to the right screen based on state, in order:
 *   1. No consent yet        -> ConsentActivity (disclosure BEFORE anything else)
 *   2. Consented, not signed  -> LoginActivity
 *   3. Consented + signed in  -> HomeActivity
 * Consent always comes first: no permission is ever requested before it.
 */
class RouterActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val next = when {
            ConsentStore(this).needsConsent() -> ConsentActivity::class.java
            !AuthManager.isSignedIn -> LoginActivity::class.java
            else -> HomeActivity::class.java
        }
        startActivity(Intent(this, next))
        finish()
    }
}
