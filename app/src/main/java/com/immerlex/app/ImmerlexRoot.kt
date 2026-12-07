package com.immerlex.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.immerlex.app.ui.AppBottomBar
import com.immerlex.app.ui.ImmerlexTheme
import com.immerlex.app.ui.NavSlot
import com.immerlex.core.quiz.QuizMode
import com.immerlex.feature.home.HomeScreen
import com.immerlex.feature.home.HomeViewModel
import com.immerlex.feature.insight.InsightScreen
import com.immerlex.feature.insight.InsightViewModel
import com.immerlex.feature.me.MeScreen
import com.immerlex.feature.me.MeViewModel
import com.immerlex.feature.quiz.MatchScreen
import com.immerlex.feature.quiz.MatchViewModel
import com.immerlex.feature.quiz.QuizScreen
import com.immerlex.feature.quiz.QuizViewModel
import com.immerlex.feature.reader.DeskScreen
import com.immerlex.feature.reader.ReaderScreen
import com.immerlex.feature.reader.ReaderViewModel
import com.immerlex.feature.roommate.RoommateScreen
import com.immerlex.feature.roommate.RoommateViewModel
import com.immerlex.feature.sentence.ArticleScreen
import com.immerlex.feature.sentence.ArticleViewModel
import com.immerlex.feature.sentence.CorpusScreen
import com.immerlex.feature.sentence.CorpusViewModel
import com.immerlex.feature.sentence.SentenceScreen
import com.immerlex.feature.sentence.SentenceViewModel
import com.immerlex.feature.settings.AboutScreen
import com.immerlex.feature.settings.BibleScreen
import com.immerlex.feature.settings.BibleViewModel
import com.immerlex.feature.settings.KeyboardScreen
import com.immerlex.feature.settings.KeyboardViewModel
import com.immerlex.feature.settings.MaterialViewModel
import com.immerlex.feature.settings.SettingsScreen
import com.immerlex.feature.settings.SettingsViewModel
import com.immerlex.feature.stats.StatsScreen
import com.immerlex.feature.stats.StatsViewModel
import com.immerlex.feature.tricky.TrickyScreen
import com.immerlex.feature.tricky.TrickyViewModel
import com.immerlex.feature.wordbank.WordBankRepository
import com.immerlex.feature.wordbank.WordBankScreen
import com.immerlex.feature.wordbank.WordBankViewModel

private const val ROUTE_READER = "reader"
private const val ROUTE_INSIGHT = "insight"
private const val ROUTE_STATS = "stats"
private const val ROUTE_BANK = "bank"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_ABOUT = "about"
private const val ROUTE_BIBLE = "bible"
private const val ROUTE_ROOM = "room"
private const val ROUTE_TRICKY = "tricky"
private const val ROUTE_KEYBOARD = "keyboard"
private const val ROUTE_QUIZ = "quiz/{mode}"
private const val ROUTE_MATCH = "match"
private const val ROUTE_CORPUS = "corpus"
private const val ROUTE_ARTICLE = "article/{articleId}"
private const val ROUTE_SENTENCE = "sentence"

private fun quizRoute(mode: QuizMode): String = "quiz/${mode.name}"

private fun articleRoute(articleId: Long): String = "article/$articleId"

// 子页跟着它所属的那一格亮：读的与外刊归书桌，战绩 / 统计 / 词库 / 设置归我的。
private val DESK_ROUTES = setOf(ROUTE_READER, ROUTE_ARTICLE, ROUTE_CORPUS)
private val ME_ROUTES = setOf(
    ROUTE_STATS,
    ROUTE_INSIGHT,
    ROUTE_BANK,
    ROUTE_SETTINGS,
    ROUTE_ABOUT,
    ROUTE_BIBLE,
    ROUTE_KEYBOARD,
    ROUTE_TRICKY,
)

private fun sectionOf(route: String?): String? = when {
    route in DESK_ROUTES -> Destinations.DESK.route
    route in ME_ROUTES -> Destinations.ME.route
    else -> route
}

@Composable
fun ImmerlexRoot() {
    val context = LocalContext.current
    val container = (context.applicationContext as ImmerlexApplication).container
    val appViewModelFactory = viewModelFactory {
        initializer {
            WordBankViewModel(
                WordBankRepository(
                    container.db,
                    container.dictionary,
                    container.importRepository,
                    container.materialRepository,
                ),
            )
        }
        initializer {
            SettingsViewModel(
                prefs = container.prefs,
                keyStore = container.apiKeyStore,
                generator = container.chapterGenerator,
                wordDao = container.db.wordDao(),
                notifier = container.generationNotifier,
                reminder = container.reminder,
                backup = container.backupService,
            )
        }
        initializer {
            MaterialViewModel(
                material = container.materialRepository,
                sync = container.materialSync,
                prefs = container.prefs,
            )
        }
        initializer {
            BibleViewModel(
                bible = container.storyBible,
                expander = container.bibleExpander,
                prefs = container.prefs,
                aiConfig = container::aiConfig,
            )
        }
        initializer {
            ReaderViewModel(
                chapterDao = container.db.chapterDao(),
                wordDao = container.db.wordDao(),
                logDao = container.db.reviewLogDao(),
                positionDao = container.db.readingPositionDao(),
                schedule = container.scheduleService,
                trickyRepository = container.trickyRepository,
                prefs = container.prefs,
                generator = container.chapterGenerator,
                aiConfig = container::aiConfig,
                notifier = container.generationNotifier,
                boundary = container.dayBoundary,
                lookup = container.wordLookup,
                corpus = container.corpusRepository,
                embedder = container.chineseEmbedder,
                bookDao = container.db.importBookDao(),
                bookImporter = container.bookImporter,
            )
        }
        initializer {
            HomeViewModel(
                dailyLoop = container.dailyLoopService,
                schedule = container.scheduleService,
                quiz = container.quizService,
                resume = container.quizResumeStore,
                chapterDao = container.db.chapterDao(),
                prefs = container.prefs,
                roommate = container.roommateService,
                corpus = container.corpusRepository,
                boundary = container.dayBoundary,
                rewards = container.streakRewards,
                center = container.celebrationCenter,
            )
        }
        initializer {
            QuizViewModel(
                quiz = container.quizService,
                prefs = container.prefs,
                resume = container.quizResumeStore,
                tricky = container.trickyRepository,
                runs = container.quizRunStore,
                lookup = container.wordLookup,
                rewards = container.streakRewards,
                center = container.celebrationCenter,
            )
        }
        initializer {
            MatchViewModel(
                quiz = container.quizService,
                prefs = container.prefs,
                runs = container.quizRunStore,
                rewards = container.streakRewards,
                center = container.celebrationCenter,
            )
        }
        initializer {
            RoommateViewModel(container.roommateService)
        }
        initializer {
            TrickyViewModel(container.trickyRepository)
        }
        initializer {
            KeyboardViewModel(container.prefs)
        }
        initializer {
            StatsViewModel(stats = container.statsService)
        }
        initializer {
            InsightViewModel(
                dailyLoop = container.dailyLoopService,
                runs = container.quizRunStore,
                corpus = container.corpusRepository,
                wordDao = container.db.wordDao(),
            )
        }
        initializer {
            MeViewModel(container.db.wordDao(), container.backupService)
        }
        initializer {
            CorpusViewModel(
                repo = container.corpusRepository,
                importer = container.corpusImporter,
                guardianKeyStore = container.guardianKeyStore,
                prefs = container.prefs,
            )
        }
        initializer {
            SentenceViewModel(
                session = container.corpusSessionService,
                explain = container.corpusExplainService,
                lookup = container.wordLookup,
                translator = container.corpusTranslateService,
                rewards = container.streakRewards,
                center = container.celebrationCenter,
            )
        }
        initializer {
            ArticleViewModel(
                repo = container.corpusRepository,
                translate = container.corpusTranslateService,
                lookup = container.wordLookup,
                dictionary = container.dictionary,
                wordDao = container.db.wordDao(),
            )
        }
    }

    val appearance by container.prefs.appearance.collectAsStateWithLifecycle()
    val keyMap by container.prefs.keyBindings.collectAsStateWithLifecycle()

    // 书桌与阅读页是同一份会话：在书桌上点开一本，进阅读页直接就在那里，不必再读一遍库。
    val readerVm: ReaderViewModel = viewModel(factory = appViewModelFactory)

    ImmerlexTheme(appearance) {
        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val currentRoute = backStack?.destination?.route

        // 首页的"开始今日阅读"和底栏走的是同一套换栏逻辑，否则两处会一个存状态一个不存。
        // 不存也不还原状态：一还原就会把舍友页、易混词页这类挂在某栏上面的子页一起带回来，
        // 点主页却回到子页。各页的数据本来就从库里现读，换栏时没什么可丢的。
        val goToTab: (String) -> Unit = { route ->
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id)
                launchSingleTop = true
            }
        }

        // 测验、连连看、长难句都是一段要连着做完的事：底栏一露出来，切走就等于把这一组丢在身后，
        // 回来还得重新找入口。它们各有返回键，那里才是离开的路。
        // 外刊原文页另算：它要读长文，往下滑时由那一页自己把底栏收起来，回滑再放回去。
        var articleBarHidden by remember { mutableStateOf(false) }
        val showBottomBar =
            currentRoute != ROUTE_QUIZ && currentRoute != ROUTE_MATCH && currentRoute != ROUTE_SENTENCE &&
                !(currentRoute == ROUTE_ARTICLE && articleBarHidden)
        Scaffold(bottomBar = {
            if (showBottomBar) {
                AppBottomBar(
                    slots = Destinations.entries.map { NavSlot(it.route, it.labelRes, it.icon) },
                    currentRoute = sectionOf(currentRoute),
                    onSelect = { slot -> goToTab(slot.route) },
                )
            }
        }) { padding ->
            NavHost(
                navController = navController,
                startDestination = Destinations.HOME.route,
                modifier = Modifier.padding(padding),
            ) {
                composable(Destinations.HOME.route) {
                    val vm: HomeViewModel = viewModel(factory = appViewModelFactory)
                    HomeScreen(
                        vm,
                        onStartReading = { goToTab(Destinations.DESK.route) },
                        onStartQuiz = {
                            navController.navigate(quizRoute(QuizMode.DUE)) { launchSingleTop = true }
                        },
                        onStartEarly = {
                            navController.navigate(quizRoute(QuizMode.EARLY)) { launchSingleTop = true }
                        },
                        onStartReview = {
                            navController.navigate(quizRoute(QuizMode.REVIEW)) { launchSingleTop = true }
                        },
                        onStartTricky = {
                            navController.navigate(quizRoute(QuizMode.TRICKY)) { launchSingleTop = true }
                        },
                        onStartMatch = {
                            navController.navigate(ROUTE_MATCH) { launchSingleTop = true }
                        },
                        onStartSentence = {
                            navController.navigate(ROUTE_SENTENCE) { launchSingleTop = true }
                        },
                        onOpenRoom = {
                            navController.navigate(ROUTE_ROOM) { launchSingleTop = true }
                        },
                    )
                }
                composable(Destinations.DESK.route) {
                    DeskScreen(
                        vm = readerVm,
                        onRead = { navController.navigate(ROUTE_READER) { launchSingleTop = true } },
                        onOpenArticle = { id ->
                            navController.navigate(articleRoute(id)) { launchSingleTop = true }
                        },
                        onOpenCorpus = {
                            navController.navigate(ROUTE_CORPUS) { launchSingleTop = true }
                        },
                    )
                }
                composable(ROUTE_READER) {
                    ReaderScreen(
                        readerVm,
                        keyMap,
                        onOpenSettings = {
                            navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                        },
                        onOpenDesk = { goToTab(Destinations.DESK.route) },
                    )
                }
                composable(Destinations.ME.route) {
                    val vm: MeViewModel = viewModel(factory = appViewModelFactory)
                    MeScreen(
                        vm,
                        onOpenStats = {
                            navController.navigate(ROUTE_STATS) { launchSingleTop = true }
                        },
                        onOpenInsight = {
                            navController.navigate(ROUTE_INSIGHT) { launchSingleTop = true }
                        },
                        onOpenBank = {
                            navController.navigate(ROUTE_BANK) { launchSingleTop = true }
                        },
                        onOpenSettings = {
                            navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                        },
                    )
                }
                composable(ROUTE_STATS) {
                    val vm: StatsViewModel = viewModel(factory = appViewModelFactory)
                    StatsScreen(
                        vm,
                        onTakeRevenge = {
                            navController.navigate(quizRoute(QuizMode.NEMESIS)) { launchSingleTop = true }
                        },
                    )
                }
                composable(ROUTE_INSIGHT) {
                    val vm: InsightViewModel = viewModel(factory = appViewModelFactory)
                    InsightScreen(vm)
                }
                composable(ROUTE_BANK) {
                    val vm: WordBankViewModel = viewModel(factory = appViewModelFactory)
                    WordBankScreen(vm, onOpenTricky = {
                        navController.navigate(ROUTE_TRICKY) { launchSingleTop = true }
                    })
                }
                composable(ROUTE_SETTINGS) {
                    val vm: SettingsViewModel = viewModel(factory = appViewModelFactory)
                    val material: MaterialViewModel = viewModel(factory = appViewModelFactory)
                    val corpus: CorpusViewModel = viewModel(factory = appViewModelFactory)
                    SettingsScreen(
                        vm,
                        material,
                        corpus,
                        onOpenBible = { navController.navigate(ROUTE_BIBLE) { launchSingleTop = true } },
                        onOpenKeyboard = { navController.navigate(ROUTE_KEYBOARD) { launchSingleTop = true } },
                        onOpenCorpus = { navController.navigate(ROUTE_CORPUS) { launchSingleTop = true } },
                        onOpenAbout = { navController.navigate(ROUTE_ABOUT) { launchSingleTop = true } },
                    )
                }
                composable(ROUTE_QUIZ) { entry ->
                    val mode = QuizMode.entries.firstOrNull {
                        it.name == entry.arguments?.getString("mode")
                    } ?: QuizMode.DUE
                    val vm: QuizViewModel = viewModel(factory = appViewModelFactory)
                    LaunchedEffect(mode) { vm.start(mode) }
                    QuizScreen(vm, keyMap, onExit = { navController.popBackStack() })
                }
                composable(ROUTE_MATCH) {
                    val vm: MatchViewModel = viewModel(factory = appViewModelFactory)
                    MatchScreen(vm, onExit = { navController.popBackStack() })
                }
                composable(ROUTE_BIBLE) {
                    val vm: BibleViewModel = viewModel(factory = appViewModelFactory)
                    BibleScreen(vm, onBack = { navController.popBackStack() })
                }
                composable(ROUTE_ROOM) {
                    val vm: RoommateViewModel = viewModel(factory = appViewModelFactory)
                    RoommateScreen(vm, onBack = { navController.popBackStack() })
                }
                composable(ROUTE_TRICKY) {
                    val vm: TrickyViewModel = viewModel(factory = appViewModelFactory)
                    TrickyScreen(vm, onBack = { navController.popBackStack() })
                }
                composable(ROUTE_KEYBOARD) {
                    val vm: KeyboardViewModel = viewModel(factory = appViewModelFactory)
                    KeyboardScreen(vm, onBack = { navController.popBackStack() })
                }
                composable(ROUTE_CORPUS) {
                    val vm: CorpusViewModel = viewModel(factory = appViewModelFactory)
                    CorpusScreen(
                        vm,
                        onBack = { navController.popBackStack() },
                        onOpenArticle = { id ->
                            navController.navigate(articleRoute(id)) { launchSingleTop = true }
                        },
                    )
                }
                composable(
                    ROUTE_ARTICLE,
                    arguments = listOf(navArgument("articleId") { type = NavType.LongType }),
                ) { entry ->
                    val articleId = entry.arguments?.getLong("articleId") ?: 0L
                    val vm: ArticleViewModel = viewModel(factory = appViewModelFactory)
                    LaunchedEffect(articleId) { vm.open(articleId) }
                    ArticleScreen(
                        vm,
                        onBack = { navController.popBackStack() },
                        onBarVisibility = { visible -> articleBarHidden = !visible },
                    )
                }
                composable(ROUTE_SENTENCE) {
                    val vm: SentenceViewModel = viewModel(factory = appViewModelFactory)
                    SentenceScreen(vm, onExit = { navController.popBackStack() })
                }
                composable(ROUTE_ABOUT) {
                    AboutScreen(onBack = { navController.popBackStack() })
                }
            }
        }
    }
}

private enum class Destinations(
    val route: String,
    val labelRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    HOME("home", R.string.tab_home, Icons.Filled.Home),
    DESK("desk", R.string.tab_desk, Icons.Filled.Create),
    ME("me", R.string.tab_me, Icons.Filled.Person),
}
