@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.safestore.app.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DocumentScreen(vault: Vault, docId: String, onBack: () -> Unit) {
    val doc = vault.data.docs.find { it.id == docId }
    if (doc == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val folder = vault.data.folders.find { it.id == doc.folderId }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val pages by produceState<DocPages?>(null, doc.id, doc.files) {
        val p = runCatching { vault.openPages(doc) }.getOrNull()
        value = p
        awaitDispose { p?.close() }
    }

    var zoom by remember { mutableStateOf<Bitmap?>(null) }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pageEditor by remember { mutableStateOf<Pair<DocFile, Bitmap>?>(null) }
    var openingEditor by remember { mutableStateOf(false) }

    fun addPages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            adding = true
            val r = runCatching { vault.addPages(doc.id, uris) }
            adding = false
            r.exceptionOrNull()?.let { snackbar.showSnackbar(it.message ?: "Could not add page") }
        }
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { addPages(it) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) scope.launch {
            adding = true
            vault.enhanceScan(u)
            addPages(listOf(u))
        }
    }

    fun editPage(part: DocFile) {
        scope.launch {
            openingEditor = true
            val bmp = vault.loadPageForEdit(part)
            openingEditor = false
            if (bmp == null) snackbar.showSnackbar("Could not open this page for editing")
            else pageEditor = part to bmp
        }
    }

    fun share() {
        scope.launch {
            val uris = runCatching { vault.exportPlain(doc) }.getOrNull()
            if (uris.isNullOrEmpty()) {
                snackbar.showSnackbar("Could not prepare the file")
                return@launch
            }
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = doc.files.first().mime
                    putExtra(Intent.EXTRA_STREAM, uris[0])
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                }
            }
            intent.clipData = ClipData.newRawUri(doc.title, uris[0]).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            vault.suspendAutoLock = true
            context.startActivity(Intent.createChooser(intent, "Share “${doc.title}”"))
        }
    }

    fun openExternal(part: DocFile) {
        scope.launch {
            val uri = runCatching { vault.exportPlain(doc, part) }.getOrNull()?.firstOrNull() ?: return@launch
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, part.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                vault.suspendAutoLock = true
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                vault.suspendAutoLock = false
                snackbar.showSnackbar("No app on this phone can open this file type")
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = {
                        scope.launch { vault.updateDoc(doc.id) { it.copy(favorite = !it.favorite) } }
                    }) {
                        Icon(
                            if (doc.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            "Quick access",
                            tint = if (doc.favorite) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    BarAction(Icons.Rounded.Share, "Share") { share() }
                    BarAction(Icons.Rounded.Edit, "Edit") { editing = true }
                    Box {
                        BarAction(Icons.Rounded.AddPhotoAlternate, "Add page") { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Take photo") },
                                leadingIcon = { Icon(Icons.Rounded.CameraAlt, null) },
                                onClick = {
                                    menu = false
                                    val u = vault.newCameraUri()
                                    cameraUri = u
                                    vault.suspendAutoLock = true
                                    takePhoto.launch(u)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Choose file") },
                                leadingIcon = { Icon(Icons.Rounded.AttachFile, null) },
                                onClick = {
                                    menu = false
                                    vault.suspendAutoLock = true
                                    pickFiles.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                    BarAction(Icons.Rounded.SwapHoriz, "Move") { moving = true }
                    BarAction(Icons.Rounded.Delete, "Delete", tint = MaterialTheme.colorScheme.error) { confirmDelete = true }
                }
            }
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = pad.calculateTopPadding() + 4.dp,
                bottom = pad.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { InfoCard(doc, folder) }
            val items = pages?.items
            if (items != null && doc.files.size > 1 && !adding) {
                item(key = "arrange") {
                    ArrangePages(doc, items) { ids -> scope.launch { vault.reorderPages(doc.id, ids) } }
                }
            }
            if (items == null || adding) {
                item {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
            if (items != null) {
                itemsIndexed(items) { i, item ->
                    Column {
                        if (items.size > 1) {
                            Text(
                                "Page ${i + 1} of ${items.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                            )
                        }
                        PageView(item, onZoom = { zoom = it }, onOpen = { openExternal(it) }, onEdit = { editPage(it) })
                    }
                }
            }
        }
    }

    zoom?.let { ZoomDialog(it) { zoom = null } }

    pageEditor?.let { (part, bmp) ->
        ImageEditorDialog(
            source = bmp,
            onCancel = { pageEditor = null },
            onDone = { out ->
                pageEditor = null
                if (out !== bmp) {
                    scope.launch {
                        adding = true
                        val r = runCatching { vault.replaceImagePage(doc.id, part, out) }
                        adding = false
                        if (r.isFailure) snackbar.showSnackbar("Could not save the edit")
                    }
                }
            },
        )
    }
    if (openingEditor) BusyDialog("Opening page…")

    if (editing) {
        DocumentSheet(vault, editing = doc, initialFolderId = doc.folderId,
            onDismiss = { editing = false }, onSaved = { editing = false })
    }

    if (moving) {
        FolderPickerDialog(vault.data.folders, current = doc.folderId, onDismiss = { moving = false }) { target ->
            moving = false
            scope.launch { vault.updateDoc(doc.id) { it.copy(folderId = target) } }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Rounded.Delete, null) },
            title = { Text("Delete this document?") },
            text = { Text("“${doc.title}” and all its pages will be permanently removed from the vault.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { vault.deleteDoc(doc.id) }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BarAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = Color.Unspecified, onClick: () -> Unit) {
    val c = if (tint == Color.Unspecified) MaterialTheme.colorScheme.onSurface else tint
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = c)
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = c)
    }
}

@Composable
private fun InfoCard(doc: VaultDoc, folder: VaultFolder?) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (folder != null) {
                    Pill(folder.name, Color(folder.color), FolderIcons.get(folder.icon))
                    Spacer(Modifier.width(8.dp))
                }
                ExpiryPill(doc)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Added ${formatTimestamp(doc.addedAt)} · ${plural(doc.files.size, "page")} · " +
                    formatSize(doc.files.sumOf { it.size }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (doc.expiry != null) {
                Text(
                    "${expiryLabel(doc.folderId)}: ${formatDay(doc.expiry)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (doc.note.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(doc.note, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun PageView(item: PageItem, onZoom: (Bitmap) -> Unit, onOpen: (DocFile) -> Unit, onEdit: (DocFile) -> Unit) {
    when (item) {
        is PageItem.ImagePage -> {
            val image = remember(item) { item.bitmap.asImageBitmap() }
            Box {
                Image(
                    image, null,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onZoom(item.bitmap) },
                    contentScale = ContentScale.FillWidth,
                )
                Row(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.55f)).clickable { onEdit(item.file) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.CropRotate, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit · enhance", style = MaterialTheme.typography.labelMedium, color = Color.White)
                }
            }
        }
        is PageItem.PdfPage -> {
            val bmp by produceState<Bitmap?>(null, item) {
                value = withContext(Dispatchers.IO) { item.source.render(item.index, 1440) }
            }
            Box(
                Modifier.fillMaxWidth().aspectRatio(item.source.ratios[item.index].coerceIn(0.2f, 5f))
                    .clip(RoundedCornerShape(12.dp)).background(Color.White)
                    .clickable(enabled = bmp != null) { bmp?.let(onZoom) },
                contentAlignment = Alignment.Center,
            ) {
                val b = bmp
                if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize())
                else CircularProgressIndicator(Modifier.size(28.dp))
            }
        }
        is PageItem.OtherPage -> {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(mimeIcon(item.file.mime), MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (item.broken) "This page could not be decrypted" else formatSize(item.file.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.broken) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!item.broken) TextButton(onClick = { onOpen(item.file) }) { Text("Open") }
                }
            }
        }
    }
}

@Composable
fun FolderPickerDialog(
    folders: List<VaultFolder>,
    current: String?,
    onDismiss: () -> Unit,
    title: String = "Move to folder",
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                folders.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = f.id != current) { onPick(f.id) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconBadge(FolderIcons.get(f.icon), Color(f.color), 36.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(f.name, modifier = Modifier.weight(1f))
                        if (f.id == current) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A row of small page thumbnails. Hold one and drag it to change the page order. */
@Composable
private fun ArrangePages(doc: VaultDoc, items: List<PageItem>, onSave: (List<String>) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val order = remember(doc.files) { mutableStateListOf<DocFile>().apply { addAll(doc.files) } }
    val listState = rememberLazyListState()
    val reorder = rememberListReorder(
        state = listState,
        vertical = false,
        isItem = { it is String && it.startsWith("f:") },
        onMove = { a, b ->
            val from = order.indexOfFirst { "f:${it.id}" == a }
            val to = order.indexOfFirst { "f:${it.id}" == b }
            if (from >= 0 && to >= 0) order.add(to, order.removeAt(from))
        },
        onDrop = { onSave(order.map { it.id }) },
    )
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Page order", style = MaterialTheme.typography.titleSmall)
            Text(
                "Hold a page and drag it to rearrange",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            LazyRow(
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                itemsIndexed(order, key = { _, f -> "f:${f.id}" }) { i, f ->
                    val key = "f:${f.id}"
                    Box(
                        (if (reorder.isDragging(key)) Modifier else Modifier.animateItem())
                            .reorderable(reorder, key)
                    ) {
                        PageThumb(items.firstOrNull { it.file.id == f.id }, i + 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun PageThumb(item: PageItem?, number: Int) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.width(72.dp).height(96.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceVariant)) {
        when (item) {
            is PageItem.ImagePage -> Image(
                item.bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
            is PageItem.PdfPage -> {
                val bmp by produceState<Bitmap?>(null, item) {
                    value = withContext(Dispatchers.IO) { runCatching { item.source.render(item.index, 200) }.getOrNull() }
                }
                bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    ?: Icon(Icons.Rounded.PictureAsPdf, null, tint = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
            }
            else -> Icon(Icons.Rounded.Description, null, tint = cs.onSurfaceVariant, modifier = Modifier.align(Alignment.Center))
        }
        Text(
            "$number",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}
