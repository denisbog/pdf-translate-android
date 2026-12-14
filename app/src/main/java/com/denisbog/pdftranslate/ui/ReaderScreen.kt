package com.denisbog.pdftranslate.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.denisbog.pdftranslate.DocumentState
import com.denisbog.pdftranslate.PdfViewModel
import com.denisbog.pdftranslate.Stage
import com.denisbog.pdftranslate.pdf.PageInfo
import com.denisbog.pdftranslate.pdf.contentKey
import kotlin.math.roundToInt

private enum class BarKind { None, Translated, Pending }

private data class ParagraphOverlay(
    val index: Int,
    val rect: FloatArray,
    val bar: BarKind,
    val stage: Stage?,
)

@Composable
fun ReaderScreen(doc: DocumentState, viewModel: PdfViewModel) {
    val listState = rememberLazyListState()
    val darkTheme = isSystemInDarkTheme()
    val active = viewModel.active
    val target = viewModel.target
    val density = LocalDensity.current
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val maxCardHeight = screenHeight * 0.46f
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(doc.pages, key = { it.index }) { page ->
                    PdfPageItem(doc, page, viewModel)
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
        if (active != null && !viewModel.optionsOpen) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                TranslationCard(
                    card = active,
                    translation = viewModel.translations["${active.target}:${active.key}"],
                    stage = viewModel.stages["${active.target}:${active.key}"],
                    darkTheme = darkTheme,
                    maxCardHeight = maxCardHeight,
                    onClose = { viewModel.closeCard() },
                    onRetry = { viewModel.retryActive() },
                )
            }
        }
    }
}

@Composable
private fun PdfPageItem(doc: DocumentState, page: PageInfo, viewModel: PdfViewModel) {
    val paragraphs = doc.paragraphs[page.index]
    val bitmap: ImageBitmap? = doc.bitmaps[page.index]
    val error = doc.errors[page.index]
    val active = viewModel.active
    val target = viewModel.target
    val darkTheme = isSystemInDarkTheme()

    DisposableEffect(page.index) {
        onDispose { viewModel.releaseBitmap(page.index) }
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

        LaunchedEffect(page.index, widthPx) {
            viewModel.ensurePage(page.index, widthPx)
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
            val key = contentKey(paragraph.text)
            val id = "$target:$key"
            val translated = viewModel.translations[id] != null
            val stage = viewModel.stages[id]
            val isActive = active?.page == page.index && active.paragraphIndex == index && active.target == target
            val bar = when {
                translated -> BarKind.Translated
                isActive -> BarKind.Pending
                else -> BarKind.None
            }
            ParagraphOverlay(index, paragraph.rect, bar, stage)
        }

        // Tap a paragraph -> translate it; tap anywhere else -> translation options.
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(page.index, paragraphs, page.widthPt, page.heightPt) {
                    detectTapGestures { offset ->
                        val list = paragraphs
                        if (list == null || list.isEmpty()) {
                            viewModel.closeCard()
                            viewModel.openOptions()
                            return@detectTapGestures
                        }
                        val xPt = offset.x / size.width.coerceAtLeast(1) * page.widthPt
                        val yPt = offset.y / size.height.coerceAtLeast(1) * page.heightPt
                        val hit = list.indexOfFirst { p ->
                            val r = p.rect
                            xPt >= r[0] - 3f && xPt <= r[2] + 3f &&
                                yPt >= r[1] - 2.5f && yPt <= r[3] + 2.5f
                        }
                        if (hit >= 0) {
                            viewModel.tapParagraph(page.index, hit, list[hit])
                        } else {
                            viewModel.closeCard()
                            viewModel.openOptions()
                        }
                    }
                }
        )

        // Accent bars in the margin: blue for translated, orange for the picked paragraph.
        if (overlays != null) {
            val accent = if (darkTheme) Palette.AccentDark else Palette.AccentLight
            val pending = Palette.Pending
            Canvas(Modifier.matchParentSize()) {
                val barWidth = 3.dp.toPx()
                val offsetPx = 5.dp.toPx()
                for (overlay in overlays) {
                    val color = when (overlay.bar) {
                        BarKind.Translated -> accent
                        BarKind.Pending -> pending
                        BarKind.None -> continue
                    }
                    val r = overlay.rect
                    val top = r[1] * pxPerPt
                    val height = ((r[3] - r[1]) * pxPerPt).coerceAtLeast(8.dp.toPx())
                    val left = (r[0] * pxPerPt - offsetPx).coerceAtLeast(1.dp.toPx())
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(left, top),
                        size = Size(barWidth, height),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
                    )
                }
            }

            // A small chip beside a paragraph that is being translated or failed.
            val gapPx = with(density) { 4.dp.toPx() }
            val chipHeightPx = with(density) { 30.dp.toPx() }
            for (overlay in overlays) {
                val stage = overlay.stage ?: continue
                val r = overlay.rect
                val x = (r[0] * pxPerPt).roundToInt().coerceIn(4, (widthPx - 170).coerceAtLeast(4))
                val below = (r[3] * pxPerPt + gapPx).roundToInt()
                val y = if (below + chipHeightPx <= heightPx) below
                else (r[1] * pxPerPt - chipHeightPx - gapPx).roundToInt().coerceAtLeast(0)
                val paragraph = paragraphs?.getOrNull(overlay.index) ?: continue
                Box(
                    Modifier
                        .offset { IntOffset(x, y) }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { viewModel.tapParagraph(page.index, overlay.index, paragraph) }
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
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                is Stage.Failed -> {
                                    Text(
                                        "failed — tap to retry",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Palette.Error,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
