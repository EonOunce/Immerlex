package com.immerlex.core.ebook

/**
 * MOBI / KF8 的两种解压。照 KindleUnpack 的公开实现移植：PalmDOC 是 LZ77 变体，
 * HUFF/CDIC 是 Kindle 自己的 Huffman + 短语字典。这里只做"字节进、字节出"，不碰容器。
 */
internal object MobiUnpack {

    /**
     * 可增长的字节缓冲。PalmDOC 的回溯拷贝允许重叠（m == 1 时逐字节重复），
     * 所以不能用 `System.arraycopy` 一把拷完——这里按字节往前读，天然支持重叠。
     */
    internal class Bytes(initial: Int = 8 * 1024) {
        private var data = ByteArray(initial.coerceAtLeast(16))
        var size: Int = 0
            private set

        private fun ensure(need: Int) {
            if (size + need <= data.size) return
            var cap = data.size
            while (cap < size + need) cap *= 2
            data = data.copyOf(cap)
        }

        fun put(b: Int) {
            ensure(1)
            data[size++] = b.toByte()
        }

        fun put(src: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            ensure(length)
            System.arraycopy(src, offset, data, size, length)
            size += length
        }

        fun put(src: ByteArray) = put(src, 0, src.size)

        /** 从末尾往回拷 [distance] 字节处的 [length] 个字节；[distance] 小于 [length] 时就是重叠拷贝。 */
        fun copyBack(distance: Int, length: Int) {
            if (distance <= 0 || distance > size || length <= 0) return
            ensure(length)
            var from = size - distance
            var to = size
            repeat(length) {
                data[to++] = data[from++]
            }
            size = to
        }

        fun toByteArray(): ByteArray = data.copyOf(size)
    }

    /** PalmDOC：1–8 是逐字面量，128–191 是空格加一字节，192 起是两步回溯。 */
    fun palmdoc(input: ByteArray): ByteArray {
        val out = Bytes(input.size * 2)
        var p = 0
        while (p < input.size) {
            val c = input[p].toInt() and 0xFF
            p++
            when {
                c in 1..8 -> {
                    val n = minOf(c, input.size - p)
                    out.put(input, p, n)
                    p += n
                }

                c < 128 -> out.put(c)

                c >= 192 -> {
                    out.put(' '.code)
                    out.put(c xor 0x80)
                }

                else -> {
                    if (p < input.size) {
                        val cc = (c shl 8) or (input[p].toInt() and 0xFF)
                        p++
                        val distance = (cc shr 3) and 0x07FF
                        val length = (cc and 7) + 3
                        out.copyBack(distance, length)
                    }
                }
            }
        }
        return out.toByteArray()
    }

    /** HUFF/CDIC：先按 HUFF 表建码长表，再拿 CDIC 的短语拼出正文；短语本身也可能是压缩过的。 */
    class HuffCdic private constructor(
        private val dict1: Array<LongArray>,
        private val mincode: LongArray,
        private val maxcode: LongArray,
        private val dictionary: List<Phrase>,
    ) {

        private class Phrase(val raw: ByteArray, val literal: Boolean) {
            var decoded: ByteArray? = null
            var decoding: Boolean = false
        }

        fun unpack(input: ByteArray): ByteArray {
            val padded = input.copyOf(input.size + 8)
            val out = Bytes(input.size * 3)
            var bitsLeft = input.size * 8
            var pos = 0
            var x = be64(padded, pos)
            var n = 32
            var guard = 0
            while (guard++ < MAX_TOKENS) {
                if (n <= 0) {
                    pos += 4
                    x = be64(padded, pos)
                    n += 32
                }
                val code = (x ushr n) and 0xFFFFFFFFL
                var entry = dict1[(code ushr 24).toInt()]
                var codelen = entry[0].toInt()
                val term = entry[1] != 0L
                var high = entry[2]
                if (!term) {
                    while (codelen <= 32 && code < mincode[codelen]) codelen++
                    if (codelen > 32) break
                    high = maxcode[codelen]
                }
                n -= codelen
                bitsLeft -= codelen
                if (bitsLeft < 0) break
                val index = ((high - code) ushr (32 - codelen)).toInt()
                if (index !in dictionary.indices) break
                out.put(resolve(index))
            }
            return out.toByteArray()
        }

        private fun resolve(index: Int): ByteArray {
            val phrase = dictionary[index]
            phrase.decoded?.let { return it }
            if (phrase.literal) {
                phrase.decoded = phrase.raw
                return phrase.raw
            }
            if (phrase.decoding) return ByteArray(0)
            phrase.decoding = true
            val decoded = unpack(phrase.raw)
            phrase.decoding = false
            phrase.decoded = decoded
            return decoded
        }

        companion object {
            fun load(huff: ByteArray, cdics: List<ByteArray>): HuffCdic? {
                if (huff.size < 24 || String(huff, 0, 8, Charsets.ISO_8859_1) != "HUFF\u0000\u0000\u0000\u0018") return null
                val off1 = be32(huff, 8)
                val off2 = be32(huff, 12)
                if (off1 < 0 || off2 < 0 || off1 + 256 * 4 > huff.size || off2 + 64 * 4 > huff.size) return null

                val dict1 = Array(256) { i ->
                    val v = be32U(huff, off1 + i * 4)
                    val codelen = (v and 0x1F).toInt()
                    val term = (v and 0x80L) != 0L
                    val raw = (v ushr 8).toInt()
                    if (codelen == 0 || (codelen <= 8 && !term)) return null
                    val high = ((raw.toLong() + 1) shl (32 - codelen)) - 1
                    longArrayOf(codelen.toLong(), if (term) 1L else 0L, high)
                }
                val mins = LongArray(33)
                val maxs = LongArray(33)
                for (codelen in 1..32) {
                    val lo = be32U(huff, off2 + (codelen - 1) * 8)
                    val hi = be32U(huff, off2 + (codelen - 1) * 8 + 4)
                    mins[codelen] = lo shl (32 - codelen)
                    maxs[codelen] = ((hi + 1) shl (32 - codelen)) - 1
                }

                val phrases = ArrayList<Phrase>()
                for (cdic in cdics) {
                    if (cdic.size < 16 || String(cdic, 0, 8, Charsets.ISO_8859_1) != "CDIC\u0000\u0000\u0000\u0010") continue
                    val count = be32(cdic, 8)
                    val bits = be32(cdic, 12)
                    if (bits !in 0..20) continue
                    val n = minOf(1 shl bits, count - phrases.size)
                    for (i in 0 until n) {
                        val slot = 16 + i * 2
                        if (slot + 2 > cdic.size) break
                        val off = be16(cdic, slot)
                        val at = 16 + off
                        if (at + 2 > cdic.size) continue
                        val blen = be16(cdic, at)
                        val length = blen and 0x7FFF
                        if (at + 2 + length > cdic.size) continue
                        val slice = cdic.copyOfRange(at + 2, at + 2 + length)
                        phrases += Phrase(slice, literal = blen and 0x8000 != 0)
                    }
                }
                if (phrases.isEmpty()) return null
                return HuffCdic(dict1, mins, maxs, phrases)
            }
        }
    }

    private const val MAX_TOKENS = 4_000_000

    internal fun be16(data: ByteArray, at: Int): Int =
        ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)

    internal fun be32(data: ByteArray, at: Int): Int =
        ((data[at].toInt() and 0xFF) shl 24) or
            ((data[at + 1].toInt() and 0xFF) shl 16) or
            ((data[at + 2].toInt() and 0xFF) shl 8) or
            (data[at + 3].toInt() and 0xFF)

    internal fun be32U(data: ByteArray, at: Int): Long = be32(data, at).toLong() and 0xFFFFFFFFL

    internal fun be64(data: ByteArray, at: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (data[at + i].toLong() and 0xFF)
        return v
    }
}