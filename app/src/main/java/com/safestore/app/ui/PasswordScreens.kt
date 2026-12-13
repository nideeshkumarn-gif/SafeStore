@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.safestore.app.data.*
import com.safestore.app.ui.theme.Amber
import kotlinx.coroutines.launch
import java.util.UUID

// ---------------------------------------------------------------- helpers

fun categoryIcon(key: String): ImageVector = when (key) {
    "login" -> Icons.Rounded.Language
    "email" -> Icons.Rounded.Email
    "bank" -> Icons.Rounded.AccountBalance
    "app" -> Icons.Rounded.Apps
    "wifi" -> Icons.Rounded.Wifi
    else -> Icons.Rounded.Key
}

fun categoryColor(key: String): Color = Color(
    when (key) {
        "login" -> 0xFF5B8DEF
        "email" -> 0xFFEF6F7A
        "bank" -> 0xFF3FB8D9
        "app" -> 0xFF9B7BEA
        "wifi" -> 0xFF4CC9A6
        else -> 0xFFC9A26B
    }
)

@Composable
fun strengthColor(s: Strength): Color = when (s) {
    Strength.WEAK -> MaterialTheme.colorScheme.error
    Strength.FAIR -> Amber
    Strength.GOOD -> Color(0xFF7AA95C)
    Strength.STRONG -> Color(0xFF4CC9A6)
}

/** Copies text; passwords are marked sensitive (hidden in Android's clipboard preview) and cleared after 45 s. */
object SecureClipboard {
    private val handler = Handler(Looper.getMainLooper())
    private var token = 0

    fun copy(context: Context, label: String, text: String, sensitive: Boolean) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        cm.setPrimaryClip(clip)
        val mine = ++token
        if (sensitive) {
            handler.postDelayed({
                if (mine == token) runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip()
                    else cm.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }, 45_000)
        }
    }
}

fun openWebsite(context: Context, vault: Vault, url: String): Boolean {
    val full = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
    return try {
        vault.suspendAutoLock = true
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(full)))
        true
    } catch (e: ActivityNotFoundException) {
        vault.suspendAutoLock = false
        false
    }
}

// ---------------------------------------------------------------- home card

@Composable
fun PasswordsHomeCard(vault: Vault, onClick: () -> Unit) {
    val list = vault.data.passwords
    val reuse = remember(list) { reuseCounts(list) }
    val weak = remember(list) { list.count { passwordStrength(it.password) == Strength.WEAK } }
    val reused = remember(list) { list.count { (reuse[it.password] ?: 0) > 1 } }
    val c = MaterialTheme.colorScheme.primary
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = press,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().pressScale(press),
    ) {
        Row(
            Modifier.background(
                androidx.compose.ui.graphics.Brush.linearGradient(listOf(c.copy(alpha = 0.20f), c.copy(alpha = 0.03f)))
            ).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(Icons.Rounded.Key, c, 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Passwords", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (list.isEmpty()) "Logins, PINs, Wi-Fi — all in one place"
                    else plural(list.size, "password") + " saved",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (weak + reused > 0) {
                    Spacer(Modifier.height(6.dp))
                    Pill(
                        listOfNotNull(
                            if (weak > 0) "$weak weak" else null,
                            if (reused > 0) "$reused reused" else null,
                        ).joinToString(" · "),
                        Amber, Icons.Rounded.Warning,
                    )
                }
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun PasswordRow(entry: PasswordEntry, onClick: () -> Unit, onCopy: () -> Unit) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = press,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().pressScale(press),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(categoryIcon(entry.category), categoryColor(entry.category), 44.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    entry.username.ifBlank { categoryName(entry.category) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onCopy, enabled = entry.password.isNotEmpty()) {
                Icon(Icons.Rounded.ContentCopy, "Copy password")
            }
        }
    }
}

// ---------------------------------------------------------------- list screen

@Composable
fun PasswordsScreen(vault: Vault, onBack: (() -> Unit)?, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val all = vault.data.passwords
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }

    val reuse = remember(all) { reuseCounts(all) }
    val weak = remember(all) { all.count { passwordStrength(it.password) == Strength.WEAK } }
    val reused = remember(all) { all.count { (reuse[it.password] ?: 0) > 1 } }
    val presentCats = remember(all) { PasswordCategories.filter { c -> all.any { it.category == c.first } } }
    val shown = remember(all, query, filter) {
        val q = query.trim()
        all.filter { e ->
            (filter == null || e.category == filter) &&
                (q.isEmpty() || e.title.contains(q, true) || e.username.contains(q, true) ||
                    e.url.contains(q, true) || e.note.contains(q, true))
        }.sortedBy { it.title.lowercase() }
    }

    fun copy(e: PasswordEntry) {
        SecureClipboard.copy(context, e.title, e.password, sensitive = true)
        scope.launch { snackbar.showSnackbar("Password copied · clipboard clears in 45 s") }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Passwords", style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Rounded.Add, null) },
                text = { Text("Add password") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
            )
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = pad.calculateTopPadding() + 4.dp,
                bottom = pad.calculateBottomPadding() + 100.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search name, username, website…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            }
            if (weak + reused > 0) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = Amber.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.HealthAndSafety, null, tint = Amber)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "Password health: " + listOfNotNull(
                                    if (weak > 0) "$weak weak" else null,
                                    if (reused > 0) "$reused reused" else null,
                                ).joinToString(", ") + ". Open an entry to update it.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (presentCats.size > 1) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All") }) }
                        items(presentCats) { (key, name) ->
                            FilterChip(
                                selected = filter == key,
                                onClick = { filter = if (filter == key) null else key },
                                label = { Text(name) },
                                leadingIcon = { Icon(categoryIcon(key), null, Modifier.size(18.dp), tint = categoryColor(key)) },
                            )
                        }
                    }
                }
            }
            if (shown.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Rounded.Key,
                        if (all.isEmpty()) "No passwords yet" else "Nothing found",
                        if (all.isEmpty()) "Save logins, PINs and Wi-Fi passwords. They're encrypted with your documents."
                        else "Try another word or filter.",
                    )
                }
            }
            items(shown, key = { it.id }) { e ->
                Box(Modifier.animateItem()) { PasswordRow(e, onClick = { onOpen(e.id) }, onCopy = { copy(e) }) }
            }
        }
    }

    if (adding) {
        PasswordEditSheet(vault, editing = null, onDismiss = { adding = false }) { id ->
            adding = false
            onOpen(id)
        }
    }
}

// ---------------------------------------------------------------- detail screen

@Composable
fun PasswordDetailScreen(vault: Vault, id: String, onBack: () -> Unit) {
    val entry = vault.data.passwords.find { it.id == id }
    if (entry == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var reveal by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val strength = remember(entry.password) { passwordStrength(entry.password) }
    val usedElsewhere = remember(vault.data.passwords, entry) {
        vault.data.passwords.count { it.id != entry.id && it.password.isNotEmpty() && it.password == entry.password }
    }

    fun copy(label: String, text: String, sensitive: Boolean) {
        SecureClipboard.copy(context, label, text, sensitive)
        scope.launch {
            snackbar.showSnackbar(if (sensitive) "$label copied · clipboard clears in 45 s" else "$label copied")
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Edit, "Edit") }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, "Delete") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(categoryIcon(entry.category), categoryColor(entry.category), 52.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(entry.title, style = MaterialTheme.typography.titleLarge)
                            Text(
                                categoryName(entry.category) + " · updated " + formatTimestamp(entry.updatedAt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (entry.password.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Pill(strength.label, strengthColor(strength), Icons.Rounded.Shield)
                            if (usedElsewhere > 0) {
                                Pill("Also used in $usedElsewhere other", Amber, Icons.Rounded.Warning)
                            }
                        }
                    }
                }
            }

            if (entry.username.isNotBlank()) {
                FieldCard("Username / ID", entry.username) {
                    IconButton(onClick = { copy("Username", entry.username, false) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                }
            }
            if (entry.password.isNotEmpty()) {
                FieldCard(
                    "Password",
                    if (reveal) entry.password else "•".repeat(entry.password.length.coerceAtMost(14)),
                    monospace = reveal,
                ) {
                    IconButton(onClick = { reveal = !reveal }) {
                        Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show")
                    }
                    IconButton(onClick = { copy("Password", entry.password, true) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                }
            }
            if (entry.url.isNotBlank()) {
                FieldCard("Website", entry.url) {
                    IconButton(onClick = {
                        if (!openWebsite(context, vault, entry.url)) scope.launch { snackbar.showSnackbar("No browser found") }
                    }) { Icon(Icons.Rounded.OpenInNew, "Open") }
                }
            }
            if (entry.note.isNotBlank()) {
                FieldCard("Note", entry.note) {}
            }
        }
    }

    if (editing) {
        PasswordEditSheet(vault, editing = entry, onDismiss = { editing = false }) { editing = false }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Rounded.Delete, null) },
            title = { Text("Delete “${entry.title}”?") },
            text = { Text("This password will be permanently removed from the vault.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { vault.deletePassword(entry.id) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FieldCard(label: String, value: String, monospace: Boolean = false, actions: @Composable RowScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                Text(
                    value,
                    style = MaterialTheme.typography.bodyLarge.let { if (monospace) it.copy(fontFamily = FontFamily.Monospace) else it },
                )
            }
            actions()
        }
    }
}

// ---------------------------------------------------------------- add / edit

@Composable
fun PasswordEditSheet(vault: Vault, editing: PasswordEntry?, onDismiss: () -> Unit, onSaved: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(editing?.title ?: "") }
    var category by remember { mutableStateOf(editing?.category ?: "login") }
    var username by remember { mutableStateOf(editing?.username ?: "") }
    var password by remember { mutableStateOf(editing?.password ?: "") }
    var url by remember { mutableStateOf(editing?.url ?: "") }
    var note by remember { mutableStateOf(editing?.note ?: "") }
    var visible by remember { mutableStateOf(editing == null) }
    var generator by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val strength = passwordStrength(password)
    val reusedIn = remember(password, vault.data.passwords) {
        vault.data.passwords.filter { it.id != editing?.id && password.isNotEmpty() && it.password == password }.map { it.title }
    }

    FullScreenSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeader(if (editing == null) "New password" else "Edit password") { onDismiss() }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(PasswordCategories) { (key, name) ->
                    FilterChip(
                        selected = category == key,
                        onClick = { category = key },
                        label = { Text(name) },
                        leadingIcon = { Icon(categoryIcon(key), null, Modifier.size(18.dp), tint = categoryColor(key)) },
                    )
                }
            }

            OutlinedTextField(
                value = title, onValueChange = { title = it.take(60) },
                label = { Text("Name, e.g. SBI Net Banking") }, singleLine = true,
                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            )
            val suggestions = PasswordTitleSuggestions[category].orEmpty()
            if (suggestions.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(suggestions) { s -> SuggestionChip(onClick = { title = s }, label = { Text(s) }) }
                }
            }

            OutlinedTextField(
                value = username, onValueChange = { username = it.take(120) },
                label = { Text(if (category == "wifi") "Network name (SSID)" else "Username / email / customer ID") },
                singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = password, onValueChange = { password = it.take(128) },
                label = { Text(if (category == "app" || category == "bank") "Password / PIN" else "Password") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    Row {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Show")
                        }
                        IconButton(onClick = { generator = true }) { Icon(Icons.Rounded.AutoAwesome, "Generate") }
                    }
                },
            )
            if (password.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { strength.score },
                        color = strengthColor(strength),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    )
                    Text(
                        strength.label + if (reusedIn.isNotEmpty()) " · also used for ${reusedIn.take(2).joinToString()}" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (reusedIn.isNotEmpty()) Amber else strengthColor(strength),
                    )
                }
            }

            if (category == "login" || category == "email" || category == "bank") {
                OutlinedTextField(
                    value = url, onValueChange = { url = it.trim().take(200) },
                    label = { Text("Website (optional)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = note, onValueChange = { note = it.take(1000) },
                label = { Text("Note (security question, account no. hint…)") },
                minLines = 2, maxLines = 5,
                shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = {
                    scope.launch {
                        saving = true
                        val entry = PasswordEntry(
                            id = editing?.id ?: UUID.randomUUID().toString(),
                            title = title.trim(), username = username.trim(), password = password,
                            url = url.trim(), note = note.trim(), category = category, updatedAt = 0,
                        )
                        vault.savePassword(entry)
                        saving = false
                        onSaved(entry.id)
                    }
                },
                enabled = !saving && title.isNotBlank() && (password.isNotEmpty() || username.isNotBlank()),
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Rounded.Lock, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (editing == null) "Encrypt & save" else "Save changes")
            }
        }
    }

    if (generator) {
        GeneratorDialog(onDismiss = { generator = false }) {
            password = it
            visible = true
            generator = false
        }
    }
}

@Composable
private fun GeneratorDialog(onDismiss: () -> Unit, onUse: (String) -> Unit) {
    var length by remember { mutableFloatStateOf(16f) }
    var upper by remember { mutableStateOf(true) }
    var digits by remember { mutableStateOf(true) }
    var symbols by remember { mutableStateOf(true) }
    var value by remember { mutableStateOf("") }
    fun regenerate() {
        value = PasswordGenerator.generate(length.toInt(), upper, digits, symbols)
    }
    LaunchedEffect(length.toInt(), upper, digits, symbols) { regenerate() }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.AutoAwesome, null) },
        title = { Text("Generate password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            value, modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        )
                        IconButton(onClick = { regenerate() }) { Icon(Icons.Rounded.Refresh, "New") }
                    }
                }
                Text("Length: ${length.toInt()}", style = MaterialTheme.typography.labelLarge)
                Slider(value = length, onValueChange = { length = it }, valueRange = 8f..32f, steps = 23)
                ToggleRow("A–Z uppercase", upper) { upper = it }
                ToggleRow("0–9 numbers", digits) { digits = it }
                ToggleRow("!@# symbols", symbols) { symbols = it }
            }
        },
        confirmButton = { TextButton(onClick = { onUse(value) }) { Text("Use password") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
