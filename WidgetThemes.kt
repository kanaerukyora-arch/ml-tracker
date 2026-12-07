package com.mltracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Locale
import java.util.Random
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Satu tema widget.
 * - paint : tema vektor, digambar lewat kode (tanpa file gambar).
 * - image : tema bergambar. Isinya NAMA file drawable tanpa ekstensi, mis. "wt_anime_sakura".
 *           Taruh file wt_anime_sakura.jpg di root repo -> tema otomatis muncul. Kalau file-nya
 *           belum ada, tema itu disembunyikan.
 * - dark  : true kalau gambarnya terang, supaya teks jam jadi gelap.
 * - frames: tema KARAKTER (diam). Awalan nama file gambar, mis. "wc_char_ice" -> wc_char_ice_0.webp
 *           (latar transparan). Layout-nya cwc_<id>.xml. aw/ah = ukuran frame (untuk rasio),
 *           boxes = posisi teks jam/tanggal/kota sebagai pecahan frame (dipakai pratinjau di app).
 * - clock : khusus tema JAM ANALOG (gambar tanpa jarum). Area persegi tempat jarum berputar sebagai
 *           pecahan frame [left, top, lebar, tinggi]. Kalau diisi, boxes hanya berisi 2 kotak:
 *           tanggal dan lokasi (tanpa jam digital); jarumnya digambar dari wt_ana_hand_*.png.
 *           Kalau boxes berisi 3 kotak, urutannya jam digital, tanggal, lokasi (jam dinding + jam digital).
 * - hands : awalan nama file jarum, mis. "wt_ana_hand" -> wt_ana_hand_hour/minute/second.png
 */
class WTheme(
    val id: String,
    val name: String,
    val cat: String,
    val dark: Boolean = false,
    val image: String? = null,
    val paint: ((Canvas, Float, Float) -> Unit)? = null,
    val frames: String? = null,
    val aw: Int = 0,
    val ah: Int = 0,
    val boxes: Array<FloatArray>? = null,
    val clock: FloatArray? = null,
    val hands: String = "wt_ana_hand"
)

object WidgetThemes {
    val CATS = listOf("Semua", "Karakter", "Anime", "Fantasy", "Bunga", "Lainnya")

    val ALL: List<WTheme> = listOf(
        WTheme("anime_sakura", "Anime Sakura", "Anime", image = "wt_anime_sakura"),
        WTheme("anime_cool", "Anime Cool", "Anime", image = "wt_anime_cool"),
        WTheme("fantasy_castle", "Fantasy Castle", "Fantasy", paint = ::paintCastle),
        WTheme("japanese", "Japanese Style", "Lainnya", paint = ::paintJapanese),
        WTheme("anime_music", "Anime Music", "Anime", dark = true, image = "wt_anime_music"),
        WTheme("anime_dark", "Anime Dark", "Anime", image = "wt_anime_dark"),
        WTheme("dream_sky", "Dream Sky", "Fantasy", paint = ::paintDreamSky),
        WTheme("minimalist", "Minimalist", "Lainnya", paint = ::paintMinimal),
        WTheme("cute_cat", "Cute Cat", "Lainnya", image = "wt_cute_cat"),
        WTheme("sakura_petals", "Sakura Petals", "Bunga", paint = ::paintSakura),
        // ---- tema karakter (latar transparan) ----
        WTheme("char_ice", "Sakura Cat", "Karakter", frames = "wc_char_ice", aw = 720, ah = 540,
            boxes = arrayOf(
            floatArrayOf(0.6250f, 0.3386f, 0.9323f, 0.4828f),
            floatArrayOf(0.6802f, 0.4715f, 0.9061f, 0.5267f),
            floatArrayOf(0.7148f, 0.5322f, 0.8736f, 0.5875f)
            )),
        WTheme("char_gothic", "Dark Bandage", "Karakter", frames = "wc_char_gothic", aw = 720, ah = 480,
            boxes = arrayOf(
            floatArrayOf(0.5827f, 0.4752f, 0.9245f, 0.6352f),
            floatArrayOf(0.6562f, 0.6292f, 0.8724f, 0.6921f),
            floatArrayOf(0.6934f, 0.6970f, 0.8626f, 0.7629f)
            )),
        WTheme("char_pink", "Pink Scarf", "Karakter", frames = "wc_char_pink", aw = 720, ah = 480,
            boxes = arrayOf(
            floatArrayOf(0.6022f, 0.4484f, 0.9427f, 0.6112f),
            floatArrayOf(0.6641f, 0.6030f, 0.9036f, 0.6646f),
            floatArrayOf(0.7031f, 0.6836f, 0.8724f, 0.7422f)
            )),
        WTheme("char_butterfly", "Blue Butterfly", "Karakter", frames = "wc_char_butterfly", aw = 720, ah = 480,
            boxes = arrayOf(
            floatArrayOf(0.5794f, 0.4847f, 0.9017f, 0.6334f),
            floatArrayOf(0.6673f, 0.6311f, 0.8802f, 0.6941f),
            floatArrayOf(0.7064f, 0.7031f, 0.8581f, 0.7617f)
            )),
        // jam dinding analog: jarum jam/menit/detik berputar sesuai waktu asli (AnalogClock di widget)
        WTheme("char_clock", "Anime Wall Clock", "Karakter", frames = "wc_char_clock", aw = 1000, ah = 648,
            boxes = arrayOf(
            floatArrayOf(0.2018f, 0.7673f, 0.4126f, 0.8036f),
            floatArrayOf(0.2073f, 0.8186f, 0.4091f, 0.8570f)
            ),
            clock = floatArrayOf(0.3988f, 0.0704f, 0.5529f, 0.8538f)),
        // jam dinding analog + jam digital, tanggal, lokasi (3 panel)
        WTheme("char_clock_ice", "Moonlit Sleep Clock", "Karakter", frames = "wc_char_clock_ice", aw = 1000, ah = 667,
            boxes = arrayOf(
            floatArrayOf(0.6059f, 0.6953f, 0.8730f, 0.7715f),
            floatArrayOf(0.6319f, 0.7930f, 0.8567f, 0.8477f),
            floatArrayOf(0.6547f, 0.8652f, 0.8534f, 0.9219f)
            ),
            clock = floatArrayOf(0.5285f, 0.1057f, 0.4192f, 0.6284f),
            hands = "wt_ana_hand"),
        // jam dinding analog + jam digital, tanggal, lokasi (3 panel)
        WTheme("char_clock_pink", "Starlit Cat Clock", "Karakter", frames = "wc_char_clock_pink", aw = 1000, ah = 667,
            boxes = arrayOf(
            floatArrayOf(0.6189f, 0.6855f, 0.8860f, 0.7666f),
            floatArrayOf(0.6319f, 0.7891f, 0.8730f, 0.8457f),
            floatArrayOf(0.6547f, 0.8633f, 0.8730f, 0.9199f)
            ),
            clock = floatArrayOf(0.5368f, 0.1562f, 0.3726f, 0.5586f),
            hands = "wt_ana_hand_gold"),
        // jam dinding analog + jam digital, tanggal, lokasi (3 panel)
        WTheme("char_clock_red", "Crimson Rose Clock", "Karakter", frames = "wc_char_clock_red", aw = 1000, ah = 667,
            boxes = arrayOf(
            floatArrayOf(0.6185f, 0.6787f, 0.8691f, 0.7637f),
            floatArrayOf(0.6673f, 0.7812f, 0.8607f, 0.8447f),
            floatArrayOf(0.6771f, 0.8594f, 0.8581f, 0.9131f)
            ),
            clock = floatArrayOf(0.5447f, 0.1130f, 0.3910f, 0.5865f),
            hands = "wt_ana_hand_rose")
    )

    /** Tema yang benar-benar bisa dipakai (vektor, atau gambarnya sudah ada di app). */
    fun available(ctx: Context): List<WTheme> = ALL.filter { WidgetArt.available(ctx, it) }

    fun byId(ctx: Context, id: String?): WTheme {
        val list = available(ctx)
        return list.firstOrNull { it.id == id } ?: list.first()
    }
}

object WidgetCity {
    /** Nama kota dari zona waktu HP (tanpa izin lokasi). "Asia/Jakarta" -> "Jakarta". */
    fun name(): String {
        val id = TimeZone.getDefault().id
        val city = id.substringAfterLast('/').replace('_', ' ')
        return city.ifBlank { id }
    }

    /** "Jakarta, Indonesia": kota dari zona waktu + negara dari wilayah zona waktu itu (tanpa izin lokasi). */
    fun full(): String {
        val city = name()
        val region = try { android.icu.util.TimeZone.getRegion(TimeZone.getDefault().id) } catch (e: Exception) { "" }
        if (region.isNullOrBlank() || region == "001" || region == "ZZ") return city
        val country = Locale("", region).getDisplayCountry(Locale("id", "ID"))
        return if (country.isBlank()) city else "$city, $country"
    }
}

object WidgetArt {
    private val previews = ConcurrentHashMap<String, Bitmap>()

    private fun resId(ctx: Context, name: String): Int =
        ctx.resources.getIdentifier(name, "drawable", ctx.packageName)

    fun available(ctx: Context, t: WTheme): Boolean {
        if (t.paint != null) return true
        if (t.frames != null) {
            return resId(ctx, t.frames + "_0") != 0 &&
                ctx.resources.getIdentifier("cwc_" + t.id, "layout", ctx.packageName) != 0
        }
        val img = t.image ?: return false
        return resId(ctx, img) != 0
    }

    /** Bitmap kecil untuk kartu pratinjau (di-cache). */
    fun preview(ctx: Context, t: WTheme, w: Int, h: Int): Bitmap =
        previews.getOrPut("${t.id}_$w") { if (t.frames != null) frameBitmap(ctx, t, w) else render(ctx, t, w, h) }

    /** Frame pertama tema karakter (latar transparan), diperkecil ke lebar [w]. */
    private fun frameBitmap(ctx: Context, t: WTheme, w: Int): Bitmap {
        val b = BitmapFactory.decodeResource(ctx.resources, resId(ctx, t.frames + "_0"))
            ?: return Bitmap.createBitmap(w, (w * t.ah / t.aw.coerceAtLeast(1)).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val h = (w.toLong() * b.height / b.width).toInt().coerceAtLeast(1)
        val out = Bitmap.createScaledBitmap(b, w, h, true)
        if (out !== b) b.recycle()
        return out
    }

    /** Gambar latar widget: seni tema + bayangan gelap di sisi kanan (supaya jam terbaca) + sudut membulat. */
    fun render(ctx: Context, t: WTheme, w: Int, h: Int): Bitmap {
        val wf = w.toFloat()
        val hf = h.toFloat()
        val art = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val ac = Canvas(art)

        val painter = t.paint
        val img = t.image
        if (painter != null) painter(ac, wf, hf)
        else if (img != null) drawImage(ctx, img, ac, w, h)

        val scrim = if (t.dark) col(0x66FFFFFF) else col(0x7A140838)
        val sp = Paint()
        sp.shader = LinearGradient(
            wf * 0.28f, 0f, wf * 0.72f, 0f, alphaOf(scrim, 0f), scrim, Shader.TileMode.CLAMP
        )
        ac.drawRect(0f, 0f, wf, hf, sp)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val r = 28f * wf / 640f
        val mp = Paint(Paint.ANTI_ALIAS_FLAG)
        oc.drawRoundRect(RectF(0f, 0f, wf, hf), r, r, mp)
        mp.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        oc.drawBitmap(art, 0f, 0f, mp)
        art.recycle()

        val bp = Paint(Paint.ANTI_ALIAS_FLAG)
        bp.style = Paint.Style.STROKE
        bp.strokeWidth = 2f * wf / 640f
        bp.color = alphaOf(Color.WHITE, 0.28f)
        val inset = bp.strokeWidth / 2f
        oc.drawRoundRect(RectF(inset, inset, wf - inset, hf - inset), r, r, bp)
        return out
    }

    /** Gambar file drawable apa adanya, di-crop tengah, dan didecode hemat memori. */
    private fun drawImage(ctx: Context, name: String, cv: Canvas, w: Int, h: Int) {
        val id = resId(ctx, name)
        if (id == 0) return
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeResource(ctx.resources, id, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
        val opt = BitmapFactory.Options()
        opt.inSampleSize = sample
        val b = BitmapFactory.decodeResource(ctx.resources, id, opt) ?: return
        val scale = max(w.toFloat() / b.width, h.toFloat() / b.height)
        val dw = b.width * scale
        val dh = b.height * scale
        val dst = RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
        cv.drawBitmap(b, null, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        b.recycle()
    }
}

// =================================================================================================
// Alat gambar kecil
// =================================================================================================
private fun col(h: Long): Int = h.toInt()

private fun alphaOf(color: Int, a: Float): Int =
    Color.argb((a.coerceIn(0f, 1f) * 255f).toInt(), Color.red(color), Color.green(color), Color.blue(color))

private fun solid(color: Int): Paint {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = color
    return p
}

/** Isi seluruh kanvas dengan gradasi vertikal (posisi 0..1 -> warna). */
private fun vFill(cv: Canvas, w: Float, h: Float, vararg stops: Pair<Float, Int>) {
    val p = Paint()
    p.shader = LinearGradient(
        0f, 0f, 0f, h,
        stops.map { it.second }.toIntArray(), stops.map { it.first }.toFloatArray(),
        Shader.TileMode.CLAMP
    )
    cv.drawRect(0f, 0f, w, h, p)
}

private fun glow(cv: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = RadialGradient(cx, cy, r, color, alphaOf(color, 0f), Shader.TileMode.CLAMP)
    cv.drawCircle(cx, cy, r, p)
}

private fun stars(cv: Canvas, w: Float, h: Float, n: Int, seed: Long, yMax: Float = 1f) {
    val rnd = Random(seed)
    val s = w / 640f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    repeat(n) {
        val x = rnd.nextFloat() * w
        val y = rnd.nextFloat() * h * yMax
        val rad = (0.6f + rnd.nextFloat() * 1.6f) * s
        p.color = alphaOf(Color.WHITE, 0.35f + rnd.nextFloat() * 0.65f)
        cv.drawCircle(x, y, rad, p)
        if (rnd.nextFloat() < 0.12f) {
            p.strokeWidth = s
            cv.drawLine(x - rad * 3f, y, x + rad * 3f, y, p)
            cv.drawLine(x, y - rad * 3f, x, y + rad * 3f, p)
        }
    }
}

private fun crescent(cv: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
    val a = Path()
    a.addCircle(cx, cy, r, Path.Direction.CW)
    val b = Path()
    b.addCircle(cx + r * 0.45f, cy - r * 0.15f, r * 0.88f, Path.Direction.CW)
    a.op(b, Path.Op.DIFFERENCE)
    cv.drawPath(a, solid(color))
}

private fun petal(cv: Canvas, x: Float, y: Float, len: Float, rot: Float, color: Int) {
    cv.save()
    cv.translate(x, y)
    cv.rotate(rot)
    cv.drawOval(RectF(-len / 2f, -len / 4f, len / 2f, len / 4f), solid(color))
    cv.restore()
}

private fun blossom(cv: Canvas, x: Float, y: Float, r: Float, color: Int, rot: Float) {
    val p = solid(color)
    for (k in 0 until 5) {
        cv.save()
        cv.translate(x, y)
        cv.rotate(rot + k * 72f)
        cv.drawOval(RectF(r * 0.12f, -r * 0.38f, r * 1.05f, r * 0.38f), p)
        cv.restore()
    }
    cv.drawCircle(x, y, r * 0.22f, solid(col(0xFFFFE066)))
}

private fun cloud(cv: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
    val p = solid(color)
    cv.drawCircle(cx - 40 * s, cy, 28 * s, p)
    cv.drawCircle(cx, cy - 18 * s, 38 * s, p)
    cv.drawCircle(cx + 42 * s, cy - 2 * s, 30 * s, p)
    cv.drawCircle(cx + 78 * s, cy + 6 * s, 22 * s, p)
    cv.drawRoundRect(RectF(cx - 68 * s, cy, cx + 100 * s, cy + 28 * s), 14 * s, 14 * s, p)
}

private fun shoot(cv: Canvas, x: Float, y: Float, len: Float, s: Float) {
    val ex = x + len
    val ey = y + len * 0.5f
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.strokeWidth = 2.5f * s
    p.strokeCap = Paint.Cap.ROUND
    p.shader = LinearGradient(x, y, ex, ey, alphaOf(Color.WHITE, 0f), Color.WHITE, Shader.TileMode.CLAMP)
    cv.drawLine(x, y, ex, ey, p)
    cv.drawCircle(ex, ey, 2.8f * s, solid(Color.WHITE))
}

private fun poly(cv: Canvas, color: Int, pts: FloatArray) {
    val p = Path()
    p.moveTo(pts[0], pts[1])
    var i = 2
    while (i < pts.size) {
        p.lineTo(pts[i], pts[i + 1])
        i += 2
    }
    p.close()
    cv.drawPath(p, solid(color))
}

// =================================================================================================
// Tema 1: Minimalist - bulan sabit + cincin orbit di langit indigo
// =================================================================================================
private fun paintMinimal(cv: Canvas, w: Float, h: Float) {
    val s = w / 640f
    vFill(cv, w, h, 0f to col(0xFF0A0733), 1f to col(0xFF24127F))
    stars(cv, w, h, 60, 11L)
    val cx = w * 0.2f
    val cy = h * 0.46f
    glow(cv, cx, cy, 130 * s, alphaOf(col(0xFFA78BFA), 0.45f))

    val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    ring.style = Paint.Style.STROKE
    cv.save()
    cv.rotate(-22f, cx, cy)
    val radii = floatArrayOf(190f, 150f, 112f)
    for (k in radii.indices) {
        val rx = radii[k] * s
        ring.strokeWidth = (3.2f - k * 0.8f) * s
        ring.color = alphaOf(col(0xFFC4B5FD), 0.75f - k * 0.2f)
        cv.drawOval(RectF(cx - rx, cy - rx * 0.30f, cx + rx, cy + rx * 0.30f), ring)
    }
    cv.restore()
    crescent(cv, cx, cy, 58 * s, col(0xFFF3E8FF))
}

// =================================================================================================
// Tema 2: Dream Sky - langit ungu ke pink, awan, bintang jatuh
// =================================================================================================
private fun paintDreamSky(cv: Canvas, w: Float, h: Float) {
    val s = w / 640f
    vFill(cv, w, h, 0f to col(0xFF160F5C), 0.55f to col(0xFF5B2DC9), 1f to col(0xFFD6A4FF))
    stars(cv, w, h, 48, 21L, 0.6f)
    shoot(cv, w * 0.30f, h * 0.08f, 110 * s, s)
    shoot(cv, w * 0.12f, h * 0.30f, 70 * s, s)
    cloud(cv, 90 * s, 80 * s, 0.7f * s, alphaOf(col(0xFFE9D5FF), 0.35f))
    cloud(cv, 70 * s, 280 * s, 1.35f * s, alphaOf(col(0xFFC4A5FF), 0.85f))
    cloud(cv, 230 * s, 312 * s, 1.1f * s, alphaOf(col(0xFFF0ABFC), 0.85f))
    cloud(cv, 10 * s, 312 * s, 1.5f * s, col(0xFFFBE7FF))
}

// =================================================================================================
// Tema 3: Sakura Petals - ranting dengan bunga sakura + kelopak berguguran
// =================================================================================================
private fun paintSakura(cv: Canvas, w: Float, h: Float) {
    val s = w / 640f
    vFill(cv, w, h, 0f to col(0xFF230A38), 1f to col(0xFF7B2A9C))
    glow(cv, w * 0.22f, h * 0.3f, 210 * s, alphaOf(col(0xFFFF9AD5), 0.30f))

    val bp = Paint(Paint.ANTI_ALIAS_FLAG)
    bp.style = Paint.Style.STROKE
    bp.strokeCap = Paint.Cap.ROUND
    bp.color = col(0xFF3A1236)
    val main = Path()
    main.moveTo(-10 * s, 70 * s)
    main.cubicTo(120 * s, 36 * s, 230 * s, 118 * s, 340 * s, 62 * s)
    bp.strokeWidth = 11 * s
    cv.drawPath(main, bp)
    val t1 = Path()
    t1.moveTo(150 * s, 66 * s)
    t1.quadTo(200 * s, 130 * s, 160 * s, 200 * s)
    bp.strokeWidth = 6 * s
    cv.drawPath(t1, bp)
    val t2 = Path()
    t2.moveTo(250 * s, 98 * s)
    t2.quadTo(300 * s, 150 * s, 365 * s, 138 * s)
    cv.drawPath(t2, bp)

    val pal = intArrayOf(col(0xFFFFB3D4), col(0xFFFF86B9), col(0xFFFFD6E8), col(0xFFFF9CCB))
    val rnd = Random(5L)
    val spots = arrayOf(
        floatArrayOf(28f, 60f, 20f), floatArrayOf(84f, 56f, 17f), floatArrayOf(125f, 66f, 15f),
        floatArrayOf(172f, 70f, 22f), floatArrayOf(215f, 82f, 16f), floatArrayOf(257f, 76f, 20f),
        floatArrayOf(310f, 66f, 16f), floatArrayOf(340f, 58f, 14f), floatArrayOf(176f, 118f, 15f),
        floatArrayOf(163f, 175f, 18f), floatArrayOf(160f, 198f, 13f), floatArrayOf(300f, 128f, 15f),
        floatArrayOf(362f, 134f, 16f)
    )
    for (sp in spots) {
        blossom(cv, sp[0] * s, sp[1] * s, sp[2] * s, pal[rnd.nextInt(pal.size)], rnd.nextFloat() * 72f)
    }
    repeat(28) {
        petal(
            cv, rnd.nextFloat() * w, rnd.nextFloat() * h, (8f + rnd.nextFloat() * 8f) * s,
            rnd.nextFloat() * 180f, alphaOf(pal[rnd.nextInt(pal.size)], 0.75f)
        )
    }
}

// =================================================================================================
// Tema 4: Japanese Style - gerbang torii, matahari/bulan besar, gunung, sakura
// =================================================================================================
private fun paintJapanese(cv: Canvas, w: Float, h: Float) {
    val s = w / 640f
    vFill(
        cv, w, h,
        0f to col(0xFF1B0A4D), 0.55f to col(0xFF8A3BB5), 0.8f to col(0xFFFF8FC4), 1f to col(0xFFFFB3D4)
    )
    stars(cv, w, h, 36, 31L, 0.4f)

    val cx = w * 0.30f
    glow(cv, cx, h * 0.55f, 150 * s, alphaOf(col(0xFFFFC2E6), 0.5f))
    cv.drawCircle(cx, h * 0.55f, 62 * s, solid(col(0xFFFFE9F6)))

    poly(
        cv, alphaOf(col(0xFF5B2A8C), 0.9f),
        floatArrayOf(
            0f, h * 0.80f, w * 0.15f, h * 0.66f, w * 0.27f, h * 0.76f, w * 0.44f, h * 0.52f,
            w * 0.47f, h * 0.52f, w * 0.60f, h * 0.76f, w * 0.75f, h * 0.68f, w, h * 0.82f, w, h, 0f, h
        )
    )
    poly(
        cv, col(0xFF230B45),
        floatArrayOf(0f, h * 0.90f, w * 0.3f, h * 0.84f, w * 0.6f, h * 0.90f, w, h * 0.86f, w, h, 0f, h)
    )

    // torii
    val dark = solid(col(0xFF12062B))
    val ground = h * 0.92f
    val top = h * 0.36f
    cv.drawRect(cx - 62 * s, top + 8 * s, cx - 49 * s, ground, dark)
    cv.drawRect(cx + 49 * s, top + 8 * s, cx + 62 * s, ground, dark)
    cv.drawRect(cx - 72 * s, top + 36 * s, cx + 72 * s, top + 48 * s, dark)
    val kasagi = Path()
    kasagi.moveTo(cx - 112 * s, top - 16 * s)
    kasagi.quadTo(cx, top + 6 * s, cx + 112 * s, top - 16 * s)
    kasagi.lineTo(cx + 98 * s, top + 8 * s)
    kasagi.quadTo(cx, top + 26 * s, cx - 98 * s, top + 8 * s)
    kasagi.close()
    cv.drawPath(kasagi, dark)

    // sakura di pojok kiri atas + kelopak jatuh
    val pal = intArrayOf(col(0xFFFFB3D4), col(0xFFFF86B9), col(0xFFFFD6E8))
    val rnd = Random(9L)
    val bp = Paint(Paint.ANTI_ALIAS_FLAG)
    bp.style = Paint.Style.STROKE
    bp.strokeCap = Paint.Cap.ROUND
    bp.color = col(0xFF2A0D3A)
    bp.strokeWidth = 7 * s
    val br = Path()
    br.moveTo(-6 * s, 52 * s)
    br.quadTo(60 * s, 30 * s, 120 * s, 12 * s)
    cv.drawPath(br, bp)
    val spots = arrayOf(
        floatArrayOf(14f, 46f, 16f), floatArrayOf(52f, 36f, 14f),
        floatArrayOf(92f, 22f, 15f), floatArrayOf(30f, 80f, 11f)
    )
    for (sp in spots) {
        blossom(cv, sp[0] * s, sp[1] * s, sp[2] * s, pal[rnd.nextInt(pal.size)], rnd.nextFloat() * 72f)
    }
    repeat(20) {
        petal(
            cv, rnd.nextFloat() * w, rnd.nextFloat() * h * 0.85f, (7f + rnd.nextFloat() * 7f) * s,
            rnd.nextFloat() * 180f, alphaOf(pal[rnd.nextInt(pal.size)], 0.8f)
        )
    }
}

// =================================================================================================
// Tema 5: Fantasy Castle - kastil siluet dengan jendela menyala di bawah bulan sabit
// =================================================================================================
private fun paintCastle(cv: Canvas, w: Float, h: Float) {
    val s = w / 640f
    vFill(cv, w, h, 0f to col(0xFF0B0838), 0.6f to col(0xFF2A1A7A), 1f to col(0xFF7B2CBF))
    stars(cv, w, h, 70, 41L, 0.7f)

    glow(cv, w * 0.12f, h * 0.2f, 70 * s, alphaOf(col(0xFFFFF0FF), 0.35f))
    crescent(cv, w * 0.12f, h * 0.2f, 24 * s, col(0xFFFFF0FF))

    val cx = w * 0.25f
    val base = h * 0.97f
    glow(cv, cx, base - 70 * s, 190 * s, alphaOf(col(0xFFFF5FD2), 0.30f))

    val dark = solid(col(0xFF140A30))
    fun tower(x: Float, wd: Float, ht: Float, roof: Float) {
        cv.drawRect(x, base - ht, x + wd, base, dark)
        val r = Path()
        r.moveTo(x - 4 * s, base - ht)
        r.lineTo(x + wd / 2f, base - ht - roof)
        r.lineTo(x + wd + 4 * s, base - ht)
        r.close()
        cv.drawPath(r, dark)
    }
    cv.drawRect(cx - 150 * s, base - 42 * s, cx + 150 * s, base, dark)
    tower(cx - 30 * s, 60 * s, 125 * s, 60 * s)
    tower(cx - 100 * s, 36 * s, 88 * s, 42 * s)
    tower(cx + 64 * s, 40 * s, 104 * s, 48 * s)
    tower(cx - 150 * s, 30 * s, 62 * s, 30 * s)
    tower(cx + 120 * s, 30 * s, 66 * s, 30 * s)

    val warm = solid(col(0xFFFFD27A))
    val pink = solid(col(0xFFFF7AD9))
    fun win(x: Float, y: Float, p: Paint) = cv.drawRect(x, base - y, x + 6 * s, base - y + 10 * s, p)
    win(cx - 14 * s, 100f * s, warm)
    win(cx + 8 * s, 100f * s, warm)
    win(cx - 3 * s, 66f * s, pink)
    win(cx - 88 * s, 70f * s, warm)
    win(cx + 78 * s, 84f * s, pink)
    win(cx + 78 * s, 52f * s, warm)
    win(cx - 70 * s, 28f * s, warm)
    win(cx + 30 * s, 28f * s, pink)
    win(cx + 110 * s, 28f * s, warm)

    cv.drawOval(RectF(-60 * s, base - 8 * s, w * 0.62f, h + 60 * s), solid(col(0xFF0E0624)))
}
