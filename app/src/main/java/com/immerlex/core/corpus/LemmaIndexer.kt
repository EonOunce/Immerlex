package com.immerlex.core.corpus

import com.immerlex.core.material.hyphenCandidates
import com.immerlex.core.material.lemmaCandidates

/**
 * 索引用的词形还原：规则给出的候选里，**只采用本机数据里确实存在的那一个**
 * （词库 / ECDICT 带标签的词 / 素材任一处可达），一个都不在就退回 surface 本身。
 *
 * 不给检索现编原形：`intervals` 还原成 `interval` 只在 `interval` 真认识时才成立，
 * 否则索引里仍是 `intervals`。原句一个字都不动。
 */
object LemmaIndexer {
    fun lemmaOf(surface: String, known: (String) -> Boolean): String {
        val clean = surface.lowercase()
        for (candidate in lemmaCandidates(clean) + hyphenCandidates(clean)) {
            if (known(candidate)) return candidate
        }
        return clean
    }
}
