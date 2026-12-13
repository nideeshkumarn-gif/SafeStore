package com.safestore.app.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RotateLeft
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.safestore.app.data.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Crop box as fractions (0..1) of the image. */
private data class Crop(val l: Float, val t: Float, val r: Float, val b: Float)

private val FullCrop = Crop(0f, 0f, 1f, 1f)
private const val MIN_SIZE = 0.08f

private enum class Grab { NONE, TL, TR, BL, BR, L, R, T, B, MOVE }

private fun hitTest(p: Offset, l: Float, t: Float, r: Float, b: Float, slop: Float): Grab {
    val nearL = abs(p.x - l) <= slop
    val nearR = abs(p.x - r) <= slop
    val nearT = abs(p.y - t) <= slop
    val nearB = abs(p.y - b) <= slop
    val inX = p.x >= l - slop && p.x <= r + slop
    val inY = p.y >= t - slop && p.y <= b + slop
    return when {
        nearL && nearT -> Grab.TL
        nearR && nearT -> Grab.TR
        nearL && nearB -> Grab.BL
        nearR && nearB -> Grab.BR
        nearL && inY -> Grab.L
        nearR && inY -> Grab.R
        nearT && inX -> Grab.T
        nearB && inX -> Grab.B
        p.x in l..r && p.y in t..b -> Grab.MOVE
        else -> Grab.NONE
    }
}

private fun moved(c: Crop, g: Grab, dx: Float, dy: Float): Crop {
    var l = c.l
    var t = c.t
    var r = c.r
    var b = c.b
    when (g) {
        Grab.TL -> {
            l = (l + dx).coerceIn(0f, r - MIN_SIZE)
            t = (t + dy).coerceIn(0f, b - MIN_SIZE)
        }
        Grab.TR -> {
            r = (r + dx).coerceIn(l + MIN_SIZE, 1f)
            t = (t + dy).coerceIn(0f, b - MIN_SIZE)
        }
        Grab.BL -> {
            l = (l + dx).coerceIn(0f, r - MIN_SIZE)
            b = (b + dy).coerceIn(t + MIN_SIZE, 1f)
        }
        Grab.BR -> {
            r = (r + dx).coerceIn(l + MIN_SIZE, 1f)
            b = (b + dy).coerceIn(t + MIN_SIZE, 1f)
        }
        Grab.L -> l = (l + dx).coerceIn(0f, r - MIN_SIZE)
        Grab.R -> r = (r + dx).coerceIn(l + MIN_SIZE, 1f)
        Grab.T -> t = (t + dy).coerceIn(0f, b - MIN_SIZE)
        Grab.B -> b = (b + dy).coerceIn(t + MIN_SIZE, 1f)
        Grab.MOVE -> {
            val w = r - l
            val h = b - t
            l = (l + dx).coerceIn(0f, 1f - w)
            t = (t + dy).coerceIn(0f, 1f - h)
            r = l + w
            b = t + h
        }
        Grab.NONE -> Unit
    }
    return Crop(l, t, r, b)
}

/**
 * Full-screen rotate & crop editor.
 * Rotate in 90° steps, drag the corners / edges / inside of the box to crop, Reset to start over.
 * [onDone] receives the edited bitmap, or the very same [source] object when nothing was changed.
 */
@Composable
fun ImageEditorDialog(source: Bitmap, onCancel: () -> Unit, onDone: (Bitmap) -> Unit) {
    var working by remember(source) { mutableStateOf(source) }
    var resetTick by remember { mutableIntStateOf(0) }
    var turns by remember { mutableIntStateOf(0) }
    var crop by remember(turns, resetTick) { mutableStateOf(FullCrop) }
    // Optional enhance: keep the un-enhanced picture so "Original" can switch back.
    var plain by remember(source) { mutableStateOf<Bitmap?>(null) }
    var enhancing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val image = remember(working) { working.asImageBitmap() }
    val accent = MaterialTheme.colorScheme.primary

    fun rotate(degrees: Float) {
        try {
            val m = Matrix().apply { postRotate(degrees) }
            working = Bitmap.createBitmap(working, 0, 0, working.width, working.height, m, true)
            plain = plain?.let { Bitmap.createBitmap(it, 0, 0, it.width, it.height, m, true) }
            turns += 1
        } catch (e: OutOfMemoryError) {
            // Image too large to rotate on this phone — keep the current one.
        }
    }

    fun toggleEnhance() {
        val before = plain
        if (before != null) {
            working = before
            plain = null
            return
        }
        if (enhancing) return
        scope.launch {
            enhancing = true
            val out = withContext(Dispatchers.Default) {
                try { Media.enhanceDocument(working) } catch (e: OutOfMemoryError) { null }
            }
            if (out != null) {
                plain = working
                working = out
            }
            enhancing = false
        }
    }

    fun finish() {
        val c = crop
        val w0 = working.width
        val h0 = working.height
        val x = (c.l * w0).roundToInt().coerceIn(0, w0 - 1)
        val y = (c.t * h0).roundToInt().coerceIn(0, h0 - 1)
        val w = ((c.r - c.l) * w0).roundToInt().coerceIn(1, w0 - x)
        val h = ((c.b - c.t) * h0).roundToInt().coerceIn(1, h0 - y)
        val out = if (x == 0 && y == 0 && w == w0 && h == h0) {
            working
        } else {
            try {
                Bitmap.createBitmap(working, x, y, w, h)
            } catch (e: OutOfMemoryError) {
                working
            }
        }
        onDone(out)
    }

    FullScreenSheet(onDismiss = onCancel, color = Color(0xFF0B0D12)) {
        run {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancel", tint = Color.White) }
                    Text(
                        "Edit photo",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { finish() }, shape = RoundedCornerShape(14.dp)) { Text("Done") }
                }

                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    val cw = constraints.maxWidth.toFloat()
                    val ch = constraints.maxHeight.toFloat()
                    val bw = working.width.toFloat()
                    val bh = working.height.toFloat()
                    val scale = min(cw / bw, ch / bh)
                    val dw = bw * scale
                    val dh = bh * scale
                    val ox = (cw - dw) / 2f
                    val oy = (ch - dh) / 2f

                    Image(
                        bitmap = image,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                    Canvas(
                        Modifier.fillMaxSize().pointerInput(working, cw, ch) {
                            var grab = Grab.NONE
                            val slop = 30.dp.toPx()
                            detectDragGestures(
                                onDragStart = { p ->
                                    val c = crop
                                    grab = hitTest(
                                        p,
                                        ox + c.l * dw, oy + c.t * dh,
                                        ox + c.r * dw, oy + c.b * dh,
                                        slop,
                                    )
                                },
                                onDragEnd = { grab = Grab.NONE },
                                onDragCancel = { grab = Grab.NONE },
                                onDrag = { change, drag ->
                                    change.consume()
                                    if (grab != Grab.NONE) crop = moved(crop, grab, drag.x / dw, drag.y / dh)
                                },
                            )
                        }
                    ) {
                        val c = crop
                        val cl = ox + c.l * dw
                        val ct = oy + c.t * dh
                        val cr = ox + c.r * dw
                        val cb = oy + c.b * dh

                        // Dim everything outside the crop box.
                        val dim = Color.Black.copy(alpha = 0.58f)
                        drawRect(dim, Offset(ox, oy), Size(dw, ct - oy))
                        drawRect(dim, Offset(ox, cb), Size(dw, oy + dh - cb))
                        drawRect(dim, Offset(ox, ct), Size(cl - ox, cb - ct))
                        drawRect(dim, Offset(cr, ct), Size(ox + dw - cr, cb - ct))

                        // Border and rule-of-thirds guides.
                        drawRect(Color.White, Offset(cl, ct), Size(cr - cl, cb - ct), style = Stroke(width = 1.5.dp.toPx()))
                        val guide = Color.White.copy(alpha = 0.35f)
                        for (i in 1..2) {
                            val gx = cl + (cr - cl) * i / 3f
                            val gy = ct + (cb - ct) * i / 3f
                            drawLine(guide, Offset(gx, ct), Offset(gx, cb), strokeWidth = 1.dp.toPx())
                            drawLine(guide, Offset(cl, gy), Offset(cr, gy), strokeWidth = 1.dp.toPx())
                        }

                        // Corner brackets.
                        val len = 22.dp.toPx()
                        val sw = 4.dp.toPx()
                        fun corner(x: Float, y: Float, sx: Float, sy: Float) {
                            drawLine(accent, Offset(x, y), Offset(x + len * sx, y), strokeWidth = sw, cap = StrokeCap.Round)
                            drawLine(accent, Offset(x, y), Offset(x, y + len * sy), strokeWidth = sw, cap = StrokeCap.Round)
                        }
                        corner(cl, ct, 1f, 1f)
                        corner(cr, ct, -1f, 1f)
                        corner(cl, cb, 1f, -1f)
                        corner(cr, cb, -1f, -1f)

                        // Edge handles.
                        val half = 12.dp.toPx()
                        val mx = (cl + cr) / 2f
                        val my = (ct + cb) / 2f
                        drawLine(accent, Offset(mx - half, ct), Offset(mx + half, ct), strokeWidth = sw, cap = StrokeCap.Round)
                        drawLine(accent, Offset(mx - half, cb), Offset(mx + half, cb), strokeWidth = sw, cap = StrokeCap.Round)
                        drawLine(accent, Offset(cl, my - half), Offset(cl, my + half), strokeWidth = sw, cap = StrokeCap.Round)
                        drawLine(accent, Offset(cr, my - half), Offset(cr, my + half), strokeWidth = sw, cap = StrokeCap.Round)
                    }
                }

                // Small tools right under the picture.
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    EditorTool("Left", filled = false) { rotate(-90f) }
                    EditorTool("Right", filled = false) { rotate(90f) }
                    EditorTool(
                        when {
                            enhancing -> "Enhancing…"
                            plain != null -> "Original"
                            else -> "Enhance"
                        },
                        filled = false,
                    ) { toggleEnhance() }
                    EditorTool("Reset", filled = true) {
                        working = source
                        plain = null
                        turns = 0
                        resetTick += 1
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorTool(label: String, filled: Boolean, onClick: () -> Unit) {
    val gold = Color(0xFFE3B76B) // fixed gold: the editor is always dark
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.pressScale(press, 0.94f).height(34.dp).clip(shape)
            .then(
                if (filled) Modifier.background(gold)
                else Modifier.border(1.5.dp, gold, shape)
            )
            .clickable(interactionSource = press, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 14.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (filled) Color(0xFF2B1E05) else gold,
        )
    }
}
