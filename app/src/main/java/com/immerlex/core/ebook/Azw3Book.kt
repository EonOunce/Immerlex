package com.immerlex.core.ebook

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * AZW3 / MOBI：PalmDB 容器 + PalmDOC 头 + MOBI 头。
 *
 * 只认无 DRM 的书（crypto 字段非 0 直接拒绝）。AZW3 通常是 "combo" 文件：
 * 记录 0 里挂着 EXTH 121 指向的 KF8 段，正文在 KF8 段后面；没有边界就用记录 0（老 MOBI）。
 * 解压支持 none / PalmDOC / HUFF-CDIC 三种，正文按 UTF-8（或 windows-1252）读成文本。
 *
 * 容器细节照 KindleUnpack：偏移都是"记录 0 内"的绝对偏移（PalmDOC 头 16 字节在前），
 * 记录表每项 8 字节（4 字节偏移 + 4 字节属性）。
 */
object Azw3Book {

    private const val MAX_OUTPUT = 64 * 1024 * 1024

    fun parse(bytes: ByteArray): EbookResult {
        if (bytes.size < 100) return EbookResult.Failed(EbookFailure.BROKEN, "too small")
        val count = MobiUnpack.be16(bytes, 76)
        if (count <= 1 || 78 + count * 8 > bytes.size) return EbookResult.Failed(EbookFailure.BROKEN, "record table")

        val offsets = IntArray(count + 1)
        for (i in 0 until count) offsets[i] = MobiUnpack.be32(bytes, 78 + i * 8)
        offsets[count] = bytes.size
        for (i in 0 until count) {
            if (offsets[i] < 0 || offsets[i] > offsets[i + 1] || offsets[i + 1] > bytes.size) {
                return EbookResult.Failed(EbookFailure.BROKEN, "record $i")
            }
        }

        fun record(i: Int): ByteArray =
            bytes.copyOfRange(offsets[i], offsets[i + 1])

        val first = record(0)
        if (first.size < 20 || String(first, 16, 4, Charsets.ISO_8859_1) != "MOBI") {
            return EbookResult.Failed(EbookFailure.UNSUPPORTED, "no mobi header")
        }
        if (MobiUnpack.be16(first, 12) != 0) return EbookResult.Failed(EbookFailure.DRM)

        val boundary = exthValue(first, 121)
        val start = if (boundary != null && boundary in 1 until count) boundary else 0
        val header = if (start == 0) first else record(start)
        if (header.size < 0x100 || String(header, 16, 4, Charsets.ISO_8859_1) != "MOBI") {
            return EbookResult.Failed(EbookFailure.BROKEN, "kf8 header")
        }
        if (MobiUnpack.be16(header, 12) != 0) return EbookResult.Failed(EbookFailure.DRM)

        val compression = MobiUnpack.be16(header, 0)
        val textRecords = MobiUnpack.be16(header, 8)
        if (textRecords <= 0 || start + textRecords >= count) {
            return EbookResult.Failed(EbookFailure.BROKEN, "text records")
        }
        val codec = codecOf(MobiUnpack.be32(header, 28))
        val decompressor = when (compression) {
            1 -> null
            2 -> null
            17480 -> loadHuff(header, start) { i -> record(i) }
                ?: return EbookResult.Failed(EbookFailure.BROKEN, "huff table")

            else -> return EbookResult.Failed(EbookFailure.UNSUPPORTED, "compression $compression")
        }
        val palm = compression == 2

        val mobiLength = MobiUnpack.be32(header, 20)
        val version = MobiUnpack.be32(header, 36)
        var trailers = 0
        var multibyte = false
        if (mobiLength >= 0xE4 && version >= 5 && header.size >= 0xF4) {
            val flags = MobiUnpack.be16(header, 0xF2)
            multibyte = flags and 1 == 1
            trailers = Integer.bitCount(flags ushr 1)
        }

        val out = ByteArrayOutputStream()
        for (i in 1..textRecords) {
            var data = traverse(record(start + i), trailers, multibyte)
            data = when {
                decompressor != null -> decompressor.unpack(data)
                palm -> MobiUnpack.palmdoc(data)
                else -> data
            }
            out.write(data)
            if (out.size() > MAX_OUTPUT) return EbookResult.Failed(EbookFailure.TOO_LARGE)
        }
        val markup = out.toByteArray().toString(codec)
        val text = MarkupText.toText(markup)
        if (text.isBlank()) return EbookResult.Failed(EbookFailure.EMPTY)

        val title = headerTitle(header) ?: exthString(first, 503) ?: "未命名"
        val sections = TextSections.split(text, title)
        if (sections.isEmpty()) return EbookResult.Failed(EbookFailure.EMPTY)
        return EbookResult.Parsed(ParsedBook(title, "azw3", sections))
    }

    private fun loadHuff(
        header: ByteArray,
        start: Int,
        record: (Int) -> ByteArray,
    ): MobiUnpack.HuffCdic? {
        val huffOffset = MobiUnpack.be32(header, 0x70)
        val huffCount = MobiUnpack.be32(header, 0x74)
        if (huffOffset < 0 || huffCount <= 0 || huffCount > 2_000) return null
        val huff = record(start + huffOffset)
        val cdics = (1 until huffCount).mapNotNull { i ->
            runCatching { record(start + huffOffset + i) }.getOrNull()
        }
        if (cdics.isEmpty()) return null
        return MobiUnpack.HuffCdic.load(huff, cdics)
    }

    /** 每个正文记录尾部可能挂着"多字节重叠"与若干 TBS 条目；按 MOBI 头的 flags 把它们剪掉。 */
    private fun traverse(data: ByteArray, trailers: Int, multibyte: Boolean): ByteArray {
        var out = data
        repeat(trailers) {
            val size = trailingSize(out)
            if (size <= 0 || size > out.size) return@repeat
            out = out.copyOf(out.size - size)
        }
        if (multibyte && out.isNotEmpty()) {
            val size = (out[out.size - 1].toInt() and 3) + 1
            if (size <= out.size) out = out.copyOf(out.size - size)
        }
        return out
    }

    private fun trailingSize(data: ByteArray): Int {
        if (data.size < 4) return 0
        var num = 0
        for (i in data.size - 4 until data.size) {
            val v = data[i].toInt() and 0xFF
            if (v and 0x80 != 0) num = 0
            num = (num shl 7) or (v and 0x7F)
        }
        return num
    }

    private fun codecOf(codepage: Int): Charset = when (codepage) {
        65001 -> Charsets.UTF_8
        else -> runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
    }

    /** 书名：MOBI 头的全名偏移 / 长度（绝对偏移）；越界就当没有。 */
    private fun headerTitle(header: ByteArray): String? {
        val offset = MobiUnpack.be32(header, 0x54)
        val length = MobiUnpack.be32(header, 0x58)
        if (offset < 0 || length <= 0 || offset + length > header.size) return null
        val raw = header.copyOfRange(offset, offset + length)
        val text = when {
            be16IsUtf8(header, 28) -> raw.toString(Charsets.UTF_8)
            else -> raw.toString(Charsets.ISO_8859_1)
        }.trim().trim('\u0000')
        return text.takeIf { it.isNotEmpty() }
    }

    private fun be16IsUtf8(header: ByteArray, at: Int): Boolean = MobiUnpack.be32(header, at) == 65001

    private fun exthValue(header: ByteArray, wanted: Int): Int? {
        val mobiLength = MobiUnpack.be32(header, 20)
        val at = 16 + mobiLength
        if (mobiLength <= 0 || at + 12 > header.size) return null
        if (String(header, at, 4, Charsets.ISO_8859_1) != "EXTH") return null
        val count = MobiUnpack.be32(header, at + 8)
        if (count !in 0..10_000) return null
        var p = at + 12
        repeat(count) {
            if (p + 8 > header.size) return null
            val id = MobiUnpack.be32(header, p)
            val size = MobiUnpack.be32(header, p + 4)
            if (size < 8 || p + size > header.size) return null
            if (id == wanted) {
                if (size >= 12) return MobiUnpack.be32(header, p + 8)
                return null
            }
            p += size
        }
        return null
    }

    private fun exthString(header: ByteArray, wanted: Int): String? {
        val mobiLength = MobiUnpack.be32(header, 20)
        val at = 16 + mobiLength
        if (mobiLength <= 0 || at + 12 > header.size) return null
        if (String(header, at, 4, Charsets.ISO_8859_1) != "EXTH") return null
        val count = MobiUnpack.be32(header, at + 8)
        if (count !in 0..10_000) return null
        var p = at + 12
        repeat(count) {
            if (p + 8 > header.size) return null
            val id = MobiUnpack.be32(header, p)
            val size = MobiUnpack.be32(header, p + 4)
            if (size < 8 || p + size > header.size) return null
            if (id == wanted) {
                val raw = header.copyOfRange(p + 8, p + size)
                val utf8 = be16IsUtf8(header, 28)
                return raw.toString(if (utf8) Charsets.UTF_8 else Charsets.ISO_8859_1).trim()
                    .takeIf { it.isNotEmpty() }
            }
            p += size
        }
        return null
    }
}