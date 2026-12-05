package com.mltracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.widget.RemoteViews
import java.time.LocalDate

/** Widget layar utama: api streak + jam main hari ini / minggu / bulan. Digambar sendiri jadi satu gambar. */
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
        private const val W = 720
        private const val H = 336
        private val SOFT_I = 0xFFC4B5FD.toInt()

        /** Panggil dari mana saja (app terbuka, worker) untuk menyegarkan semua widget yang terpasang. */
        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, StreakWidget::class.java))
            if (ids.isNotEmpty()) push(ctx, mgr, ids)
        }

        private fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val bmp = try { render(ctx) } catch (e: Exception) { return }
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            for (id in ids) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_layout)
                rv.setImageViewBitmap(R.id.widget_img, bmp)
                rv.setOnClickPendingIntent(R.id.widget_root, open)
                mgr.updateAppWidget(id, rv)
            }
        }

        private fun txt(
            cv: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface,
            align: Paint.Align = Paint.Align.LEFT, glow: Int = 0, spacing: Float = 0f
        ) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.textSize = size
            p.color = color
            p.typeface = face
            p.textAlign = align
            if (spacing != 0f) p.letterSpacing = spacing
            if (glow != 0) p.setShadowLayer(size * 0.35f, 0f, 0f, glow)
            cv.drawText(s, x, y, p)
        }

        private fun drawFlame(cv: Canvas, left: Float, top: Float, size: Float, alive: Boolean) {
            val u = size / 24f
            fun fx(x: Float) = left + x * u
            fun fy(y: Float) = top + y * u
            val outer = Path().apply {
                moveTo(fx(12f), fy(2f))
                cubicTo(fx(13f), fy(6.5f), fx(19f), fy(9.5f), fx(19f), fy(15.5f))
                cubicTo(fx(19f), fy(19.5f), fx(16f), fy(22f), fx(12f), fy(22f))
                cubicTo(fx(8f), fy(22f), fx(5f), fy(19.5f), fx(5f), fy(15.5f))
                cubicTo(fx(5f), fy(12.5f), fx(6.8f), fy(10.5f), fx(8f), fy(8.5f))
                cubicTo(fx(8.6f), fy(10.2f), fx(9.6f), fy(10.8f), fx(10.6f), fy(10.4f))
                cubicTo(fx(10f), fy(7.5f), fx(10.4f), fy(4.5f), fx(12f), fy(2f))
                close()
            }
            val inner = Path().apply {
                moveTo(fx(12f), fy(11f))
                cubicTo(fx(13f), fy(13.5f), fx(16f), fy(14.5f), fx(16f), fy(17.5f))
                cubicTo(fx(16f), fy(20f), fx(14f), fy(21.5f), fx(12f), fy(21.5f))
                cubicTo(fx(10f), fy(21.5f), fx(8f), fy(20f), fx(8f), fy(17.5f))
                cubicTo(fx(8f), fy(15.5f), fx(9.5f), fy(14.5f), fx(10f), fy(13f))
                cubicTo(fx(10.6f), fy(14f), fx(11.4f), fy(14.2f), fx(11.8f), fy(13.8f))
                cubicTo(fx(11.4f), fy(12.6f), fx(11.6f), fy(11.8f), fx(12f), fy(11f))
                close()
            }
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val c1 = if (alive) 0xFFFFB020.toInt() else 0xFF7C7898.toInt()
            val c2 = if (alive) 0xFFFF4500.toInt() else 0xFF55516F.toInt()
            p.shader = LinearGradient(0f, fy(2f), 0f, fy(22f), c1, c2, Shader.TileMode.CLAMP)
            if (alive) p.setShadowLayer(size * 0.2f, 0f, 0f, 0xCCFF7A00.toInt())
            cv.drawPath(outer, p)
            p.clearShadowLayer()
            val i1 = if (alive) 0xFFFFF176.toInt() else 0xFF9C98B6.toInt()
            val i2 = if (alive) 0xFFFFC107.toInt() else 0xFF7C7898.toInt()
            p.shader = LinearGradient(0f, fy(11f), 0f, fy(22f), i1, i2, Shader.TileMode.CLAMP)
            cv.drawPath(inner, p)
        }

        private fun render(ctx: Context): Bitmap {
            val today = LocalDate.now()
            val todayMs = Tracker.dayMillis(ctx, today)
            val weekMs = (0..6).sumOf { Tracker.dayMillis(ctx, monday(today).plusDays(it.toLong())) }
            val monthMs = (1..today.dayOfMonth).sumOf { Tracker.dayMillis(ctx, today.withDayOfMonth(it)) }
            val logged = Cloud.mode(ctx) == "user"
            val streak = if (logged) Cloud.cachedStreak(ctx) else 0
            val playing = Tracker.isPlayingNow(ctx)
            val alive = logged && streak > 0

            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val wf = W.toFloat()
            val hf = H.toFloat()
            val rect = RectF(0f, 0f, wf, hf)
            val radius = 48f
            cv.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })

            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            // latar gradasi ungu
            p.shader = LinearGradient(
                0f, 0f, wf, hf,
                intArrayOf(0xFF140A33.toInt(), 0xFF3B1783.toInt(), 0xFF6D3FD8.toInt()),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
            )
            cv.drawRect(rect, p)
            // cahaya hangat di belakang api / cahaya ungu di pojok
            p.shader = RadialGradient(
                130f, 170f, 260f,
                intArrayOf(if (alive) 0x66FF7A00 else 0x33A78BFA, 0x00000000), null, Shader.TileMode.CLAMP
            )
            cv.drawRect(rect, p)
            p.shader = RadialGradient(wf - 60f, 10f, 280f, intArrayOf(0x55C4B5FD, 0x00000000), null, Shader.TileMode.CLAMP)
            cv.drawRect(rect, p)
            // bintang kecil
            p.shader = null
            val stars = floatArrayOf(
                330f, 28f, 3f, 520f, 20f, 2f, 640f, 70f, 3f, 700f, 150f, 2f,
                250f, 310f, 2f, 420f, 322f, 3f, 600f, 318f, 2f, 40f, 40f, 2f, 60f, 300f, 3f
            )
            var i = 0
            while (i < stars.size) {
                p.color = 0x88FFFFFF.toInt()
                cv.drawCircle(stars[i], stars[i + 1], stars[i + 2], p)
                i += 3
            }
            // garis tepi
            p.style = Paint.Style.STROKE
            p.strokeWidth = 4f
            p.color = 0x66C4B5FD
            cv.drawRoundRect(RectF(2f, 2f, wf - 2f, hf - 2f), radius, radius, p)
            p.style = Paint.Style.FILL

            val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val black = Typeface.create("sans-serif-black", Typeface.NORMAL)

            // ===== kiri: api + streak =====
            drawFlame(cv, 45f, 22f, 150f, alive)
            val streakText = when {
                !logged -> "-"
                else -> "$streak"
            }
            txt(
                cv, streakText, 120f, 250f, 76f, if (alive) 0xFFFFFFFF.toInt() else 0xAAFFFFFF.toInt(),
                black, Paint.Align.CENTER, if (alive) 0xFFFF7A00.toInt() else 0
            )
            txt(
                cv, if (!logged) "BELUM LOGIN" else if (alive) "HARI API" else "API PADAM",
                120f, 282f, 20f, SOFT_I, bold, Paint.Align.CENTER, 0, 0.15f
            )
            if (alive) {
                val ok = todayMs >= StreakReminder.GOAL_MS
                val remain = ((StreakReminder.GOAL_MS - todayMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                txt(
                    cv, if (ok) "AMAN HARI INI" else "KURANG ${remain}M",
                    120f, 312f, 18f, if (ok) 0xFF34D399.toInt() else 0xFFFBBF24.toInt(),
                    bold, Paint.Align.CENTER, 0, 0.1f
                )
            }

            // ===== kanan: jam main =====
            val x0 = 280f
            txt(cv, "LEXIAA TIME", x0, 56f, 22f, SOFT_I, bold, Paint.Align.LEFT, 0, 0.3f)
            if (playing) {
                p.color = 0xFF34D399.toInt()
                p.setShadowLayer(14f, 0f, 0f, 0xFF34D399.toInt())
                cv.drawCircle(wf - 150f, 48f, 8f, p)
                p.clearShadowLayer()
                txt(cv, "Lagi main", wf - 132f, 55f, 20f, 0xFF34D399.toInt(), bold)
            }
            txt(cv, "HARI INI", x0, 108f, 22f, SOFT_I, bold, Paint.Align.LEFT, 0, 0.15f)
            txt(cv, fmtShort(todayMs), x0, 190f, 80f, 0xFFFFFFFF.toInt(), black, Paint.Align.LEFT, 0xFFA78BFA.toInt())

            p.color = 0x33FFFFFF
            cv.drawRect(x0, 212f, wf - 40f, 214f, p)

            txt(cv, "MINGGU INI", x0, 248f, 20f, SOFT_I, bold, Paint.Align.LEFT, 0, 0.12f)
            txt(cv, fmtShort(weekMs), x0, 292f, 38f, 0xFFFFFFFF.toInt(), black)
            txt(cv, "BULAN INI", 500f, 248f, 20f, SOFT_I, bold, Paint.Align.LEFT, 0, 0.12f)
            txt(cv, fmtShort(monthMs), 500f, 292f, 38f, 0xFFFFFFFF.toInt(), black)
            return bmp
        }
    }
}
