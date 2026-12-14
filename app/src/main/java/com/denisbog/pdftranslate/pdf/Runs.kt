package com.denisbog.pdftranslate.pdf

import kotlin.math.abs
import kotlin.math.max

/** One paragraph fragment of a sentence run. */
data class RunPart(val page: Int, val paragraphIndex: Int)

/** A sentence run: one or more paragraphs (across columns and pages) translated as one unit. */
data class SentenceRun(
    val key: String,
    val text: String,
    val parts: List<RunPart>,
)

/** Stable location key for a paragraph in a document. */
fun locKey(page: Int, paragraphIndex: Int): Long =
    (page.toLong() shl 32) or (paragraphIndex.toLong() and 0xffffffffL)

private const val TERMINATORS = ".!?…。！？"
private const val CLOSERS = "\"'\u201D\u2019\u00BB\u00AB\u203A)]}\u300D\u300F"
private const val OPENERS = "\"'\u201C\u2018\u201E\u00BB\u00AB\u2039([\u300C\u300E"

private fun isHyphen(c: Char): Boolean = when (c) {
    '-', '\u2010', '\u2011', '\u2012', '\u00AD' -> true
    else -> false
}

private fun isJoiningPunctuation(c: Char): Boolean =
    c == ',' || c == ';' || c == ':' || c == '\u2013' || c == '\u2014' ||
        c == '(' || c == '[' || c == '\u00AB'

private fun lastSignificant(text: String): Char? {
    val s = text.trimEnd()
    var end = s.length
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
    if (tail.length in 2..4 && tail.all { it in 'A'..'Z' }) return trimmed.substring(0, idx).trimEnd()
    return trimmed
}

private fun sentenceClosed(text: String): Boolean {
    val last = lastSignificant(withoutByline(text)) ?: return true
    return TERMINATORS.indexOf(last) >= 0
}

private fun sameTypeSize(above: Paragraph, below: Paragraph): Boolean =
    abs(below.size - above.size) <= above.size * 0.08f

/**
 * Whether two adjacent body paragraphs on one page are actually one paragraph/sentence cut by
 * a column break (or by layout). A fragment at the top of the next column may start with a
 * capital (German nouns) and still continue the sentence.
 */
private fun isColumnBoundary(above: Paragraph, below: Paragraph): Boolean {
    val leftShift = below.rect[0] - above.rect[0]
    val heightDiff = above.rect[1] - below.rect[1]
    return abs(leftShift) > max(above.size * 2.5f, 24f) || heightDiff > above.size * 2f
}

private fun continuesWithinPage(above: Paragraph, below: Paragraph): Boolean {
    if (sentenceClosed(above.text)) return false
    if (!sameTypeSize(above, below)) return false
    val last = lastSignificant(above.text) ?: return false
    val boundary = isColumnBoundary(above, below)
    if (boundary) {
        // At a column top the next word can be a capitalised German noun or a continuation.
        return isHyphen(last) || isJoiningPunctuation(last) || last.isLetter()
    }
    // Same column: extra leading marks a new paragraph rather than a wrapped tail.
    val gap = below.rect[1] - above.rect[3]
    val normal = above.size * max(above.lineSpacing - 1f, 0.3f)
    if (gap > normal * 1.6f) return false
    if (isHyphen(last) || isJoiningPunctuation(last)) return true
    return firstSignificant(below.text)?.isLowerCase() == true
}

private fun continuesAcrossPage(above: Paragraph, below: Paragraph): Boolean {
    if (sentenceClosed(above.text)) return false
    if (!sameTypeSize(above, below)) return false
    val last = lastSignificant(above.text) ?: return false
    if (isHyphen(last) || isJoiningPunctuation(last)) return true
    return last.isLetter() && !last.isUpperCase()
}

private fun joinPiece(out: StringBuilder, piece: String) {
    val c = piece.firstOrNull()
    val endsHyphen = out.lastOrNull()?.let(::isHyphen) ?: false
    if (c != null && c.isLowerCase() && endsHyphen) {
        out.deleteCharAt(out.length - 1)
    } else if (c != null && endsHyphen) {
        if (out.endsWith("\u00AD")) {
            out.deleteCharAt(out.length - 1)
            out.append('-')
        }
    } else {
        out.append(' ')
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

private fun joinRunText(pieces: List<String>): String {
    val out = StringBuilder()
    for ((index, raw) in pieces.withIndex()) {
        val piece = raw.trim()
        if (index == 0) out.append(piece) else joinPiece(out, piece)
    }
    return cleanSoftHyphens(out.toString())
}

private fun firstBodyIndex(paragraphs: List<Paragraph>): Int =
    paragraphs.indexOfFirst { it.kind == Kind.Body }

private fun lastBodyIndex(paragraphs: List<Paragraph>): Int =
    paragraphs.indexOfLast { it.kind == Kind.Body }

/** Same-page spans: for each paragraph index, the body span (first..last) it belongs to. */
private fun samePageSpans(paragraphs: List<Paragraph>): Array<IntRange> {
    val count = paragraphs.size
    val spans = Array(count) { it..it }
    val body = paragraphs.indices.filter { paragraphs[it].kind == Kind.Body }
    if (body.isEmpty()) return spans
    val on = BooleanArray(body.size)
    for (slot in 0 until body.size - 1) {
        val i = body[slot]
        val j = body[slot + 1]
        val above = paragraphs[i]
        val below = paragraphs[j]
        // A display separator (headline sized) between the fragments breaks the run.
        val separated = (i + 1 until j).any { paragraphs[it].kind == Kind.Display && paragraphs[it].size > above.size * 1.5f }
        if (!separated && continuesWithinPage(above, below)) on[slot] = true
    }
    var start = 0
    for (slot in body.indices) {
        if (slot > 0 && !on[slot - 1]) start = slot
        val s = body[start]
        var endSlot = slot
        while (endSlot + 1 < body.size && on[endSlot]) endSlot++
        val e = body[endSlot]
        // Fill every body slot in this run with the same span (the walk may be called per slot).
        for (k in slot..endSlot) {
            val idx = body[k]
            spans[idx] = (s..e)
        }
    }
    return spans
}

/**
 * Resolve the sentence run containing paragraph [paragraphIndex] on [page].
 * Only paragraphs of loaded pages are considered; a run that would continue on an unloaded
 * page ends at the page boundary until that page's text is loaded.
 */
fun resolveRun(
    loaded: Map<Int, List<Paragraph>>,
    page: Int,
    paragraphIndex: Int,
    maxPages: Int = 4,
): SentenceRun? {
    val paragraphs = loaded[page] ?: return null
    val paragraph = paragraphs.getOrNull(paragraphIndex) ?: return null
    if (paragraph.kind != Kind.Body) {
        val loc = RunPart(page, paragraphIndex)
        return SentenceRun(contentKey(paragraph.text), paragraph.text, listOf(loc))
    }
    val spans = samePageSpans(paragraphs)
    var firstPage = page
    var firstIndex = spans[paragraphIndex].first
    var lastPage = page
    var lastIndex = spans[paragraphIndex].last

    // Extend backwards across a page break.
    var guard = 0
    while (guard++ < maxPages) {
        val firstBody = firstBodyIndex(paragraphs)
        if (firstIndex != firstBody) break
        val prevPage = firstPage - 1
        val prevParas = loaded[prevPage] ?: break
        val prevLast = lastBodyIndex(prevParas)
        if (prevLast < 0) break
        val prevFirst = firstBodyIndex(prevParas)
        if (prevFirst < 0) break
        if (!continuesAcrossPage(prevParas[prevLast], paragraphs[firstIndex])) break
        val prevSpans = samePageSpans(prevParas)
        firstPage = prevPage
        firstIndex = prevSpans[prevLast].first
        break
    }

    // Extend forwards across a page break.
    guard = 0
    var curPage = page
    while (guard++ < maxPages) {
        val curParas = loaded[curPage] ?: break
        val lastBody = lastBodyIndex(curParas)
        val spansCur = samePageSpans(curParas)
        val curSpanLast = if (curPage == lastPage) lastIndex else spansCur.getOrNull(lastIndex)?.last ?: lastIndex
        if (curSpanLast != lastBody) break
        val nextPage = curPage + 1
        val nextParas = loaded[nextPage] ?: break
        val nextFirst = firstBodyIndex(nextParas)
        if (nextFirst < 0) break
        if (!continuesAcrossPage(curParas[curSpanLast], nextParas[nextFirst])) break
        val nextSpans = samePageSpans(nextParas)
        lastPage = nextPage
        lastIndex = nextSpans[nextFirst].last
        curPage = nextPage
    }

    val parts = ArrayList<RunPart>()
    for (p in firstPage..lastPage) {
        val paras = loaded[p] ?: continue
        val from: Int
        val to: Int
        if (p == firstPage) from = firstIndex else from = samePageSpans(paras).getOrNull(firstBodyIndex(paras))?.first ?: 0
        if (p == lastPage) to = lastIndex else to = lastBodyIndex(paras)
        // Only body fragments take part in the run (captions/display lines between them are
        // stepped over, as in the desktop app).
        for (i in from..to) {
            if (paras.getOrNull(i)?.kind == Kind.Body) parts.add(RunPart(p, i))
        }
    }
    // Ensure the clicked fragment is included even if a span calculation skipped it.
    if (parts.none { it.page == page && it.paragraphIndex == paragraphIndex }) {
        parts.add(RunPart(page, paragraphIndex))
        parts.sortWith(compareBy<RunPart> { it.page }.thenBy { it.paragraphIndex })
    }
    val pieces = parts.mapNotNull { part -> loaded[part.page]?.getOrNull(part.paragraphIndex)?.text }
    if (pieces.isEmpty()) return null
    val text = joinRunText(pieces)
    return SentenceRun(contentKey(text), text, parts)
}

/** Runs for every paragraph of [page], considering the currently loaded pages. */
fun resolvePageRuns(loaded: Map<Int, List<Paragraph>>, page: Int): Map<Long, SentenceRun> {
    val paragraphs = loaded[page] ?: return emptyMap()
    val spans = samePageSpans(paragraphs)
    val out = HashMap<Long, SentenceRun>()
    // Compute a full run once per body span, and reuse it for every fragment of that span.
    for (index in paragraphs.indices) {
        val loc = locKey(page, index)
        val span = spans[index]
        val anchor = if (paragraphs[index].kind == Kind.Body) span.first else index
        val run = resolveRun(loaded, page, anchor) ?: continue
        out[loc] = run
    }
    return out
}
