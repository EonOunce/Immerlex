package com.immerlex.core.ebook

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertTrue

class EbookParsingTest {

    private val chapterBody = "他推开门，风从走廊尽头吹过来。灯在窗边晃了一下，谁也没有说话。" +
        "远处传来脚步，像是有人沿着楼梯慢慢走上来，又停在原地等了很久。"

    @Test
    fun textIsSplitOnChapterHeadingsAndKeepsTheHeadingInside() {
        val raw = "第一章 灯下的信\n$chapterBody\n\n第二章 旧码头\n$chapterBody"
        val sections = TextSections.split(raw, "书")
        assertEquals(listOf("第一章 灯下的信", "第二章 旧码头"), sections.map { it.title })
        assertTrue(sections.all { it.text.contains("他推开门") })
        assertTrue("章名搬到标题上，正文里不再重复", !sections[0].text.contains("第一章 灯下的信"))
    }

    @Test
    fun aLongChapterIsCutIntoChunks() {
        val paragraph = "他们沿着河堤走了很久，天边的云慢慢压下来，谁也没有回头。"
        val raw = (1..400).joinToString("\n") { paragraph }
        val sections = TextSections.split(raw, "长夜")
        assertTrue(sections.size > 1)
        assertTrue(sections.all { it.text.contains(paragraph.take(8)) })
        assertEquals("长夜", sections.first().title)
    }

    @Test
    fun markupBecomesPlainTextAndEntitiesAreDecoded() {
        val html = "<html><head><title>x</title></head><body><p>Hello&nbsp;<b>world</b></p>" +
            "<p>第二段&#65306;还在</p><script>var x=1;</script></body></html>"
        assertEquals("Hello world\n第二段：还在", MarkupText.toText(html))
    }

    @Test
    fun anEpubSpineBecomesSections() {
        val epub = epub(
            title = "灯下的信",
            chapters = listOf(
                "<h1>第一章</h1><p>$chapterBody</p>",
                "<h1>第二章</h1><p>$chapterBody</p>",
            ),
        )
        val result = Ebook.parse("book.epub", epub)
        assertTrue(result is EbookResult.Parsed)
        assertEquals("灯下的信", (result as EbookResult.Parsed).book.title)
        assertEquals(2, (result as EbookResult.Parsed).book.sections.size)
        assertTrue((result as EbookResult.Parsed).book.sections.all { it.text.contains("他推开门") })
    }

    @Test
    fun anEnglishBookIsRejectedAsHavingNoChinese() {
        val epub = epub(title = "English", chapters = listOf("<p>Hello world, this is an English book.</p>"))
        val result = Ebook.parse("book.epub", epub)
        assertTrue(result is EbookResult.Failed)
        assertEquals(EbookFailure.EMPTY, (result as EbookResult.Failed).failure)
    }

    private fun epub(title: String, chapters: List<String>): ByteArray {
        val items = chapters.joinToString("") { "<item id=\"c${it.hashCode()}\" href=\"c${it.hashCode()}.xhtml\" media-type=\"application/xhtml+xml\"/>" }
        val spine = chapters.joinToString("") { "<itemref idref=\"c${it.hashCode()}\"/>" }
        val opf = """<?xml version="1.0" encoding="utf-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>$title</dc:title></metadata>
              <manifest>$items</manifest>
              <spine>$spine</spine>
            </package>""".trimIndent()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
            put("mimetype", "application/epub+zip")
            put(
                "META-INF/container.xml",
                """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                   <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            )
            put("OEBPS/content.opf", opf)
            chapters.forEach { body -> put("OEBPS/c${body.hashCode()}.xhtml", "<html><body>$body</body></html>") }
        }
        return out.toByteArray()
    }
}