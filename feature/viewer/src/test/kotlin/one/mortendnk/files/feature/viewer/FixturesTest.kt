/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.viewer

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Runs the document parsers over the shared fixtures in `core/testing/fixtures`. */
class FixturesTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "core/testing/fixtures") }
        .first { it.isDirectory }

    private fun fixture(path: String) = File(root, path)

    @Test
    fun docx() {
        val text = OfficeText.extract("notes.docx", fixture("documents/notes.docx").inputStream()) as OfficeContent.Text
        assertThat(text.paragraphs.first()).isEqualTo("Meeting notes")
    }

    @Test
    fun xlsxWithTwoSheets() {
        val sheets = OfficeText.extract("plants.xlsx", fixture("documents/plants.xlsx").inputStream()) as OfficeContent.Sheets
        assertThat(sheets.sheets.map { it.name }).containsExactly("Seeds", "Costs").inOrder()
        assertThat(sheets.sheets[0].rows[1]).containsExactly("Tomato", "March").inOrder()
        assertThat(sheets.sheets[1].rows[0]).containsExactly("Total", "42.5").inOrder()
    }

    @Test
    fun epub() {
        val book = Epub.parse(fixture("documents/garden-diary.epub").inputStream())
        assertThat(book.title).isEqualTo("Garden Diary")
        assertThat(book.chapters.map { it.title }).containsExactly("Spring", "Summer").inOrder()
    }

    @Test
    fun brokenFilesAreRejectedNotCrashing() {
        for (name in listOf("not-a-zip.docx", "truncated.xlsx", "truncated.epub")) {
            val file = fixture("broken/$name")
            try {
                if (name.endsWith(".epub")) Epub.parse(file.inputStream()) else OfficeText.extract(name, file.inputStream())
                fail("$name was accepted")
            } catch (e: Exception) {
                // Expected: an ordinary exception the viewer turns into "could not be read".
            }
        }
    }
}
