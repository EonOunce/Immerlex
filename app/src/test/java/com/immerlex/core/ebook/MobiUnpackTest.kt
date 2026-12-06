package com.immerlex.core.ebook

import java.io.ByteArrayOutputStream
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

class MobiUnpackTest {

    @Test
    fun palmdocDecodesLiteralsAndAnOverlappingBackReference() {
        // 3 个字面量 "abc"，再来一次距离 3、长度 6 的回溯 → "abcabc"。
        val input = byteArrayOf(3, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 0x80.toByte(), 0x1B)
        assertEquals("abcabcabc", String(MobiUnpack.palmdoc(input)))
    }

    @Test
    fun palmdocDecodesSpacesAndHighBytes() {
        val input = byteArrayOf(1, 'x'.code.toByte(), 0xE1.toByte())
        assertEquals("x a", String(MobiUnpack.palmdoc(input)))
    }

    @Test
    fun huffcdicDecodesCodeBitsIntoPhrasesAndFollowsNonLiteralPhrases() {
        val huff = buildHuff()
        // 短语 0 是字面量 "AB"；短语 1 非字面量，内容是一段压缩过的 "0x41"（解码后也是 "AB"）。
        val cdic = buildCdic(listOf("AB".toByteArray()), listOf(byteArrayOf(0x41)))
        val reader = MobiUnpack.HuffCdic.load(huff, listOf(cdic))
        assertNotNull(reader)
        // 0x20 → 短语 1（回溯），0x41/0x41 → 短语 0：AB + AB + AB。
        val data = byteArrayOf(0x20, 0x41, 0x41)
        assertEquals("ABABAB", String(reader!!.unpack(data)))
    }

    /** 每个字节都是一个长度 8 的终结码；0x20 指向短语 1，其余指向短语 0。 */
    private fun buildHuff(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("HUFF".toByteArray())
        out.write(byteArrayOf(0, 0, 0, 0x18))
        val off1 = 0x10
        val off2 = off1 + 256 * 4
        out.write(byteArrayOf(0, 0, 0, off1.toByte()))
        out.write(byteArrayOf(0, 0, (off2 shr 8).toByte(), off2.toByte()))
        repeat(256) { t ->
            val raw = t + if (t == 0x20) 1 else 0
            val v = (raw shl 8) or 0x80 or 8
            out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        }
        repeat(64) { out.write(byteArrayOf(0, 0, 0, 0)) }
        return out.toByteArray()
    }

    private fun buildCdic(literal: List<ByteArray>, recursive: List<ByteArray>): ByteArray {
        val phrases = literal.map { it to true } + recursive.map { it to false }
        val out = ByteArrayOutputStream()
        out.write("CDIC".toByteArray())
        out.write(byteArrayOf(0, 0, 0, 0x10))
        out.write(byteArrayOf(0, 0, 0, phrases.size.toByte()))
        out.write(byteArrayOf(0, 0, 0, 1)) // bits = 1 → 最多 2 个短语
        // CDIC 的偏移是从头部之后（第 16 字节）量的，偏移表本身也占位。
        var at = phrases.size * 2
        val offsets = phrases.map { (p, _) ->
            val here = at
            at += 2 + p.size
            here
        }
        offsets.forEach { out.write(byteArrayOf((it shr 8).toByte(), it.toByte())) }
        phrases.forEach { (p, isLiteral) ->
            val flag = p.size or if (isLiteral) 0x8000 else 0
            out.write(byteArrayOf((flag shr 8).toByte(), flag.toByte()))
            out.write(p)
        }
        return out.toByteArray()
    }
}
