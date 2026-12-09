/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.jobs

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import one.mortendnk.files.core.data.di.ApplicationScope
import one.mortendnk.files.core.filesystem.ConflictDecision
import one.mortendnk.files.core.filesystem.ConflictResolver
import one.mortendnk.files.core.filesystem.FileEntry
import one.mortendnk.files.core.filesystem.FileOperations
import one.mortendnk.files.core.filesystem.FsException
import one.mortendnk.files.core.filesystem.FsPath
import one.mortendnk.files.core.filesystem.OperationResult
import one.mortendnk.files.core.filesystem.TransferProgress
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

enum class JobKind { COPY, MOVE, DELETE, EXTRACT, COMPRESS, OTHER }

sealed interface JobStatus {
    data object Running : JobStatus
    data class Finished(val result: OperationResult) : JobStatus
    data class Failed(val error: FsException) : JobStatus
    data object Cancelled : JobStatus
}

data class FileJob(
    val id: Long,
    val kind: JobKind,
    /** Name of the single item, or null if several items are processed. */
    val label: String?,
    val itemCount: Int,
    val target: FsPath?,
    val progress: TransferProgress?,
    val status: JobStatus,
)

/** A conflict waiting for the user's decision. */
data class ConflictRequest(
    val jobId: Long,
    val source: FileEntry,
    val existing: FileEntry,
    val answer: CompletableDeferred<ConflictDecision>,
)

/**
 * Runs long file operations independently of any screen. While at least one job runs,
 * [FileJobService] keeps the process in the foreground and shows progress with a cancel action.
 */
@Singleton
class FileJobManager @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    private val operations: FileOperations,
) {
    private val ids = AtomicLong()
    private val _jobs = MutableStateFlow<List<FileJob>>(emptyList())
    val jobs: StateFlow<List<FileJob>> = _jobs.asStateFlow()

    private val _conflicts = MutableStateFlow<ConflictRequest?>(null)
    val conflicts: StateFlow<ConflictRequest?> = _conflicts.asStateFlow()

    /** Finished jobs, for snackbars ("Copied 3 items", errors). */
    private val _finished = MutableSharedFlow<FileJob>(extraBufferCapacity = 16)
    val finished: SharedFlow<FileJob> = _finished.asSharedFlow()

    private val running = HashMap<Long, Job>()
    private val conflictMutex = Mutex()

    fun copy(sources: List<FsPath>, target: FsPath): Long =
        submit(JobKind.COPY, sources, target) { progress, conflicts ->
            operations.copy(sources, target, conflicts, progress)
        }

    fun move(sources: List<FsPath>, target: FsPath): Long =
        submit(JobKind.MOVE, sources, target) { progress, conflicts ->
            operations.move(sources, target, conflicts, progress)
        }

    fun deletePermanently(paths: List<FsPath>): Long =
        submit(JobKind.DELETE, paths, null) { progress, _ ->
            operations.deletePermanently(paths, progress)
        }

    fun submit(
        kind: JobKind,
        items: List<FsPath>,
        target: FsPath?,
        block: suspend (progress: (TransferProgress) -> Unit, conflicts: ConflictResolver) -> OperationResult,
    ): Long {
        val id = ids.incrementAndGet()
        _jobs.update { it + FileJob(id, kind, items.singleOrNull()?.name, items.size, target, null, JobStatus.Running) }
        startService()
        val resolver = ConflictResolver { source, existing -> askUser(id, source, existing) }
        val job = scope.launch {
            val status = try {
                JobStatus.Finished(block({ p -> updateProgress(id, p) }, resolver))
            } catch (e: CancellationException) {
                JobStatus.Cancelled
            } catch (e: FsException) {
                JobStatus.Failed(e)
            } catch (e: Exception) {
                JobStatus.Failed(FsException.Generic(e.message ?: e.javaClass.simpleName, e))
            }
            finish(id, status)
        }
        synchronized(running) { running[id] = job }
        return id
    }

    fun cancel(id: Long) {
        synchronized(running) { running[id] }?.cancel()
        _conflicts.value?.takeIf { it.jobId == id }?.answer?.cancel()
    }

    fun cancelAll() {
        synchronized(running) { running.values.toList() }.forEach { it.cancel() }
    }

    /** Removes finished jobs from the list (after the UI showed them). */
    fun dismissFinished() = _jobs.update { list -> list.filter { it.status == JobStatus.Running } }

    private suspend fun askUser(jobId: Long, source: FileEntry, existing: FileEntry): ConflictDecision =
        // One dialog at a time, even if several jobs hit conflicts concurrently.
        conflictMutex.withLock {
            val answer = CompletableDeferred<ConflictDecision>()
            _conflicts.value = ConflictRequest(jobId, source, existing, answer)
            try {
                answer.await()
            } finally {
                _conflicts.value = null
            }
        }

    private fun updateProgress(id: Long, progress: TransferProgress) {
        _jobs.update { list -> list.map { if (it.id == id) it.copy(progress = progress) else it } }
    }

    private fun finish(id: Long, status: JobStatus) {
        synchronized(running) { running.remove(id) }
        var finishedJob: FileJob? = null
        _jobs.update { list ->
            list.map {
                if (it.id == id) it.copy(status = status).also { j -> finishedJob = j } else it
            }
        }
        finishedJob?.let { _finished.tryEmit(it) }
    }

    private fun startService() {
        ContextCompat.startForegroundService(context, Intent(context, FileJobService::class.java))
    }
}
