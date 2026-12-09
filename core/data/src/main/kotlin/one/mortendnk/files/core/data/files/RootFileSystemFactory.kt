/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.files

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import com.topjohnwu.superuser.nio.FileSystemManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import one.mortendnk.files.core.data.settings.SettingsRepository
import one.mortendnk.files.core.filesystem.FileSystem
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.root.LibsuRootBackend
import one.mortendnk.files.core.filesystem.root.RootFileSystem
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Runs as root (started by libsu through `su`) and serves file operations over Binder. */
class FilesRootService : RootService() {
    override fun onBind(intent: Intent): IBinder = FileSystemManager.getService()
}

class RootFileSystemFactory @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) : FileSystemFactory {
    override fun handles(id: FileSystemId) = id == FileSystemId.Root

    override suspend fun create(id: FileSystemId): FileSystem {
        if (!settings.settings.first().rootEnabled) throw FsException.AccessDenied("/")
        // Asks the root manager (Magisk etc.) once; the user decides there.
        val granted = withContext(Dispatchers.IO) { Shell.getShell().isRoot }
        if (!granted) throw FsException.AccessDenied("/")
        val binder = withTimeout(20_000) { bind() }
        return RootFileSystem(LibsuRootBackend(FileSystemManager.getRemote(binder)))
    }

    private suspend fun bind(): IBinder = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder) {
                    if (cont.isActive) cont.resume(service)
                }
                override fun onServiceDisconnected(name: ComponentName?) = Unit
                override fun onNullBinding(name: ComponentName?) {
                    if (cont.isActive) cont.resumeWithException(FsException.AccessDenied("/"))
                }
            }
            RootService.bind(Intent(context, FilesRootService::class.java), connection)
        }
    }
}
