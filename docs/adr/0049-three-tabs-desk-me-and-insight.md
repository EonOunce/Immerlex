# 0049 底栏三格、书桌、我的与统计页；翻译不做离线

日期：2026-12-06
状态：已实现（`emulator-5554` 待走，真机未验）

## 背景

用户 2026-12-06 那一批要求里的一条（原话）：

> 我要重构一下，把页面只划分为首页（就像当前的首页，主要的任务是进入练习，把）/书桌（做成图三这样，点击就能阅读）/我的（把战绩、词库、设置放进去并合理排版），底栏的排序也像这三个顺序改变一下

讨论时把两处歧义问定了（用户逐条选定）：

- 书桌**只摆自己的内容**：连载 / 短篇 / 外刊 / 以后导入的中文小说，卡片流，按最近读过排。
- 统计位置：**战绩也是「我的」里的一个入口；「我的」里再加一个统计，把统计相关的都放进去**。统计页收阅读篇数 / 阅读词数 / 每日英文阅读量 + 原来首页的「近况」卡（13 周热力图 + 30 天趋势）+ 战绩页的「最近测验」。战绩页只留段位 / 巅峰 / 影子对决 / 宿敌复仇 / 炫耀卡，首页不再画任何图。

同一批里的第六件事「翻译能不能像离线翻译软件那样不问 API」用户选了**不做，保留在线**，这里一并落档。

## 决定

1. **底栏从五格改成三格，顺序就是首页 / 书桌 / 我的**（`ImmerlexRoot.Destinations`：HOME / DESK / ME）。`AppBottomBar` 本身不用改结构——它按 `Destinations` 列表画格子，三格等分；旧的书架、战绩、词库、设置四个格子全部下移成子页。
2. **书桌是「挑书」的整页**，住在 `feature/reader/DeskScreen.kt`（复用书架那套 `shelfHue` / `shelfPalette` / `ShelfCard`，不跨 feature）。正在读的那本摊在最上面（`ReadingNowCard` + 继续读），下面所有连载 / 短篇 / 外刊排成 112dp 的 1:1 色块卡，按 `sortAt`（连载取上次阅读、短篇取创建、外刊取导入）从近到远。点一张就进阅读页或原文页；新建连载 / 写短篇 / 语料管理收成顶部三颗 `PillChip`。长按短篇仍是多选删除。**书桌不摆别人的东西**，所以没有推荐、没有预设内容。
3. **「我的」只做入口**：`feature/me/MeScreen.kt` 四颗胶囊——战绩 / 统计 / 词库 / 设置，外加一行本机词库概况（共 N 词 · 新词 N · 今日到期 N，`MeViewModel` 直接读 `WordDao`）。它不复制任何一页的内容。
4. **统计是新的一页**（`feature/insight`）：`InsightViewModel` 同时注入 `DailyLoopService`（热力图 / 趋势）、`QuizRunStore`（最近测验）、`CorpusRepository`（阅读统计）。两张数字卡（阅读篇数、阅读词数）+ 每日英文阅读量柱图 + 「学习近况」（热力图 + 趋势）+ 「最近测验」。**热力图 / 趋势 / 最近测验在别处一律不画**：`HomeScreen` 去掉 `RecentCard`（`feature/home/HomeCharts.kt` 删除），`StatsScreen` 去掉 `RecentRunsCard`，`RecentRunsCard` / `modeLabel` / `accuracy` 从 `feature/stats/StatsCards.kt` 搬到 `feature/insight/InsightRuns.kt`，`StatsCards.kt` 只留 `DuelCard` / `RevengeRow` / 段位那几个拼名字的函数。
5. **子页仍显示底栏，亮的是它所属那一格**：`ImmerlexRoot.sectionOf(route)` 把子路由折回两格——书桌：阅读页 / 原文页 / 语料页；我的：战绩 / 统计 / 词库 / 设置 / 关于 / 故事档案 / 键位 / 易混词。点那一格走 `goToTab` 回它自己的根页。测验 / 连连看 / 长难句照旧整条隐藏（一气做完的事，离开走返回键）；外刊原文页例外，它保留底栏但**往下滑时收起**（见 ADR 0050）。
6. **阅读页状态共享**：`ReaderViewModel` 提到 Activity 作用域（`ImmerlexRoot` 里 `viewModel(factory = appViewModelFactory)`），书桌和阅读页拿的是同一个实例，从书桌点进阅读不重读库、也不丢当前章。
7. **「首页开始今日阅读」改成去书桌**（`onStartReading = goToTab(DESK)`）：写章节、挑书都发生在书桌和阅读页，首页只负责"今天做什么"。
8. **不做离线翻译**（用户选「不做，保留在线」）。理由落进 `about_corpus_body`：离线模型要么几十到几百 MB 挤进安装包，要么质量低到把句子意思带歪；没网时只照实说没问到，绝不现编。译文仍走 `CorpusTranslateService` 的在线「译出整篇」。
9. **关于页补两节**（`about_nav_title/body`、`about_insight_title/body`），`about_home_body` 去掉热力图 / 趋势两段、改成"已搬到我的 › 统计"，`about_stats_body` 把那一长段"最近测验"换成一句搬家说明，`about_shelf_title/body` 改称「书桌与短篇」。没再用的 `reader_shelf` 字符串删掉。

## 后果

- **底栏点击语义变了**：以前五个格子各是一页；现在三格，书桌 / 我的 是"根页"，它们下面的子页共享同一格高亮。系统返回键仍按导航栈退。
- **词库 / 设置 / 战绩 / 统计四页没有左上角返回键**（它们原来就是根页）：从"我的"进来后，回上一级要么点底栏那一格（回我的根页），要么用系统返回。这是三格化的直接代价，没有为它加四颗返回箭头。
- **最近测验换页**：战绩页少一块，统计页多一块；`quiz_runs` 数据本身一条没动，纯粹是搬家。
- **首页少一张卡**：热力图 / 趋势从首页消失后，首页只剩"今天做什么"（到期、两扇门、提前复习、易错、连连看、长难句、室友、分享卡）。用户明确说首页"主要的任务是进入练习"。
- 书桌复用 `feature/reader` 内部的 `shelfHue` / `ShelfCard`（internal），没有新建 `feature/desk`：书桌就是书架的另一种摆法，拆成两个 feature 会逼着把配色和卡片再复制一份，违反"feature 之间禁止横向依赖"。
- **本刀没有 Room 迁移**：统计用的三样数据（`daily_loop`、`quiz_runs`、`corpus_*`）都是已有的表；Room 23→24 的三处列 / 表（`corpus_article.lastReadSentenceId`、`corpus_read_day`、`chapters.sourceText`）属于原文页与中文导入两刀，见 ADR 0050 / 0051。

## 验收

- 验收门：`:core:fsrs:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`（结果见本批最后一刀的总验收记录）。
- `emulator-5554` 待走：三格底栏顺序、书桌卡片流与继续读、"我的"四个入口、统计页四块（数字卡 / 每日柱图 / 近况 / 最近测验）、子页高亮、首页不再有图。
- **诚实的一条**：搬运本身靠编译 + 后续总验收锁住；`app/ui/AppBottomBar.kt` 没改结构，只是喂给它的列表从 5 项变 3 项。
