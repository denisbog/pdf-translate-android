package com.denisbog.pdftranslate.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.denisbog.pdftranslate.DocumentState
import com.denisbog.pdftranslate.PdfViewModel
import com.denisbog.pdftranslate.Stage
import com.denisbog.pdftranslate.pdf.Kind
import com.denisbog.pdftranslate.pdf.PageInfo
import com.denisbog.pdftranslate.pdf.Paragraph
import com.denisbog.pdftranslate.pdf.columnOfRect
import com.denisbog.pdftranslate.pdf.detectColumns
import com.denisbog.pdftranslate.pdf.locKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.ceil
import kotlin.math.roundToInt

private data class ParagraphOverlay(
    val index: Int,
    val rect: FloatArray,
    val translated: Boolean,
    val selected: Boolean,
    val stage: Stage?,
    val firstOfRun: Boolean,
)

@Composable
fun ReaderScreen(
    doc: DocumentState,
    viewModel: PdfViewModel,
    sidebarOpen: Boolean,
    onOpenSidebar: () -> Unit,
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = doc.scrollIndex,
        initialFirstVisibleItemScrollOffset = doc.scrollOffset,
    )
    val zoomState = remember(doc) { mutableFloatStateOf(doc.zoom) }
    val panXState = remember(doc) { mutableFloatStateOf(doc.panX) }

    // Remember the reading position, zoom and pan of this document so switching tabs returns
    // to the same spot.
    DisposableEffect(doc) {
        onDispose {
            doc.zoom = zoomState.floatValue
            doc.panX = panXState.floatValue
            viewModel.rememberReadingPosition(
                doc,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
            )
        }
    }

    // Persist the current page as soon as it changes, so force-stopping / killing the app
    // still restores the page that was being read.
    LaunchedEffect(doc, listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { page ->
                viewModel.rememberReadingPosition(doc, page, listState.firstVisibleItemScrollOffset)
            }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val density = LocalDensity.current
        val viewportWidthPx = constraints.maxWidth.coerceAtLeast(1)
        val viewportHeightPx = constraints.maxHeight.coerceAtLeast(1)
        val zoom = zoomState.value

        // While zoomed, the list is scaled around its top-left; the extra bottom space makes
        // the last (zoom-1)/zoom part of the visual document reachable by vertical scrolling.
        val extraBottomDp = with(density) {
            (viewportHeightPx * (1f - 1f / zoom).coerceAtLeast(0f)).toDp()
        }
        val baseWidthPx = viewportWidthPx.toFloat()
        val maxRenderWidth = maxOf(baseWidthPx, 2000f).coerceAtMost(2400f).coerceAtLeast(baseWidthPx)
        val desiredRender = minOf(baseWidthPx * zoom, maxRenderWidth)
        val step = 180f
        val renderWidthPx = (ceil(desiredRender / step) * step).toInt()
            .coerceAtMost(maxRenderWidth.toInt())
            .coerceAtLeast(viewportWidthPx)
        val padPx = with(density) { 10.dp.toPx() }
        val pageBaseHeights = remember(doc, viewportWidthPx) {
            doc.pages.map { viewportWidthPx.toFloat() * it.heightPt / it.widthPt.coerceAtLeast(1f) }
        }
        val pageBaseTops = remember(pageBaseHeights, padPx) {
            val tops = FloatArray(pageBaseHeights.size)
            var y = padPx
            for (i in tops.indices) {
                tops[i] = y
                y += pageBaseHeights[i] + padPx
            }
            tops
        }

        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(doc.file.absolutePath) {
                    detectTapGestures(
                        onDoubleTap = { onOpenSidebar() },
                        onTap = { viewModel.clearSelection() },
                    )
                }
                .pointerInput(doc.file.absolutePath, viewportWidthPx, viewportHeightPx) {
                    val widthPx = viewportWidthPx.toFloat()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val startPosition = down.position
                        var dragging = false
                        var pinchActive = false
                        var event: PointerEvent
                        do {
                            event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                if (!pinchActive) {
                                    pinchActive = true
                                    dragging = false
                                }
                                val oldZoom = zoomState.value
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val pan = event.calculatePan()
                                val zoomChange = event.calculateZoom()
                                val newZoom = (oldZoom * zoomChange).coerceIn(1f, 5f)
                                var newPanX = panXState.value + pan.x
                                var scrollDelta = -pan.y / oldZoom
                                if (newZoom != oldZoom) {
                                    // Keep the content point under the pinch centroid fixed.
                                    val baseX = (centroid.x - newPanX) / oldZoom
                                    newPanX = centroid.x - baseX * newZoom
                                    scrollDelta += centroid.y * (1f / oldZoom - 1f / newZoom)
                                }
                                panXState.value = newPanX.coerceIn(-(newZoom - 1f) * widthPx, 0f)
                                if (newZoom != oldZoom) zoomState.value = newZoom
                                if (scrollDelta != 0f) listState.dispatchRawDelta(scrollDelta)
                                event.changes.forEach { if (it.pressed) it.consume() }
                            } else if (pressed.size == 1) {
                                val change = pressed[0]
                                if (pinchActive) {
                                    // The tail of a pinch is not a tap or a one-finger drag.
                                    change.consume()
                                } else if (zoomState.value > 1.01f) {
                                    if (!dragging) {
                                        val distance = (change.position - startPosition).getDistance()
                                        if (distance > viewConfiguration.touchSlop) dragging = true
                                    }
                                    if (dragging) {
                                        val delta = change.positionChange()
                                        val z = zoomState.value.coerceAtLeast(1f)
                                        panXState.value = (panXState.value + delta.x).coerceIn(-(z - 1f) * widthPx, 0f)
                                        listState.dispatchRawDelta(-delta.y / z)
                                        change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoomState.value
                        scaleY = zoomState.value
                        translationX = panXState.value
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 10.dp + extraBottomDp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(doc.pages, key = { it.index }) { page ->
                        PdfPageItem(
                            doc = doc,
                            page = page,
                            viewModel = viewModel,
                            zoomState = zoomState,
                            renderWidthPx = renderWidthPx,
                            sidebarOpen = sidebarOpen,
                            onOpenSidebar = onOpenSidebar,
                            visibleRectProvider = {
                                val z = zoomState.value.coerceAtLeast(1f)
                                val vw = viewportWidthPx.toFloat()
                                val vh = viewportHeightPx.toFloat()
                                val first = listState.firstVisibleItemIndex
                                val absScroll = (pageBaseTops.getOrNull(first) ?: 0f) +
                                    listState.firstVisibleItemScrollOffset
                                val itemTop = pageBaseTops.getOrElse(page.index) { 0f }
                                floatArrayOf(
                                    -panXState.value / z,
                                    absScroll - itemTop,
                                    (vw - panXState.value) / z,
                                    absScroll + vh / z - itemTop,
                                )
                            },
                        )
                    }
                }
            }
            if (doc.pages.size > 1) {
                val currentPage by remember(doc) {
                    derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, doc.pages.size) }
                }
                Surface(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                    shadowElevation = 2.dp,
                ) {
                    Text(
                        "$currentPage / ${doc.pages.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

private fun hitParagraph(
    paragraphs: List<Paragraph>?,
    offset: Offset,
    size: IntSize,
    page: PageInfo,
): Int {
    val list = paragraphs ?: return -1
    val xPt = offset.x / size.width.coerceAtLeast(1) * page.widthPt
    val yPt = offset.y / size.height.coerceAtLeast(1) * page.heightPt
    return list.indexOfFirst { p ->
        val r = p.rect
        xPt >= r[0] - 3f && xPt <= r[2] + 3f &&
            yPt >= r[1] - 2.5f && yPt <= r[3] + 2.5f
    }
}

/** The horizontal extent (points) of the column the paragraph sits in. */
private fun columnRectFor(paragraphs: List<Paragraph>, paragraph: Paragraph): FloatArray {
    val lines = paragraphs.flatMap { it.lines }
    if (lines.isNotEmpty()) {
        val columns = detectColumns(lines)
        if (columns.isNotEmpty()) {
            val ci = columnOfRect(paragraph.rect, columns)
            if (ci != null) {
                val peers = paragraphs.filter { it.kind == Kind.Body && columnOfRect(it.rect, columns) == ci }
                if (peers.isNotEmpty()) {
                    val left = minOf(peers.minOf { it.rect[0] }, paragraph.rect[0])
                    val right = maxOf(peers.maxOf { it.rect[2] }, paragraph.rect[2])
                    return floatArrayOf(left, right)
                }
                val col = columns[ci]
                return floatArrayOf(col[0], col[1])
            }
        }
    }
    return floatArrayOf(paragraph.rect[0], paragraph.rect[2])
}

@Composable
private fun PdfPageItem(
    doc: DocumentState,
    page: PageInfo,
    viewModel: PdfViewModel,
    zoomState: State<Float>,
    renderWidthPx: Int,
    sidebarOpen: Boolean,
    onOpenSidebar: () -> Unit,
    visibleRectProvider: () -> FloatArray,
) {
    val paragraphs = doc.paragraphs[page.index]
    val bitmap: ImageBitmap? = doc.bitmaps[page.index]
    val error = doc.errors[page.index]
    val active = doc.active
    val cardVisible = doc.cardVisible
    val target = viewModel.target
    val darkTheme = isSystemInDarkTheme()
    val haptics = LocalHapticFeedback.current

    DisposableEffect(doc, page.index) {
        onDispose { viewModel.releaseBitmap(doc, page.index) }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(page.widthPt / page.heightPt)
            .background(Color.White)
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.roundToPx() }
        val heightPx = with(density) { maxHeight.roundToPx() }
        val pxPerPt = widthPx.toFloat() / page.widthPt.coerceAtLeast(1f)

        LaunchedEffect(page.index, renderWidthPx) {
            // Debounce re-renders while the fingers are still pinching.
            delay(80)
            viewModel.ensurePage(doc, page.index, renderWidthPx)
        }

        // The rendered page, or a loading/error placeholder.
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "Page ${page.index + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (error != null) {
                    Text(
                        error,
                        color = Palette.Error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(24.dp),
                    )
                } else {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
        }

        // Decide each paragraph's mark and stage from the translation store.
        val overlays: List<ParagraphOverlay>? = paragraphs?.mapIndexed { index, paragraph ->
            val loc = locKey(page.index, index)
            val run = doc.runOf[loc]
            val key = run?.key ?: com.denisbog.pdftranslate.pdf.contentKey(paragraph.text)
            val id = "$target:$key"
            val translated = doc.translations[id] != null
            val stage = doc.stages[id]
            val selected = active != null && active.target == target && active.parts.contains(loc)
            val firstOfRun = run?.parts?.firstOrNull()
                ?.let { locKey(it.page, it.paragraphIndex) == loc } ?: true
            ParagraphOverlay(index, paragraph.rect, translated, selected, stage, firstOfRun)
        }

        // Tap selects a paragraph (or opens options on empty space); long press translates it.
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(page.index, paragraphs, page.widthPt, page.heightPt) {
                    detectTapGestures(
                        onTap = { offset ->
                            val hit = hitParagraph(paragraphs, offset, size, page)
                            if (hit >= 0 && paragraphs != null) {
                                val loc = locKey(page.index, hit)
                                val selected = doc.active
                                val popupForThisParagraph = doc.cardVisible &&
                                    selected != null && selected.parts.contains(loc)
                                if (popupForThisParagraph) {
                                    // Tapping the paragraph itself (outside its popup) closes the popup.
                                    viewModel.closeCard()
                                } else {
                                    viewModel.selectParagraph(page.index, hit, paragraphs[hit])
                                }
                            } else {
                                viewModel.clearSelection()
                            }
                        },
                        onDoubleTap = {
                            onOpenSidebar()
                        },
                        onLongPress = { offset ->
                            val hit = hitParagraph(paragraphs, offset, size, page)
                            if (hit >= 0 && paragraphs != null) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.translateParagraph(page.index, hit, paragraphs[hit])
                            }
                        },
                    )
                }
        )

        // Accent bars and the selection highlight, drawn in the page's own coordinate space.
        if (overlays != null) {
            val accent = if (darkTheme) Palette.AccentDark else Palette.AccentLight
            val pending = Palette.Pending
            Canvas(Modifier.matchParentSize()) {
                // The page is visually scaled by zoom; divide sizes so their visual weight stays
                // constant at every zoom level.
                val z = zoomState.value.coerceAtLeast(1f)
                val barWidth = 3.dp.toPx() / z
                val barOffset = 5.dp.toPx() / z
                val minBarHeight = 8.dp.toPx() / z
                for (overlay in overlays) {
                    val r = overlay.rect
                    val left = r[0] * pxPerPt
                    val top = r[1] * pxPerPt
                    val height = (r[3] - r[1]) * pxPerPt
                    if (overlay.translated || overlay.selected) {
                        val color = if (overlay.translated) accent else pending
                        drawRoundRect(
                            color = color,
                            topLeft = Offset((left - barOffset).coerceAtLeast(1f), top),
                            size = Size(barWidth, height.coerceAtLeast(minBarHeight)),
                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                        )
                    }
                }
            }

            // A small chip beside a paragraph that is being translated or failed.
            val gapPx = with(density) { 4.dp.toPx() }
            val chipHeightPx = with(density) { 30.dp.toPx() }
            for (overlay in overlays) {
                val stage = overlay.stage ?: continue
                if (!overlay.firstOfRun) continue
                if (overlay.selected && cardVisible && !sidebarOpen) continue
                val r = overlay.rect
                val x = (r[0] * pxPerPt).roundToInt().coerceIn(4, (widthPx - 170).coerceAtLeast(4))
                val below = (r[3] * pxPerPt + gapPx).roundToInt()
                val y = if (below + chipHeightPx <= heightPx) below
                else (r[1] * pxPerPt - chipHeightPx - gapPx).roundToInt().coerceAtLeast(0)
                val paragraph = paragraphs?.getOrNull(overlay.index) ?: continue
                Box(
                    Modifier
                        .offset { IntOffset(x, y) }
                        .graphicsLayer {
                            val z = zoomState.value.coerceAtLeast(1f)
                            scaleX = 1f / z
                            scaleY = 1f / z
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { viewModel.translateParagraph(page.index, overlay.index, paragraph) }
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            when (stage) {
                                Stage.Translating -> {
                                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "translating…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                is Stage.Failed -> {
                                    Text(
                                        "failed — long press to retry",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Palette.Error,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Inline translation popup next to the selected paragraph (inside the page's scaled
        // coordinate space, so it tracks pan/zoom and the paragraph it belongs to).
        if (paragraphs != null && cardVisible && !sidebarOpen && active != null && active.page == page.index) {
            val selectedParagraph = paragraphs.getOrNull(active.paragraphIndex)
            if (selectedParagraph != null) {
                val column = remember(paragraphs, active.paragraphIndex) {
                    columnRectFor(paragraphs, selectedParagraph)
                }
                InlineTranslationPopup(
                    modifier = Modifier.matchParentSize(),
                    pageWidthPt = page.widthPt,
                    pageHeightPt = page.heightPt,
                    pxPerPt = pxPerPt,
                    paragraph = selectedParagraph,
                    column = column,
                    card = active,
                    translation = doc.translations["${active.target}:${active.key}"],
                    stage = doc.stages["${active.target}:${active.key}"],
                    onRetry = { viewModel.retryActive() },
                    visibleRectProvider = visibleRectProvider,
                )
            }
        }
    }
}
