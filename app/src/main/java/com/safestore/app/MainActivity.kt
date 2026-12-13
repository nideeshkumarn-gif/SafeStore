package com.safestore.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.fragment.app.FragmentActivity
import com.safestore.app.data.Vault
import com.safestore.app.ui.AppNav
import com.safestore.app.ui.LockScreen
import com.safestore.app.ui.theme.SafeStoreTheme

class MainActivity : FragmentActivity() {

    private val vault: Vault get() = (application as SafeStoreApp).vault

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Blocks screenshots, screen recording and the recent-apps preview.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleShare(intent)
        val v = vault
        setContent {
            SafeStoreTheme {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    Crossfade(targetState = v.isUnlocked, label = "lock") { unlocked ->
                        if (unlocked) AppNav(v) else LockScreen(v)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    /** Picks up files shared from other apps; they are saved after the user unlocks. */
    private fun handleShare(intent: Intent?) {
        if (intent == null) return
        val fromExtra: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return
        }
        val uris = fromExtra.ifEmpty {
            intent.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } }.orEmpty()
        }
        if (uris.isEmpty()) {
            Toast.makeText(this, "Only files can be saved to SafeStore", Toast.LENGTH_SHORT).show()
        } else {
            vault.receiveShared(uris)
        }
        intent.action = null // don't handle the same share twice
    }

    override fun onResume() {
        super.onResume()
        vault.suspendAutoLock = false
    }

    override fun onStop() {
        super.onStop()
        // Lock whenever the user leaves the app (but not while we opened the camera/picker/share sheet).
        if (!isChangingConfigurations && !vault.suspendAutoLock) vault.lock()
    }
}
