/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.testing.FileSystemContractTest
import org.junit.runner.RunWith
import java.io.File

/** The provider contract on Android's internal storage (ext4/f2fs). */
@RunWith(AndroidJUnit4::class)
class LocalFileSystemDeviceContractTest : FileSystemContractTest() {
    override fun createFileSystem(): FileSystem = LocalFileSystem()

    override fun createTestDirectory(fs: FileSystem): String =
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "contract-${System.nanoTime()}")
            .apply { mkdirs() }.path
}

/**
 * The same contract on shared storage, which goes through Android's FUSE layer (case-insensitive,
 * FAT-like name rules on some devices).
 */
@RunWith(AndroidJUnit4::class)
class SharedStorageDeviceContractTest : FileSystemContractTest() {
    override val allowsWindowsReservedCharacters = false

    override fun createFileSystem(): FileSystem = LocalFileSystem()

    override fun createTestDirectory(fs: FileSystem): String =
        File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "contract-${System.nanoTime()}")
            .apply { mkdirs() }.path
}
