package com.immerlex.core.corpus

import org.junit.Assert.assertEquals
import org.junit.Test

class LemmaIndexerTest {
    @Test
    fun aKnownInflectionFoldsToItsLemma() {
        assertEquals("interval", LemmaIndexer.lemmaOf("intervals") { it == "interval" })
        assertEquals("work", LemmaIndexer.lemmaOf("worked") { it == "work" })
        assertEquals("year", LemmaIndexer.lemmaOf("two-year") { it == "year" })
    }

    @Test
    fun aLemmaThatIsNotInTheLocalDataIsNotInvented() {
        assertEquals("worked", LemmaIndexer.lemmaOf("worked") { false })
        assertEquals("intervals", LemmaIndexer.lemmaOf("intervals") { false })
    }

    @Test
    fun surfaceIsLowercasedBeforeMatching() {
        assertEquals("harbor", LemmaIndexer.lemmaOf("Harbor") { it == "harbor" })
    }
}
