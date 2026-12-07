package com.immerlex.core.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WordEntity::class,
        ChapterEntity::class,
        ReviewLogEntity::class,
        StoryBibleEntity::class,
        BibleEntryEntity::class,
        CharacterStateEntity::class,
        DailyLoopEntity::class,
        BackupRunEntity::class,
        ReadingPositionEntity::class,
        TrickyWordEntity::class,
        TrickyLinkEntity::class,
        RoommateProfileEntity::class,
        RoommateAssetEntity::class,
        RoommateEventEntity::class,
        RoommateLedgerEntity::class,
        RoommateHabitEntity::class,
        RoommateEvidenceEntity::class,
        RoommateWorkEntity::class,
        RoommateStateEntity::class,
        RoommateLineEntity::class,
        RoommateDailyEntity::class,
        RoommateOfferEntity::class,
        RoommatePetGiftEntity::class,
        QuizMaterialEntity::class,
        QuizSessionEntity::class,
        QuizRunEntity::class,
        RecallSnapshotEntity::class,
        SyncLineageEntity::class,
        CorpusArticleEntity::class,
        CorpusSentenceEntity::class,
        CorpusTokenEntity::class,
        CorpusChunkEntity::class,
        CorpusPracticeEntity::class,
        CorpusExplainEntity::class,
        CorpusTranslationEntity::class,
        CorpusReadDayEntity::class,
        MakeupStateEntity::class,
        ImportBookEntity::class,
        StudyComboEntity::class,
    ],
    version = 27,
    exportSchema = true,
)
abstract class ImmerlexDatabase : RoomDatabase() {
    abstract fun wordDao(): WordDao
    abstract fun chapterDao(): ChapterDao
    abstract fun reviewLogDao(): ReviewLogDao
    abstract fun storyBibleDao(): StoryBibleDao
    abstract fun bibleEntryDao(): BibleEntryDao
    abstract fun characterStateDao(): CharacterStateDao
    abstract fun dailyLoopDao(): DailyLoopDao
    abstract fun backupRunDao(): BackupRunDao
    abstract fun readingPositionDao(): ReadingPositionDao
    abstract fun trickyDao(): TrickyDao
    abstract fun roommateProfileDao(): RoommateProfileDao
    abstract fun roommateAssetDao(): RoommateAssetDao
    abstract fun roommateEventDao(): RoommateEventDao
    abstract fun roommateLedgerDao(): RoommateLedgerDao
    abstract fun roommateHabitDao(): RoommateHabitDao
    abstract fun roommateEvidenceDao(): RoommateEvidenceDao
    abstract fun roommateWorkDao(): RoommateWorkDao
    abstract fun roommateStateDao(): RoommateStateDao
    abstract fun roommateSettlementDao(): RoommateSettlementDao
    abstract fun roommateLineDao(): RoommateLineDao
    abstract fun roommateDailyDao(): RoommateDailyDao
    abstract fun roommateOfferDao(): RoommateOfferDao
    abstract fun roommatePetGiftDao(): RoommatePetGiftDao
    abstract fun quizMaterialDao(): QuizMaterialDao
    abstract fun quizSessionDao(): QuizSessionDao
    abstract fun quizRunDao(): QuizRunDao
    abstract fun reviewHistoryDao(): ReviewHistoryDao
    abstract fun recallSnapshotDao(): RecallSnapshotDao
    abstract fun syncLineageDao(): SyncLineageDao
    abstract fun corpusArticleDao(): CorpusArticleDao
    abstract fun corpusSentenceDao(): CorpusSentenceDao
    abstract fun corpusTokenDao(): CorpusTokenDao
    abstract fun corpusChunkDao(): CorpusChunkDao
    abstract fun corpusPracticeDao(): CorpusPracticeDao
    abstract fun corpusExplainDao(): CorpusExplainDao
    abstract fun corpusTranslationDao(): CorpusTranslationDao
    abstract fun corpusReadDayDao(): CorpusReadDayDao
    abstract fun makeupStateDao(): MakeupStateDao
    abstract fun importBookDao(): ImportBookDao
    abstract fun studyComboDao(): StudyComboDao

    companion object {
        const val NAME = "immerlex.db"

        /**
         * 外键约束在 SQLite 里默认是关的，Room 只把 `ON DELETE CASCADE` 写进 schema、不会替我们打开它。
         * 语料的句子 / token / chunk / 进度 / 解释都挂在文章或句子下面，删文章必须靠级联清干净，
         * 所以开库时明确打开。pool 里的连接一起生效，不是只对当前这一个。
         */
        val FOREIGN_KEYS = object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.setForeignKeyConstraintsEnabled(true)
            }
        }

        fun create(context: Context): ImmerlexDatabase {
            // 上次恢复备份如果在换文件的中途被杀，这里先把旧库放回原位再开库。
            DbFileSwap.recover(context.getDatabasePath(NAME))
            return Room.databaseBuilder(context, ImmerlexDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .addCallback(FOREIGN_KEYS)
                // 备份靠"先 checkpoint 再复制主库文件"取一致性快照，所以显式钉住 WAL，不靠默认值。
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .build()
        }
    }
}
