package com.mltracker

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random

// ============================================================================
//  Menu Game (Explore Features) + game 1 "Lari Wajah" (endless runner ala dino Chrome,
//  karakternya foto wajah bulat: res/drawable-nodpi/game_face.jpg).
//  Game 2 = "Gabung Foto" (MergeGame.kt). Game 3-6 masih "Segera Hadir"; tinggal ganti live = true dan sambungkan di GamesScreen.
// ============================================================================

private class GameDef(val emoji: String, val title: String, val desc: String, val live: Boolean)

private val GAMES = listOf(
    GameDef("🏃", "Lari Wajah", "Loncati rintangan sejauh mungkin.", true),
    GameDef("🖼", "Gabung Foto", "Gabungkan foto yang sama jadi level lebih tinggi.", true),
    GameDef("🎲", "Game 3", "Segera hadir", false),
    GameDef("🧩", "Game 4", "Segera hadir", false),
    GameDef("🚀", "Game 5", "Segera hadir", false),
    GameDef("🎯", "Game 6", "Segera hadir", false)
)

@Composable
fun GamesScreen(onBack: () -> Unit) {
    var open by remember { mutableIntStateOf(-1) } // -1 = daftar game, 0 = Lari Wajah, 1 = Gabung Foto
    if (open == 0) {
        BackHandler { open = -1 }
        RunnerScreen(onBack = { open = -1 })
        return
    }
    if (open == 1) {
        BackHandler { open = -1 }
        MergeScreen(onBack = { open = -1 })
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) }
        Text("Game", fontSize = 38.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic)
        Text("Pilih game favoritmu.", fontSize = 14.sp, color = SOFT)
        Spacer(Modifier.height(14.dp))
        GAMES.forEachIndexed { i, g ->
            val right = i % 2 == 0 // kanan, kiri, kanan, kiri, kanan, kiri
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                if (right) Spacer(Modifier.weight(0.18f))
                GameCard(g, Modifier.weight(0.82f)) { if (g.live) open = i }
                if (!right) Spacer(Modifier.weight(0.18f))
            }
        }
    }
}

@Composable
private fun GameCard(g: GameDef, modifier: Modifier, onClick: () -> Unit) {
    val s = RoundedCornerShape(20.dp)
    Row(
        modifier.clip(s).background(CARD).border(1.dp, if (g.live) Color(0xFFC084FC) else EDGE, s)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(46.dp).clip(CircleShape).background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
            Text(g.emoji, fontSize = 24.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(g.title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(g.desc, fontSize = 12.sp, color = SOFT)
        }
        Text(if (g.live) "Main ›" else "🔒", fontSize = 13.sp, color = if (g.live) Color(0xFFC084FC) else SOFT, fontWeight = FontWeight.SemiBold)
    }
}

// ----------------------------------------------------------------------------
//  Lari Wajah
// ----------------------------------------------------------------------------

private class Obst(var x: Float, val w: Float, val h: Float)

/** Dunia game berukuran tinggi 240 satuan; lebar mengikuti layar. Semua dihitung dalam satuan itu. */
private class RunnerState(var hi: Int, val onHi: (Int) -> Unit) {
    val H = 240f
    val G = 196f      // posisi tanah
    val R = 26f       // jari-jari karakter
    val PX = 62f      // posisi x karakter
    var u = 1f
    var worldW = 600f
    var phase = 0     // 0 siap, 1 jalan, 2 game over
    var score = 0f
    var speed = 300f
    var hgt = 0f      // tinggi dari tanah
    var vy = 0f
    var spin = 0f
    var nextGap = 380f
    var groundOff = 0f
    var deadAt = 0L
    val obs = mutableListOf<Obst>()
    val clouds = floatArrayOf(80f, 260f, 450f)

    fun setSize(w: Float, h: Float) { u = h / H; worldW = w / u }

    private fun reset() {
        score = 0f; speed = 300f; hgt = 0f; vy = 0f; spin = 0f; nextGap = 380f; obs.clear()
    }

    fun tap() {
        when (phase) {
            0 -> { reset(); phase = 1 }
            1 -> if (hgt <= 0.5f) vy = 760f
            else -> if (System.currentTimeMillis() - deadAt > 400L) { reset(); phase = 1 }
        }
    }

    private fun die() {
        phase = 2
        deadAt = System.currentTimeMillis()
        val s = score.toInt()
        if (s > hi) { hi = s; onHi(s) }
    }

    fun step(dt: Float) {
        for (i in clouds.indices) {
            clouds[i] -= 18f * dt
            if (clouds[i] < -70f) clouds[i] = worldW + 70f
        }
        if (phase != 1) { groundOff += 60f * dt; return }

        speed = 300f + minOf(score * 0.35f, 320f)
        score += dt * 12f
        groundOff += speed * dt

        if (hgt > 0f || vy > 0f) {
            vy -= 2300f * dt
            hgt += vy * dt
            spin += 540f * dt
            if (hgt <= 0f) { hgt = 0f; vy = 0f; spin = 0f }
        }

        val it = obs.iterator()
        while (it.hasNext()) {
            val o = it.next()
            o.x -= speed * dt
            if (o.x + o.w < -20f) it.remove()
        }
        nextGap -= speed * dt
        if (nextGap <= 0f) {
            val wide = Random.nextFloat() < 0.35f
            obs.add(Obst(worldW + 20f, if (wide) 40f else 18f + Random.nextFloat() * 10f, 30f + Random.nextFloat() * 28f))
            nextGap = speed * 0.85f + 140f + Random.nextFloat() * 260f
        }

        // tabrakan: lingkaran karakter vs kotak rintangan
        val cx = PX
        val cy = G - R - hgt
        val r = R * 0.82f
        for (o in obs) {
            val l = o.x + 3f
            val rr = o.x + o.w - 3f
            val t = G - o.h + 3f
            val nx = cx.coerceIn(l, rr)
            val ny = cy.coerceIn(t, G)
            val dx = cx - nx
            val dy = cy - ny
            if (dx * dx + dy * dy < r * r) { die(); return }
        }
    }
}

private fun DrawScope.drawRunner(g: RunnerState, face: ImageBitmap) {
    val u = g.u
    fun c(v: Float) = v * u
    val soft = Color(0xFFB9A9E6)

    // awan
    for ((i, x) in g.clouds.withIndex()) {
        drawOval(Color(0x22FFFFFF), Offset(c(x), c(34f + i * 24f)), Size(c(64f), c(18f)))
    }
    // tanah + bintik yang bergerak
    drawLine(Color(0xFF8B5CF6), Offset(0f, c(g.G)), Offset(size.width, c(g.G)), c(2f))
    var gx = -(g.groundOff % 60f)
    while (gx < g.worldW) {
        drawLine(soft.copy(alpha = 0.5f), Offset(c(gx), c(g.G + 9f)), Offset(c(gx + 14f), c(g.G + 9f)), c(2f))
        gx += 60f
    }
    // rintangan (kaktus)
    val cactus = Color(0xFF34D399)
    for (o in g.obs) {
        drawRoundRect(cactus, Offset(c(o.x), c(g.G - o.h)), Size(c(o.w), c(o.h)), CornerRadius(c(minOf(o.w, 14f) / 2f)))
        drawRoundRect(cactus, Offset(c(o.x - 6f), c(g.G - o.h * 0.68f)), Size(c(9f), c(o.h * 0.28f)), CornerRadius(c(4f)))
        drawRoundRect(cactus, Offset(c(o.x + o.w - 3f), c(g.G - o.h * 0.52f)), Size(c(9f), c(o.h * 0.26f)), CornerRadius(c(4f)))
    }
    // karakter: foto wajah bulat, berputar saat loncat
    val cx = c(g.PX)
    val cy = c(g.G - g.R - g.hgt)
    val rad = c(g.R)
    withTransform({ rotate(g.spin, Offset(cx, cy)) }) {
        val circle = Path().apply { addOval(Rect(Offset(cx - rad, cy - rad), Size(rad * 2f, rad * 2f))) }
        clipPath(circle) {
            drawImage(
                face,
                srcOffset = IntOffset.Zero, srcSize = IntSize(face.width, face.height),
                dstOffset = IntOffset((cx - rad).toInt(), (cy - rad).toInt()),
                dstSize = IntSize((rad * 2f).toInt(), (rad * 2f).toInt()),
                filterQuality = FilterQuality.Medium
            )
        }
        drawCircle(Color.White, rad, Offset(cx, cy), style = Stroke(c(2.5f)))
    }
}

@Composable
private fun RunnerScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val face = ImageBitmap.imageResource(R.drawable.game_face)
    val g = remember {
        val sp = ctx.getSharedPreferences("games", Context.MODE_PRIVATE)
        RunnerState(sp.getInt("runner_hi", 0)) { sp.edit().putInt("runner_hi", it).apply() }
    }
    var tick by remember { mutableIntStateOf(0) }
    var phaseUi by remember { mutableIntStateOf(0) }
    val scoreUi by remember { derivedStateOf { tick.let { g.score.toInt() } } }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (last != 0L) g.step(((now - last) / 1_000_000_000f).coerceAtMost(0.033f))
            last = now
            if (phaseUi != g.phase) phaseUi = g.phase
            tick += 1
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) }
            Spacer(Modifier.weight(1f))
            Text("HI ${maxOf(g.hi, 0)}   $scoreUi", fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(8.dp))
        val shape = RoundedCornerShape(20.dp)
        Box(
            Modifier.fillMaxWidth().height(260.dp).clip(shape).background(CARD).border(1.dp, EDGE, shape)
                .onSizeChanged { g.setSize(it.width.toFloat(), it.height.toFloat()) }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { g.tap() }
        ) {
            Canvas(Modifier.fillMaxSize()) {
                if (tick >= 0) drawRunner(g, face) // baca tick supaya digambar ulang tiap frame
            }
            if (phaseUi == 0) {
                Text("Tap untuk mulai", Modifier.align(Alignment.Center), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            if (phaseUi == 2) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("GAME OVER", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    Text("Skor $scoreUi", fontSize = 15.sp, color = SOFT)
                    Spacer(Modifier.height(6.dp))
                    Text("Tap untuk main lagi", fontSize = 14.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Tap layar untuk loncat. Makin lama makin cepat, jadi jangan sampai nabrak kaktus!",
            fontSize = 12.sp, color = SOFT, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
        )
    }
}
