@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.safestore.app.data.*
import kotlinx.coroutines.launch

@Composable
fun FolderScreen(
    vault: Vault,
    folderId: String,
    onBack: () -> Unit,
    onOpenDoc: (String) -> Unit,
    onAdd: (String) -> Unit,
    onEditFolder: (VaultFolder) -> Unit,
) {
    val folder = vault.data.folders.find { it.id == folderId }
    if (folder == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val scope = rememberCoroutineScope()
    val docs = remember(vault.data, folderId) {
        val inFolder = vault.data.docs.filter { it.folderId == folderId }
        if (inFolder.any { it.order != null }) {
            // Arranged by dragging; documents added since then come first (newest on top).
            inFolder.sortedWith(compareBy<VaultDoc> { it.order ?: -it.addedAt }.thenByDescending { it.addedAt })
        } else {
            inFolder.sortedWith(compareByDescending<VaultDoc> { it.favorite }.thenByDescending { it.addedAt })
        }
    }
    // Local copy that moves live while dragging; saved when the finger lifts.
    val arranged = remember(docs) { mutableStateListOf<VaultDoc>().apply { addAll(docs) } }
    fun moveDoc(a: Any, b: Any) {
        val from = arranged.indexOfFirst { it.id == a }
        val to = arranged.indexOfFirst { it.id == b }
        if (from >= 0 && to >= 0) arranged.add(to, arranged.removeAt(from))
    }
    fun saveOrder() {
        val ids = arranged.map { it.id }
        if (ids != docs.map { it.id }) scope.launch { vault.reorderDocs(ids) }
    }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val isDocKey: (Any) -> Boolean = { k -> arranged.any { it.id == k } }
    val gridReorder = rememberGridReorder(gridState, isDocKey, ::moveDoc, ::saveOrder)
    val listReorder = rememberListReorder(listState, vertical = true, isItem = isDocKey, onMove = ::moveDoc, onDrop = ::saveOrder)
    var menu by remember { mutableStateOf(false) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(FolderIcons.get(folder.icon), Color(folder.color), 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(folder.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                plural(docs.size, "document"), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { grid = !grid }) {
                        Icon(if (grid) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView, "Change view")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Edit folder") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                onClick = { menu = false; onEditFolder(folder) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete folder") },
                                leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                                onClick = { menu = false; confirmDelete = true },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onAdd(folderId) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Icon(Icons.Rounded.Add, "Add document") }
        },
    ) { pad ->
        if (docs.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize()) {
                EmptyState(
                    FolderIcons.get(folder.icon), "No documents yet",
                    "Tap + to scan with the camera or pick photos and PDFs from your phone.",
                )
            }
        } else if (grid) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = pad.calculateTopPadding() + 4.dp,
                    bottom = pad.calculateBottomPadding() + 96.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(arranged.size, key = { arranged[it].id }) { i ->
                    val doc = arranged[i]
                    Box(
                        (if (gridReorder.isDragging(doc.id)) Modifier else Modifier.animateItem())
                            .reorderable(gridReorder, doc.id, enabled = arranged.size > 1)
                    ) { DocGridCard(vault, doc) { onOpenDoc(doc.id) } }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = pad.calculateTopPadding() + 4.dp,
                    bottom = pad.calculateBottomPadding() + 96.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(arranged, key = { it.id }) { doc ->
                    Box(
                        (if (listReorder.isDragging(doc.id)) Modifier else Modifier.animateItem())
                            .reorderable(listReorder, doc.id, enabled = arranged.size > 1)
                    ) { DocCard(vault, doc, folder, showFolder = false) { onOpenDoc(doc.id) } }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Rounded.Delete, null) },
            title = { Text("Delete “${folder.name}”?") },
            text = {
                Text(
                    if (docs.isEmpty()) "This folder is empty."
                    else "This also permanently deletes ${plural(docs.size, "document")} inside it."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { vault.deleteFolder(folderId) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
