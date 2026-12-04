package com.mltracker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val loc = Locale("id", "ID")
private val dFmt = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", loc)
private val topFmt = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", loc)
private val sFmt = DateTimeFormatter.ofPattern("d MMM", loc)
private val mFmt = DateTimeFormatter.ofPattern("MMMM yyyy", loc)
private val startFmt = DateTimeFormatter.ofPattern("d MMMM yyyy", loc)
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val clockFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

private val CARD = Color(0xB31A1240)
private val EDGE = Color(0x998B5CF6)
private val SOFT = Color(0xFFC4B5FD)
private val GREEN = Color(0xFF34D399)

fun fmt(ms: Long): String {
    val h = ms / 3_600_000
    val m = (ms / 60_000) % 60
    return when {
        h == 0L && m == 0L -> "0 jam"
        h == 0L -> "$m menit"
        m == 0L -> "$h jam"
        else -> "$h jam $m menit"
    }
}

fun fmtShort(ms: Long): String {
    val h = ms / 3_600_000
    val m = (ms / 60_000) % 60
    return if (h > 0) "${h}j ${m}m" else "${m}m"
}

fun hm(ms: Long): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime().format(timeFmt)

fun monday(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

class DayHist(val date: LocalDate, val total: Long, val sessions: List<LongArray>)

class Snap(
    val granted: Boolean, val playing: Boolean, val start: LocalDate,
    val today: Long, val week: Long, val month: Long,
    val last: Triple<LocalDate, Long, Long>?,
    val days: List<Pair<LocalDate, Long?>>, val hist: List<DayHist>
)

fun load(ctx: Context, nav: Int, tab: Int, weekStart: LocalDate, month: YearMonth): Snap {
    val today = LocalDate.now()
    val start = Tracker.startDate(ctx)
    fun dm(d: LocalDate): Long? =
        if (d.isBefore(start) || d.isAfter(today)) null else Tracker.dayMillis(ctx, d)

    val todayMs = dm(today) ?: 0L
    val week = (0..6).mapNotNull { dm(monday(today).plusDays(it.toLong())) }.sum()
    val mon = (1..today.dayOfMonth).mapNotNull { dm(today.withDayOfMonth(it)) }.sum()

    var last: Triple<LocalDate, Long, Long>? = null
    for (i in 0..7) {
        val d = today.minusDays(i.toLong())
        val s = Tracker.daySessions(ctx, d).filter { it[1] - it[0] >= 60_000 }
        if (s.isNotEmpty()) { last = Triple(d, s.last()[0], s.last()[1]); break }
    }

    val days = if (nav == 1) {
        val range = if (tab == 0) (0..6).map { weekStart.plusDays(it.toLong()) }
        else (1..month.lengthOfMonth()).map { month.atDay(it) }
        range.map { it to dm(it) }
    } else emptyList()

    val hist = if (nav == 2) {
        (0..30).map { today.minusDays(it.toLong()) }.filter { !it.isBefore(start) }.mapNotNull { d ->
            val t = dm(d) ?: 0L
            if (t > 0) DayHist(d, t, Tracker.daySessions(ctx, d).filter { it[1] - it[0] >= 60_000 }.reversed())
            else null
        }
    } else emptyList()

    return Snap(Tracker.hasPermission(ctx), Tracker.isPlayingNow(ctx), start,
        todayMs, week, mon, last, days, hist)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncWorker.schedule(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8B5CF6))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0720), contentColor = Color.White) { Screen() }
            }
        }
    }
}

@Composable
fun Glass(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.clip(shape).background(CARD).border(1.dp, EDGE, shape).padding(16.dp), content = content)
}

@Composable
fun Screen() {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    var nav by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }
    var weekStart by remember { mutableStateOf(monday(today)) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var tick by remember { mutableIntStateOf(0) }
    var snap by remember { mutableStateOf<Snap?>(null) }
    val icon = remember {
        try { ctx.packageManager.getApplicationIcon(Tracker.PKG).toBitmap(160, 160).asImageBitmap() }
        catch (e: Exception) { null }
    }

    LaunchedEffect(Unit) { while (true) { delay(15_000); tick++ } }
    LaunchedEffect(nav, tab, weekStart, month, tick) {
        snap = withContext(Dispatchers.IO) { Tracker.sync(ctx); load(ctx, nav, tab, weekStart, month) }
    }

    ProvideTextStyle(TextStyle(color = Color.White, shadow = Shadow(Color(0xAAA78BFA), Offset.Zero, 14f))) {
    Box(Modifier.fillMaxSize()) {
        Image(painterResource(R.drawable.bg_ungu), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x220B0720), Color(0xDD0B0720)))))
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.weight(1f)) {
                val s = snap
                if (s != null) when (nav) {
                    0 -> Home(s, tick, icon, onStat = { tab = it; nav = 1 }, onAll = { nav = 2 })
                    1 -> Stats(s, tab, { tab = it }, weekStart, { weekStart = it }, month, { month = it })
                    else -> History(s, icon)
                }
            }
            NavigationBar(containerColor = Color(0xEE120A2E)) {
                listOf("🏠" to "Beranda", "📊" to "Statistik", "🕒" to "Riwayat").forEachIndexed { i, (e, l) ->
                    NavigationBarItem(
                        selected = nav == i, onClick = { nav = i },
                        icon = { Text(e, fontSize = 20.sp) }, label = { Text(l) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = Color(0xFF4C2A9A),
                            selectedTextColor = Color.White, unselectedTextColor = SOFT
                        )
                    )
                }
            }
        }
    }
    }
}

@Composable
fun Clock() {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) { now = LocalDateTime.now(); delay(1000 - System.currentTimeMillis() % 1000) }
    }
    val pulse = rememberInfiniteTransition(label = "glow").animateFloat(
        10f, 26f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "p")
    Column {
        Text(now.format(clockFmt), fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Color(0xFFF3E8FF),
            style = TextStyle(shadow = Shadow(Color(0xFFC4B5FD), Offset.Zero, pulse.value)))
        Text(now.format(topFmt), fontSize = 13.sp, color = SOFT)
    }
}

@Composable
fun Title() {
    val pulse = rememberInfiniteTransition(label = "glow2").animateFloat(
        18f, 40f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "p2")
    val glow = TextStyle(shadow = Shadow(Color(0xFFA78BFA), Offset.Zero, pulse.value))
    Column(Modifier.padding(top = 8.dp)) {
        Text("Lexiaa", fontSize = 54.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Bold, color = Color(0xFFF3E8FF), style = glow)
        Text("Time ML", fontSize = 40.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Bold, color = Color(0xFFF3E8FF), style = glow)
        Text("— Track Your ML Playtime —", fontSize = 13.sp, color = SOFT, fontStyle = FontStyle.Italic)
        Spacer(Modifier.height(70.dp))
    }
}

@Composable
fun Home(s: Snap, tick: Int, icon: ImageBitmap?, onStat: (Int) -> Unit, onAll: () -> Unit) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Clock() }
        item { Title() }
        if (!s.granted) item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Izin Usage Access belum aktif. Aktifkan untuk \"ML Time Tracker\".")
                Spacer(Modifier.height(8.dp))
                Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Buka Pengaturan") }
            }
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("🎮 Playtime Hari Ini", color = SOFT)
                        Text(fmt(s.today), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("≈ ${s.today / 60_000} menit", fontSize = 13.sp, color = SOFT)
                        if (s.playing) Text("🟢 Lagi main ML...", fontSize = 13.sp, color = GREEN)
                    }
                    if (icon != null) Image(icon, null, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)))
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Glass(Modifier.weight(1f)) {
                    Text("📅 Total Perminggu", fontSize = 13.sp, color = SOFT)
                    Text(fmt(s.week), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onStat(0) }) { Text("Lihat Detail", fontSize = 12.sp) }
                }
                Glass(Modifier.weight(1f)) {
                    Text("🗓️ Total 1 Bulan", fontSize = 13.sp, color = SOFT)
                    Text(fmt(s.month), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onStat(1) }) { Text("Lihat Detail", fontSize = 12.sp) }
                }
            }
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Text("✦  “Main secukupnya, jangan sampai lupa waktu, ya!”", fontStyle = FontStyle.Italic, color = SOFT)
            }
        }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🕒 Aktivitas Terakhir", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    TextButton(onClick = onAll) { Text("Lihat Semua ›") }
                }
                val l = s.last
                if (l == null) Text("Belum ada sesi main tercatat.", color = SOFT)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Image(icon, null, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Main ML", fontWeight = FontWeight.Bold)
                        val day = if (l.first == LocalDate.now()) "Hari ini" else l.first.format(sFmt)
                        Text("$day, ${hm(l.second)} – ${hm(l.third)}", fontSize = 13.sp, color = SOFT)
                    }
                    Text(fmtShort(l.third - l.second), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun Stats(
    s: Snap, tab: Int, onTab: (Int) -> Unit,
    weekStart: LocalDate, onWeek: (LocalDate) -> Unit,
    month: YearMonth, onMonth: (YearMonth) -> Unit
) {
    val today = LocalDate.now()
    val valid = s.days.mapNotNull { it.second }
    val total = valid.sum()
    val avg = if (valid.isEmpty()) 0L else total / valid.size
    val best = valid.maxOrNull() ?: 0L
    val canPrev = if (tab == 0) weekStart.isAfter(monday(s.start)) else month.isAfter(YearMonth.from(s.start))
    val canNext = if (tab == 0) !weekStart.plusDays(7).isAfter(today) else month.isBefore(YearMonth.now())
    val label = if (tab == 0) {
        val end = weekStart.plusDays(6)
        "${weekStart.format(sFmt)} – ${end.format(sFmt)} ${end.year}"
    } else month.format(mFmt).replaceFirstChar { it.uppercase() }

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = Color.White) {
            Tab(selected = tab == 0, onClick = { onTab(0) }, text = { Text("Mingguan") })
            Tab(selected = tab == 1, onClick = { onTab(1) }, text = { Text("Bulanan") })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("Dihitung sejak ${s.start.format(startFmt)}", fontSize = 12.sp, color = SOFT) }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (tab == 0) onWeek(weekStart.minusWeeks(1)) else onMonth(month.minusMonths(1))
                    }, enabled = canPrev) { Text("◀") }
                    Text(label, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center)
                    TextButton(onClick = {
                        if (tab == 0) onWeek(weekStart.plusWeeks(1)) else onMonth(month.plusMonths(1))
                    }, enabled = canNext) { Text("▶") }
                }
            }
            item {
                Glass(Modifier.fillMaxWidth()) {
                    Text(if (tab == 0) "Total minggu ini" else "Total bulan ini", fontSize = 13.sp, color = SOFT)
                    Text(fmt(total), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Rata-rata/hari: ${fmt(avg)}")
                    Text("Hari terlama: ${fmt(best)}")
                }
            }
            items(s.days.filter { tab == 0 || it.second != null }) { (date, ms) ->
                Glass(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(date.format(dFmt), Modifier.weight(1f), fontWeight = if (date == today) FontWeight.Bold else FontWeight.Normal)
                        Text(if (ms == null) "–" else fmt(ms), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun History(s: Snap, icon: ImageBitmap?) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Riwayat", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        if (s.hist.isEmpty()) item { Text("Belum ada riwayat main.", color = SOFT) }
        items(s.hist) { h ->
            Glass(Modifier.fillMaxWidth()) {
                Row {
                    Text(h.date.format(dFmt), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    Text(fmt(h.total), color = SOFT)
                }
                h.sessions.forEach { x ->
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (icon != null) Image(icon, null, Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)))
                        Text("  ${hm(x[0])} – ${hm(x[1])}", Modifier.weight(1f))
                        Text(fmtShort(x[1] - x[0]), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
