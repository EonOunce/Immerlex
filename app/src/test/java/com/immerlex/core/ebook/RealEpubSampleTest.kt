package com.immerlex.core.ebook

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** 真书回归：本机放一份 EPUB 时用同一份解析跑一遍；没有环境变量就跳过。 */
class RealEpubSampleTest {

    @Test
    fun aRealEpubSampleParsesWhenProvided() {
        val path = System.getenv("EPUB_SAMPLE") ?: return
        val bytes = File(path).readBytes()
        val result = Ebook.parse("sample.epub", bytes)
        assertTrue("parse failed: $result", result is EbookResult.Parsed)
        val book = (result as EbookResult.Parsed).book
        System.out.println("EPUB sample: title=${book.title} sections=${book.sections.size}")
        book.sections.forEach { System.out.println(" - ${it.title}: ${it.text.length} chars") }
        assertTrue(book.sections.isNotEmpty())
    }
}
