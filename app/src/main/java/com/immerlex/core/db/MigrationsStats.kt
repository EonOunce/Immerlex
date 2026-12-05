package com.immerlex.core.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v17 -> v18：两张只装"过后算不回来"的东西。
 *
 * `quiz_runs` 留做完的每一组题的成绩——会话表在结束时整行删掉，之前"最近测了什么、
 * 各组对了几个"没有任何地方能查，破纪录也就无从比。
 * `recall_snapshots` 每天留一个"此刻大概能想起几个词"的影子：这个数算的是卡片当下的
 * 回忆把握，明天再也回推不出今天的样子。
 *
 * 巅峰分、段位、宿敌都不建表——它们全部能从 `review_logs` 现推，写进库里就会有两套说法。
 * 老库这两张表是空的，战绩页第一次打开只会显示"还没有记录"，不编一个数凑数。
 */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `quiz_runs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`mode` TEXT NOT NULL, `finishedAtSec` INTEGER NOT NULL, `asked` INTEGER NOT NULL, " +
                "`correct` INTEGER NOT NULL, `wrong` INTEGER NOT NULL, `bestStreak` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_quiz_runs_finishedAtSec` ON `quiz_runs` (`finishedAtSec`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recall_snapshots` (`epochDay` INTEGER NOT NULL, " +
                "`canRecall` INTEGER NOT NULL, `mastered` INTEGER NOT NULL, `atSec` INTEGER NOT NULL, " +
                "PRIMARY KEY(`epochDay`))",
        )
    }
}

/**
 * v18 -> v19：给做完的每一组补一列"这一组让巅峰分动了多少"。
 *
 * 巅峰分本身不用留：拿 `review_logs` 重放一遍就回来了。但**一组自己的功过**回不来——
 * 它要的是"这一组写下的那几笔记在前面、其余照旧"两次相减，而同一天里再去阅读页记几笔，
 * 事后重放就分不清哪一笔属于哪一组了。所以当时算出来就落在这一行上。
 *
 * 可空：老行没算过，界面那行干脆不说涨跌，不拿 0 冒充"这一组不痛不痒"。
 */
val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `quiz_runs` ADD COLUMN `peakChange` INTEGER")
    }
}

/**
 * v19 -> v20：给 `daily_loop` 补一列"那一天开工时有多少词"。
 *
 * 分段用的是"今天的词数 ÷ 段数"，而 `todaysQueue()` 在一天里会越测越少（答错把到期日推远、
 * 生词第一次作答只写 learn、阅读页回忆也改排期），拿它现算就会让后几段比第一段短。
 * 所以第一次要总数时落一格，之后一整天都读这一格。
 *
 * 老行留 0 = 那天没记过；升级当天会先看到 0，下一次打开今日页才落上真实词数。
 */
val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `daily_loop` ADD COLUMN `quizTotal` INTEGER NOT NULL DEFAULT 0")
    }
}
