package com.immerlex.core.corpus

/** 一句能不能拿来练：任一条不满足就整句不出题，但仍会入语料。 */
sealed interface Playability {
    data class Playable(val unknownWords: List<String>, val properNouns: Int) : Playability

    data class Unplayable(val reason: Reason) : Playability

    enum class Reason {
        NOT_ENGLISH,
        LINK,
        LENGTH,
        TITLE,
        NO_CLAUSE,
        UNKNOWN_WORDS,
        PROPER_NOUNS,
    }
}

/**
 * 可练性判定（路线文档 §4.3 / §4.4）：
 *
 * 1. 纯英文（无中日韩字符、无控制字符）、没有网址与邮箱；
 * 2. 18–55 个 token；
 * 3. 带从句或非谓语结构（[hasClause]）；
 * 4. 生词 ≤ 3；首字母大写且两个来源都不认识的算专有名词，单独计数、不计生词，超过 3 个放弃；
 * 5. 不是全大写标题行。
 *
 * 「认识」由调用方给的 [known] 判定，判据只有一处：[CorpusVocabulary]（词库 ∪ ECDICT 带任一考纲标签 ∪ 缩写）。
 * 数字与缩写不参与生词计数。
 */
object PlayableFilter {
    const val MIN_TOKENS = 18
    const val MAX_TOKENS = 55
    const val MAX_UNKNOWN = 3
    const val MAX_PROPER_NOUNS = 3

    fun evaluate(tokenized: TokenizedSentence, known: (String) -> Boolean): Playability {
        val text = tokenized.text
        if (CJK.containsMatchIn(text) || text.any { it.isISOControl() }) {
            return Playability.Unplayable(Playability.Reason.NOT_ENGLISH)
        }
        if (LINK.containsMatchIn(text)) return Playability.Unplayable(Playability.Reason.LINK)
        if (tokenized.tokens.size !in MIN_TOKENS..MAX_TOKENS) {
            return Playability.Unplayable(Playability.Reason.LENGTH)
        }
        if (isTitle(text)) return Playability.Unplayable(Playability.Reason.TITLE)
        if (!hasClause(tokenized.tokens)) return Playability.Unplayable(Playability.Reason.NO_CLAUSE)

        val unknown = ArrayList<String>()
        var properNouns = 0
        tokenized.tokens.forEach { token ->
            val surface = token.surface
            if (surface.isEmpty()) return@forEach
            if (surface[0].isDigit() || surface.none { it.isLetter() }) return@forEach
            val lemma = LemmaIndexer.lemmaOf(surface, known)
            if (known(surface) || (lemma != surface && known(lemma))) return@forEach
            if (token.raw[0].isUpperCase()) {
                properNouns++
                return@forEach
            }
            unknown += surface
        }
        if (properNouns > MAX_PROPER_NOUNS) {
            return Playability.Unplayable(Playability.Reason.PROPER_NOUNS)
        }
        if (unknown.size > MAX_UNKNOWN) {
            return Playability.Unplayable(Playability.Reason.UNKNOWN_WORDS)
        }
        return Playability.Playable(unknown, properNouns)
    }

    /**
     * 只按明确的结构标记判，不假装句法分析：从句连接词后面 4 个 token 内要有一个真谓语；
     * 或者句子里有 `-ing` / `-ed` / `to + 动词` 的非谓语结构，且另有一个真谓语。
     * `-ing` 不当谓语（B1 收窄后口径），所以 `and cheese for the long walk` 不算从句。
     */
    fun hasClause(tokens: List<RawToken>): Boolean {
        if (tokens.isEmpty()) return false
        val words = tokens.map { it.surface }
        val last = words.lastIndex
        val subordinatorWithVerb = words.indices.any { index ->
            words[index] in SUBORDINATORS &&
                (index + 1..minOf(index + 4, last)).any { isFiniteVerb(words[it]) }
        }
        if (subordinatorWithVerb) return true
        val nonFinite = words.indices.any { index ->
            val word = words[index]
            (word.endsWith("ing") && word.length > 4) ||
                (word.endsWith("ed") && word.length > 3) ||
                (word == "to" && index < last && words[index + 1] in COMMON_VERBS)
        }
        return nonFinite && words.any(::isFiniteVerb)
    }

    private fun isFiniteVerb(word: String): Boolean =
        word in COMMON_VERBS || (word.endsWith("ed") && word.length > 3)

    private fun isTitle(text: String): Boolean {
        val letters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        if (letters < 12) return false
        val upper = text.count { it in 'A'..'Z' }
        return upper * 5 > letters * 4
    }

    private val CJK = Regex("[\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]")

    private val LINK = Regex(
        "(?i)\\bhttps?://|\\bwww\\.[a-z0-9-]+\\.|" +
            "\\b[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}\\b|" +
            "\\b[a-z0-9-]+\\.(?:com|org|net|gov|edu|co\\.uk)\\b",
    )

    internal val SUBORDINATORS = setOf(
        "because", "although", "though", "while", "when", "whenever", "if", "unless",
        "since", "whereas", "where", "wherever", "that", "which", "who", "whom", "whose",
        "after", "before", "until", "till", "whether", "once", "as",
    )

    private val COMMON_VERBS = setOf(
        "be", "am", "is", "are", "was", "were", "been", "being",
        "have", "has", "had", "do", "does", "did", "done",
        "make", "made", "take", "took", "taken", "get", "got", "gotten",
        "give", "gave", "given", "go", "goes", "went", "gone", "come", "came",
        "see", "saw", "seen", "say", "said", "think", "thought", "know", "knew", "known",
        "tell", "told", "ask", "become", "became", "leave", "left", "feel", "felt",
        "put", "bring", "brought", "begin", "began", "begun", "keep", "kept",
        "hold", "held", "write", "wrote", "written", "stand", "stood", "hear", "heard",
        "let", "mean", "meant", "set", "meet", "met", "run", "ran", "pay", "paid",
        "sit", "sat", "speak", "spoke", "spoken", "lie", "lay", "lead", "led",
        "read", "grow", "grew", "grown", "lose", "lost", "fall", "fell", "fallen",
        "send", "sent", "build", "built", "understand", "understood", "draw", "drew",
        "break", "broke", "broken", "spend", "spent", "cut", "rise", "rose", "risen",
        "drive", "drove", "driven", "buy", "bought", "wear", "wore", "worn",
        "choose", "chose", "chosen", "eat", "ate", "eaten", "drink", "drank",
        "sing", "sang", "swim", "swam", "fly", "flew", "sell", "sold",
        "fight", "fought", "win", "won", "catch", "caught", "teach", "taught",
        "throw", "threw", "thrown", "forget", "forgot", "forgotten", "sleep", "slept",
        "wake", "woke", "woken", "find", "found", "seek", "sought", "shake", "shook",
        "hide", "hid", "hidden", "bite", "bit", "bitten", "blow", "blew", "blown",
        "burn", "burnt", "cost", "deal", "dealt", "dig", "dug", "feed", "fed",
        "hang", "hung", "hit", "hurt", "lend", "lent", "light", "lit",
        "prove", "ride", "rode", "ridden", "ring", "rang", "rung", "shoot", "shot",
        "show", "showed", "shown", "shut", "sink", "sank", "slide", "slid",
        "spell", "spill", "split", "spread", "steal", "stole", "stolen",
        "stick", "stuck", "strike", "struck", "swear", "swore", "sweep", "swept",
        "swing", "swung", "tear", "tore", "torn", "weep", "wept", "wind", "wound",
        "accept", "accuse", "achieve", "add", "admit", "agree", "aim", "allow",
        "announce", "appear", "apply", "argue", "arrive", "attack", "avoid",
        "believe", "belong", "block", "boost", "call", "carry", "cause", "change",
        "charge", "check", "claim", "close", "complete", "concern", "confirm",
        "consider", "contain", "continue", "control", "cover", "create", "decide",
        "decline", "deny", "describe", "design", "destroy", "develop", "die",
        "discover", "discuss", "divide", "doubt", "drop", "earn", "ease", "elect",
        "end", "enter", "escape", "examine", "exist", "expand", "expect", "explain",
        "extend", "face", "fail", "fear", "fill", "finish", "fit", "focus",
        "follow", "force", "form", "gain", "guard", "happen", "head", "help",
        "hope", "identify", "improve", "include", "increase", "insist", "involve",
        "join", "kill", "land", "last", "launch", "live", "look", "maintain",
        "manage", "mark", "mention", "move", "need", "note", "offer", "open",
        "oppose", "order", "own", "pass", "plan", "play", "point", "prepare",
        "prevent", "produce", "promise", "propose", "protect", "provide", "publish",
        "pull", "push", "raise", "reach", "react", "receive", "record", "reduce",
        "refuse", "reject", "release", "remain", "remember", "remove", "repeat",
        "replace", "report", "require", "respond", "return", "reveal", "risk",
        "rule", "save", "seem", "serve", "share", "sign", "start", "state",
        "stay", "stop", "suggest", "support", "suppose", "survive", "talk",
        "target", "tend", "test", "thank", "threaten", "treat", "try", "turn",
        "urge", "use", "value", "visit", "vote", "wait", "walk", "want", "warn",
        "watch", "work", "worry",
    )
}
