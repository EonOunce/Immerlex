# 0044 — 长难句练习阶段 4：确定性选句 + 拼装作答 + 自写重现 + 问为什么

## 背景

按 `docs/chunk-assembly-and-corpus-development.md` §10 推进到阶段 4。阶段 2 已建好 Room v21
六张表与 `core.corpus` 骨架，阶段 3 已把断句 / 分词 / 索引 / 可玩过滤 / 切块做成纯函数
（ADR 0043 阶段 3 段）。这一阶段要把这些能力接成一条能真正练起来的路：

- 4a 拼装：目标词池 → 候选排序 → 3 句一组 → 点选 / 撤回 / 自动提交 → 并排对照 → 查词计数；
- 4b 自写重现：7 天后同句、无词块、归一化逐词 diff、不判对错；
- 4c 「问为什么」+ 缓存。

约束不变：英文只来自用户导入的真实外刊原文、原样不改；AI 不生成句子、不判分、不翻译，
只在用户点按「问为什么」时回一句话；这一层**不写 `review_logs`、不碰 FSRS、不影响今日
到期 / 连续天数 / 战绩**，进度只落在 `corpus_practice`。

## 决定

### 1. 选句与会话在 core，界面只按阶段推进

- `core.corpus.SentenceSelection`（纯函数）负责排序与选组：命中几个目标词（surface 优先于
  lemma）→ 没练过先 → 距上次更久先 → 句长更接近 25 词 → `sentenceOrderKey(sentenceId, seed)`
  稳定打散；一组 3 句、7 天内不重复（`RECENT_DAYS = 7`），一组凑不满才拿最近碰过的补位，
  补位的不再算「首次到访」。练法按到访次数奇偶循环：0 次拼装、1 次后自写（`modeOf`）。
- `core.corpus.CorpusSessionService.plan(now)`：目标词池取今日到期 → 近 7 天学过 / 回忆过 →
  易错，去重后按词面集合匹配 `corpus_token`（surface 与 lemma 同一词只算一次）；一句都匹配
  不上时退到词库任意已学词（`upcomingWords`）。整个选句过程只读本机数据、不调 AI。
- `AssemblyPlan.build` 出盘面：正确块 id 是原文序号，真实干扰块优先（2–6 词、与正确块不重名、
  最多 4 个），不足 2 个补固定诱饵（最多 2 个）；盘面顺序只由块面与会话 seed 决定。
- 判题只比块 ID 序列（`AssemblyBoard.judge(picked) = picked == answer`），填满正确块数即自动
  提交一次（`shouldSubmit`），干扰块也算一格、塞错的必然判错。
- `SentencePlan` 有四种空态 + `Ready`：没有语料 / 没有能对上的词 / 语料里没有可练的句 /
  今天练过了，界面各说各的，不合并成一句。

### 2. 进度只写 `corpus_practice`

- 一句离开答题状态时 `recordVisit(sentenceId, lookedUp, solved, now)` 落一次到访：`solved`
  只在拼装判对时为真，自写传 `null`（它不计拼对、不改 `solves`）；`firstLookupCount` 只在
  首次到访且原本未知时写入，之后一直保留第一遍的数。
- 答完又查了几个词走 `updateLookups(...)`，只更新 `lastLookupCount`，不再算一次到访。
- `LookupTrend.after(prior, lookedUp)`：只有第二次及以后到访、且第一遍确实记过数时才给出
  「上次查 N 个，这次 M 个」；`improved = last < first` 是同一句越读越懂的硬证据，只在本机。

### 3. 「问为什么」只在用户点按、且真拼错时

- `CorpusExplainService.ask(...)` 先查缓存（键 `AssemblyPlan.signatureOf(sentenceId, picked)`
  = 句子 id + 错位块序列的稳定哈希）；命中直接返回，未命中才调模型，超时 30 秒，只缓存成功。
- 模型只用 `deepseek-flash` / `deepseek-v4-pro`；失败静默返回 `Unavailable`，界面写「没问到，
  再点一次」，不堵塞练习。
- AI 只回一句中文指出第一个错位块（结构名 + 相邻关系），不翻译整句、不冒充判分。

### 4. 入口与导航

- 今日页「长难句」入口（`EntryCard`）**永远可点**：语料还没导入时进去看空态说明，而不是
  一张按不动的卡。数字取 `CorpusRepository.stats().playable`（本机可练句数）。
- 路由 `ROUTE_SENTENCE` 与测验 / 连连看一样**不显示底栏**，离开走左上角返回。

## 与路线文档 §7 的四处出入（有意）

1. **翻页用一颗「下一句」按钮，不靠"再点答题区"**（路线 §7.3 写的是答后点答题区翻页）。
   答后的原文要留给点词查句与长按复制，两个手势会打架；一颗明确按钮更稳。（v4.3 单词测验
   用「答完点选项区翻页」是因为那一屏没有查词手势，长难句这里不同。）
2. **目标词提示在答前可点查**（路线 §7.2 默认答前不露英文原文）。拼装题面的词块本就含有英文，
   目标词不是答案；把「本组词」做成答前可点的胶囊，边拼边查，不必先答完再回查。
3. **多一种空态 `NoMoreToday`**（路线 §6.4 只列三种）。「有句子、也能对上，只是今天全练过了」
   和「语料里没有可练的句」是两回事，分开说，用户才知道是明天再来还是该导入。
4. **「问为什么」只在真拼错时出现**（`correct == false && !doubted`，且必须是拼装模式）。
   放弃（不确定）与自写模式都不问：放弃时没有"第一个错位块"可谈，自写不判对错。

## 后果

- 英语原句在答前以"词块"形式出现（拼装模式），是题面本身；完整原句只在答后与自写对照里
  展开。这条与"AI 不生成句子"一致——题面就是原文切出来的块，一个字符没改。
- 练习进度与词汇 FSRS 彻底分开；无论在这里怎么练，都不会让词汇提前毕业或改变今日待办。
- 阶段 4 验收：`LookupTrend.after` 补了 7 条纯函数单测（首次 / 未到访 / 默认哨兵 / 变少 /
  持平 / 变多 / 负数夹到 0）。全量 **JVM 单测 584 项 0 失败**（app 583 + FSRS 参考向量 1），
  `assembleDebug` 通过，`lintDebug` 0 error（仍是两条既有 `VectorPath` 警告）。
- **Room 停在 v21，一步迁移没写、数据一条没动**。
- 诚实的一条：真正的"8→2"整屏实走要等阶段 5 导入真实语料才能在设备上跑（本机现在没有语料）；
  选句确定性、7 天规则、拼装判题、自写 diff、查词趋势这几件纯逻辑已由 JVM 单测锁住
  （`SentenceSelectionTest` 12 + `AssemblyPlanTest` 11 + `SelfWriteDiffTest` 7 + `LookupTrendTest` 7），
  阶段 5 导入落地后再补模拟器 golden path。
- 未获用户明确要求不 commit / tag / push / release。
