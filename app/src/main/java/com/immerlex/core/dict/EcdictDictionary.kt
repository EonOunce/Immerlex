package com.immerlex.core.dict

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import android.database.sqlite.SQLiteDatabase

class EcdictDictionary private constructor(private val db: SQLiteDatabase) : DictionarySource {

    @Volatile
    private var syllabus: Set<String>? = null

    override fun lookup(word: String): DictEntry? {
        db.rawQuery(
            "SELECT phonetic, translation, definition FROM dict WHERE word = ?",
            arrayOf(word.lowercase()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return DictEntry(
                word = word.lowercase(),
                phonetic = c.getString(0).orEmpty().asIpa(),
                translation = c.getString(1).orEmpty().oneLine(),
                definition = c.getString(2).orEmpty().oneLine(),
            )
        }
    }

    override fun search(needle: String, limit: Int): List<DictEntry> {
        if (limit <= 0) return emptyList()
        val query = DictionarySearch.of(needle) ?: return emptyList()
        val column = if (query.column == SearchColumn.WORD) "word" else "translation"
        // 预分配量不跟着调用方走：limit 可能是个很大的数，按它开数组会当场 OOM。
        val found = ArrayList<DictEntry>(limit.coerceAtMost(PREALLOC))
        db.rawQuery(
            "SELECT word, phonetic, translation, definition FROM dict " +
                // $column 出自枚举，不是用户输入；通配符已在 DictionarySearch 里转过义。
                "WHERE $column LIKE ? ESCAPE '\\' ORDER BY length(word), frq LIMIT ?",
            arrayOf(query.pattern, limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                found += DictEntry(
                    word = c.getString(0).orEmpty(),
                    phonetic = c.getString(1).orEmpty().asIpa(),
                    translation = c.getString(2).orEmpty().oneLine(),
                    definition = c.getString(3).orEmpty().oneLine(),
                )
            }
        }
        return found
    }

    /**
     * 带**任一**考纲标签（zk / gk / cet4 / cet6 / ky / toefl / ielts / gre）的词一次读全，缓存住。
     * 长难句导入要拿它判"这句有几个生词"，一篇几百句不能每句查一遍；
     * 缓存是整份只读快照，词典本身是 asset 里的静态库，不会变。
     *
     * 只取 `ky` 那 4,799 词是不够的：真实外刊里 `summer` `body` `who` 全都不在考研表内，
     * 于是句句话都被判成生词、没有一句可练。带标签的一共 14,133 词，覆盖几乎所有常规词。
     */
    fun syllabusWords(): Set<String> {
        syllabus?.let { return it }
        val found = LinkedHashSet<String>(SYLLABUS_PREALLOC)
        db.rawQuery(
            // 标签列里混着空格与逗号，判"有没有标签"只看它非空；具体是哪份大纲不参与。
            "SELECT word FROM dict WHERE COALESCE(tag, '') <> ''",
            emptyArray(),
        ).use { c ->
            while (c.moveToNext()) c.getString(0)?.lowercase()?.let { found += it }
        }
        syllabus = found
        return found
    }

    fun close() = db.close()

    companion object {
        const val ASSET_NAME = "ecdict-lite.db"

        private const val PREALLOC = 64
        private const val SYLLABUS_PREALLOC = 15_000

        fun openFromAssets(context: Context): EcdictDictionary {
            val target = File(context.getDatabaseFileDir(), ASSET_NAME)
            if (!target.exists() || target.length() == 0L) {
                target.parentFile?.mkdirs()
                context.assets.open(ASSET_NAME).use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
            }
            val db = SQLiteDatabase.openDatabase(target.path, null, SQLiteDatabase.OPEN_READONLY)
            return EcdictDictionary(db)
        }

        private fun Context.getDatabaseFileDir(): File = File(filesDir, "dict")
    }
}

/** ECDICT ships glosses with escaped newlines, but the reader embeds them inline — fold them. */
internal fun String.oneLine(): String = replace("\\n", "\n")
    .replace("\n", "；")
    .replace(Regex("；{2,}"), "；")
    .trim('；', ' ')

internal fun String.asIpa(): String = trim().let {
    if (it.isEmpty() || it.startsWith("/")) it else "/$it/"
}
