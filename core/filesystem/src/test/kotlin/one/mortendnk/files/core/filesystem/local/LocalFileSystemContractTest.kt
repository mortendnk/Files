/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.local

import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.testing.FileSystemContractTest
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files

/**
 * Runs the contract against the local provider on the JVM. Needs a POSIX file system (Linux CI,
 * macOS); on Windows the suite is skipped because local paths there are not POSIX paths. The same
 * suite also runs on the emulator as an instrumented test.
 */
class LocalFileSystemContractTest : FileSystemContractTest() {

    override fun createFileSystem(): FileSystem {
        assumeTrue("local provider contract needs a POSIX host", File.separatorChar == '/')
        return LocalFileSystem()
    }

    override fun createTestDirectory(fs: FileSystem): String =
        Files.createTempDirectory("files-contract").toAbsolutePath().toString()
}
