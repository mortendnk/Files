/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentsTest {
    private fun zip(vararg entries: Pair<String, String>): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, content) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray())
                z.closeEntry()
            }
        }
        return ByteArrayInputStream(out.toByteArray())
    }

    private val w = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""

    @Test
    fun docxParagraphs() {
        val doc = """<w:document $w><w:body>
            <w:p><w:r><w:t>Hello</w:t></w:r><w:r><w:t xml:space="preserve"> world</w:t></w:r></w:p>
            <w:p><w:r><w:t>Second</w:t><w:tab/><w:t>line</w:t></w:r></w:p>
            </w:body></w:document>"""
        val c = OfficeText.extract("a.docx", zip("word/document.xml" to doc)) as OfficeContent.Text
        assertThat(c.paragraphs).containsExactly("Hello world", "Second\tline").inOrder()
    }

    @Test
    fun xlsxSharedStringsAndGaps() {
        val ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
        val c = OfficeText.extract(
            "b.xlsx",
            zip(
                "xl/workbook.xml" to """<workbook $ns><sheets><sheet name="Budget" sheetId="1"/></sheets></workbook>""",
                "xl/sharedStrings.xml" to """<sst $ns><si><t>Month</t></si><si><t>Rent</t></si></sst>""",
                "xl/worksheets/sheet1.xml" to """<worksheet $ns><sheetData>
                    <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>
                    <row r="2"><c r="A2" t="inlineStr"><is><t>Jan</t></is></c><c r="C2"><v>900</v></c></row>
                    </sheetData></worksheet>""",
            ),
        ) as OfficeContent.Sheets
        assertThat(c.sheets.single().name).isEqualTo("Budget")
        assertThat(c.sheets.single().rows).containsExactly(listOf("Month", "", "Rent"), listOf("Jan", "", "900")).inOrder()
    }

    @Test
    fun columnLetters() {
        assertThat(OfficeText.columnIndex("A1")).isEqualTo(0)
        assertThat(OfficeText.columnIndex("Z9")).isEqualTo(25)
        assertThat(OfficeText.columnIndex("AA3")).isEqualTo(26)
    }

    @Test
    fun odtParagraphs() {
        val content = """<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
            xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"><office:body><office:text>
            <text:h>Title</text:h><text:p>One<text:s/>two</text:p></office:text></office:body></office:document-content>"""
        val c = OfficeText.extract("c.odt", zip("content.xml" to content)) as OfficeContent.Text
        assertThat(c.paragraphs).containsExactly("Title", "One two").inOrder()
    }

    @Test
    fun externalEntitiesAreNotResolved() {
        val evil = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY x SYSTEM "file:///etc/passwd">]>
            <w:document $w><w:body><w:p><w:r><w:t>&x;</w:t></w:r></w:p></w:body></w:document>"""
        // Either refused outright or parsed without the entity; never the file's content.
        val result = runCatching { OfficeText.extract("x.docx", zip("word/document.xml" to evil)) }
        val text = (result.getOrNull() as? OfficeContent.Text)?.paragraphs.orEmpty().joinToString()
        assertThat(text).doesNotContain("root:")
    }

    @Test
    fun oversizedEntryIsRefused() {
        val big = "a".repeat((ZipEntries.MAX_ENTRY + 1).toInt())
        assertThrows(IOException::class.java) { OfficeText.extract("bomb.docx", zip("word/document.xml" to big)) }
    }

    @Test
    fun epubSpineOrderTitlesAndEntities() {
        val book = Epub.parse(
            zip(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
                "OEBPS/content.opf" to """<package xmlns="http://www.idpf.org/2007/opf" xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <metadata><dc:title>Sample Book</dc:title><dc:creator>A. Writer</dc:creator></metadata>
                    <manifest><item id="c2" href="Text/two.xhtml"/><item id="c1" href="Text/one.xhtml"/></manifest>
                    <spine><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
                "OEBPS/Text/one.xhtml" to """<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd">
                    <html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title><style>p{}</style></head>
                    <body><h1>Chapter One</h1><p>It was a&nbsp;dark night &amp; quiet.</p><script>alert(1)</script></body></html>""",
                "OEBPS/Text/two.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><h2>Two</h2><p>The end.</p></body></html>""",
            ),
        )
        assertThat(book.title).isEqualTo("Sample Book")
        assertThat(book.author).isEqualTo("A. Writer")
        assertThat(book.chapters.map { it.title }).containsExactly("Chapter One", "Two").inOrder()
        assertThat(book.chapters[0].paragraphs).containsExactly("Chapter One", "It was a dark night & quiet.").inOrder()
    }

    @Test
    fun epubPathsCannotEscapeTheContainer() {
        assertThat(Epub.resolve("OEBPS/", "../../../etc/passwd")).isEqualTo("etc/passwd")
        assertThat(Epub.resolve("OEBPS/", "Text/./a.xhtml")).isEqualTo("OEBPS/Text/a.xhtml")
    }

    @Test
    fun notAnEpub() {
        assertThrows(IOException::class.java) { Epub.parse(zip("a.txt" to "x")) }
    }
}
