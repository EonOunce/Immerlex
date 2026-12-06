package com.immerlex.core.dict

data class DictEntry(
    val word: String,
    val phonetic: String,
    val translation: String,
    val definition: String,
)

interface DictionarySource {
    fun lookup(word: String): DictEntry?

    /**
     * 按用户敲进去的几个字查词典，只回前 [limit] 条。
     * 结果不进词库、不排复习——它回答的是"词典里有没有这个词"，不是"这个词该什么时候背"。
     */
    fun search(needle: String, limit: Int): List<DictEntry>

    /** 词典里有没有这个词条（不看它是不是常用词）；行内浅释用它决定要不要再试词形还原。 */
    fun knows(word: String): Boolean = false

    /**
     * 原文页行内小字：不在考研大纲、也不常用的词，给一个"最常用义"（第一条义项的前十个字）。
     * 大纲词与高频词返回 null——那些词是拿来学的，不该被浅释盖过去。
     */
    fun glossSense(word: String): String? = null
}
