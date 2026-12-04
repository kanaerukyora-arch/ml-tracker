package com.mltracker

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object Tracker {
    const val PKG = "com.mobile.legends"
    private val zone get() = ZoneId.systemDefault()

    fun hasPermission(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return ops.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    fun installMillis(ctx: Context): Long =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime

    fun startDate(ctx: Context): LocalDate =
        Instant.ofEpochMilli(installMillis(ctx)).atZone(zone).toLocalDate()

    /** Daftar sesi [mulai, selesai] dalam rentang from..to. */
    private fun sessions(ctx: Context, from: Long, to: Long): List<LongArray> {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(from - 6 * 3600_000L, to)
        val e = UsageEvents.Event()
        val raw = mutableListOf<LongArray>()
        var start = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.packageName != PKG) continue
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> if (start == 0L) start = e.timeStamp
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> if (start != 0L) {
                    raw.add(longArrayOf(start, e.timeStamp)); start = 0L
                }
            }
        }
        if (start != 0L) raw.add(longArrayOf(start, to))
        val merged = mutableListOf<LongArray>()
        for (r in raw) {
            val s = maxOf(r[0], from)
            val t = minOf(r[1], to)
            if (t <= s) continue
            val last = merged.lastOrNull()
            if (last != null && s - last[1] < 30_000) last[1] = t else merged.add(longArrayOf(s, t))
        }
        return merged
    }

    fun daySessions(ctx: Context, date: LocalDate): List<LongArray> {
        if (!hasPermission(ctx)) return emptyList()
        if (date.isBefore(startDate(ctx)) || date.isBefore(LocalDate.now().minusDays(8))) return emptyList()
        val now = System.currentTimeMillis()
        val from = maxOf(date.atStartOfDay(zone).toInstant().toEpochMilli(), installMillis(ctx))
        val to = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), now)
        if (from >= to) return emptyList()
        return sessions(ctx, from, to)
    }

    fun dayMillis(ctx: Context, date: LocalDate): Long {
        if (date.isBefore(startDate(ctx))) return 0L
        val live = daySessions(ctx, date).sumOf { it[1] - it[0] }
        return maxOf(Store.get(ctx, date), live)
    }

    fun sync(ctx: Context) {
        if (!hasPermission(ctx)) return
        val today = LocalDate.now()
        for (i in 0..7) {
            val d = today.minusDays(i.toLong())
            Store.put(ctx, d, dayMillis(ctx, d))
        }
    }

    fun isPlayingNow(ctx: Context): Boolean {
        if (!hasPermission(ctx)) return false
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 6 * 3600_000L, now)
        val e = UsageEvents.Event()
        var playing = false
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.packageName != PKG) continue
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) playing = true
            if (e.eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                e.eventType == UsageEvents.Event.ACTIVITY_STOPPED) playing = false
        }
        return playing
    }
}

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("history", Context.MODE_PRIVATE)
    fun get(c: Context, d: LocalDate) = prefs(c).getLong(d.toString(), 0L)
    fun put(c: Context, d: LocalDate, ms: Long) {
        if (ms > get(c, d)) prefs(c).edit().putLong(d.toString(), ms).apply()
    }
}
