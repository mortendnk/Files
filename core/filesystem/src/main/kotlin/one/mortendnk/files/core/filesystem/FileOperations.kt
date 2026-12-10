/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import kotlin.random.Random

/** Looks up the mounted [FileSystem] for an id (connecting on demand for remote ones). */
fun interface FileSystemResolver {
    suspend fun get(id: FileSystemId): FileSystem
}

data class TransferProgress(
    val totalItems: Int,
    val doneItems: Int,
    val totalBytes: Long,
    val doneBytes: Long,
    val currentName: String?,
)

enum class ConflictChoice { OVERWRITE, RENAME, SKIP }

data class ConflictDecision(val choice: ConflictChoice, val applyToAll: Boolean = false)

/** Asked when a target already exists. May suspend while the UI shows a dialog. */
fun interface ConflictResolver {
    suspend fun resolve(source: FileEntry, existing: FileEntry): ConflictDecision
}

data class OperationResult(
    val succeeded: Int,
    val skipped: Int,
    val failures: List<Pair<FsPath, FsException>>,
    /** Final paths of the items that were created (top level only), e.g. for undo or selection. */
    val created: List<FsPath> = emptyList(),
) {
    val hasFailures: Boolean get() = failures.isNotEmpty()
}

/**
 * Provider independent tree operations: copy, move and delete with progress, cancellation,
 * conflict handling and atomic writes.
 *
 * Every file is written to a temporary name in the target directory first and renamed to its final
 * name only after all bytes were written and the stream was closed successfully. A cancelled or
 * failed transfer therefore never leaves a half written file under the real name; the temporary
 * file is removed in a [NonCancellable] block.
 */
class FileOperations(private val resolver: FileSystemResolver) {

    private class Counter(var items: Int = 0, var bytes: Long = 0)

    private class Context(
        val conflicts: ConflictResolver,
        val progress: (TransferProgress) -> Unit,
        val total: Counter,
        val done: Counter = Counter(),
        var sticky: ConflictChoice? = null,
        var succeeded: Int = 0,
        var skipped: Int = 0,
        val failures: MutableList<Pair<FsPath, FsException>> = mutableListOf(),
        val created: MutableList<FsPath> = mutableListOf(),
    ) {
        fun report(name: String?) = progress(TransferProgress(total.items, done.items, total.bytes, done.bytes, name))
    }

    suspend fun copy(
        sources: List<FsPath>,
        targetDir: FsPath,
        conflicts: ConflictResolver,
        progress: (TransferProgress) -> Unit = {},
    ): OperationResult = transfer(sources, targetDir, conflicts, progress, move = false)

    suspend fun move(
        sources: List<FsPath>,
        targetDir: FsPath,
        conflicts: ConflictResolver,
        progress: (TransferProgress) -> Unit = {},
    ): OperationResult = transfer(sources, targetDir, conflicts, progress, move = true)

    /**
     * Deletes [paths] permanently, directories recursively. Symlinks are deleted, never followed.
     * Callers are responsible for asking the user first (see the trash feature).
     */
    suspend fun deletePermanently(paths: List<FsPath>, progress: (TransferProgress) -> Unit = {}): OperationResult {
        val total = Counter()
        for (p in paths) scan(p, total, followTopLevel = false)
        val ctx = Context({ _, _ -> ConflictDecision(ConflictChoice.SKIP) }, progress, total)
        for (p in paths) {
            try {
                deleteTree(p, ctx)
                ctx.succeeded++
            } catch (e: FsException) {
                ctx.failures += p to e
            }
        }
        return OperationResult(ctx.succeeded, ctx.skipped, ctx.failures)
    }

    suspend fun createDirectory(parent: FsPath, name: String): FsPath {
        val target = parent.child(name)
        resolver.get(parent.fs).createDirectory(target.path)
        return target
    }

    suspend fun createFile(parent: FsPath, name: String): FsPath {
        val target = parent.child(name)
        resolver.get(parent.fs).openWrite(target.path, WriteMode.CREATE_NEW).close()
        return target
    }

    /**
     * Replaces the content of [path] (or creates it) without ever leaving a half-written file:
     * the data goes to a temporary sibling that is renamed over the target once complete.
     */
    suspend fun writeAtomically(path: FsPath, data: ByteArray) {
        val fs = resolver.get(path.fs)
        val parent = requireNotNull(path.parent) { "root has no content" }
        val temp = parent.child(tempName(path.name))
        var committed = false
        try {
            fs.openWrite(temp.path, WriteMode.CREATE_NEW).use { it.write(data) }
            if (fs.capabilities.atomicReplace || !fs.exists(path.path)) {
                fs.rename(temp.path, path.path, replace = true)
            } else {
                // Keep the old file until the new one is complete, then swap.
                val backup = parent.child(tempName(path.name))
                fs.rename(path.path, backup.path, replace = false)
                try {
                    fs.rename(temp.path, path.path, replace = false)
                } catch (e: FsException) {
                    runCatching { fs.rename(backup.path, path.path, replace = false) }
                    throw e
                }
                runCatching { fs.delete(backup.path) }
            }
            committed = true
        } finally {
            if (!committed) withContext(NonCancellable) { runCatching { fs.delete(temp.path) } }
        }
    }

    suspend fun rename(path: FsPath, newName: String): FsPath {
        val parent = path.parent ?: throw FsException.InvalidName(newName)
        val target = parent.child(newName)
        if (target == path) return path
        val fs = resolver.get(path.fs)
        // Case-only rename on case-insensitive file systems (FAT SD cards, SMB): go through a
        // temporary name so the rename is not mistaken for "target exists".
        if (target.path.equals(path.path, ignoreCase = true)) {
            val temp = parent.child(tempName(newName))
            fs.rename(path.path, temp.path)
            fs.rename(temp.path, target.path)
        } else {
            fs.rename(path.path, target.path, replace = false)
        }
        return target
    }

    // ---------------------------------------------------------------------------------------

    private suspend fun transfer(
        sources: List<FsPath>,
        targetDir: FsPath,
        conflicts: ConflictResolver,
        progress: (TransferProgress) -> Unit,
        move: Boolean,
    ): OperationResult {
        val total = Counter()
        for (s in sources) {
            if (targetDir.isWithin(s)) throw FsException.Generic("Cannot copy a folder into itself: ${s.name}")
            scan(s, total, followTopLevel = true)
        }
        val ctx = Context(conflicts, progress, total)
        ctx.report(null)
        val targetFs = resolver.get(targetDir.fs)
        val targetStat = targetFs.stat(targetDir.path)
        if (!targetStat.isDirectory) throw FsException.NotADirectory(targetDir.path)

        for (source in sources) {
            currentCoroutineContext().ensureActive()
            try {
                val created = transferEntry(source, targetDir, ctx, move)
                if (created != null) {
                    ctx.succeeded++
                    ctx.created += created
                } else {
                    ctx.skipped++
                }
            } catch (e: FsException.NoSpace) {
                ctx.failures += source to e
                break // Nothing else will fit either.
            } catch (e: FsException) {
                ctx.failures += source to e
            }
        }
        return OperationResult(ctx.succeeded, ctx.skipped, ctx.failures, ctx.created)
    }

    /** Returns the created path, or null if skipped. */
    private suspend fun transferEntry(source: FsPath, targetDir: FsPath, ctx: Context, move: Boolean): FsPath? {
        val sourceFs = resolver.get(source.fs)
        val targetFs = resolver.get(targetDir.fs)
        val entry = sourceFs.stat(source.path, followLinks = false)
        var target = targetDir.child(entry.name)
        ctx.report(entry.name)

        val existing = runCatching { targetFs.stat(target.path, followLinks = false) }.getOrNull()
        var overwrite = false
        if (existing != null) {
            if (target == source) {
                // Copying onto itself (same folder): always create "name (1)".
                if (move) return null
                target = uniqueName(targetFs, targetDir, entry.name)
            } else {
                val choice = ctx.sticky ?: ctx.conflicts.resolve(entry, existing).also {
                    if (it.applyToAll) ctx.sticky = it.choice
                }.choice
                when (choice) {
                    ConflictChoice.SKIP -> {
                        countSkipped(entry, ctx)
                        return null
                    }
                    ConflictChoice.RENAME -> target = uniqueName(targetFs, targetDir, entry.name)
                    ConflictChoice.OVERWRITE -> overwrite = true
                }
            }
        }

        // Fast path: rename within the same file system.
        if (move && source.fs == targetDir.fs) {
            val mergeDirs = overwrite && entry.isDirectory && existing?.isDirectory == true
            if (!mergeDirs) {
                try {
                    if (overwrite && existing != null && existing.isDirectory != entry.isDirectory) {
                        deleteTree(target, null)
                    }
                    sourceFs.rename(source.path, target.path, replace = overwrite)
                    ctx.done.items += countItems(sourceFs, target)
                    ctx.done.bytes += if (entry.isDirectory) 0 else entry.size
                    ctx.report(entry.name)
                    return target
                } catch (e: FsException.Unsupported) {
                    // Cross-device move: fall through to copy + delete.
                }
            }
        }

        when {
            entry.type == EntryType.DIRECTORY -> {
                if (existing == null || !overwrite || !existing.isDirectory) {
                    if (existing != null && overwrite) deleteTree(target, null)
                    targetFs.createDirectory(target.path)
                }
                ctx.done.items++
                val children = sourceFs.list(source.path)
                var allMoved = true
                for (child in children) {
                    currentCoroutineContext().ensureActive()
                    try {
                        if (transferEntry(child.path, target, ctx, move) == null) allMoved = false
                    } catch (e: FsException.NoSpace) {
                        throw e
                    } catch (e: FsException) {
                        ctx.failures += child.path to e
                        allMoved = false
                    }
                }
                runCatching { targetFs.setLastModified(target.path, entry.lastModified) }
                if (move && allMoved) sourceFs.delete(source.path)
            }
            entry.type == EntryType.SYMLINK && targetFs.capabilities.symlinks && entry.symlinkTarget != null &&
                source.fs == targetDir.fs -> {
                if (existing != null && overwrite) deleteTree(target, null)
                targetFs.createSymlink(target.path, entry.symlinkTarget)
                ctx.done.items++
                if (move) sourceFs.delete(source.path)
            }
            else -> {
                // Regular file, or a symlink that has to be materialized on the target.
                if (existing != null && overwrite && existing.isDirectory) deleteTree(target, null)
                copyFileContent(sourceFs, source, targetFs, target, overwrite && existing?.isDirectory != true, entry.lastModified, ctx)
                ctx.done.items++
                if (move) sourceFs.delete(source.path)
            }
        }
        ctx.report(entry.name)
        return target
    }

    private suspend fun copyFileContent(
        sourceFs: FileSystem,
        source: FsPath,
        targetFs: FileSystem,
        target: FsPath,
        overwrite: Boolean,
        lastModified: Long,
        ctx: Context,
    ) {
        val parent = target.parent ?: throw FsException.InvalidName(target.path)
        val temp = parent.child(tempName(target.name))
        var input: InputStream? = null
        var output: OutputStream? = null
        var committed = false
        val startBytes = ctx.done.bytes
        try {
            if (source.fs == target.fs && sourceFs.capabilities.nativeCopy) {
                sourceFs.copyFile(source.path, temp.path, replace = false)
                ctx.done.bytes += sourceFs.stat(source.path).size
            } else {
                input = sourceFs.openRead(source.path)
                output = targetFs.openWrite(temp.path, WriteMode.CREATE_NEW)
                val buffer = ByteArray(BUFFER_SIZE)
                var lastReport = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    ctx.done.bytes += n
                    if (ctx.done.bytes - lastReport >= REPORT_STEP) {
                        lastReport = ctx.done.bytes
                        ctx.report(target.name)
                    }
                }
                output.flush()
                // Close explicitly: a failing close (e.g. remote upload finalization) must fail the copy.
                output.close()
                output = null
                input.close()
                input = null
            }
            if (overwrite) {
                if (targetFs.capabilities.atomicReplace) {
                    targetFs.rename(temp.path, target.path, replace = true)
                } else {
                    runCatching { targetFs.delete(target.path) }
                    targetFs.rename(temp.path, target.path, replace = false)
                }
            } else {
                targetFs.rename(temp.path, target.path, replace = false)
            }
            committed = true
            if (lastModified > 0) runCatching { targetFs.setLastModified(target.path, lastModified) }
        } finally {
            if (!committed) {
                ctx.done.bytes = startBytes
                withContext(NonCancellable) {
                    runCatching { output?.close() }
                    runCatching { input?.close() }
                    runCatching { targetFs.delete(temp.path) }
                }
            }
        }
    }

    private suspend fun deleteTree(path: FsPath, ctx: Context?) {
        val fs = resolver.get(path.fs)
        val entry = fs.stat(path.path, followLinks = false)
        if (entry.type == EntryType.DIRECTORY) {
            for (child in fs.list(path.path)) {
                currentCoroutineContext().ensureActive()
                deleteTree(child.path, ctx)
            }
        }
        fs.delete(path.path)
        if (ctx != null) {
            ctx.done.items++
            ctx.done.bytes += if (entry.type == EntryType.FILE) entry.size else 0
            ctx.report(entry.name)
        }
    }

    private suspend fun scan(path: FsPath, counter: Counter, followTopLevel: Boolean) {
        val fs = resolver.get(path.fs)
        val entry = fs.stat(path.path, followLinks = false)
        counter.items++
        when (entry.type) {
            EntryType.DIRECTORY -> for (child in fs.list(path.path)) {
                currentCoroutineContext().ensureActive()
                scan(child.path, counter, followTopLevel = false)
            }
            EntryType.FILE -> counter.bytes += entry.size
            else -> if (followTopLevel) counter.bytes += maxOf(0, entry.size)
        }
    }

    private suspend fun countItems(fs: FileSystem, path: FsPath): Int {
        val entry = fs.stat(path.path, followLinks = false)
        if (entry.type != EntryType.DIRECTORY) return 1
        return 1 + fs.list(path.path).sumOf { countItems(fs, it.path) }
    }

    private suspend fun countSkipped(entry: FileEntry, ctx: Context) {
        val c = Counter()
        scan(entry.path, c, followTopLevel = false)
        ctx.done.items += c.items
        ctx.done.bytes += c.bytes
        ctx.report(entry.name)
    }

    companion object {
        private const val BUFFER_SIZE = 256 * 1024
        private const val REPORT_STEP = 512 * 1024L
        const val TEMP_PREFIX = ".files-partial-"

        fun tempName(finalName: String): String {
            val suffix = Random.nextLong().toULong().toString(36)
            // Keep within NAME_MAX: shorten the visible part of very long names.
            val base = finalName.take(120)
            return "$TEMP_PREFIX$suffix-$base"
        }

        /** "name.ext" -> "name (1).ext", "name (1).ext" -> "name (2).ext", ... */
        suspend fun uniqueName(fs: FileSystem, dir: FsPath, name: String): FsPath {
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            var stem = name.substring(0, dot)
            val ext = name.substring(dot)
            var n = 1
            Regex("""^(.*) \((\d+)\)$""").matchEntire(stem)?.let {
                stem = it.groupValues[1]
                n = it.groupValues[2].toInt() + 1
            }
            while (true) {
                val candidate = dir.child("$stem ($n)$ext")
                if (!fs.exists(candidate.path)) return candidate
                n++
            }
        }
    }
}
