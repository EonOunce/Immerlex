package com.immerlex.core.ebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 真机/模拟器上用同一份文件跑解析：本机 JVM 通、设备不通时，靠它把两边的差异钉出来。 */
@RunWith(AndroidJUnit4::class)
class EbookDeviceParseTest {

    @Test
    fun theSampleEpubParsesOnDevice() {
        val file = File("/data/local/tmp/sample.epub")
        if (!file.exists()) return
        val result = Ebook.parse("sample.epub", file.readBytes())
        assertTrue("parse failed: $result", result is EbookResult.Parsed)
        val book = (result as EbookResult.Parsed).book
        assertTrue("sections=${book.sections.size}", book.sections.isNotEmpty())
        val han = book.sections.sumOf { TextSections.hanCount(it.text) }
        assertTrue("han=$han", han >= 100)
    }
}
