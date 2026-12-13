@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.withResumed
import com.safestore.app.data.Vault
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LockScreen(vault: Vault) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val setup = remember { !vault.isSetUp }

    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableIntStateOf(0) }
    var lockedOut by remember { mutableStateOf(false) }
    var forgot by remember { mutableStateOf(false) }

    val bioAvailable = !setup && vault.biometricEnabled && canUseBiometric(context)

    fun tryBiometric() {
        val act = activity ?: return
        if (!vault.biometricEnabled) return
        val cipher = vault.bioDecryptCipher()
        if (cipher == null) {
            error = "Fingerprint unlock was reset (fingerprints changed). Use your password, then turn it on again in Settings."
            return
        }
        showBiometricPrompt(act, "Unlock SafeStore", cipher,
            onSuccess = { c ->
                scope.launch {
                    busy = true
                    if (!vault.unlockWithBiometric(c)) error = "Fingerprint unlock failed. Use your password."
                    busy = false
                }
            },
            onError = { msg -> error = msg })
    }

    fun submit() {
        error = null
        if (setup) {
            if (pw.length < 6) {
                error = "Use at least 6 characters"
                return
            }
            if (pw != pw2) {
                error = "Passwords don't match"
                return
            }
            scope.launch {
                busy = true
                vault.create(pw.toCharArray())
                busy = false
            }
        } else {
            scope.launch {
                busy = true
                val ok = vault.unlock(pw.toCharArray())
                busy = false
                if (!ok) {
                    pw = ""
                    failed += 1
                    if (failed >= 5) {
                        failed = 0
                        lockedOut = true
                    } else {
                        error = "Incorrect password"
                    }
                }
            }
        }
    }

    LaunchedEffect(lockedOut) {
        if (lockedOut) {
            error = "Too many attempts. Try again in 30 seconds."
            delay(30_000)
            lockedOut = false
            error = null
        }
    }

    // Offer fingerprint automatically once the screen is in the foreground.
    LaunchedEffect(Unit) {
        if (bioAvailable && activity != null) {
            activity.lifecycle.withResumed { tryBiometric() }
        }
    }

    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(cs.primary.copy(alpha = 0.16f), cs.background, cs.background)))
    ) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(72.dp))
            Box(
                Modifier.size(104.dp).clip(CircleShape).background(cs.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Shield, null, tint = cs.primary, modifier = Modifier.size(52.dp))
            }
            Spacer(Modifier.height(24.dp))
            Text("SafeStore", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(8.dp))
            Text(
                if (setup) "Create a master password to encrypt and protect your documents"
                else "Your documents are locked",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (vault.incoming.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Pill(
                    "${vault.incoming.size} shared file(s) ready — unlock to save",
                    cs.primary, Icons.Rounded.Download,
                )
            }
            Spacer(Modifier.height(36.dp))

            PasswordField(
                pw, { pw = it; error = null }, "Master password",
                imeAction = if (setup) ImeAction.Next else ImeAction.Done,
                onDone = { if (!setup && pw.isNotEmpty()) submit() },
            )
            if (setup) {
                Spacer(Modifier.height(12.dp))
                PasswordField(pw2, { pw2 = it; error = null }, "Confirm password", onDone = { submit() })
                Spacer(Modifier.height(14.dp))
                Surface(shape = RoundedCornerShape(14.dp), color = cs.primary.copy(alpha = 0.10f)) {
                    Text(
                        "Next you'll get a recovery key — the only way back in if you forget this password. " +
                            "Backups open only with the password in use when they were made.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = cs.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = { submit() },
                enabled = !busy && !lockedOut && pw.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                else Text(if (setup) "Create my vault" else "Unlock")
            }
            if (bioAvailable) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { tryBiometric() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.Fingerprint, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Use fingerprint")
                }
            }
            if (!setup) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { forgot = true }, enabled = !busy) { Text("Forgot password?") }
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    if (forgot) ForgotPasswordDialog(vault) { forgot = false }
}
