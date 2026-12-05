package com.immerlex.core.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v20 -> v21：外刊语料六张表。全部是新表，老数据一个字都不碰。
 *
 * 文章 → 句子 → token / chunk 三层，加上每句一行的练习进度与"问为什么"的解释缓存。
 * 句子、token、chunk、进度、解释都挂 ``ON DELETE CASCADE``：删掉一篇文章就该把整棵子树清干净，
 * 否则再导入同一个网址会撞上 ``idx_corpus_article_source`` 却删不掉旧句子。
 * **级联要真的生效还得开外键**，那一步在 [ImmerlexDatabase.FOREIGN_KEYS] 里做——
 * SQLite 默认是关的，Room 只把子句写进 schema。
 *
 * `idx_corpus_token_sentence` 是指向句子外键的索引，Room 的 schema 校验会要求它存在。
 *
 * 这一句 `createSql` 记的是**升级那一刻**的列集合（v21），`paragraph` / `readAtSec` 由
 * [MIGRATION_21_22] 补上——两步都要写，迁移测试靠它们一路重放到 v22。
 */
val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_article` (`id` INTEGER PRIMARY KEY AUTOINCREMENT " +
                "NOT NULL, `sourceType` TEXT NOT NULL, `sourceKey` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`source` TEXT NOT NULL DEFAULT '', `url` TEXT NOT NULL DEFAULT '', " +
                "`publishedAtSec` INTEGER, `importedAtSec` INTEGER NOT NULL, " +
                "`licenseNote` TEXT NOT NULL DEFAULT '', `contentHash` TEXT NOT NULL)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `idx_corpus_article_source` " +
                "ON `corpus_article` (`sourceType`, `sourceKey`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `idx_corpus_article_hash` " +
                "ON `corpus_article` (`contentHash`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_sentence` (`id` INTEGER PRIMARY KEY AUTOINCREMENT " +
                "NOT NULL, `articleId` INTEGER NOT NULL, `seq` INTEGER NOT NULL, `text` TEXT NOT NULL, " +
                "`textHash` TEXT NOT NULL, `tokenCount` INTEGER NOT NULL, " +
                "`hasClause` INTEGER NOT NULL DEFAULT 0, `lastUsedAtSec` INTEGER, " +
                "`updatedAtSec` INTEGER NOT NULL, " +
                "FOREIGN KEY(`articleId`) REFERENCES `corpus_article`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `idx_corpus_sentence_seq` " +
                "ON `corpus_sentence` (`articleId`, `seq`)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `idx_corpus_sentence_text` " +
                "ON `corpus_sentence` (`articleId`, `textHash`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_token` (`lemma` TEXT NOT NULL, " +
                "`sentenceId` INTEGER NOT NULL, `surface` TEXT NOT NULL, " +
                "PRIMARY KEY(`lemma`, `sentenceId`, `surface`), " +
                "FOREIGN KEY(`sentenceId`) REFERENCES `corpus_sentence`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_corpus_token_lemma` ON `corpus_token` (`lemma`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `idx_corpus_token_sentence` ON `corpus_token` (`sentenceId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_chunk` (`sentenceId` INTEGER NOT NULL, " +
                "`seq` INTEGER NOT NULL, `text` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`wordCount` INTEGER NOT NULL, PRIMARY KEY(`sentenceId`, `seq`), " +
                "FOREIGN KEY(`sentenceId`) REFERENCES `corpus_sentence`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_practice` (`sentenceId` INTEGER NOT NULL, " +
                "`visits` INTEGER NOT NULL DEFAULT 0, `solves` INTEGER NOT NULL DEFAULT 0, " +
                "`firstLookupCount` INTEGER NOT NULL DEFAULT -1, " +
                "`lastLookupCount` INTEGER NOT NULL DEFAULT -1, " +
                "`firstAtSec` INTEGER NOT NULL DEFAULT 0, `lastAtSec` INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(`sentenceId`), " +
                "FOREIGN KEY(`sentenceId`) REFERENCES `corpus_sentence`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_explain` (`sentenceId` INTEGER NOT NULL, " +
                "`signature` TEXT NOT NULL, `text` TEXT NOT NULL, `createdAtSec` INTEGER NOT NULL, " +
                "PRIMARY KEY(`sentenceId`, `signature`), " +
                "FOREIGN KEY(`sentenceId`) REFERENCES `corpus_sentence`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
    }
}

/**
 * v21 -> v22：原文阅读页要的两样。
 *
 * `paragraph` 是这一句属于第几个自然段。`corpus_article` 里**不存正文**（只存一个内容哈希），
 * 所以原文页只能由句子重新拼出段落——没有第二份正文可以互相打架，也就守住了"原句一字不改"。
 * 老文章升级后全是 0：它进库时段落信息已经丢了，只能整篇当一个自然段显示，重新导入即恢复。
 *
 * `readAtSec` 单独一列而不是复用 `updatedAtSec`：后者在 `SyncFingerprint` 的读数里，
 * 读一篇就把指纹改了，等于用户每读一篇文章，下次同步前都要多回答一句「本机又动过」。
 * 可空，老行为 NULL = 没读过，所以升级当天「先读一篇」那个提示会真的挡住练习——这是要的口径。
 *
 * `corpus_translation` 挂 ``ON DELETE CASCADE``：删一句、删一篇，它的译文跟着走，不留孤儿行。
 */
val MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `corpus_sentence` ADD COLUMN `paragraph` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `corpus_sentence` ADD COLUMN `readAtSec` INTEGER")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `corpus_translation` (`sentenceId` INTEGER NOT NULL PRIMARY KEY, " +
                "`zh` TEXT NOT NULL, `createdAtSec` INTEGER NOT NULL, " +
                "FOREIGN KEY(`sentenceId`) REFERENCES `corpus_sentence`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE)",
        )
    }
}
