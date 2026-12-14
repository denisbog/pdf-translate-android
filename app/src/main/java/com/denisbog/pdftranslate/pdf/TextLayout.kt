package com.denisbog.pdftranslate.pdf

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One glyph of the page's text layer, in page view space (points, y down). */
data class Glyph(
    val text: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val font: Long,
    val fontName: String = "",
)

/** Text of one page in reading order, with line numbers and inferred word gaps. */
class PageText(
    val glyphs: List<Glyph>,
    val lineOf: IntArray,
    val spaceBefore: BooleanArray,
)

private class Segment(
    val idx: MutableList<Int>,
    var bbox: FloatArray,
    var h: Float,
) {
    fun cy(): Float = (bbox[1] + bbox[3]) / 2f
}

private fun union(a: FloatArray, b: FloatArray) {
    if (b[0] < a[0]) a[0] = b[0]
    if (b[1] < a[1]) a[1] = b[1]
    if (b[2] > a[2]) a[2] = b[2]
    if (b[3] > a[3]) a[3] = b[3]
}

private fun rectOf(g: Glyph) = floatArrayOf(g.x0, g.y0, g.x1, g.y1)

private fun isRtl(c: Char): Boolean {
    val u = c.code
    return (u in 0x0590..0x08FF) || (u in 0xFB1D..0xFDFF) || (u in 0xFE70..0xFEFF) ||
        (u in 0x10800..0x10FFF) || (u in 0x1E800..0x1EFFF)
}

private fun isComplex(c: Char): Boolean {
    val u = c.code
    return (u in 0x0300..0x036F) || (u in 0x0900..0x0DFF) || (u in 0x0E00..0x0EFF) ||
        (u in 0x1000..0x109F) || (u in 0x1780..0x17FF)
}

private fun isCjk(c: Char): Boolean {
    val u = c.code
    return (u in 0x2E80..0x9FFF) || (u in 0xAC00..0xD7AF) || (u in 0xF900..0xFAFF) ||
        (u in 0xFF00..0xFFEF) || (u in 0x20000..0x3134F) || (u in 0x1100..0x11FF)
}

/**
 * Reading-order layout, a port of the desktop app's `pdf::text::layout`: glyphs are grouped
 * into baseline segments, stacked into blocks, and the blocks are ordered column by column.
 */
fun layoutGlyphs(raw: List<Glyph>): PageText {
    // Drop fake-bold duplicates: the same character redrawn at (almost) the same place.
    val keep = BooleanArray(raw.size) { true }
    for (i in 1 until raw.size) {
        val g = raw[i]
        val h = max(g.y1 - g.y0, 0.1f)
        var j = i - 1
        val stop = max(0, i - 4)
        while (j >= stop) {
            val p = raw[j]
            if (keep[j] && p.text == g.text && abs(p.x0 - g.x0) < h * 0.2f && abs(p.y0 - g.y0) < h * 0.2f) {
                keep[i] = false
                break
            }
            j--
        }
    }
    val glyphs = if (keep.any { !it }) raw.filterIndexed { index, _ -> keep[index] } else raw
    val n = glyphs.size
    if (n == 0) return PageText(emptyList(), IntArray(0), BooleanArray(0))

    fun height(i: Int) = max(glyphs[i].y1 - glyphs[i].y0, 0.1f)
    fun cy(i: Int) = (glyphs[i].y0 + glyphs[i].y1) / 2f

    // 1. Segments in content order.
    val segs = ArrayList<Segment>()
    for (i in 0 until n) {
        val g = glyphs[i]
        val last = segs.lastOrNull()
        var cont = false
        if (last != null && last.idx.isNotEmpty()) {
            val p = last.idx.last()
            val ph = min(height(p), height(i))
            val gap = g.x0 - glyphs[p].x1
            cont = abs(cy(i) - cy(p)) < ph * 0.5f && gap < ph * 3.0f && g.x0 > glyphs[p].x0 - ph * 2.0f
        }
        if (cont && last != null) {
            last.idx.add(i)
            union(last.bbox, rectOf(g))
            last.h = max(last.h, height(i))
        } else {
            segs.add(Segment(mutableListOf(i), rectOf(g), height(i)))
        }
    }

    // Merge same-baseline segments that nearly touch.
    var merged = true
    while (merged) {
        merged = false
        outer@ for (a in segs.indices) {
            for (b in segs.indices) {
                if (a == b) continue
                val sa = segs[a]
                val sb = segs[b]
                val h = min(sa.h, sb.h)
                val gap = max(sb.bbox[0] - sa.bbox[2], sa.bbox[0] - sb.bbox[2])
                if (abs(sa.cy() - sb.cy()) < h * 0.3f && abs(sa.h / sb.h - 1f) < 0.35f && gap < h * 1.2f) {
                    val removed = segs.removeAt(b)
                    val ai = if (b < a) a - 1 else a
                    val target = segs[ai]
                    target.idx.addAll(removed.idx)
                    union(target.bbox, removed.bbox)
                    target.h = max(target.h, removed.h)
                    merged = true
                    break@outer
                }
            }
        }
    }
    for (s in segs) {
        s.idx.sortBy { glyphs[it].x0 }
    }

    // 2. Blocks.
    val byTop = (0 until segs.size).sortedBy { segs[it].bbox[1] }
    val blocks = ArrayList<Pair<MutableList<Int>, FloatArray>>()
    for (si in byTop) {
        val s = segs[si]
        val target = blocks.indexOfFirst { (members, bb) ->
            val m = members.last()
            val last = segs[m]
            val vgap = s.bbox[1] - last.bbox[3]
            val overlap = min(s.bbox[2], bb[2]) - max(s.bbox[0], bb[0])
            val minw = max(min(s.bbox[2] - s.bbox[0], bb[2] - bb[0]), 1f)
            vgap > -last.h * 0.5f && vgap < max(last.h, s.h) * 1.1f &&
                overlap > minw * 0.3f && abs(last.h / s.h - 1f) < 0.6f
        }
        if (target >= 0) {
            blocks[target].first.add(si)
            union(blocks[target].second, s.bbox)
        } else {
            blocks.add(mutableListOf(si) to s.bbox.copyOf())
        }
    }

    // 3. Block order.
    val remaining = (0 until blocks.size).toMutableList()
    val blockOrder = ArrayList<Int>()
    while (remaining.isNotEmpty()) {
        val top = remaining.minByOrNull { blocks[it].second[1] }!!
        val tb = blocks[top].second
        val pick = remaining
            .filter { c ->
                val cb = blocks[c].second
                val v = min(cb[3], tb[3]) - max(cb[1], tb[1])
                cb[2] <= tb[0] + 1.0f && v > 0.5f * min(cb[3] - cb[1], tb[3] - tb[1])
            }
            .minByOrNull { blocks[it].second[0] } ?: top
        remaining.remove(pick)
        blockOrder.add(pick)
    }

    // 4. Emit glyphs in reading order with line numbers and word gaps.
    val order = ArrayList<Int>(n)
    val lineOf = ArrayList<Int>(n)
    val spaceBefore = ArrayList<Boolean>(n)
    var line = 0
    for (b in blockOrder) {
        for (si in blocks[b].first) {
            val s = segs[si]
            val idx = s.idx.toMutableList()
            // Reverse right-to-left runs (visual -> logical).
            var k = 0
            while (k < idx.size) {
                if (glyphs[idx[k]].text.any(::isRtl)) {
                    var e = k
                    while (e + 1 < idx.size && (glyphs[idx[e + 1]].text.any(::isRtl) ||
                            (glyphs[idx[e + 1]].text.isBlank() && e + 2 < idx.size && glyphs[idx[e + 2]].text.any(::isRtl)))
                    ) {
                        e++
                    }
                    idx.subList(k, e + 1).reverse()
                    k = e + 1
                } else {
                    k++
                }
            }
            // Word gaps relative to this line's typical letter gap (handles tracking).
            val gaps = ArrayList<Float>()
            for (w in 1 until s.idx.size) {
                gaps.add(glyphs[s.idx[w]].x0 - glyphs[s.idx[w - 1]].x1)
            }
            gaps.sort()
            val typical = max(gaps.getOrNull(gaps.size / 3) ?: 0f, 0f)
            val threshold = max(typical + s.h * 0.15f, s.h * 0.15f)
            val spaces = BooleanArray(idx.size)
            for (w in 1 until s.idx.size) {
                val p = s.idx[w - 1]
                val c = s.idx[w]
                val gap = glyphs[c].x0 - glyphs[p].x1
                val pt = glyphs[p].text
                val ct = glyphs[c].text
                val cjk = pt.any(::isCjk) && ct.any(::isCjk) && gap < s.h * 0.5f
                val tightCluster = (pt.any(::isComplex) || ct.any(::isComplex)) && gap < s.h * 0.6f
                if (gap > threshold && !cjk && !tightCluster && pt.trim().isNotEmpty() && ct.trim().isNotEmpty()) {
                    val target = max(c, p)
                    val pos = idx.indexOf(target)
                    if (pos >= 0) spaces[pos] = true
                }
            }
            for (idxPos in idx.indices) {
                order.add(idx[idxPos])
                lineOf.add(line)
                spaceBefore.add(idxPos > 0 && spaces[idxPos])
            }
            line++
        }
    }
    val outGlyphs = order.map { glyphs[it] }
    return PageText(outGlyphs, lineOf.toIntArray(), spaceBefore.toBooleanArray())
}

/** Whitespace-normalised text, so re-extraction with different line breaks still matches. */
fun normalizedText(text: String): String =
    text.split(Regex("\\s+"))
        .filter { it.isNotEmpty() && !it.all { c -> c == '\u00AD' } }
        .joinToString(" ") { it.replace("\u00AD", "") }

/** FNV-1a 64 of the normalised text, as hex: the translation cache key. */
fun contentKey(text: String): String {
    var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325 as signed
    for (byte in normalizedText(text).toByteArray(Charsets.UTF_8)) {
        hash = hash xor (byte.toLong() and 0xffL)
        hash *= 0x100000001b3L
    }
    return java.lang.Long.toHexString(hash).padStart(16, '0')
}
