# 0045 — 长难句练习阶段 5：三条导入（贴一段 / 从网址取 / 从 Guardian 取）

## 背景

阶段 4 把选句、拼装、自写、查词、问为什么接成了能练的一条路，但本机没有语料，
空态是真的空。阶段 5 要补的是「句子从哪里来」，而且必须是**真实外刊原句、一个字符不改**
（ADR 0043 的硬约束）。路线文档 §10 定的验收是：

> 5a 纯文本；5b URL（保守抽取、五类错误分开）；5c Guardian API（用户 key、条款确认）
> 重复导入不加行、导入中断不留半篇、删文章无孤儿、断网可用已导入语料

三条路的共同前提：语料只进本机 Room v21，**不进 APK、不进仓库、不进 release 资产、不上传**。

## 决定

### 1. 三条路共用一个出口，一篇文章一个事务

`core.corpus.CorpusImporter` 是唯一编排者，三条路各自只负责「把来源变成一篇
`CorpusArticleDraft`」，落库一律走 `CorpusRepository.import`：

- `importText(title, body)` — 别处复制来的正文，来源说不清就照原样收下，`sourceKey` 用正文哈希；
- `importUrl(rawUrl)` — 取一个网页，只认它自己标出来的正文（见第 3 条）；
- `importGuardianStories(stories)` — 一批文章，逐篇走同一个 `store`，空的 / 没 id 的只记 `skipped`；
  这一批来自第 8 条那一次「先选一栏」的响应，**导入不再发第二次请求**（2026-12-05 改，见第 8 条）。

一篇的正文 + 句子 + token + 词块在 `withTransaction` 里一起写，中途任何一步抛出都整篇不进，
所以「导入中断不留半篇」是结构性成立的，不靠事后清理。一批（Guardian）里前面已经收下的照旧
留下，跟取素材包一样：重试只补没做完的。切句、分词、切块是纯 CPU 活，整体钉在 `Dispatchers.IO`。

**重复判定分两层**：整篇按 `corpus_article.contentHash`（`sha256(normalize(body))`），内容没变
直接 `AlreadyImported` → 界面报「跳过 N 篇」，一行不加；同一 `sourceKey` 内容变了才在同一事务里
删旧写新（`replaced`）。另一层在一篇**内部**：`distinctSentences` 按 `sha256(normalize(text))`
去重，只留第一次出现的那句——`corpus_sentence` 对 `(articleId, textHash)` 有唯一索引，而真实的
Guardian 页面会把图片说明原样出现两遍，不去重整篇都写不进去（这一点是实跑踩到的，不是预防性设计）。

### 2. 错误通道是一条跨层枚举，中文只在 `app/ui/CorpusMessages.kt` 映射

`CorpusFailure { NOT_CONFIGURED, BAD_URL, UNREACHABLE, TIMEOUT, TLS, HTTP, EMPTY_BODY, UNSUPPORTED, RESPONSE, LOCAL }`
+ `CorpusFetchException`，对外只露 sealed `CorpusSyncOutcome.Stored(added, sentences, skipped, replaced) / Failed(failure, detail)`。
`guard { }` 把一切包在 IO 上、`CancellationException` 照原样抛出，兜底那一档映射成 `LOCAL`——
「库写不进去」和「连不上」必须是两句话，不能让人以为是自己网不好。

`HttpCorpusFetcher`：connect 15s / read 60s / call 90s，`followRedirects(true)`，一个链接一次 GET，
**不静默重试**；`SSLException`→TLS、`SocketTimeoutException`→TIMEOUT、其余连接错→UNREACHABLE。

### 3. URL 抽取保守到「拿不准就拒绝」

`HtmlScanner` 是单遍扫描器而不是 HTML 解析器（不引 Jsoup）：正文只认页面自己标出来的区域
（`role="main"` / `itemprop="articlebody"` / `data-element="articlebody"` 一类），`SKIP` 标签整棵子树
丢掉，标题按 `<h1>` → `og:title` / `twitter:title` / `title` meta → `<title>` 逐级退，实体按名字与数字解码。

路线 §3.2 要求五类错误分开说，实走对上的正是这五种：
非 HTML（`sample.pdf`）→「这一页不是网页，读不出正文」；有 HTML 但认不出正文区（`nav-only.html`）→
「这一页里认不出正文，改用贴一段」；4xx（`denied.html`）→「那边没有给出这一页」；连不上的端口 →
「等得太久，稍后再试」；服务把连接掐了（`broken.html`）→「连不上那个地址」。
**五种失败库里都是 0 行**——不把导航、广告、相关阅读切成句子，是这条闸门在守，不是靠运气。

### 4. 「认识」的口径从「考研表」放宽到「任一考纲标签 + 词库 + 缩写」

路线 §4.4 与 AGENTS.md 写的是「在词库或 ECDICT `ky` 里」。实现按 `ky` 跑不通：`summer`、`body`、
`who` 这些都不在考研表里，一篇外刊句句话都是生词，真实句子永远进不了练习池。
`CorpusVocabulary.knownWords()` 定成三份并集：

1. ECDICT 里**带任一考纲标签**的词（`syllabusWords()`，实测约 14,133 个，不是 `ky` 那 4,799 个）；
2. 用户词库的每个词面（过 `wordSurface`）；
3. 一小批 `CONTRACTIONS`（`don't` / `it's` / `o'clock` 这类在 ECDICT 里一个标签都没有）。

`predicate()` 另做两处换算，不做就会造出假生词：正文里的弯引号 `don’t` 折成直引号；所有格
`government's` 剥掉 `'s`（`lemmaCandidates` 只剥 `s`，会留一个孤零零的撇号）。
**这条只影响"哪些句子可练"，不影响词汇侧的生词判定、出题与排期。**

### 5. Guardian 只按最小口子取，key 只在 URL 里出现一次

`GuardianArticles`：`ENDPOINT = https://content.guardianapis.com/search`、`MAX_PAGE_SIZE = 10`、
`MIN_BODY_CHARS = 400`（正文短于这个数的在解析阶段就丢掉，不会变成一篇只有两句图片说明的"文章"），
`SOURCE_NAME` 与 `LICENSE_NOTE` 随文章落库。
key 从 `core.secret.GuardianKeyStore`（`SecretStore(context, "guardian_key")`，EncryptedSharedPreferences，
写不进就只在内存里留一份）读出，**只做 URL 拼接并 URL-encode**，绝不进日志、绝不进任何一句给用户的话、
绝不进备份。界面上那串是掩码 `•••…`，没填 key 时提交按钮不可点，且必须先勾一次条款确认（`acceptGuardianTerms()`）。

### 6. 三颗导入胶囊各自可点这件事，靠一次 busy 状态的原子写回

`CorpusViewModel.refresh()` 原本照抄 `_state.value = _state.value.copy(stats = repo.stats())`，
在挂起前把整份旧状态（含 `busy = true`）快照、挂起后原样写回，那一次 `busy = false` 就被吞掉了——
三条路全部按钮锁死。改成先读进局部变量、再 `_state.update { it.copy(...) }`，并在刷新前解锁。

### 7. 2026-12-05 修正：Guardian 的外壳是 `response`，不是 `data`

用户第一次拿真 key 试，界面回「那边回的内容读不懂」（`CorpusFailure.RESPONSE`），而「从网址取」回
「那边没有给出这一页」（`CorpusFailure.HTTP`）。两条都查清了：

- **读不懂是解析器的错，不是 key 的错。** Guardian Content API 把一切裹在顶层 `response` 里——
  `{"response": {"status": "ok", "results": [...]}}`，`status` 与 `results` 同级。`GuardianArticles.parse`
  原来去读 `root["data"]["results"]`，于是 HTTP 200、key 完全正确的响应也永远落在 `Unreadable`。
  依据是 Guardian 自己的文档：`content.guardianapis.com/docs` 里 `content_search.md` 的示例响应就是这个形状
  （那份 markdown 随页面加载，抓下来 17KB 可读；页面本身是 JS 外壳）。v4.9.0 发出去时 `GuardianArticlesTest`
  的 fixture 也把结果摆在 `data` 下，所以单测一直是绿的——这是"测试和实现一起错"的典型。现在 fixture
  改成真实外壳，并新增一条断言：旧的错形状 `{"status":"ok","data":{"results":[]}}` 必须仍是 `Unreadable`。
  ADR 里原先记的「没发过真请求」是准确的，正因为没发过真请求，这个错才活到了用户手里。
- **「从网址取」回那句 HTTP，是对方真回了一个非 2xx**，不是解析失败。为了让 401 / 403 / 404 分得开，
  `CorpusSyncOutcome.Failed` 与 `CorpusFetchException` 多带一个可空的 `httpStatus`，非 2xx 时由
  `HttpCorpusFetcher` 填上，界面那句从「那边没有给出这一页」变成「那边没有给出这一页（HTTP 403）」。
  实测：Guardian / BBC 给 OkHttp 的 UA 回 200；NYT / Economist / WSJ / FT 即便伪装 Chrome UA 也是
  401 / 403——付费墙与反爬，不靠改 UA 绕过（也不应绕过）。另一个常见来路是把 `content.guardianapis.com/search`
  填进「从网址取」：没有 `api-key` 的裸请求就是 401，它该走「从 Guardian 取」。

### 8. 2026-12-05：Guardian 改成「先选一栏，再挑篇目」

用户 2026-12-05 定的是**两步结合**：栏目**就这六个**（国际 / 商业 / 科技 / 科学 / 文化 / 教育），
**一页 10 条、先不做翻页**，取回来先看见标题列表，勾选要的才入库。原来那一版是「填 key → 点导入 →
把这一栏最新 10 篇一股脑写进库」，用户既不知道取回了什么，也没法只要其中两三篇。

**栏目名是本机的枚举，Guardian 那一份 `section` 只在 core 拼地址时用。**
`GuardianSection { WORLD("world"), BUSINESS("business"), TECHNOLOGY("technology"), SCIENCE("science"),
CULTURE("culture"), EDUCATION("education") }`（`core.corpus.GuardianArticles.kt`），中文在
`app/ui/CorpusMessages.kt` 的 `guardianSectionLabel()` 按档映射——六个栏目的中文不是硬编码在界面里，
也不是从网络上读回来的。`searchUrl(key, section, …)` 多带一个 `&section=`，仍然 `page-size ≤ 10`。

**取列表与入库是两个方法，中间不发第二个请求。** `CorpusImporter` 对外是三件事：

- `browseGuardian(key, section)` → sealed `GuardianBrowse.Listed(stories) / Failed(failure, detail, httpStatus)`：
  一次 GET，解析出 `GuardianStory`（含 `body`），**一篇都不写库**；空的一页是 `Listed(emptyList())` 而不是失败，
  界面据此报「这一栏没有能取的文章」而不是「连不上」。key 为空时在发请求**之前**就 `NOT_CONFIGURED`。
- `importGuardianStories(stories)` → `CorpusSyncOutcome`：拿的就是刚才那一页的正文，逐篇走 `store`。
- 旧的 `importGuardian(key, query)` 删掉，不留兼容重载。

`CorpusImporterTest` 里「挑中的那几篇入库」那一条把这件事锁死：browse 完 `take(listed.filter { … })` 之后
`fetch.asked.size` 仍是 **1**——**导入这一步一次网络请求都没有**，同一条里还锁了「再 `take` 同一页就是
`added = 0, skipped = 2`」（重复导入不加行这条在新流程下仍然成立）。

**界面因此是两张屏一张对话框**（`feature/sentence/CorpusGuardian.kt`，`GuardianImportDialog` 从
`CorpusImport.kt` 删掉，那文件只管贴正文与给网址两条路）：

- `GuardianPhase.KEY`：key（`PasswordVisualTransformation`）+ 首次的条款说明 + 六枚栏目胶囊；
  确认那颗按状态换字——正在取「正在取…」、第一次「知道了，取最新」、其余「取最新」。
- `GuardianPhase.LISTED`：栏目胶囊留在上面（再点一是换栏、二是把那一栏重新取一遍，用户自己决定，
  界面不自动刷新——开发者档一秒一次），下面是这一页最多 10 行可勾选的篇目（标题 + 发布日期，
  `publishedAtSec` 为 null 就不编一个日期顶上），确认那颗写「导入 N 篇」，没勾就不给点。

**取回的那一页只在内存里活一次。** `CorpusState` 里 `guardianStories` / `guardianPicked` 是对话框开着时的
唯一来源；`importGuardianPicked()` 与 `closeGuardian()` 都会把它们清空，所以下次打开必然回到填 key 那一屏，
正文不会在这台机器上多留一份。条款确认仍只在**真的发请求那一刻**记账（`browseGuardian` 里 `acceptGuardianTerms()`
由界面同时调用）。

## 验收（`emulator-5554`，2026-12-03，真机未验）

- **纯文本**：贴一段 9 句 → 入库；**URL**：真 Guardian 页面 327KB → 「入库 1 篇 · 21 句」；本机造的
  `offline-article.html` → 「入库 1 篇 · 6 句」，统计从「共 2 篇 · 30 句 · 4 句可练」到「共 3 篇 · 36 句 · 8 句可练」；
- **重复导入不加行**：同一个 URL 再取一次，服务端日志确有第二次 GET，页面仍是「共 3 篇 · 36 句 · 8 句可练」；
- **五类拒绝各说各的且 0 行入库**（见第 3 条）；
- **删文章无孤儿**：删一篇后 token / chunk / practice / sentence 的孤儿计数全为 0，`seq` 连续；
- **断网可用**：开飞行模式 + `svc data/wifi disable` + 杀掉本机服务器（设备 `ping 8.8.8.8` → Network is unreachable），
  长难句页照样发出「第 1/1 句 · 本组词 ubiquitous」、九个词块、离线拼完自动判出「顺序不对」并排显示
  「你拼的 / 原文」，`corpus_practice` 那一行 `visits=1 solves=0` 且 `lastAtSec` 往前走了一步；
  「问为什么」离线点两次都是「没问到，再点一次」，不卡不编；结果页「拼对 0 / 1 · 其中 1 句第一次练」；
- **Guardian 实取**：只验到界面（条款展示、key 掩码、没 key 不给提交）——本机没有 Guardian key，没发过真请求；
  **2026-12-05 补**：外壳修正后 `GuardianArticlesTest` 的 fixture 与真实响应逐字同形（含 `response` /
  `status` / `results` 与 `userTier` 等字段），`CorpusImporterTest` 新增「HTTP 拒绝记住状态码」一条，
  **613 项 JVM 单测 0 失败**、lint 仍两条既有 `VectorPath` 告警；**用户真 key 的端到端仍未验**，
  因为那串只该由用户自己敲进应用、不得经过任何日志或会话。
- 验收后已还原网络（`airplane_mode_on=0`、数据/Wi-Fi 重新启用，设备 `ping 10.0.2.2` 通）。

## 后果

- 语料进库只走 `CorpusImporter`，界面（`CorpusScreen` + `CorpusViewModel`）只认 `CorpusSyncOutcome`；
  以后加「从 RSS 取」是加一条同样的路，不动仓库、不动判题。
- 「N 句可练」与「今天能进组的句数」是两个数，所以 `SentencePlan` 多裂出 `NoTargetInPlayable`：
  语料里有可练的句子，但那几句里没有一个正在学的词。合并成一句空态就是假话。
- Guardian 的 `page-size ≤ 10` / 一页取回，意味着这一路的"最新一批"最多 10 篇，不做翻页；
  第 8 条之后这一页先当列表给人挑，挑中的才进库，所以"取一栏"本身不写任何数据，看一眼不取也没代价。
- **Room 停在 v21，一步迁移没写**；六张 `corpus_*` 表沿用阶段 2 那一份 schema。
- 与路线文档 §3.3 的出入要如实说：Guardian 的**署名要求与长期存储条款没能核对**——
  `/terms`、`/documentation/overview`、`/about` 三个地址当时都返回 404，只有开发者密钥页能读到，
  上面写明的限制（个人 / 非商业用途、每秒不超过 1 次调用、每天不超过 500 次）这一刀是照做的
  （一页、`page-size ≤ 10`、一个链接一次 GET、不重试）。真机上第一次点「从 Guardian 取」之前，
  这两条应当由用户自己再核一遍，界面上那句条款确认不是"已经替你核实过"的意思。
- 「认识」口径这次以代码为准（任一考纲标签 + 词库 + 缩写），路线 §1.3 / §4.4 与 AGENTS.md 的 `ky`
  说法在同一次会话里改掉，不留两处相反的描述。
