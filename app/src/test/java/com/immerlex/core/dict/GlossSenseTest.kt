package com.immerlex.core.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GlossSenseTest {

    @Test
    fun theFirstSenseIsTakenAndThePartOfSpeechIsStripped() {
        assertEquals("易碎的", firstGlossSense("a. 易碎的, 脆弱的\n[医] 脆的"))
        assertEquals("灯笼", firstGlossSense("n. 灯笼, 提灯；vt. 装上提灯"))
    }

    @Test
    fun theSenseIsCappedAtTenCharacters() {
        val sense = firstGlossSense("n. 一二三四五六七八九十十一十二")
        assertEquals("一二三四五六七八九十", sense)
    }

    @Test
    fun grammarNotesAndSurnameEntriesAreNotSenses() {
        assertNull(firstGlossSense("meet的过去式和过去分词\n[医] 遇见"))
        assertNull(firstGlossSense("be的过去式"))
        assertNull(firstGlossSense("n. 威克斯（姓氏）"))
        assertNull(firstGlossSense("n. 史密斯 (地名)"))
    }

    @Test
    fun angleBracketDomainMarkersAreStripped() {
        assertEquals("耳语的", firstGlossSense("a. <医>耳语的, 耳语声"))
        assertEquals("耳语的", firstGlossSense("a. ‹医›耳语的"))
    }

    @Test
    fun blankTranslationsHaveNoSense() {
        assertNull(firstGlossSense(""))
        assertNull(firstGlossSense("   "))
    }
}