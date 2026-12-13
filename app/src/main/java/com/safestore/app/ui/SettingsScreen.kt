@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.safestore.app.data.*
import com.safestore.app.reminders.Reminders
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun SettingsScreen(vault: Vault, onBack: (() -> Unit)?) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val bioHardware = remember { canUseBiometric(context) }

    var busy by remember { mutableStateOf<String?>(null) }
    var changePw by remember { mutableStateOf(false) }
    var replaceRecovery by remember { mutableStateOf(false) }

    fun makeRecoveryKey() {
        scope.launch {
            busy = "Creating recovery key…"
            val r = runCatching { vault.createRecoveryKey() }
            busy = null
            r.onSuccess { vault.pendingRecoveryKey = it }.onFailure { snackbar.showSnackbar("Could not create a recovery key") }
        }
    }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var remindersOn by remember { mutableStateOf(Reminders.isEnabled(context) && Reminders.hasPermission(context)) }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            Reminders.setEnabled(context, true)
            remindersOn = true
        } else {
            scope.launch { snackbar.showSnackbar("Allow notifications for SafeStore in your phone's Settings") }
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            busy = "Creating encrypted backup…"
            val r = runCatching { vault.exportBackup(uri) }
            busy = null
            snackbar.showSnackbar(if (r.isSuccess) "Backup saved" else "Backup failed: ${r.exceptionOrNull()?.message}")
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        restoreUri = uri
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Settings", style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GroupTitle("Security")
            Group {
                SettingRow(
                    Icons.Rounded.Fingerprint, "Fingerprint unlock",
                    if (bioHardware) "Unlock with your enrolled fingerprint or face" else "No strong biometric set up on this phone",
                    trailing = {
                        Switch(
                            checked = vault.biometricEnabled,
                            enabled = bioHardware,
                            onCheckedChange = { on ->
                                if (!on) {
                                    vault.disableBiometric()
                                } else {
                                    val cipher = vault.bioEncryptCipher()
                                    if (cipher == null || activity == null) {
                                        scope.launch { snackbar.showSnackbar("Fingerprint unlock is not available") }
                                    } else {
                                        showBiometricPrompt(activity, "Confirm to enable", cipher,
                                            onSuccess = { c -> scope.launch { vault.enableBiometric(c) } },
                                            onError = { msg -> scope.launch { snackbar.showSnackbar(msg) } })
                                    }
                                }
                            },
                        )
                    },
                )
                SettingRow(Icons.Rounded.Key, "Change master password", "Documents stay as they are; only the lock changes") {
                    changePw = true
                }
                SettingRow(
                    Icons.Rounded.Key, "Recovery key",
                    if (vault.hasRecoveryKey) "Set up. Tap to make a new one if you've lost it"
                    else "Not set up — tap to create one, in case you forget your password",
                ) {
                    if (vault.hasRecoveryKey) replaceRecovery = true else makeRecoveryKey()
                }
                SettingRow(Icons.Rounded.Timer, "Auto-lock", "Locks the moment you leave the app")
                SettingRow(Icons.Rounded.VisibilityOff, "Screen privacy", "Screenshots and recent-apps previews are blocked")
            }

            GroupTitle("Scanning")
            Group {
                SettingRow(
                    Icons.Rounded.AutoFixHigh, "Auto-enhance scans",
                    "Photos taken in SafeStore get whiter paper, darker text and no shadows. ID cards and coloured pages keep their colours.",
                    trailing = {
                        Switch(checked = vault.autoEnhance, onCheckedChange = { vault.changeAutoEnhance(it) })
                    },
                )
            }

            GroupTitle("Reminders")
            Group {
                SettingRow(
                    Icons.Rounded.NotificationsActive, "Expiry reminders",
                    "At 9 AM: 30, 7 and 1 day before, on the day, and the day after. Notifications show only the folder and date, never the title.",
                    trailing = {
                        Switch(
                            checked = remindersOn,
                            onCheckedChange = { on ->
                                if (!on) {
                                    Reminders.setEnabled(context, false)
                                    remindersOn = false
                                } else if (Reminders.hasPermission(context)) {
                                    Reminders.setEnabled(context, true)
                                    remindersOn = true
                                } else if (Build.VERSION.SDK_INT >= 33) {
                                    vault.suspendAutoLock = true
                                    notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                        )
                    },
                )
                SettingRow(
                    Icons.Rounded.IosShare, "Share to SafeStore",
                    "In WhatsApp, Gmail, Gallery or Files, tap Share → SafeStore to save a file straight into the vault",
                )
            }

            GroupTitle("Backup")
            Group {
                SettingRow(Icons.Rounded.CloudUpload, "Create backup", "Documents + passwords in one encrypted .zip — save it to Google Drive or a pen drive") {
                    vault.suspendAutoLock = true
                    backupLauncher.launch("SafeStore-backup-${LocalDate.now()}.zip")
                }
                SettingRow(Icons.Rounded.CloudDownload, "Restore from backup", "Adds documents from a backup into this vault") {
                    vault.suspendAutoLock = true
                    restoreLauncher.launch(arrayOf("*/*"))
                }
            }
            Text(
                "A backup opens with the master password that was in use when it was made, or with your recovery key. " +
                    "Fingerprint settings are not included — turn it on again after restoring on a new phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )

            GroupTitle("Storage")
            Group {
                SettingRow(
                    Icons.Rounded.Storage,
                    "${plural(vault.data.docs.size, "document")} · ${plural(vault.data.passwords.size, "password")}",
                    "${formatSize(vault.totalBytes)} encrypted with AES-256",
                )
            }
        }
    }

    busy?.let { BusyDialog(it) }

    if (changePw) ChangePasswordDialog(
        allowForgot = vault.unlockedWithBiometric,
        onDismiss = { changePw = false },
    ) { old, new ->
        changePw = false
        scope.launch {
            busy = "Updating password…"
            val ok = if (old == null) vault.resetPasswordAfterBiometric(new.toCharArray())
            else vault.changePassword(old.toCharArray(), new.toCharArray())
            busy = null
            snackbar.showSnackbar(if (ok) "Password changed" else "Current password is incorrect")
        }
    }

    if (replaceRecovery) AlertDialog(
        onDismissRequest = { replaceRecovery = false },
        title = { Text("Make a new recovery key?") },
        text = { Text("Your old recovery key will stop working. Write the new one down and keep it safe.") },
        confirmButton = { TextButton(onClick = { replaceRecovery = false; makeRecoveryKey() }) { Text("Make new key") } },
        dismissButton = { TextButton(onClick = { replaceRecovery = false }) { Text("Cancel") } },
    )

    restoreUri?.let { uri ->
        PasswordPromptDialog(
            title = "Open backup",
            message = "Enter the master password that was in use when this backup was made, " +
                "or your recovery key (works for backups made with this version or later).",
            onDismiss = { restoreUri = null },
        ) { pw ->
            restoreUri = null
            scope.launch {
                busy = "Restoring…"
                val r = runCatching { vault.restoreBackup(uri, pw.toCharArray()) }
                busy = null
                val msg = r.fold(
                    onSuccess = { n -> if (n == 0) "Nothing new — everything is already in your vault" else "Restored ${plural(n, "item")}" },
                    onFailure = { e -> e.message ?: "Restore failed" },
                )
                snackbar.showSnackbar(msg)
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp),
    )
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(content = content)
    }
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { IconBadge(icon, MaterialTheme.colorScheme.primary, 40.dp) },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
private fun ChangePasswordDialog(allowForgot: Boolean, onDismiss: () -> Unit, onConfirm: (String?, String) -> Unit) {
    var forgot by remember { mutableStateOf(false) }
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val problem = when {
        new.isNotEmpty() && new.length < 6 -> "Use at least 6 characters"
        confirm.isNotEmpty() && new != confirm -> "Passwords don't match"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Change master password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (forgot) {
                    Text(
                        "You unlocked with your fingerprint, so you can set a new password without the old one.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    PasswordField(old, { old = it }, "Current password", imeAction = ImeAction.Next)
                    if (allowForgot) TextButton(onClick = { forgot = true }) { Text("Forgot current password?") }
                }
                PasswordField(new, { new = it }, "New password", imeAction = ImeAction.Next)
                PasswordField(confirm, { confirm = it }, "Confirm new password")
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(if (forgot) null else old, new) },
                enabled = (forgot || old.isNotEmpty()) && new.length >= 6 && new == confirm,
            ) { Text("Change") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PasswordPromptDialog(title: String, message: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
                PasswordField(pw, { pw = it }, "Password", onDone = { if (pw.isNotEmpty()) onConfirm(pw) })
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(pw) }, enabled = pw.isNotEmpty()) { Text("Restore") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
