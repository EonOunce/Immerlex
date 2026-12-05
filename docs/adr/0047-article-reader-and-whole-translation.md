# 0047 外刊原文页：整篇译文 + 只练读过的句子

日期：2026-12-05
状态：已实现（`emulator-5554` 实走，真机未验）

## 背景

用户 2026-12-05 定下长难句的用法顺序（原话）：

> 我觉得长难句练习的逻辑应该是，先在英语原文中阅读过，然后再回来练习

以及：

> 在原本的阅读页里，加一个原文阅读页，并且可以向 api 生成译文，可以长按原文显示该句子的翻译（最后我想做成类似扇贝阅读的功能）

同一批讨论里还定死了三条边界：**译文整篇一次翻完**、**只练读过的句子**、**读过的凑不满 3 句就提示「先读一篇」**。

在此之前，语料导入后直接就能练习——句子从没被读过也可能出现在题面上，与"先读后练"的顺序相反。同时 `corpus_article` 只存内容哈希、不存正文，所以根本没有一个地方能把整篇英文按段落读出来。

## 决定

1. **原文页是阅读页的一个入口，不是新功能**。书架页（`ShelfPage`）多一组「外刊」，卡片即文章，点开进 `ArticleScreen`（路由 `article/{articleId}`）。顶部：返回、标题、「译出整篇」胶囊。
2. **正文由句子重拼，原句一字不改**。`corpus_article` 继续不存正文；`corpus_sentence` 新增 `paragraph`，`CorpusRepository.read()` 按 `paragraph` 分组还原段落。导入时 `SentenceSplitter` 已经知道每句属于第几段，随句子一起落库。**v22 之前导入的文章 `paragraph` 全是 0**（进库时段落信息已丢），整篇显示为一段；重新导入一次即恢复分段——不做猜段落的回填。
3. **「读过」是一个写一次的标记**：`corpus_sentence.readAtSec`（可空）。原文页按可见区域报 `onSeen(index)`，段落首句进入可视区即 `markParagraphRead`，SQL 带 `AND readAtSec IS NULL`，第一段落的那一秒写一次、之后不再动。**刻意不复用 `updatedAtSec`**：那一列在 `SyncFingerprint` 的读数里，读一篇文章不该让下次同步多问一句「本机又动过」。
4. **练习只从读过的句子里选**。`CorpusSessionService.plan` 先把可练句按 `readAtSec != null` 过一遍；不足一组（`SentenceSelection.SESSION_SIZE = 3`）就回新空态 `NotReadEnough(read, needed)`，界面文案「读过的句子还不够一组，先去外刊原文里读一篇。」——**不再退到"随便哪句"**，顺序是用户定的。过了这一关才做目标词匹配，后面五种空态不变。
5. **今日页那张卡不许报一个点进去就被拦下的数**：`HomeViewModel` 的 `sentencePlayable` 改成 `corpusStats.readPlayable`（读过 ∩ 能切块），并且 `playable > 0 && readPlayable < 3` 时卡片直接写「先读一篇」。管理页统计行同口径（`共 N 篇 · M 句 · K 句可练`）。
6. **整篇译文：一次翻完、分批落库**。`CorpusTranslateService` 与「问为什么」同构——`pending()` 取这一篇还没译的句子，`BATCH = 20` 句一批问模型要 JSON，逐批 `save()` 进新表 `corpus_translation`，每批之后回调界面重读，让译好的句子先显示。某一批失败就停在那批，前面已落库的不回滚，`TranslateOutcome.Done(translated, remaining)` 说清还剩几句；再点一次只补没译的。**一句都没问到来才是 `Unavailable`**（没配 key 或第一批全失败），界面一句「没问到译文，先配好 AI 接口」。
7. **长按看译文**：译文没到之前长按只提示「这句还没有译文，先点「译出整篇」」，**绝不现编**；有译文就地展开在句子下方的胶囊里，再长按收起。
8. **AI 只给中文**：原句不由它生成、不由它改写，它不判分。`corpus_translation` 与 `corpus_explain` 同属派生数据——**不进 `SyncFingerprint`**（仍 23 张表），删文章/删句子随 `ON DELETE CASCADE` 一起清掉。

## 后果

- Room **21 → 22**：`corpus_sentence` 加 `paragraph INTEGER NOT NULL DEFAULT 0` 与 `readAtSec INTEGER`（可空），新表 `corpus_translation(sentenceId PK, zh, createdAtSec, FK CASCADE)`。`CorpusReadMigrationTest` 覆盖 21→22；`MIGRATION_20_21` 的 `createSql` 仍记 v21 列集合，两步一起重放。
- 升级当天所有旧文章的 `readAtSec` 都是 NULL，长难句入口会真的显示「先读一篇」——这是要的口径（用户："只练读过的"），不是回归；读一篇任意文章即解除。
- 已有 `corpus_practice` 进度不受影响；只练读过的会让老语料练习量变小，直到用户把那些文章读一遍。
- 「译出整篇」需要 AI 接口；没配 key 时译文表保持为空、长按只提示，不伪造任何译文。
- 长按展开依赖长按手势；`ArticleScreen` 每行一个 `pointerInput(sentenceId) { detectTapGestures(onLongPress = …) }`，不影响正文选中复制（原文页本刀没做复制）。

## 验收（`emulator-5554`）

- 今日页长难句卡写「先读一篇」（`scratch/walk-20-now.png`）。
- 直接进长难句被拦下：「读过的句子还不够一组，先去外刊原文里读一篇。」（`walk-21-gate-blocked.png`）。
- 书架 → 外刊 → 文章页：返回 / 标题 / 「译出整篇」，四句英文逐字显示（`walk-34-article2.png`）。
- 未译时长按 → 「这句还没有译文，先点「译出整篇」」（`walk-35-longpress.png`）；事库 `corpus_translation` = 0 行（没配 key，不伪造）。
- 读完后重进长难句：直接进题面「词块拼装 · 第 1/1 句 · 本组词 ubiquitous」，词块胶囊与「不确定」都在（`walk-36-gate-lifted.png`）；库里这一篇 4 句 `readAtSec` 全部非空、按真实写一次路径落库。
- 验收门：`:core:fsrs:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` → 635 项 JVM 单测 0 失败，lint 0 error（仍那两条既有 `VectorPath` 告警）。
- **诚实的一条**：整篇译文只有 JVM 单测（`CorpusTranslateServiceTest` 7 条）与未配 key 的降级路径实走，真实模型的一次完整翻译没有跑（模拟器没有用户 key，key 也不该出现在任何日志或会话里），真机上第一次点「译出整篇」才算验收。
