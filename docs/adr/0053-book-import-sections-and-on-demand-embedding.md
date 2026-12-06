# 0053 整本书导入：自动切节、读时嵌词、TXT / EPUB / AZW3

日期：2026-12-06（v5.1.0）
状态：已实现

## 背景

用户可能导入十几万字的中文小说，格式有 TXT / EPUB / AZW3；同一章今天读和一个月后读，
"今天的词"已经换了一批——导入时一次嵌死既不合适，也塞不进一次请求。

## 决定

- **导入只做解析与切节，一个字都不嵌**（`BookImporter` + `core.ebook`）：
  - 按章名切（`第X章 / 序章 / 楔子 / 尾声 / 番外 / Chapter N`），章名变成这一节的标题、正文不再重复；
    一章超过约六千汉字时按段落再断成几节，标成"（2）（3）"。
  - 纯文本先按 UTF-8 严格解码，解不开再按 GB18030（国产 txt 常见编码）。
  - 上限：一次导入 40MB；一本读完不足 100 个汉字照实拒绝（这个功能是中文小说导入）。
- **节就是 `chapters` 的一行**：`kind = 'imported'`、`importBookId` 挂回新表 `import_book`
  （书名 / 格式 / 导入时间 / 上次读到哪一节）。旧的一次性导入仍是 `importBookId = 0`，书桌上照旧一篇一行。
- **读时嵌词**（`ChineseEmbedder.embedSection`）：读某一节时点「嵌入今天的词」，按当天的到期词与新词
  现挑位置（1,200 字一批问模型，失败或没 key 整批退回本地均分），落回 `chapters.segmentsJson`，
  同时把"这一节是按哪份词集嵌的"写进 `renderWordHash`（词 id 与新旧状态拼成的戳）。
  同一份词集再点一次直接说"已经嵌过"，不再花一次请求；原文始终留在 `sourceText`，一字不改。
- **格式**（`core.ebook`，一条 `Ebook.parse` 按魔数分派）：
  - **TXT**：直接解码、切节。
  - **EPUB**：zip → `META-INF/container.xml` → OPF → spine 顺序读 XHTML，`MarkupText` 去标签与实体；
    图片与样式一律不要。Android 的 XML 解析器不支持 `setXIncludeAware`（设备上会直接抛异常，
    JVM 上不抛），所以工厂只保留 `isNamespaceAware = false`——这条是模拟器实测踩出来的。
  - **AZW3 / MOBI**：PalmDB 容器，按 KindleUnpack 的公开实现移植：EXTH 121 找 KF8 边界，
    PalmDOC（LZ77 变体）与 HUFF/CDIC（Huffman + 短语字典，含非字面量短语的递归解码）两种解压，
    每个正文记录先按 extra data flags 剪掉尾部条目。`crypto` 字段非 0 一律拒绝（DRM）。
    解压方式不认识时说"暂不支持"，不拿乱码冒充正文。
- **数据库 v24 → v25**：新建 `import_book`；`chapters` 加 `importBookId`（默认 0）与 `renderWordHash`（默认空串）。
  迁移测试覆盖 v24→v25 与 v1→v25 全链；两张东西都不进 `SyncFingerprint`（书的内容已经随 `chapters` 的行数变化）。
- **界面**：书桌「导入中文 → 导入整本书」，选文件后自动落到第一节；书的卡片报"N 节"，
  打开回到上次读到的那一节；阅读页左上角目录只在有节可翻时出现，导入的书没有删章 / 重写。
  长按书卡可多选删除（连节一起删，学习记录一条不动）。

## 后果

- 同一节会在不同日子被重新嵌一次：这是要的——它反映"今天该复习哪些词"；AI 成本被"一节一批、最多十二批"与
  词集戳卡住，重复点击不会再付费。
- **诚实的边界**：TXT 与 EPUB 在 `emulator-5554` 上端到端导入并嵌过词；AZW3 的容器/解压在 JVM 上用一份
  公版 MOBI 真书跑通全文（437k 字符），HUFF/CDIC 解码器另有手写码表单测；**中文 AZW3 还没有真书实走**，
  真机第一次导入自己的 azw3 才算最终验收，带 DRM 的书会明确拒绝。AZW3 在选书器里可能被系统报成
  `application/vnd.amazon.ebook`，MIME 已一并放行。