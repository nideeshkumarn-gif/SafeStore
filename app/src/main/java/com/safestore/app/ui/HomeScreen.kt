@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.safestore.app.data.*
import com.safestore.app.ui.theme.Amber
import java.time.LocalTime

@Composable
fun HomeScreen(
    vault: Vault,
    onOpenFolder: (String) -> Unit,
    onOpenDoc: (String) -> Unit,
    onOpenPassword: (String) -> Unit,
    onPasswords: () -> Unit,
    onAdd: (String?) -> Unit,      // null = open form, "camera" or "files" = start right away
    onAddPassword: () -> Unit,
    onNewFolder: () -> Unit,
) {
    val data = vault.data
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val greeting = remember {
        when (LocalTime.now().hour) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
    }
    val folderById = remember(data) { data.folders.associateBy { it.id } }
    val counts = remember(data) { data.docs.groupingBy { it.folderId }.eachCount() }
    val attention = remember(data) {
        data.docs.filter { d -> d.expiry?.let { daysUntil(it) <= 45 } == true }.sortedBy { it.expiry }
    }
    val starred = remember(data) { data.docs.filter { it.favorite } }
    val recent = remember(data) { data.docs.sortedByDescending { it.addedAt }.take(8) }
    val results = remember(data, query) {
        val q = query.trim()
        if (q.isEmpty()) emptyList() else data.docs.filter { d ->
            d.title.contains(q, true) || d.note.contains(q, true) ||
                (folderById[d.folderId]?.name?.contains(q, true) == true) ||
                d.files.any { it.name.contains(q, true) }
        }.sortedByDescending { it.addedAt }
    }
    val pwResults = remember(data, query) {
        val q = query.trim()
        if (q.isEmpty()) emptyList() else data.passwords.filter {
            it.title.contains(q, true) || it.username.contains(q, true) || it.url.contains(q, true)
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp,
                top = pad.calculateTopPadding() + 12.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---------- header
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            greeting, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("Your vault", style = MaterialTheme.typography.headlineMedium)
                    }
                    FilledTonalIconButton(onClick = { vault.lock() }) { Icon(Icons.Rounded.Lock, "Lock now") }
                }
            }
            // ---------- summary
            item(span = { GridItemSpan(maxLineSpan) }) {
                SummaryCard(data.docs.size, data.passwords.size, attention.size, onPasswords)
            }
            // ---------- search
            item(span = { GridItemSpan(maxLineSpan) }) {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search documents & passwords") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            }

            if (query.isNotBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeader("Results (${results.size + pwResults.size})")
                }
                items(pwResults, key = { "pw-" + it.id }, span = { GridItemSpan(maxLineSpan) }) { e ->
                    PasswordRow(e, onClick = { onOpenPassword(e.id) }, onCopy = {
                        SecureClipboard.copy(context, e.title, e.password, sensitive = true)
                    })
                }
                items(results, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { doc ->
                    DocCard(vault, doc, folderById[doc.folderId], showFolder = true) { onOpenDoc(doc.id) }
                }
                if (results.isEmpty() && pwResults.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        EmptyState(Icons.Rounded.SearchOff, "Nothing found", "Try another word, or check the spelling.")
                    }
                }
            } else {
                // ---------- quick actions
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        QuickAction(Icons.Rounded.DocumentScanner, "Scan") { onAdd("camera") }
                        QuickAction(Icons.Rounded.UploadFile, "Upload") { onAdd("files") }
                        QuickAction(Icons.Rounded.Key, "Password") { onAddPassword() }
                    }
                }

                if (attention.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("Needs attention") }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(attention, key = { it.id }) { doc ->
                                AttentionCard(doc, folderById[doc.folderId]) { onOpenDoc(doc.id) }
                            }
                        }
                    }
                }
                if (starred.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("Starred") }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(starred, key = { it.id }) { doc -> QuickCard(vault, doc) { onOpenDoc(doc.id) } }
                        }
                    }
                }
                if (recent.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("Recently added") }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(recent, key = { it.id }) { doc -> QuickCard(vault, doc) { onOpenDoc(doc.id) } }
                        }
                    }
                }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    SectionHeader("Folders")
                }
                items(data.folders, key = { it.id }) { folder ->
                    Box(Modifier.animateItem()) { FolderTile(folder, counts[folder.id] ?: 0) { onOpenFolder(folder.id) } }
                }
                item { NewFolderTile(onNewFolder) }
            }
        }
    }
}

@Composable
private fun SummaryCard(docs: Int, passwords: Int, due: Int, onPasswords: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(28.dp), color = cs.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.background(Brush.linearGradient(listOf(cs.primary.copy(alpha = 0.35f), cs.primaryContainer)))
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Shield, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Encrypted on this phone · AES-256",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onPrimaryContainer.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                Stat("$docs", "Documents", Modifier.weight(1f))
                Stat(
                    "$passwords", "Passwords",
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onPasswords),
                )
                Stat("$due", "Due soon", Modifier.weight(1f), highlight = due > 0)
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier = Modifier, highlight: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.padding(vertical = 2.dp)) {
        Text(
            value, style = MaterialTheme.typography.headlineMedium,
            color = if (highlight) Amber else cs.onPrimaryContainer,
        )
        Text(label, style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer.copy(alpha = 0.75f))
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        Modifier.pressScale(press, 0.92f).clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(60.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun AttentionCard(doc: VaultDoc, folder: VaultFolder?, onClick: () -> Unit) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = press,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.width(230.dp).pressScale(press),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (folder != null) IconBadge(FolderIcons.get(folder.icon), Color(folder.color), 32.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    folder?.name ?: "", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            ExpiryPill(doc)
        }
    }
}

@Composable
private fun QuickCard(vault: Vault, doc: VaultDoc, onClick: () -> Unit) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = press,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.width(140.dp).pressScale(press),
    ) {
        Column {
            DocThumb(vault, doc, Modifier.fillMaxWidth().height(100.dp).clip(RoundedCornerShape(20.dp)))
            Text(
                doc.title, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}
