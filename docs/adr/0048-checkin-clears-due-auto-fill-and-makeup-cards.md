# 0048 打卡只认到期词清零、滚动 7 天自动补一天、14 天送补签卡

日期：2026-12-05
状态：已实现（`emulator-5554` 实走，真机未验）

## 背景

用户 2026-12-05 推翻旧的打卡与补卡规则（原话）：

> 补签要不你直接送我补签卡吧，7 天内完成一天所有任务自动补签当周，连续 14 天完成所有任务送一张补签卡。

讨论里把每一处歧义都问定了（用户逐条选定）：

- **「全部任务」= 当天的到期词清零**，只看这一件事；学几个新词、留着一堆到期词没碰，不算完成。
- **补签窗口 = 滚动 7 天**（不是自然周）。
- 一周缺两天、后来干满一天：**只补一天**。
- **1 张卡补一天，最多攒 3 张**；卡是手动用的。
- 旧的「次日清空到期词自动补昨天、每周一次」**直接换成新规则第 1 条**，两套不并存。
- **连续 14 天完成全部任务 → 送 1 张补签卡。**

旧规则里有两处说不清的地方，这次一并定死：`daily_loop` 这一天的"完成"原来的口径是"学过或回忆过任意 1 个词"（`DailyLoopService.info` 里 `reviewedToday > 0` 的写法还要更早），补卡也是纯推导的"补昨天"，用户既看不明也管不住。

## 决定

1. **完成的唯一判据是 `daily_loop.dueCleared`**。`DailyLoopInput.clearedDays` 只收 `dueCleared` 为真的那些天；`reviewedToday` 从判完成里摘出去，现在只喂界面上的"本次已回忆"。到期词清零那一刻 `info()` 照旧写当天这一行，所以"今天算完成"与"明天还认得"是同一份事实。
2. **滚动窗口内自动补一天，纯推导、不落库**：`autoFillAssignments(clearedDays, cardDays)` 把完成过的日子按升序过一遍，每一天往前扫 `[done−7, first]`，扫到第一个没被覆盖的日子就记 `filled[day] = done`，**一个完成日最多桥接一个空档**；已经被卡补过的日子（`cardDays`）参与覆盖判定。几个连续没做的日子只靠自动补签填不满——剩下的留给卡，这是用户"一周缺两天只补一天"的定义。
3. **连续天数与卡账一起从同一份覆盖集推导**：`coveredDays = 完成 ∪ 卡补 ∪ 自动补`，`streakOf` 从今天（今天未覆盖则从昨天）往回数。`ledgerAfter` 只在连续天数不掉时累计：`fresh = (streak − grantFloor) / 14`，每满 14 天发一张，`cards = min(3, cards + fresh)`；**连续天数一旦缩短（`streak < lastStreak`）把 `grantFloor` 归零**，所以断了之后要重新连满 14 天才再发卡，不会把断档前的天数拿来兑。
4. **卡是手动用的，只能补最近那个空档**：`cardTargetOf(today, covered)` 从昨天往前扫 `[today−7, covered.min()]`，返回最近一个未被覆盖的日子；没有空档返回 null（有卡也不显示按钮）。`DailyLoopService.useCard(now)` 先把目标日写成 `daily_loop.makeupConsumed = true`，**再扣卡**——两步之间被系统杀掉，用户白赚一次补签，也不会吞卡。
5. **账本只存三样**：`makeup_state(id=1, cards, grantFloor, lastStreak)`。卡数、上次发卡时的连续天数、上次看到的连续天数各一列；自动补签**永远不落库**，它是这天这一份记录的纯函数，第二天重算结果一致，落库反而会出现两份说法。默认 `cards=0 / grantFloor=0 / lastStreak=0`，`info()` 只在账本真的变了的时候才写这一行。
6. **`daily_loop.makeupConsumed` 换义**：原来是"用过补签"，现在明确是"这一天是被卡补上的"，参与覆盖判定与卡目标计算；旧的自动补昨天逻辑不再读它。
7. **界面只加一行**（`HomeScreen.MakeupLine`），且只在有话说的时候出现：`autoFillDay` 非空写「今天补回了 X 月 X 日」，有卡写「补签卡 N 张」，有卡且 `cardTarget` 非空才多一颗能点的胶囊「补 X 月 X 日」。没有卡、也没有自动补签时整行不画。文案全在 strings.xml：`home_makeup_cards / home_makeup_auto / home_makeup_use / home_makeup_date`。
8. **关于页照实重写**（`about_checkin_body`）：完成的口径、自动补一天、14 天送一张最多 3 张、卡手动补最近空档、"以前那套自动补昨天已经去掉"都明说，不把规则藏在代码里。

## 后果

- Room **22 → 23**：新表 `makeup_state`（`id INTEGER PK`、`cards / grantFloor / lastStreak INTEGER NOT NULL`），`MIGRATION_22_23` 的 `createSql` 与生成的 `23.json` 逐字一致；`MakeupStateMigrationTest` 覆盖 v22→v23 与 v1→v23 全链，旧数据一行不动、账本从空开始。
- `makeup_state` **不进 `SyncFingerprint`**（仍 23 张表）：卡账只描述本机的连续打卡水位，换机恢复后从当前这一组重新数，跟 `quiz_runs` / `recall_snapshots` 同一个取舍；但它**照旧进库备份**（备份是整库快照，没有例外）。
- 升级当天所有老库的 `makeup_state` 是空的：0 张卡、`grantFloor=0`。已经连了 14 天以上的用户，打开今日页会当场收到那张卡（`ledgerAfter` 按现有连续天数现算），这是要的口径，不是回归。
- 断签会让 `grantFloor` 归零：断之前连了 20 天，断后重新连 13 天不发卡，第 14 天才发——"连续 14 天"按字面执行。
- 自动补签是纯推导的，所以**换机恢复后它还在**（只要 `daily_loop` 那几行还在），不需要额外备份一张表；反过来，如果某天的那行被删掉，补签结果会随之改变。
- 旧口径里"当天学过 1 个词即算打卡"不再成立：只学新词、不清到期词，这一天不断，但也不算完成——用户明确选的口径。
- `DailyLoopService` 构造函数多一个 `makeupDao: MakeupStateDao`；关联装配在 `ImmerlexApplication.kt`。`DailyLoopService.info` 因此会写两处（当天 `daily_loop` 行、账本行），两处都在 `DailyLoopService` 内部，没有扩散到 feature。

## 验收（`emulator-5554`）

- **发卡**：种下连续 14 个完成日（20779..20792）→ `makeup_state` = `1|1|14|18`（1 张卡、连续 18 天）；今日页「连续 18 天」+「补签卡 1 张」（`scratch/v50/81b-granted-card-home.png`、`82-makeup-line.png`）。
- **自动补签与卡目标同屏**：删掉 20791 / 20790 / 20789 三天后，自动补签桥接了最近的空档 → 「今天补回了 12 月 4 日」，剩下的 20790 成为卡目标 → 胶囊「补 12 月 3 日」（`83`、`85-card-chip2.png`）。**这段验收修正过一次场景**：最初只删 20791 / 20789 两天，发现两个空档都被完成日各自桥接、没有卡目标——按 `autoFillAssignments` 的设计这是对的，所以改的是测试场景，不是代码。
- **用卡**：点「补 12 月 3 日」→ `daily_loop[20790]` 落 `dueCleared=0, makeupConsumed=1`，卡数 1→0 → `makeup_state` = `1|0|0|3`（连续天数因被删的日子重算为 3，`grantFloor` 随之归零，符合 `ledgerAfter`）；界面收起卡片行与胶囊、只留自动补签那句（`86-card-used.png`）。
- **恢复基线**：清掉种子行与账本、重启应用后今日页回到 17 词到期 / 连续 0 天 / 没有补签行（`88-home-restored-settled.png`）。
- 验收门：`:core:fsrs:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` → **648 项 app JVM 单测 + 1 项 FSRS 参考向量，0 失败 / 0 error / 0 skipped**；lint **0 error**（仍那两条既有 `VectorPath` 告警）；`MakeupStateMigrationTest` 2/2 在设备上跑过。
- **诚实的一条**：真实设备上"连续 14 天"的发卡节奏没有实走（要 14 天真实打卡），这条由 `DailyLoopTest`（账本、断档归零、跨 14 天发卡）与设备上种数据的那一轮共同锁住。
