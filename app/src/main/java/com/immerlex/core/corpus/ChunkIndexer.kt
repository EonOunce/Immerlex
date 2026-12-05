package com.immerlex.core.corpus

/**
 * 一句的索引结果。`chunks` 为空 = 这句不进练习池（长度、生词、结构或切块任一条没过），
 * 但它照样按原样入语料，检索与统计都看得见。
 */
data class SentenceIndex(
    val text: String,
    val tokenCount: Int,
    val hasClause: Boolean,
    val playability: Playability,
    val tokens: List<CorpusTokenDraft>,
    val chunks: List<CorpusChunkDraft>,
) {
    val playable: Boolean get() = playability is Playability.Playable && chunks.isNotEmpty()

    fun toDraft(paragraph: Int = 0): CorpusSentenceDraft =
        CorpusSentenceDraft(text, tokens, chunks, hasClause, paragraph)
}

/**
 * 断句之后每一句的唯一入口：分词 → 可练性 → 切块 → 词形索引。
 *
 * 句面只过 [CorpusText.normalize]（空白折叠），token 与块都从它按字符位置截取；
 * 原句一个字符不改。索引用的 lemma 只在 [known] 认得的候选里取（[LemmaIndexer]）。
 */
object ChunkIndexer {
    fun index(rawText: String, known: (String) -> Boolean): SentenceIndex {
        val text = CorpusText.normalize(rawText)
        val tokenized = EnglishTokenizer.tokenize(text)
        val playability = PlayableFilter.evaluate(tokenized, known)
        val chunks = if (playability is Playability.Playable) {
            when (val chunking = RuleChunker.chunk(tokenized)) {
                is Chunking.Chunked -> chunking.chunks
                is Chunking.Failed -> emptyList()
            }
        } else {
            emptyList()
        }
        val tokens = tokenized.tokens
            .distinctBy { it.surface }
            .map { CorpusTokenDraft(lemma = LemmaIndexer.lemmaOf(it.surface, known), surface = it.surface) }
        return SentenceIndex(
            text = text,
            tokenCount = tokenized.tokens.size,
            hasClause = PlayableFilter.hasClause(tokenized.tokens),
            playability = playability,
            tokens = tokens,
            chunks = chunks,
        )
    }

    fun draftOf(rawText: String, known: (String) -> Boolean, paragraph: Int = 0): CorpusSentenceDraft =
        index(rawText, known).toDraft(paragraph)
}
