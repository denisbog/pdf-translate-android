package com.denisbog.pdftranslate.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle as ComposeFontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.denisbog.pdftranslate.ActiveCard
import com.denisbog.pdftranslate.Stage
import com.denisbog.pdftranslate.pdf.Paragraph
import com.denisbog.pdftranslate.pdf.TypefaceFamily
import com.denisbog.pdftranslate.pdf.typefaceFamily
import com.denisbog.pdftranslate.pdf.typefaceIsBold
import com.denisbog.pdftranslate.pdf.typefaceIsItalic
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The translation popup, drawn in the page's own coordinate space next to the selected
 * paragraph. Its content measure is the width of the paragraph's column (the popup adds its
 * own inner padding on both sides, so the text is not set narrower than the column); it sits
 * horizontally beside the paragraph when the whole popup fits on either side, otherwise
 * vertically below (or above when there is more room there). White paper, drop shadow, serif/sans/mono matching the
 * paragraph's own PDF font family and the paragraph's own type size and leading.
 */
@Composable
fun InlineTranslationPopup(
    modifier: Modifier = Modifier,
    pageWidthPt: Float,
    pageHeightPt: Float,
    pxPerPt: Float,
    paragraph: Paragraph,
    column: FloatArray,
    card: ActiveCard,
    translation: String?,
    stage: Stage?,
    onRetry: () -> Unit,
    /** Visible window in this page's base pixels: [left, top, right, bottom]; accounts for zoom/pan/scroll. */
    visibleRectProvider: () -> FloatArray,
) {
    val density = LocalDensity.current
    val delta = LocalDensity.current

    val family = when (typefaceFamily(card.fontName)) {
        TypefaceFamily.Serif -> FontFamily.Serif
        TypefaceFamily.Mono -> FontFamily.Monospace
        TypefaceFamily.Sans -> FontFamily.SansSerif
    }
    val fontWeight = if (typefaceIsBold(card.fontName)) FontWeight.SemiBold else FontWeight.Normal
    val fontStyle = if (typefaceIsItalic(card.fontName)) ComposeFontStyle.Italic else ComposeFontStyle.Normal

    // Same type size and leading as the paragraph on the page at the current zoom (the page
    // item itself is scaled by the pinch-zoom layer, as is the popup).
    val fontPx = paragraph.size * pxPerPt
    val fontSize = (fontPx / delta.density / delta.fontScale).sp
    val lineHeight = (fontSize.value * paragraph.lineSpacing.coerceIn(1.05f, 1.8f)).sp

    // The text content keeps the column's measure; add the inner padding on both sides to the
    // popup's outer width so the padding does not steal from the translation's line length.
    val paddingPt = 8f
    val contentWidthPt = max(column[1] - column[0], 36f)
    val popupWidthPt = contentWidthPt + paddingPt * 2f
    val popupWidthPx = (popupWidthPt * pxPerPt).roundToInt().coerceAtLeast(1)
    val popupWidthDp = with(density) { popupWidthPx.toDp() }
    val paddingDp = with(density) { (paddingPt * pxPerPt).toDp() }
    val cornerDp = with(density) { (4f * pxPerPt).toDp() }
    val elevationDp = with(density) { (10f * pxPerPt).toDp() }
    val gapPx = 10f * pxPerPt
    val edgePx = 4f * pxPerPt

    SubcomposeLayout(modifier) { constraints ->
        val pageW = constraints.maxWidth.toFloat()
        val pageH = constraints.maxHeight.toFloat()
        val maxPopupHeightPx = (pageH - 2f * edgePx).coerceAtLeast(1f).roundToInt()
        val maxPopupHeightDp = with(density) { maxPopupHeightPx.toDp() }

        val measurable = subcompose("translation-popup") {
            PopupSurface(
                width = popupWidthDp,
                maxHeight = maxPopupHeightDp,
                padding = paddingDp,
                corner = cornerDp,
                elevation = elevationDp,
                fontSize = fontSize,
                lineHeight = lineHeight,
                family = family,
                fontWeight = fontWeight,
                fontStyle = fontStyle,
                translation = translation,
                stage = stage,
                onRetry = onRetry,
            )
        }.first()
        val placeable = measurable.measure(
            Constraints(
                minWidth = popupWidthPx,
                maxWidth = popupWidthPx,
                maxHeight = maxPopupHeightPx,
            )
        )
        val w = placeable.width.toFloat()
        val h = placeable.height.toFloat()
        val paraLeft = paragraph.rect[0] * pxPerPt
        val paraRight = paragraph.rect[2] * pxPerPt
        val paraTop = paragraph.rect[1] * pxPerPt
        val paraBottom = paragraph.rect[3] * pxPerPt
        val colLeft = column[0] * pxPerPt

        // The zoomed/panned viewport only shows part of the page's base pixels; use the visible
        // window (intersected with the page) both for the horizontal-vs-vertical decision and to
        // keep the popup on screen at the current zoom level.
        val vis = visibleRectProvider()
        val pageLeft = edgePx
        val pageTop = edgePx
        val pageRight = pageW - edgePx
        val pageBottom = pageH - edgePx
        val visLeft = max(pageLeft, vis[0].coerceAtMost(pageRight))
        val visRight = min(pageRight, vis[2].coerceAtLeast(pageLeft))
        val visTop = max(pageTop, vis[1].coerceAtMost(pageBottom))
        val visBottom = min(pageBottom, vis[3].coerceAtLeast(pageTop))

        fun clampX(preferred: Float): Float {
            val minX = max(pageLeft, visLeft)
            val maxX = min(pageRight, visRight) - w
            return if (maxX >= minX) preferred.coerceIn(minX, maxX)
            else minX.coerceIn(pageLeft, (pageRight - w).coerceAtLeast(pageLeft))
        }

        fun clampY(preferred: Float): Float {
            val minY = max(pageTop, visTop)
            val maxY = min(pageBottom, visBottom) - h
            return if (maxY >= minY) preferred.coerceIn(minY, maxY)
            else minY.coerceIn(pageTop, (pageBottom - h).coerceAtLeast(pageTop))
        }

        // Horizontal placement if a full column-width popup fits beside the paragraph inside the
        // *visible* window (at the current zoom, a zoomed-in page has less horizontal room).
        val rightSpace = min(pageRight, visRight) - (paraRight + gapPx)
        val leftSpace = (paraLeft - gapPx) - max(pageLeft, visLeft)
        val fitsRight = rightSpace >= w
        val fitsLeft = leftSpace >= w
        var x: Float
        var y: Float
        if (fitsRight || fitsLeft) {
            x = if (fitsRight) paraRight + gapPx else paraLeft - gapPx - w
            y = paraTop
            x = clampX(x)
            y = clampY(y)
        } else {
            val below = paraBottom + gapPx
            val above = paraTop - gapPx - h
            val belowSpace = min(pageBottom, visBottom) - below
            val aboveSpace = above - max(pageTop, visTop)
            y = when {
                belowSpace >= h -> below
                aboveSpace >= h -> above
                belowSpace >= aboveSpace -> below
                else -> above
            }
            x = colLeft
            x = clampX(x)
            y = clampY(y)
        }

        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(x.roundToInt(), y.roundToInt())
        }
    }
}

@Composable
private fun PopupSurface(
    width: Dp,
    maxHeight: Dp,
    padding: Dp,
    corner: Dp,
    elevation: Dp,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    family: FontFamily,
    fontWeight: FontWeight,
    fontStyle: ComposeFontStyle,
    translation: String?,
    stage: Stage?,
    onRetry: () -> Unit,
) {
    val innerMaxHeight = (maxHeight - padding * 2).coerceAtLeast(1.dp)
    Surface(
        modifier = Modifier
            .width(width)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {},
        shape = RoundedCornerShape(corner),
        color = Color.White,
        shadowElevation = elevation,
    ) {
        Column(Modifier.padding(padding)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = innerMaxHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                when {
                    translation != null -> Text(
                        translation,
                        fontFamily = family,
                        fontWeight = fontWeight,
                        fontStyle = fontStyle,
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        color = Color(0xFF222226),
                    )
                    stage is Stage.Translating -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val spin = with(LocalDensity.current) { fontSize.toDp() * 1.1f }
                        CircularProgressIndicator(
                            modifier = Modifier.size(spin),
                            strokeWidth = 1.4.dp,
                            color = Palette.AccentLight,
                        )
                        Text(
                            "Translating…",
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            fontFamily = family,
                            color = Color(0xFF5E5E66),
                        )
                    }
                    stage is Stage.Failed -> Column {
                        Text(
                            "Translation failed: ${stage.error}",
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            fontFamily = family,
                            color = Palette.Error,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Retry",
                            fontSize = fontSize,
                            lineHeight = lineHeight,
                            fontFamily = family,
                            fontWeight = FontWeight.SemiBold,
                            color = Palette.AccentLight,
                            modifier = Modifier.clickable { onRetry() },
                        )
                    }
                    else -> Text(
                        "Long-press the paragraph to translate.",
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontFamily = family,
                        color = Color(0xFF5E5E66),
                    )
                }
            }
        }
    }
}
