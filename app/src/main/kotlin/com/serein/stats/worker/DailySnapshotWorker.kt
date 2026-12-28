package com.serein.stats.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import com.serein.stats.data.Recording
import com.serein.stats.data.UsageHelper
import java.util.concurrent.TimeUnit

/**
 * Copies Android's usage log into Serein's database on a schedule, whether or not Serein is ever
 * opened. Android only keeps that log for about ten days, so anything not copied by then is gone.
 *
 * Every six hours is far more often than needed, because battery saving can hold this work back
 * for a long time on some phones.
 */
class DailySnapshotWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        BackupWorker.startIfDue(applicationContext)
        if (!UsageHelper.hasPermission(applicationContext)) return Result.success()
        return try {
            Timers.check(applicationContext)
            Recording.ranInBackground(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "serein_daily_snapshot"

        fun schedule(ctx: Context) {
            Recording.startWatching(ctx)
            val request = PeriodicWorkRequestBuilder<DailySnapshotWorker>(6, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}