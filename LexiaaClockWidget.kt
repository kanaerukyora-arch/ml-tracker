package com.mltracker

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Bundle
import android.widget.RemoteViews

/**
 * Widget jam "Lexiaa Widget": latar tema (WidgetThemes) + jam berdetik, tanggal, dan kota.
 * Jam & tanggal memakai TextClock, jadi berdetik sendiri tanpa app harus jalan.
 * Tema disimpan per widget (key "t<id>"), jadi beberapa widget bisa beda tema.
 *
 * Alur pasang dari app (LexiaaWidgetScreen): requestPin() menyimpan tema yang dipilih sebagai
 * "pending", lalu meminta launcher memasang widget. Begitu widget baru masuk dan onUpdate jalan,
 * widget tanpa tema mengambil tema pending itu.
 */
class LexiaaClockWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        push(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        push(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val e = prefs(context).edit()
        for (id in appWidgetIds) e.remove("t$id")
        e.apply()
    }

    companion object {
        private const val W = 640
        private const val H = 320
        private const val PENDING_MS = 10 * 60_000L

        private fun prefs(c: Context): SharedPreferences =
            c.getSharedPreferences("lexiaa_widget", Context.MODE_PRIVATE)

        /**
         * Minta launcher memasang widget dengan tema [t].
         * @return true kalau launcher mendukung pasang otomatis (user tinggal konfirmasi lalu atur posisi),
         *         false kalau tidak (user harus menambah manual dari menu Widget; tema tetap dipakai
         *         widget yang ditambahkan dalam 10 menit ke depan).
         */
        fun requestPin(ctx: Context, t: WTheme): Boolean {
            prefs(ctx).edit()
                .putString("pending", t.id)
                .putLong("pending_at", System.currentTimeMillis())
                .apply()
            val mgr = AppWidgetManager.getInstance(ctx)
            if (!mgr.isRequestPinAppWidgetSupported) return false
            return try {
                val cls = if (t.frames != null) LexiaaCharWidget::class.java else LexiaaClockWidget::class.java
                mgr.requestPinAppWidget(ComponentName(ctx, cls), null, null)
            } catch (e: Exception) {
                false
            }
        }

        private fun themeFor(ctx: Context, id: Int, charProvider: Boolean = false): WTheme {
            val p = prefs(ctx)
            var tid = p.getString("t$id", null)
            if (tid == null) {
                val pend = p.getString("pending", null)
                val fresh = pend != null && System.currentTimeMillis() - p.getLong("pending_at", 0L) < PENDING_MS
                val def = if (charProvider) WidgetThemes.available(ctx).firstOrNull { it.frames != null } else null
                tid = if (fresh) pend else (def ?: WidgetThemes.available(ctx).first()).id
                val e = p.edit().putString("t$id", tid)
                if (pend != null) e.remove("pending").remove("pending_at")
                e.apply()
            }
            return WidgetThemes.byId(ctx, tid)
        }

        /** Padding kotak widget supaya area gambar selalu rasio W:H (tidak gepeng/melar). */
        private fun boxPadding(ctx: Context, mgr: AppWidgetManager, id: Int, aspect: Float = W.toFloat() / H.toFloat()): IntArray? {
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

        private val CHAR_FRAME_IDS = intArrayOf(
            R.id.cwc_f0, R.id.cwc_f1, R.id.cwc_f2, R.id.cwc_f3, R.id.cwc_f4, R.id.cwc_f5
        )

        /** Widget tema karakter: 6 frame (ViewFlipper, fade halus) + jam/tanggal realtime (TextClock) + kota. */
        private fun pushChar(ctx: Context, mgr: AppWidgetManager, id: Int, t: WTheme, open: PendingIntent) {
            val layout = ctx.resources.getIdentifier("cwc_" + t.id, "layout", ctx.packageName)
            if (layout == 0) return
            val rv = RemoteViews(ctx.packageName, layout)
            for (i in CHAR_FRAME_IDS.indices) {
                val res = ctx.resources.getIdentifier(t.frames + "_" + i, "drawable", ctx.packageName)
                if (res != 0) rv.setImageViewResource(CHAR_FRAME_IDS[i], res)
            }
            rv.setTextViewText(R.id.cwc_city, WidgetCity.full())
            val aspect = t.aw.toFloat() / t.ah.coerceAtLeast(1).toFloat()
            boxPadding(ctx, mgr, id, aspect)?.let { p -> rv.setViewPadding(R.id.cw_box, p[0], p[1], p[2], p[3]) }
            rv.setOnClickPendingIntent(R.id.cw_root, open)
            mgr.updateAppWidget(id, rv)
        }

        internal fun push(ctx: Context, mgr: AppWidgetManager, ids: IntArray, charProvider: Boolean = false) {
            val open = PendingIntent.getActivity(
                ctx, 1, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val city = WidgetCity.name()
            for (id in ids) {
                val t = themeFor(ctx, id, charProvider)
                if (t.frames != null) { pushChar(ctx, mgr, id, t, open); continue }
                val bmp = try { WidgetArt.render(ctx, t, W, H) } catch (e: Exception) { continue }
                val rv = RemoteViews(ctx.packageName, R.layout.clock_widget_layout)
                rv.setImageViewBitmap(R.id.cw_img, bmp)

                // tema terang -> teks gelap, tema gelap -> teks terang
                val main = if (t.dark) 0xFF1A0F3D.toInt() else 0xFFFFFFFF.toInt()
                val sub = if (t.dark) 0xFF2E1A66.toInt() else 0xFFEDE4FF.toInt()
                val low = if (t.dark) 0xFF2E1A66.toInt() else 0xFFD8C8FF.toInt()
                rv.setTextColor(R.id.cw_time, main)
                rv.setTextColor(R.id.cw_date, sub)
                rv.setTextColor(R.id.cw_city, low)
                rv.setTextViewText(R.id.cw_city, city)
                rv.setTextViewCompoundDrawables(
                    R.id.cw_city, if (t.dark) R.drawable.cw_pin_dark else R.drawable.cw_pin_light, 0, 0, 0
                )

                boxPadding(ctx, mgr, id)?.let { p -> rv.setViewPadding(R.id.cw_box, p[0], p[1], p[2], p[3]) }
                rv.setOnClickPendingIntent(R.id.cw_root, open)
                mgr.updateAppWidget(id, rv)
            }
        }
    }
}

/**
 * Widget "Lexiaa Karakter": provider terpisah supaya ukuran awalnya lebih besar (4x3) agar teks di panel
 * terbaca. Isinya sama: tema karakter bergerak halus dengan jam, tanggal, dan lokasi realtime.
 */
class LexiaaCharWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        LexiaaClockWidget.push(context, appWidgetManager, appWidgetIds, true)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?
    ) {
        LexiaaClockWidget.push(context, appWidgetManager, intArrayOf(appWidgetId), true)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val e = context.getSharedPreferences("lexiaa_widget", Context.MODE_PRIVATE).edit()
        for (id in appWidgetIds) e.remove("t$id")
        e.apply()
    }
}
