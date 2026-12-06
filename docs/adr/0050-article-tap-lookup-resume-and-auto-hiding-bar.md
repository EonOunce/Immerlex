# 0050 外刊原文页：点词查词、记住读到哪、卷动时收起底栏

日期：2026-12-06（v5.0 之后的一刀，随 v5.1.0 发出）
状态：已实现

## 背景

用户 2026-12-05 对外刊原文页（v5.0.0 的 `ArticleScreen`）提了四件事：

1. 点一个单词就要能查词，而且**从下面升上来**，别整页盖住正文。
2. 「记住上次阅读到」——重进这一篇接着上次的位置读。
3. 排版要像用户给的参考图：大标题、来源一行小字、正文行距宽松。
4. 往下滑时把底栏收起来（读长文时那五格一直占着屏幕）。

同一批讨论里还有一条针对测验题面的（朗读按钮别挤句子），已在 `QuizQuestionBody` 落在
标题那一行、不再占固定的 64×40 栏位——不属于本 ADR。

## 决定

- **查词走底部弹层**：`app/ui/DictionaryCard.kt` 新增 `LookupBottomSheet`（`ModalBottomSheet`，
  最高 420dp，左右与底部 24dp），内容与测验里那张 `LookupCardDialog` 共用同一对
  `LookupTitle` / `LookupDetails`，两处不各写一份。查询本身复用唯一的
  `core.material.WordLookup`：`phraseAt` 先认短语、认不出查单词，原形 → 词形还原 → 连字符
  三层都照旧。点中的字符位置由 `TextLayoutResult.getOffsetForPosition` 换算成 offset，
  ViewModel 里再用 `articleId` 比对丢弃换篇之后的迟到结果。
- **位置按句记，不按像素**：`corpus_article.lastReadSentenceId`（Room v24，默认 0）在
  `markParagraphRead` 的同一个事务里被推到该段的最后一句；原文页打开时把它折成
  「段落号 + 1」当 `LazyListState` 的起始项（列表第 0 项是标题）。**不存滚动像素**——
  字号、行距、屏宽一变像素就失去意义，句子 id 不变。
- **排版**：标题与来源 / 链接作为列表第一项（`headlineSmall` 加粗、34sp 行高），
  正文 1.8 倍行高、段间 20dp；字号仍跟 `AppPreferences.appearance.fontScale`，
  字体跟 `readingStyle`（默认 / 试卷档对正文照常生效）。
- **底栏自动收起**：原文页用 `snapshotFlow(firstVisibleItemIndex to firstVisibleItemScrollOffset)`
  判方向——往下滑且不在顶部就 `onBarVisibility(false)`，往上滑就 `true`；
  `ImmerlexRoot` 用 `articleBarHidden` 把原文页从底栏里摘掉，离开页面时
  `DisposableEffect` 复原，不会把别的页面的底栏留在隐藏态。

## 后果

- 原文页与测验共用同一套查词卡片与同一条 `WordLookup` 路径，短语 / 变形词的能力
  两边自动一致。
- 读到哪按句记，旧文章（v24 之前导入、`lastReadSentenceId = 0`）从开头读起，
  不会凭空猜一个位置。
- 底栏隐藏只影响原文页；其余页面的底栏逻辑（v4.4 测验与连连看整条不显示）不动。
- 没有新增网络请求、没有新表（`lastReadSentenceId` 只是加列），
  `SyncFingerprint` 仍是 23 张表。
