package com.immerlex.core.dict

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import android.database.sqlite.SQLiteDatabase

class EcdictDictionary private constructor(private val db: SQLiteDatabase) : DictionarySource {

    @Volatile
    private var syllabus: Set<String>? = null

    private val glossCache = HashMap<String, String?>()

    /**
     * 行内小字的判据：带 `ky`（考研大纲）标签的是要学的词，不浅释；
     * 牛津核心词 / 柯林斯三星以上 / 高频前八千的常用词也不浅释——否则 the、of、and 全挂上小字，
     * 正文就没法读了。剩下的词给第一条义项，最多十个字。
     */
    override fun knows(word: String): Boolean = runCatching {
        db.rawQuery("SELECT 1 FROM dict WHERE word = ? LIMIT 1", arrayOf(word.lowercase())).use { it.moveToFirst() }
    }.getOrDefault(false)

    override fun glossSense(word: String): String? {
        val key = word.lowercase()
        synchronized(glossCache) { if (glossCache.containsKey(key)) return glossCache[key] }
        val sense = runCatching {
            db.rawQuery(
                "SELECT translation, tag, collins, oxford, frq FROM dict WHERE word = ?",
                arrayOf(key),
            ).use { c ->
                if (!c.moveToFirst()) return@use null
                val translation = c.getString(0).orEmpty()
                val tag = c.getString(1).orEmpty()
                val collins = c.getInt(2)
                val oxford = c.getInt(3)
                val freq = c.getInt(4)
                val exam = tag.split(' ', ',', ';').any { it.trim().equals("ky", true) }
                val common = oxford == 1 || collins >= 3 || freq in 1..8000
                if (exam || common) null else firstGlossSense(translation)
            }
        }.getOrNull()
        synchronized(glossCache) { glossCache[key] = sense }
        return sense
    }

    /** 第一条义项：取第一行、第一个分隔符之前，剥掉词性标记，最多十个字。 */
    internal fun firstSense(translation: String): String? {
        if (translation.isBlank()) return null
        val line = translation.substringBefore('\n')
        val piece = line.split('；', ';', '，', ',').firstOrNull()?.trim().orEmpty()
        val stripped = piece
            .replaceFirst(Regex("^(?:(?:[a-zA-Z]{1,6}\\.|[\\[［][^\\]］]{1,8}[\\]］]|[&/])\\s*)+"), "")
            .trim()
        val sense = stripped.ifEmpty { piece }.take(10)
        return sense.takeIf { it.isNotEmpty() }
    }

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

/**
 * 第一条义项：取第一行、第一个分隔符之前，剥掉词性 / 域标记，最多十个字。
 * 语法注记（"X 的过去式"）与姓氏地名条目不浅释——那不是读到那句话的人想要的意思。
 */
internal fun firstGlossSense(translation: String): String? {
    if (translation.isBlank()) return null
    val line = translation.substringBefore('\n')
    val piece = line.split('；', ';', '，', ',').firstOrNull()?.trim().orEmpty()
    val stripped = piece
        .replaceFirst(Regex("^(?:(?:[a-zA-Z]{1,6}\\.|[\\[［<〈‹][^\\]］>〉›]{1,8}[\\]］>〉›]|[&/])\\s*)+"), "")
        .trim()
    val sense = stripped.ifEmpty { piece }.take(10)
    if (sense.isEmpty()) return null
    if (GRAMMAR_NOTE.containsMatchIn(sense)) return null
    if (sense.contains("姓氏") || sense.contains("人名") || sense.contains("地名")) return null
    return sense
}

private val GRAMMAR_NOTE = Regex("(过去式|过去分词|现在分词|第三人称|复数|比较级|最高级)")
