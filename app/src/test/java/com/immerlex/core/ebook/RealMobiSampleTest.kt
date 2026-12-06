package com.immerlex.core.ebook

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真书回归：本机放一份 MOBI / AZW3 时用它点一遍容器解析。
 * 仓库里不带书——没有这个环境变量时整条跳过，CI 不受影响。
 */
class RealMobiSampleTest {

    @Test
    fun aRealMobiSampleParsesWhenProvided() {
        val path = System.getenv("MOBI_SAMPLE") ?: return
        val bytes = File(path).readBytes()
        val result = Azw3Book.parse(bytes)
        assertTrue("parse failed: $result", result is EbookResult.Parsed)
        val text = (result as EbookResult.Parsed).book.sections.joinToString("\n") { it.text }
        assertTrue("text too short: ${text.length}", text.length > 5_000)
        assertTrue(text.contains("Frankenstein") || text.contains("Victor") || text.contains("letter"))
    }
}
