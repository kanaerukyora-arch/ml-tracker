package com.mltracker

import android.content.Context
import androidx.work.*
import java.util.concurrent.TimeUnit

class SyncWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        Tracker.sync(applicationContext)
        try { Cloud.pushDays(applicationContext) } catch (e: Exception) { }
        // segarkan streak terakhir supaya pengingat api memakai angka terbaru walau app jarang dibuka
        if (Cloud.mode(applicationContext) == "user") {
            for (app in Apps.ALL) { try { Cloud.myStats(applicationContext, app) } catch (e: Exception) { } }
        }
        try { StreakWidget.refresh(applicationContext) } catch (e: Exception) { }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(3, TimeUnit.HOURS).build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork("ml_sync", ExistingPeriodicWorkPolicy.KEEP, req)
            // angka & status widget disegarkan lebih sering (lokal saja, tanpa internet)
            val wreq = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx)
                .enqueueUniquePeriodicWork("widget_refresh", ExistingPeriodicWorkPolicy.KEEP, wreq)
        }
    }
}

/** Segarkan angka & status widget tiap 15 menit (cuma baca data lokal, hemat baterai). */
class WidgetRefreshWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        try { Tracker.sync(applicationContext) } catch (e: Exception) { }
        try { StreakWidget.refresh(applicationContext) } catch (e: Exception) { }
        try { StreakReminder.checkDue(applicationContext) } catch (e: Exception) { }
        return Result.success()
    }
}
