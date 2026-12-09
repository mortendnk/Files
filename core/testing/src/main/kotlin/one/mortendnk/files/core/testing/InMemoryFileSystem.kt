/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.testing

import one.mortendnk.files.core.filesystem.Capabilities
import one.mortendnk.files.core.filesystem.EntryType
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.SpaceInfo
import one.mortendnk.files.core.filesystem.WriteMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * A thread-safe in-memory file system for unit tests of everything above the provider layer.
 * It passes the same contract suite as the real providers.
 */
class InMemoryFileSystem(
    override val id: FileSystemId = FileSystemId.Remote(-1),
    override val capabilities: Capabilities = Capabilities(atomicReplace = true),
    private val capacity: Long = Long.MAX_VALUE,
    private val clock: () -> Long = System::currentTimeMillis,
) : FileSystem {

    private class Node(val dir: Boolean, var data: ByteArray = ByteArray(0), var mtime: Long)

    private val nodes = ConcurrentHashMap<String, Node>().apply { put("/", Node(true, mtime = 0)) }
    private val lock = Any()

    /** Optional hook to simulate failures in tests (e.g. throw on a certain path). */
    var failureInjector: ((op: String, path: String) -> Unit)? = null

    private fun parentOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }

    private fun node(path: String) = nodes[path] ?: throw FsException.NotFound(path)

    private fun used(): Long = nodes.values.sumOf { it.data.size.toLong() }

    override suspend fun stat(path: String, followLinks: Boolean): FileEntry {
        failureInjector?.invoke("stat", path)
        val n = node(path)
        return FileEntry(
            path = FsPath(id, path),
            type = if (n.dir) EntryType.DIRECTORY else EntryType.FILE,
            size = if (n.dir) 0 else n.data.size.toLong(),
            lastModified = n.mtime,
        )
    }

    override suspend fun list(path: String): List<FileEntry> {
        failureInjector?.invoke("list", path)
        val n = node(path)
        if (!n.dir) throw FsException.NotADirectory(path)
        val prefix = if (path == "/") "/" else "$path/"
        return nodes.keys.filter { it != path && it.startsWith(prefix) && '/' !in it.substring(prefix.length) }
            .sorted()
            .map { stat(it) }
    }

    override suspend fun openRead(path: String, offset: Long): InputStream {
        failureInjector?.invoke("read", path)
        val n = node(path)
        if (n.dir) throw FsException.IsADirectory(path)
        val data = n.data
        val start = offset.coerceAtMost(data.size.toLong()).toInt()
        return ByteArrayInputStream(data, start, data.size - start)
    }

    override suspend fun openWrite(path: String, mode: WriteMode): OutputStream {
        failureInjector?.invoke("write", path)
        synchronized(lock) {
            val parent = nodes[parentOf(path)] ?: throw FsException.NotFound(parentOf(path))
            if (!parent.dir) throw FsException.NotADirectory(parentOf(path))
            val existing = nodes[path]
            if (existing?.dir == true) throw FsException.IsADirectory(path)
            if (existing != null && mode == WriteMode.CREATE_NEW) throw FsException.AlreadyExists(path)
            val node = existing ?: Node(false, mtime = clock()).also { nodes[path] = it }
            if (mode == WriteMode.OVERWRITE) node.data = ByteArray(0)
            val initial = node.data
            return object : ByteArrayOutputStream() {
                init { write(initial) }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    if (used() + size() + len > capacity) throw FsException.NoSpace()
                    super.write(b, off, len)
                    // Data is visible while writing, like a real file.
                    node.data = toByteArray()
                }

                override fun close() {
                    node.data = toByteArray()
                    node.mtime = clock()
                }
            }
        }
    }

    override suspend fun createDirectory(path: String) {
        failureInjector?.invoke("mkdir", path)
        synchronized(lock) {
            val parent = nodes[parentOf(path)] ?: throw FsException.NotFound(parentOf(path))
            if (!parent.dir) throw FsException.NotADirectory(parentOf(path))
            if (nodes.containsKey(path)) throw FsException.AlreadyExists(path)
            nodes[path] = Node(true, mtime = clock())
        }
    }

    override suspend fun delete(path: String) {
        failureInjector?.invoke("delete", path)
        synchronized(lock) {
            val n = node(path)
            if (n.dir && nodes.keys.any { it.startsWith("$path/") }) throw FsException.DirectoryNotEmpty(path)
            nodes.remove(path)
        }
    }

    override suspend fun rename(from: String, to: String, replace: Boolean) {
        failureInjector?.invoke("rename", from)
        synchronized(lock) {
            val n = node(from)
            nodes[parentOf(to)] ?: throw FsException.NotFound(parentOf(to))
            val existing = nodes[to]
            if (existing != null && from != to) {
                if (!replace) throw FsException.AlreadyExists(to)
                if (existing.dir && nodes.keys.any { it.startsWith("$to/") }) throw FsException.DirectoryNotEmpty(to)
            }
            val moved = nodes.keys.filter { it.startsWith("$from/") }
            nodes.remove(from)
            nodes[to] = n
            for (k in moved) nodes[to + k.substring(from.length)] = nodes.remove(k)!!
        }
    }

    override suspend fun setLastModified(path: String, millis: Long) {
        node(path).mtime = millis
    }

    override suspend fun space(path: String): SpaceInfo =
        SpaceInfo(capacity, (capacity - used()).coerceAtLeast(0))
}
