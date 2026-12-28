package com.serein.stats.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.serein.stats.data.AutoBackup

/**
 * Makes the weekly backup. It is started when one is due, both by [DailySnapshotWorker] and by opening
 * Serein, so a phone that stops background work still gets its backups. A failed one is tried again then.
 */
class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (AutoBackup.isDue(applicationContext)) AutoBackup.run(applicationContext)
        return Result.success()
    }

    companion object {
        fun startIfDue(ctx: Context) {
            if (AutoBackup.isDue(ctx)) WorkManager.getInstance(ctx).enqueueUniqueWork(
                "serein_auto_backup", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().build())
        }
    }
}
