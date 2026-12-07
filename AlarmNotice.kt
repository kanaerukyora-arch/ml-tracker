package com.mltracker

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import java.time.Instant
import java.time.ZoneId

/**
 * Notifikasi "Alarm akan berbunyi jam HH:mm" yang muncul mulai 1 jam sebelum alarm (atau langsung,
 * kalau alarm dipasang kurang dari 1 jam lagi). Ada hitung mundur dan tombol "Matikan".
 * - Alarm sekali: "Matikan" menonaktifkan alarm.
 * - Alarm berulang: "Matikan kali ini" hanya melewati satu kemunculan ini, alarmnya tetap aktif.
 * Notifikasi tidak bisa dihapus: kalau digeser, langsung muncul lagi. Hilang sendiri begitu alarm berbunyi atau dimatikan.
 */
object AlarmNotice {
    const val CHANNEL = "alarm_notice_v1"
    const val ACTION_SHOW = "com.mltracker.ALARM_NOTICE_SHOW"
    const val ACTION_OFF = "com.mltracker.ALARM_NOTICE_OFF"
    const val EXTRA_AT = "notice_at"
    const val KEY_CODE = "notice_code"
    private const val LEAD_MS = 60 * 60_000L
    private const val REQ_SHOW = 200_000
    private const val REQ_OFF = 300_000
    private const val REQ_DEL = 400_000
    private const val NOTIF_BASE = 6000

    /** Pasang alarm yang tembus Doze: exact kalau diizinkan, kalau tidak versi tidak tepat. */
    fun setIdle(c: Context, millis: Long, pi: PendingIntent) {
        val am = c.getSystemService(AlarmManager::class.java)
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
            }
        } catch (e: SecurityException) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi) } catch (e2: Exception) { }
        }
    }

    private fun showPi(c: Context, id: Int, at: Long): PendingIntent = PendingIntent.getBroadcast(
        c, REQ_SHOW + id,
        Intent(c, AlarmNoticeReceiver::class.java).setAction(ACTION_SHOW)
            .putExtra(AlarmScheduler.EXTRA_ID, id).putExtra(EXTRA_AT, at),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    /** Dipanggil tiap alarm dijadwalkan: tampilkan sekarang kalau sudah <= 1 jam, kalau belum jadwalkan. */
    fun plan(c: Context, a: AlarmItem, triggerAt: Long) {
        val am = c.getSystemService(AlarmManager::class.java)
        am.cancel(showPi(c, a.id, 0L))
        c.getSystemService(NotificationManager::class.java).cancel(NOTIF_BASE + a.id)
        val noticeAt = triggerAt - LEAD_MS
        if (noticeAt <= System.currentTimeMillis() + 2_000L) show(c, a, triggerAt)
        else setIdle(c, noticeAt, showPi(c, a.id, triggerAt))
    }

    fun cancel(c: Context, id: Int) {
        c.getSystemService(AlarmManager::class.java).cancel(showPi(c, id, 0L))
        c.getSystemService(NotificationManager::class.java).cancel(NOTIF_BASE + id)
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, "Alarm akan berbunyi", NotificationManager.IMPORTANCE_DEFAULT)
        ch.description = "Pemberitahuan 1 jam sebelum alarm berbunyi"
        ch.setSound(null, null)
        ch.enableVibration(false)
        ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        nm.createNotificationChannel(ch)
    }

    fun show(c: Context, a: AlarmItem, triggerAt: Long, wrong: Boolean = false) {
        val nm = c.getSystemService(NotificationManager::class.java)
        ensureChannel(nm)
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        val t = Instant.ofEpochMilli(triggerAt).atZone(ZoneId.systemDefault())
        val hhmm = "%02d:%02d".format(t.hour, t.minute)
        val repeat = a.days != 0
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            c, 6,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            fl
        )
        // mode kode: PendingIntent harus MUTABLE supaya sistem bisa menyisipkan teks yang diketik di notifikasi
        val offFl = if (a.needCode) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT else fl
        val off = PendingIntent.getBroadcast(
            c, REQ_OFF + a.id,
            Intent(c, AlarmNoticeReceiver::class.java).setAction(ACTION_OFF)
                .putExtra(AlarmScheduler.EXTRA_ID, a.id).putExtra(EXTRA_AT, triggerAt),
            offFl
        )
        // kalau notifikasi digeser/dihapus, langsung dimunculkan lagi selama alarm belum dimatikan
        val del = PendingIntent.getBroadcast(
            c, REQ_DEL + a.id,
            Intent(c, AlarmNoticeReceiver::class.java).setAction(ACTION_SHOW)
                .putExtra(AlarmScheduler.EXTRA_ID, a.id).putExtra(EXTRA_AT, triggerAt),
            fl
        )
        val code = if (a.needCode) AlarmKey.codeFor(c, a.id, triggerAt) else ""
        val offLabel = if (repeat) "Matikan kali ini" else "Matikan"
        val codeText = (if (wrong) "Kode salah! " else "") + "Masukkan kode berikut! $code"
        val b = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Alarm akan berbunyi jam $hhmm")
            .setContentText(
                if (a.needCode) codeText
                else if (a.label.isBlank()) "Hitung mundur sampai alarm berbunyi" else a.label
            )
            .setWhen(triggerAt)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setDeleteIntent(del)
        if (a.needCode) {
            // tombol Matikan membuka kolom ketik + keyboard di notifikasi; harus mengetik kode yang tertulis
            b.setStyle(NotificationCompat.BigTextStyle().bigText(codeText))
            val ri = RemoteInput.Builder(KEY_CODE).setLabel("Ketik kode di sini").build()
            b.addAction(NotificationCompat.Action.Builder(0, offLabel, off).addRemoteInput(ri).build())
        } else {
            b.addAction(0, offLabel, off)
        }
        nm.notify(NOTIF_BASE + a.id, b.build())
    }
}

class AlarmNoticeReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1)
        val at = intent.getLongExtra(AlarmNotice.EXTRA_AT, 0L)
        val a = AlarmStore.get(ctx, id) ?: return
        when (intent.action) {
            AlarmNotice.ACTION_SHOW -> {
                if (a.enabled && at > System.currentTimeMillis() && at > a.skipUntil) AlarmNotice.show(ctx, a, at)
            }
            AlarmNotice.ACTION_OFF -> {
                if (a.needCode) {
                    // harus mengetik kode yang tertulis di notifikasi; salah/kosong -> notifikasi dimunculkan lagi
                    val typed = RemoteInput.getResultsFromIntent(intent)
                        ?.getCharSequence(AlarmNotice.KEY_CODE)?.toString() ?: ""
                    if (!AlarmKey.matches(typed, AlarmKey.codeFor(ctx, id, at))) {
                        AlarmNotice.show(ctx, a, at, wrong = typed.isNotBlank())
                        return
                    }
                }
                val hhmm = "%02d:%02d".format(a.hour, a.minute)
                if (a.days == 0) {
                    AlarmStore.save(ctx, a.copy(enabled = false))
                    AlarmScheduler.cancel(ctx, id) // sekalian hapus notifikasinya
                    Toast.makeText(ctx, "Alarm $hhmm dimatikan", Toast.LENGTH_SHORT).show()
                } else {
                    val s = a.copy(skipUntil = maxOf(a.skipUntil, at))
                    AlarmStore.save(ctx, s)
                    AlarmScheduler.schedule(ctx, s) // jadwalkan kemunculan berikutnya, notifikasi lama diganti
                    Toast.makeText(ctx, "Alarm $hhmm dilewati kali ini", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
