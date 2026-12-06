package com.immerlex.core.ebook

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 一个入口认三种书：zip 走 EPUB、PalmDB 走 AZW3/MOBI、其余按纯文本读。
 *
 * 这个功能是"中文小说导入"，所以整本读完没有足够中文正文时照实拒绝——
 * 一本纯英文书在词汇侧没有可嵌的词，读起来也只是一堆插入点，不如不说能做。
 */
object Ebook {

    const val MAX_BYTES = 40 * 1024 * 1024
    private const val MIN_TOTAL_HAN = 100

    fun parse(fileName: String, bytes: ByteArray): EbookResult {
        if (bytes.isEmpty()) return EbookResult.Failed(EbookFailure.EMPTY)
        if (bytes.size > MAX_BYTES) return EbookResult.Failed(EbookFailure.TOO_LARGE)

        val zip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        val palm = bytes.size >= 68 && String(bytes, 60, 8, Charsets.ISO_8859_1) in PALM_IDENTS
        val result = when {
            zip -> EpubBook.parse(bytes)
            palm -> Azw3Book.parse(bytes)
            else -> TextBook.parse(fileName, bytes)
        }
        if (result is EbookResult.Parsed) {
            val han = result.book.sections.sumOf { TextSections.hanCount(it.text) }
            if (han < MIN_TOTAL_HAN) return EbookResult.Failed(EbookFailure.EMPTY)
        }
        return result
    }

    private val PALM_IDENTS = setOf("BOOKMOBI", "TEXtREAd")
}

/** 纯文本：先按 UTF-8 严格解码，解不开再按 GB18030（国产 txt 的常见编码）。 */
object TextBook {

    fun parse(fileName: String, bytes: ByteArray): EbookResult {
        val text = decode(bytes) ?: return EbookResult.Failed(EbookFailure.UNSUPPORTED, "encoding")
        if (text.take(4096).contains('\u0000')) return EbookResult.Failed(EbookFailure.BROKEN, "binary")
        val title = TextSections.titleOf(fileName).ifBlank { "未命名" }
        val sections = TextSections.split(text, title)
        if (sections.isEmpty()) return EbookResult.Failed(EbookFailure.EMPTY)
        return EbookResult.Parsed(ParsedBook(title, "txt", sections))
    }

    internal fun decode(bytes: ByteArray): String? {
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (utf8 != null) return utf8.trimStart('\uFEFF').trim()
        return runCatching {
            String(bytes, Charset.forName("GB18030")).trim()
        }.getOrNull()
    }
}