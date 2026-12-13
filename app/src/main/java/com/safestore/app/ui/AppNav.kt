@file:OptIn(ExperimentalLayoutApi::class)

package com.safestore.app.ui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.safestore.app.data.Vault
import com.safestore.app.data.VaultFolder
import com.safestore.app.data.daysUntil
import com.safestore.app.reminders.Reminders
import kotlinx.coroutines.launch

sealed interface Screen {
    // Tabs
    data object Home : Screen
    data object Passwords : Screen
    data object Settings : Screen

    // Detail screens
    data class Folder(val id: String) : Screen
    data class Doc(val id: String) : Screen
    data class Password(val id: String) : Screen
}

@Composable
fun AppNav(vault: Vault) {
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var showAdd by remember { mutableStateOf(false) }
    var addFolderId by remember { mutableStateOf<String?>(null) }
    var addMode by remember { mutableStateOf<String?>(null) }
    var addingPassword by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var editingFolder by remember { mutableStateOf<VaultFolder?>(null) }
    var sharedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }

    var forward by remember { mutableStateOf(true) }

    fun push(s: Screen) {
        forward = true
        stack.add(s)
    }

    // Only pops if `s` is still on top, so a screen can't accidentally pop twice.
    fun pop(s: Screen) {
        if (stack.size > 1 && stack.last() == s) {
            forward = false
            stack.removeAt(stack.lastIndex)
        }
    }

    fun selectTab(s: Screen) {
        stack.clear()
        stack.add(s)
    }

    fun openAdd(folderId: String?, mode: String?) {
        addFolderId = folderId
        addMode = mode
        showAdd = true
    }

    val top = stack.last()
    val showBar = stack.size == 1
    BackHandler(enabled = stack.size > 1) { forward = false; stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.size == 1 && top != Screen.Home) { selectTab(Screen.Home) }

    // Files shared from another app → open the "New document" window with them.
    val incoming = vault.incoming.toList()
    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) {
            sharedUris = incoming
            vault.incoming.clear()
            openAdd(null, null)
        }
    }

    // Ask for notification permission once, when the first dated document exists.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val hasDated = vault.data.docs.any { it.expiry != null }
    LaunchedEffect(hasDated) {
        if (hasDated && android.os.Build.VERSION.SDK_INT >= 33 && Reminders.shouldAskPermission(context)) {
            Reminders.markAsked(context)
            vault.suspendAutoLock = true
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val dueCount = vault.data.docs.count { d -> d.expiry?.let { daysUntil(it) <= 45 } == true }

    OverlayHost {
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.weight(1f).then(
                if (showBar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier
            )
        ) {
            AnimatedContent(
                targetState = top,
                transitionSpec = {
                    val slide = spring<IntOffset>(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
                    when {
                        initialState.isTab && targetState.isTab ->
                            (fadeIn(tween(220, delayMillis = 60)) + scaleIn(tween(260), initialScale = 0.97f)) togetherWith
                                fadeOut(tween(120))
                        forward ->
                            (slideInHorizontally(slide) { it / 3 } + fadeIn(tween(200))) togetherWith
                                (slideOutHorizontally(tween(260)) { -it / 8 } + fadeOut(tween(180)))
                        else ->
                            (slideInHorizontally(slide) { -it / 8 } + fadeIn(tween(200))) togetherWith
                                (slideOutHorizontally(tween(240)) { it / 3 } + fadeOut(tween(160)))
                    }
                },
                label = "nav",
            ) { screen ->
                when (screen) {
                    Screen.Home -> HomeScreen(
                        vault,
                        onOpenFolder = { push(Screen.Folder(it)) },
                        onOpenDoc = { push(Screen.Doc(it)) },
                        onOpenPassword = { push(Screen.Password(it)) },
                        onPasswords = { selectTab(Screen.Passwords) },
                        onAdd = { mode -> openAdd(null, mode) },
                        onAddPassword = { addingPassword = true },
                        onNewFolder = { newFolder = true },
                    )
                    Screen.Passwords -> PasswordsScreen(vault, onBack = null, onOpen = { push(Screen.Password(it)) })
                    Screen.Settings -> SettingsScreen(vault, onBack = null)
                    is Screen.Folder -> FolderScreen(
                        vault, screen.id,
                        onBack = { pop(screen) },
                        onOpenDoc = { push(Screen.Doc(it)) },
                        onAdd = { openAdd(it, null) },
                        onEditFolder = { editingFolder = it },
                    )
                    is Screen.Doc -> DocumentScreen(vault, screen.id, onBack = { pop(screen) })
                    is Screen.Password -> PasswordDetailScreen(vault, screen.id, onBack = { pop(screen) })
                }
            }
        }
        if (showBar) {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                TabItem(top == Screen.Home, Icons.Rounded.Home, "Vault", badge = dueCount) { selectTab(Screen.Home) }
                TabItem(top == Screen.Passwords, Icons.Rounded.Key, "Passwords") { selectTab(Screen.Passwords) }
                TabItem(top == Screen.Settings, Icons.Rounded.Settings, "Settings") { selectTab(Screen.Settings) }
            }
        }
    }

    if (showAdd) {
        DocumentSheet(
            vault, editing = null, initialFolderId = addFolderId,
            onDismiss = { showAdd = false; sharedUris = emptyList() },
            onSaved = { id -> showAdd = false; sharedUris = emptyList(); push(Screen.Doc(id)) },
            initialUris = sharedUris,
            autoLaunch = addMode,
        )
    }

    if (addingPassword) {
        PasswordEditSheet(vault, editing = null, onDismiss = { addingPassword = false }) { id ->
            addingPassword = false
            push(Screen.Password(id))
        }
    }

    // ---- recovery key: show a new one once; remind older vaults to make one
    vault.pendingRecoveryKey?.let { code -> RecoveryKeyDialog(code) { vault.pendingRecoveryKey = null } }
    var askRecovery by remember { mutableStateOf(!vault.hasRecoveryKey && !vault.recoveryPromptShown) }
    if (askRecovery && vault.pendingRecoveryKey == null) {
        RecoverySetupPrompt(
            onLater = { askRecovery = false; vault.recoveryPromptShown = true },
            onSetUp = {
                askRecovery = false
                vault.recoveryPromptShown = true
                scope.launch { vault.pendingRecoveryKey = vault.createRecoveryKey() }
            },
        )
    }

    if (newFolder || editingFolder != null) {
        FolderEditorDialog(
            initial = editingFolder,
            onDismiss = { newFolder = false; editingFolder = null },
            onSave = { name, icon, color ->
                val ed = editingFolder
                newFolder = false
                editingFolder = null
                scope.launch {
                    if (ed == null) vault.addFolder(name, icon, color)
                    else vault.updateFolder(ed.copy(name = name, icon = icon, color = color))
                }
            },
        )
    }
    }
}

private val Screen.isTab: Boolean
    get() = this == Screen.Home || this == Screen.Passwords || this == Screen.Settings

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = {
            if (badge > 0) {
                BadgedBox(badge = { Badge { Text("$badge") } }) { Icon(icon, null) }
            } else {
                Icon(icon, null)
            }
        },
        label = { Text(label) },
        colors = NavigationBarItemDefaults.colors(
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedTextColor = MaterialTheme.colorScheme.primary,
        ),
    )
}
