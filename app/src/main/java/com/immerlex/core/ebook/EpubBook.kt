package com.immerlex.core.ebook

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * EPUB：zip 里先读 `META-INF/container.xml` 找到 OPF，再按 spine 顺序把每一份 XHTML
 * 读成纯文本。不认加密（ADR 里写着只收无 DRM 的书），图片与样式一律不要。
 */
object EpubBook {

    private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024
    private const val MAX_ENTRIES = 5_000

    fun parse(bytes: ByteArray): EbookResult {
        val entries = readZip(bytes) ?: return EbookResult.Failed(EbookFailure.BROKEN)
        if (entries.isEmpty()) return EbookResult.Failed(EbookFailure.BROKEN)

        val container = entries.entries.firstOrNull { it.key.equals("META-INF/container.xml", true) }?.value
            ?: return EbookResult.Failed(EbookFailure.UNSUPPORTED, "no container.xml")
        val opfPath = Regex("full-path\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(String(container, Charsets.UTF_8))
            ?.groupValues?.get(1)
            ?: return EbookResult.Failed(EbookFailure.BROKEN, "no rootfile")
        val opf = entry(entries, opfPath) ?: return EbookResult.Failed(EbookFailure.BROKEN, "opf missing")
        val doc = runCatching { xml(opf) }.getOrNull()
            ?: return EbookResult.Failed(EbookFailure.BROKEN, "opf unreadable")

        val title = firstText(doc, "dc:title") ?: firstText(doc, "title")
        val manifest = LinkedHashMap<String, ManifestItem>()
        doc.getElementsByTagName("item").forEachElement { e ->
            val id = e.getAttribute("id").trim()
            val href = e.getAttribute("href").trim()
            if (id.isNotEmpty() && href.isNotEmpty()) {
                manifest[id] = ManifestItem(href, e.getAttribute("media-type").trim())
            }
        }
        val spine = ArrayList<String>()
        doc.getElementsByTagName("itemref").forEachElement { e ->
            val idref = e.getAttribute("idref").trim()
            if (idref.isNotEmpty()) spine += idref
        }

        val baseDir = opfPath.substringBeforeLast('/', "")
        val sections = ArrayList<BookSection>()
        for (id in spine) {
            val item = manifest[id] ?: continue
            val lower = item.href.lowercase().substringBefore('?').substringBefore('#')
            val isHtml = item.mediaType.contains("xhtml") || item.mediaType.contains("html") ||
                lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")
            if (!isHtml) continue
            val path = resolve(baseDir, item.href) ?: continue
            val data = entry(entries, path) ?: continue
            val markup = String(data, Charsets.UTF_8)
            val text = MarkupText.toText(markup)
            if (text.isBlank()) continue
            val heading = MarkupText.firstHeading(markup)
                ?: text.lineSequence().firstOrNull()?.takeIf { it.length <= 30 && !it.contains('。') }
            sections += TextSections.split(text, heading ?: "第 ${sections.size + 1} 节")
        }

        if (sections.isEmpty()) return EbookResult.Failed(EbookFailure.EMPTY)
        val bookTitle = title?.takeIf { it.isNotBlank() } ?: "未命名"
        return EbookResult.Parsed(ParsedBook(bookTitle, "epub", sections))
    }

    private data class ManifestItem(val href: String, val mediaType: String)

    private fun readZip(bytes: ByteArray): LinkedHashMap<String, ByteArray>? = runCatching {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null && out.size < MAX_ENTRIES) {
                val name = entry.name.replace('\\', '/')
                if (!entry.isDirectory) {
                    val data = readCapped(zip)
                    if (data != null) out[name] = data
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        out
    }.getOrNull()

    private fun readCapped(input: ZipInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n <= 0) break
            if (out.size() + n > MAX_ENTRY_BYTES) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** Android 的解析器对几个可选开关并不都支持，这里只保留"不认命名空间"这一项。 */
    private fun xml(bytes: ByteArray): Document = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
    }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun firstText(doc: Document, tag: String): String? =
        doc.getElementsByTagName(tag).item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun org.w3c.dom.NodeList.forEachElement(block: (Element) -> Unit) {
        for (i in 0 until length) (item(i) as? Element)?.let(block)
    }

    private fun entry(entries: Map<String, ByteArray>, path: String): ByteArray? =
        entries[path] ?: entries.entries.firstOrNull { it.key.equals(path, true) }?.value

    /** OPF 里的 href 是相对 OPF 所在目录的；顺带把 %xx 解回字符、把 `..` 折掉。 */
    internal fun resolve(baseDir: String, href: String): String? {
        val clean = decodePercent(href.substringBefore('#').substringBefore('?'))
        if (clean.isBlank()) return null
        val parts = ArrayList<String>()
        val full = if (clean.startsWith("/")) clean else if (baseDir.isBlank()) clean else "$baseDir/$clean"
        for (segment in full.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += segment
            }
        }
        return parts.joinToString("/")
    }

    private fun decodePercent(raw: String): String {
        if ('%' !in raw) return raw
        val out = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '%' && i + 2 < raw.length) {
                val code = raw.substring(i + 1, i + 3).toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    i += 3
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }
}