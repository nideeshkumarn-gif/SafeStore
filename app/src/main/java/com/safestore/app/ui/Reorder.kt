package com.safestore.app.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * Long-press an item, then drag it to a new place. Works for LazyRow, LazyColumn and
 * LazyVerticalGrid. Items are matched by their lazy key; [onMove] gets the key being
 * dragged and the key whose place it takes. [onDrop] runs when the finger lifts.
 */

class ReorderState internal constructor(
    private val scope: CoroutineScope,
    private val boxes: () -> List<Pair<Any, Rect>>,
    private val viewport: () -> Pair<Float, Float>,
    private val vertical: Boolean,
    private val lockAxis: Boolean,
    private val keepFirstVisible: suspend () -> Unit,
    private val scroll: suspend (Float) -> Float,
    private val onMove: (Any, Any) -> Unit,
    private val onDrop: () -> Unit,
) {
    var draggingKey by mutableStateOf<Any?>(null)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    private var lastRect: Rect? = null

    fun isDragging(key: Any) = draggingKey == key

    internal fun start(key: Any) {
        draggingKey = key
        offset = Offset.Zero
        lastRect = rectOf(key)
    }

    internal fun drag(d: Offset) {
        if (draggingKey == null) return
        offset += if (!lockAxis) d else if (vertical) Offset(0f, d.y) else Offset(d.x, 0f)
        checkSwap()
    }

    internal fun end() {
        if (draggingKey == null) return
        draggingKey = null
        offset = Offset.Zero
        lastRect = null
        onDrop()
    }

    private fun rectOf(key: Any) = boxes().firstOrNull { it.first == key }?.second

    /** Keep the dragged item under the finger when the list re-lays out or scrolls. */
    internal fun onLayout() {
        val key = draggingKey ?: return
        val r = rectOf(key) ?: return
        val last = lastRect
        if (last != null && last.topLeft != r.topLeft) offset -= (r.topLeft - last.topLeft)
        lastRect = r
    }

    private fun checkSwap() {
        val key = draggingKey ?: return
        val all = boxes()
        val cur = all.firstOrNull { it.first == key }?.second ?: return
        if (lastRect != null && cur.topLeft != lastRect!!.topLeft) return // layout not caught up yet
        val centre = cur.center + offset
        val target = all.firstOrNull { it.first != key && it.second.contains(centre) } ?: return
        scope.launch { keepFirstVisible() }
        onMove(key, target.first)
    }

    /** How far the dragged item pokes past the visible area (for auto-scroll). */
    internal fun overscroll(): Float {
        val key = draggingKey ?: return 0f
        val r = rectOf(key)?.translate(offset) ?: return 0f
        val (start, end) = viewport()
        val lo = if (vertical) r.top else r.left
        val hi = if (vertical) r.bottom else r.right
        return when {
            hi > end -> hi - end
            lo < start -> lo - start
            else -> 0f
        }
    }

    internal suspend fun scrollStep(px: Float) {
        scroll(px)
        checkSwap()
    }
}

private const val FAR = 1_000_000f

@Composable
fun rememberListReorder(
    state: LazyListState,
    vertical: Boolean,
    isItem: (Any) -> Boolean,
    onMove: (Any, Any) -> Unit,
    onDrop: () -> Unit = {},
): ReorderState {
    val scope = rememberCoroutineScope()
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    val item by rememberUpdatedState(isItem)
    val r = remember(state, vertical) {
        ReorderState(
            scope = scope,
            boxes = {
                state.layoutInfo.visibleItemsInfo.filter { item(it.key) }.map {
                    val a = it.offset.toFloat()
                    val b = (it.offset + it.size).toFloat()
                    it.key to (if (vertical) Rect(-FAR, a, FAR, b) else Rect(a, -FAR, b, FAR))
                }
            },
            viewport = { state.layoutInfo.viewportStartOffset.toFloat() to state.layoutInfo.viewportEndOffset.toFloat() },
            vertical = vertical,
            lockAxis = true,
            keepFirstVisible = { state.scrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) },
            scroll = { state.scrollBy(it) },
            onMove = { a, b -> move(a, b) },
            onDrop = { drop() },
        )
    }
    ReorderEffects(r) { state.layoutInfo.visibleItemsInfo.map { it.key to it.offset } }
    return r
}

@Composable
fun rememberGridReorder(
    state: LazyGridState,
    isItem: (Any) -> Boolean,
    onMove: (Any, Any) -> Unit,
    onDrop: () -> Unit = {},
): ReorderState {
    val scope = rememberCoroutineScope()
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    val item by rememberUpdatedState(isItem)
    val r = remember(state) {
        ReorderState(
            scope = scope,
            boxes = {
                state.layoutInfo.visibleItemsInfo.filter { item(it.key) }.map {
                    it.key to Rect(
                        it.offset.x.toFloat(), it.offset.y.toFloat(),
                        (it.offset.x + it.size.width).toFloat(), (it.offset.y + it.size.height).toFloat(),
                    )
                }
            },
            viewport = { state.layoutInfo.viewportStartOffset.toFloat() to state.layoutInfo.viewportEndOffset.toFloat() },
            vertical = true,
            lockAxis = false,
            keepFirstVisible = { state.scrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) },
            scroll = { state.scrollBy(it) },
            onMove = { a, b -> move(a, b) },
            onDrop = { drop() },
        )
    }
    ReorderEffects(r) { state.layoutInfo.visibleItemsInfo.map { it.key to it.offset } }
    return r
}

@Composable
private fun ReorderEffects(r: ReorderState, layoutSnapshot: () -> Any) {
    val dragging = r.draggingKey != null
    LaunchedEffect(r) {
        snapshotFlow { layoutSnapshot() }.collect { r.onLayout() }
    }
    // Auto-scroll while an item is held near the edge.
    LaunchedEffect(r, dragging) {
        while (dragging && isActive) {
            val over = r.overscroll()
            if (over != 0f) r.scrollStep((over * 0.2f).coerceIn(-28f, 28f))
            delay(16)
        }
    }
}

/**
 * Put on the root of each reorderable item. Long-press lifts it, drag moves it.
 * Pass [enabled] = false for items that should stay put.
 */
@Composable
fun Modifier.reorderable(r: ReorderState, key: Any, enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val haptics = LocalHapticFeedback.current
    val lifted = r.isDragging(key)
    return this
        .zIndex(if (lifted) 1f else 0f)
        .graphicsLayer {
            if (lifted) {
                translationX = r.offset.x
                translationY = r.offset.y
                scaleX = 1.05f
                scaleY = 1.05f
                shadowElevation = 18f
                alpha = 0.96f
            }
        }
        .pointerInput(r, key) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    r.start(key)
                },
                onDrag = { change, amount ->
                    change.consume()
                    r.drag(amount)
                },
                onDragEnd = { r.end() },
                onDragCancel = { r.end() },
            )
        }
}
