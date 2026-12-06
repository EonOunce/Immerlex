package com.immerlex.core.ebook

/** 一节的标题与原文；原文一字不改，嵌词只发生在渲染时。 */
data class BookSection(val title: String, val text: String)

data class ParsedBook(val title: String, val format: String, val sections: List<BookSection>)

enum class EbookFailure {
    /** 认不出这个文件（不是 txt / epub / azw3，或者用的是暂不支持的压缩方式）。 */
    UNSUPPORTED,

    /** 带 DRM：能识别出来，但我们不破解，也不假装能读。 */
    DRM,

    /** 文件坏了：解压失败、PalmDB 记录对不上、正文读不出来。 */
    BROKEN,

    /** 能读，但里面没有可读的中文正文（英语书、目录页、空文件）。 */
    EMPTY,

    /** 超过一次导入的大小上限。 */
    TOO_LARGE,
}

sealed interface EbookResult {
    data class Parsed(val book: ParsedBook) : EbookResult
    data class Failed(val failure: EbookFailure, val detail: String = "") : EbookResult
}