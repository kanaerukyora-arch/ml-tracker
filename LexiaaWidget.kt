package com.mltracker

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val lwClock = DateTimeFormatter.ofPattern("HH:mm:ss")
private val lwDate = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale("id", "ID"))
private val lwDateLong = DateTimeFormatter.ofPattern("EEEE, dd MMMM yyyy", Locale("id", "ID"))
private val LW_PURPLE = Color(0xFFC084FC)
private val LW_DARK_TEXT = Color(0xFF1A0F3D)

/** Menu "Lexiaa Widget": pilih tema jam, tekan Terapkan, konfirmasi, lalu widget dipasang ke layar HP. */
@Composable
fun LexiaaWidgetScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val themes = remember { WidgetThemes.available(ctx) }
    val cats = remember {
        listOf("Semua") + WidgetThemes.CATS.drop(1).filter { c -> themes.any { it.cat == c } }
    }
    var cat by remember { mutableStateOf("Semua") }
    var sel by remember { mutableStateOf(themes.first().id) }
    var ask by remember { mutableStateOf(false) }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val previews = remember { mutableStateMapOf<String, ImageBitmap>() }
    val city = remember { WidgetCity.name() }

    LaunchedEffect(Unit) { while (true) { now = LocalDateTime.now(); delay(1000) } }
    LaunchedEffect(Unit) {
        for (t in themes) {
            val b = withContext(Dispatchers.Default) {
                try { WidgetArt.preview(ctx, t, 480, 240) } catch (e: Exception) { null }
            }
            if (b != null) previews[t.id] = b.asImageBitmap()
        }
    }

    val picked = themes.firstOrNull { it.id == sel } ?: themes.first()
    val shown = if (cat == "Semua") themes else themes.filter { it.cat == cat }
    val timeText = now.format(lwClock)
    val dateText = now.format(lwDate)

    if (ask) {
        Dialog(onDismissRequest = { ask = false }) {
            Glass(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    ThemeArt(picked, previews[picked.id], timeText, dateText, city, 17.sp, Modifier.fillMaxWidth(0.8f).clip(RoundedCornerShape(14.dp)))
                    Spacer(Modifier.height(12.dp))
                    Text("Tambahkan Widget", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Tambahkan widget ${picked.name} ini ke layar HP kamu?",
                        fontSize = 14.sp, color = SOFT, textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(onClick = { ask = false }, modifier = Modifier.weight(1f)) {
                            Text("Lain kali", color = SOFT)
                        }
                        Button(
                            onClick = {
                                ask = false
                                val ok = LexiaaClockWidget.requestPin(ctx, picked)
                                val msg = if (ok) "Konfirmasi di layar, lalu atur posisi widget di beranda."
                                else "HP ini tidak mendukung pasang otomatis. Tekan lama layar utama > Widget > ${if (picked.frames != null) "Lexiaa Karakter" else "Lexiaa Widget"}."
                                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Iya") }
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) }
                    Text(
                        "Widget", fontSize = 38.sp, fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic
                    )
                    Text(
                        "Pilih widget favoritmu untuk ditampilkan di beranda.",
                        fontSize = 14.sp, color = SOFT, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic
                    )
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) { KuotaWidgetCard() }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in cats) CatChip(c, c == cat) { cat = c }
                }
            }
            items(shown, key = { it.id }) { t ->
                ThemeCard(t, previews[t.id], t.id == sel, timeText, dateText, city) { sel = t.id }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Glass(Modifier.fillMaxWidth()) {
                    Text(
                        "Widget akan menampilkan jam (detik, menit, jam) serta tanggal dan lokasi kamu secara real-time.",
                        fontSize = 12.sp, color = SOFT
                    )
                }
            }
        }
        val bs = RoundedCornerShape(28.dp)
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(54.dp)
                .clip(bs).background(Brush.horizontalGradient(listOf(Color(0xFF6D28D9), Color(0xFF8B5CF6))))
                .border(1.dp, EDGE, bs).clickable { ask = true },
            contentAlignment = Alignment.Center
        ) { Text("✓  Terapkan Widget", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun CatChip(label: String, on: Boolean, onClick: () -> Unit) {
    val s = RoundedCornerShape(50)
    Box(
        Modifier.clip(s)
            .then(if (on) Modifier.background(Brush.horizontalGradient(listOf(Color(0xFF6D28D9), Color(0xFF8B5CF6)))) else Modifier.background(CARD))
            .border(1.dp, if (on) LW_PURPLE else EDGE, s)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp)
    ) { Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium) }
}

/** Gambar tema 2:1 dengan jam/tanggal/kota di sisi kanan (mirip tampilan widget aslinya). */
@Composable
private fun ThemeArt(
    t: WTheme, bmp: ImageBitmap?, time: String, date: String, city: String,
    timeSize: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier
) {
    val tc = if (t.dark) LW_DARK_TEXT else Color.White
    val noGlow = if (t.dark) TextStyle(shadow = Shadow(Color.Transparent, Offset.Zero, 0f)) else TextStyle()
    if (t.frames != null) { CharArt(t, bmp, time, date, modifier); return }
    Box(modifier.aspectRatio(2f).background(Color(0xFF1A0F3D))) {
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 10.dp), horizontalAlignment = Alignment.End) {
            Text(
                time, fontSize = timeSize, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
                fontStyle = FontStyle.Italic, color = tc, maxLines = 1, softWrap = false, style = noGlow
            )
            Text(
                date, fontSize = (timeSize.value * 0.48f).sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                color = tc, maxLines = 1, softWrap = false, style = noGlow
            )
            Text(
                "● $city", fontSize = (timeSize.value * 0.48f).sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                color = tc.copy(alpha = 0.85f), maxLines = 1, softWrap = false, style = noGlow
            )
        }
    }
}

/** Pratinjau tema karakter: frame transparan + jam/tanggal/kota di posisi panelnya. */
@Composable
private fun CharArt(t: WTheme, bmp: ImageBitmap?, time: String, date: String, modifier: Modifier = Modifier) {
    val boxes = t.boxes ?: return
    val clk = t.clock
    val dateLong = remember(date) { LocalDateTime.now().format(lwDateLong) }
    val place = remember { WidgetCity.full() }
    val twoBoxes = clk != null && boxes.size == 2
    val texts = if (twoBoxes) listOf(dateLong, place) else listOf(time, dateLong, place)
    val ctx = LocalContext.current
    val serif = t.id == "char_butterfly" || clk != null
    val density = LocalDensity.current
    BoxWithConstraints(modifier.aspectRatio(t.aw.toFloat() / t.ah.toFloat()).background(Color(0xFF1A0F3D))) {
        val w = maxWidth
        val h = maxHeight
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        boxes.forEachIndexed { i, b ->
            val bw = w * (b[2] - b[0])
            val bh = h * (b[3] - b[1])
            val size = minOf(bh * 0.6f, bw / (texts[i].length.coerceAtLeast(1) * 0.55f))
            Box(
                Modifier.offset(x = w * b[0], y = h * b[1]).size(bw, bh),
                contentAlignment = if (twoBoxes) Alignment.CenterStart else Alignment.Center
            ) {
                Text(
                    texts[i], fontSize = with(density) { size.toSp() }, color = Color.White,
                    fontWeight = if (i == 0 && !twoBoxes) FontWeight.Bold else FontWeight.Medium,
                    fontFamily = if (serif) FontFamily.Serif else FontFamily.SansSerif,
                    fontStyle = if (!serif && t.id != "char_pink") FontStyle.Italic else FontStyle.Normal,
                    maxLines = 1, softWrap = false
                )
            }
        }
        if (clk != null) {
            // jarum analog berputar sesuai waktu sekarang (pratinjau di app ikut berdetik tiap detik)
            val n = remember(time) { LocalDateTime.now() }
            val sec = n.second.toFloat()
            val min = n.minute + sec / 60f
            val hr = (n.hour % 12) + min / 60f
            Box(Modifier.offset(x = w * clk[0], y = h * clk[1]).size(w * clk[2], h * clk[3])) {
                fun hand(part: String, fallback: Int): Int =
                    ctx.resources.getIdentifier(t.hands + "_" + part, "drawable", ctx.packageName).takeIf { it != 0 } ?: fallback
                Image(painterResource(hand("hour", R.drawable.wt_ana_hand_hour)), null, Modifier.fillMaxSize().rotate(hr * 30f))
                Image(painterResource(hand("minute", R.drawable.wt_ana_hand_minute)), null, Modifier.fillMaxSize().rotate(min * 6f))
                Image(painterResource(hand("second", R.drawable.wt_ana_hand_second)), null, Modifier.fillMaxSize().rotate(sec * 6f))
            }
        }
    }
}

@Composable
private fun ThemeCard(
    t: WTheme, bmp: ImageBitmap?, picked: Boolean, time: String, date: String, city: String, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.clip(shape).background(CARD)
            .border(if (picked) 2.dp else 1.dp, if (picked) LW_PURPLE else EDGE, shape)
            .clickable(onClick = onClick)
    ) {
        ThemeArt(t, bmp, time, date, city, 19.sp, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(18.dp).clip(CircleShape).border(1.5.dp, if (picked) LW_PURPLE else SOFT, CircleShape),
                contentAlignment = Alignment.Center
            ) { if (picked) Box(Modifier.size(9.dp).clip(CircleShape).background(LW_PURPLE)) }
            Spacer(Modifier.width(8.dp))
            Text(t.name, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
            if (picked) Text("✓", fontSize = 13.sp, color = LW_PURPLE, fontWeight = FontWeight.Bold)
        }
    }
}
