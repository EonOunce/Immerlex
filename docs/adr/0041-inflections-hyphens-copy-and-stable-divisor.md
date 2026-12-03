# 0041 — 查词认词形与连字符、分段按当天开工总数、题面可复制

## 背景

用户 2026-12-03 提了五条，都是日常用出来的：

1. `intervals` / `worked` / `making` 这些复数、过去式、现在分词在查词时查不到。
2. 每日分段看起来是「当前剩余词数 ÷ 3」而不是「今天的总数 ÷ 3」——读完一章或答错几题之后，一组就变短了。
3. `two-year` 这类连字符词查不到。
4. 做题的地方希望能长按选中复制。
5. 英→中题干右侧的朗读按钮一出现就挤动题干列宽，卡片跟着变形。

## 决定

### 1. 词形还原与连字符回退（`core.material.WordLookup`）

查词顺序固定为：**原样 → 词形还原候选 → 连字符候选**，每一层都先在本机三处数据
（词库、ECDICT、素材）里试，试到第一处有结果就用；全部没有才照实返回「没查到」。

- `lemmaCandidates`：只处理单个词，给复数 / 三单、过去式与过去分词、现在分词、
  比较级与最高级、`-ly` 副词，外加一张约 40 条的不规则表（be / have / go / children /
  better / lying 这类）。规则分支宁可多给几个错候选，因为最终只采用本机数据里真的存在的那个，
  不会因为候选把 `intervals` 认成别的词。少于 3 个字母、含空白或连字符的词不在这里处理。
- `hyphenCandidates`：`two-year` 依次试 `two year`（当短语）、`twoyear`（去掉连字符）、
  `year`（最后一个成分）；同样只采用本机数据里存在的那一个。
- 返回结果的 `query` 仍是你点的原样（`intervals`），释义来自被还原到的原形（`interval`）。

这条只扩查词，不动出题、不动排期；阅读页词卡与测验查词共用同一个 `WordLookup`，所以两边同时生效。

### 2. 分段被除数固定为当天开工总数（Room v20）

`QuizService.todayTotal()` 以前每次都现场算 `todaysQueue()`（原始到期队列 + 新词）。
问题是这份队列在一天里会缩：

- 答错写 `recall AGAIN`，词被排到明天，从今天的原始队列里消失；
- 新词第一次作答写 `learn`，从 `newWords` 里消失；
- 阅读页真记账的 `recall` 会把到期日推远。

于是「今天的词数 ÷ 3」在不同时刻得到不同的段长，越做越短。

现在**一天只落一格**：`daily_loop` 新增 `quizTotal INTEGER NOT NULL DEFAULT 0`（Room v20），
`todayTotal()` 先读这一天那一行，`quizTotal > 0` 就直接返回；没记过才现算一次并写回。
写回时保留同一行的 `dueCleared` / `makeupConsumed`（REPLACE 语义下不能把它们冲掉），
`DailyLoopService.info()` 的 upsert 也透传已有的 `quizTotal`。
开工总数为 0 的休息日不落行，各入口照旧走 `QuizRound.perSegmentOr` 的池子回退。
第二天 `epochDay` 变了，自然重新记一格。

被除数的口径与 v4.4 一致：`reviewWords + newWords` 去重后的**词数**，不是题数。

### 3. 题面长按复制与固定朗读位（`feature/quiz/QuizQuestionBody.kt`）

- 整个题面（题干、选项、作答结果）包一层 `SelectionContainer`，长按即可选中复制。
- 题干上的查词手势从 `detectTapGestures` 换成自定义的 `detectTapOnly`：
  `awaitFirstDown(requireUnconsumed = false)` → `waitForUpOrCancellation()`。
  长按被选中逻辑接管时 `waitForUpOrCancellation()` 返回 null，查词不会被误触发；
  轻点抬手即查词。选项卡片、按钮的点击行为不变。
- 朗读按钮外面套一个固定尺寸（64×40dp）的 `Box`：按钮该出现就出现、不该出现就空着，
  题干列宽和卡片高度在答题前后保持一致。

## 后果

- 词形还原采用的只是本机已有数据，不会凭空造释义；本机三处都没有原形时，仍然显示点的那个词查不到。
- `two-year` 这类词优先当短语查（素材里若真有 `two year`），否则退回最后一个成分 `year`；
  中间的 `two` 不会被单独查。
- 每日段长在一天内稳定；升级当天第一次打开今日页时记下当天剩余的词数，
  所以升级当天不会追溯成「今天零点时的数」——从第二天起完全按开工时算。
- 老 `daily_loop` 行的 `quizTotal` 是 0，表示那一天没记过，读取时会现算并补写。
- `daily_loop` 的表行数仍在 `SyncFingerprint` 里；只加列不加表，指纹不变。
- 题面复制使用 Compose 自带的选中容器，不额外申请权限、不写剪贴板以外的任何地方。
- 固定朗读位会让没有朗读能力的机器在题面右侧留一格空白；这是为了布局稳定付出的代价。

## 验证

- JVM：`WordLookupTest` 新增词形 / 连字符 / 原样优先 / 本机无原形四类断言；
  `QuizServiceTest` 新增「队列从 30 缩到 20，分段仍按 30 除」与「第二天重新落一格」。
- 迁移：`DailyLoopMigrationTest` 新增 v19→v20：打卡与补卡标记保留，`quizTotal` 必须读成 0。
- 设备：在 `emulator-5554` 上覆盖安装，确认长按可选中复制、轻点仍作答/查词，
  以及朗读按钮出现与否不改变题干宽度。
