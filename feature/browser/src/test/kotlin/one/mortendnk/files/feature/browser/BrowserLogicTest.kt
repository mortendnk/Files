/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import com.google.common.truth.Truth.assertThat
import one.mortendnk.files.core.data.settings.SortBy
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FsPath
import org.junit.Test
import java.util.Locale

class BrowserLogicTest {

    private val dir = FsPath.local("/storage/emulated/0")

    private fun file(name: String, size: Long = 0, modified: Long = 0) =
        FileEntry(dir.child(name), EntryType.FILE, size, modified)

    private fun folder(name: String) = FileEntry(dir.child(name), EntryType.DIRECTORY, 0, 0)

    @Test
    fun naturalNameOrderWithFoldersFirst() {
        val sorted = EntrySorting.sort(
            listOf(file("file10.txt"), file("file2.txt"), folder("b"), file("File1.txt"), folder("A"), file("äpfel.txt")),
            SortBy.NAME, descending = false, foldersFirst = true, locale = Locale.GERMAN,
        ).map { it.name }
        assertThat(sorted).containsExactly("A", "b", "äpfel.txt", "File1.txt", "file2.txt", "file10.txt").inOrder()
    }

    @Test
    fun sortBySizeDescendingFoldersStillFirst() {
        val sorted = EntrySorting.sort(
            listOf(file("small", 1), folder("dir"), file("big", 100), file("mid", 50)),
            SortBy.SIZE, descending = true, foldersFirst = true,
        ).map { it.name }
        assertThat(sorted).containsExactly("dir", "big", "mid", "small").inOrder()
    }

    @Test
    fun precomputedKeysGiveTheSameOrderAsNaturalCompare() {
        val random = kotlin.random.Random(7)
        val parts = listOf("a", "B", "ä", "file", "File", "0", "7", "007", "10", "2", " ", "-", "Ö", "z", "é")
        val names = List(2000) { List(random.nextInt(1, 5)) { parts.random(random) }.joinToString("") }.distinct()
        val collator = java.text.Collator.getInstance(Locale.GERMAN).apply { strength = java.text.Collator.SECONDARY }
        val expected = names.sortedWith { a, b -> EntrySorting.naturalCompare(a, b, collator) }
        val actual = EntrySorting.sort(names.map { file(it) }, SortBy.NAME, false, foldersFirst = false, locale = Locale.GERMAN).map { it.name }
        assertThat(actual).containsExactlyElementsIn(expected).inOrder()
    }

    @Test
    fun tenThousandEntriesSortQuickly() {
        val entries = List(10_000) { file("IMG_${(it * 7919) % 10_000}.jpg", size = it.toLong()) }
        EntrySorting.sort(entries, SortBy.NAME, false, true) // warm-up
        val start = System.nanoTime()
        val sorted = EntrySorting.sort(entries, SortBy.NAME, false, true)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertThat(sorted.first().name).isEqualTo("IMG_0.jpg")
        assertThat(sorted[10].name).isEqualTo("IMG_10.jpg")
        // Generous bound for slow CI machines; typically well under 100 ms on the JVM.
        assertThat(ms).isLessThan(1500)
    }

    @Test
    fun sortWithoutFoldersFirst() {
        val sorted = EntrySorting.sort(listOf(folder("b"), file("a")), SortBy.NAME, false, foldersFirst = false).map { it.name }
        assertThat(sorted).containsExactly("a", "b").inOrder()
    }

    @Test
    fun hiddenFilesFiltered() {
        val entries = listOf(file(".nomedia"), file("visible"), folder(".thumbnails"))
        assertThat(EntrySorting.filterHidden(entries, showHidden = false).map { it.name }).containsExactly("visible")
        assertThat(EntrySorting.filterHidden(entries, showHidden = true)).hasSize(3)
    }

    @Test
    fun batchRenamePattern() {
        assertThat(BatchRename.apply("IMG_001.jpg", "Holiday {n}", 0, digits = 2)).isEqualTo("Holiday 01.jpg")
        assertThat(BatchRename.apply("IMG_001.jpg", "{name}-copy", 4)).isEqualTo("IMG_001-copy.jpg")
        assertThat(BatchRename.apply("archive.tar", "x.{ext}", 0)).isEqualTo("x.tar")
        assertThat(BatchRename.apply("README", "doc {n}", 1)).isEqualTo("doc 2")
    }

    @Test
    fun batchRenameReplace() {
        assertThat(BatchRename.replace("IMG_2024.JPG", "img_", "Photo ", ignoreCase = true)).isEqualTo("Photo 2024.JPG")
        assertThat(BatchRename.replace("a", "", "b", ignoreCase = false)).isEqualTo("a")
    }

    @Test
    fun historyBackAndForward() {
        val a = dir.child("a")
        val b = a.child("b")
        var h = History(current = dir).navigate(a).navigate(b)
        h = h.goBack()!!
        assertThat(h.current).isEqualTo(a)
        assertThat(h.forward).containsExactly(b)
        h = h.goForward()!!
        assertThat(h.current).isEqualTo(b)
        assertThat(h.goForward()).isNull()
        // Navigating after going back drops the forward stack.
        h = h.goBack()!!.navigate(dir.child("c"))
        assertThat(h.forward).isEmpty()
        assertThat(h.back).containsExactly(dir, a).inOrder()
    }

    @Test
    fun navigatingToCurrentPathIsNoOp() {
        val h = History(current = dir)
        assertThat(h.navigate(dir)).isSameInstanceAs(h)
    }
}
