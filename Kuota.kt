package com.mltracker

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.TrafficStats
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/*
 * ===== Lexiaa Kuota =====
 * - Sisa kuota diambil LANGSUNG dari balasan USSD XL (default *808#), bukan hitungan sendiri.
 * - Dicek berkala (default 15 menit) oleh KuotaMonitorService + KuotaWorker (cadangan).
 * - Pemakaian per menit / jam / hari diukur dari TrafficStats (data seluler saja).
 * - Kalau sisa kuota <= batas (default 500 MB): layar peringatan ala alarm + dering.
 */

// ---------------------------------------------------------------- format

fun kuotaFmtMb(mb: Double): String =
    if (mb >= 1024) "%.2f GB".format(Locale.US, mb / 1024).replace('.', ',')
    else "%.0f MB".format(Locale.US, mb)

fun kuotaFmtBytes(b: Long): String = when {
    b < 1024L -> "$b B"
    b < 1024L * 1024 -> "%.1f KB".format(Locale.US, b / 1024.0)
    b < 1024L * 1024 * 1024 -> "%.1f MB".format(Locale.US, b / 1048576.0)
    else -> "%.2f GB".format(Locale.US, b / 1073741824.0)
}

fun kuotaAlertText(mb: Double): String =
    if (mb >= 0) "Kuota lu cuma tersisa ${kuotaFmtMb(mb)}! Cepet isi kuota lu sebelum habis!"
    else "Kuota lu hampir habis! Cepet isi kuota lu sebelum habis!"

// ---------------------------------------------------------------- penyimpanan

data class KuotaResult(val ok: Boolean, val remainMb: Double, val raw: String, val error: String)

object KuotaStore {
    private fun p(ctx: Context) = ctx.getSharedPreferences("kuota_v1", Context.MODE_PRIVATE)

    fun code(ctx: Context): String = p(ctx).getString("code", "*808#") ?: "*808#"
    fun setCode(ctx: Context, v: String) = p(ctx).edit().putString("code", v).apply()

    /** Balasan lanjutan (dipisah koma) kalau *808# berupa menu, misal "1,2". Kosong = tidak ada. */
    /** Kode USSD tambahan (opsional). Pisahkan antar-kode dengan | atau baris baru; langkah menu dipisah koma: *808#,5,1 */
    fun extra(ctx: Context): String = p(ctx).getString("extra", "") ?: ""
    fun setExtra(ctx: Context, v: String) = p(ctx).edit().putString("extra", v).apply()

    fun steps(ctx: Context): String = p(ctx).getString("steps", "") ?: ""
    fun setSteps(ctx: Context, v: String) = p(ctx).edit().putString("steps", v).apply()

    /** Kata kunci (dipisah koma): hanya baris balasan yang memuat kata ini yang dihitung. Kosong = semua baris. */
    fun filter(ctx: Context): String = p(ctx).getString("filter", "") ?: ""
    fun setFilter(ctx: Context, v: String) = p(ctx).edit().putString("filter", v).apply()

    /** Area XL kita (1-4), 0 = abaikan semua kuota "di AreaN" (default). Kuota area hanya dihitung kalau N sama dengan area ini. */
    fun area(ctx: Context): Int = p(ctx).getInt("area", 0).coerceIn(0, 4)
    fun setArea(ctx: Context, v: Int) = p(ctx).edit().putInt("area", v).apply()

    fun auto(ctx: Context): Boolean = p(ctx).getBoolean("auto", true)
    fun setAuto(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("auto", v).apply()

    fun intervalMin(ctx: Context): Int = p(ctx).getInt("interval", 15).coerceAtLeast(5)
    fun setIntervalMin(ctx: Context, v: Int) = p(ctx).edit().putInt("interval", v).apply()

    fun thresholdMb(ctx: Context): Int = p(ctx).getInt("threshold", 500)
    fun setThresholdMb(ctx: Context, v: Int) = p(ctx).edit().putInt("threshold", v).apply()

    fun tone(ctx: Context): String = p(ctx).getString("tone", "b1") ?: "b1"
    fun toneName(ctx: Context): String = p(ctx).getString("tone_name", "") ?: ""
    fun setTone(ctx: Context, tone: String, name: String) =
        p(ctx).edit().putString("tone", tone).putString("tone_name", name).apply()

    fun remainMb(ctx: Context): Double = p(ctx).getFloat("remain", -1f).toDouble()
    fun lastOkTs(ctx: Context): Long = p(ctx).getLong("ok_ts", 0L)
    fun lastTry(ctx: Context): Long = p(ctx).getLong("try_ts", 0L)
    fun markTry(ctx: Context) = p(ctx).edit().putLong("try_ts", System.currentTimeMillis()).apply()
    fun lastRaw(ctx: Context): String = p(ctx).getString("raw", "") ?: ""
    fun lastError(ctx: Context): String = p(ctx).getString("err", "") ?: ""

    fun alerted(ctx: Context): Boolean = p(ctx).getBoolean("alerted", false)
    fun setAlerted(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("alerted", v).apply()

    fun saveOk(ctx: Context, mb: Double, raw: String) {
        val now = System.currentTimeMillis()
        try { KuotaWidgetPrefs.observe(ctx, mb) } catch (e: Exception) { }
        p(ctx).edit().putFloat("remain", mb.toFloat()).putLong("ok_ts", now)
            .putString("raw", raw).putString("err", "").apply()
        val arr = try { JSONArray(p(ctx).getString("hist", "[]")) } catch (e: Exception) { JSONArray() }
        arr.put(JSONArray().put(now).put(mb))
        val out = JSONArray()
        for (i in maxOf(0, arr.length() - 30) until arr.length()) out.put(arr.get(i))
        p(ctx).edit().putString("hist", out.toString()).apply()
    }

    fun saveFail(ctx: Context, err: String, raw: String) {
        p(ctx).edit().putString("err", err).apply()
        if (raw.isNotEmpty()) p(ctx).edit().putString("raw", raw).apply()
    }

    /** Riwayat pemeriksaan (terbaru di depan): pasangan (waktu, sisa MB). */
    fun history(ctx: Context): List<Pair<Long, Double>> {
        val arr = try { JSONArray(p(ctx).getString("hist", "[]")) } catch (e: Exception) { return emptyList() }
        val out = ArrayList<Pair<Long, Double>>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONArray(i) ?: continue
            out.add(a.optLong(0) to a.optDouble(1))
        }
        return out.reversed()
    }
}

// ---------------------------------------------------------------- parser balasan XL

object KuotaParser {
    private val QTY = Regex("""(?<![A-Za-z0-9])(\d[\d.,]*)\s*(TB|GB|MB|KB)(?![A-Za-z])""", RegexOption.IGNORE_CASE)

    fun toMb(num: String, unit: String): Double? {
        var s = num.trim().trimEnd('.', ',')
        val u = unit.uppercase()
        val dot = s.lastIndexOf('.')
        val com = s.lastIndexOf(',')
        s = when {
            dot >= 0 && com >= 0 -> if (com > dot) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            com >= 0 -> if (s.count { it == ',' } == 1) s.replace(',', '.') else s.replace(",", "")
            dot >= 0 -> {
                val parts = s.split('.')
                val thousand = parts.size > 2 || (parts.size == 2 && parts[1].length == 3 && u != "GB" && u != "TB")
                if (thousand) s.replace(".", "") else s
            }
            else -> s
        }
        val v = s.toDoubleOrNull() ?: return null
        return when (u) {
            "TB" -> v * 1024.0 * 1024.0
            "GB" -> v * 1024.0
            "KB" -> v / 1024.0
            else -> v
        }
    }

    private val AREA = Regex("""^\s*(?:di|pada|untuk)?\s*area\s*(\d)""", RegexOption.IGNORE_CASE)

    /** Satu potongan kuota dalam balasan: jumlah (MB), label teks setelahnya, dan area (null = kuota umum). */
    data class Item(val mb: Double, val label: String, val area: Int?, val counted: Boolean)

    private fun lineItems(line: String, myArea: Int): List<Item> {
        val low = line.lowercase()
        val from = low.indexOf("sisa").let { if (it >= 0) it else 0 }
        val ms = QTY.findAll(line, from).toList()
        val items = ArrayList<Item>()
        for ((i, m) in ms.withIndex()) {
            val mb = toMb(m.groupValues[1], m.groupValues[2]) ?: continue
            val end = m.range.last + 1
            val next = if (i + 1 < ms.size) ms[i + 1].range.first else line.length
            val label = line.substring(end, next).trim().trim(',', '&', ' ')
            val area = AREA.find(line.substring(end).take(20))?.groupValues?.get(1)?.toIntOrNull()
            items.add(Item(mb, label, area, area == null || (myArea != 0 && area == myArea)))
        }
        // "sisa X dari Y": X saja, jangan ikut menjumlahkan total paket
        return if (low.contains(" dari ") && items.isNotEmpty()) listOf(items.first()) else items
    }

    private fun pickLines(text: String, keyword: String): List<String> {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val kw = keyword.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val use = if (kw.isEmpty()) lines else lines.filter { l -> kw.any { l.lowercase().contains(it) } }
        val total = if (kw.isEmpty()) use.firstOrNull { it.lowercase().contains("total") && QTY.containsMatchIn(it) } else null
        return if (total != null) listOf(total) else use
    }

    /** Pemisah antar-balasan USSD di teks mentah (balasan utama + balasan kode tambahan). */
    const val SEP = "\n\n=====\n\n"

    /**
     * Semua kuota di semua balasan, dengan tanda mana yang dihitung. Kuota yang persis sama (label + jumlah)
     * yang sudah muncul di balasan sebelumnya dilewati, supaya tidak terhitung dua kali kalau dua kode USSD
     * sama-sama menampilkannya.
     */
    fun items(text: String, keyword: String, myArea: Int): List<Item> {
        val out = ArrayList<Item>()
        val seen = HashSet<String>()
        for (part in text.split(SEP)) {
            val mine = pickLines(part, keyword).flatMap { lineItems(it, myArea) }
            val fresh = mine.filter { seen.add(it.label.lowercase() + "|" + it.mb + "|" + it.area) }
            out.addAll(fresh)
        }
        return out
    }

    /**
     * Jumlahkan sisa kuota dari balasan: semua kuota umum (Nasional, myRewards, dll) + kuota "di AreaN"
     * hanya kalau N = area kita. Kuota area lain tetap terbaca (lihat items) tapi tidak dijumlahkan.
     */
    fun parse(text: String, keyword: String, myArea: Int): Double? {
        val its = items(text, keyword, myArea)
        if (its.isEmpty()) return null
        return its.filter { it.counted }.sumOf { it.mb }
    }
}

// ---------------------------------------------------------------- USSD

object KuotaUssd {
    private val busy = AtomicBoolean(false)

    fun hasPerm(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    /** Pilih SIM XL kalau ketemu (butuh izin READ_PHONE_STATE), kalau tidak pakai SIM data bawaan. */
    @SuppressLint("MissingPermission")
    private fun telephony(ctx: Context): TelephonyManager {
        val base = ctx.getSystemService(TelephonyManager::class.java)
        try {
            if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
                val sm = ctx.getSystemService(SubscriptionManager::class.java)
                val list = sm.activeSubscriptionInfoList.orEmpty()
                val xl = list.firstOrNull {
                    (it.carrierName?.toString() ?: "").contains("xl", true) ||
                        (it.displayName?.toString() ?: "").contains("xl", true)
                }
                if (xl != null) return base.createForSubscriptionId(xl.subscriptionId)
            }
            val d = SubscriptionManager.getDefaultDataSubscriptionId()
            if (d != SubscriptionManager.INVALID_SUBSCRIPTION_ID) return base.createForSubscriptionId(d)
        } catch (e: Exception) { }
        return base
    }

    /** Kirim satu permintaan USSD dan tunggu balasan (maksimal 25 detik). Hasil: (teks, error). */
    @SuppressLint("MissingPermission")
    private fun send(tm: TelephonyManager, req: String): Pair<String?, String?> {
        val latch = CountDownLatch(1)
        var text: String? = null
        var err: String? = null
        val cb = object : TelephonyManager.UssdResponseCallback() {
            override fun onReceiveUssdResponse(telephonyManager: TelephonyManager, request: String, response: CharSequence) {
                text = response.toString()
                latch.countDown()
            }

            override fun onReceiveUssdResponseFailed(telephonyManager: TelephonyManager, request: String, failureCode: Int) {
                err = "XL menolak / gagal membalas USSD (kode $failureCode)"
                latch.countDown()
            }
        }
        try {
            tm.sendUssdRequest(req, cb, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) {
            return null to "Izin Telepon belum diberikan"
        } catch (e: Exception) {
            return null to "Gagal kirim USSD: ${e.message}"
        }
        if (!latch.await(25, TimeUnit.SECONDS)) return null to "XL tidak membalas (timeout 25 detik)"
        return text to err
    }

    private fun fail(ctx: Context, err: String, raw: String = ""): KuotaResult {
        KuotaStore.saveFail(ctx, err, raw)
        return KuotaResult(false, -1.0, raw, err)
    }

    /** Cek kuota sekarang (blocking, jangan dipanggil dari main thread). */
    fun check(ctx: Context): KuotaResult {
        val app = ctx.applicationContext
        if (!busy.compareAndSet(false, true)) return KuotaResult(false, -1.0, "", "Pemeriksaan lain masih berjalan")
        try {
            KuotaStore.markTry(app)
            if (!hasPerm(app)) return fail(app, "Izin Telepon belum diberikan")
            val code = KuotaStore.code(app).trim()
            if (code.isEmpty()) return fail(app, "Kode USSD kosong")
            val reqs = mutableListOf(code)
            KuotaStore.steps(app).split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { reqs.add(it) }
            val tm = telephony(app)
            var last = ""
            for ((i, r) in reqs.withIndex()) {
                if (i > 0) Thread.sleep(1500)
                val (t, e) = send(tm, r)
                if (t == null) return fail(app, e ?: "Tidak ada balasan dari XL", last)
                last = t
            }
            // kode USSD tambahan (paket lain yang tidak muncul di kode utama, mis. Emergency Quota / paket reguler)
            val replies = mutableListOf(last)
            val extras = KuotaStore.extra(app).split('|', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            for (ex in extras) {
                val seq = ex.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                var rep: String? = null
                var errMsg: String? = null
                for ((i, r) in seq.withIndex()) {
                    Thread.sleep(1500)
                    val (t, e) = send(tm, r)
                    if (t == null) { rep = null; errMsg = e; break }
                    rep = t
                }
                if (rep != null) replies.add(rep) else replies.add("[Kode tambahan $ex gagal: ${errMsg ?: "tidak ada balasan"}]")
            }
            last = replies.joinToString(KuotaParser.SEP)
            val mb = KuotaParser.parse(last, KuotaStore.filter(app), KuotaStore.area(app))
                ?: return fail(
                    app,
                    "Balasan XL tidak terbaca sebagai kuota. Lihat isi balasan di bawah, lalu atur 'Langkah lanjutan' atau 'Kata kunci'.",
                    last
                )
            KuotaStore.saveOk(app, mb, last)
            KuotaAlert.evaluate(app)
            try { LexiaaKuotaWidget.refreshAll(app) } catch (e: Exception) { }
            return KuotaResult(true, mb, last, "")
        } catch (e: Exception) {
            return fail(app, "Error: ${e.message}")
        } finally {
            busy.set(false)
        }
    }
}

// ---------------------------------------------------------------- pemicu peringatan

object KuotaAlert {
    /** Dipanggil setiap selesai cek: bunyikan peringatan sekali saat turun ke bawah batas, aktif lagi setelah isi kuota. */
    fun evaluate(ctx: Context) {
        val mb = KuotaStore.remainMb(ctx)
        if (mb < 0) return
        val th = KuotaStore.thresholdMb(ctx)
        if (mb <= th) {
            if (!KuotaStore.alerted(ctx)) {
                KuotaStore.setAlerted(ctx, true)
                fireSoon(ctx, false)
            }
        } else if (mb > th * 1.2 + 50) {
            KuotaStore.setAlerted(ctx, false) // kuota sudah diisi lagi
        }
    }

    /**
     * Bunyi 1 detik lagi lewat alarm sistem, supaya boleh memulai layanan dering walau app di latar belakang
     * (cara yang sama dengan alarm biasa).
     */
    fun fireSoon(ctx: Context, test: Boolean) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val pi = PendingIntent.getBroadcast(
            ctx, 7701, Intent(ctx, KuotaAlertReceiver::class.java).putExtra(KuotaAlertService.EXTRA_TEST, test), fl
        )
        val show = PendingIntent.getActivity(ctx, 7702, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        am.setAlarmClock(AlarmManager.AlarmClockInfo(System.currentTimeMillis() + 1000, show), pi)
    }
}

class KuotaAlertReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val i = Intent(ctx, KuotaAlertService::class.java)
            .putExtra(KuotaAlertService.EXTRA_TEST, intent.getBooleanExtra(KuotaAlertService.EXTRA_TEST, false))
        try { ContextCompat.startForegroundService(ctx, i) } catch (e: Exception) { }
    }
}

// ---------------------------------------------------------------- dering peringatan

class KuotaAlertService : Service() {
    companion object {
        const val ACTION_STOP = "com.mltracker.KUOTA_STOP"
        const val ACTION_DISMISSED = "com.mltracker.KUOTA_DISMISSED"
        const val EXTRA_TEST = "kuota_test"
        private const val CH = "kuota_alert"
        private const val NOTIF_ID = 7701
    }

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null
    private var oldVol = -1
    private var test = false
    private var ringing = false

    private val tick = object : Runnable {
        override fun run() {
            keepLoud()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            end()
            return START_NOT_STICKY
        }
        test = intent?.getBooleanExtra(EXTRA_TEST, false) ?: false
        begin()
        return START_NOT_STICKY
    }

    private fun message(): Pair<Double, String> {
        val mb = if (test) KuotaStore.thresholdMb(this).toDouble() else KuotaStore.remainMb(this)
        return mb to kuotaAlertText(mb)
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) {
            val ch = NotificationChannel(CH, "Peringatan Kuota", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotif(): Notification {
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 11,
            Intent(this, KuotaAlertActivity::class.java).putExtra(EXTRA_TEST, test)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            fl
        )
        val stop = PendingIntent.getService(this, 12, Intent(this, KuotaAlertService::class.java).setAction(ACTION_STOP), fl)
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(if (test) "Peringatan Kuota (TES)" else "Kuota Hampir Habis!")
            .setContentText(message().second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message().second))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(0, "Baik, Otw", stop)
            .build()
    }

    private fun begin() {
        ensureChannel()
        // wajib segera dipanggil setelah startForegroundService
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (ringing) return
        ringing = true

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mltracker:kuota").apply { acquire(30 * 60 * 1000L) }

        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        oldVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
        try { am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0) } catch (e: SecurityException) { }

        try { player = AlarmSound.create(this, KuotaStore.tone(this)).also { it.start() } } catch (e: Exception) { }
        vibrate(true)
        handler.postDelayed(tick, 1000)
    }

    /** Tiap detik: volume alarm dipaksa maksimal dan dering dihidupkan lagi kalau sempat berhenti. */
    private fun keepLoud() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (am.getStreamVolume(AudioManager.STREAM_ALARM) < max) am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
        } catch (e: Exception) { }
        val playing = try { player?.isPlaying == true } catch (e: Exception) { false }
        if (!playing) {
            try { player?.release() } catch (e: Exception) { }
            player = try { AlarmSound.create(this, KuotaStore.tone(this)).also { it.start() } } catch (e: Exception) { null }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(on: Boolean) {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (!on) { v.cancel(); return }
        val aa = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 500), 0), aa)
    }

    private fun release() {
        handler.removeCallbacks(tick)
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        try { vibrate(false) } catch (e: Exception) { }
        if (oldVol >= 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0)
            } catch (e: Exception) { }
            oldVol = -1
        }
        try { if (wake?.isHeld == true) wake?.release() } catch (e: Exception) { }
        wake = null
        ringing = false
    }

    private fun end() {
        release()
        sendBroadcast(Intent(ACTION_DISMISSED).setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }
}

/** Layar peringatan penuh di atas lockscreen, mirip layar alarm. */
class KuotaAlertActivity : ComponentActivity() {
    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { finish() }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        ContextCompat.registerReceiver(
            this, dismissReceiver, IntentFilter(KuotaAlertService.ACTION_DISMISSED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        val test = intent.getBooleanExtra(KuotaAlertService.EXTRA_TEST, false)
        val mb = if (test) KuotaStore.thresholdMb(this).toDouble() else KuotaStore.remainMb(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFEF4444))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0720), contentColor = Color.White) {
                    BackHandler { } // layar peringatan tidak ditutup dengan tombol back
                    KuotaAlertScreen(mb = mb, test = test, onOk = {
                        startService(Intent(this, KuotaAlertService::class.java).setAction(KuotaAlertService.ACTION_STOP))
                        finish()
                    })
                }
            }
        }
    }

    override fun onDestroy() {
        try { unregisterReceiver(dismissReceiver) } catch (e: Exception) { }
        super.onDestroy()
    }
}

@androidx.compose.runtime.Composable
private fun KuotaAlertScreen(mb: Double, test: Boolean, onOk: () -> Unit) {
    val red = Color(0xFFF87171)
    Box(Modifier.fillMaxSize()) {
        Image(painterResource(R.drawable.bg_ungu), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x660B0720), Color(0xEE1A0508)))))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.weight(1f))
            Text(if (test) "PERINGATAN KUOTA (TES)" else "PERINGATAN KUOTA", fontSize = 14.sp, color = red, letterSpacing = 4.sp)
            Spacer(Modifier.height(12.dp))
            Text("⚠", fontSize = 72.sp, color = red)
            if (mb >= 0) Text(kuotaFmtMb(mb), fontSize = 56.sp, fontWeight = FontWeight.Bold, color = red)
            Spacer(Modifier.height(16.dp))
            Text(kuotaAlertText(mb), fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onOk,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444), contentColor = Color.White),
                modifier = Modifier.fillMaxWidth().height(68.dp)
            ) { Text("Baik, Otw", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ---------------------------------------------------------------- pemakaian data (per menit / jam / hari)

data class UsageSnap(
    val rate: Double, val thisMin: Long, val prevMin: Long,
    val lastHour: Long, val today: Long, val yesterday: Long, val week: Long
)

object KuotaUsage {
    private const val P = "kuota_usage_v1"
    private val FM: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmm")
    private val FD: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")

    private var data: JSONObject? = null
    private var lastTotal = -1L
    private var lastAt = 0L
    private var lastFlush = 0L
    private var rate = 0.0

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE)

    @Synchronized
    private fun load(ctx: Context): JSONObject {
        data?.let { return it }
        val p = prefs(ctx)
        val d = try { JSONObject(p.getString("u", "{}")) } catch (e: Exception) { JSONObject() }
        if (!d.has("m")) d.put("m", JSONObject())
        if (!d.has("d")) d.put("d", JSONObject())
        lastTotal = p.getLong("lt", -1L)
        lastAt = p.getLong("la", 0L)
        rate = p.getFloat("rate", 0f).toDouble()
        data = d
        return d
    }

    /** Ambil sampel byte seluler. Murah, aman dipanggil sering (tiap 5 dtk oleh service, tiap 3 dtk oleh layar). */
    @Synchronized
    fun sample(ctx: Context) {
        val d = load(ctx)
        val rx = TrafficStats.getMobileRxBytes()
        val tx = TrafficStats.getMobileTxBytes()
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) return
        val total = rx + tx
        val nowMs = System.currentTimeMillis()
        val delta = when {
            lastTotal < 0 -> 0L
            total >= lastTotal -> total - lastTotal
            else -> total // HP di-restart, counter mulai dari 0 lagi
        }
        val dt = nowMs - lastAt
        rate = if (lastAt > 0 && dt > 0 && dt <= 60_000) delta * 1000.0 / dt else 0.0
        if (delta > 0) {
            val now = LocalDateTime.now()
            val m = d.getJSONObject("m")
            val dd = d.getJSONObject("d")
            val dk = now.format(FD)
            dd.put(dk, dd.optLong(dk, 0L) + delta)
            // celah > 90 dtk (service sempat mati): masuk total harian saja, tidak dipaksa ke satu menit
            if (lastAt > 0 && dt <= 90_000) {
                val mk = now.format(FM)
                m.put(mk, m.optLong(mk, 0L) + delta)
            }
        }
        lastTotal = total
        lastAt = nowMs
        if (nowMs - lastFlush > 20_000) flush(ctx, d)
    }

    private fun prune(d: JSONObject) {
        val now = LocalDateTime.now()
        val mc = now.minusHours(3).format(FM)
        val dc = now.minusDays(40).format(FD)
        fun cut(o: JSONObject, limit: String) {
            val dead = ArrayList<String>()
            val ks = o.keys()
            while (ks.hasNext()) { val k = ks.next(); if (k < limit) dead.add(k) }
            dead.forEach { o.remove(it) }
        }
        cut(d.getJSONObject("m"), mc)
        cut(d.getJSONObject("d"), dc)
    }

    private fun flush(ctx: Context, d: JSONObject) {
        prune(d)
        prefs(ctx).edit().putString("u", d.toString()).putLong("lt", lastTotal)
            .putLong("la", lastAt).putFloat("rate", rate.toFloat()).apply()
        lastFlush = System.currentTimeMillis()
    }

    @Synchronized
    fun flushNow(ctx: Context) { flush(ctx, load(ctx)) }

    @Synchronized
    fun snapshot(ctx: Context): UsageSnap {
        val d = load(ctx)
        val m = d.getJSONObject("m")
        val dd = d.getJSONObject("d")
        val now = LocalDateTime.now()
        var hour = 0L
        for (i in 0 until 60) hour += m.optLong(now.minusMinutes(i.toLong()).format(FM), 0L)
        var week = 0L
        for (i in 0 until 7) week += dd.optLong(now.minusDays(i.toLong()).format(FD), 0L)
        return UsageSnap(
            rate, m.optLong(now.format(FM), 0L), m.optLong(now.minusMinutes(1).format(FM), 0L),
            hour, dd.optLong(now.format(FD), 0L), dd.optLong(now.minusDays(1).format(FD), 0L), week
        )
    }
}

// ---------------------------------------------------------------- pemantau di latar belakang

class KuotaMonitorService : Service() {
    companion object {
        private const val CH = "kuota_monitor"
        private const val NOTIF_ID = 7710

        fun start(ctx: Context) {
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, KuotaMonitorService::class.java)) } catch (e: Exception) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastText = ""

    private val tick = object : Runnable {
        override fun run() {
            try { KuotaUsage.sample(this@KuotaMonitorService) } catch (e: Exception) { }
            try { LexiaaKuotaWidget.refreshAll(this@KuotaMonitorService) } catch (e: Exception) { }
            try { maybeCheck() } catch (e: Exception) { }
            try { refreshNotif() } catch (e: Exception) { }
            handler.postDelayed(this, 5000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun statusText(): String {
        val mb = KuotaStore.remainMb(this)
        if (mb < 0) return "Memantau pemakaian data"
        val t = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(KuotaStore.lastOkTs(this)))
        return "Sisa kuota XL: ${kuotaFmtMb(mb)} · dicek $t"
    }

    private fun buildNotif(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "Pantau Kuota", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 21, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Lexiaa Kuota")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private fun refreshNotif() {
        val t = statusText()
        if (t == lastText) return
        lastText = t
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotif(t))
    }

    private fun maybeCheck() {
        if (!KuotaStore.auto(this)) return
        val gap = KuotaStore.intervalMin(this) * 60_000L
        if (System.currentTimeMillis() - KuotaStore.lastTry(this) < gap) return
        if (!KuotaUssd.hasPerm(this)) return
        val app = applicationContext
        Thread { try { KuotaUssd.check(app) } catch (e: Exception) { } }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastText = statusText()
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotif(lastText), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        try { KuotaUsage.flushNow(this) } catch (e: Exception) { }
        super.onDestroy()
    }
}

/** Cadangan kalau service dimatikan sistem: tiap 15 menit hidupkan lagi service dan cek kuota kalau sudah waktunya. */
class KuotaWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        val c = applicationContext
        KuotaMonitorService.start(c)
        try {
            if (KuotaStore.auto(c) && KuotaUssd.hasPerm(c)) {
                val gap = (KuotaStore.intervalMin(c) - 1).coerceAtLeast(4) * 60_000L
                if (System.currentTimeMillis() - KuotaStore.lastTry(c) >= gap) KuotaUssd.check(c)
            }
        } catch (e: Exception) { }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<KuotaWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("kuota_check", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** Dipanggil saat app dibuka dan saat HP menyala. */
object Kuota {
    fun boot(ctx: Context) {
        try { KuotaWorker.schedule(ctx) } catch (e: Exception) { }
        KuotaMonitorService.start(ctx)
    }
}
