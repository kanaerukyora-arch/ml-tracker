package com.mltracker

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

// ============================================================================
//  Game "Gabung Foto" (merge game papan kolom).
//  Foto level 1-3 jatuh satu-satu. Foto sama yang saling nempel (atas/bawah/kiri/kanan)
//  digabung jadi 1 foto level berikutnya kalau jumlahnya cukup.
//  Foto: res/drawable-nodpi/merge_1.jpg ... merge_8.jpg (urutan = level 1 sampai 8).
//
//  Mau ubah aturan? Cukup edit angka-angka di bawah ini:
//   - MG_COLS / MG_ROWS : ukuran papan
//   - MG_NEED[l]        : jumlah foto level l yang dibutuhkan agar jadi level l+1
//   - MG_GAIN[l]        : skor dasar saat terbentuk foto level l
//   - mgRandLevel()     : peluang level yang jatuh
//  Kalau jumlah level diubah, ganti MG_MAXLV dan tambah/kurangi foto + isi array.
// ============================================================================

private const val MG_COLS = 6
private const val MG_ROWS = 8
private const val MG_MAXLV = 8
private val MG_NEED = intArrayOf(0, 6, 4, 4, 3, 3, 3, 2)               // index = level (1..7)
private val MG_GAIN = intArrayOf(0, 0, 20, 50, 100, 200, 400, 800, 1600) // index = level hasil (2..8)
private const val MG_MAX_BONUS = 5000
private const val MG_MERGE_T = 0.24f
private const val MG_GRAV_T = 0.16f

private val MG_LV_COLORS = arrayOf(
    Color(0xFF9CA3AF),
    Color(0xFF94A3B8), Color(0xFF34D399), Color(0xFF38BDF8), Color(0xFFA78BFA),
    Color(0xFFF472B6), Color(0xFFFB923C), Color(0xFFFACC15), Color(0xFFF87171)
)
private val MG_DR = intArrayOf(-1, 1, 0, 0)
private val MG_DC = intArrayOf(0, 0, -1, 1)

/** Level yang jatuh: Lv1 paling sering, lalu Lv2, lalu Lv3. */
private fun mgRandLevel(): Int {
    val r = Random.nextInt(100)
    return if (r < 60) 1 else if (r < 88) 2 else 3
}

private class MgMerge(val cells: List<Int>, val tr: Int, val tc: Int, val lv: Int)

private class MgState(var hi: Int, val onHi: (Int) -> Unit) {
    val grid = Array(MG_ROWS) { IntArray(MG_COLS) }
    val fell = Array(MG_ROWS) { IntArray(MG_COLS) }
    var cellPx = 1f
    var cur = 1
    var next = 1
    var col = MG_COLS / 2
    var phase = 0        // 0 bidik, 1 jatuh, 2 gabung, 3 turun (gravitasi), 4 game over
    var started = false
    var score = 0
    var best = 1
    var fy = -1f
    var vFall = 0f
    var tr = 0
    var tc = 0
    var fr = -1          // posisi foto "fokus" (yang barusan jatuh / hasil gabungan terakhir)
    var fc = -1
    var chain = 0
    var t = 0f
    var mg: MgMerge? = null
    var popR = -1
    var popC = -1
    var popT = 9f
    var banner = ""
    var bannerT = 0f
    var overT = 0f

    init { reset() }

    fun reset() {
        for (r in 0 until MG_ROWS) for (c in 0 until MG_COLS) { grid[r][c] = 0; fell[r][c] = 0 }
        cur = mgRandLevel(); next = mgRandLevel()
        col = MG_COLS / 2
        phase = 0; score = 0; best = 1; chain = 0; t = 0f; mg = null
        fr = -1; fc = -1; popT = 9f; banner = ""; bannerT = 0f; overT = 0f
    }

    fun commit() {
        if (score > hi) { hi = score; onHi(hi) }
    }

    fun setColFromX(x: Float) {
        if (phase != 0) return
        col = (x / cellPx).toInt().coerceIn(0, MG_COLS - 1)
    }

    fun landingRow(c: Int): Int {
        var r = MG_ROWS - 1
        while (r >= 0 && grid[r][c] != 0) r--
        return r
    }

    fun drop() {
        if (phase == 4) { if (overT > 0.7f) reset(); return }
        if (phase != 0) return
        val r = landingRow(col)
        if (r < 0) return
        started = true
        tr = r; tc = col; fy = -1f; vFall = 10f; chain = 0
        phase = 1
    }

    fun step(dt: Float) {
        if (bannerT > 0f) bannerT -= dt
        if (popT < 1f) popT += dt
        when (phase) {
            1 -> {
                vFall += 90f * dt
                fy += vFall * dt
                if (fy >= tr) {
                    fy = tr.toFloat()
                    grid[tr][tc] = cur
                    fr = tr; fc = tc
                    startCheck()
                }
            }
            2 -> {
                t += dt
                if (t >= MG_MERGE_T) finishMerge()
            }
            3 -> {
                t += dt
                if (t >= MG_GRAV_T) {
                    for (r in 0 until MG_ROWS) for (c in 0 until MG_COLS) fell[r][c] = 0
                    startCheck()
                }
            }
            4 -> overT += dt
        }
    }

    /** Cari kelompok yang boleh digabung. Prioritas: kelompok yang memuat foto fokus. */
    private fun findMerge(): MgMerge? {
        val seen = Array(MG_ROWS) { BooleanArray(MG_COLS) }
        var chosen: MgMerge? = null
        for (r in MG_ROWS - 1 downTo 0) {
            for (c in 0 until MG_COLS) {
                val lv = grid[r][c]
                if (lv == 0 || lv >= MG_MAXLV || seen[r][c]) continue
                val q = ArrayList<Int>()
                q.add(r * MG_COLS + c)
                seen[r][c] = true
                var h = 0
                while (h < q.size) {
                    val p = q[h]; h++
                    val pr = p / MG_COLS
                    val pc = p % MG_COLS
                    for (d in 0..3) {
                        val nr = pr + MG_DR[d]
                        val nc = pc + MG_DC[d]
                        if (nr < 0 || nr >= MG_ROWS || nc < 0 || nc >= MG_COLS) continue
                        if (seen[nr][nc] || grid[nr][nc] != lv) continue
                        seen[nr][nc] = true
                        q.add(nr * MG_COLS + nc)
                    }
                }
                if (q.size >= MG_NEED[lv]) {
                    if (fr >= 0 && q.contains(fr * MG_COLS + fc)) {
                        return MgMerge(q, fr, fc, lv + 1)
                    }
                    if (chosen == null) {
                        // tidak ada foto fokus di kelompok ini: hasil di sel paling bawah, lalu paling kiri
                        var tgt = q[0]
                        for (p in q) {
                            val better = p / MG_COLS > tgt / MG_COLS ||
                                (p / MG_COLS == tgt / MG_COLS && p % MG_COLS < tgt % MG_COLS)
                            if (better) tgt = p
                        }
                        chosen = MgMerge(q, tgt / MG_COLS, tgt % MG_COLS, lv + 1)
                    }
                }
            }
        }
        return chosen
    }

    private fun startCheck() {
        val m = findMerge()
        if (m == null) { endTurn(); return }
        mg = m
        chain += 1
        t = 0f
        phase = 2
    }

    private fun finishMerge() {
        val m = mg ?: run { endTurn(); return }
        for (p in m.cells) grid[p / MG_COLS][p % MG_COLS] = 0
        grid[m.tr][m.tc] = m.lv
        fr = m.tr; fc = m.tc
        score += MG_GAIN[m.lv] * chain
        if (m.lv > best) best = m.lv
        popR = m.tr; popC = m.tc; popT = 0f
        if (m.lv == MG_MAXLV) {
            score += MG_MAX_BONUS
            banner = "Level maksimal!  +$MG_MAX_BONUS"
            bannerT = 2.4f
        } else if (chain >= 2) {
            banner = "Beruntun ×$chain"
            bannerT = 1.0f
        }
        mg = null
        applyGravity()
    }

    private fun applyGravity() {
        var moved = false
        for (c in 0 until MG_COLS) {
            var w = MG_ROWS - 1
            for (r in MG_ROWS - 1 downTo 0) {
                if (grid[r][c] == 0) continue
                if (r != w) {
                    grid[w][c] = grid[r][c]
                    grid[r][c] = 0
                    fell[w][c] = w - r
                    if (fr == r && fc == c) fr = w
                    moved = true
                }
                w--
            }
        }
        if (moved) { t = 0f; phase = 3 } else startCheck()
    }

    private fun endTurn() {
        chain = 0
        fr = -1; fc = -1
        var full = true
        for (c in 0 until MG_COLS) if (grid[0][c] == 0) full = false
        if (full) {
            phase = 4; overT = 0f
            commit()
            return
        }
        cur = next
        next = mgRandLevel()
        if (grid[0][col] != 0) {
            var open = -1
            for (d in 1 until MG_COLS) {
                if (col - d >= 0 && grid[0][col - d] == 0) { open = col - d; break }
                if (col + d < MG_COLS && grid[0][col + d] == 0) { open = col + d; break }
            }
            if (open >= 0) col = open
        }
        phase = 0
    }
}

// ----------------------------------------------------------------------------
//  Gambar
// ----------------------------------------------------------------------------

private fun mgPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
    typeface = Typeface.DEFAULT_BOLD
}

/** Satu foto level [lv] di kotak (x, y) berukuran s, lengkap dengan bingkai warna dan lencana nomor level. */
private fun DrawScope.mgPhoto(
    img: ImageBitmap, lv: Int, x: Float, y: Float, s: Float,
    scale: Float, alpha: Float, paint: Paint
) {
    val pad = s * 0.05f
    val sz = (s - pad * 2f) * scale
    val ox = x + (s - sz) / 2f
    val oy = y + (s - sz) / 2f
    val rad = sz * 0.18f
    val path = Path().apply { addRoundRect(RoundRect(ox, oy, ox + sz, oy + sz, CornerRadius(rad))) }
    clipPath(path) {
        drawImage(
            image = img,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(img.width, img.height),
            dstOffset = IntOffset(ox.toInt(), oy.toInt()),
            dstSize = IntSize(sz.toInt(), sz.toInt()),
            alpha = alpha,
            filterQuality = FilterQuality.Medium
        )
    }
    val col = MG_LV_COLORS[lv]
    drawRoundRect(col.copy(alpha = alpha), Offset(ox, oy), Size(sz, sz), CornerRadius(rad), style = Stroke(width = s * 0.05f))
    val br = s * 0.15f
    val bc = Offset(ox + br + s * 0.03f, oy + br + s * 0.03f)
    drawCircle(col.copy(alpha = alpha), br, bc)
    drawIntoCanvas { c ->
        paint.color = android.graphics.Color.WHITE
        paint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        paint.textSize = br * 1.35f
        c.nativeCanvas.drawText(lv.toString(), bc.x, bc.y + paint.textSize * 0.35f, paint)
    }
}

private fun DrawScope.drawMg(g: MgState, imgs: Array<ImageBitmap>, paint: Paint) {
    val cell = size.width / MG_COLS
    val top = cell // baris paling atas dipakai untuk membidik
    drawRect(Color(0x33000000), Offset(0f, top), Size(size.width, size.height - top))
    val line = Color(0x1FFFFFFF)
    for (c in 1 until MG_COLS) drawLine(line, Offset(c * cell, top), Offset(c * cell, size.height), 1f)
    for (r in 1..MG_ROWS) drawLine(line, Offset(0f, top + r * cell), Offset(size.width, top + r * cell), 1f)
    drawLine(Color(0x99F87171), Offset(0f, top), Offset(size.width, top), 2f)

    if (g.phase == 0) {
        drawRect(Color(0x22C084FC), Offset(g.col * cell, top), Size(cell, size.height - top))
        val lr = g.landingRow(g.col)
        if (lr >= 0) mgPhoto(imgs[g.cur - 1], g.cur, g.col * cell, top + lr * cell, cell, 1f, 0.28f, paint)
    }

    val p3 = if (g.phase == 3) (g.t / MG_GRAV_T).coerceIn(0f, 1f) else 1f
    val mq = if (g.phase == 2) (g.t / MG_MERGE_T).coerceIn(0f, 1f) else 0f
    val mg = g.mg
    for (r in 0 until MG_ROWS) {
        for (c in 0 until MG_COLS) {
            val lv = g.grid[r][c]
            if (lv == 0) continue
            var rowF = r - g.fell[r][c] * (1f - p3 * p3)
            var colF = c.toFloat()
            var scale = 1f
            if (mg != null && mg.cells.contains(r * MG_COLS + c)) {
                val e = mq * mq
                rowF = r + (mg.tr - r) * e
                colF = c + (mg.tc - c) * e
                scale = 1f - 0.25f * mq
            }
            if (r == g.popR && c == g.popC && g.popT < 0.25f) {
                scale = 1f + 0.3f * sin(PI * g.popT / 0.25f).toFloat()
            }
            mgPhoto(imgs[lv - 1], lv, colF * cell, top + rowF * cell, cell, scale, 1f, paint)
        }
    }

    if (g.phase == 0) {
        mgPhoto(imgs[g.cur - 1], g.cur, g.col * cell, 0f, cell, 1f, 1f, paint)
    } else if (g.phase == 1) {
        mgPhoto(imgs[g.cur - 1], g.cur, g.tc * cell, top + g.fy * cell, cell, 1f, 1f, paint)
    }
}

@Composable
private fun MgThumb(img: ImageBitmap, lv: Int, dp: Dp) {
    val paint = remember { mgPaint() }
    Canvas(Modifier.size(dp)) { mgPhoto(img, lv, 0f, 0f, this.size.width, 1f, 1f, paint) }
}

// ----------------------------------------------------------------------------
//  Layar
// ----------------------------------------------------------------------------

@Composable
internal fun MergeScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val imgs = arrayOf(
        ImageBitmap.imageResource(R.drawable.merge_1),
        ImageBitmap.imageResource(R.drawable.merge_2),
        ImageBitmap.imageResource(R.drawable.merge_3),
        ImageBitmap.imageResource(R.drawable.merge_4),
        ImageBitmap.imageResource(R.drawable.merge_5),
        ImageBitmap.imageResource(R.drawable.merge_6),
        ImageBitmap.imageResource(R.drawable.merge_7),
        ImageBitmap.imageResource(R.drawable.merge_8)
    )
    val g = remember {
        val sp = ctx.getSharedPreferences("games", Context.MODE_PRIVATE)
        MgState(sp.getInt("merge_hi", 0)) { sp.edit().putInt("merge_hi", it).apply() }
    }
    val paint = remember { mgPaint() }
    var tick by remember { mutableIntStateOf(0) }
    var phaseUi by remember { mutableIntStateOf(0) }
    var scoreUi by remember { mutableIntStateOf(0) }
    var hiUi by remember { mutableIntStateOf(g.hi) }
    var nextUi by remember { mutableIntStateOf(g.next) }
    var bestUi by remember { mutableIntStateOf(1) }
    var bannerUi by remember { mutableStateOf("") }
    var startedUi by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { g.commit() } }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (last != 0L) g.step(((now - last) / 1_000_000_000f).coerceAtMost(0.033f))
            last = now
            if (phaseUi != g.phase) phaseUi = g.phase
            if (scoreUi != g.score) scoreUi = g.score
            if (hiUi != g.hi) hiUi = g.hi
            if (nextUi != g.next) nextUi = g.next
            if (bestUi != g.best) bestUi = g.best
            val b = if (g.bannerT > 0f) g.banner else ""
            if (bannerUi != b) bannerUi = b
            if (startedUi != g.started) startedUi = g.started
            tick += 1
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { g.commit(); onBack() }) { Text("‹ Back", color = SOFT) }
            Spacer(Modifier.weight(1f))
            Text("HI $hiUi   $scoreUi", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Berikutnya", fontSize = 12.sp, color = SOFT)
            Spacer(Modifier.width(8.dp))
            MgThumb(imgs[nextUi - 1], nextUi, 34.dp)
            Spacer(Modifier.weight(1f))
            Text("Level tertinggi: $bestUi / $MG_MAXLV", fontSize = 12.sp, color = SOFT)
        }

        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val cell = minOf(maxWidth / MG_COLS, maxHeight / (MG_ROWS + 1))
            val shape = RoundedCornerShape(16.dp)
            Box(
                Modifier.align(Alignment.TopCenter)
                    .size(cell * MG_COLS, cell * (MG_ROWS + 1))
                    .clip(shape).background(CARD).border(1.dp, EDGE, shape)
                    .onSizeChanged { g.cellPx = it.width / MG_COLS.toFloat() }
                    .pointerInput(Unit) { detectTapGestures(onTap = { g.drop() }) }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { o -> g.setColFromX(o.x) },
                            onDrag = { change, _ -> change.consume(); g.setColFromX(change.position.x) }
                        )
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    if (tick >= 0) drawMg(g, imgs, paint) // baca tick supaya digambar ulang tiap frame
                }
                if (phaseUi == 0 && !startedUi) {
                    Text(
                        "Geser untuk pilih kolom,\ntap untuk menjatuhkan",
                        Modifier.align(Alignment.Center), fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center
                    )
                }
                if (bannerUi.isNotEmpty()) {
                    Text(
                        bannerUi, Modifier.align(Alignment.TopCenter).padding(top = cell * 1.6f),
                        fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        color = Color(0xFFFACC15), textAlign = TextAlign.Center
                    )
                }
                if (phaseUi == 4) {
                    Box(Modifier.fillMaxSize().background(Color(0xAA0F0A24)), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("GAME OVER", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                            Text("Skor $scoreUi", fontSize = 15.sp, color = SOFT)
                            Spacer(Modifier.height(6.dp))
                            Text("Tap untuk main lagi", fontSize = 14.sp)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            for (lv in 1..MG_MAXLV) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    MgThumb(imgs[lv - 1], lv, 30.dp)
                    Text(if (lv < MG_MAXLV) "×${MG_NEED[lv]}" else "MAX", fontSize = 10.sp, color = SOFT)
                }
            }
        }
        Text(
            "Gabung foto sama yang menempel sebanyak angka di bawahnya.",
            fontSize = 11.sp, color = SOFT, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
    }
}
