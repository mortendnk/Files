/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.trash

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import one.mortendnk.files.core.data.files.FileSystemRegistry
import one.mortendnk.files.core.data.storage.StorageRepository
import one.mortendnk.files.core.filesystem.FileSystemId
import one.mortendnk.files.core.filesystem.FsPath
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Moves a folder with a text file and an image (non-media files only work with all-files access) into the Android system trash and back, through
 * the same MediaStore requests the app uses. MANAGE_MEDIA (granted via appops) lets the requests
 * complete without the confirmation dialog.
 */
@RunWith(AndroidJUnit4::class)
class TrashRoundTripTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private lateinit var repo: TrashRepository
    private lateinit var folder: File

    private fun shell(cmd: String) {
        instrumentation.uiAutomation.executeShellCommand(cmd).use { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).readBytes()
        }
    }

    @Before
    fun setUp() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
        shell("appops set ${context.packageName} MANAGE_MEDIA allow")
        repo = TrashRepository(context, FileSystemRegistry(context, emptySet()), StorageRepository(context))
        folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "files-trash-test-${System.nanoTime()}")
        assertThat(folder.mkdirs()).isTrue()
        File(folder, "note.txt").writeText("hello trash")
        File(folder, "dot.png").writeBytes(PNG_1X1)
    }

    @After
    fun tearDown() {
        if (::folder.isInitialized) folder.deleteRecursively()
    }

    private fun send(sender: IntentSender) {
        context.startIntentSender(sender, null, Intent.FLAG_ACTIVITY_NEW_TASK, Intent.FLAG_ACTIVITY_NEW_TASK, 0)
    }

    private suspend fun waitFor(what: String, condition: suspend () -> Boolean) {
        try {
            withTimeout(20_000) { while (!condition()) delay(250) }
        } catch (e: Exception) {
            val seen = repo.trashedItems().filter { folder.name in it.originalFolder }.map { it.originalFolder + "/" + it.displayName }
            throw AssertionError("timed out waiting for: $what; exists=${File(folder, "note.txt").exists()} trashed=$seen", e)
        }
    }

    @Test
    fun folderGoesToTrashAndComesBack() = runBlocking {
        assertThat(repo.canTrashDirectly).isTrue()
        val prep = repo.prepare(listOf(FsPath(FileSystemId.Local, folder.path)))
        assertThat(prep.unresolved).isEmpty()
        assertThat(prep.fileCount).isEqualTo(2)
        // Trash requests only accept media-collection URIs for media files.
        assertThat(prep.uris.map { it.toString() }.any { "/images/" in it }).isTrue()

        repo.setTrashed(prep.uris, trashed = true)?.let(::send)
        waitFor("both files in the trash") {
            repo.trashedItems().count { it.originalFolder == folder.path } == 2
        }
        assertThat(File(folder, "note.txt").exists()).isFalse()
        val trashed = repo.trashedItems().filter { it.originalFolder == folder.path }
        assertThat(trashed.map { it.displayName }).containsExactly("note.txt", "dot.png")
        assertThat(trashed.all { it.expiresAt > System.currentTimeMillis() }).isTrue()

        repo.ensureOriginalFolders(trashed)
        repo.setTrashed(trashed.map { it.uri }, trashed = false)?.let(::send)
        waitFor("both files restored") { File(folder, "note.txt").exists() && File(folder, "dot.png").exists() }
        assertThat(File(folder, "note.txt").readText()).isEqualTo("hello trash")
        assertThat(File(folder, "dot.png").readBytes()).isEqualTo(PNG_1X1)
    }

    private companion object {
        val PNG_1X1: ByteArray = android.util.Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
            android.util.Base64.DEFAULT,
        )
    }
}
