# 0046 — 正文字体两档：默认 / 试卷

## 背景

用户 2026-12-05 提「还有我希望可以加一个试卷字体的切换功能」。考研真题卷的正文是衬线字
（英文 Times、中文宋体），而 app 现在通篇是系统黑体——读起来像界面，不像卷子。

摆在面前的是三种落法：

- A. 只换英文（衬线），中文保持黑体。
- B. 连中文一起换（宋体感），英文换衬线。
- C. 打包一份字体文件进 APK，保证所有设备一样。

用户选了 **B**。

## 决定

### 1. 不打包字体，用系统自带的 serif 族

先核实可行性再定方案：从 `emulator-5554` 拉下 `/system/etc/fonts.xml`，里面

- `<alias name="times" to="serif" />` —— `FontFamily.Serif` 的英文落到 Times 那一族；
- `<family lang="zh-Hans">` 这一组含 `fallbackFor="serif"` 的 `NotoSerifCJK-Regular.ttc`
  —— 中文在 serif 下自动回退到思源宋体。

所以选 B **不需要往 APK 里塞任何一个字体文件**，安装体积一字节不变。代价写在下条。

### 2. 诚实的限制：Android 8/9 中文仍是黑体

`fallbackFor` 是 **Android 10（API 29）** 才引入的属性，本 app `minSdk 26`。
在 8/9 上，`FontFamily.Serif` 只把英文换成衬线，中文照旧回退成系统黑体。

这一句同时写在两处：关于页（`about_reading_body`，用户能看到的地方）与本 ADR（工程侧）。
**不打包字体来绕开它**——为极少数机器多背十几 MB 不划算，且用户要的是"像卷子"，
英文那一片换掉已经达成大半。

### 3. 落地方式：`readingStyle(base)` helper，而不是 CompositionLocal provider

`app/ui/Theme.kt` 有 `LocalReadingFont`（一个 `CompositionLocal<FontFamily>`）与

```kotlin
@Composable
fun readingStyle(base: TextStyle): TextStyle = base.copy(fontFamily = LocalReadingFont.current)
```

**为什么必须在调用处显式给**：`Text` 一旦传 `style = MaterialTheme.typography.x`，
`LocalTextStyle` 被整份替换掉，provider 提供的字族根本到不了那一段文字。
所以「provider 一把梭、全 app 自动跟着换」这条路在 Compose 里走不通，只能逐处改。

`ReaderBody` 那处是内联 `TextStyle(fontFamily = LocalReadingFont.current, …)`（它本来就自己造 style）。

### 4. 作用范围只有"读的那一片字"

| 跟着换 | 保持 sans |
|---|---|
| 章节正文（`feature/reader/ReaderBody.kt`） | 顶栏、标题、底栏 |
| 测验题干 / 四个选项 / 答完掀开的另一面（`feature/quiz/QuizQuestionBody.kt`） | 按钮、胶囊、标签、判定行 |
| 长难句的已选句 / 词块 / 自写输入框（`SentencePlaying.kt`）、答后「你拼的 / 原文」（`SentenceReview.kt`） | 词卡 |

**界面外壳不跟着换字**——换的是"你在读的东西"，不是"你点的控件"。
词卡有意没进这一档：它一半是控件（评分按钮那一排），且不在用户批准的范围内。

### 5. 设置项与生效链

`ReadingFont { SANS, SERIF }` 走 `Appearance.readingFont`，键 `reading_font`，
认不出来退回 `SANS`（与 `Accent.saneOr` 同一套）。入口在设置页「阅读外观 → 正文字体」，
用现成的 `PillSegmented`，界面文案是「默认 / 试卷」——**不写"衬线"两个字**，
用户要的是那张卷子的样子，不是一个字体分类名词。摘要行 `settings_summary_appearance`
因此从三段变四段（`17 号字 · 浅色 · 暖阳杏黄 · 默认`）。

`fontLabel()` 就近放在 `feature/settings/SettingsSections.kt`，和 `densityLabel` 同一处
（settings-local）；`app/ui/` 只放跨页共用的 `accentLabel`。

## 后果

- 改了立即生效，不需要重启，因为 theme 读的是 `AppPreferences.appearance` 这条 StateFlow；
  三处正文当场跟着换字。
- 数据一条没动，**没有 Room 迁移**；这一档不进备份（和主色、字号同一待遇）。
- 老机器（8/9）用户切到「试卷」只会看见英文变衬线，关于页已经说了这一句，界面不再另加提示行。
- 以后再有"只作用于阅读那一片字"的外观档，沿用同一条链：
  `Appearance` 字段 + `readAppearance()` + `changeListener` 的 `when` + 新 `KEY_*` 与访问器四处一起动，
  落点用 `readingStyle()`。
