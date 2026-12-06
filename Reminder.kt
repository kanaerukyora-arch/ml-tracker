package com.mltracker

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Pengingat api streak: notifikasi harian (default 20:00) kalau target belum tercapai
 * (ML 30 menit, TikTok 60 menit) dan apimu masih menyala. Tiap aplikasi punya notifikasi sendiri. Pakai dering khusus res/raw/streak_reminder.wav.
 */
object StreakReminder {
    const val CHANNEL = "streak_reminder_v1"
    const val GOAL_MS = 30 * 60_000L // target ML (dipertahankan); target tiap app ada di PlayApp.goalMs
    private const val NOTIF_ID = 5151
    private const val REQ = 7001

    private fun prefs(c: Context) = c.getSharedPreferences("reminder", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = prefs(c).getBoolean("on", true)
    fun hour(c: Context): Int = prefs(c).getInt("h", 20)
    fun minute(c: Context): Int = prefs(c).getInt("m", 0)

    fun setEnabled(c: Context, v: Boolean) {
        prefs(c).edit().putBoolean("on", v).remove("last").apply()
        schedule(c)
    }

    fun setTime(c: Context, h: Int, m: Int) {
        prefs(c).edit().putInt("h", h).putInt("m", m).remove("last").apply()
        schedule(c)
    }

    private fun pending(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c, REQ, Intent(c, ReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Pasang (atau batalkan) alarm pengingat berikutnya. Aman dipanggil berkali-kali. */
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        if (!enabled(c)) {
            am.cancel(pending(c))
            return
        }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        var t = LocalDate.now().atTime(hour(c), minute(c)).atZone(zone).toInstant().toEpochMilli()
        if (t <= now + 60_000L) {
            t = LocalDate.now().plusDays(1).atTime(hour(c), minute(c)).atZone(zone).toInstant().toEpochMilli()
        }
        // tepat waktu & tembus Doze (butuh izin alarm exact; kalau ditolak otomatis jatuh ke versi tidak tepat)
        AlarmNotice.setIdle(c, t, pending(c))
    }

    private fun ensureChannel(c: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, "Pengingat api streak", NotificationManager.IMPORTANCE_HIGH)
        ch.description = "Ingatkan main ML 30 menit biar api streak tidak padam"
        val aa = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        ch.setSound(Uri.parse("android.resource://${c.packageName}/${R.raw.streak_reminder}"), aa)
        ch.enableVibration(true)
        ch.vibrationPattern = longArrayOf(0, 250, 150, 250)
        nm.createNotificationChannel(ch)
    }

    private fun show(c: Context, title: String, text: String, id: Int = NOTIF_ID) {
        val nm = c.getSystemService(NotificationManager::class.java)
        ensureChannel(c, nm)
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            c, 5,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify(id, n)
    }

    /** Dipanggil saat jam pengingat. Per app: hanya bunyi kalau login, api masih nyala, dan target belum tercapai. */
    fun maybeNotify(c: Context) {
        if (!enabled(c) || Cloud.mode(c) != "user") return
        val today = LocalDate.now().toString()
        if (prefs(c).getString("last", "") == today) return // hari ini sudah dicek / dikirim
        prefs(c).edit().putString("last", today).apply()
        Apps.ALL.forEachIndexed { i, app ->
            val streak = Cloud.cachedStreak(c, app)
            if (streak <= 0) return@forEachIndexed
            val ms = try { Tracker.dayMillis(c, LocalDate.now(), app) } catch (e: Exception) { 0L }
            if (ms >= app.goalMs) return@forEachIndexed
            val remain = ((app.goalMs - ms + 59_999L) / 60_000L).coerceAtLeast(1L)
            show(
                c, "Api ${app.name} $streak harimu terancam padam!",
                "${app.verb} $remain menit lagi hari ini biar api streak-mu tetap nyala.",
                NOTIF_ID + i
            )
        }
    }

    /**
     * Cadangan kalau alarm pengingat telat atau hilang (HP hemat baterai / app sempat ditutup paksa):
     * dipanggil tiap 15 menit oleh WidgetRefreshWorker. Kirim kalau sudah lewat jam pengingat
     * (maksimal 3 jam sesudahnya) dan hari ini belum dikirim.
     */
    fun checkDue(c: Context) {
        if (!enabled(c)) return
        val now = LocalTime.now()
        val nowM = now.hour * 60 + now.minute
        val dueM = hour(c) * 60 + minute(c)
        if (nowM < dueM || nowM > dueM + 180) return
        maybeNotify(c)
    }

    /** Tombol "Tes notifikasi" di Profil. */
    fun test(c: Context) {
        show(c, "Tes pengingat Lexiaa Time", "Begini bunyi dan tampilan notifikasi pengingat api streak.")
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        StreakReminder.schedule(ctx) // jadwalkan besok dulu
        try { StreakReminder.maybeNotify(ctx) } catch (e: Exception) { }
    }
}
