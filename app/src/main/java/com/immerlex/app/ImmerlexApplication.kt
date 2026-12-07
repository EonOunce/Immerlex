package com.immerlex.app

import android.app.Application
import android.content.Context
import com.immerlex.core.ai.AiConfig
import com.immerlex.core.ai.ApiKeyStore
import com.immerlex.core.ai.BibleExpander
import com.immerlex.core.ai.ChapterGenerator
import com.immerlex.core.ai.OpenAiCompatClient
import com.immerlex.core.backup.BackupOutcome
import com.immerlex.core.backup.BackupHost
import com.immerlex.core.backup.BackupScheduler
import com.immerlex.core.backup.BackupService
import com.immerlex.core.bible.StoryBibleRepository
import com.immerlex.core.corpus.CorpusExplainService
import com.immerlex.core.corpus.CorpusImporter
import com.immerlex.core.corpus.CorpusRepository
import com.immerlex.core.corpus.CorpusSessionService
import com.immerlex.core.corpus.CorpusTranslateService
import com.immerlex.core.corpus.CorpusVocabulary
import com.immerlex.core.corpus.DaoCorpusExplainSource
import com.immerlex.core.corpus.DaoCorpusSessionSource
import com.immerlex.core.corpus.DaoCorpusTranslateSink
import com.immerlex.core.corpus.HttpCorpusFetcher
import com.immerlex.core.embed.BookImporter
import com.immerlex.core.reward.CelebrationCenter
import com.immerlex.core.reward.StreakRewards
import com.immerlex.core.embed.ChineseEmbedder
import com.immerlex.core.db.ImmerlexDatabase
import com.immerlex.core.dict.EcdictDictionary
import com.immerlex.core.fsrs.Scheduler
import com.immerlex.core.importer.ImportRepository
import com.immerlex.core.material.HttpMaterialFetcher
import com.immerlex.core.material.MaterialRepository
import com.immerlex.core.material.MaterialSync
import com.immerlex.core.material.WordLookup
import com.immerlex.core.notify.GenerationNotifier
import com.immerlex.core.notify.Notifier
import com.immerlex.core.notify.ReminderControl
import com.immerlex.core.notify.ReminderHost
import com.immerlex.core.notify.ReminderScheduler
import com.immerlex.core.ocr.MlKitOcr
import com.immerlex.core.ocr.OcrEngine
import com.immerlex.core.ocr.PdfOcr
import com.immerlex.core.quiz.AiQuizEnricher
import com.immerlex.core.quiz.QuizMaterialStore
import com.immerlex.core.quiz.QuizResumeStore
import com.immerlex.core.quiz.QuizRunStore
import com.immerlex.core.quiz.QuizService
import com.immerlex.core.roommate.RoommateAssetStore
import com.immerlex.core.roommate.RoommateGenerator
import com.immerlex.core.roommate.RoommateRepository
import com.immerlex.core.roommate.RoommateService
import com.immerlex.core.roommate.RoommateSettlement
import com.immerlex.core.secret.GuardianKeyStore
import com.immerlex.core.secret.SecretStore
import com.immerlex.core.schedule.DailyLoopService
import com.immerlex.core.schedule.DayBoundary
import com.immerlex.core.schedule.ScheduleService
import com.immerlex.core.schedule.StatsService
import com.immerlex.core.settings.AppPreferences
import com.immerlex.core.tricky.TrickyRepository
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ImmerlexApplication : Application(), ReminderHost, BackupHost {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifier.ensureChannels(this)
        // 每次打开应用都重新排到今天（或明天）的设定时刻：任务被系统清掉过也能自己补回来。
        if (container.prefs.reminderEnabled) {
            ReminderScheduler.scheduleNext(this, container.prefs.reminderMinuteOfDay)
        }
        BackupScheduler.sync(this, container.prefs.backupEnabled)
    }

    override val reminderEnabled: Boolean get() = container.prefs.reminderEnabled
    override val reminderMinuteOfDay: Int get() = container.prefs.reminderMinuteOfDay
    override var lastRemindedEpochDay: Long
        get() = container.prefs.lastRemindedEpochDay
        set(value) {
            container.prefs.lastRemindedEpochDay = value
        }

    override suspend fun todayDueCount(now: Instant): Int =
        container.scheduleService.todayDueCount(now, container.prefs.dailyNewLimit)

    override val backupEnabled: Boolean get() = container.prefs.backupEnabled

    override suspend fun runBackup(now: Instant): BackupOutcome = container.backupService.run(now)
}

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val db: ImmerlexDatabase by lazy { ImmerlexDatabase.create(context) }
    val dictionary: EcdictDictionary by lazy { EcdictDictionary.openFromAssets(context) }
    val prefs: AppPreferences by lazy { AppPreferences(context) }
    val apiKeyStore: ApiKeyStore by lazy { ApiKeyStore(context) }
    val ocr: OcrEngine by lazy { MlKitOcr() }
    val pdfOcr: PdfOcr by lazy { PdfOcr(ocr) }

    // App-wide FSRS config: no learning steps (words graduate per review),
    // fuzzing off for deterministic scheduling, 10-year cap.
    val scheduler: Scheduler by lazy {
        Scheduler(
            learningSteps = emptyList(),
            relearningSteps = emptyList(),
            maximumInterval = 3650,
            enableFuzzing = false,
        )
    }
    val importRepository: ImportRepository by lazy { ImportRepository(db.wordDao(), dictionary) }
    // 今日页、测验、阅读页共用这一份"今天是哪天"：凌晨那段算不算前一天只能有一处判。
    val dayBoundary: DayBoundary by lazy { DayBoundary(db.dailyLoopDao(), db.reviewLogDao()) }
    val scheduleService: ScheduleService by lazy {
        ScheduleService(db.wordDao(), db.reviewLogDao(), scheduler, dayBoundary, db)
    }
    val dailyLoopService: DailyLoopService by lazy {
        DailyLoopService(
            db.dailyLoopDao(), db.reviewLogDao(), db.wordDao(), db.makeupStateDao(),
            boundary = dayBoundary,
        )
    }
    // 战绩页的那几个数：卡片此刻的回忆把握 + 整段历史重放出来的巅峰分，只读，不碰排期。
    val statsService: StatsService by lazy {
        StatsService(db.wordDao(), db.reviewHistoryDao(), db.recallSnapshotDao(), scheduler, dayBoundary)
    }
    // 测验不依赖 API key：AI 只在配置可用时补释义/例句/干扰项，失败静默退化到本地题库。
    val quizService: QuizService by lazy {
        QuizService(
            wordDao = db.wordDao(),
            logDao = db.reviewLogDao(),
            chapterDao = db.chapterDao(),
            trickyDao = db.trickyDao(),
            historyDao = db.reviewHistoryDao(),
            loopDao = db.dailyLoopDao(),
            schedule = scheduleService,
            boundary = dayBoundary,
            enricher = AiQuizEnricher(
                clientFor = { OpenAiCompatClient(aiConfig()) },
                aiUsable = { aiConfig().isUsable },
            ),
            material = QuizMaterialStore(db.quizMaterialDao()),
        )
    }
    val quizResumeStore: QuizResumeStore by lazy { QuizResumeStore(db.quizSessionDao()) }
    // 做完的每一组另留一行：会话表结束时整行删掉，不留底就没人知道自己破过什么纪录。
    // 巅峰分的涨跌要读复习历史，所以这一行顺手把历史也带上。
    val quizRunStore: QuizRunStore by lazy { QuizRunStore(db.quizRunDao(), db.reviewHistoryDao()) }
    // 出题素材跟着"这个词"走，不跟着词库那一行走，所以一个包可以先装进机器、词以后才进词库。
    val materialRepository: MaterialRepository by lazy { MaterialRepository(db, dictionary) }
    // 外刊语料只在本机：导入、删除、统计都从这一扇门走，练习进度与"问为什么"的缓存也挂在它下面。
    val corpusRepository: CorpusRepository by lazy { CorpusRepository(db) }
    // Guardian 的 key 与 AI key 分文件存：一把轮换不该动到另一把，也没有哪个界面同时读两把。
    val guardianKeyStore: GuardianKeyStore by lazy { GuardianKeyStore(context) }
    // 三条导入路（贴一段 / 取网址 / 取 Guardian）只有这一扇门。切句之前要一次读出"认识的词"——
    // 一句一句现查词典会把一篇几百句的外刊变成几千次查询。
    val corpusImporter: CorpusImporter by lazy {
        CorpusImporter(
            fetch = HttpCorpusFetcher(),
            import = corpusRepository::import,
            vocabulary = CorpusVocabulary(
                wordBank = { db.wordDao().allWords().map { it.word } },
                syllabus = { dictionary.syllabusWords() },
            ),
        )
    }
    // 长难句的选句与"今天从哪一秒算起"都从容器里拿，和词汇调度共用同一个 DayBoundary。
    val corpusSessionService: CorpusSessionService by lazy {
        CorpusSessionService(DaoCorpusSessionSource(db)) { dayBoundary.startOf(it) }
    }
    // 导入中文小说时嵌词：挑位置可以问模型，问不到就本地均匀摊开，原文一个字不改。
    val chineseEmbedder: ChineseEmbedder by lazy {
        ChineseEmbedder(
            chapterDao = db.chapterDao(),
            queue = scheduleService,
            clientFor = { OpenAiCompatClient(aiConfig()) },
            aiUsable = { aiConfig().isUsable },
            density = { prefs.density },
            dailyNewLimit = { prefs.dailyNewLimit },
        )
    }
    // 整本书导入：TXT / EPUB / AZW3 解析后只切节落库，嵌词等读的时候再按当天的词做。
    val bookImporter: BookImporter by lazy { BookImporter(db) }

    // 连对与连续里程碑折成小鱼干：唯一账本仍是室友那本，去重键保证不重复发。
    val streakRewards: StreakRewards by lazy { StreakRewards(db) }
    val celebrationCenter: CelebrationCenter by lazy { CelebrationCenter() }
    // 「问为什么」只在用户点按钮时才调 AI：同一句 + 同一条错位序列只问一次，结果留缓存。
    val corpusExplainService: CorpusExplainService by lazy {
        CorpusExplainService(
            source = DaoCorpusExplainSource(db),
            clientFor = { OpenAiCompatClient(aiConfig()) },
            aiUsable = { aiConfig().isUsable },
        )
    }
    // 整篇译文一次问：一批一句句落库，中途断掉前面那几句照旧留着，再点一次只补没译的。
    val corpusTranslateService: CorpusTranslateService by lazy {
        CorpusTranslateService(
            sink = DaoCorpusTranslateSink(db),
            clientFor = { OpenAiCompatClient(aiConfig()) },
            aiUsable = { aiConfig().isUsable },
        )
    }
    // 查词与短语识别只有这一份：测验题干与阅读词卡都从它拿结果，三个来源怎么合也由它说了算。
    val wordLookup: WordLookup by lazy {
        WordLookup(
            words = { db.wordDao().findByWordNoCase(it) },
            dictionary = dictionary,
            material = materialRepository,
        )
    }
    // 素材包在 GitHub 上分片放着，取回来一片一片验过校验值才进库；本机导入一直是退路。
    val materialSync: MaterialSync by lazy {
        MaterialSync(
            manifestUrl = { prefs.materialManifestUrl },
            fetch = HttpMaterialFetcher(),
            importPack = materialRepository::import,
        )
    }
    val storyBible: StoryBibleRepository by lazy {
        StoryBibleRepository(db.storyBibleDao(), db.bibleEntryDao(), db.characterStateDao(), db.chapterDao())
    }
    val trickyRepository: TrickyRepository by lazy {
        TrickyRepository(db, db.wordDao(), dictionary)
    }
    val chapterGenerator: ChapterGenerator by lazy {
        ChapterGenerator(
            queue = scheduleService,
            chapterDao = db.chapterDao(),
            story = storyBible,
            wordDao = db.wordDao(),
            clientFor = { OpenAiCompatClient(aiConfig()) },
        )
    }
    val bibleExpander: BibleExpander by lazy { BibleExpander(clientFor = { OpenAiCompatClient(aiConfig()) }) }

    // 写作通知要活过页面切换：ViewModel 清掉时它还得把"进行中"那条改写成结果，所以挂在容器自己的 scope 上。
    private val notifyScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val generationNotifier: GenerationNotifier by lazy { GenerationNotifier(context, notifyScope) }
    val reminder: ReminderControl by lazy { ReminderControl(context, prefs) }

    val webDavPassword: SecretStore by lazy { SecretStore(context, "webdav_password") }
    val backupService: BackupService by lazy {
        BackupService(
            context,
            db,
            prefs,
            webDavPassword,
            db.backupRunDao(),
            db.wordDao(),
            db.chapterDao(),
            db.reviewLogDao(),
            db.syncLineageDao(),
        )
    }

    // 室友：模型只写内容，规则、钱包和库存都在 core.roommate 里由事务落库。
    val roommateRepository: RoommateRepository by lazy { RoommateRepository(db) }
    val roommateAssetStore: RoommateAssetStore by lazy {
        RoommateAssetStore(appContext, db.roommateAssetDao())
    }
    val roommateService: RoommateService by lazy {
        RoommateService(
            repo = roommateRepository,
            settlement = RoommateSettlement(roommateRepository),
            generator = RoommateGenerator(
                clientFor = { OpenAiCompatClient(aiConfig()) },
                aiUsable = { aiConfig().isUsable },
            ),
            store = roommateAssetStore,
            streakProvider = { now ->
                // 与今日页同一个口径：喂给 info 的到期数就是首页那一个"今天还没碰的"。
                val queue = scheduleService.pendingQueue(now, prefs.dailyNewLimit)
                dailyLoopService.info(now, queue.reviewWords.size + queue.newWords.size).streakDays
            },
        )
    }

    fun aiConfig(): AiConfig = AiConfig(
        baseUrl = prefs.baseUrl,
        apiKey = apiKeyStore.key(),
        model = prefs.model,
    )
}
