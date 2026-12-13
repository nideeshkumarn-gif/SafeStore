package com.safestore.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.first

/*
 * Full-screen pages (New document, Edit password, Rotate & crop) are drawn as
 * layers inside the app's own screen instead of separate pop-up windows.
 * Pop-up windows on some phones (e.g. Samsung on Android 15) don't report the
 * size of the navigation bar, so their bottom buttons slid under it. Inside the
 * app's screen the real bar sizes are always known.
 */

class OverlayEntry(content: @Composable () -> Unit, onBack: () -> Unit, val color: Color?) {
    var content by mutableStateOf(content)
    var onBack by mutableStateOf(onBack)
    val visibility = MutableTransitionState(false).apply { targetState = true }
}

class OverlayState {
    val entries = mutableStateListOf<OverlayEntry>()
}

private val SafeBottom = WindowInsets(bottom = 56.dp)

val LocalOverlay = staticCompositionLocalOf<OverlayState?> { null }

/** Wrap the app's content in this so full-screen sheets can be shown above it. */
@Composable
fun OverlayHost(content: @Composable () -> Unit) {
    val state = remember { OverlayState() }
    CompositionLocalProvider(LocalOverlay provides state) {
        Box(Modifier.fillMaxSize()) {
            content()
            for (e in state.entries.toList()) {
                key(e) { OverlayLayer(e) { state.entries.remove(e) } }
            }
        }
    }
}

@Composable
private fun OverlayLayer(e: OverlayEntry, onGone: () -> Unit) {
    val vis = e.visibility
    // Remove the layer once its closing animation has finished.
    LaunchedEffect(e) {
        snapshotFlow { vis.isIdle && !vis.currentState && !vis.targetState }.first { it }
        onGone()
    }
    BackHandler(enabled = vis.targetState) { e.onBack() }

    AnimatedVisibility(
        visibleState = vis,
        enter = fadeIn(tween(180)) +
            slideInVertically(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) { it / 7 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 9 },
    ) {
        Surface(Modifier.fillMaxSize(), color = e.color ?: MaterialTheme.colorScheme.background) {
            // Real system bar / keyboard sizes, but never less than a safe gap at the bottom:
            // some phones report no navigation-bar height while still drawing their buttons.
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.union(SafeBottom))) { e.content() }
        }
    }
}

/** Shows [content] as a full-screen layer while this call stays in the composition. */
@Composable
fun OverlaySheet(onDismiss: () -> Unit, color: Color? = null, content: @Composable () -> Unit): Boolean {
    val host = LocalOverlay.current ?: return false
    val entry = remember { OverlayEntry(content, onDismiss, color) }
    SideEffect {
        entry.content = content
        entry.onBack = onDismiss
    }
    DisposableEffect(entry) {
        host.entries.add(entry)
        onDispose { entry.visibility.targetState = false }
    }
    return true
}

/** Gently shrinks a card while it is being pressed, then springs back. */
@Composable
fun Modifier.pressScale(source: InteractionSource, pressed: Float = 0.965f): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(
        if (isPressed) pressed else 1f,
        spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    return this.graphicsLayer { scaleX = s; scaleY = s }
}
