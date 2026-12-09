/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.filesystem.root

import com.topjohnwu.superuser.nio.ExtendedFile
import com.topjohnwu.superuser.nio.FileSystemManager
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** [RootBackend] on top of libsu's remote FileSystemManager (bound from a RootService). */
class LibsuRootBackend(private val manager: FileSystemManager) : RootBackend {
    override fun file(path: String): File = manager.getFile(path)
    override fun isSymlink(file: File): Boolean = (file as ExtendedFile).isSymlink
    override fun symlinkTarget(file: File): String? =
        runCatching { file.canonicalPath }.getOrNull().takeIf { isSymlink(file) }
    override fun input(file: File): InputStream = (file as ExtendedFile).newInputStream()
    override fun output(file: File, append: Boolean): OutputStream = (file as ExtendedFile).newOutputStream(append)
    override fun createSymlink(link: File, target: String): Boolean = (link as ExtendedFile).createNewSymlink(target)
}
