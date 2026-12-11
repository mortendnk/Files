/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.feature.browser

import one.mortendnk.files.core.data.settings.SortBy
import one.mortendnk.files.core.data.settings.ViewMode
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileTypes
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import java.text.Collator
import java.util.Locale

/** Back/forward history of one tab. */
data class History(val back: List<FsPath> = emptyList(), val current: FsPath, val forward: List<FsPath> = emptyList()) {
    fun navigate(to: FsPath): History = if (to == current) this else History(back + current, to, emptyList())
    fun goBack(): History? = back.lastOrNull()?.let { History(back.dropLast(1), it, listOf(current) + forward) }
    fun goForward(): History? = forward.firstOrNull()?.let { History(back + current, it, forward.drop(1)) }
}

data class Tab(val id: Long, val history: History) {
    val path: FsPath get() = history.current
}

sealed interface ListingState {
    data object Loading : ListingState
    data class Loaded(val entries: List<FileEntry>) : ListingState
    data class Error(val error: FsException) : ListingState
}

data class SearchState(
    val query: String = "",
    val recursive: Boolean = false,
    val running: Boolean = false,
    val results: List<FileEntry> = emptyList(),
)

/** Everything the browser screen renders. Built by [BrowserViewModel], no logic in composables. */
data class BrowserUiState(
    val tabs: List<Tab>,
    val activeTab: Int,
    val listing: ListingState = ListingState.Loading,
    val selection: Set<FsPath> = emptySet(),
    val sortBy: SortBy = SortBy.NAME,
    val sortDescending: Boolean = false,
    val foldersFirst: Boolean = true,
    val showHidden: Boolean = false,
    val viewMode: ViewMode = ViewMode.LIST,
    val search: SearchState? = null,
    val clipboardCount: Int = 0,
    val clipboardIsCut: Boolean = false,
    val isBookmarked: Boolean = false,
    /** Whether "Delete" (to trash) is offered here; otherwise only "Delete permanently". */
    val trashAvailable: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    /** Storage volume containing the current path, shown as the first breadcrumb. */
    val volumeRoot: FsPath? = null,
    val volumeLabel: String? = null,
) {
    val tab: Tab get() = tabs[activeTab]
    val path: FsPath get() = tab.path
    val inSelection: Boolean get() = selection.isNotEmpty()

    val visibleEntries: List<FileEntry>
        get() = search?.takeIf { it.query.isNotBlank() }?.let { s ->
            if (s.recursive) s.results else (listing as? ListingState.Loaded)?.entries.orEmpty()
                .filter { it.name.contains(s.query, ignoreCase = true) }
        } ?: (listing as? ListingState.Loaded)?.entries.orEmpty()
}

object EntrySorting {
    private val collators = HashMap<Locale, Collator>()

    private fun collator(locale: Locale): Collator = synchronized(collators) {
        collators.getOrPut(locale) { Collator.getInstance(locale).apply { strength = Collator.SECONDARY } }
    }

    /**
     * Sorts like a person expects: folders first (optional), names compared with the locale's
     * collation and with numbers in natural order ("file2" before "file10").
     */
    fun sort(
        entries: List<FileEntry>,
        by: SortBy,
        descending: Boolean,
        foldersFirst: Boolean,
        locale: Locale = Locale.getDefault(),
    ): List<FileEntry> {
        val c = collator(locale)
        // Name keys are computed once per entry: tokenizing and collating inside the comparator
        // made sorting a 10,000-entry folder take most of a second on a phone.
        val keyed = entries.map { Keyed(it, NameKey.of(it.name, c)) }
        val byName = Comparator<Keyed> { a, b -> a.key.compareTo(b.key) }
        val primary: Comparator<Keyed> = when (by) {
            SortBy.NAME -> byName
            SortBy.SIZE -> compareBy<Keyed> { it.entry.size }.then(byName)
            SortBy.MODIFIED -> compareBy<Keyed> { it.entry.lastModified }.then(byName)
            SortBy.TYPE -> compareBy<Keyed> { FileTypes.extensionOf(it.entry.name) }.then(byName)
        }
        val ordered = if (descending) primary.reversed() else primary
        val comparator = if (foldersFirst) compareByDescending<Keyed> { it.entry.isDirectory }.then(ordered) else ordered
        return keyed.sortedWith(comparator).map { it.entry }
    }

    private class Keyed(val entry: FileEntry, val key: NameKey)

    /** A precomputed [naturalCompare] key: same order, without re-tokenizing on every comparison. */
    private class NameKey(
        private val name: String,
        private val tokens: List<String>,
        private val collated: Array<java.text.CollationKey>,
    ) : Comparable<NameKey> {
        override fun compareTo(other: NameKey): Int {
            for (i in 0 until minOf(tokens.size, other.tokens.size)) {
                val x = tokens[i]
                val y = other.tokens[i]
                val r = if (x[0].isDigit() && y[0].isDigit()) compareDigits(x, y) else collated[i].compareTo(other.collated[i])
                if (r != 0) return r
            }
            return (tokens.size - other.tokens.size).takeIf { it != 0 } ?: name.compareTo(other.name)
        }

        companion object {
            fun of(name: String, collator: Collator): NameKey {
                val tokens = tokenize(name)
                return NameKey(name, tokens, Array(tokens.size) { collator.getCollationKey(tokens[it]) })
            }
        }
    }

    fun filterHidden(entries: List<FileEntry>, showHidden: Boolean): List<FileEntry> =
        if (showHidden) entries else entries.filterNot { it.isHidden }

    /** Compares runs of digits by numeric value and everything else with [collator]. */
    fun naturalCompare(a: String, b: String, collator: Collator): Int {
        val ta = tokenize(a)
        val tb = tokenize(b)
        for (i in 0 until minOf(ta.size, tb.size)) {
            val x = ta[i]
            val y = tb[i]
            val xd = x[0].isDigit()
            val yd = y[0].isDigit()
            val r = if (xd && yd) compareDigits(x, y) else collator.compare(x, y)
            if (r != 0) return r
        }
        return (ta.size - tb.size).takeIf { it != 0 } ?: a.compareTo(b)
    }

    /** Numeric order for two runs of digits; "007" after "7" when the values are equal. */
    private fun compareDigits(x: String, y: String): Int {
        val nx = x.trimStart('0')
        val ny = y.trimStart('0')
        return if (nx.length != ny.length) nx.length - ny.length else nx.compareTo(ny).takeIf { it != 0 } ?: (x.length - y.length)
    }

    private fun tokenize(s: String): List<String> {
        if (s.isEmpty()) return listOf("")
        val out = ArrayList<String>()
        var start = 0
        for (i in 1..s.length) {
            if (i == s.length || s[i].isDigit() != s[i - 1].isDigit()) {
                out += s.substring(start, i)
                start = i
            }
        }
        return out
    }
}

/** Batch rename: "{name}", "{n}" (counter), "{ext}" placeholders, or find/replace. */
object BatchRename {
    fun apply(original: String, pattern: String, index: Int, start: Int = 1, digits: Int = 1): String {
        val dot = original.lastIndexOf('.').takeIf { it > 0 }
        val stem = dot?.let { original.substring(0, it) } ?: original
        val ext = dot?.let { original.substring(it + 1) } ?: ""
        val n = (start + index).toString().padStart(digits, '0')
        val result = pattern.replace("{name}", stem).replace("{n}", n).replace("{ext}", ext)
        // Keep the extension unless the pattern places it explicitly.
        return if (ext.isNotEmpty() && "{ext}" !in pattern) "$result.$ext" else result
    }

    fun replace(original: String, find: String, replacement: String, ignoreCase: Boolean): String =
        if (find.isEmpty()) original else original.replace(find, replacement, ignoreCase)
}
