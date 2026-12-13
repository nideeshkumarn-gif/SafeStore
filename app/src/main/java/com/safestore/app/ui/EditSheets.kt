@file:OptIn(ExperimentalMaterial3Api::class)

package com.safestore.app.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.safestore.app.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Add a new document (editing == null) or edit an existing one's details. */
@Composable
fun DocumentSheet(
    vault: Vault,
    editing: VaultDoc?,
    initialFolderId: String?,
    onDismiss: () -> Unit,
    onSaved: (String) -> Unit,
    initialUris: List<Uri> = emptyList(),
    autoLaunch: String? = null,
) {
    val folders = vault.data.folders
    val scope = rememberCoroutineScope()
    val isNew = editing == null

    val pending = remember { mutableStateListOf<Uri>().apply { addAll(initialUris) } }
    var title by remember {
        mutableStateOf(
            editing?.title
                ?: initialUris.firstOrNull()?.let { vault.displayName(it).substringBeforeLast('.') }
                ?: ""
        )
    }
    var folderId by remember { mutableStateOf(editing?.folderId ?: initialFolderId ?: folders.firstOrNull()?.id ?: "") }
    var expiry by remember { mutableStateOf(editing?.expiry) }
    var note by remember { mutableStateOf(editing?.note ?: "") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDate by remember { mutableStateOf(false) }
    var pickFolder by remember { mutableStateOf(false) }
    var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var editBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var editIndex by remember { mutableIntStateOf(-1) }
    var openingEditor by remember { mutableStateOf(false) }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val fresh = uris.filter { it !in pending }
        if (title.isBlank() && fresh.isNotEmpty()) title = vault.displayName(fresh.first()).substringBeforeLast('.')
        pending.addAll(fresh)
    }
    var enhancing by remember { mutableStateOf(false) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) scope.launch {
            enhancing = true
            vault.enhanceScan(u)
            enhancing = false
            pending.add(u)
        }
    }

    fun launchCamera() {
        runCatching {
            val u = vault.newCameraUri()
            cameraUri = u
            vault.suspendAutoLock = true
            takePhoto.launch(u)
        }
    }

    fun launchFiles() {
        vault.suspendAutoLock = true
        pickFiles.launch(arrayOf("*/*"))
    }

    // "Scan" / "Upload" on the home screen open the camera or file picker immediately.
    LaunchedEffect(Unit) {
        when (autoLaunch) {
            "camera" -> launchCamera()
            "files" -> launchFiles()
        }
    }

    fun startEdit(index: Int) {
        val uri = pending.getOrNull(index) ?: return
        scope.launch {
            openingEditor = true
            val bmp = vault.loadImageForEdit(uri)
            openingEditor = false
            if (bmp == null) {
                error = "Could not open this image for editing"
            } else {
                editIndex = index
                editBitmap = bmp
            }
        }
    }

    fun save() {
        scope.launch {
            saving = true
            error = null
            try {
                if (editing == null) {
                    val id = vault.createDocument(pending.toList(), folderId, title, expiry, note)
                    onSaved(id)
                } else {
                    vault.updateDoc(editing.id) {
                        it.copy(title = title.trim(), folderId = folderId, expiry = expiry, note = note.trim())
                    }
                    onSaved(editing.id)
                }
            } catch (e: Exception) {
                error = e.message ?: "Something went wrong"
            } finally {
                saving = false
            }
        }
    }

    fun close() {
        if (editing == null) vault.clearCamera()
        onDismiss()
    }

    val currentFolder = folders.find { it.id == folderId }
    val hint = when {
        isNew && pending.isEmpty() -> "Add at least one page to continue"
        title.isBlank() -> "Give the document a title to continue"
        else -> null
    }

    FullScreenSheet(onDismiss = { close() }) {
        Column(Modifier.fillMaxSize()) {
            // ---- top bar
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { close() }) { Icon(Icons.Rounded.Close, "Close") }
                Column(Modifier.weight(1f)) {
                    Text(if (isNew) "New document" else "Edit details", style = MaterialTheme.typography.titleLarge)
                    if (isNew) {
                        Text(
                            "Encrypted the moment you save",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ---- scrolling content
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (isNew) {
                    if (pending.isEmpty()) {
                        PagesEmpty(onCamera = { launchCamera() }, onFiles = { launchFiles() })
                    } else {
                        PagesStrip(
                            uris = pending.toList(),
                            onEdit = { startEdit(it) },
                            onRemove = { i -> if (i in pending.indices) pending.removeAt(i) },
                            onMove = { from, to ->
                                if (from in pending.indices && to in pending.indices) pending.add(to, pending.removeAt(from))
                            },
                            onCamera = { launchCamera() },
                            onFiles = { launchFiles() },
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        PickerField(
                            label = "Folder",
                            value = currentFolder?.name ?: "Choose a folder",
                            leading = {
                                if (currentFolder != null) {
                                    IconBadge(FolderIcons.get(currentFolder.icon), Color(currentFolder.color), 40.dp)
                                } else {
                                    IconBadge(Icons.Rounded.Folder, MaterialTheme.colorScheme.primary, 40.dp)
                                }
                            },
                            trailing = { Icon(Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            onClick = { pickFolder = true },
                        )

                        Column {
                            OutlinedTextField(
                                value = title,
                                onValueChange = { title = it.take(80) },
                                label = { Text("Title") },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val suggestions = TitleSuggestions[folderId].orEmpty()
                            if (suggestions.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(suggestions) { s ->
                                        SuggestionChip(onClick = { title = s }, label = { Text(s) })
                                    }
                                }
                            }
                        }

                        PickerField(
                            label = expiryLabel(folderId),
                            value = expiry?.let { formatDay(it) } ?: "Optional — get a reminder",
                            valueMuted = expiry == null,
                            leading = { IconBadge(Icons.Rounded.Event, MaterialTheme.colorScheme.primary, 40.dp) },
                            trailing = {
                                if (expiry != null) {
                                    IconButton(onClick = { expiry = null }) { Icon(Icons.Rounded.Close, "Clear date") }
                                } else {
                                    Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            },
                            onClick = { showDate = true },
                        )

                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it.take(1000) },
                            label = { Text("Note (policy no., hospital, shop…)") },
                            minLines = 2,
                            maxLines = 5,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            // ---- sticky save bar
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 10.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                    val message = error ?: hint
                    if (message != null) {
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    Button(
                        onClick = { save() },
                        enabled = !saving && hint == null && folderId.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        if (saving) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        } else {
                            Icon(Icons.Rounded.Lock, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (isNew) {
                                    if (pending.size > 1) "Encrypt & save ${pending.size} pages" else "Encrypt & save"
                                } else "Save changes"
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- rotate & crop editor for a picked image
    val eb = editBitmap
    if (eb != null) {
        ImageEditorDialog(
            source = eb,
            onCancel = { editBitmap = null },
            onDone = { out ->
                val idx = editIndex
                editBitmap = null
                if (out !== eb) {
                    scope.launch {
                        val newUri = runCatching { vault.saveEditedImage(out) }.getOrNull()
                        if (newUri == null) error = "Could not save the edited image"
                        else if (idx in pending.indices) pending[idx] = newUri
                    }
                }
            },
        )
    }
    if (openingEditor) BusyDialog("Opening image…")
    if (enhancing) BusyDialog("Enhancing scan…")

    if (pickFolder) {
        FolderPickerDialog(folders, current = folderId, title = "Choose a folder", onDismiss = { pickFolder = false }) { id ->
            folderId = id
            pickFolder = false
        }
    }

    if (showDate) {
        val dp = rememberDatePickerState(initialSelectedDateMillis = expiry ?: todayUtc())
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = { expiry = dp.selectedDateMillis; showDate = false }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { DatePicker(state = dp) }
    }
}

// ------------------------------------------------------------------ pieces

@Composable
private fun PagesEmpty(onCamera: () -> Unit, onFiles: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(cs.primary.copy(alpha = 0.07f))
            .dashedBorder(cs.primary.copy(alpha = 0.55f))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        IconBadge(Icons.Rounded.DocumentScanner, cs.primary, 56.dp)
        Spacer(Modifier.height(12.dp))
        Text("Add your pages", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "Photos or PDFs. Add the front and back of an ID as two pages.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onCamera,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.CameraAlt, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Scan")
            }
            OutlinedButton(
                onClick = onFiles,
                modifier = Modifier.weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.AttachFile, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Files")
            }
        }
    }
}

@Composable
private fun PagesStrip(
    uris: List<Uri>,
    onEdit: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
) {
    val listState = rememberLazyListState()
    val keys = uris.map { "page:$it" }
    val reorder = rememberListReorder(
        state = listState,
        vertical = false,
        isItem = { it is String && it.startsWith("page:") },
        onMove = { a, b ->
            val from = keys.indexOf(a)
            val to = keys.indexOf(b)
            if (from >= 0 && to >= 0) onMove(from, to)
        },
    )
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pages", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(
                plural(uris.size, "page"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            if (uris.size > 1) "Tap a photo to rotate, crop or enhance · hold and drag to reorder"
            else "Tap a photo to rotate, crop or enhance it",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            itemsIndexed(uris, key = { _, uri -> "page:$uri" }) { i, uri ->
                val key = "page:$uri"
                Box(
                    (if (reorder.isDragging(key)) Modifier else Modifier.animateItem())
                        .reorderable(reorder, key, enabled = uris.size > 1)
                ) {
                    PageCard(uri, i + 1, onEdit = { onEdit(i) }, onRemove = { onRemove(i) })
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AddTile(Icons.Rounded.CameraAlt, "Camera", onCamera)
                    AddTile(Icons.Rounded.AttachFile, "Files", onFiles)
                }
            }
        }
    }
}

@Composable
private fun PageCard(uri: Uri, number: Int, onEdit: () -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val mime = remember(uri) { runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "" }
    val isImage = mime.startsWith("image/")
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?.let { Media.thumbnail(context, mime, it, 480) }
            }.getOrNull()
        }
    }
    Box(
        Modifier.width(132.dp).height(172.dp).clip(RoundedCornerShape(20.dp)).background(cs.surfaceVariant)
            .then(if (isImage) Modifier.clickable(onClick = onEdit) else Modifier)
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(
                if (mime == "application/pdf") Icons.Rounded.PictureAsPdf else Icons.Rounded.Description,
                null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center).size(36.dp),
            )
        }
        Text(
            "$number",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, "Remove page", tint = Color.White, modifier = Modifier.size(16.dp)) }
        if (isImage) {
            Row(
                Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .clip(RoundedCornerShape(50)).background(cs.primary)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.CropRotate, null, tint = cs.onPrimary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Edit", style = MaterialTheme.typography.labelSmall, color = cs.onPrimary)
            }
        }
    }
}

@Composable
private fun AddTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.width(88.dp).height(81.dp).clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}

/** A tappable row that looks like a form field (used for folder and date). */
@Composable
private fun PickerField(
    label: String,
    value: String,
    valueMuted: Boolean = false,
    leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = cs.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Text(
                    value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (valueMuted) cs.onSurfaceVariant else cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            trailing()
        }
    }
}

private fun Modifier.dashedBorder(color: Color): Modifier = drawBehind {
    val stroke = 1.5.dp.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(stroke / 2f, stroke / 2f),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius(24.dp.toPx()),
        style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f))),
    )
}

/**
 * A full-screen window for add/edit forms. Unlike a bottom sheet it has no
 * swipe-to-close gesture, so sideways scrolling inside it is always safe.
 * Closes with the ✕ button or the phone's Back button.
 */
@Composable
fun FullScreenSheet(onDismiss: () -> Unit, color: Color? = null, content: @Composable () -> Unit) {
    if (OverlaySheet(onDismiss, color, content)) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = color ?: MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().systemBarsPadding().imePadding()) { content() }
        }
    }
}

/** Title row with a close button (used because swipe-to-close is turned off). */
@Composable
fun SheetHeader(title: String, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close") }
    }
}

@Composable
fun FolderEditorDialog(
    initial: VaultFolder?,
    onDismiss: () -> Unit,
    onSave: (name: String, icon: String, color: Long) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var icon by remember { mutableStateOf(initial?.icon ?: "folder") }
    var color by remember { mutableLongStateOf(initial?.color ?: FolderColors.first()) }
    val c = Color(color)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New folder" else "Edit folder") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(FolderIcons.get(icon), c, 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(name.ifBlank { "Folder name" }, style = MaterialTheme.typography.titleMedium)
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(30) },
                    label = { Text("Name, e.g. Kids' School") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Icon", style = MaterialTheme.typography.labelLarge)
                FolderIcons.all.chunked(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { (key, vec) ->
                            val selected = key == icon
                            Box(
                                Modifier.size(42.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) c.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { icon = key },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(vec, null, tint = if (selected) c else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Text("Colour", style = MaterialTheme.typography.labelLarge)
                FolderColors.chunked(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { value ->
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).background(Color(value))
                                    .then(
                                        if (value == color) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                        else Modifier
                                    )
                                    .clickable { color = value },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim(), icon, color) }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
