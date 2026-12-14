package com.denisbog.pdftranslate.pdf

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** One line of a paragraph: text and box in page view space (points, y down). */
data class Line(
    val text: String,
    val rect: FloatArray,
    val fontStart: Long,
    val fontEnd: Long,
    val fontName: String = "",
) {
    fun height(): Float = max(rect[3] - rect[1], 0.1f)
}

enum class Kind { Body, Display, Caption }

/** The typographic family a PDF font name names, mirroring the desktop app's typeface.rs. */
enum class TypefaceFamily { Serif, Sans, Mono }

private val SERIF_TOKENS = listOf(
    "serif", "slab", "times", "georgia", "garamond", "charter", "roman", "minion", "caslon",
    "baskerville", "didot", "antiqua", "palatino", "cambria", "constantia", "bookman", "bodoni",
    "cochin", "newcm", "cmu", "computer modern", "cmr",
)
private val MONO_TOKENS = listOf("mono", "courier", "consol", "typewriter", "menlo")
private val SANS_TOKENS = listOf(
    "sans", "helvetica", "arial", "grotesk", "grotesque", "gothic", "franklin", "futura",
    "avenir", "roboto", "inter", "univers", "akkurat", "din", "frutiger", "system",
)

fun typefaceFamily(fontName: String): TypefaceFamily {
    val name = fontName.lowercase()
    if (SERIF_TOKENS.any { name.contains(it) }) return TypefaceFamily.Serif
    if (MONO_TOKENS.any { name.contains(it) }) return TypefaceFamily.Mono
    if (SANS_TOKENS.any { name.contains(it) }) return TypefaceFamily.Sans
    return TypefaceFamily.Sans
}

fun typefaceIsBold(fontName: String): Boolean {
    val name = fontName.lowercase()
    return listOf("bold", "black", "heavy", "semibold", "demi", "extrabold").any { name.contains(it) }
}

fun typefaceIsItalic(fontName: String): Boolean {
    val name = fontName.lowercase()
    return name.contains("italic") || name.contains("oblique")
}

/** A paragraph of the document: the unit a translation is requested for. */
data class Paragraph(
    val text: String,
    val rect: FloatArray,
    val size: Float,
    val lineSpacing: Float,
    val lines: List<Line>,
    val kind: Kind,
    val fontName: String = "",
) {
    val isBody: Boolean get() = kind == Kind.Body
}

private fun Line.top() = rect[1]
private fun Line.left() = rect[0]
private fun Line.right() = rect[2]
private fun Line.bottom() = rect[3]

private fun linesOf(page: PageText): MutableList<Line> {
    val lines = ArrayList<Line>()
    val glyphs = page.glyphs
    var start = 0
    for (i in 1..glyphs.size) {
        val boundary = i == glyphs.size || page.lineOf.getOrElse(i) { -1 } != page.lineOf.getOrElse(start) { -1 }
        if (!boundary) continue
        if (i > start) pushLinePieces(page, start, i, lines)
        start = i
    }
    return lines
}

private fun pushLinePieces(page: PageText, start: Int, end: Int, out: MutableList<Line>) {
    var piece = start
    val glyphs = page.glyphs
    for (i in (start + 1) until end) {
        val previous = glyphs[i - 1]
        val glyph = glyphs[i]
        val height = max(max(previous.y1 - previous.y0, glyph.y1 - glyph.y0), 0.1f)
        val gap = glyph.x0 - previous.x1
        val gutter = gap > max(height * 0.8f, 4.5f)
        val jumpBack = previous.x0 - glyph.x0 > height * 3.0f
        if (gutter || jumpBack) {
            pushPiece(page, piece, i, out)
            piece = i
        }
    }
    pushPiece(page, piece, end, out)
}

private fun pushPiece(page: PageText, start: Int, end: Int, out: MutableList<Line>) {
    if (start >= end) return
    val glyphs = page.glyphs
    var x0 = glyphs[start].x0
    var y0 = glyphs[start].y0
    var x1 = glyphs[start].x1
    var y1 = glyphs[start].y1
    val text = StringBuilder()
    for (i in start until end) {
        val g = glyphs[i]
        if (g.x0 < x0) x0 = g.x0
        if (g.y0 < y0) y0 = g.y0
        if (g.x1 > x1) x1 = g.x1
        if (g.y1 > y1) y1 = g.y1
        if (i > start && page.spaceBefore.getOrElse(i) { false } && !text.endsWith(" ")) {
            text.append(' ')
        }
        text.append(g.text)
    }
    if (text.isNotBlank()) {
        out.add(
            Line(
                text.toString(),
                floatArrayOf(x0, y0, x1, y1),
                glyphs[start].font,
                glyphs[end - 1].font,
                glyphs[start].fontName,
            )
        )
    }
}

private fun isFurniture(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.length > 8) return false
    return trimmed.all { it.isDigit() || it == '-' || it == '.' || it == '/' || it == ' ' }
}

private fun isRotated(line: Line): Boolean {
    val width = line.right() - line.left()
    val height = line.bottom() - line.top()
    if (!(height > width * 3.0f && height > 30f)) return false
    return line.text.none { c ->
        val u = c.code
        (u in 0x2E80..0x9FFF) || (u in 0xAC00..0xD7AF) || (u in 0xF900..0xFAFF) || (u in 0x20000..0x3134F)
    }
}

private fun typicalGap(lines: List<Line>): Float {
    val gaps = ArrayList<Float>()
    for (i in 1 until lines.size) {
        val first = lines[i - 1]
        val second = lines[i]
        val overlap = min(first.right(), second.right()) - max(first.left(), second.left())
        if (overlap > min(first.right() - first.left(), second.right() - second.left()) * 0.3f) {
            val gap = second.top() - first.bottom()
            if (gap >= 0f && gap < (first.height() + second.height()) * 1.5f) gaps.add(gap)
        }
    }
    if (gaps.isEmpty()) return 2f
    gaps.sort()
    return gaps[gaps.size / 2]
}

private const val TERMINATORS = ".!?…。！？"
private const val CLOSERS = "\"'\u201D\u2019\u00BB\u00AB\u203A)]}\u300D\u300F"
private const val OPENERS = "\"'\u201C\u2018\u201E\u00BB\u00AB\u2039([\u300C\u300E"

private fun isHyphen(c: Char): Boolean = when (c) {
    '-', '\u2010', '\u2011', '\u2012', '\u00AD' -> true
    else -> false
}

private fun lastSignificant(text: String): Char? {
    var end = text.trimEnd().length
    val s = text.trimEnd()
    while (end > 0 && CLOSERS.indexOf(s[end - 1]) >= 0) end--
    return if (end > 0) s[end - 1] else null
}

private fun firstSignificant(text: String): Char? {
    val s = text.trimStart().trimStart { OPENERS.indexOf(it) >= 0 }
    return s.firstOrNull()
}

private fun withoutByline(text: String): String {
    val trimmed = text.trimEnd()
    val idx = trimmed.indexOfLast { it.isWhitespace() }
    if (idx < 0) return trimmed
    val tail = trimmed.substring(idx + 1)
    val size = tail.length
    if (size in 2..4 && tail.all { it in 'A'..'Z' }) return trimmed.substring(0, idx).trimEnd()
    return trimmed
}

fun endsSentence(text: String): Boolean {
    val last = lastSignificant(withoutByline(text)) ?: return true
    return TERMINATORS.indexOf(last) >= 0
}

private fun startsNewParagraph(current: List<Line>, line: Line, typical: Float): Boolean {
    val prev = current.lastOrNull() ?: return true
    val ph = prev.height()
    val lh = line.height()
    if (!(ph > 0f && lh > 0f)) return true
    val lefts = current.map { it.left() }.sorted()
    val paraLeft = lefts[(lefts.size - 1) / 2]
    val paraRight = current.maxOf { it.right() }
    if (lh * 2f >= ph && ph * 2f >= lh &&
        abs(line.top() - prev.top()) <= min(lh, ph) * 0.5f &&
        line.left() >= prev.right() - lh && line.left() - prev.right() <= min(lh, ph) * 2f
    ) return false
    if (ph > lh * 1.6f && prev.right() - prev.left() > ph &&
        line.top() < prev.bottom() - lh * 0.4f && line.top() > prev.top() - ph
    ) return false
    if (endsSentence(prev.text) && prev.fontEnd != line.fontStart) return true
    val gap = line.top() - prev.bottom()
    if (gap < -max(ph, lh)) return true
    if (gap > max(typical * 2f, ph * 0.3f)) return true
    if (abs(lh - ph) > ph * 0.28f) return true
    if (prev.right() < paraRight - lh * 2f && line.left() <= paraLeft + lh) return true
    if (line.left() > paraLeft + lh) return true
    if (current.size >= 2 && line.left() < paraLeft - lh * 1.5f) return true
    val overlap = min(line.right(), paraRight) - max(line.left(), paraLeft)
    return overlap <= 0f
}

private fun endsWithHyphen(out: String): Boolean = out.lastOrNull()?.let(::isHyphen) ?: false

private fun joinPiece(out: StringBuilder, piece: String) {
    val c = piece.firstOrNull()
    when {
        c != null && c.isLowerCase() && endsWithHyphen(out.toString()) -> {
            out.deleteCharAt(out.length - 1)
        }
        c != null && endsWithHyphen(out.toString()) -> {
            if (out.endsWith("\u00AD")) {
                out.deleteCharAt(out.length - 1)
                out.append('-')
            }
        }
        else -> out.append(' ')
    }
    out.append(piece)
}

private fun cleanSoftHyphens(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\u00AD' && i + 1 < text.length) {
            if (text[i + 1].isUpperCase()) out.append('-')
        } else {
            out.append(c)
        }
        i++
    }
    return out.toString()
}

fun joinLines(lines: List<Line>): String {
    val out = StringBuilder()
    for ((i, line) in lines.withIndex()) {
        val piece = line.text.trim()
        if (i > 0) joinPiece(out, piece) else out.append(piece)
    }
    return cleanSoftHyphens(out.toString())
}

private fun toParagraph(lines: List<Line>): Paragraph? {
    if (lines.isEmpty()) return null
    val text = joinLines(lines)
    if (text.trim().length < 2) return null
    val rect = lines[0].rect.copyOf()
    for (i in 1 until lines.size) {
        val r = lines[i].rect
        if (r[0] < rect[0]) rect[0] = r[0]
        if (r[1] < rect[1]) rect[1] = r[1]
        if (r[2] > rect[2]) rect[2] = r[2]
        if (r[3] > rect[3]) rect[3] = r[3]
    }
    val heights = lines.map { it.height() }.sorted()
    val size = heights[heights.size / 2]
    val lineSpacing = if (lines.size >= 2) {
        val step = (lines.last().top() - lines.first().top()) / (lines.size - 1).toFloat()
        (step / size).coerceIn(1.0f, 2.5f)
    } else 1.35f
    val fontName = lines.firstOrNull { it.fontName.isNotBlank() }?.fontName.orEmpty()
    return Paragraph(text, rect, size, lineSpacing, lines, Kind.Body, fontName)
}

private fun columnRoot(parent: IntArray, start: Int): Int {
    var index = start
    while (parent[index] != index) {
        parent[index] = parent[parent[index]]
        index = parent[index]
    }
    return index
}

/** The columns of a page, as horizontal extents left to right. */
fun detectColumns(lines: List<Line>): List<FloatArray> {
    if (lines.isEmpty()) return emptyList()
    val starts = lines.map { it.left() }.sorted()
    val lefts = ArrayList<Float>()
    val counts = ArrayList<Int>()
    var index = 0
    while (index < starts.size) {
        val begin = index
        while (index < starts.size && starts[index] - starts[begin] <= 3.0f) index++
        var sum = 0f
        for (k in begin until index) sum += starts[k]
        lefts.add(sum / (index - begin))
        counts.add(index - begin)
    }
    val minCount = max(ceil(lines.size * 0.05f).toInt(), 2)
    val margins = ArrayList<Float>()
    val slotCounts = ArrayList<Int>()
    for (i in lefts.indices) {
        if (counts[i] >= minCount) {
            margins.add(lefts[i])
            slotCounts.add(counts[i])
        }
    }
    if (margins.isEmpty()) {
        margins.add(starts[0])
        slotCounts.add(lines.size)
    }

    fun nearest(line: Line): Int {
        var best = 0
        var bestDist = Float.POSITIVE_INFINITY
        for (slot in margins.indices) {
            val d = abs(line.left() - margins[slot])
            if (d < bestDist) {
                bestDist = d
                best = slot
            }
        }
        return best
    }

    val slots = margins.size
    val startsPerSlot = List(slots) { ArrayList<Float>() }
    val endsPerSlot = List(slots) { ArrayList<Float>() }
    for (line in lines) {
        val slot = nearest(line)
        startsPerSlot[slot].add(line.left())
        endsPerSlot[slot].add(line.right())
    }
    val range = Array(slots) { floatArrayOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY) }
    for (slot in 0 until slots) {
        if (startsPerSlot[slot].isEmpty()) continue
        startsPerSlot[slot].sort()
        endsPerSlot[slot].sort()
        range[slot] = floatArrayOf(
            startsPerSlot[slot][startsPerSlot[slot].size / 2],
            endsPerSlot[slot][endsPerSlot[slot].size / 2],
        )
    }
    val parent = IntArray(slots) { it }
    for (a in 0 until slots) {
        for (b in (a + 1) until slots) {
            if (!range[a][0].isFinite() || !range[b][0].isFinite()) continue
            val overlap = min(range[a][1], range[b][1]) - max(range[a][0], range[b][0])
            val narrow = min(range[a][1] - range[a][0], range[b][1] - range[b][0])
            if (narrow > 0f && overlap > narrow * 0.5f) {
                val ra = columnRoot(parent, a)
                val rb = columnRoot(parent, b)
                if (ra != rb) parent[ra] = rb
            }
        }
    }
    val merged = ArrayList<FloatArray>()
    val mergedCount = ArrayList<Int>()
    val which = IntArray(slots) { -1 }
    for (slot in 0 until slots) {
        if (!range[slot][0].isFinite()) continue
        val root = columnRoot(parent, slot)
        if (which[root] == -1) {
            which[root] = merged.size
            merged.add(floatArrayOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY))
            mergedCount.add(0)
        }
        val target = which[root]
        merged[target][0] = min(merged[target][0], range[slot][0])
        merged[target][1] = max(merged[target][1], range[slot][1])
        mergedCount[target] += slotCounts[slot]
    }
    val strong = merged.indices.filter { mergedCount[it] >= 3 }.map { merged[it] }
    val columns = (if (strong.isEmpty()) merged else strong).sortedBy { it[0] }
    return columns
}

fun columnOfRect(rect: FloatArray, columns: List<FloatArray>): Int? {
    var covered = 0
    for (column in columns) {
        val overlap = min(rect[2], column[1]) - max(rect[0], column[0])
        val width = max(column[1] - column[0], 1f)
        if (overlap > width * 0.3f) covered++
    }
    if (covered >= 2) return null
    var best = 0
    var bestDist = Float.POSITIVE_INFINITY
    for ((slot, column) in columns.withIndex()) {
        val d = abs(rect[0] - column[0])
        if (d < bestDist) {
            bestDist = d
            best = slot
        }
    }
    return if (columns.isEmpty()) 0 else best
}

private fun lineOverlapsColumn(line: Line, column: FloatArray): Boolean =
    min(line.right(), column[1]) - max(line.left(), column[0]) > 0f

/** Reading order for a page's lines: top-to-bottom in a column, left-to-right across columns. */
fun orderLines(input: List<Line>): List<Line> {
    val count = input.size
    if (count < 4) return input
    val columns = detectColumns(input)
    if (columns.size < 2) {
        return input.sortedWith(compareBy<Line> { it.top() }.thenBy { it.left() })
    }
    val columnOf = input.map { columnOfRect(it.rect, columns) }
    val separator = columnOf.map { it == null }
    val spanning = input.indices.filter { separator[it] }
    val heights = input.map { it.height() }.sorted()
    val typicalHeight = max(heights[heights.size / 2], 0.1f)
    fun headline(index: Int) = input[index].height() > typicalHeight * 1.5f
    fun coversTwo(index: Int) = columns.count { lineOverlapsColumn(input[index], it) } >= 2
    fun blocker(index: Int) = !isRotated(input[index]) && headline(index) && (separator[index] || coversTwo(index))
    val blockers = input.indices.filter { blocker(it) }
    val top = input.minOf { it.top() }
    val bottom = input.maxOf { it.bottom() }
    fun header(index: Int) = separator[index] && input[index].top() <= top + (bottom - top) * 0.15f
    val bandOf = IntArray(count) { index ->
        val line = input[index]
        var bands = 0
        for (other in spanning + blockers) {
            if (other == index) continue
            val span = input[other]
            if (header(other)) {
                if (!separator[index]) bands++
            } else if (blocker(other)) {
                val splits = columns.indices.any { column ->
                    lineOverlapsColumn(span, columns[column]) && input.indices.any { j ->
                        j != other && columnOf[j] == column && input[j].bottom() <= span.top() &&
                            input[j].top() > top + (bottom - top) * 0.15f && input[j].height() >= typicalHeight
                    }
                }
                if (splits && line.top() >= span.top() - line.height() * 2f) bands++
            }
        }
        bands
    }
    val bands = (bandOf.maxOrNull() ?: 0) + 1
    val out = ArrayList<Line>(count)
    for (band in 0 until bands) {
        val members = input.indices.filter { bandOf[it] == band && !separator[it] }
            .sortedWith(compareBy<Int> { columnOf[it] }.thenBy { input[it].top() }.thenBy { input[it].left() })
        for (index in members) out.add(input[index])
        val separators = input.indices.filter { bandOf[it] == band && separator[it] }
            .sortedWith(compareBy<Int> { input[it].top() }.thenBy { input[it].left() })
        for (index in separators) out.add(input[index])
    }
    return out
}

private fun bodySize(paragraphs: List<Paragraph>): Float {
    val buckets = ArrayList<Triple<Int, Int, Float>>()
    for (p in paragraphs) {
        val key = Math.round(p.size * 2f)
        val weight = max(p.text.length, 1)
        val found = buckets.indexOfFirst { it.first == key }
        if (found >= 0) {
            val (k, total, sum) = buckets[found]
            buckets[found] = Triple(k, total + weight, sum + p.size * weight)
        } else {
            buckets.add(Triple(key, weight, p.size * weight))
        }
    }
    val best = buckets.maxByOrNull { it.second } ?: return 10f
    return best.third / best.second
}

private fun classify(paragraphs: MutableList<Paragraph>) {
    if (paragraphs.isEmpty()) return
    val body = bodySize(paragraphs)
    var top = Float.POSITIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    var block = false
    for (p in paragraphs) {
        if (p.size >= body * 0.92f && p.size <= body * 1.25f) {
            block = true
            top = min(top, p.rect[1])
            bottom = max(bottom, p.rect[3])
        }
    }
    if (!block) {
        for (p in paragraphs) {
            top = min(top, p.rect[1])
            bottom = max(bottom, p.rect[3])
        }
    }
    val margin = body * 2f
    val out = ArrayList<Paragraph>()
    for (p in paragraphs) {
        val width = p.rect[2] - p.rect[0]
        val height = p.rect[3] - p.rect[1]
        val characters = p.text.length
        val lettersAreCaps = p.text.filter { it.isLetter() }.all { it.isUpperCase() }
        val atMargin = p.rect[1] <= top + margin || p.rect[3] >= bottom - margin
        val degenerate = width < body * 0.9f && height > body * 4f
        val label = characters <= 60 && lettersAreCaps
        val kicker = p.lines.size <= 1 && characters <= 80 && p.size - body > max(body * 0.02f, 0.15f)
        val furniture = degenerate || (atMargin && characters <= 60 && (p.size < body * 0.9f || lettersAreCaps))
        if (furniture) continue
        val kind = when {
            label || kicker || p.size > body * 1.25f -> Kind.Display
            body - p.size > max(body * 0.05f, 0.45f) -> Kind.Caption
            else -> Kind.Body
        }
        out.add(p.copy(kind = kind))
    }
    paragraphs.clear()
    paragraphs.addAll(out)
}

private fun mergeSplitParagraphs(paragraphs: MutableList<Paragraph>, columns: List<FloatArray>, typical: Float) {
    val out = ArrayList<Paragraph>(paragraphs.size)
    for (paragraph in paragraphs) {
        val firstLeft = paragraph.lines.firstOrNull()?.left() ?: paragraph.rect[0]
        var candidate = -1
        for (index in out.indices.reversed()) {
            val last = out[index]
            val lefts = last.lines.map { it.left() }.sorted()
            val blockLeft = lefts.getOrNull((lefts.size - 1) / 2) ?: last.rect[0]
            val gap = paragraph.rect[1] - last.rect[3]
            val sameBlock = columnOfRect(last.rect, columns) == columnOfRect(paragraph.rect, columns) &&
                abs(paragraph.size - last.size) <= last.size * 0.1f &&
                gap >= -last.size && gap <= max(typical * 2f, last.size * 0.3f) &&
                abs(firstLeft - blockLeft) <= last.size &&
                !(endsSentence(last.text) && last.lines.lastOrNull()?.fontEnd != paragraph.lines.firstOrNull()?.fontStart)
            if (sameBlock) {
                candidate = index
                break
            }
        }
        if (candidate >= 0) {
            val last = out[candidate]
            val mergedLines = last.lines + paragraph.lines
            val merged = toParagraph(mergedLines)
            if (merged != null) out[candidate] = merged
        } else {
            out.add(paragraph)
        }
    }
    paragraphs.clear()
    paragraphs.addAll(out)
}

private fun alignToColumns(paragraphs: MutableList<Paragraph>, columns: List<FloatArray>) {
    val snap = 2.5f
    if (columns.isEmpty()) return
    for (i in paragraphs.indices) {
        val p = paragraphs[i]
        val left = p.rect[0]
        val nearest = columns.map { it[0] }.minByOrNull { abs(left - it) } ?: continue
        if (abs(left - nearest) <= snap) {
            val rect = p.rect.copyOf()
            rect[0] = nearest
            paragraphs[i] = p.copy(rect = rect)
        }
    }
}

/** Paragraphs of one page, in reading order: the mobile port of the desktop extractor. */
fun extractParagraphs(page: PageText): List<Paragraph> {
    val out = ArrayList<Paragraph>()
    var current = ArrayList<Line>()
    val raw = linesOf(page)
    val columns = detectColumns(raw)
    val lines = orderLines(raw)
    val typical = typicalGap(lines)
    for (line in lines) {
        if (isRotated(line)) continue
        if (isFurniture(line.text)) {
            toParagraph(current)?.let { out.add(it) }
            current = ArrayList()
            continue
        }
        if (current.isNotEmpty() && startsNewParagraph(current, line, typical)) {
            toParagraph(current)?.let { out.add(it) }
            current = ArrayList()
        }
        current.add(line)
    }
    toParagraph(current)?.let { out.add(it) }
    mergeSplitParagraphs(out, columns, typical)
    alignToColumns(out, columns)
    classify(out)
    return out
}
