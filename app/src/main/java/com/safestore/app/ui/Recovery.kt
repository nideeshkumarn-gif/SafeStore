package com.safestore.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.safestore.app.data.Vault
import kotlinx.coroutines.launch

/** Shows a newly made recovery key once. The user must confirm they saved it. */
@Composable
fun RecoveryKeyDialog(code: String, onDone: () -> Unit) {
    val context = LocalContext.current
    var saved by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        icon = { Icon(Icons.Rounded.Key, null, tint = cs.primary) },
        title = { Text("Your recovery key", textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    "If you ever forget your master password, this key is the only way back into your vault. " +
                        "Write it on paper and keep it somewhere safe, away from this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(shape = RoundedCornerShape(16.dp), color = cs.primary.copy(alpha = 0.10f), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        code.split("-").chunked(3).joinToString("\n") { it.joinToString("-") },
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 19.sp,
                        lineHeight = 30.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 8.dp),
                    )
                }
                OutlinedButton(
                    onClick = { SecureClipboard.copy(context, "Recovery key", code, true) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Copy (clears in 45 s)")
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { saved = !saved },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = saved, onCheckedChange = { saved = it })
                    Text("I have written it down", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { Button(onClick = onDone, enabled = saved, shape = RoundedCornerShape(14.dp)) { Text("Done") } },
    )
}

/** Lock screen: "Forgot password?" → recovery key + new password. */
@Composable
fun ForgotPasswordDialog(vault: Vault, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    if (!vault.hasRecoveryKey) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Forgot password") },
            text = {
                Text(
                    (if (vault.biometricEnabled)
                        "Unlock with your fingerprint, then open Settings → Change master password and choose " +
                            "\"Forgot current password?\".\n\n"
                    else "") +
                        "No recovery key was set up on this phone. Without the password, a recovery key or " +
                        "fingerprint unlock, the vault cannot be opened — not even by the app. That is what keeps it safe.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
        return
    }

    val problem = when {
        pw.isNotEmpty() && pw.length < 6 -> "Use at least 6 characters"
        pw2.isNotEmpty() && pw != pw2 -> "Passwords don't match"
        else -> error
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Reset with recovery key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Enter the recovery key you saved when you set up SafeStore, then choose a new master password.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it; error = null },
                    label = { Text("Recovery key") },
                    placeholder = { Text("XXXX-XXXX-XXXX-…") },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                PasswordField(pw, { pw = it }, "New password", imeAction = ImeAction.Next)
                PasswordField(pw2, { pw2 = it }, "Confirm new password")
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        val ok = vault.recoverWithKey(code, pw.toCharArray())
                        busy = false
                        if (ok) onDismiss() else error = "That recovery key is not correct"
                    }
                },
                enabled = !busy && code.isNotBlank() && pw.length >= 6 && pw == pw2,
                shape = RoundedCornerShape(14.dp),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text("Reset & unlock")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

/** Asks users of older versions (no recovery key yet) to make one. */
@Composable
fun RecoverySetupPrompt(onLater: () -> Unit, onSetUp: () -> Unit) {
    AlertDialog(
        onDismissRequest = onLater,
        icon = { Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Set up a recovery key") },
        text = {
            Text(
                "A recovery key lets you get back into your vault if you forget your master password. " +
                    "It takes a few seconds — you only need to write it down.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = { Button(onClick = onSetUp, shape = RoundedCornerShape(14.dp)) { Text("Set up now") } },
        dismissButton = { TextButton(onClick = onLater) { Text("Later") } },
    )
}
