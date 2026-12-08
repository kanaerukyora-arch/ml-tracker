package com.mltracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * days = bitmask hari: bit0 = Senin ... bit6 = Minggu. 0 = sekali saja.
 * tone = "b0".."b13" (dering bawaan apk) atau "u:<uri>" (mp3 pilihan sendiri).
 */
data class AlarmItem(
    val id: Int,
    val hour: Int,
    val minute: Int,
    val days: Int = 0,
    val enabled: Boolean = true,
    val label: String = "",
    val tone: String = "b0",
    val toneName: String = "",
    val snooze: Int = 5,
    /** Kemunculan alarm berulang yang waktunya <= nilai ini (epoch ms) dilewati (dari tombol notifikasi). */
    val skipUntil: Long = 0L,
    /** true = alarm hanya bisa dimatikan dengan mengetik kode acak (lihat AlarmKey). */
    val needCode: Boolean = false
)

private fun AlarmItem.toJson(): JSONObject = JSONObject()
    .put("id", id).put("h", hour).put("m", minute).put("d", days)
    .put("on", enabled).put("label", label).put("tone", tone)
    .put("tn", toneName).put("sn", snooze).put("sk", skipUntil).put("kc", needCode)

private fun JSONObject.toAlarm() = AlarmItem(
    getInt("id"), getInt("h"), getInt("m"), optInt("d", 0), optBoolean("on", true),
    optString("label", ""), optString("tone", "b0"), optString("tn", ""), optInt("sn", 5), optLong("sk", 0L),
    optBoolean("kc", false)
)

object AlarmStore {
    private fun prefs(c: Context) = c.getSharedPreferences("alarms", Context.MODE_PRIVATE)

    fun all(c: Context): List<AlarmItem> = try {
        val arr = JSONArray(prefs(c).getString("list", "[]"))
        (0 until arr.length()).map { arr.getJSONObject(it).toAlarm() }
            .sortedWith(compareBy({ it.hour }, { it.minute }))
    } catch (e: Exception) {
        emptyList()
    }

    private fun write(c: Context, l: List<AlarmItem>) {
        val arr = JSONArray()
        l.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString("list", arr.toString()).commit()
    }

    /** id 0 = alarm tes (tidak disimpan di daftar). Pakai dering milik alarm aktif pertama. */
    const val TEST_ID = 0

    fun get(c: Context, id: Int): AlarmItem? {
        val l = all(c)
        if (id == TEST_ID) {
            val now = LocalTime.now()
            return AlarmItem(
                TEST_ID, now.hour, now.minute, label = "Tes alarm",
                tone = l.firstOrNull { it.enabled }?.tone ?: "b0",
                toneName = l.firstOrNull { it.enabled }?.toneName ?: "", snooze = 1,
                needCode = l.firstOrNull { it.enabled }?.needCode ?: false
            )
        }
        return l.firstOrNull { it.id == id }
    }

    fun save(c: Context, a: AlarmItem) {
        if (a.id == TEST_ID) return
        write(c, all(c).filter { it.id != a.id } + a)
    }

    fun delete(c: Context, id: Int) {
        write(c, all(c).filter { it.id != id })
    }

    fun nextId(c: Context): Int = (all(c).maxOfOrNull { it.id } ?: 0) + 1
}

/**
 * Kode acak untuk mematikan alarm mode "harus ketik": 4 karakter huruf besar/angka campur.
 * Huruf/angka yang mirip (I, L, O, 0, 1) dibuang supaya tidak salah baca.
 */
object AlarmKey {
    const val LENGTH = 4
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    /** Kode baru yang acak (dipakai saat alarm berbunyi). */
    fun generate(): String {
        val r = java.security.SecureRandom()
        return String(CharArray(LENGTH) { ALPHABET[r.nextInt(ALPHABET.length)] })
    }

    /**
     * Kode untuk notifikasi 1 jam sebelum alarm. Dihitung dari garam acak milik app + id alarm + waktu bunyi,
     * jadi acak dan beda tiap alarm, tapi bisa dihitung ulang persis sama saat kode diketik (tanpa disimpan).
     */
    fun codeFor(c: Context, id: Int, at: Long): String {
        val p = c.getSharedPreferences("alarm_key", Context.MODE_PRIVATE)
        var salt = p.getLong("salt", 0L)
        if (salt == 0L) {
            salt = java.security.SecureRandom().nextLong()
            p.edit().putLong("salt", salt).apply()
        }
        val r = java.util.Random(salt xor (id.toLong() * 1_000_003L) xor (at / 1000L))
        return String(CharArray(LENGTH) { ALPHABET[r.nextInt(ALPHABET.length)] })
    }

    fun matches(input: String, code: String) =
        code.isNotEmpty() && input.trim().equals(code, ignoreCase = true)
}

object AlarmScheduler {
    const val EXTRA_ID = "alarm_id"
    const val EXTRA_SNOOZE = "alarm_snooze"
    private const val SNOOZE_BASE = 100_000
    private val zone get() = ZoneId.systemDefault()

    fun nextTrigger(a: AlarmItem, from: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        // kemunculan yang dilewati lewat tombol notifikasi tidak dihitung
        val f = if (a.skipUntil > 0L) {
            val s = LocalDateTime.ofInstant(Instant.ofEpochMilli(a.skipUntil), zone)
            if (s.isAfter(from)) s else from
        } else from
        val base = f.toLocalDate().atTime(a.hour, a.minute)
        if (a.days == 0) return if (base.isAfter(f)) base else base.plusDays(1)
        for (i in 0..7) {
            val d = base.plusDays(i.toLong())
            val bit = 1 shl (d.dayOfWeek.value - 1)
            if ((a.days and bit) != 0 && d.isAfter(f)) return d
        }
        return base.plusDays(7)
    }

    private fun op(ctx: Context, code: Int, id: Int, snooze: Boolean): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java)
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_SNOOZE, snooze)
        return PendingIntent.getBroadcast(
            ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** setAlarmClock: tepat waktu, tembus Doze, tidak butuh izin exact alarm. */
    private fun setClock(ctx: Context, millis: Long, op: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(millis, show), op)
        } catch (e: SecurityException) {
        }
    }

    fun schedule(ctx: Context, a: AlarmItem): Long {
        val t = nextTrigger(a).atZone(zone).toInstant().toEpochMilli()
        setClock(ctx, t, op(ctx, a.id, a.id, false))
        AlarmNotice.plan(ctx, a, t) // notifikasi "alarm akan berbunyi" mulai 1 jam sebelumnya
        return t
    }

    /** Tes: bunyi 10 detik lagi. */
    fun scheduleTest(ctx: Context) {
        setClock(ctx, System.currentTimeMillis() + 10_000L, op(ctx, AlarmStore.TEST_ID, AlarmStore.TEST_ID, false))
    }

    fun snooze(ctx: Context, a: AlarmItem) {
        val t = System.currentTimeMillis() + a.snooze * 60_000L
        setClock(ctx, t, op(ctx, SNOOZE_BASE + a.id, a.id, true))
    }

    fun cancel(ctx: Context, id: Int) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(op(ctx, id, id, false))
        am.cancel(op(ctx, SNOOZE_BASE + id, id, true))
        AlarmNotice.cancel(ctx, id)
    }

    fun rescheduleAll(ctx: Context) {
        AlarmStore.all(ctx).filter { it.enabled }.forEach { schedule(ctx, it) }
    }

    fun untilText(millis: Long): String {
        val mins = ((millis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L) + 1
        val d = mins / 1440
        val h = (mins / 60) % 24
        val m = mins % 60
        val parts = buildList {
            if (d > 0) add("$d hari")
            if (h > 0) add("$h jam")
            if (m > 0) add("$m menit")
        }
        return "Alarm berbunyi dalam " + if (parts.isEmpty()) "kurang dari 1 menit" else parts.joinToString(" ")
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1)
        val snooze = intent.getBooleanExtra(AlarmScheduler.EXTRA_SNOOZE, false)
        val a = AlarmStore.get(ctx, id) ?: return
        AlarmNotice.cancel(ctx, id) // alarm sudah berbunyi, notifikasi pemberitahuan dihapus
        if (!snooze && id != AlarmStore.TEST_ID) {
            if (!a.enabled) return
            if (a.days == 0) AlarmStore.save(ctx, a.copy(enabled = false))
            else AlarmScheduler.schedule(ctx, a) // jadwalkan kemunculan berikutnya
        }
        ContextCompat.startForegroundService(
            ctx, Intent(ctx, AlarmService::class.java).putExtra(AlarmScheduler.EXTRA_ID, id)
        )
    }
}

/** Jadwal alarm hilang saat HP restart / app di-update / jam diganti, jadi dipasang ulang. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        AlarmScheduler.rescheduleAll(ctx)
        StreakReminder.schedule(ctx)
        Kuota.boot(ctx)
    }
}

/** Dering bawaan apk dibuat sendiri (tanpa file audio), disimpan sebagai WAV lalu diputar MediaPlayer. */
object AlarmSound {
    val names = listOf(
        "Digital Beep", "Sirene", "Bel Klasik", "Pulse Cepat", "Melodi Pagi",
        "Alarm Kebakaran (Keras)", "Sirene Polisi (Keras)", "Air Raid (Keras)",
        "Weker Palu (Keras)", "Klakson Darurat (Keras)", "Anti Tidur (Paling Berisik)",
        "Pecah Gendang (Bar-bar)", "Gempa Bumi (Bar-bar)", "Kiamat (Paling Bar-bar)",
        "Bangun Paksa (Ekstrem)", "Neraka Dunia (Ekstrem)"
    )
    private const val SR = 22050
    private var preview: MediaPlayer? = null

    private fun seg(f0: Double, f1: Double, ms: Int, amp: Double = 0.95): ShortArray {
        val n = SR * ms / 1000
        val out = ShortArray(n)
        var ph = 0.0
        val fade = minOf(n / 2, SR / 200)
        for (i in 0 until n) {
            ph += (f0 + (f1 - f0) * i / n) / SR
            val sq = if (ph % 1.0 < 0.5) 1.0 else -1.0
            val env = when {
                fade > 0 && i < fade -> i.toDouble() / fade
                fade > 0 && i > n - fade -> (n - i).toDouble() / fade
                else -> 1.0
            }
            out[i] = (sq * amp * env * 32767).toInt().toShort()
        }
        return out
    }

    /** Dua nada sekaligus yang sengaja dibuat sedikit sumbang (beating) supaya menusuk telinga. */
    private fun seg2(fa: Double, fb: Double, ms: Int, amp: Double = 0.95): ShortArray {
        val n = SR * ms / 1000
        val out = ShortArray(n)
        var pa = 0.0
        var pb = 0.0
        val fade = minOf(n / 2, SR / 200)
        for (i in 0 until n) {
            pa += fa / SR
            pb += fb / SR
            val sa = if (pa % 1.0 < 0.5) 1.0 else -1.0
            val sb = if (pb % 1.0 < 0.5) 1.0 else -1.0
            val env = when {
                fade > 0 && i < fade -> i.toDouble() / fade
                fade > 0 && i > n - fade -> (n - i).toDouble() / fade
                else -> 1.0
            }
            out[i] = (((sa + sb) / 2.0) * amp * env * 32767).toInt().toShort()
        }
        return out
    }

    private fun sil(ms: Int) = ShortArray(SR * ms / 1000)

    private fun cat(vararg p: ShortArray): ShortArray {
        val out = ShortArray(p.sumOf { it.size })
        var o = 0
        for (x in p) { x.copyInto(out, o); o += x.size }
        return out
    }

    private fun rep(n: Int, p: ShortArray) = cat(*Array(n) { p })

    private fun gen(i: Int): ShortArray = when (i) {
        0 -> cat(rep(4, cat(seg(1000.0, 1000.0, 120), sil(100))), sil(500))
        1 -> rep(2, cat(seg(600.0, 1400.0, 700), seg(1400.0, 600.0, 700)))
        2 -> cat(rep(10, cat(seg(880.0, 880.0, 60), seg(740.0, 740.0, 60))), sil(600))
        3 -> cat(rep(12, cat(seg(2200.0, 2200.0, 70), sil(50))), sil(400))
        4 -> cat(
            seg(523.0, 523.0, 180), seg(659.0, 659.0, 180), seg(784.0, 784.0, 180),
            seg(1047.0, 1047.0, 450), sil(450)
        )
        // Alarm kebakaran: 3 beep tajam ~3 kHz (frekuensi paling peka di telinga) + jeda
        5 -> cat(rep(3, cat(seg2(3000.0, 3150.0, 400), sil(200))), sil(800))
        // Sirene polisi: yelp cepat naik-turun
        6 -> cat(rep(10, seg(800.0, 1900.0, 200)), sil(200))
        // Air raid: raungan panjang dari rendah ke tinggi lalu turun lagi
        7 -> cat(seg(400.0, 1500.0, 1400), seg(1500.0, 1500.0, 300), seg(1500.0, 400.0, 1400), sil(200))
        // Weker palu: getar sangat cepat, kasar
        8 -> cat(rep(30, cat(seg(2000.0, 2000.0, 25), seg(2600.0, 2600.0, 25))), sil(250))
        // Klakson darurat: dua nada sumbang berat
        9 -> cat(rep(3, cat(seg2(520.0, 550.0, 500), sil(200))), sil(400))
        // Paling berisik: beep sumbang tinggi beruntun + yelp
        10 -> cat(
            rep(8, cat(seg2(2400.0, 3200.0, 80), sil(40))),
            rep(2, cat(seg(700.0, 2200.0, 250), seg(2200.0, 700.0, 250))),
            sil(150)
        )
        // Pecah gendang: dua nada sumbang tinggi ganti-gantian super cepat
        11 -> cat(rep(25, cat(seg2(1900.0, 2050.0, 40), seg2(2900.0, 3100.0, 40))), sil(100))
        // Gempa bumi: sapuan sangat lebar rendah-tinggi + rentetan beep 3 kHz
        12 -> cat(
            rep(4, cat(seg(300.0, 3000.0, 150), seg(3000.0, 300.0, 150))),
            rep(10, cat(seg2(3200.0, 3350.0, 50), sil(30))),
            sil(100)
        )
        // Kiamat: rendah sumbang vs tinggi sumbang bergantian, ditutup sapuan panjang
        13 -> cat(
            rep(6, cat(seg2(700.0, 740.0, 120), seg2(2600.0, 2750.0, 120))),
            seg(400.0, 3200.0, 500),
            sil(100)
        )
        // Bangun Paksa: dua nada sumbang tinggi ganti-ganti cepat nyaris tanpa jeda + sapuan lebar
        14 -> cat(
            rep(8, cat(seg2(2800.0, 2990.0, 90), seg2(3500.0, 3700.0, 90))),
            seg(500.0, 3600.0, 250), seg(3600.0, 500.0, 250),
            sil(40)
        )
        // Neraka Dunia: empat nada sumbang (rendah sampai tinggi) bergantian, sapuan super lebar, rentetan 3 kHz
        else -> cat(
            rep(4, cat(
                seg2(900.0, 960.0, 110), seg2(2400.0, 2570.0, 110),
                seg2(3300.0, 3520.0, 110), seg2(1500.0, 1610.0, 110)
            )),
            rep(2, cat(seg(300.0, 3800.0, 200), seg(3800.0, 300.0, 200))),
            rep(6, seg2(3100.0, 3290.0, 60)),
            sil(40)
        )
    }

    private fun writeWav(f: File, pcm: ShortArray) {
        val len = pcm.size * 2
        val bb = ByteBuffer.allocate(44 + len).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + len)
        bb.put("WAVE".toByteArray()); bb.put("fmt ".toByteArray())
        bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(SR); bb.putInt(SR * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(len)
        pcm.forEach { bb.putShort(it) }
        f.writeBytes(bb.array())
    }

    private fun builtinFile(ctx: Context, i: Int): File {
        val f = File(ctx.filesDir, "tone_v1_$i.wav")
        if (!f.exists() || f.length() < 100) writeWav(f, gen(i))
        return f
    }

    private fun attrs() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private fun builtinIndex(tone: String) =
        (tone.drop(1).toIntOrNull() ?: 0).coerceIn(0, names.lastIndex)

    /** Player yang sudah prepare + looping. Kalau mp3 gagal dibuka, jatuh ke dering bawaan #0. */
    fun create(ctx: Context, tone: String): MediaPlayer {
        fun make(custom: Boolean): MediaPlayer {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(attrs())
                if (custom) mp.setDataSource(ctx, Uri.parse(tone.substring(2)))
                else mp.setDataSource(builtinFile(ctx, builtinIndex(tone)).absolutePath)
                mp.isLooping = true
                mp.setVolume(1f, 1f)
                mp.prepare()
            } catch (e: Exception) {
                mp.release()
                throw e
            }
            return mp
        }
        if (tone.startsWith("u:")) {
            try { return make(true) } catch (e: Exception) { /* file hilang / izin dicabut */ }
        }
        return make(false) // dering bawaan
    }

    fun startPreview(ctx: Context, tone: String) {
        stopPreview()
        try {
            val t = if (tone.startsWith("u:")) tone else "b${builtinIndex(tone)}"
            preview = create(ctx, t).also { it.start() }
        } catch (e: Exception) {
            preview = null
        }
    }

    fun stopPreview() {
        try { preview?.stop() } catch (e: Exception) { }
        try { preview?.release() } catch (e: Exception) { }
        preview = null
    }
}
