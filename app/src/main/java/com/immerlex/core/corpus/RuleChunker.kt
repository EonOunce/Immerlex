package com.immerlex.core.corpus

/** 切块的一种下场：要么给出正确块，要么说清为什么整句放弃。 */
sealed interface Chunking {
    data class Chunked(val chunks: List<CorpusChunkDraft>) : Chunking

    data class Failed(val reason: Reason) : Chunking

    enum class Reason {
        UNBALANCED_BRACKETS,
        BOUNDARY_IN_QUOTE,
        TOO_FEW_CHUNKS,
        TOO_MANY_CHUNKS,
        TOO_LONG_CHUNK,
        REBUILD_MISMATCH,
    }
}

/**
 * 按明确边界把一句切成 2–6 词的块（路线文档 §5.1）：
 *
 * 1. 优先在 `,` `;` `:` `—` 之后切；
 * 2. 在从句连接词之前切；
 * 3. 超过 6 词的长片段只在介词边界补切，`X by X`、复合介词（`out of`）不碰；
 * 4. 不足 2 词的碎块并给邻居，仍不足 3 块或超过 10 块就整句放弃；
 * 5. 引号 / 括号不配对，或边界落在引号内部，整句放弃；
 * 6. 切完必须能逐字重建原句。
 *
 * 所有块面都从原文按字符位置截取，大小写与连字符一字不动；`kind` 只记边界来由。
 */
object RuleChunker {
    const val MIN_CHUNK_WORDS = 2
    const val MAX_CHUNK_WORDS = 6
    const val MIN_CHUNKS = 3
    const val MAX_CHUNKS = 10

    const val KIND_WHOLE = "whole"
    const val KIND_PUNCT = "punct"
    const val KIND_SUBORDINATOR = "subordinator"
    const val KIND_PREPOSITION = "preposition"

    fun chunk(tokenized: TokenizedSentence): Chunking {
        val tokens = tokenized.tokens
        if (tokens.size < MIN_CHUNKS * MIN_CHUNK_WORDS) {
            return Chunking.Failed(Chunking.Reason.TOO_FEW_CHUNKS)
        }
        val shape = bracketShape(tokenized.text)
        if (!shape.balanced) return Chunking.Failed(Chunking.Reason.UNBALANCED_BRACKETS)

        val pieces = ArrayList<Piece>()
        var start = 0
        var startKind = KIND_WHOLE
        for (index in 1 until tokens.size) {
            when (val boundary = boundaryAt(tokenized, index, shape)) {
                Boundary.InQuote -> return Chunking.Failed(Chunking.Reason.BOUNDARY_IN_QUOTE)
                Boundary.Skip, Boundary.None -> Unit
                is Boundary.Split -> {
                    pieces += Piece(start, index, startKind)
                    start = index
                    startKind = boundary.kind
                }
            }
        }
        pieces += Piece(start, tokens.size, startKind)

        mergeTiny(pieces)?.let { return it }
        val ranges = splitLong(pieces, tokens)
            ?: return Chunking.Failed(Chunking.Reason.TOO_LONG_CHUNK)
        if (ranges.size < MIN_CHUNKS) return Chunking.Failed(Chunking.Reason.TOO_FEW_CHUNKS)
        if (ranges.size > MAX_CHUNKS) return Chunking.Failed(Chunking.Reason.TOO_MANY_CHUNKS)

        var previousEnd = 0
        val rebuilt = StringBuilder()
        val chunks = ranges.map { piece ->
            val chunkStart = tokens[piece.start].start
            val chunkEnd = tokens[piece.end - 1].end
            rebuilt.append(tokenized.text, previousEnd, chunkStart)
            rebuilt.append(tokenized.text, chunkStart, chunkEnd)
            previousEnd = chunkEnd
            CorpusChunkDraft(
                text = tokenized.text.substring(chunkStart, chunkEnd),
                kind = piece.kind,
                wordCount = piece.end - piece.start,
            )
        }
        rebuilt.append(tokenized.text, previousEnd, tokenized.text.length)
        if (rebuilt.toString() != tokenized.text) {
            return Chunking.Failed(Chunking.Reason.REBUILD_MISMATCH)
        }
        return Chunking.Chunked(chunks)
    }

    private data class Piece(val start: Int, val end: Int, val kind: String) {
        val words: Int get() = end - start
    }

    private sealed interface Boundary {
        data object None : Boundary

        data object InQuote : Boundary

        data class Split(val kind: String) : Boundary

        /** 落在括号里：不用这个边界，但不算错误。 */
        data object Skip : Boundary
    }

    private fun boundaryAt(tokenized: TokenizedSentence, index: Int, shape: BracketShape): Boundary {
        val token = tokenized.tokens[index]
        val gap = token.gapBefore
        var punctIndex = gap.indexOfLast { it in PUNCTUATION }
        if (punctIndex < 0 && gap.trim() == "-") punctIndex = gap.indexOf('-')
        if (punctIndex >= 0) {
            val charIndex = token.start - gap.length + punctIndex
            if (shape.paren[charIndex]) return Boundary.Skip
            if (shape.quote[charIndex]) return Boundary.InQuote
            if (isThousandsSeparator(tokenized.text, charIndex)) return Boundary.None
            return Boundary.Split(KIND_PUNCT)
        }
        if (shape.paren[token.start]) return Boundary.Skip
        if (shape.quote[token.start]) return Boundary.InQuote
        val previous = if (index > 0) tokenized.tokens[index - 1].surface else ""
        if (token.surface == "while") {
            // `for a while` / `a long while`：while 在这里是名词，不是从句连接词。
            if (previous in WHILE_NOUN_MODIFIERS) return Boundary.None
        }
        if (token.surface in CHUNK_SUBORDINATORS) {
            // `managers to | whom`、`one with | whom`：块不能以一个挂着的虚词收尾。
            if (previous in DANGLING_TAIL) return Boundary.None
            return Boundary.Split(KIND_SUBORDINATOR)
        }
        return Boundary.None
    }

    /** `6,000` 里的逗号不是句子边界，切开会把同一个数拆成两块。 */
    private fun isThousandsSeparator(text: String, commaIndex: Int): Boolean =
        text[commaIndex] == ',' && commaIndex > 0 && commaIndex + 1 < text.length &&
            text[commaIndex - 1].isDigit() && text[commaIndex + 1].isDigit()

    /** 碎块并给邻居：优先并进前一块；第一块太短就并进后一块。 */
    private fun mergeTiny(pieces: MutableList<Piece>): Chunking.Failed? {
        while (true) {
            if (pieces.size == 1) {
                return if (pieces[0].words < MIN_CHUNK_WORDS) {
                    Chunking.Failed(Chunking.Reason.TOO_FEW_CHUNKS)
                } else {
                    null
                }
            }
            val small = pieces.indexOfFirst { it.words < MIN_CHUNK_WORDS }
            if (small < 0) return null
            if (small == 0) {
                pieces[1] = Piece(pieces[0].start, pieces[1].end, pieces[1].kind)
                pieces.removeAt(0)
            } else {
                pieces[small - 1] = Piece(pieces[small - 1].start, pieces[small].end, pieces[small - 1].kind)
                pieces.removeAt(small)
            }
        }
    }

    /** 超过 6 词的片段在介词边界补切；找不到安全切点就返回 null（整句放弃）。 */
    private fun splitLong(pieces: List<Piece>, tokens: List<RawToken>): List<Piece>? {
        val queue = ArrayDeque(pieces)
        val out = ArrayList<Piece>()
        while (queue.isNotEmpty()) {
            val piece = queue.removeFirst()
            if (piece.words <= MAX_CHUNK_WORDS) {
                out += piece
                continue
            }
            val at = safeSplitAt(piece, tokens) ?: return null
            queue.addFirst(Piece(at, piece.end, KIND_PREPOSITION))
            queue.addFirst(Piece(piece.start, at, piece.kind))
        }
        return out
    }

    private fun safeSplitAt(piece: Piece, tokens: List<RawToken>): Int? {
        val middle = (piece.start + piece.end) / 2.0
        var best: Int? = null
        var bestDistance = Double.MAX_VALUE
        for (index in piece.start + MIN_CHUNK_WORDS..piece.end - MIN_CHUNK_WORDS) {
            if (!isSafePrepositionBoundary(index, piece, tokens)) continue
            val distance = kotlin.math.abs(index - middle)
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return best
    }

    private fun isSafePrepositionBoundary(index: Int, piece: Piece, tokens: List<RawToken>): Boolean {
        val surface = tokens[index].surface
        if (surface !in PREPOSITIONS) return false
        // 「to」既可能是介词也可能是动词不定式，两边都不碰。
        if (surface == "to") return false
        val previous = if (index - 1 >= piece.start) tokens[index - 1].surface else ""
        // 切在 to 后面等于把不定式掰开（`rose to | about 6ft`），任何虚词收尾同理（`who has been | in`）。
        if (previous in DANGLING_TAIL) return false
        if (previous in PREPOSITIONS) return false
        // `would like to`：like 在这里是动词，不是介词。
        if (surface == "like" && index + 1 < tokens.size && tokens[index + 1].surface == "to") return false
        // `side by side` / `one by one`：切在 by 前面会把同一个词拆到两半。
        if (surface == "by" && index - 1 >= piece.start && index + 1 < piece.end &&
            tokens[index - 1].surface == tokens[index + 1].surface
        ) {
            return false
        }
        return true
    }

    private data class BracketShape(val quote: BooleanArray, val paren: BooleanArray, val balanced: Boolean)

    private fun bracketShape(text: String): BracketShape {
        val quote = BooleanArray(text.length)
        val paren = BooleanArray(text.length)
        var double = false
        var curly = 0
        var depth = 0
        var balanced = true
        text.forEachIndexed { index, char ->
            quote[index] = double || curly > 0
            paren[index] = depth > 0
            when (char) {
                '"' -> double = !double
                '\u201C' -> curly++
                '\u201D' -> if (curly > 0) curly-- else balanced = false
                '(', '[', '{' -> depth++
                ')', ']', '}' -> if (depth > 0) depth-- else balanced = false
            }
        }
        if (double || curly != 0 || depth != 0) balanced = false
        return BracketShape(quote, paren, balanced)
    }

    private val PUNCTUATION = setOf(',', ';', ':', '\u2014', '\u2013')

    /** `as` 不作切块边界：`as well as` / `such as` / `as ... as` 都会被切坏，代价是少切几刀。 */
    private val CHUNK_SUBORDINATORS = PlayableFilter.SUBORDINATORS - "as"

    private val WHILE_NOUN_MODIFIERS = setOf("a", "the", "little", "long", "short", "whole", "good", "fair")

    /** 块不该以一个挂着的虚词收尾：`managers to | whom`、`claims and | whether`、`who has been | in`。 */
    private val DANGLING_TAIL = setOf(
        "a", "an", "the", "this", "these", "those", "my", "your", "his", "her", "its", "our", "their",
        "to", "and", "or", "but", "nor", "so", "yet", "of", "for", "with", "in", "on", "at",
        "by", "from", "as", "than", "that", "which", "who", "whom", "whose", "what",
        "is", "are", "was", "were", "be", "been", "being", "am", "has", "have", "had",
        "do", "does", "did", "can", "could", "will", "would", "shall", "should", "may", "might", "must",
        "not", "no", "if", "while", "when", "because", "although", "though", "since", "unless",
        "whether", "after", "before", "until", "once", "where", "whereas", "such",
    )

    private val PREPOSITIONS = setOf(
        "about", "above", "across", "after", "against", "along", "amid", "among", "around",
        "at", "before", "behind", "below", "beneath", "beside", "besides", "between",
        "beyond", "by", "concerning", "despite", "during", "except", "for", "from", "in",
        "inside", "into", "like", "near", "off", "on", "onto", "outside", "over",
        "per", "regarding", "since", "through", "throughout", "toward", "towards", "under",
        "underneath", "unlike", "until", "upon", "via", "with", "within", "without",
    )
}
