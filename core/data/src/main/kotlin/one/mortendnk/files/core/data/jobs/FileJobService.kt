/*
 * Copyright (c) 2026 mortendnk
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package one.mortendnk.files.core.data.jobs

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import one.mortendnk.files.core.common.ByteFormat
import one.mortendnk.files.core.data.R
import javax.inject.Inject

/**
 * Foreground service that keeps file jobs alive while the app is in the background and shows their
 * progress. It does no work itself; [FileJobManager] runs the jobs.
 */
@AndroidEntryPoint
class FileJobService : Service() {

    @Inject lateinit var manager: FileJobManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getLongExtra(EXTRA_JOB_ID, -1)
            if (id >= 0) manager.cancel(id) else manager.cancelAll()
            return START_NOT_STICKY
        }
        ensureChannel(this)
        // Must be called promptly after startForegroundService().
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(manager.jobs.value.filter { it.status == JobStatus.Running }),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (observer == null) {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            observer = scope.launch {
                manager.jobs.sample(500).collectLatest { jobs ->
                    val active = jobs.filter { it.status == JobStatus.Running }
                    if (active.isEmpty()) {
                        ServiceCompat.stopForeground(this@FileJobService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else if (Build.VERSION.SDK_INT < 33 ||
                        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        NotificationManagerCompat.from(this@FileJobService)
                            .notify(NOTIFICATION_ID, buildNotification(active))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+: dataSync services have a daily time limit. Stop cleanly instead of crashing;
        // running jobs are cancelled and clean up their partial files.
        manager.cancelAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(active: List<FileJob>): android.app.Notification {
        val job = active.firstOrNull()
        val title = when {
            job == null -> getString(R.string.job_preparing)
            active.size > 1 -> resources.getQuantityString(R.plurals.job_multiple, active.size, active.size)
            else -> jobTitle(job)
        }
        val p = job?.progress
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (p != null && p.totalBytes > 0) {
            val percent = (p.doneBytes * 100 / p.totalBytes).toInt().coerceIn(0, 100)
            builder.setProgress(100, percent, false)
            builder.setContentText(
                getString(R.string.job_progress_bytes, ByteFormat.format(p.doneBytes), ByteFormat.format(p.totalBytes)),
            )
            p.currentName?.let { builder.setSubText(it) }
        } else {
            builder.setProgress(0, 0, true)
        }
        val cancelIntent = Intent(this, FileJobService::class.java)
            .setAction(ACTION_CANCEL)
            .putExtra(EXTRA_JOB_ID, if (active.size == 1) job!!.id else -1L)
        val cancel = PendingIntent.getService(
            this, 0, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(0, getString(R.string.job_cancel), cancel)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            builder.setContentIntent(PendingIntent.getActivity(this, 1, launch, PendingIntent.FLAG_IMMUTABLE))
        }
        return builder.build()
    }

    private fun jobTitle(job: FileJob): String {
        val what = job.label ?: resources.getQuantityString(R.plurals.items, job.itemCount, job.itemCount)
        return when (job.kind) {
            JobKind.COPY -> getString(R.string.job_copying, what)
            JobKind.MOVE -> getString(R.string.job_moving, what)
            JobKind.DELETE -> getString(R.string.job_deleting, what)
            JobKind.EXTRACT -> getString(R.string.job_extracting, what)
            JobKind.COMPRESS -> getString(R.string.job_compressing, what)
            JobKind.OTHER -> getString(R.string.job_working, what)
        }
    }

    companion object {
        private const val CHANNEL_ID = "file_jobs"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_CANCEL = "one.mortendnk.files.action.CANCEL_JOB"
        private const val EXTRA_JOB_ID = "job_id"

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, context.getString(R.string.job_channel), NotificationManager.IMPORTANCE_LOW),
                )
            }
        }
    }
}
