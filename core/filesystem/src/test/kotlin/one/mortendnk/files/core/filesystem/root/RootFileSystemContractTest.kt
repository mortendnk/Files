/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.root

import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.testing.FileSystemContractTest
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The root provider's logic against plain java.io (what libsu's RootService serves remotely, with
 * the same File API). Root itself needs a rooted device and is checked manually (docs/TESTING.md).
 */
class RootFileSystemContractTest : FileSystemContractTest() {

    override val supportsLargeFiles = false
    override val allowsWindowsReservedCharacters = !System.getProperty("os.name").startsWith("Windows")

    private lateinit var tempRoot: File

    private val javaIo = object : RootBackend {
        override fun file(path: String) = File(tempRoot, path.removePrefix("/"))
        override fun isSymlink(file: File) = Files.isSymbolicLink(file.toPath())
        override fun symlinkTarget(file: File): String? = runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrNull()
        override fun input(file: File): InputStream = FileInputStream(file)
        override fun output(file: File, append: Boolean): OutputStream = FileOutputStream(file, append)
        override fun rename(from: File, to: File) = runCatching {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }.isSuccess
        override fun createSymlink(link: File, target: String) = runCatching { Files.createSymbolicLink(link.toPath(), File(target).toPath()) }.isSuccess
    }

    override fun createFileSystem(): FileSystem {
        tempRoot = Files.createTempDirectory("root-contract").toFile()
        return RootFileSystem(javaIo)
    }

    override fun createTestDirectory(fs: FileSystem): String {
        File(tempRoot, "test").mkdir()
        return "/test"
    }

    override fun cleanUp(fs: FileSystem, dir: String) {
        tempRoot.deleteRecursively()
    }
}
