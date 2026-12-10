/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Reads selected entries of a ZIP container (OOXML, ODF, EPUB) from a stream. Every entry and
 * the total are capped, so a crafted archive (zip bomb, millions of entries) cannot exhaust memory.
 */
object ZipEntries {
    const val MAX_ENTRY = 16L * 1024 * 1024
    const val MAX_TOTAL = 64L * 1024 * 1024
    const val MAX_ENTRIES = 10_000

    fun read(input: InputStream, wanted: (String) -> Boolean): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        var count = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++count > MAX_ENTRIES) throw IOException("too many entries")
                if (entry.isDirectory || !wanted(entry.name)) continue
                val buf = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val n = zip.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > MAX_ENTRY) throw IOException("entry too large: ${entry.name}")
                    if (total + buf.size() > MAX_TOTAL) throw IOException("document too large")
                }
                total += buf.size()
                out[entry.name] = buf.toByteArray()
            }
        }
        return out
    }
}

/** SAX parsing with DTDs and external entities switched off (no XXE, no entity expansion). */
internal object SafeXml {
    private val factory: SAXParserFactory = SAXParserFactory.newInstance().apply {
        isNamespaceAware = true
        for ((feature, value) in listOf(
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
        )) runCatching { setFeature(feature, value) }
    }

    fun parse(bytes: ByteArray, handler: DefaultHandler) {
        val parser = factory.newSAXParser()
        runCatching { parser.xmlReader.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        parser.parse(InputSource(ByteArrayInputStream(bytes)), handler)
    }
}

/** A text quick view of an office document; spreadsheets come as rows per sheet. */
sealed interface OfficeContent {
    data class Text(val paragraphs: List<String>) : OfficeContent
    data class Sheets(val sheets: List<Sheet>) : OfficeContent
    data class Sheet(val name: String, val rows: List<List<String>>)
}

/**
 * Extracts readable content from DOCX/XLSX/PPTX and ODT/ODS/ODP. This is a quick view, not a
 * renderer: formatting, images and formulas are left out ("Open with" stays the real option).
 */
object OfficeText {
    private const val MAX_ROWS = 5000
    private const val MAX_COLS = 200

    fun extract(fileName: String, input: InputStream): OfficeContent {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "docx" -> ooxmlText(ZipEntries.read(input) { it == "word/document.xml" }["word/document.xml"], paragraph = "p", text = "t", tab = "tab")
            "pptx" -> {
                val entries = ZipEntries.read(input) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
                val slides = entries.keys.sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
                OfficeContent.Text(slides.flatMapIndexed { i, k ->
                    listOf("— ${i + 1} —") + (ooxmlText(entries[k], paragraph = "p", text = "t", tab = null) as OfficeContent.Text).paragraphs
                })
            }
            "xlsx" -> xlsx(ZipEntries.read(input) { it == "xl/sharedStrings.xml" || it == "xl/workbook.xml" || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) })
            "odt", "odp" -> odfText(ZipEntries.read(input) { it == "content.xml" }["content.xml"])
            "ods" -> odfSheets(ZipEntries.read(input) { it == "content.xml" }["content.xml"])
            else -> throw IOException("unsupported office format: $ext")
        }
    }

    private fun ooxmlText(xml: ByteArray?, paragraph: String, text: String, tab: String?): OfficeContent {
        xml ?: throw IOException("document part missing")
        val out = ArrayList<String>()
        val current = StringBuilder()
        var inText = false
        SafeXml.parse(xml, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes?) {
                when (localName) {
                    text -> inText = true
                    tab -> current.append('\t')
                    "br" -> current.append('\n')
                }
            }
            override fun endElement(uri: String?, localName: String, qName: String?) {
                when (localName) {
                    text -> inText = false
                    paragraph -> { out += current.toString(); current.clear() }
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inText) current.appendRange(ch, start, start + length)
            }
        })
        return OfficeContent.Text(out.dropLastWhile { it.isBlank() })
    }

    private fun xlsx(entries: Map<String, ByteArray>): OfficeContent {
        val shared = ArrayList<String>()
        entries["xl/sharedStrings.xml"]?.let { xml ->
            val sb = StringBuilder()
            var inT = false
            SafeXml.parse(xml, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes?) {
                    if (localName == "t") inT = true
                }
                override fun endElement(uri: String?, localName: String, qName: String?) {
                    when (localName) {
                        "t" -> inT = false
                        "si" -> { shared += sb.toString(); sb.clear() }
                    }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inT) sb.appendRange(ch, start, start + length)
                }
            })
        }
        val names = ArrayList<String>()
        entries["xl/workbook.xml"]?.let { xml ->
            SafeXml.parse(xml, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
                    if (localName == "sheet") names += attributes.getValue("name").orEmpty()
                }
            })
        }
        val sheetKeys = entries.keys.filter { it.startsWith("xl/worksheets/sheet") }
            .sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val sheets = sheetKeys.mapIndexed { i, key ->
            val rows = ArrayList<List<String>>()
            var row = sortedMapOf<Int, String>()
            var col = 0
            var type: String? = null
            var inValue = false
            val value = StringBuilder()
            SafeXml.parse(entries.getValue(key), object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
                    when (localName) {
                        "row" -> row = sortedMapOf()
                        "c" -> {
                            col = columnIndex(attributes.getValue("r")) ?: (row.keys.maxOrNull()?.plus(1) ?: 0)
                            type = attributes.getValue("t")
                            value.clear()
                        }
                        "v", "t" -> inValue = true
                    }
                }
                override fun endElement(uri: String?, localName: String, qName: String?) {
                    when (localName) {
                        "v", "t" -> inValue = false
                        "c" -> if (col < MAX_COLS) {
                            val raw = value.toString()
                            row[col] = if (type == "s") raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty() else raw
                        }
                        "row" -> if (rows.size < MAX_ROWS) {
                            val width = (row.keys.maxOrNull() ?: -1) + 1
                            rows += List(width) { row[it].orEmpty() }
                        }
                    }
                }
                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inValue) value.appendRange(ch, start, start + length)
                }
            })
            OfficeContent.Sheet(names.getOrNull(i) ?: "${i + 1}", rows)
        }
        return OfficeContent.Sheets(sheets)
    }

    /** "B12" -> 1 */
    internal fun columnIndex(ref: String?): Int? {
        val letters = ref?.takeWhile { it.isLetter() }?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        return letters.fold(0) { acc, c -> acc * 26 + (c - 'A' + 1) } - 1
    }

    private fun odfText(xml: ByteArray?): OfficeContent {
        xml ?: throw IOException("content.xml missing")
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var depth = 0
        SafeXml.parse(xml, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes?) {
                when (localName) {
                    "p", "h" -> depth++
                    "tab" -> sb.append('\t')
                    "line-break" -> sb.append('\n')
                    "s" -> sb.append(' ')
                }
            }
            override fun endElement(uri: String?, localName: String, qName: String?) {
                if (localName == "p" || localName == "h") {
                    depth--
                    if (depth == 0) { out += sb.toString(); sb.clear() }
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (depth > 0) sb.appendRange(ch, start, start + length)
            }
        })
        return OfficeContent.Text(out.dropLastWhile { it.isBlank() })
    }

    private fun odfSheets(xml: ByteArray?): OfficeContent {
        xml ?: throw IOException("content.xml missing")
        val sheets = ArrayList<OfficeContent.Sheet>()
        var name = ""
        var rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        var repeat = 1
        val cell = StringBuilder()
        var inCell = false
        SafeXml.parse(xml, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
                when (localName) {
                    "table" -> { name = attributes.getValue("urn:oasis:names:tc:opendocument:xmlns:table:1.0", "name").orEmpty(); rows = ArrayList() }
                    "table-row" -> row = ArrayList()
                    "table-cell", "covered-table-cell" -> {
                        inCell = true
                        cell.clear()
                        repeat = attributes.getValue("urn:oasis:names:tc:opendocument:xmlns:table:1.0", "number-columns-repeated")
                            ?.toIntOrNull()?.coerceIn(1, MAX_COLS) ?: 1
                    }
                }
            }
            override fun endElement(uri: String?, localName: String, qName: String?) {
                when (localName) {
                    "table-cell", "covered-table-cell" -> {
                        inCell = false
                        repeat(repeat) { if (row.size < MAX_COLS) row += cell.toString() }
                    }
                    "p" -> if (inCell) cell.append('\n')
                    "table-row" -> if (rows.size < MAX_ROWS) rows += row.dropLastWhile { it.isBlank() }.map { it.trimEnd('\n') }
                    "table" -> sheets += OfficeContent.Sheet(name, rows.dropLastWhile { r -> r.all { it.isBlank() } })
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inCell) cell.appendRange(ch, start, start + length)
            }
        })
        return OfficeContent.Sheets(sheets)
    }
}

data class EpubChapter(val title: String, val paragraphs: List<String>)
data class EpubBook(val title: String, val author: String?, val chapters: List<EpubChapter>)

/**
 * Minimal EPUB 2/3 reader: container.xml → OPF → spine. Chapters are reduced to plain paragraphs
 * (no scripts, no styles, no remote resources), which is safe and enough for a reading view.
 */
object Epub {
    fun parse(input: InputStream): EpubBook {
        val entries = ZipEntries.read(input) { n ->
            val l = n.lowercase()
            l == "meta-inf/container.xml" || l.endsWith(".opf") || l.endsWith(".xhtml") || l.endsWith(".html") || l.endsWith(".htm") || l.endsWith(".ncx")
        }
        val container = entries["META-INF/container.xml"] ?: throw IOException("not an EPUB (container.xml missing)")
        var opfPath: String? = null
        SafeXml.parse(container, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
                if (localName == "rootfile" && opfPath == null) opfPath = attributes.getValue("full-path")
            }
        })
        val opfName = opfPath ?: throw IOException("EPUB without package document")
        val opf = entries[opfName] ?: throw IOException("package document missing")
        val base = opfName.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val manifest = HashMap<String, String>()
        val spine = ArrayList<String>()
        var title = ""
        var author: String? = null
        var field: String? = null
        val sb = StringBuilder()
        SafeXml.parse(opf, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes) {
                when (localName) {
                    "item" -> manifest[attributes.getValue("id").orEmpty()] = attributes.getValue("href").orEmpty()
                    "itemref" -> spine += attributes.getValue("idref").orEmpty()
                    "title", "creator" -> { field = localName; sb.clear() }
                }
            }
            override fun endElement(uri: String?, localName: String, qName: String?) {
                if (localName == field) {
                    if (localName == "title" && title.isEmpty()) title = sb.toString().trim()
                    if (localName == "creator" && author == null) author = sb.toString().trim()
                    field = null
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (field != null) sb.appendRange(ch, start, start + length)
            }
        })
        val chapters = spine.mapNotNull { id ->
            val href = manifest[id] ?: return@mapNotNull null
            val name = resolve(base, java.net.URLDecoder.decode(href.substringBefore('#'), "UTF-8"))
            val bytes = entries[name] ?: return@mapNotNull null
            runCatching { chapter(bytes) }.getOrNull()?.takeIf { it.paragraphs.isNotEmpty() }
        }
        if (chapters.isEmpty()) throw IOException("EPUB without readable chapters")
        return EpubBook(title, author, chapters)
    }

    /** Resolves "../Text/ch1.xhtml" against the OPF folder; never leaves the container root. */
    internal fun resolve(base: String, href: String): String {
        val parts = ArrayList<String>()
        for (seg in (base + href).split('/')) when (seg) {
            "", "." -> Unit
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts += seg
        }
        return parts.joinToString("/")
    }

    private val BLOCKS = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "pre", "tr", "dt", "dd")

    private val DOCTYPE = Regex("<!DOCTYPE[^>\\[]*(\\[[^\\]]*\\])?\\s*>", RegexOption.IGNORE_CASE)
    private val NAMED_ENTITY = Regex("&([A-Za-z][A-Za-z0-9]*);")
    private val ENTITIES = mapOf(
        "nbsp" to 160, "shy" to 173, "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216, "rsquo" to 8217,
        "ldquo" to 8220, "rdquo" to 8221, "bdquo" to 8222, "hellip" to 8230, "laquo" to 171, "raquo" to 187,
        "copy" to 169, "reg" to 174, "trade" to 8482, "deg" to 176, "middot" to 183, "bull" to 8226,
        "auml" to 228, "ouml" to 246, "uuml" to 252, "Auml" to 196, "Ouml" to 214, "Uuml" to 220, "szlig" to 223,
        "aelig" to 230, "oslash" to 248, "aring" to 229, "AElig" to 198, "Oslash" to 216, "Aring" to 197,
        "eacute" to 233, "egrave" to 232, "agrave" to 224, "ccedil" to 231, "euro" to 8364,
    )
    private val XML_ENTITIES = setOf("amp", "lt", "gt", "quot", "apos")

    /**
     * XHTML chapters usually declare an HTML DOCTYPE and use HTML entities. DOCTYPEs stay forbidden
     * in the parser (no entity expansion), so the declaration is removed and named entities are
     * turned into character references first.
     */
    internal fun cleanXhtml(bytes: ByteArray): ByteArray {
        val text = String(bytes, Charsets.UTF_8).replace(DOCTYPE, "")
        return NAMED_ENTITY.replace(text) { m ->
            val name = m.groupValues[1]
            when {
                name in XML_ENTITIES -> m.value
                else -> "&#${ENTITIES[name] ?: 32};"
            }
        }.toByteArray(Charsets.UTF_8)
    }

    private fun chapter(raw: ByteArray): EpubChapter {
        val xhtml = cleanXhtml(raw)
        val paragraphs = ArrayList<String>()
        val sb = StringBuilder()
        var heading: String? = null
        var title: String? = null
        var skip = 0
        var inBody = false
        fun flush() {
            val t = sb.toString().replace(Regex("\\s+"), " ").trim()
            if (t.isNotEmpty()) paragraphs += t
            sb.clear()
        }
        SafeXml.parse(xhtml, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String, qName: String?, attributes: Attributes?) {
                val n = localName.lowercase()
                when {
                    n == "body" -> inBody = true
                    n == "script" || n == "style" -> skip++
                    n == "br" -> sb.append(' ')
                    n in BLOCKS -> { flush(); if (n.length == 2 && n[0] == 'h' && title == null) heading = n }
                }
            }
            override fun endElement(uri: String?, localName: String, qName: String?) {
                val n = localName.lowercase()
                when {
                    n == "script" || n == "style" -> skip--
                    n in BLOCKS -> {
                        if (n == heading && title == null) title = sb.toString().replace(Regex("\\s+"), " ").trim().ifEmpty { null }
                        flush()
                    }
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inBody && skip == 0) sb.appendRange(ch, start, start + length)
            }
        })
        flush()
        return EpubChapter(title ?: paragraphs.firstOrNull()?.take(60).orEmpty(), paragraphs)
    }
}
