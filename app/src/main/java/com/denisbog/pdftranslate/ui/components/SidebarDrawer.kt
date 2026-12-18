package com.denisbog.pdftranslate.ui.components

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Width of the invisible strip along the left edge that opens the drawer. */
private val EdgeDragWidth = 44.dp

/**
 * Drag-to-open from the left edge. Only a touch that starts within [edgePx] of the left edge
 * is considered, and only once it has travelled past the horizontal touch slop to the right.
 * Returns the release velocity so the caller can settle outside the restricted pointer scope.
 */
private suspend fun AwaitPointerEventScope.dragDrawerFromEdge(
    state: SidebarDrawerState,
    edgePx: Float,
): Float? {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (state.isOpen || down.position.x > edgePx) return null

    var rightward = false
    awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
        if (overSlop > 0f) {
            rightward = true
            change.consume()
        }
    } ?: return null
    if (!rightward) return null

    var last = down.uptimeMillis
    var velocity = 0f
    drag(down.id) { change ->
        val dt = (change.uptimeMillis - last).coerceAtLeast(1L)
        velocity = velocity * 0.6f + (change.positionChange().x / dt * 1000f) * 0.4f
        last = change.uptimeMillis
        state.dragBy(change.positionChange().x)
        change.consume()
    }
    return velocity
}

/**
 * Modal sidebar drawer — panel, scrim, gestures and back handling in one place.
 * Ported from `../android-app-template`; see its docs/PITFALLS.md for the four non-obvious
 * details this file deliberately keeps (edge drag on the content wrapper, exclusion-only
 * strip, low snap thresholds, settle outside the pointer scope).
 */
@Stable
class SidebarDrawerState(panelWidthPx: Float) {

    private var panelWidthPx: Float = panelWidthPx

    fun updatePanelWidth(px: Float) {
        if (px > 0f) panelWidthPx = px
    }

    private val anim = Animatable(0f)

    private var currentFraction by mutableFloatStateOf(0f)

    /** 0 = closed, 1 = open. */
    val fraction: Float get() = currentFraction

    var isOpen by mutableStateOf(false)
        private set

    val scrimAlpha: Float get() = fraction * 0.16f

    val contentScale: Float get() = 1f - fraction * 0.04f

    val contentRotationY: Float get() = -fraction * 6f

    val contentOffsetPx: Float get() = if (moveContent) fraction * contentShiftPx else 0f

    val contentCornerPx: Float get() = cornerPx

    var moveContent: Boolean = true

    private var contentShiftPx: Float = 640f
    private var cornerPx: Float = 0f

    fun updateMetrics(screenWidthPx: Float, cornerRadiusPx: Float) {
        // The content shift is the panel width (+ corner), set by updateShift; in landscape
        // screenWidthPx is much larger than the panel and must not overwrite it.
        if (cornerRadiusPx > 0f) cornerPx = cornerRadiusPx
    }

    fun updateShift(shiftPx: Float) {
        if (shiftPx > 0f) contentShiftPx = shiftPx
    }

    fun useDeviceCornerRadius(radiusPx: Float, fallbackPx: Float) {
        cornerPx = if (radiusPx > 0f) radiusPx else fallbackPx
    }

    fun updateFraction(value: Float) {
        currentFraction = value.coerceIn(0f, 1f)
    }

    fun dragBy(deltaPx: Float) {
        updateFraction(fraction + deltaPx / panelWidthPx)
    }

    suspend fun settle(velocityPxPerSecond: Float) {
        val target = when {
            velocityPxPerSecond > 450f -> 1f
            velocityPxPerSecond < -450f -> 0f
            fraction > 0.22f -> 1f
            else -> 0f
        }
        isOpen = target == 1f
        animateTo(target)
    }

    suspend fun open() {
        isOpen = true
        animateTo(1f)
    }

    suspend fun close() {
        isOpen = false
        animateTo(0f)
    }

    suspend fun restore() {
        isOpen = true
        animateTo(1f)
    }

    private suspend fun animateTo(target: Float) {
        anim.snapTo(fraction)
        anim.animateTo(
            targetValue = target,
            animationSpec = tween(
                durationMillis = if (target > fraction) 280 else 220,
                easing = FastOutSlowInEasing,
            ),
        ) {
            currentFraction = value
        }
    }
}

@Composable
fun rememberDeviceCornerRadius(fallback: Dp = 28.dp): Dp {
    val context = LocalContext.current
    val density = LocalDensity.current
    return remember(fallback) {
        val px = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val display = context.display
                listOf(
                    android.view.RoundedCorner.POSITION_TOP_LEFT,
                    android.view.RoundedCorner.POSITION_TOP_RIGHT,
                ).maxOfOrNull { display?.getRoundedCorner(it)?.radius ?: 0 } ?: 0
            } else {
                0
            }
        }.getOrDefault(0)
        val radiusPx = if (px > 0) px.toFloat() else with(density) { fallback.toPx() }
        with(density) { radiusPx.toDp() }
    }
}

@Composable
fun rememberSidebarDrawerState(panelWidth: Dp = 320.dp): SidebarDrawerState {
    val density = LocalDensity.current
    val panelWidthPx = with(density) { panelWidth.toPx() }
    return remember(panelWidthPx) { SidebarDrawerState(panelWidthPx) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SidebarModalDrawer(
    state: SidebarDrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
    panelWidth: Dp = 320.dp,
    editing: Boolean = false,
    onBackWhileEditing: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val panelWidthPx = with(LocalDensity.current) { panelWidth.toPx() }
    val borderColor = MaterialTheme.colorScheme.outline
    val imeVisible = WindowInsets.isImeVisible
    val gesturesEnabled = !imeVisible

    BackHandler(enabled = state.isOpen) {
        if (editing) onBackWhileEditing() else scope.launch { state.close() }
    }
    PredictiveBackHandler(enabled = state.isOpen && !editing) { progress ->
        try {
            progress.collect { event ->
                state.updateFraction(1f - event.progress.coerceIn(0f, 1f))
            }
            state.close()
        } catch (cancelled: CancellationException) {
            state.restore()
            throw cancelled
        }
    }

    val edgePx = with(LocalDensity.current) { EdgeDragWidth.toPx() }

    Box(Modifier.fillMaxSize()) {
        if (!state.isOpen && gesturesEnabled) {
            Box(
                modifier = Modifier
                    .width(EdgeDragWidth)
                    .fillMaxHeight()
                    .systemGestureExclusion(),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (gesturesEnabled) {
                        Modifier.pointerInput(gesturesEnabled) {
                            while (true) {
                                val velocity = awaitPointerEventScope { dragDrawerFromEdge(state, edgePx) }
                                if (velocity != null) state.settle(velocity)
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .graphicsLayer {
                    scaleX = state.contentScale
                    scaleY = state.contentScale
                    rotationY = state.contentRotationY
                    cameraDistance = 14f * density
                    translationX = state.contentOffsetPx
                    clip = state.fraction > 0.001f
                    shape = RoundedCornerShape(state.contentCornerPx)
                }
                .drawWithContent {
                    drawContent()
                    if (state.fraction > 0.001f) {
                        drawRoundRect(
                            color = borderColor.copy(alpha = 0.65f * state.fraction),
                            cornerRadius = CornerRadius(state.contentCornerPx),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                },
        ) {
            content()
            if (state.scrimAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.White.copy(alpha = state.scrimAlpha)),
                )
            }
        }

        if (state.fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta -> state.dragBy(delta) },
                        onDragStopped = { velocity -> state.settle(velocity) },
                        enabled = gesturesEnabled,
                    )
                    .clickable { scope.launch { state.close() } },
            )
        }

        Box(
            modifier = Modifier
                .width(panelWidth)
                .fillMaxHeight()
                .graphicsLayer { translationX = -panelWidthPx * (1f - state.fraction) }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta -> state.dragBy(delta) },
                    onDragStopped = { velocity -> state.settle(velocity) },
                    enabled = gesturesEnabled,
                ),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.fillMaxSize(),
            ) {
                drawerContent()
            }
        }
    }
}

@Composable
fun SidebarDockedDrawer(
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
    panelWidth: Dp = 300.dp,
) {
    Row(Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .width(panelWidth)
                .fillMaxHeight(),
        ) {
            drawerContent()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(),
        ) {
            content()
        }
    }
}

@Composable
fun SidebarDrawerHost(
    state: SidebarDrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
    moveContent: Boolean = true,
    editing: Boolean = false,
    onBackWhileEditing: () -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LaunchedEffect(moveContent) { state.moveContent = moveContent }
        val panelWidth = minOf(360.dp, maxWidth * 0.84f)
        val density = LocalDensity.current
        val panelWidthPx = with(density) { panelWidth.toPx() }
        val screenWidthPx = with(density) { maxWidth.toPx() }
        val deviceRadius = rememberDeviceCornerRadius()
        val cornerPx = with(density) { deviceRadius.toPx() }
        val fallbackCornerPx = with(density) { 28.dp.toPx() }
        LaunchedEffect(panelWidthPx, cornerPx) {
            state.updatePanelWidth(panelWidthPx)
            state.updateShift(panelWidthPx + cornerPx)
        }
        LaunchedEffect(screenWidthPx) { state.updateMetrics(screenWidthPx, cornerPx) }
        LaunchedEffect(cornerPx, fallbackCornerPx) {
            state.useDeviceCornerRadius(cornerPx, fallbackCornerPx)
        }
        if (maxWidth >= 600.dp) {
            SidebarDockedDrawer(
                drawerContent = drawerContent,
                content = content,
                panelWidth = minOf(300.dp, panelWidth),
            )
        } else {
            SidebarModalDrawer(
                state = state,
                drawerContent = drawerContent,
                content = content,
                panelWidth = panelWidth,
                editing = editing,
                onBackWhileEditing = onBackWhileEditing,
            )
        }
    }
}
