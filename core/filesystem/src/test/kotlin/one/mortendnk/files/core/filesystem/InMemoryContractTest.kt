/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem

import kotlinx.coroutines.runBlocking
import one.mortendnk.files.core.testing.FileSystemContractTest
import one.mortendnk.files.core.testing.InMemoryFileSystem

/** The in-memory fake must behave like a real provider, otherwise tests built on it lie. */
class InMemoryContractTest : FileSystemContractTest() {
    override val supportsLargeFiles = false

    override fun createFileSystem(): FileSystem = InMemoryFileSystem()

    override fun createTestDirectory(fs: FileSystem): String {
        runBlocking { fs.createDirectory("/test") }
        return "/test"
    }
}
