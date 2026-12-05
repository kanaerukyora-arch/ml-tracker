package com.mltracker

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Satu aplikasi yang dilacak. Data tiap aplikasi dipisah total:
 * - prefix  : awalan key SharedPreferences (ML kosong supaya data lama tetap kebaca)
 * - key     : nilai kolom `app` di Supabase ('ml' / 'tiktok')
 * - goalMs  : target harian supaya api streak nyala
 */
class PlayApp(
    val key: String,
    val name: String,        // nama pendek untuk tombol/switch
    val label: String,       // nama kapital untuk kartu streak
    val verb: String,        // kata kerja untuk teks ("Main ML", "Nonton TikTok")
    val goalMs: Long,
    val pkgs: Set<String>,
    val prefix: String,
    val accent: Color,       // warna utama aplikasi (api, tombol, label)
    val accentSoft: Color
) {
    val goalMin: Int get() = (goalMs / 60_000L).toInt()
    val isMl: Boolean get() = key == "ml"
}

object Apps {
    val ML = PlayApp(
        key = "ml", name = "Mobile Legends", label = "MOBILE LEGEND", verb = "Main ML",
        goalMs = 30 * 60_000L,
        pkgs = setOf("com.mobile.legends"),
        prefix = "",
        accent = Color(0xFFFF8A1F), accentSoft = Color(0xFFFFB020)
    )

    // TikTok global, TikTok versi Asia, dan TikTok Lite
    val TT = PlayApp(
        key = "tiktok", name = "TikTok", label = "TIKTOK", verb = "Nonton TikTok",
        goalMs = 60 * 60_000L,
        pkgs = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go"),
        prefix = "tt_",
        accent = Color(0xFF38BDF8), accentSoft = Color(0xFF7DD3FC)
    )

    val ALL = listOf(ML, TT)

    fun byKey(k: String): PlayApp = ALL.firstOrNull { it.key == k } ?: ML

    /** Ikon aplikasi dari package pertama yang terpasang di HP (null kalau belum ada). */
    fun icon(ctx: Context, app: PlayApp): Drawable? {
        for (p in app.pkgs) {
            try { return ctx.packageManager.getApplicationIcon(p) } catch (e: Exception) { }
        }
        return null
    }
}

/** Tombol pilih ML | TikTok. Dipakai di Statistik, Riwayat, dan Peringkat. */
@Composable
fun AppSwitch(sel: PlayApp, onSel: (PlayApp) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier.fillMaxWidth().clip(shape).background(CARD).border(1.dp, EDGE, shape).padding(4.dp)
    ) {
        Apps.ALL.forEach { a ->
            val on = a.key == sel.key
            Box(
                Modifier.weight(1f).clip(shape)
                    .background(if (on) a.accent.copy(alpha = 0.85f) else Color.Transparent)
                    .clickable { onSel(a) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    a.name, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                    color = if (on) Color.White else SOFT
                )
            }
        }
    }
}
