package com.denisbog.pdftranslate.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.Closeable
import java.io.File
import java.io.StringWriter
import kotlin.math.max
import kotlin.math.roundToInt

data class PageInfo(
    val index: Int,
    val widthPt: Float,
    val heightPt: Float,
    val rotation: Int,
)

/**
 * One open PDF: rasterises pages with PDFBox's renderer and extracts its text layer with
 * glyph positions. Not thread-safe — callers serialise access (the ViewModel uses a
 * single-threaded dispatcher for it).
 */
class PdfEngine(context: Context, file: File) : Closeable {
    private val document: PDDocument
    private val descriptor: ParcelFileDescriptor
    private val renderer: PdfRenderer
    val pageCount: Int
    val pages: List<PageInfo>

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
        document = PDDocument.load(file)
        descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(descriptor)
        pageCount = document.numberOfPages
        pages = (0 until pageCount).map { index ->
            val page = document.getPage(index)
            val box = page.cropBox ?: page.mediaBox
            val rotation = ((page.rotation % 360) + 360) % 360
            val wide = rotation == 90 || rotation == 270
            val w = box.width
            val h = box.height
            PageInfo(
                index = index,
                widthPt = if (wide) h else w,
                heightPt = if (wide) w else h,
                rotation = rotation,
            )
        }
    }

    /**
     * Rasterise one page with Android's native PDF renderer (PDFium): it draws the embedded
     * fonts correctly and uses a fixed bitmap size computed from the page's points.
     */
    fun renderPage(index: Int, scale: Float): Bitmap {
        val info = pages.getOrNull(index) ?: error("page ${index + 1} does not exist")
        val capped = scale.coerceIn(0.25f, 4.0f)
        val width = max((info.widthPt * capped).roundToInt(), 1)
        val height = max((info.heightPt * capped).roundToInt(), 1)
        val page = renderer.openPage(index)
        try {
            require(page.width > 0 && page.height > 0) { "page ${index + 1} has an empty page box" }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        } finally {
            page.close()
        }
    }

    /** Extract the page's text layer into reading-order paragraphs, in page points. */
    fun readParagraphs(index: Int): List<Paragraph> {
        val pageInfo = pages.getOrNull(index) ?: return emptyList()
        val glyphs = ArrayList<Glyph>(1024)
        val rotation = pageInfo.rotation
        val stripper = object : PDFTextStripper() {
            override fun processTextPosition(text: TextPosition) {
                val raw = text.unicode ?: return
                val unicode = raw.replace('\u00A0', ' ')
                if (unicode.isEmpty() || unicode.all { it.isISOControl() }) return
                val fontSize = text.fontSizeInPt
                val size = max(if (fontSize.isFinite() && fontSize > 0f) fontSize else text.heightDir, 1f)
                val w = max(text.widthDirAdj, 0.1f)
                val x = text.x
                val y = text.yDirAdj
                val fontName = text.font?.name ?: ""
                val fontId = fontName.hashCode().toLong() * 31L + text.font?.javaClass?.name?.hashCode()?.toLong().orZero()
                val x0: Float
                val y0: Float
                val x1: Float
                val y1: Float
                if (rotation == 90 || rotation == 270) {
                    // Rotated page: the display glyph runs along the other axis; keep a square
                    // box around the position so layout still groups it sensibly.
                    x0 = x - size * 0.8f
                    x1 = x + size * 0.2f
                    y0 = y
                    y1 = y + w
                } else {
                    x0 = x
                    x1 = x + w
                    y0 = y - size * 0.82f
                    y1 = y + size * 0.22f
                }
                glyphs.add(Glyph(unicode, x0, y0, x1, y1, fontId, fontName))
            }
        }
        stripper.setStartPage(index + 1)
        stripper.setEndPage(index + 1)
        stripper.writeText(document, StringWriter())
        return extractParagraphs(layoutGlyphs(glyphs))
    }

    private fun Long?.orZero(): Long = this ?: 0L

    override fun close() {
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
        runCatching { document.close() }
    }
}
