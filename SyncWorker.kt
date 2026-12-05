package com.mltracker

import android.content.Context
import androidx.work.*
import java.util.concurrent.TimeUnit

class SyncWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        Tracker.sync(applicationContext)
        try { Cloud.pushDays(applicationContext) } catch (e: Exception) { }
        try { StreakWidget.refresh(applicationContext) } catch (e: Exception) { }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(3, TimeUnit.HOURS).build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork("ml_sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
