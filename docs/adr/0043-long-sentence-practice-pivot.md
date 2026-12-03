# 0043 — 长难句练习转成独立功能：外刊原句 + 词块拼装

## 背景

2026-12-03 实现的「阶段 A」（ADR 0042）把词块拼装做成了单词测验的第六种题型，
句子来自 `quiz_material.example`。用户随后明确否掉了这条路：

> 之前不管怎么样，都是 AI 出的题，我想要的是单独作为一个题目，锻炼我的长难句能力，
> 而且题目的来源是考研同款杂志。

素材例句大量是「中文句子里嵌一个英文词」，既不是真实英文原句，也不够长；
把拼装塞进 `QuizType` 还会让它继承「一题一个词、四选一记账、认出闸门」的整套语义，
而用户要练的是**句子本身**。用户还逐条定死了边界：英文必须来自真实外刊原文、一个字不改；
AI 不生成句子、不判分、不翻译；句子按本机语料倒排检索匹配近期在学的词；
题面是词块拼装 + 结构干扰块、程序精确判题；只有「问为什么」才调 AI，一句话、同一错误缓存；
进度看同一句的到访与查词数变化，7 天后改成自己写；限时真题本刀不做。

## 决定

### 1. 独立功能，不再是 `QuizType`

- 撤掉 `QuizType.CHUNK_ASSEMBLY`、`ChunkAssemblyBuilder`、`AssemblyQuestionBody`、
  `QuizQuestion.assembly`、`QuizState.assemblyOrder/assemblySubmitted`、
  `QuizResume` 的 assembly 键与分支、`RecognitionGate` 的拼装特判，以及
  `core.quiz.AssemblySentences.kt` 与其测试；旧 `quiz_session` 含未知题型时按既有策略
  整组丢弃。**没有 Room 迁移**（`quiz_session` 是 JSON）。
- 新功能落在 `core.corpus` + `feature/sentence`，有自己的入口、路由、会话与进度表；
  **不写 `review_logs`、不改 FSRS、不影响今日到期 / 连续天数 / 战绩**。
- 切块与过滤规则在阶段 3 以新参数重建（2–6 词一块、3–10 块、18–55 token），
  不原样搬运阶段 A 的 3–8 块规则。

### 2. 文本来源只有真实的，且原样保存

- 三条导入：纯文本（标题 + 正文）、URL（客户端下载并保守抽取正文）、Guardian API
  （用户自己的 key，存 EncryptedSharedPreferences，不硬编码、不打印、不提交）。
- 正文抽取不可靠就拒绝导入，不把导航 / 广告切进句子表；导入按文章一个事务，半篇不入库。
- 语料只存本机 Room（v21 六张表），**不打包进 APK、不提交仓库、不进 release 资产**。
- 每篇保留标题、来源、URL、许可备注与导入时间。

### 3. 选句用本机倒排索引，不用 AI

- `corpus_token` 同时存 `surface`（小写、保留 `'` `’` `-`）与 `lemma`（只有本机数据里
  确实存在的候选才采用，否则等于 surface）。
- 目标词池：今天到期 → 最近 7 天学过 / 回忆过 → 易错词；找不到匹配时退到词库任意已学词。
- 生词口径 = 在词库里，或在 ECDICT `dict.tag` 含 `ky` 的 4,799 词里——不新增资源。
- 可练句硬门槛：纯英文、18–55 token、含明确从句或非谓语、生词 ≤ 3、切出 3–10 块且能
  逐字重建原句；任何一条不满足就不进候选（句子仍入库，只是不出题）。
- 一组 3 句，同一句 7 天内不重复；排序由匹配数、到访次数、最后到访时间与
  `stableHash(sentenceId, seed)` 决定，续做 / 重进顺序稳定。

### 4. 判题与干扰块

- 答案块 ID 序列判题，不比拼接字符串；槽内数量达到正确块数即自动提交一次。
- 干扰块优先取其他可练句的真实块，不足时用固定诱饵表（although / despite / which /
  that / having done / to do），最多 2 个；**干扰块绝不写进 `corpus_chunk`**。
- 答后并排「你拼的 / 原文」，错的块标红；长按复制、点词查词（`WordLookup`）答前答后都可用。

### 5. AI 只在「问为什么」

- 用户点按才发请求，输入原句 + 用户顺序 + 正确顺序，输出一句话指出第一个错位块；
  `signature = stableHash(用户块 ID 序列)`，同句同错只问一次，缓存进 `corpus_explain`。
- 模型只用 `deepseek-flash` / `deepseek-v4-pro`；失败静默、可重试，不堵塞练习。
- AI 不判分、不改原句、不生成英文、不翻译。

### 6. 进度只看句子自身的练习数据

- `corpus_practice`：到访次数、拼对次数、首次 / 最近查词数（按每次到访的去重词面数计）、
  首末时间；这一句 7 天后再来走自写重现（无词块、归一化逐词 diff、不判对错），
  再 7 天回到拼装。
- 界面上「查词 8 → 2」是同一句读得越来越懂的硬证据；只在本机，不进分享卡。

### 7. 同步指纹要看得见"同一行被改过"

- 语料贡献 = 文章数 + 最大 `importedAtSec`、句子数 + 最大 `updatedAtSec`、
  练习行数 + 最大 `lastAtSec`；token / chunk 是可重建派生数据，不进指纹。

## 后果

- 单词测验回到五种题型；阶段 A 的代码与 ADR 0042 只作历史记录，不再有 `CHUNK_ASSEMBLY`
  入口、题面或记账分支。撤销这一步**没有 Room 迁移**。
- 长难句的题量取决于用户导入的真实语料，而不是素材包；没有语料时入口显示空态，
  不现编句子。
- 学习进度与词汇 FSRS 彻底分开：这个功能无论怎么练，都不会让词汇"提前毕业"或
  改变今日待办。
- 阶段 1 验收：全量 JVM 单测、`assembleDebug`、`lintDebug` 通过，既有五题型与续做不受影响；
  后续阶段按 `docs/chunk-assembly-and-corpus-development.md` 的 1 → 6 顺序推进。

## 阶段 3 验收（2026-12-03）

- 六件纯函数落在 `core.corpus`：`SentenceSplitter` / `EnglishTokenizer` / `LemmaIndexer` /
  `PlayableFilter` / `RuleChunker` / `ChunkIndexer`，参数取路线文档 §4.3 / §5.1：
  18–55 token、生词 ≤ 3、专有名词 ≤ 3、2–6 词一块、3–10 块、逐字重建。
- 切块只认作者自己的标点（`,` `;` `:` 破折号）与明确的从句连接词；超过 6 词的片段只在
  介词边界补切，`to`、`X by X`、`like to`、`for a while` 一类不碰；**任何拿不准的边界都
  让整句放弃**（引号内边界、括号不配对、切完无法逐字重建）。验收中补了一条
  「块不能以挂着的虚词收尾」（`DANGLING_TAIL`：`managers to | whom`、`who has been | in`），
  只作用于自己发明的从句 / 介词边界，作者的逗号照切。
- 离线报告（`scratch/corpus/`，不进仓库）：13 个免 key 的 Guardian / BBC RSS 共 1,289 句，
  出块 43 句；人工抽查 40 句不重复、201 个边界，6 处不自然（`complied | with`、`compared |
  with`、`compares | with`、`left | behind`、`which | she says`、`preparing to visit | from
  the UK`），自然率 **97%**，达到 ≥ 30 句、≥ 90% 的门槛。其中三处是同一个「动词 + 介词」
  模式，两处来自作者逗号（`which, she says`），这一刀不为它们再加特例表。
- 出块率低是取舍不是 bug：801 句可用句里 635 句因「长片段找不到安全介词切点」整句放弃，
  另有 116 句边界落在引号内。语料仍全部入库，只是不出题；阶段 5 的 URL 导入取正文全文
  后，候选量应显著高于 RSS 摘要。
- 门：**547 项 JVM 单测 0 失败**，`assembleDebug` 通过，`lintDebug` 0 error（仍是两条既有
  `VectorPath` 警告）。旧 `CHUNK_ASSEMBLY` 的切块器 `AssemblySentences.kt` 已按本 ADR 第 1 条
  删除，没有两套规则并存。
