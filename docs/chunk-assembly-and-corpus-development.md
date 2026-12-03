# 长难句练习（外刊原句）：开发与验收手册

> 状态：**2026-12-03 转向定稿；阶段 1–5 已完成并在 `emulator-5554` 实走过（真机未验、未发版），阶段 6 待做**。
> 各阶段的决定与出入见 `docs/adr/0043`（转向）、`0044`（阶段 4）、`0045`（阶段 5 三条导入）。
>
> 本文取代旧的「阶段 A/B/C/D」词块拼装规划。旧的阶段 A 把词块拼装做成单词测验的第六种题型
> （`QuizType.CHUNK_ASSEMBLY`），素材取自 `quiz_material.example`；用户否掉了这个方向，
> 该题型已在阶段 1 从单词测验里撤掉（工作区改动已还原，备份在 `scratch/stage-a-removed/`）。
> `docs/adr/0042-chunk-assembly-stage-a.md` 只作为历史记录保留，不再代表路线；
> 转向决定见 `docs/adr/0043-long-sentence-practice-pivot.md`。
>
> 本文是唯一路线与验收手册。后续模型开工前先读 `AGENTS.md`、本文与当前代码；代码与本文冲突
> 时以用户最新决定为准，并在同次会话更新本文或对应 ADR。

## 0. 为什么转向

用户要练的是**长难句**，不是"把一个单词塞进一句短例句"：

- 句子来自**考研同款外刊的真实原句**，一个字符都不改；
- 长度 18 词以上，带从句或非谓语结构，生词不超过 3 个；
- 它是一个**独立的练习题**：同一句第一周带选项做、一周后再来自己写；查词次数下降是硬证据；
- 不跟单词的 FSRS 卡、认出闸门、今日到期混在一起；
- AI 不出句、不判分、不翻译；只在用户点「问为什么」时说一句结构解释。

旧的阶段 A 把这套东西硬塞进四选一的题型体系（一句一词、跟着单词的排期走、素材是 AI 写过的
例句），既练不到长句，也把"真实原句"这条底线弄丢了。所以撤掉题型、另起功能。

## 1. 目标与边界

### 1.1 做什么

1. 本机保存外刊**原文**（标题、来源、URL、导入时间、许可备注、正文句子）。三条导入：
   贴纯文本、贴 URL 自动抽取正文、Guardian API（用户自己的 key）。
2. 对每句英文做**断句、分词、倒排索引**，按目标词检索真实原句。
3. 把检索到的句子切成 2–6 词一块的词块，打乱，配上干扰块，用户点选拼回原句，程序按块 ID
   序列严格判题。
4. 答后并排显示「你拼的 / 原文」；可长按查任意词；点「问为什么」时才问一次 AI，答案按
   「句子 + 错误顺序」缓存。
5. 记录每句的到访次数、拼对次数、首次 / 最近一次到访的查词个数；一句 7 天后再现。
6. 语料只在本机，不进 APK、不进仓库、不上传。

### 1.2 不做什么

- 不生成英文句子，不改写原句，不做语义相似度评分，不引入 embeddings。
- 不做整篇回译、不做中译英、不做翻译自评（旧的 L2/L3 整条删除）。
- 不做真题和限时考试（用户 2026-12-03 定为**本刀不做**）。
- 不用一条通用正则"抓正文"：抽取不可靠就拒绝导入，宁可不收。
- 不把外刊接入单词测验、不另建一套词汇排期。
- 不做多用户、云语料、在线搜索门户。

### 1.3 四个已定口径

| 项 | 决定 |
|---|---|
| 生词口径 | **词库 + 考纲 + 缩写**：一个词在用户词库里，或在 ECDICT 的**任一考纲标签**里（约 14,133 词，不止 `ky` 那 4,799），或在一小批常用缩写里，都算"认识"；三边都不在才算生词。每句生词 ≤ 3 个才可练。见 ADR 0045 第 4 条 |
| 干扰块 | **真实块优先 + 固定诱饵**：先从语料里其它句子抽真实块，不足再补固定结构诱饵 |
| 无近期词匹配 | **退到词库任意已学词**；连这个都没有才显示空态 |
| 限时真题 | **本刀不做** |

## 2. 数据：Room v21 六张表

### 2.1 DDL

```sql
CREATE TABLE corpus_article (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  sourceType TEXT NOT NULL,        -- text / url / guardian
  sourceKey TEXT NOT NULL,         -- 规范化 URL / Guardian 文章 id / 标题+来源哈希
  title TEXT NOT NULL,
  source TEXT NOT NULL DEFAULT '', -- 刊物名，可空
  url TEXT NOT NULL DEFAULT '',
  publishedAtSec INTEGER,
  importedAtSec INTEGER NOT NULL,
  licenseNote TEXT NOT NULL DEFAULT '',
  contentHash TEXT NOT NULL
);
CREATE UNIQUE INDEX idx_corpus_article_source ON corpus_article(sourceType, sourceKey);
CREATE UNIQUE INDEX idx_corpus_article_hash ON corpus_article(contentHash);

CREATE TABLE corpus_sentence (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  articleId INTEGER NOT NULL REFERENCES corpus_article(id) ON DELETE CASCADE,
  seq INTEGER NOT NULL,
  text TEXT NOT NULL,              -- 原句，只 trim 与折叠空白，绝不改写
  textHash TEXT NOT NULL,
  tokenCount INTEGER NOT NULL,
  hasClause INTEGER NOT NULL DEFAULT 0,
  lastUsedAtSec INTEGER,
  updatedAtSec INTEGER NOT NULL
);
CREATE UNIQUE INDEX idx_corpus_sentence_seq ON corpus_sentence(articleId, seq);
CREATE UNIQUE INDEX idx_corpus_sentence_text ON corpus_sentence(articleId, textHash);

CREATE TABLE corpus_token (
  lemma TEXT NOT NULL,
  sentenceId INTEGER NOT NULL REFERENCES corpus_sentence(id) ON DELETE CASCADE,
  surface TEXT NOT NULL,           -- 原文 token 小写，保留连字符与撇号
  PRIMARY KEY(lemma, sentenceId, surface)
);
CREATE INDEX idx_corpus_token_lemma ON corpus_token(lemma);
-- 复合主键以 lemma 开头，盖不住外键子列 sentenceId；Room 的 schema 校验要求这条索引存在。
CREATE INDEX idx_corpus_token_sentence ON corpus_token(sentenceId);

CREATE TABLE corpus_chunk (
  sentenceId INTEGER NOT NULL REFERENCES corpus_sentence(id) ON DELETE CASCADE,
  seq INTEGER NOT NULL,
  text TEXT NOT NULL,
  kind TEXT NOT NULL,              -- 切分依据：punct / subordinator / preposition / length / whole
  wordCount INTEGER NOT NULL,
  PRIMARY KEY(sentenceId, seq)
);

CREATE TABLE corpus_practice (
  sentenceId INTEGER PRIMARY KEY REFERENCES corpus_sentence(id) ON DELETE CASCADE,
  visits INTEGER NOT NULL DEFAULT 0,
  solves INTEGER NOT NULL DEFAULT 0,             -- 拼装模式首次提交即正确
  firstLookupCount INTEGER NOT NULL DEFAULT -1,  -- -1 = 还没记过
  lastLookupCount INTEGER NOT NULL DEFAULT -1,
  firstAtSec INTEGER NOT NULL DEFAULT 0,
  lastAtSec INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE corpus_explain (
  sentenceId INTEGER NOT NULL REFERENCES corpus_sentence(id) ON DELETE CASCADE,
  signature TEXT NOT NULL,         -- 用户那一版错误块顺序的稳定哈希
  text TEXT NOT NULL,
  createdAtSec INTEGER NOT NULL,
  PRIMARY KEY(sentenceId, signature)
);
```

### 2.2 字段规则

- `text`：只 `trim` 首尾、把连续空白（含换行）折成一个空格；其余一个字符不改。显示、判题、朗读都用它。
- `textHash`：`text` 的 SHA-256；同一篇重导时用来防重复句子。
- `hasClause`：只按明确从句连接词 / 非谓语结构标 1，不假装句法分析。
- `sourceKey`：URL 用规范化后的 URL（去 fragment、去常见追踪参数）；Guardian 用文章 id；
  纯文本用「规范化标题 + 来源」的哈希，两者都空才用正文哈希。
- `contentHash`：整篇规范化正文（去标签后）的 SHA-256。同一来源重导、内容没变 → 直接跳过；
  内容变了 → 同一事务里替换该文章的句子、token、chunk（旧 practice 行随 cascade 一起没）。
- `corpus_chunk` 只存原文正确块；干扰块**不落库**，出题时现取。
- `lastUsedAtSec` 在句子被排进一组时更新；`visits` 在真正显示给用户时 +1。
- `corpus_practice` 与 FSRS 无关：不改 `words`、不写 `review_logs`、不影响今日到期。
- `corpus_explain` 是缓存，不是业务事实；清掉不影响练习。

### 2.3 迁移与测试

- `MIGRATION_20_21` 一次建六张表；v20 老数据一字不动，六张新表为空。
- 迁移测试至少覆盖：v20→v21 旧数据完好、v1→v21 全链、唯一索引阻止重复文章与重复句、
  删文章级联清空句子 / token / chunk / practice / explain、同一 URL 重导不加行。
- 不提前建句子进度以外的表；`corpus_sentence_mastery` 这类旧方案整条不做。

### 2.4 同步指纹

`SyncFingerprint` 收语料的三项贡献（拼进 `syncedExtras` 那一行）：

- 文章数 + `MAX(importedAtSec)`；
- 句子数 + `MAX(updatedAtSec)`；
- `corpus_practice` 行数 + `MAX(lastAtSec)`。

只数行数不够：同一篇文章重导后句子行数可能不变；只做一遍练习也只改一行。token 与 chunk 是
可重建派生数据，不进指纹。

## 3. 句子从哪来：三条导入

### 3.1 纯文本

标题 + 正文。最稳，先做。正文按空行分段，段内断句。`sourceType = text`。

### 3.2 URL

用户贴 URL，客户端下载后抽取正文。必须区分：网络不可达 / HTTP 错误 / TLS 失败 / 正文为空 /
格式不支持（PDF、视频页等）。抽取只认明确的正文容器（`article` / `main` 等）或高密度文本块；
拿不准就**拒绝导入**，不把导航、广告、相关阅读切进句子表。`sourceType = url`。

### 3.3 Guardian API

用用户自己的 key（EncryptedSharedPreferences，绝不硬编码、绝不打印、绝不提交）。只在确认当前
API 条款与署名要求后实现；正文长期保存是否允许以当时的条款为准。`sourceType = guardian`。

### 3.4 来源与许可

每篇保留标题、来源、URL、许可备注、导入时间；答后至少显示标题与来源，不在 UI 隐去来源。
用户导入的正文不进入 AI，除非用户在「问为什么」里明确触发（那一句会发给已配置的模型）。

### 3.5 事务与错误

- 一篇文章的导入（正文 + 句子 + token + chunk）是一个 `withTransaction`；任一步失败整篇不入库，
  不留半篇。
- 跨层错误用 sealed outcome（`CorpusImportOutcome` 一类），不把裸异常抛给 UI。
- 网络失败不损坏已导入数据；重导同来源按 `contentHash` 判断跳过或替换。

## 4. 断句、索引、过滤

### 4.1 断句

- 处理常见缩写（Mr. / Dr. / U.S. / e.g.）、小数、引号、括号；拿不准就合句，不把半句入题库。
- 过滤 URL、邮箱、列表碎片、全大写标题行、长度 < 8 词或 > 55 词的片段。
- 句号、问号、感叹号、闭合引号后的边界才算句末；分号不断句。

### 4.2 索引

- tokenizer 输出 `surface`（原文小写，保留 `'` `’` `-`）与 `lemma`。
- `lemma` 只在规则能给出、且本机数据里确实存在该候选时采用；否则 `lemma = surface`。
  不为检索现编原形，不改写原句。
- 同一词在一句出现多次，检索结果仍只返回该句一次。
- 索引只服务检索；显示与判题永远用 `corpus_sentence.text`。

### 4.3 过滤（可练性）

一句必须同时满足：

1. 纯英文，不含中文字符、控制字符、URL、邮箱；
2. 18 ≤ token 数 ≤ 55；
3. 带从句或非谓语结构（`hasClause = 1`，判据是明确的连接词 / `-ing` / `-ed` / `to do` 结构，
   且必须有一个真正的谓语动词在附近，沿用 B1 收窄后的 `hasClauseVerb` 口径）；
4. 生词 ≤ 3（见 4.4）；
5. 能切成 3–10 块且逐字重建原句（见 5.3）；
6. 不是标题、图注、引用块之外的碎片。

任一条不满足：整句不出题，但**仍入语料**（索引与统计照留），只是不参与选句。这样语料管理页
能报"共 N 句，其中可练 M 句"。

### 4.4 生词口径

一个 token 算"认识"，当且仅当：

- 它的 `surface`（弯引号折成直引号、剥掉所有格 `'s`）在下列三份并集里，或
- 它的 `lemma`（只在同一份并集里取候选）在这三份里。

并集由 `core.corpus.CorpusVocabulary.knownWords()` 给出，判据全项目只有这一处：

- 用户词库的每个词面（过 `wordSurface`），
- ECDICT 里**带任一考纲标签**的词（`dict.tag` 非空，约 14,133 词）——不是只取 `ky` 那 4,799 词：
  真实外刊里 `summer` `body` `who` 都不在考研表内，只按 `ky` 判会变成句句话都有生词、
  没有一句可练（ADR 0045 第 4 条），
- 一小批 `CONTRACTIONS`（`don't` / `it's` / `o'clock` 这类在 ECDICT 里一个标签都没有）。

三者都不在才算生词。专有名词（首字母大写且不在这三份里）不计入生词，但同一句里专有名词
超过 3 个也放弃（读不懂）。缩写、数字不参与计数。

## 5. 切块与干扰块

### 5.1 切块规则

沿用 B1 验证过的"少切、认不准就放弃"：

1. 优先在 `,` `;` `:` `—` 这些明确边界之后切；
2. 在 `because / although / while / when / if / that / which / who` 等从句连接词之前切；
3. 长片段可按介词短语边界再切，但**不得**拆开固定短语（`X by X` 保护）、所有格、连字符词；
4. 每块 2–6 词；不足 2 词的碎块并给邻居；合并后仍不足 3 块或超过 10 块，整句放弃；
5. 括号、引号不配对，或边界落在引号内部，整句放弃；
6. 切成后必须能按顺序逐字重建原句（见 5.3）。

`kind` 记这一块的边界来由，供离线报告与调试，不参与判题。

### 5.2 干扰块

- 先取**真实块**：从语料里其它可练句子抽 2–4 个块，要求 2–6 词、与本题任一正确块不逐字相同
  （大小写不敏感）、不与正确块拼出另一条合法语序（抽到就换）；
- 真实块不足时补**固定诱饵**：`although` / `despite` / `which` / `that` / `having done` / `to do`
  这类结构诱饵，最多 2 个；
- 干扰块只在展示池里，答案 ID 序列不含它们；用户点中干扰块即判错；
- 同一会话、同一句的展示顺序与干扰块由 `stableHash(sentenceId, seed)` 稳定决定，重开不变。

### 5.3 重建校验

tokenizer 保留每个 token 前后的原始 separator；切块按块聚合 token 与 separator，
`join` 回去必须与 `corpus_sentence.text` **逐字符相等**。不相等 → 整句不参与练习（仍入语料）。
这一条是硬闸门，不是"差不多"。

## 6. 选句

### 6.1 目标词池

按优先级取今天的词：

1. 今天到期（`todaysQueue().reviewWords`）；
2. 近 7 天学过 / 回忆过的词（`review_logs` 里的词，按 `DayBoundary` 取窗口）；
3. 标了易错的词（`tricky_words`）。

去重后换成词面集合。检索时 `surface` 命中排前、`lemma` 命中排后。

### 6.2 候选过滤与排序

候选句必须：可练（4.3 全过）、不是今天已经练过的（`corpus_practice.lastAtSec` 不在今天）、
且至少命中一个目标词。排序：

1. 目标词命中数多者先（同一句命中两个正在学的词，比命中一个更值）；
2. 没练过（`visits = 0`）先；
3. 距上次到访更久先；
4. 句长更接近 25 词先；
5. 同分用 `stableHash(sentenceId, seed)` 稳定打散。

不用 `ORDER BY RANDOM()`；同一会话、同一天重进顺序不变。

### 6.3 一组三句

一次进入练 **3 句**（`SESSION_SIZE = 3`），同一组内不重复；不足 3 句有多少练多少。
没有近期词可匹配时，退到词库任意已学词重试一遍（决定 3）；仍为空才显示空态。

### 6.4 空态

- 语料为空：「还没有导入外刊文章」，给一个去导入的入口（设置页语料分区）。
- 语料有、但没有一句能匹配任何已学词：「这些句子里暂时没有你学过的词」。
- 语料有、匹配到但都不可练：「这几句太长或生词太多，先不练」。
三种空态文案分开，不合并成一句。

## 7. 练习界面与判题

### 7.1 入口与路由

- 今日页加一枚「长难句」胶囊，位置在测验入口区（提前复习之后）；
- 新路由 `ROUTE_SENTENCE`，进入后**不显示底栏**（与测验一致），左上角返回退出；
- 设置页新增折叠分区「外刊语料」，进入 `feature/sentence/CorpusScreen.kt`：导入、文章数 / 句子数 /
  可练句数、逐篇删除。不在今日页加解释卡。

### 7.2 屏面

1. 题型角标「长难句 · 词块拼装」；
2. 目标词提示（这一句是为了练哪个正在学的词）；
3. 答案槽：按点选顺序显示已填块，未填只显示空槽；
4. 词块池：`FlowRow`，每项最小触控 48dp；正确块与干扰块混在一起；
5. 答前不显示英文原句、不显示中文翻译、不自动朗读；
6. 答后：正误、原文、你拼的那一句（并排）、朗读（手动）、「问为什么」、下一句。

### 7.3 判题

- 点未选块：追加到答案序列；点已填块：撤回，其余顺序保持；
- 选满正确块数量（= 正确答案块数）后自动提交一次；
- 正误只看块 ID 序列是否等于答案序列；**不比拼接后的字符串**；
- 提交后禁止改序；再点答题区进入下一句；
- 干扰块不算"正确块数量"的一部分：用户若先塞了干扰块，槽内数量达到正确块数时触发提交，
  序列必然不等，一次判错；提交前可以随时撤回；
- 「不确定」：直接揭示原文，按"没拼出"记一次到访结果，不写任何 FSRS 记录。

### 7.4 答后

- 并排显示「你拼的」与「原文」，错的块标红；两者都来自同一 `corpus_sentence.text`，
  不经过 AI；
- 「问为什么」见第 8 节；
- 长按任意文字走 `SelectionContainer` 系统复制；长按不触发提交；
- 点词查词：答前答后都可，走 v4.7/v4.8 的 `WordLookup` → `LookupCardDialog`（只查不动词库）；
  目标词本身也允许查（这里不是测验，不涉及递答案）。

### 7.5 自写重现（7 天后）

同一句 7 天后再被选中时，**不给词块池**，只给目标词提示与一个多行输入框，用户凭记忆自己写出
整句；提交后与原文并排，程序做**归一化逐词 diff**（小写、折叠空白、忽略首尾标点差异），把
不一致的词标出来，显示"对上了 N / M 个词"。这一模式：

- 不判对错、不写任何记录、不计 `solves`，只计一次到访与查词数；
- 用户自己看 diff，觉得差不多就点「下一句」；
- 没有词块、没有干扰块，不引入 AI。

### 7.6 查词与计数

- 每次进入一句，新建一个内存集合 `lookedUp`；
- 用户通过 `LookupCardDialog` 查任意词时，把 `normalizeSurface(被点的词面)` 加进集合（同一词查
  多少次只算一个）；
- 离开这一句时写 `corpus_practice`：`visits + 1`、`lastAtSec = now`；
  `firstLookupCount` 若为 -1 则写本次个数，`lastLookupCount` 每次覆盖；
- 答后那一屏底部一行小字：`查词 8 → 2`（只有两次都记过才显示），这是"同一句越来越读得懂"的硬证据；
- 计数只在本机，不上传、不进分享卡。

## 8. 问为什么（AI，按需缓存）

- 只在用户点「问为什么」时调用；不给按钮就不发请求；
- 输入：原句、用户这一版错误块顺序、正确块顺序；输出：**一句话**，指出第一个错位的块、
  它应该挂在哪里（语法结构名称 + 正确的邻接关系）；
- `signature = stableHash(用户块 ID 序列)`；同一句 + 同一错误顺序只问一次，之后读 `corpus_explain`；
- 模型只用用户已配置的模型（`deepseek-flash` / `deepseek-v4-pro`）；key 走
  EncryptedSharedPreferences，不打印、不提交；
- 失败静默：按钮变成「没问到」，不堵塞练习、不留空行；下次再点可重试；
- AI 不判分、不改原句、不生成英文答案；它的输出只作为一句解释展示。

## 9. 进度与复习

- `corpus_practice` 是唯一进度表：到访次数、拼对次数、首末查词数、首末时间；
- 同一句 7 天内不重复出（除非当天的一组凑不满 3 句，此时允许取最近到访的补，但不再计"首次"）；
- 7 天后再次选中同句时走 7.5 的自写模式；自写完成后再过 7 天回到拼装模式（循环）；
- 这一功能**不写** `review_logs`、不改 `words` 的 FSRS 字段、不影响今日到期 / 连续天数 / 战绩；
- 一组 3 句做完显示：这组拼对 N / 3、其中首次到访 N 句、查词从 X 降到 Y 的句子数（有数据才写）。

## 10. 阶段拆分与验收

后续模型必须按阶段 1 → 6 顺序推进，前一阶段验收不过不开始下一阶段。

阶段 1–5 都已经做完并在 `emulator-5554` 实走过，各阶段的决定、与本文的出入和验收证据在
`docs/adr/0043`（阶段 1 转向）、`0044`（阶段 4）、`0045`（阶段 5）；下面每一段保留**当初的验收标准**
原文，用作阶段 6 复查的清单，不是待办。

### 阶段 1：把词块拼装从单词测验里撤掉

- 删 `QuizType.CHUNK_ASSEMBLY`、`ChunkAssemblyBuilder`、`AssemblyQuestionBody`、
  `QuizQuestion.assembly`、`QuizState.assemblyOrder/assemblySubmitted`、`QuizResume` 里的
  assembly 键与分支、`RecognitionGate` 的拼装特判、相关字符串与关于页文案；
- 删 `AssemblySentences.kt` 及其测试（切块规则在阶段 3 以新参数重建，不原样搬）；
- 旧 `quiz_session` 里含未知题型的存档按既有策略整组丢弃，不做静默跳题；
- **没有 Room 迁移**（`quiz_session` 是 JSON）；
- 验收：全量 JVM 单测、`assembleDebug`、`lintDebug` 通过；既有五题型与续做不受影响。

验收命令：

```powershell
$env:JAVA_HOME='D:\dev-tools\jdk-21.0.12.1+1'
.\gradlew :core:fsrs:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon
```

### 阶段 2：Room v21 与 core.corpus 骨架

- 六张表 + `MIGRATION_20_21` + 迁移测试；
- `core.corpus`：`CorpusRepository`（唯一写入口，事务）、文章 / 句子 / token / chunk 模型与 DAO；
- `feature/sentence` 空壳页（只显示空态与统计）与设置页语料分区；
- `SyncFingerprint` 加语料三项；
- 验收：v20→v21 老数据一字不动、全链、级联删除、重复导入不加行；指纹单测。

### 阶段 3：断句、索引、过滤、切块

- `SentenceSplitter`（缩写 / 小数 / 引号 / 括号）、`EnglishTokenizer`、`LemmaIndexer`、
  `PlayableFilter`、`RuleChunker`、`ChunkIndexer`；
- 全部纯函数，JVM 单测覆盖：缩写不断句、连字符不拆、`side by side` 不拆、`and cheese for the
  long walk` 不当从句、重建逐字相等、块数 / 词数越界放弃、生词计数、专有名词豁免；
- 离线报告（只放 `scratch/`）：对用户导入的真实样本跑一遍，人工抽查 ≥ 30 句，边界自然率 ≥ 90%。

### 阶段 4：选句与练习界面

- 4a 拼装模式：目标词池、候选排序、3 句一组、点选 / 撤回 / 自动提交、并排对照、查词计数；
- 4b 自写重现：7 天后同句、无词块、归一化 diff、不计对错；
- 4c 「问为什么」+ 缓存；
- 验收：同 seed 顺序稳定、7 天规则、查词计数从 8→2、答前无英文原句、答后并排、长按复制
  不误提交、数字键不误选、朗读位稳定、空态三种分开。

### 阶段 5：三条导入

- 5a 纯文本；5b URL（保守抽取、五类错误分开）；5c Guardian API（用户 key、条款确认）；
- 验收：重复导入不加行、导入中断不留半篇、删文章无孤儿、断网可用已导入语料。

已完成（2026-12-03，`emulator-5554`，真机未验）。四条验收全过，决定、五类拒绝的原文与 Guardian
没能核对的那两条条款都写在 ADR 0045。相对本文的三处出入：「认识」的口径放宽到任一考纲标签
（第 4 节已照实改写，见 ADR 0045 第 4 条）；一篇**内部**重复的句子也要去重，否则唯一索引会把整篇
顶回来；`SentencePlan` 多裂一种空态 `NoTargetInPlayable`——「有 N 句可练」和「这 N 句里有你正在学的词」
是两个数。

### 阶段 6：验收与文档

- 全量单测、lint、debug 构建、模拟器 golden path（只 `emulator-5554`）；
- 更新 `AGENTS.md` 实际状态、ADR、关于页；
- 未获用户明确要求不 commit / tag / push / release。

## 11. 提交与文档纪律

1. 每阶段结束跑完整 JVM 单测、lint、debug 构建；有 Room 迁移再跑设备限定迁移测试（只打模拟器）。
2. 只提交本阶段相关文件；语料正文、导入样本、离线报告一律放 `scratch/`（已 gitignore），
   **不提交、不进 APK、不进 release 资产**。
3. 跨模块决定写 `docs/adr/`，本文保持为路线与验收手册。
4. 同步 `AGENTS.md` 的实际实现状态；规划不能写成"已实现"。
5. 未经用户明确要求，不 commit、不 tag、不 push、不建 release。
6. 若发布新版，仍必须携带 `manifest.json` 与当时全部 77 片素材包。
