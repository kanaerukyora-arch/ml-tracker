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
    const val PKG = "com.mobile.legends" // dipertahankan untuk kompatibilitas (ML)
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
    private fun sessions(ctx: Context, app: PlayApp, from: Long, to: Long): List<LongArray> {
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usm.queryEvents(from - 6 * 3600_000L, to)
        val e = UsageEvents.Event()
        val raw = mutableListOf<LongArray>()
        // Aplikasi seperti TikTok punya banyak activity (splash, feed, komentar, profil, dll). Saat pindah
        // antar-activity urutannya: A paused -> B resumed -> A stopped. Kalau cuma pakai satu penanda
        // "start", STOPPED milik A menutup sesi B dan sisa waktunya hilang. Jadi catat SEMUA activity
        // yang sedang tampil; sesi baru selesai kalau sudah tidak ada yang tampil.
        val active = mutableSetOf<String>()
        var start = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            // layar mati / HP mati: tutup sesi yang masih terbuka (jaga-jaga kalau event STOPPED tidak datang)
            if (e.eventType == 16 || e.eventType == 26) { // SCREEN_NON_INTERACTIVE, DEVICE_SHUTDOWN
                if (start != 0L) { raw.add(longArrayOf(start, e.timeStamp)); start = 0L }
                active.clear()
                continue
            }
            if (e.packageName !in app.pkgs) continue
            val cls = e.className ?: ""
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    if (active.isEmpty() && start == 0L) start = e.timeStamp
                    active.add(cls)
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    active.remove(cls)
                    if (active.isEmpty() && start != 0L) {
                        raw.add(longArrayOf(start, e.timeStamp)); start = 0L
                    }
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

    fun daySessions(ctx: Context, date: LocalDate, app: PlayApp = Apps.ML): List<LongArray> {
        if (!hasPermission(ctx)) return emptyList()
        if (date.isBefore(startDate(ctx)) || date.isBefore(LocalDate.now().minusDays(8))) return emptyList()
        val now = System.currentTimeMillis()
        val from = maxOf(date.atStartOfDay(zone).toInstant().toEpochMilli(), installMillis(ctx))
        val to = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), now)
        if (from >= to) return emptyList()
        return sessions(ctx, app, from, to)
    }

    fun dayMillis(ctx: Context, date: LocalDate, app: PlayApp = Apps.ML): Long {
        if (date.isBefore(startDate(ctx))) return 0L
        val live = daySessions(ctx, date, app).sumOf { it[1] - it[0] }
        return maxOf(Store.get(ctx, date, app), live)
    }

    fun sync(ctx: Context) {
        if (!hasPermission(ctx)) return
        val today = LocalDate.now()
        for (app in Apps.ALL) {
            for (i in 0..7) {
                val d = today.minusDays(i.toLong())
                Store.put(ctx, d, dayMillis(ctx, d, app), app)
            }
        }
    }

    fun isPlayingNow(ctx: Context, app: PlayApp = Apps.ML): Boolean {
        if (!hasPermission(ctx)) return false
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 6 * 3600_000L, now)
        val e = UsageEvents.Event()
        val active = mutableSetOf<String>() // sama seperti sessions(): pantau semua activity yang tampil
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == 16 || e.eventType == 26) { active.clear(); continue }
            if (e.packageName !in app.pkgs) continue
            val cls = e.className ?: ""
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) active.add(cls)
            if (e.eventType == UsageEvents.Event.ACTIVITY_PAUSED ||
                e.eventType == UsageEvents.Event.ACTIVITY_STOPPED) active.remove(cls)
        }
        return active.isNotEmpty()
    }
}

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("history", Context.MODE_PRIVATE)
    // ML memakai key lama (tanggal saja) supaya riwayat lama tetap aman; TikTok pakai awalan "tt_".
    private fun k(d: LocalDate, app: PlayApp) = app.prefix + d.toString()
    fun get(c: Context, d: LocalDate, app: PlayApp = Apps.ML) = prefs(c).getLong(k(d, app), 0L)
    fun put(c: Context, d: LocalDate, ms: Long, app: PlayApp = Apps.ML) {
        if (ms > get(c, d, app)) prefs(c).edit().putLong(k(d, app), ms).apply()
    }
}
