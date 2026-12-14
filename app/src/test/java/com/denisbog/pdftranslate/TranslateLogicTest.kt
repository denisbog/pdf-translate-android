package com.denisbog.pdftranslate

import com.denisbog.pdftranslate.pdf.contentKey
import com.denisbog.pdftranslate.pdf.normalizedText
import com.denisbog.pdftranslate.translate.languageName
import com.denisbog.pdftranslate.translate.parseNumbered
import com.denisbog.pdftranslate.translate.splitSentences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranslateLogicTest {
    @Test
    fun parsesNumberedLinesAndJoinsContinuations() {
        assertEquals(listOf("Hallo Welt", "Zweiter Satz"), parseNumbered("1. Hallo Welt\n2. Zweiter Satz", 2))
        assertEquals(listOf("one two"), parseNumbered("1. one\ntwo", 1))
        assertNull(parseNumbered("1. only one line", 2))
    }

    @Test
    fun splitsSentencesButNotDotLeadersOrNumbers() {
        assertEquals(
            listOf("First sentence.", "Second sentence!"),
            splitSentences("First sentence. Second sentence!"),
        )
        assertEquals(listOf("Pi is 3.5 exactly."), splitSentences("Pi is 3.5 exactly."))
        val toc = "Overview ..... 1 Stage 1 ..... 2"
        assertEquals(listOf(toc), splitSentences(toc))
    }

    @Test
    fun normalisesTextForStableCacheKeys() {
        assertEquals("hello world", normalizedText("  hello\n world  "))
        assertEquals(contentKey("hello world"), contentKey("hello\nworld"))
        assertEquals("English", languageName("en"))
        assertEquals("Deutsch", languageName("de-DE"))
        assertEquals(16, contentKey("hello").length)
    }
}
