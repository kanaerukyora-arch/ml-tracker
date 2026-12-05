package com.mltracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate

/**
 * Widget layar utama bertema sakura/bulan ungu.
 * Latar (res/drawable-nodpi/widget_bg.jpg) + angka dinamis digambar jadi satu gambar.
 * Jam beserta detik memakai TextClock di widget_layout.xml (berdetik sendiri, real-time).
 */
class StreakWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        push(context, appWidgetManager, appWidgetIds, Apps.ML)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        push(context, appWidgetManager, intArrayOf(appWidgetId), Apps.ML)
    }

    companion object {
        private const val W = 1000
        private const val H = 500
        // Semua koordinat di bawah memakai ukuran gambar referensi 1774x887, lalu diskala ke 1000x500.
        private const val K = 1000f / 1774f

        private const val LAVENDER = 0xFFF3EEFF.toInt()
        private const val SOFT = 0xFFC4B5FD.toInt()
        private const val GLOW = 0xFFA78BFA.toInt()
        private const val GREEN = 0xFF34D399.toInt()
        private const val AMBER = 0xFFFBBF24.toInt()
        private const val RED = 0xFFF87171.toInt()
        private const val GRAY = 0xFF9692AF.toInt()

        /** Segarkan semua widget yang terpasang (dipanggil dari app dan worker). */
        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ml = mgr.getAppWidgetIds(ComponentName(ctx, StreakWidget::class.java))
            if (ml.isNotEmpty()) push(ctx, mgr, ml, Apps.ML)
            val tt = mgr.getAppWidgetIds(ComponentName(ctx, TikTokWidget::class.java))
            if (tt.isNotEmpty()) push(ctx, mgr, tt, Apps.TT)
        }

        private class Out(val bmp: Bitmap, val badge: Bitmap?, val alive: Boolean)

        /**
         * Padding kotak widget supaya area gambar selalu rasio 2:1 (tidak gepeng/melar).
         * Sisa ruang jadi margin transparan. Jam & api bergerak ikut menyesuaikan karena satu kotak.
         */
        private fun boxPadding(ctx: Context, mgr: AppWidgetManager, id: Int): IntArray? {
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
            if (w / h > 2f) { padX = (w - 2f * h) / 2f; padY = 0f } else { padX = 0f; padY = (h - w / 2f) / 2f }
            return intArrayOf(padX.toInt(), padY.toInt(), padX.toInt(), padY.toInt())
        }

        internal fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray, app: PlayApp) {
            val out = try { render(ctx, app) } catch (e: Exception) { return }
            val bmp = out.bmp
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            for (id in ids) {
                val rv = RemoteViews(ctx.packageName, if (app.isMl) R.layout.widget_layout else R.layout.widget_layout_tt)
                rv.setImageViewBitmap(R.id.widget_img, bmp)
                rv.setViewVisibility(R.id.widget_flame, if (out.alive) View.VISIBLE else View.GONE)
                if (out.badge != null) {
                    rv.setViewVisibility(R.id.widget_badge, View.VISIBLE)
                    rv.setImageViewBitmap(R.id.widget_badge, out.badge)
                } else {
                    rv.setViewVisibility(R.id.widget_badge, View.GONE)
                }
                val pad = boxPadding(ctx, mgr, id)
                if (pad != null) rv.setViewPadding(R.id.widget_box, pad[0], pad[1], pad[2], pad[3])
                rv.setOnClickPendingIntent(R.id.widget_root, open)
                mgr.updateAppWidget(id, rv)
            }
        }

        private fun fit(s: String, size: Float, maxW: Float, face: Typeface): Float {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.typeface = face
            p.textSize = size
            val w = p.measureText(s)
            return if (w > maxW) size * maxW / w else size
        }

        private fun txt(
            cv: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface,
            align: Paint.Align = Paint.Align.LEFT, glow: Int = 0, glowR: Float = 0f, spacing: Float = 0f
        ) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.textSize = size
            p.color = color
            p.typeface = face
            p.textAlign = align
            if (spacing != 0f) p.letterSpacing = spacing
            if (glow != 0) p.setShadowLayer(glowR, 0f, 0f, glow)
            cv.drawText(s, x, y, p)
        }

        /** Lencana jumlah api: bitmap kecil terpisah yang ditaruh DI ATAS lapisan api bergerak. */
        private fun renderBadge(streak: Int, alive: Boolean, app: PlayApp): Bitmap {
            val sz = 144
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val c = sz / 2f
            val r = 42f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.FILL
            p.color = 0xEB140A32.toInt()
            cv.drawCircle(c, c, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 4f
            p.color = if (!alive) GRAY else if (app.isMl) 0xFFFFB020.toInt() else 0xFF38BDF8.toInt()
            if (alive) p.setShadowLayer(14f, 0f, 0f, if (app.isMl) 0xFFFF7A00.toInt() else 0xFF0EA5E9.toInt())
            cv.drawCircle(c, c, r, p)
            val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
            val num = "$streak"
            val ns = fit(num, 52f, 62f, black)
            txt(cv, num, c, c + ns * 0.35f, ns, if (alive) 0xFFFFFFFF.toInt() else 0xCCFFFFFF.toInt(), black, Paint.Align.CENTER)
            return bmp
        }

        private fun render(ctx: Context, app: PlayApp): Out {
            val today = LocalDate.now()
            val todayMs = Tracker.dayMillis(ctx, today, app)
            val weekMs = (0..6).sumOf { Tracker.dayMillis(ctx, monday(today).plusDays(it.toLong()), app) }
            val monthMs = (1..today.dayOfMonth).sumOf { Tracker.dayMillis(ctx, today.withDayOfMonth(it), app) }

            val goal = app.goalMs
            val logged = Cloud.mode(ctx) == "user"
            val localOk = todayMs >= goal
            // streak terakhir dari server; kalau hari ini baru mencapai target dan belum tersinkron, +1 sementara
            val streak = if (!logged) 0 else Cloud.cachedStreak(ctx, app) + (if (localOk && !Cloud.cachedTodayOk(ctx, app)) 1 else 0)
            val alive = logged && streak > 0
            val remain = ((goal - todayMs + 59_999L) / 60_000L).coerceAtLeast(1L)

            val opts = BitmapFactory.Options().apply { inScaled = false }
            val bg = BitmapFactory.decodeResource(ctx.resources, R.drawable.widget_bg, opts)
            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            cv.drawBitmap(bg, 0f, 0f, null)

            // api padam / belum login -> lambang api + mahkota dibuat abu-abu
            if (!alive) {
                val cx = 405f * K
                val cy = 245f * K
                val r = 225f * K
                val layer = cv.saveLayer(RectF(cx - r, cy - r, cx + r, cy + r), null)
                val cm = ColorMatrix()
                cm.setSaturation(0f)
                val dim = ColorMatrix()
                dim.setScale(0.7f, 0.7f, 0.78f, 1f)
                cm.postConcat(dim)
                val gp = Paint()
                gp.colorFilter = ColorMatrixColorFilter(cm)
                cv.drawBitmap(bg, 0f, 0f, gp)
                val mp = Paint(Paint.ANTI_ALIAS_FLAG)
                mp.shader = RadialGradient(
                    cx, cy, r, intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
                    floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP
                )
                mp.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                cv.drawCircle(cx, cy, r, mp)
                cv.restoreToCount(layer)
            }
            bg.recycle()

            cv.save()
            cv.scale(K, K)

            val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val black = Typeface.create("sans-serif-black", Typeface.NORMAL)

            // ===== Penanda aplikasi (di kanan tulisan "Hari Ini") =====
            val tagCol = if (app.isMl) 0xFFFFC46B.toInt() else 0xFF7DD3FC.toInt()
            val tag = app.label
            val tagSize = fit(tag, 40f, 330f, bold)
            txt(cv, tag, 1440f, 275f, tagSize, tagCol, bold, Paint.Align.RIGHT, tagCol, 10f, 0.08f)

            // ===== Hari ini (besar) =====
            val big = fmtShort(todayMs)
            val bigSize = fit(big, 150f, 590f, black)
            txt(cv, big, 815f, 438f, bigSize, LAVENDER, black, Paint.Align.LEFT, GLOW, bigSize * 0.16f)

            // ===== Minggu ini / Bulan ini =====
            val wk = fmtShort(weekMs)
            txt(cv, wk, 335f, 782f, fit(wk, 84f, 385f, black), LAVENDER, black, Paint.Align.LEFT, GLOW, 10f)
            val mo = fmtShort(monthMs)
            txt(cv, mo, 1125f, 782f, fit(mo, 84f, 420f, black), LAVENDER, black, Paint.Align.LEFT, GLOW, 10f)

            // ===== Chip status: AMAN / PERINGATAN =====
            val msg: String
            val col: Int
            val icon: Int // 0 tanpa ikon, 1 centang, 2 tanda seru
            if (!logged) {
                msg = "LOGIN BUAT API STREAK"; col = SOFT; icon = 0
            } else if (alive && localOk) {
                msg = "AMAN \u2022 $streak HARI"; col = GREEN; icon = 1
            } else if (alive) {
                msg = "PERINGATAN \u2022 KURANG $remain MENIT"; col = AMBER; icon = 2
            } else {
                msg = "PERINGATAN \u2022 API PADAM"; col = RED; icon = 2
            }
            val ts = fit(msg, 28f, 500f, bold)
            val mp = Paint(Paint.ANTI_ALIAS_FLAG)
            mp.typeface = bold
            mp.textSize = ts
            mp.letterSpacing = 0.05f
            val tw = mp.measureText(msg)
            val pad = if (icon == 0) 34f else 78f
            val cw = tw + pad + 34f
            val cx0 = 412f - cw / 2f
            val cy0 = 542f
            val cy1 = 588f
            val chip = RectF(cx0, cy0, cx0 + cw, cy1)
            val cp = Paint(Paint.ANTI_ALIAS_FLAG)
            cp.style = Paint.Style.FILL
            cp.color = (col and 0x00FFFFFF) or 0x40000000
            cv.drawRoundRect(chip, 23f, 23f, cp)
            cp.style = Paint.Style.STROKE
            cp.strokeWidth = 3f
            cp.color = col
            cp.setShadowLayer(12f, 0f, 0f, col)
            cv.drawRoundRect(chip, 23f, 23f, cp)
            cp.clearShadowLayer()
            val midY = (cy0 + cy1) / 2f
            if (icon != 0) {
                val ix = cx0 + 36f
                cp.strokeWidth = 3f
                cv.drawCircle(ix, midY, 14f, cp)
                if (icon == 1) {
                    val ck = Path()
                    ck.moveTo(ix - 7f, midY + 1f)
                    ck.lineTo(ix - 2f, midY + 6f)
                    ck.lineTo(ix + 8f, midY - 6f)
                    cp.strokeCap = Paint.Cap.ROUND
                    cp.strokeJoin = Paint.Join.ROUND
                    cv.drawPath(ck, cp)
                } else {
                    cp.style = Paint.Style.FILL
                    cv.drawRect(ix - 1.8f, midY - 8f, ix + 1.8f, midY + 2f, cp)
                    cv.drawCircle(ix, midY + 7f, 2.4f, cp)
                }
            }
            txt(
                cv, msg, cx0 + (if (icon == 0) 17f else 62f), midY + ts * 0.35f, ts, col, bold,
                Paint.Align.LEFT, 0, 0f, 0.05f
            )

            cv.restore()
            return Out(bmp, if (logged) renderBadge(streak, alive, app) else null, alive)
        }
    }
}

/** Widget TikTok: sama dengan widget ML tapi api biru dan angka TikTok (target 60 menit). */
class TikTokWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        StreakWidget.push(context, appWidgetManager, appWidgetIds, Apps.TT)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        StreakWidget.push(context, appWidgetManager, intArrayOf(appWidgetId), Apps.TT)
    }
}
