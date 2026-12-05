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
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate

/**
 * Widget Lexiaa Time bergaya panel kristal: jam real-time di atas, panel ML (kiri), panel TikTok (kanan).
 * Latar widget transparan, yang tampil cuma panelnya.
 *
 * Lapisan (lihat res/layout/widget_layout.xml):
 *  1. res/drawable-nodpi/widget_art.png : panel statis (tanpa angka / api / jam)
 *  2. widget_img                        : angka main + chip status, digambar di sini
 *  3. widget_flame_ml / widget_flame_tt : api bergerak (ViewFlipper)
 *  4. widget_badge_ml / widget_badge_tt : lencana jumlah hari api
 *  5. widget_clock                      : TextClock (berdetik sendiri, ikut jam HP)
 *
 * Semua koordinat memakai kanvas 1637 x 906 (sama dengan widget_layout.xml).
 */
class StreakWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        push(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        push(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    companion object {
        private const val CW = 1637f
        private const val CH = 906f
        private const val OW = 1000
        private const val OH = 553
        private const val K = 1000f / 1637f   // kanvas -> bitmap angka
        private const val DX = 815f           // jarak panel TikTok dari panel ML

        // posisi api (harus sama dengan widget_layout.xml)
        private const val FX = 65f
        private const val FY = 218f
        private const val FW = 400f
        private const val FH = 383f

        private const val LAVENDER = 0xFFF3EEFF.toInt()
        private const val ICE = 0xFFEAF6FF.toInt()
        private const val GLOW_ML = 0xFFA78BFA.toInt()
        private const val GLOW_TT = 0xFF38BDF8.toInt()
        private const val SOFT = 0xFFC4B5FD.toInt()
        private const val GREEN = 0xFF34D399.toInt()
        private const val AMBER = 0xFFFBBF24.toInt()
        private const val RED = 0xFFF87171.toInt()
        private const val GRAY = 0xFF9692AF.toInt()

        /** Segarkan semua widget yang terpasang (dipanggil dari app dan worker). */
        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, StreakWidget::class.java))
            if (ids.isNotEmpty()) push(ctx, mgr, ids)
        }

        private class PanelState(
            val app: PlayApp,
            val todayMs: Long,
            val weekMs: Long,
            val monthMs: Long,
            val logged: Boolean,
            val streak: Int,
            val alive: Boolean,
            val localOk: Boolean,
            val remain: Long
        )

        private class Out(val bmp: Bitmap, val ml: PanelState, val tt: PanelState, val bML: Bitmap?, val bTT: Bitmap?)

        private fun panelState(ctx: Context, app: PlayApp): PanelState {
            val today = LocalDate.now()
            val todayMs = Tracker.dayMillis(ctx, today, app)
            val weekMs = (0..6).sumOf { Tracker.dayMillis(ctx, monday(today).plusDays(it.toLong()), app) }
            val monthMs = (1..today.dayOfMonth).sumOf { Tracker.dayMillis(ctx, today.withDayOfMonth(it), app) }
            val goal = app.goalMs
            val logged = Cloud.mode(ctx) == "user"
            val localOk = todayMs >= goal
            // streak terakhir dari server; kalau hari ini baru mencapai target dan belum tersinkron, +1 sementara
            val streak = if (!logged) 0
            else Cloud.cachedStreak(ctx, app) + (if (localOk && !Cloud.cachedTodayOk(ctx, app)) 1 else 0)
            val remain = ((goal - todayMs + 59_999L) / 60_000L).coerceAtLeast(1L)
            return PanelState(app, todayMs, weekMs, monthMs, logged, streak, logged && streak > 0, localOk, remain)
        }

        /**
         * Padding kotak widget supaya area gambar selalu rasio CW:CH (tidak gepeng/melar).
         * Sisa ruang jadi margin transparan.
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
            val aspect = CW / CH
            val padX: Float
            val padY: Float
            if (w / h > aspect) { padX = (w - aspect * h) / 2f; padY = 0f } else { padX = 0f; padY = (h - w / aspect) / 2f }
            return intArrayOf(padX.toInt(), padY.toInt(), padX.toInt(), padY.toInt())
        }

        internal fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val out = try { render(ctx) } catch (e: Exception) { return }
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            for (id in ids) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_layout)
                rv.setImageViewBitmap(R.id.widget_img, out.bmp)

                rv.setViewVisibility(R.id.widget_flame_ml, if (out.ml.alive) View.VISIBLE else View.GONE)
                rv.setViewVisibility(R.id.widget_flame_tt, if (out.tt.alive) View.VISIBLE else View.GONE)

                if (out.bML != null) {
                    rv.setViewVisibility(R.id.widget_badge_ml, View.VISIBLE)
                    rv.setImageViewBitmap(R.id.widget_badge_ml, out.bML)
                } else rv.setViewVisibility(R.id.widget_badge_ml, View.GONE)
                if (out.bTT != null) {
                    rv.setViewVisibility(R.id.widget_badge_tt, View.VISIBLE)
                    rv.setImageViewBitmap(R.id.widget_badge_tt, out.bTT)
                } else rv.setViewVisibility(R.id.widget_badge_tt, View.GONE)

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

        /** Lencana jumlah hari api: bitmap kecil terpisah yang ditaruh DI ATAS api bergerak. */
        private fun renderBadge(streak: Int, alive: Boolean, app: PlayApp): Bitmap {
            val sz = 144
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val c = sz / 2f
            val r = 54f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.FILL
            p.color = 0xEB140A32.toInt()
            cv.drawCircle(c, c, r, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 4f
            p.color = if (!alive) GRAY else if (app.isMl) 0xFFFFB020.toInt() else 0xFF38BDF8.toInt()
            if (alive) p.setShadowLayer(11f, 0f, 0f, if (app.isMl) 0xFFFF7A00.toInt() else 0xFF0EA5E9.toInt())
            cv.drawCircle(c, c, r, p)
            val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
            val num = "$streak"
            val ns = fit(num, 64f, 78f, black)
            txt(cv, num, c, c + ns * 0.35f, ns, if (alive) 0xFFFFFFFF.toInt() else 0xCCFFFFFF.toInt(), black, Paint.Align.CENTER)
            return bmp
        }

        private fun render(ctx: Context): Out {
            val ml = panelState(ctx, Apps.ML)
            val tt = panelState(ctx, Apps.TT)
            val bmp = Bitmap.createBitmap(OW, OH, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            cv.scale(K, K)
            drawPanel(ctx, cv, ml, 0f)
            drawPanel(ctx, cv, tt, DX)
            return Out(
                bmp, ml, tt,
                if (ml.logged) renderBadge(ml.streak, ml.alive, Apps.ML) else null,
                if (tt.logged) renderBadge(tt.streak, tt.alive, Apps.TT) else null
            )
        }

        /** Gambar angka main + chip status satu panel. ox = geser horizontal (0 untuk ML, DX untuk TikTok). */
        private fun drawPanel(ctx: Context, cv: Canvas, s: PanelState, ox: Float) {
            val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
            val textCol = if (s.app.isMl) LAVENDER else ICE
            val glowCol = if (s.app.isMl) GLOW_ML else GLOW_TT

            // api padam / belum login -> api abu-abu diam (api bergerak disembunyikan)
            if (!s.alive) {
                val res = if (s.app.isMl) R.drawable.flame_00 else R.drawable.tflame_00
                val opts = BitmapFactory.Options().apply { inScaled = false }
                val fr = BitmapFactory.decodeResource(ctx.resources, res, opts)
                if (fr != null) {
                    val cm = ColorMatrix()
                    cm.setSaturation(0f)
                    val dim = ColorMatrix()
                    dim.setScale(0.7f, 0.7f, 0.78f, 1f)
                    cm.postConcat(dim)
                    val gp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    gp.colorFilter = ColorMatrixColorFilter(cm)
                    cv.drawBitmap(fr, null, RectF(FX + ox, FY, FX + ox + FW, FY + FH), gp)
                    fr.recycle()
                }
            }

            // ===== Angka: Hari Ini / Minggu Ini / Bulan Ini =====
            fun value(ms: Long, baseline: Float) {
                val t = fmtShort(ms)
                val size = fit(t, 62f, 215f, black)
                txt(cv, t, 543f + ox, baseline, size, textCol, black, Paint.Align.LEFT, glowCol, 8f)
            }
            value(s.todayMs, 378f)
            value(s.weekMs, 530f)
            value(s.monthMs, 680f)

            // ===== Chip status tepat di bawah api: AMAN / PERINGATAN (2 baris) =====
            val line1: String
            val line2: String?
            val col: Int
            val icon: Int // 0 tanpa ikon, 1 centang, 2 tanda seru
            if (!s.logged) {
                line1 = "LOGIN BUAT API STREAK"; line2 = null; col = SOFT; icon = 0
            } else if (s.alive && s.localOk) {
                line1 = "AMAN"; line2 = "${s.streak} hari api"; col = GREEN; icon = 1
            } else if (s.alive) {
                line1 = "PERINGATAN"; line2 = "Kurang ${s.remain} menit"; col = AMBER; icon = 2
            } else {
                line1 = "PERINGATAN"; line2 = "Api padam"; col = RED; icon = 2
            }
            // lebar chip = lebar kotak api, tengahnya sejajar dengan api
            val cw = 360f
            val cx0 = (FX + FW / 2f) + ox - cw / 2f
            val cy0 = 812f
            val cy1 = 896f
            val chip = RectF(cx0, cy0, cx0 + cw, cy1)
            val cp = Paint(Paint.ANTI_ALIAS_FLAG)
            cp.style = Paint.Style.FILL
            cp.color = 0xD0120A2E.toInt()            // dasar gelap supaya kebaca di atas wallpaper apa pun
            cv.drawRoundRect(chip, 38f, 38f, cp)
            cp.color = (col and 0x00FFFFFF) or 0x30000000
            cv.drawRoundRect(chip, 38f, 38f, cp)
            cp.style = Paint.Style.STROKE
            cp.strokeWidth = 4f
            cp.color = col
            cp.setShadowLayer(12f, 0f, 0f, col)
            cv.drawRoundRect(chip, 38f, 38f, cp)
            cp.clearShadowLayer()
            val midY = (cy0 + cy1) / 2f
            if (icon != 0) {
                val ix = cx0 + 48f
                cp.strokeWidth = 4f
                cv.drawCircle(ix, midY, 20f, cp)
                if (icon == 1) {
                    val ck = Path()
                    ck.moveTo(ix - 10f, midY + 1f)
                    ck.lineTo(ix - 3f, midY + 8f)
                    ck.lineTo(ix + 11f, midY - 8f)
                    cp.strokeCap = Paint.Cap.ROUND
                    cp.strokeJoin = Paint.Join.ROUND
                    cv.drawPath(ck, cp)
                } else {
                    cp.style = Paint.Style.FILL
                    cv.drawRect(ix - 2.4f, midY - 11f, ix + 2.4f, midY + 3f, cp)
                    cv.drawCircle(ix, midY + 10f, 3.2f, cp)
                }
            }
            if (line2 == null) {
                val ts = fit(line1, 34f, cw - 50f, bold)
                txt(cv, line1, cx0 + cw / 2f, midY + ts * 0.35f, ts, col, bold, Paint.Align.CENTER, 0, 0f, 0.04f)
            } else {
                val tx = cx0 + 92f
                val room = cw - 92f - 24f
                val t1 = fit(line1, 38f, room, bold)
                val t2 = fit(line2, 30f, room, bold)
                txt(cv, line1, tx, cy0 + 38f, t1, col, bold, Paint.Align.LEFT, 0, 0f, 0.06f)
                txt(cv, line2, tx, cy0 + 72f, t2, 0xFFF3EEFF.toInt(), bold, Paint.Align.LEFT)
            }
        }
    }
}
