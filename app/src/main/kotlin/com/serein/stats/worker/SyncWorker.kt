package com.serein.stats.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.serein.stats.data.PhoneSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Syncs about every hour when there is a network. Battery saving can make that longer. */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        PhoneSync.control(applicationContext).sync()
        // A failure is shown in Settings, and the next hour tries again.
        Result.success()
    }

    companion object {
        private const val NAME = "serein_sync"

        fun schedule(ctx: Context, on: Boolean) {
            val work = WorkManager.getInstance(ctx)
            if (!on) work.cancelUniqueWork(NAME)
            else work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<SyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        }
    }
}
