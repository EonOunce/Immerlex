# 0042 — 阶段 A：素材例句的 L1 词块拼装

## 背景

用户 2026-12-03 提出「外刊长难句 + 词块拼装」的扩展规格，并明确第 1 项（v4.8 查词审计）
不做，要求把第 2–5 项写成可逐步执行的开发文档。文档
`docs/chunk-assembly-and-corpus-development.md` 把工作切成 A → B → C → D 四个阶段，
每一阶段通过验收才进入下一阶段。

本 ADR 记录**阶段 A**：只用本机 `quiz_material` 里已有的英文例句出 L1 词块拼装题，
验证句子质量与做题体验，再决定是否建设外刊语料。

## 决定

### 1. 题型与模型

- 新增 `QuizType.CHUNK_ASSEMBLY("CHUNK_ASSEMBLY", 2)`，tier 2，与搭配题同一档。
- `QuizQuestion` 增加可空 `assembly: AssemblySpec?`。拼装题 `assembly != null` 且
  `options` 为空；其余题型 `assembly == null` 且 `options` 非空，两种题面互斥。
- `AssemblySpec(sourceKey, original, translationZh, pieces, answerIds)`：
  - `pieces` 是屏上乱序展示列表，`answerIds` 是唯一正确顺序；
  - `id` 用 `p0…pN` 稳定生成，**不用词块文字当 ID**——同一个词块文字出现两次
    仍是两个不同 ID；
  - `original` 答前不显示、不进可复制区域、不自动朗读。
- 第一阶段 `sourceKey = "material:<小写词面>"`，外刊阶段再换成 `sentence:<id>`。

### 2. 纯逻辑：过滤、切词、切块（`core.quiz`）

新增 `AssemblySentences.kt`：

- `EnglishSentenceTokenizer`：先规范化空白（换行、异常控制字符直接放弃），
  再把英文词与标点切成 token。词内部的 `'`、`’`、`-` 不拆开（`don't`、`two-year`）；
  其余标点各自独立。返回 token 与规范化整句的字符区间。
- `RuleChunker`：只切「明确的从句边界」——逗号 / 分号 / 冒号 / 破折号之后，
  以及 because / although / while / when / if / that / which / who 之前；
  括号或引号内部不跨层切。未闭合或种类不配对的括号 / 引号直接判为不确定。
  过短碎片与邻块合并；不足 3 块时按介词短语边界补切；最终必须 3–8 块，
  每块至少一个词，否则整句不出题。
- `AssemblySentenceFactory.build`：一条素材例句必须同时满足
  - `example` 与 `exampleZh` 非空且来自同一素材行；
  - `example` 不含中文字符（含 CJK、CJK 标点、全角区）；
  - 至少 6 个英文词、最多 45 个 token；
  - 目标词以完整 token 命中（大小写不敏感）；
  - 所有词块按答案顺序逐字重建规范化原句（含标点与重复词）；
  - 能切出 3–8 块。
  任一条不满足返回 `null`。
- 展示顺序由 `stableHash("${id}|${text}", seed + attempt * 131)` 排序；若得到的
  顺序恰好等于答案顺序，循环移动一位。同一会话、同一 attempt 与 seed 顺序稳定，
  续做后不变。

不重用 `glossFace()` / `optionsFor()` / `blankWord()`：它们分别服务释义面、
干扰项与挖空，会把原句改坏。

### 3. Builder 与门禁

- `QuestionBuilders.kt` 新增 `ChunkAssemblyBuilder`，放在 `DEFAULT_QUESTION_BUILDERS`
  末尾：读取本词自己的 `context.enrichment.of(word)`，调用
  `AssemblySentenceFactory.build`，失败返回 `null`，由 `QuizService.firstBuildable`
  回退到其他题型。
- 素材例句很多是「中文句子里嵌一个英文词」，会被中文过滤挡下，因此**没有可用
  例句的老词不会少出题**，只是这一轮不出拼装题。
- `BASE_TYPES`、现有五题型的 tier、CLOZE 的章节句优先、COLLOCATION 的真实搭配
  来源都不动；最近答错后仍只退回既有基础题型。

### 4. 作答状态机与记账

- `QuizState` 增加 `assemblyOrder: List<String>` 与 `assemblySubmitted: Boolean`。
  `answered = chosen != null || doubt || assemblySubmitted`。
- 点未选词块追加 ID；点已填词块移除该 ID、其余顺序保持。未选满不提交、不记账。
  选满目标数量自动判一次：`assemblyOrder == answerIds`，**不比较拼接字符串**。
- 提交后禁止再改顺序；再点答题区域进入下一题。「不确定」翻开原句并按答错处理。
- 续做恢复已答状态时只恢复 UI，不再次 `record()`。
- `RecognitionGate.pointsFor("CHUNK_ASSEMBLY") = HEAVY_POINTS = 2`。
  生词第一次作答仍只走 `learn` 照面；老词答对走
  `recognize(correct = true, questionType = "CHUNK_ASSEMBLY")`；
  答错 / 不确定立即 `recall AGAIN` 并清零认出与移出易错的连续进度。
- `TrickyRetirement` 直接复用 `RecognitionGate.pointsFor`，没有第二套 2 分规则。
- 当堂换题型重练沿用现有路径：不写 `review_logs`、不计正确率 / 连对 / `quiz_runs.asked`。

### 5. 续做 JSON

`QuizResume` 增加 `assemblyOrder` / `assemblySubmitted`（带默认值），
`QuestionRow` 增加可空 `assembly`。恢复时校验：

- 词块 ID 唯一；答案 ID 全部存在于 pieces；
- 未提交时已摆块数必须小于答案长度，已提交时必须等于答案长度；
- 普通题不得带拼装字段、选项必须非空；
- 拼装题必须带规格、选项必须为空，且答案顺序不得有重复或未知 ID；
- 答案顺序拼回去必须正好等于 `original`。

任何一条不满足整组当没存过。旧存档没有新字段时按默认值照读。
每次点选 / 撤回词块都保存进度，杀进程不会丢掉正在拼的顺序。

### 6. 界面（`feature/quiz/AssemblyQuestionBody.kt`）

- 不塞进 `QuizQuestionBody.kt`。屏面顺序：题型角标 → 中文题干 + 目标词提示 →
  答案槽 → 可选词块区（`FlowRow`，每项 ≥48dp）→ 答后反馈（原句 + 中文对照）。
- 答前只显示中文题干，不泄露英文原句；答前复制也只能复制中文题干。
- 答后点击选项区继续，原「下一题 / 完成」按钮保留。长按复制由
  `SelectionContainer` 提供；拼装题不开题干查词。
- 朗读只在答后手动触发，读完整英文原句；右侧 64×40dp 朗读槽恒定占位。
- 文案进 `strings.xml`（`quiz_type_chunk_assembly` / `quiz_prompt_chunk_assembly` /
  `quiz_assembly_target`）。

## 后果

- 阶段 A **没有 Room 表新建或迁移**；题目内容与会话进度只扩展
  `quiz_session.payload` JSON。Room 仍是 v20。
- 拼装题依赖素材包里真实英文例句；素材里只有「中文 + 英文词」的词不会出这种题，
  由 `firstBuildable` 回退，不影响这些词进入测验。
- 切块规则保守：宁可少出题，也不制造伪词块。真实样本的自然率要到阶段 B 人工抽查
  才能判断，阶段 A 不根据「能出多少题」评价成功。
- 旧版本读到含 `CHUNK_ASSEMBLY` 的续做存档时，按既有「未知题型丢整组」处理，
  不静默跳过。
- 阶段 A 验收：**529 项 JVM 单测 0 失败**（app 528 + FSRS 1；新增 21 条），
  `assembleDebug` 与 `lintDebug` 通过，lint 仍是那两条既有 `VectorPath` 告警、0 error。
- 阶段 B1（离线样本报告）已通过；B2（模拟器 golden path，12 项）也已通过，
  B3（用户真机体验门）待验收；B 全部通过前 C、D 不开工。见下文两段记录。

## 阶段 B1 验收（2026-12-03）

只出 `scratch/` 报告的离线抽查，不改产品代码之外的行为。全量 77 分片 / 7,161 行素材，
成功出题 **1,225** 条，因自然率主动放弃 5,936 条（切块放弃 5,497、目标词不在句里 439）。
人工抽查约 120 句，五项标准全部满足：重建原句 100%（工厂出题前逐字比对）；答前不显示
英文答案 100%（`AssemblyQuestionBody` 只在 `answered` 之后画 `original` 与朗读键）；
边界自然率远高于 90%；无固定短语 / 所有格 / 连字符被拆；无重复文本 ID 误判。

抽查中发现并修掉两处真问题，规则改动都朝“宁可放弃”的方向：

1. `unsafePrepositionBoundary` 增加 `X by X` 保护（`side by side` 曾被切成 `to pass side | by side`）。
2. 从句判定收窄：`COMMON_VERBS` 删掉 `long/longed`，`hasClauseVerb` 只看连词后 4 个
   token 内的确定动词或 `-ed`（不认 `-ing`）——`and cheese for the long walk` 不再被当成
   从句切开，该句整句放弃。

出题率因此只从 1,239 降到 1,225。报告是临时文件，不提交仓库；B1 不评价“能出多少题”。

## 阶段 B2 验收（2026-12-03）

只在 `emulator-5554` 上实走（未碰真机），12 项 golden path 全部通过，截图在
`scratch/v49-b2/`（gitignore，不提交）。测试库用 `scratch/v49-b2/seed.sql` 把
`abandon`（id 32）种成「今天到期、阅读里已真记账五次」，种库前整库备份为
`scratch/v49-b2/db-before.db`。

要点与结论：

- **答前无答案**：屏幕上只有中文提示句、`目标词：abandon` 与三个乱序英文词块；
  `spec.original`、中文对照卡与朗读键都只在 `state.answered` 之后渲染。
- **未填满不判分**：反复点选 / 撤回期间 `review_logs` 零新增；拼满提交只写一条
  `attempt | CHUNK_ASSEMBLY | quiz`（认出闸门按题型记 2 分，< 3，不提前升 recall）。
- **答错重练不记账**：本轮末尾换题型（英→中、不计分）重练，答对后记录数不变，
  结果页 `asked=1 / correct=0 / wrong=1`——重练不进正确率。
- **「不确定」**：原句与中文对照就地揭开、标红「算没记住」，
  恰好新增一条 `recall | rating=1 | CHUNK_ASSEMBLY | quiz`。
- **续做**：拼到一半 `force-stop` 重开回到同一句 / 同一乱序 / 同一已填顺序；
  提交后 `force-stop` 重开回到已答状态，记录不重复。
- **复制与键盘**：长按弹出系统「复制 / 全选」且不触发提交；答前 `1–4` 与 `→`
  无反应，答后 `→` 才前进一步。
- **朗读固定槽**：答前右侧留空、答后同位置出现「朗读」，题干与卡片高度不变。
- **留底与口径**：DUE 落 `DUE | 1 | 1 | 0 | 1 | 0`、REVIEW 落
  `REVIEW | 1 | 0 | 1 | 0 | -18`；今日页「今日到期 / 今日测验 / 今日复习」
  与 `handledWordIds`（attempt 算今天碰过）仍按 v4.1 / v4.4 口径工作。

验收中同一 REVIEW 会话的第二次拼装作答按加权闸门正确地升成了一条 `recall GOOD`
（前一条 attempt 2 分 + 本次 2 分 ≥ 3），为继续验「答错 / 不确定」按 `undo` 同口径
复原了卡片并删掉该记录与对应 `quiz_runs` 行——这是 fixtures 复原，产品行为正确。
B3 仍须用户真机验收；在那之前不进入阶段 C。
