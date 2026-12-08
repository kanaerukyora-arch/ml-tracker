package com.mltracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.PowerManager
import android.widget.RemoteViews
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * ===== Widget Kuota (Lexiaa Kuota Widget) =====
 * Isi widget sama seperti menu Lexiaa Kuota: kecepatan sekarang, menit ini, menit lalu, 1 jam terakhir,
 * hari ini, kemarin, 7 hari terakhir (dari KuotaUsage/TrafficStats) + jumlah sisa kuota XL (dari USSD).
 * Status: AMAN (hijau) kalau sisa kuota di atas batas, BAHAYA (merah) kalau sama dengan / di bawah batas.
 * Batas bahaya dipilih di menu Lexiaa Widget (200 MB, 500 MB, 1 GB, 2 GB), widget langsung ikut berubah.
 * Widget digambar sebagai gambar (Canvas) dan diperbarui tiap ~5 detik oleh KuotaMonitorService.
 */

object KuotaWidgetPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("kuota_widget_v1", Context.MODE_PRIVATE)

    /** Batas bahaya widget (MB). */
    fun threshold(ctx: Context): Int = p(ctx).getInt("th", 500)
    fun setThreshold(ctx: Context, v: Int) = p(ctx).edit().putInt("th", v).apply()

    /** Kuota "penuh" sebagai patokan persen: naik tiap kuota bertambah (isi kuota), tidak turun saat dipakai. */
    fun peak(ctx: Context): Double = p(ctx).getFloat("peak", -1f).toDouble()

    fun observe(ctx: Context, mb: Double) {
        val pr = p(ctx)
        val last = pr.getFloat("last", -1f).toDouble()
        var peak = pr.getFloat("peak", -1f).toDouble()
        if (peak < 0 || mb > peak || mb > last + 50) peak = mb
        pr.edit().putFloat("peak", peak.toFloat()).putFloat("last", mb.toFloat()).apply()
    }
}

object KuotaWidgetArt {
    private const val PURPLE = 0xFF8B5CF6.toInt()
    private const val PURPLE_L = 0xFFC4B5FD.toInt()
    private const val GREEN = 0xFF22C55E.toInt()
    private const val RED = 0xFFEF4444.toInt()
    private const val GREY = 0xFF9CA3AF.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    private fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = c }

    private fun stroke(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = c; strokeWidth = w
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private fun txt(c: Int, size: Float, bold: Boolean, italic: Boolean = true, center: Boolean = false) =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c; textSize = size
            typeface = Typeface.create(
                Typeface.SANS_SERIF,
                if (bold && italic) Typeface.BOLD_ITALIC else if (bold) Typeface.BOLD else if (italic) Typeface.ITALIC else Typeface.NORMAL
            )
            if (center) textAlign = Paint.Align.CENTER
        }

    private fun panel(c: Canvas, r: RectF, rad: Float, edge: Int) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(r.left, r.top, r.left, r.bottom, 0xFF261548.toInt(), 0xFF0F0A24.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(r, rad, rad, bg)
        c.drawRoundRect(r, rad, rad, stroke(edge, 3f))
    }

    private fun splitFmt(s: String): Pair<String, String> {
        val i = s.lastIndexOf(' ')
        return if (i < 0) s to "" else s.substring(0, i) to s.substring(i + 1)
    }

    /** Angka besar + satuan kecil, otomatis dikecilkan kalau melebihi maxW. */
    private fun valUnit(
        c: Canvas, value: String, unit: String, x: Float, y: Float,
        vs: Float, us: Float, maxW: Float, center: Boolean
    ) {
        val pv = txt(WHITE, vs, true)
        val pu = txt(PURPLE_L, us, true)
        val gap = 8f
        val total = pv.measureText(value) + gap + pu.measureText(unit)
        val k = if (total > maxW) maxW / total else 1f
        pv.textSize = vs * k
        pu.textSize = us * k
        val tw = pv.measureText(value) + gap * k + pu.measureText(unit)
        var px = if (center) x - tw / 2f else x
        c.drawText(value, px, y, pv)
        px += pv.measureText(value) + gap * k
        c.drawText(unit, px, y, pu)
    }

    private fun fitText(c: Canvas, s: String, x: Float, y: Float, size: Float, maxW: Float, p: Paint) {
        p.textSize = size
        val w = p.measureText(s)
        if (w > maxW) p.textSize = size * maxW / w
        c.drawText(s, x, y, p)
    }

    private fun calendar(c: Canvas, cx: Float, cy: Float, s: Float, st: Paint) {
        c.drawRoundRect(RectF(cx - s * 0.4f, cy - s * 0.34f, cx + s * 0.4f, cy + s * 0.42f), s * 0.08f, s * 0.08f, st)
        c.drawLine(cx - s * 0.4f, cy - s * 0.12f, cx + s * 0.4f, cy - s * 0.12f, st)
        c.drawLine(cx - s * 0.2f, cy - s * 0.46f, cx - s * 0.2f, cy - s * 0.26f, st)
        c.drawLine(cx + s * 0.2f, cy - s * 0.46f, cx + s * 0.2f, cy - s * 0.26f, st)
    }

    /** 0 stopwatch, 1 riwayat, 2 jam pasir, 3 kalender, 4 kalender+putar, 5 kalender 7, 6 database, 7 sinyal, 8 petir, 9 perisai, 10 peringatan */
    private fun icon(c: Canvas, kind: Int, cx: Float, cy: Float, s: Float, col: Int) {
        val st = stroke(col, s * 0.11f)
        val fl = fill(col)
        when (kind) {
            0 -> {
                c.drawCircle(cx, cy + s * 0.08f, s * 0.40f, st)
                c.drawLine(cx, cy - s * 0.32f, cx, cy - s * 0.48f, st)
                c.drawLine(cx - s * 0.12f, cy - s * 0.48f, cx + s * 0.12f, cy - s * 0.48f, st)
                c.drawLine(cx, cy + s * 0.08f, cx + s * 0.14f, cy - s * 0.10f, st)
            }
            1 -> {
                c.drawArc(RectF(cx - s * 0.4f, cy - s * 0.4f, cx + s * 0.4f, cy + s * 0.4f), -60f, 300f, false, st)
                c.drawLine(cx, cy, cx, cy - s * 0.2f, st)
                c.drawLine(cx, cy, cx + s * 0.15f, cy + s * 0.1f, st)
            }
            2 -> {
                val l = cx - s * 0.3f
                val r = cx + s * 0.3f
                val t = cy - s * 0.42f
                val b = cy + s * 0.42f
                c.drawLine(l - s * 0.06f, t, r + s * 0.06f, t, st)
                c.drawLine(l - s * 0.06f, b, r + s * 0.06f, b, st)
                val pth = Path()
                pth.moveTo(l, t); pth.lineTo(r, t); pth.lineTo(cx, cy); pth.close()
                pth.moveTo(cx, cy); pth.lineTo(r, b); pth.lineTo(l, b); pth.close()
                c.drawPath(pth, st)
            }
            3, 4, 5 -> {
                calendar(c, cx, cy, s, st)
                if (kind == 3) {
                    for (i in 0 until 3) for (j in 0 until 2)
                        c.drawCircle(cx - s * 0.2f + i * s * 0.2f, cy + s * 0.08f + j * s * 0.18f, s * 0.04f, fl)
                } else if (kind == 4) {
                    c.drawCircle(cx + s * 0.3f, cy + s * 0.34f, s * 0.17f, fill(0xFF150D2B.toInt()))
                    c.drawCircle(cx + s * 0.3f, cy + s * 0.34f, s * 0.13f, stroke(col, s * 0.07f))
                } else {
                    val p7 = txt(col, s * 0.42f, true, false, true)
                    c.drawText("7", cx, cy + s * 0.3f, p7)
                }
            }
            6 -> {
                for (i in 0 until 3) {
                    val y = cy - s * 0.26f + i * s * 0.26f
                    c.drawRoundRect(RectF(cx - s * 0.38f, y - s * 0.12f, cx + s * 0.38f, y + s * 0.12f), s * 0.12f, s * 0.12f, fl)
                    c.drawRoundRect(RectF(cx - s * 0.38f, y - s * 0.12f, cx + s * 0.38f, y + s * 0.12f), s * 0.12f, s * 0.12f, stroke(0xFF1B1038.toInt(), s * 0.04f))
                }
            }
            7 -> {
                for (i in 0 until 4) {
                    val left = cx - s * 0.42f + i * s * 0.22f
                    val top = cy + s * 0.4f - (s * 0.2f + s * 0.18f * i)
                    c.drawRoundRect(RectF(left, top, left + s * 0.15f, cy + s * 0.4f), s * 0.05f, s * 0.05f, fl)
                }
            }
            8 -> {
                val p = Path()
                p.moveTo(cx + s * 0.1f, cy - s * 0.5f)
                p.lineTo(cx - s * 0.25f, cy + s * 0.08f)
                p.lineTo(cx, cy + s * 0.08f)
                p.lineTo(cx - s * 0.1f, cy + s * 0.5f)
                p.lineTo(cx + s * 0.28f, cy - s * 0.1f)
                p.lineTo(cx + s * 0.02f, cy - s * 0.1f)
                p.close()
                c.drawPath(p, fl)
            }
            9 -> {
                val p = Path()
                p.moveTo(cx, cy - s * 0.5f)
                p.lineTo(cx + s * 0.4f, cy - s * 0.34f)
                p.lineTo(cx + s * 0.4f, cy + s * 0.05f)
                p.quadTo(cx + s * 0.4f, cy + s * 0.35f, cx, cy + s * 0.5f)
                p.quadTo(cx - s * 0.4f, cy + s * 0.35f, cx - s * 0.4f, cy + s * 0.05f)
                p.lineTo(cx - s * 0.4f, cy - s * 0.34f)
                p.close()
                c.drawPath(p, stroke(col, s * 0.1f))
                c.drawLine(cx - s * 0.16f, cy + s * 0.02f, cx - s * 0.04f, cy + s * 0.16f, stroke(col, s * 0.1f))
                c.drawLine(cx - s * 0.04f, cy + s * 0.16f, cx + s * 0.18f, cy - s * 0.12f, stroke(col, s * 0.1f))
            }
            10 -> {
                val p = Path()
                p.moveTo(cx, cy - s * 0.46f)
                p.lineTo(cx + s * 0.46f, cy + s * 0.38f)
                p.lineTo(cx - s * 0.46f, cy + s * 0.38f)
                p.close()
                c.drawPath(p, stroke(col, s * 0.1f))
                c.drawLine(cx, cy - s * 0.12f, cx, cy + s * 0.14f, stroke(col, s * 0.1f))
                c.drawCircle(cx, cy + s * 0.27f, s * 0.045f, fl)
            }
        }
    }

    private fun fmtLimit(th: Int): String =
        if (th >= 1000 && th % 1000 == 0) "${th / 1000}GB" else if (th >= 1024) kuotaFmtMb(th.toDouble()).replace(" ", "") else "${th}MB"

    /** Gambar widget (desain 1000x480, diskalakan ke w x h). */
    fun render(ctx: Context, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(w / 1000f, h / 480f)

        val u = KuotaUsage.snapshot(ctx)
        val mb = KuotaStore.remainMb(ctx)
        val th = KuotaWidgetPrefs.threshold(ctx)
        val known = mb >= 0
        val danger = known && mb <= th
        val accent = if (!known) GREY else if (danger) RED else GREEN
        val edge = if (danger) RED else PURPLE

        // ---- baris 1: judul + kecepatan
        panel(c, RectF(10f, 10f, 560f, 95f), 42f, PURPLE)
        icon(c, 7, 62f, 52f, 50f, PURPLE_L)
        c.drawLine(105f, 30f, 105f, 75f, stroke(PURPLE, 2f))
        c.drawText("Pemakaian Kuota", 128f, 66f, txt(WHITE, 38f, true))

        panel(c, RectF(575f, 10f, 990f, 95f), 42f, PURPLE)
        icon(c, 8, 622f, 52f, 46f, PURPLE_L)
        c.drawText("Kecepatan Sekarang", 662f, 40f, txt(PURPLE_L, 20f, false))
        val (rv, ru) = splitFmt(kuotaFmtBytes(u.rate.toLong()))
        valUnit(c, rv, "$ru/Detik", 662f, 79f, 34f, 20f, 310f, false)

        // ---- baris 2: 6 kotak pemakaian
        val tiles = listOf(
            Triple("Per Menit Ini", u.thisMin, 0),
            Triple("Menit Lalu", u.prevMin, 1),
            Triple("1 Jam Terakhir", u.lastHour, 2),
            Triple("Hari Ini", u.today, 3),
            Triple("Kemarin", u.yesterday, 4),
            Triple("7 Hari Terakhir", u.week, 5)
        )
        val tw = (980f - 5 * 10f) / 6f
        tiles.forEachIndexed { i, t ->
            val x = 10f + i * (tw + 10f)
            panel(c, RectF(x, 108f, x + tw, 258f), 30f, PURPLE)
            val cx = x + tw / 2f
            icon(c, t.third, cx, 150f, 44f, PURPLE_L)
            fitText(c, t.first, cx, 196f, 19f, tw - 12f, txt(WHITE, 19f, false, true, true))
            val (v, un) = splitFmt(kuotaFmtBytes(t.second))
            valUnit(c, v, un, cx, 238f, 32f, 20f, tw - 14f, true)
        }

        // ---- baris 3: jumlah kuota + bar persen
        panel(c, RectF(10f, 272f, 990f, 392f), 56f, edge)
        c.drawCircle(85f, 332f, 42f, stroke(edge, 4f))
        icon(c, 6, 85f, 332f, 50f, PURPLE_L)
        c.drawLine(140f, 292f, 140f, 372f, stroke(edge, 2f))
        c.drawText("Jumlah Kuota", 160f, 312f, txt(WHITE, 24f, false))
        if (known) {
            val (kv, ku) = splitFmt(kuotaFmtMb(mb))
            valUnit(c, kv, ku, 160f, 366f, 56f, 32f, 250f, false)
        } else {
            c.drawText("--", 160f, 366f, txt(WHITE, 56f, true))
        }
        c.drawLine(420f, 292f, 420f, 372f, stroke(edge, 2f))

        val peak = KuotaWidgetPrefs.peak(ctx)
        val pct = if (known && peak > 0) (mb / peak).coerceIn(0.0, 1.0) else 0.0
        val track = RectF(445f, 318f, 845f, 346f)
        c.drawRoundRect(track, 14f, 14f, fill(0xFF140C2C.toInt()))
        c.drawRoundRect(track, 14f, 14f, stroke(edge, 2f))
        if (known && pct > 0.0) {
            val fw = (394f * pct.toFloat()).coerceAtLeast(24f)
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    448f, 0f, 448f + fw, 0f,
                    if (danger) 0xFFB91C1C.toInt() else 0xFF6D28D9.toInt(),
                    if (danger) RED else PURPLE, Shader.TileMode.CLAMP
                )
            }
            c.drawRoundRect(RectF(448f, 321f, 448f + fw, 343f), 11f, 11f, barPaint)
        }
        val pill = RectF(865f, 310f, 970f, 354f)
        c.drawRoundRect(pill, 22f, 22f, fill(0xFF140C2C.toInt()))
        c.drawRoundRect(pill, 22f, 22f, stroke(edge, 2f))
        c.drawText(if (known) "${(pct * 100).toInt()}%" else "--%", 917f, 342f, txt(WHITE, 28f, true, true, true))

        // ---- baris 4: status AMAN / BAHAYA
        val banner = RectF(10f, 406f, 990f, 470f)
        val bgDark = if (!known) 0xFF1F2937.toInt() else if (danger) 0xFF2A0A0A.toInt() else 0xFF052E1A.toInt()
        val bgLight = if (!known) 0xFF374151.toInt() else if (danger) 0xFF4B1010.toInt() else 0xFF0B4A2B.toInt()
        val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(banner.left, 0f, banner.right, 0f, bgDark, bgLight, Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(banner, 32f, 32f, bp)
        c.drawRoundRect(banner, 32f, 32f, stroke(accent, 4f))
        icon(c, if (danger) 10 else 9, 62f, 438f, 44f, accent)
        c.drawLine(105f, 420f, 105f, 456f, stroke(accent, 2f))
        val title = if (!known) "BELUM DICEK" else if (danger) "BAHAYA!" else "AMAN!"
        val tp = txt(accent, 38f, true)
        c.drawText(title, 125f, 453f, tp)
        val sub = if (!known) "Menunggu balasan XL (buka Lexiaa Kuota > Cek sekarang)."
        else if (danger) "Kuota kamu di bawah ${fmtLimit(th)}! Segera isi kuota."
        else "Kuota kamu masih di atas ${fmtLimit(th)}."
        val sx = 125f + tp.measureText(title) + 26f
        fitText(c, sub, sx, 451f, 24f, 975f - sx, txt(WHITE, 24f, false, true))
        return bmp
    }
}

class LexiaaKuotaWidget : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        KuotaMonitorService.start(context)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        KuotaMonitorService.start(context)
        push(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        push(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    companion object {
        private const val W = 1000
        private const val H = 480

        /** Minta launcher memasang widget. true = launcher mendukung (user tinggal konfirmasi). */
        fun requestPin(ctx: Context): Boolean {
            val mgr = AppWidgetManager.getInstance(ctx)
            if (!mgr.isRequestPinAppWidgetSupported) return false
            return try {
                mgr.requestPinAppWidget(ComponentName(ctx, LexiaaKuotaWidget::class.java), null, null)
            } catch (e: Exception) {
                false
            }
        }

        /** Perbarui semua widget kuota yang terpasang (dilewati kalau layar mati, hemat baterai). */
        fun refreshAll(ctx: Context) {
            val app = ctx.applicationContext
            val mgr = AppWidgetManager.getInstance(app)
            val ids = mgr.getAppWidgetIds(ComponentName(app, LexiaaKuotaWidget::class.java))
            if (ids.isEmpty()) return
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isInteractive) return
            push(app, mgr, ids)
        }

        private fun boxPadding(ctx: Context, mgr: AppWidgetManager, id: Int): IntArray? {
            val aspect = W.toFloat() / H.toFloat()
            val o = mgr.getAppWidgetOptions(id) ?: return null
            val portrait = ctx.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val wDp = o.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
            val hDp = o.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            if (wDp <= 0 || hDp <= 0) return null
            val d = ctx.resources.displayMetrics.density
            val w = wDp * d
            val h = hDp * d
            val padX: Float
            val padY: Float
            if (w / h > aspect) { padX = (w - aspect * h) / 2f; padY = 0f } else { padX = 0f; padY = (h - w / aspect) / 2f }
            return intArrayOf(padX.toInt(), padY.toInt(), padX.toInt(), padY.toInt())
        }

        internal fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val open = PendingIntent.getActivity(
                ctx, 31, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val bmp = try { KuotaWidgetArt.render(ctx, W, H) } catch (e: Exception) { return }
            for (id in ids) {
                val rv = RemoteViews(ctx.packageName, R.layout.kuota_widget_layout)
                rv.setImageViewBitmap(R.id.kw_img, bmp)
                boxPadding(ctx, mgr, id)?.let { p -> rv.setViewPadding(R.id.kw_box, p[0], p[1], p[2], p[3]) }
                rv.setOnClickPendingIntent(R.id.kw_root, open)
                mgr.updateAppWidget(id, rv)
            }
        }
    }
}

// ---------------------------------------------------------------- kartu di menu Lexiaa Widget

@Composable
private fun KwChip(label: String, on: Boolean, onClick: () -> Unit) {
    val s = RoundedCornerShape(50)
    Box(
        Modifier.clip(s)
            .then(
                if (on) Modifier.background(Brush.horizontalGradient(listOf(Color(0xFF6D28D9), Color(0xFF8B5CF6))))
                else Modifier.background(CARD)
            )
            .border(1.dp, if (on) Color(0xFFC084FC) else EDGE, s)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp)
    ) { Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium) }
}

/** Kartu "Widget Kuota": pratinjau langsung, pilih batas bahaya, tombol pasang. */
@Composable
fun KuotaWidgetCard() {
    val ctx = LocalContext.current
    var th by remember { mutableIntStateOf(KuotaWidgetPrefs.threshold(ctx)) }
    var bmp by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(th) {
        while (true) {
            val b = withContext(Dispatchers.Default) {
                try { KuotaUsage.sample(ctx); KuotaWidgetArt.render(ctx, 1000, 480) } catch (e: Exception) { null }
            }
            if (b != null) bmp = b.asImageBitmap()
            delay(3000)
        }
    }

    Glass(Modifier.fillMaxWidth()) {
        Text("Widget Kuota", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(
            "Kecepatan, pemakaian per menit/jam/hari, dan sisa kuota XL real-time. Berubah jadi peringatan kalau sisa kuota di bawah batas.",
            fontSize = 12.sp, color = SOFT
        )
        bmp?.let {
            Image(
                it, null,
                Modifier.fillMaxWidth().aspectRatio(1000f / 480f).clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.FillBounds
            )
        }
        Text("Status BAHAYA kalau sisa kuota di bawah", color = SOFT, fontSize = 13.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(200, 500, 1000, 2000).forEach { mb ->
                KwChip(if (mb >= 1000) "${mb / 1000} GB" else "$mb MB", th == mb) {
                    th = mb
                    KuotaWidgetPrefs.setThreshold(ctx, mb)
                    try { LexiaaKuotaWidget.refreshAll(ctx) } catch (e: Exception) { }
                }
            }
        }
        Button(
            onClick = {
                val ok = LexiaaKuotaWidget.requestPin(ctx)
                val msg = if (ok) "Konfirmasi di layar, lalu atur posisi widget di beranda."
                else "HP ini tidak mendukung pasang otomatis. Tekan lama layar utama > Widget > Lexiaa Kuota."
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Pasang Widget Kuota") }
    }
}
