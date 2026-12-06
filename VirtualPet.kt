package com.mltracker

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.random.Random

// ============================================================================
//  Virtual Pet "Mochi": kucing chibi yang dirawat. Gambar dibuat lewat Canvas (tanpa file gambar).
//  - Stat turun sesuai waktu nyata, walau app ditutup (dihitung dari selisih waktu).
//  - Koin didapat dari jam main yang tercatat (ML / TikTok), dipakai buat beli makanan.
//  - Level & evolusi: Anak (Lv 1-2), Remaja (Lv 3-5, pakai kalung), Dewasa (Lv 6+, pakai mahkota).
//  - Data disimpan lokal di SharedPreferences "vpet".
// ============================================================================

enum class PetMood { SLEEP, HUNGRY, TIRED, SAD, HAPPY, NORMAL }

data class PetState(
    val name: String,
    val hunger: Float,   // 100 = kenyang
    val happy: Float,    // 100 = senang
    val energy: Float,   // 100 = segar
    val sleeping: Boolean,
    val xp: Int,
    val coins: Int,
    val lastTick: Long
) {
    val level: Int get() = 1 + floor(sqrt(xp / 20f)).toInt()
    val stage: Int get() = if (level >= 6) 3 else if (level >= 3) 2 else 1
    val stageName: String get() = when (stage) { 3 -> "Dewasa"; 2 -> "Remaja"; else -> "Anak" }
    val xpFloor: Int get() = 20 * (level - 1) * (level - 1)
    val xpNext: Int get() = 20 * level * level
    val mood: PetMood
        get() = when {
            sleeping -> PetMood.SLEEP
            hunger < 25f -> PetMood.HUNGRY
            energy < 20f -> PetMood.TIRED
            happy < 30f -> PetMood.SAD
            happy >= 70f && hunger >= 40f -> PetMood.HAPPY
            else -> PetMood.NORMAL
        }
}

class PetFood(val emoji: String, val name: String, val price: Int, val hunger: Float, val happy: Float)

val PET_FOODS = listOf(
    PetFood("🍞", "Roti", 3, 20f, 0f),
    PetFood("🐟", "Ikan", 6, 40f, 5f),
    PetFood("🍰", "Kue", 10, 25f, 20f)
)

/** Hasil sebuah aksi: state baru, berhasil atau tidak, dan pesan dari pet. */
class PetAct(val s: PetState, val ok: Boolean, val msg: String)

object PetStore {
    private const val COIN_MS = 120_000L // 1 koin per 2 menit waktu main/nonton tercatat
    private const val GOAL_BONUS = 20    // bonus koin kalau target harian sebuah app tercapai

    private fun p(c: Context) = c.getSharedPreferences("vpet", Context.MODE_PRIVATE)
    private fun clamp(v: Float) = v.coerceIn(0f, 100f)

    private fun read(c: Context): PetState {
        val sp = p(c)
        return PetState(
            name = sp.getString("name", "Mochi") ?: "Mochi",
            hunger = sp.getFloat("hunger", 80f),
            happy = sp.getFloat("happy", 80f),
            energy = sp.getFloat("energy", 90f),
            sleeping = sp.getBoolean("sleeping", false),
            xp = sp.getInt("xp", 0),
            coins = sp.getInt("coins", 15), // koin awal
            lastTick = sp.getLong("tick", System.currentTimeMillis())
        )
    }

    private fun save(c: Context, s: PetState) {
        p(c).edit()
            .putString("name", s.name)
            .putFloat("hunger", s.hunger).putFloat("happy", s.happy).putFloat("energy", s.energy)
            .putBoolean("sleeping", s.sleeping)
            .putInt("xp", s.xp).putInt("coins", s.coins)
            .putLong("tick", s.lastTick)
            .apply()
    }

    /** Turunkan/naikkan stat sesuai waktu yang berlalu sejak terakhir dicek (maks 48 jam). */
    private fun decay(s: PetState, now: Long): PetState {
        val dtMs = (now - s.lastTick).coerceIn(0L, 48 * 3600_000L)
        val h = dtMs / 3_600_000f
        var hunger = s.hunger
        var happy = s.happy
        var energy = s.energy
        var sleeping = s.sleeping
        if (sleeping) {
            energy += 18f * h
            hunger -= 2f * h
            happy -= 1f * h
            if (energy >= 100f) { energy = 100f; sleeping = false } // bangun sendiri kalau udah segar
        } else {
            hunger -= 6f * h
            energy -= 3f * h
            var drop = 4f
            if (hunger < 25f) drop += 4f   // lapar bikin cepat sedih
            if (energy < 20f) drop += 2f
            happy -= drop * h
        }
        return s.copy(
            hunger = clamp(hunger), happy = clamp(happy), energy = clamp(energy),
            sleeping = sleeping, lastTick = now
        )
    }

    fun load(c: Context): PetState {
        val s = decay(read(c), System.currentTimeMillis())
        save(c, s)
        return s
    }

    fun rename(c: Context, name: String): PetState {
        val s = load(c).copy(name = name.trim().ifEmpty { "Mochi" }.take(12))
        save(c, s)
        return s
    }

    fun feed(c: Context, f: PetFood): PetAct {
        val s = load(c)
        if (s.sleeping) return PetAct(s, false, "${s.name} lagi tidur. Jangan diganggu dulu ya.")
        if (s.hunger >= 95f) return PetAct(s, false, "${s.name} masih kenyang banget.")
        if (s.coins < f.price) return PetAct(s, false, "Koinnya kurang. Main ML atau nonton TikTok biar dapet koin!")
        val n = s.copy(
            coins = s.coins - f.price,
            hunger = clamp(s.hunger + f.hunger),
            happy = clamp(s.happy + f.happy),
            xp = s.xp + 5
        )
        save(c, n)
        return PetAct(n, true, "Nyam nyam! ${f.name} enak banget ${f.emoji}")
    }

    fun play(c: Context): PetAct {
        val s = load(c)
        if (s.sleeping) return PetAct(s, false, "${s.name} lagi tidur. Jangan diganggu dulu ya.")
        if (s.energy < 15f) return PetAct(s, false, "${s.name} capek banget. Tidurin dulu ya.")
        if (s.hunger < 10f) return PetAct(s, false, "${s.name} lemes karena laper. Kasih makan dulu!")
        val n = s.copy(
            energy = clamp(s.energy - 15f),
            happy = clamp(s.happy + 20f),
            hunger = clamp(s.hunger - 5f),
            xp = s.xp + 8,
            coins = s.coins + 2
        )
        save(c, n)
        return PetAct(n, true, "Seru banget main bareng kamu!")
    }

    fun toggleSleep(c: Context): PetAct {
        val s = load(c)
        if (s.sleeping) {
            val tired = s.energy < 60f
            val n = s.copy(sleeping = false, happy = clamp(s.happy - if (tired) 8f else 0f))
            save(c, n)
            return PetAct(n, true, if (tired) "Hoaam... masih ngantuk..." else "Selamat pagi! Udah segar nih.")
        }
        if (s.energy >= 95f) return PetAct(s, false, "${s.name} belum ngantuk, masih segar banget.")
        val n = s.copy(sleeping = true)
        save(c, n)
        return PetAct(n, true, "Zzz... selamat tidur.")
    }

    fun pet(c: Context): PetAct {
        val s = load(c)
        if (s.sleeping) return PetAct(s, false, "Zzz... (lagi tidur nyenyak)")
        val n = s.copy(happy = clamp(s.happy + 2f))
        save(c, n)
        return PetAct(n, true, "")
    }

    /**
     * Ubah jam main yang tercatat jadi koin: 1 koin tiap 2 menit + bonus kalau target harian tercapai.
     * Hanya menghitung kemarin dan hari ini, dan tiap menit hanya dihitung sekali. Return jumlah koin baru.
     */
    fun syncCoins(c: Context): Int {
        val sp = p(c)
        var earned = 0
        val today = LocalDate.now()
        for (d in listOf(today.minusDays(1), today)) {
            var total = 0L
            for (app in Apps.ALL) {
                val ms = try { Tracker.dayMillis(c, d, app) } catch (e: Exception) { 0L }
                total += ms
                val bk = "bonus_${app.key}_$d"
                if (ms >= app.goalMs && !sp.getBoolean(bk, false)) {
                    sp.edit().putBoolean(bk, true).apply()
                    earned += GOAL_BONUS
                }
            }
            val ck = "credit_$d"
            val done = sp.getLong(ck, 0L)
            val units = ((total - done) / COIN_MS).toInt()
            if (units > 0) {
                sp.edit().putLong(ck, done + units * COIN_MS).apply()
                earned += units
            }
        }
        if (earned > 0) {
            val s = load(c)
            save(c, s.copy(coins = s.coins + earned))
        }
        return earned
    }
}

private fun petSay(s: PetState): String {
    val n = s.name
    val l = when (s.mood) {
        PetMood.SLEEP -> listOf("Zzz... zzz...", "Mmm... lima menit lagi...", "($n lagi mimpi makan ikan)")
        PetMood.HUNGRY -> listOf("Perutku bunyi... laper nih!", "Ada makanan ga? Aku laper...", "Kasih makan dong...")
        PetMood.TIRED -> listOf("Ngantuk banget...", "Boleh tidur dulu ga?", "Capek... *nguap*")
        PetMood.SAD -> listOf("Aku kesepian... main yuk?", "Elus aku dong...", "Hari ini sepi banget...")
        PetMood.HAPPY -> listOf("Yeay! Aku seneng banget!", "Kamu yang terbaik!", "Ayo main lagi!")
        PetMood.NORMAL -> listOf("Halo! Lagi ngapain?", "Aku di sini nemenin kamu.", "Jangan lupa istirahat ya.")
    }
    return l.random()
}

// ----------------------------------------------------------------------------
//  Gambar Mochi (Canvas)
// ----------------------------------------------------------------------------

private val PET_FUR = Color(0xFFFFF3E3)
private val PET_SHADE = Color(0xFFE7CDB0)
private val PET_STRIPE = Color(0xFFC4B5FD)
private val PET_PINK = Color(0xFFF9A8D4)
private val PET_INK = Color(0xFF2B1B4D)

private fun DrawScope.drawMochi(mood: PetMood, stage: Int, blink: Boolean, breath: Float) {
    val u = size.minDimension / 200f
    val ox = (size.width - 200f * u) / 2f
    val oy = (size.height - 200f * u) / 2f
    fun px(x: Float) = ox + x * u
    fun py(y: Float) = oy + y * u
    fun pt(x: Float, y: Float) = Offset(px(x), py(y))
    fun sz(w: Float, h: Float) = Size(w * u, h * u)

    // bayangan di tanah (tidak ikut membesar-mengecil)
    drawOval(Color(0x33000000), pt(46f, 176f), sz(108f, 16f))

    val grow = when (stage) { 3 -> 1f; 2 -> 0.9f; else -> 0.78f }
    withTransform({ scale(grow * (2f - breath), grow * breath, pt(100f, 186f)) }) {
        fun blob(x: Float, y: Float, w: Float, h: Float) {
            drawOval(PET_SHADE, pt(x - 2f, y - 2f), sz(w + 4f, h + 4f))
            drawOval(PET_FUR, pt(x, y), sz(w, h))
        }
        fun tri(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, m: Boolean): Path {
            fun xx(v: Float) = px(if (m) 200f - v else v)
            return Path().apply {
                moveTo(xx(x1), py(y1)); lineTo(xx(x2), py(y2)); lineTo(xx(x3), py(y3)); close()
            }
        }
        val ink = PET_INK

        // ekor
        val tail = Path().apply {
            moveTo(px(136f), py(168f))
            cubicTo(px(180f), py(176f), px(192f), py(130f), px(166f), py(112f))
        }
        drawPath(tail, PET_SHADE, style = Stroke(width = 18f * u, cap = StrokeCap.Round))
        drawPath(tail, PET_FUR, style = Stroke(width = 13f * u, cap = StrokeCap.Round))
        drawCircle(PET_STRIPE, 6.5f * u, pt(166f, 112f))

        // badan + kaki depan
        blob(56f, 118f, 88f, 66f)
        blob(64f, 166f, 28f, 18f)
        blob(108f, 166f, 28f, 18f)

        // kalung + lonceng (Remaja ke atas)
        if (stage >= 2) {
            drawOval(Color(0xFFA78BFA), pt(72f, 136f), sz(56f, 16f))
            drawCircle(Color(0xFFFBBF24), 6.5f * u, pt(100f, 152f))
            drawLine(Color(0xFFB45309), pt(100f, 150f), pt(100f, 155f), 1.6f * u, StrokeCap.Round)
        }

        // telinga (di belakang kepala)
        for (m in listOf(false, true)) {
            val o = tri(56f, 64f, 50f, 14f, 94f, 40f, m)
            drawPath(o, PET_SHADE, style = Stroke(width = 6f * u, join = StrokeJoin.Round))
            drawPath(o, PET_FUR)
            drawPath(tri(62f, 54f, 58f, 28f, 82f, 42f, m), PET_PINK)
        }

        // kepala
        blob(42f, 38f, 116f, 100f)

        // garis-garis dahi
        drawLine(PET_STRIPE, pt(100f, 46f), pt(100f, 60f), 4f * u, StrokeCap.Round)
        drawLine(PET_STRIPE, pt(88f, 48f), pt(86f, 59f), 4f * u, StrokeCap.Round)
        drawLine(PET_STRIPE, pt(112f, 48f), pt(114f, 59f), 4f * u, StrokeCap.Round)

        // mahkota (Dewasa)
        if (stage >= 3) {
            val crown = Path().apply {
                moveTo(px(86f), py(46f)); lineTo(px(85f), py(28f)); lineTo(px(93f), py(37f))
                lineTo(px(100f), py(24f)); lineTo(px(107f), py(37f)); lineTo(px(115f), py(28f))
                lineTo(px(114f), py(46f)); close()
            }
            drawPath(crown, Color(0xFFFBBF24))
            drawPath(crown, Color(0xFFD97706), style = Stroke(width = 2f * u, join = StrokeJoin.Round))
            drawCircle(Color(0xFFF472B6), 2.6f * u, pt(100f, 40f))
        }

        // pipi merona
        val blushA = if (mood == PetMood.HAPPY) 0.7f else 0.4f
        drawCircle(Color(0xFFF472B6).copy(alpha = blushA), 9f * u, pt(64f, 112f))
        drawCircle(Color(0xFFF472B6).copy(alpha = blushA), 9f * u, pt(136f, 112f))

        // kumis
        val wh = Color(0xFF9B8AB8)
        drawLine(wh, pt(50f, 102f), pt(28f, 97f), 2f * u, StrokeCap.Round)
        drawLine(wh, pt(50f, 109f), pt(28f, 111f), 2f * u, StrokeCap.Round)
        drawLine(wh, pt(150f, 102f), pt(172f, 97f), 2f * u, StrokeCap.Round)
        drawLine(wh, pt(150f, 109f), pt(172f, 111f), 2f * u, StrokeCap.Round)

        // mata
        for (left in listOf(true, false)) {
            val ex = if (left) 78f else 122f
            val ey = 94f
            if (mood == PetMood.SLEEP) {
                drawArc(ink, 20f, 140f, false, pt(ex - 8f, ey - 8f), sz(16f, 14f), style = Stroke(3.4f * u, cap = StrokeCap.Round))
            } else if (blink) {
                drawLine(ink, pt(ex - 7f, ey), pt(ex + 7f, ey), 3.2f * u, StrokeCap.Round)
            } else if (mood == PetMood.HAPPY) {
                drawArc(ink, 200f, 140f, false, pt(ex - 8f, ey - 6f), sz(16f, 14f), style = Stroke(3.4f * u, cap = StrokeCap.Round))
            } else if (mood == PetMood.TIRED) {
                drawOval(ink, pt(ex - 7f, ey - 3f), sz(14f, 9f))
                drawLine(PET_SHADE, pt(ex - 8f, ey - 3f), pt(ex + 8f, ey - 3f), 3.2f * u, StrokeCap.Butt)
            } else {
                val big = mood == PetMood.SAD || mood == PetMood.HUNGRY
                val rw = if (big) 8f else 7f
                val rh = if (big) 10.5f else 9f
                drawOval(ink, pt(ex - rw, ey - rh), sz(rw * 2f, rh * 2f))
                drawCircle(Color.White, (if (big) 3.6f else 3f) * u, pt(ex - 2f, ey - 3.5f))
                drawCircle(Color.White, 1.6f * u, pt(ex + 2.5f, ey + 3.5f))
                if (mood == PetMood.SAD) {
                    if (left) drawLine(ink, pt(ex - 7f, ey - 14f), pt(ex + 6f, ey - 18f), 2.6f * u, StrokeCap.Round)
                    else drawLine(ink, pt(ex - 6f, ey - 18f), pt(ex + 7f, ey - 14f), 2.6f * u, StrokeCap.Round)
                    if (!left) drawOval(Color(0xFF93C5FD), pt(ex + 3f, ey + 10f), sz(5f, 8f))
                }
            }
        }

        // hidung
        val nose = Path().apply {
            moveTo(px(95f), py(103f)); lineTo(px(105f), py(103f)); lineTo(px(100f), py(109f)); close()
        }
        drawPath(nose, Color(0xFFF472B6))

        // mulut
        val sw = 2.6f * u
        when (mood) {
            PetMood.HAPPY -> {
                drawArc(ink, 0f, 180f, true, pt(90f, 109f), sz(20f, 15f))
                drawOval(PET_PINK, pt(95f, 116f), sz(10f, 5f))
            }
            PetMood.HUNGRY -> drawOval(ink, pt(95.5f, 111f), sz(9f, 10f))
            PetMood.SAD -> drawArc(ink, 200f, 140f, false, pt(91f, 115f), sz(18f, 12f), style = Stroke(sw, cap = StrokeCap.Round))
            PetMood.TIRED -> drawLine(ink, pt(94f, 114f), pt(106f, 114f), sw, StrokeCap.Round)
            else -> {
                drawArc(ink, 0f, 180f, false, pt(91f, 106f), sz(9f, 9f), style = Stroke(sw, cap = StrokeCap.Round))
                drawArc(ink, 0f, 180f, false, pt(100f, 106f), sz(9f, 9f), style = Stroke(sw, cap = StrokeCap.Round))
            }
        }
    }
}

// ----------------------------------------------------------------------------
//  UI
// ----------------------------------------------------------------------------

private class FloatItem(val id: Long, val text: String, val dx: Int)

@Composable
private fun Floaty(text: String, dx: Int, onDone: () -> Unit) {
    val prog = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        prog.animateTo(1f, tween(1200))
        onDone()
    }
    Text(
        text, fontSize = 22.sp,
        modifier = Modifier.graphicsLayer {
            translationX = dx.dp.toPx()
            translationY = -prog.value * 110.dp.toPx()
            alpha = 1f - prog.value
        }
    )
}

@Composable
private fun PetBar(emoji: String, label: String, value: Float, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("$emoji $label", fontSize = 13.sp, modifier = Modifier.width(92.dp))
        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(50)).background(Color(0x33FFFFFF))) {
            Box(Modifier.fillMaxWidth((value / 100f).coerceIn(0.02f, 1f)).fillMaxHeight().background(color))
        }
        Text("${value.toInt()}%", fontSize = 12.sp, color = SOFT, textAlign = TextAlign.End, modifier = Modifier.width(44.dp))
    }
}

@Composable
private fun PetBtn(label: String, modifier: Modifier, onClick: () -> Unit) {
    val s = RoundedCornerShape(18.dp)
    Box(
        modifier.height(56.dp).clip(s)
            .background(Brush.horizontalGradient(listOf(Color(0xFF6D28D9), Color(0xFF8B5CF6))))
            .border(1.dp, EDGE, s).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun VirtualPetScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var st by remember { mutableStateOf(PetStore.load(ctx)) }
    var say by remember { mutableStateOf(petSay(st)) }
    var jump by remember { mutableIntStateOf(0) }
    var showFood by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var blink by remember { mutableStateOf(false) }
    var nextId by remember { mutableStateOf(0L) }
    val floats = remember { mutableStateListOf<FloatItem>() }

    fun burst(text: String, n: Int = 1) {
        repeat(n) {
            nextId += 1
            floats.add(FloatItem(nextId, text, Random.nextInt(-70, 70)))
        }
    }

    // beres-beres hasil aksi: pasang state baru, pesan, dan cek naik level / evolusi
    fun applyAct(a: PetAct, before: PetState) {
        st = a.s
        say = a.msg
        if (a.ok && a.s.level > before.level) {
            say = if (a.s.stage > before.stage) "Wah, ${a.s.name} berevolusi jadi ${a.s.stageName}!"
            else "Naik level! Sekarang Lv ${a.s.level}"
            burst("⭐", 4)
            jump += 1
        }
    }

    // koin dari jam main yang tercatat
    LaunchedEffect(Unit) {
        val e = withContext(Dispatchers.IO) { try { PetStore.syncCoins(ctx) } catch (x: Exception) { 0 } }
        if (e > 0) {
            st = PetStore.load(ctx)
            say = "Kamu rajin! Aku dapet $e koin dari jam mainmu."
            burst("🪙", minOf(e, 5))
        }
    }
    // stat jalan terus selama layar terbuka
    LaunchedEffect(Unit) { while (true) { delay(5000); st = PetStore.load(ctx) } }
    // pet ngomong sendiri
    LaunchedEffect(Unit) { while (true) { delay(14000); say = petSay(st) } }
    // kedip
    LaunchedEffect(Unit) {
        while (true) {
            delay(Random.nextLong(2500L, 5500L))
            if (!st.sleeping) { blink = true; delay(140); blink = false }
        }
    }
    // loncat
    val bounce = remember { Animatable(0f) }
    LaunchedEffect(jump) {
        if (jump > 0) repeat(2) {
            bounce.animateTo(-26f, tween(150))
            bounce.animateTo(0f, tween(150))
        }
    }
    val tr = rememberInfiniteTransition()
    val breath by tr.animateFloat(
        initialValue = 1f, targetValue = 1.035f,
        animationSpec = infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse)
    )
    val zAlpha by tr.animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse)
    )

    if (showFood) {
        Dialog(onDismissRequest = { showFood = false }) {
            Glass(Modifier.fillMaxWidth()) {
                Text("Mau kasih makan apa?", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Koinmu: 🪙 ${st.coins}", fontSize = 13.sp, color = SOFT)
                Spacer(Modifier.height(10.dp))
                for (f in PET_FOODS) {
                    val canBuy = st.coins >= f.price
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Color(0x22FFFFFF))
                            .clickable {
                                showFood = false
                                val b = st
                                val a = PetStore.feed(ctx, f)
                                applyAct(a, b)
                                if (a.ok) { burst(f.emoji, 3); jump += 1 }
                            }
                            .padding(12.dp).alpha(if (canBuy) 1f else 0.5f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(f.emoji, fontSize = 28.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Kenyang +${f.hunger.toInt()}" + if (f.happy > 0f) ", Senang +${f.happy.toInt()}" else "",
                                fontSize = 12.sp, color = SOFT
                            )
                        }
                        Text("🪙 ${f.price}", fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { showFood = false }, modifier = Modifier.align(Alignment.End)) { Text("Batal", color = SOFT) }
            }
        }
    }

    if (showRename) {
        var v by remember { mutableStateOf(st.name) }
        Dialog(onDismissRequest = { showRename = false }) {
            Glass(Modifier.fillMaxWidth()) {
                Text("Ganti nama pet", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = v, onValueChange = { if (it.length <= 12) v = it }, singleLine = true)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { showRename = false }) { Text("Batal", color = SOFT) }
                    Button(onClick = {
                        st = PetStore.rename(ctx, v)
                        showRename = false
                    }) { Text("Simpan") }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) }
            Spacer(Modifier.weight(1f))
            val cs = RoundedCornerShape(50)
            Box(Modifier.clip(cs).background(CARD).border(1.dp, EDGE, cs).padding(horizontal = 14.dp, vertical = 7.dp)) {
                Text("🪙 ${st.coins}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
        Row(Modifier.clickable { showRename = true }, verticalAlignment = Alignment.CenterVertically) {
            Text(st.name, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text("  ✎", fontSize = 16.sp, color = SOFT)
        }
        Text("Lv ${st.level} · ${st.stageName}", fontSize = 13.sp, color = SOFT)
        Spacer(Modifier.height(6.dp))
        val xpFrac = ((st.xp - st.xpFloor).toFloat() / (st.xpNext - st.xpFloor).toFloat()).coerceIn(0f, 1f)
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(Color(0x33FFFFFF))) {
            Box(Modifier.fillMaxWidth(maxOf(xpFrac, 0.02f)).fillMaxHeight().background(Color(0xFFFBBF24)))
        }
        Text("XP ${st.xp - st.xpFloor} / ${st.xpNext - st.xpFloor}", fontSize = 11.sp, color = SOFT)
        Spacer(Modifier.height(12.dp))

        Glass(Modifier.fillMaxWidth()) {
            Text(say, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }

        Box(
            Modifier.fillMaxWidth().height(260.dp).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null
            ) {
                val a = PetStore.pet(ctx)
                st = a.s
                if (a.ok) {
                    say = listOf("Hehe geli~", "Enak banget dielus!", "Purr purr~").random()
                    burst("💕")
                } else say = a.msg
            }
        ) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { translationY = bounce.value.dp.toPx() }) {
                drawMochi(st.mood, st.stage, blink, breath)
            }
            if (st.sleeping) {
                Text(
                    "💤", fontSize = 34.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 56.dp).alpha(zAlpha)
                )
            }
            for (f in floats.toList()) {
                key(f.id) {
                    Box(Modifier.align(Alignment.Center)) { Floaty(f.text, f.dx) { floats.remove(f) } }
                }
            }
        }

        Glass(Modifier.fillMaxWidth()) {
            PetBar("🍖", "Kenyang", st.hunger, Color(0xFFFB923C))
            Spacer(Modifier.height(8.dp))
            PetBar("💗", "Senang", st.happy, Color(0xFFF472B6))
            Spacer(Modifier.height(8.dp))
            PetBar("⚡", "Energi", st.energy, Color(0xFF60A5FA))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PetBtn("🍞 Makan", Modifier.weight(1f)) {
                if (st.sleeping) say = "${st.name} lagi tidur. Jangan diganggu dulu ya." else showFood = true
            }
            PetBtn("🎾 Main", Modifier.weight(1f)) {
                val b = st
                val a = PetStore.play(ctx)
                applyAct(a, b)
                if (a.ok) { jump += 1; burst("🎾"); burst("+8 XP") }
            }
            PetBtn(if (st.sleeping) "☀ Bangun" else "😴 Tidur", Modifier.weight(1f)) {
                val b = st
                applyAct(PetStore.toggleSleep(ctx), b)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap pet buat elus. Koin didapat dari jam main ML / TikTok yang tercatat (1 koin per 2 menit, bonus kalau target harian tercapai).",
            fontSize = 11.sp, color = SOFT, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )
    }
}
