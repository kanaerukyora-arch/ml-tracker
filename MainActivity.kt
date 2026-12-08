package com.mltracker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

internal val CARD = Color(0xB31A1240)
internal val EDGE = Color(0x998B5CF6)
internal val SOFT = Color(0xFFC4B5FD)
internal val GREEN = Color(0xFF34D399)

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

/** Data satu aplikasi. days/hist hanya diisi untuk aplikasi yang sedang dipilih di Statistik/Riwayat. */
class AppSnap(
    val playing: Boolean, val today: Long, val week: Long, val month: Long,
    val last: Triple<LocalDate, Long, Long>?,
    val days: List<Pair<LocalDate, Long?>>, val hist: List<DayHist>
)

class Snap(val granted: Boolean, val start: LocalDate, val ml: AppSnap, val tt: AppSnap) {
    fun of(app: PlayApp): AppSnap = if (app.isMl) ml else tt
}

fun load(ctx: Context, nav: Int, tab: Int, weekStart: LocalDate, month: YearMonth, sel: PlayApp): Snap {
    val today = LocalDate.now()
    val start = Tracker.startDate(ctx)

    fun build(app: PlayApp): AppSnap {
        fun dm(d: LocalDate): Long? =
            if (d.isBefore(start) || d.isAfter(today)) null else Tracker.dayMillis(ctx, d, app)

        val todayMs = dm(today) ?: 0L
        val week = (0..6).mapNotNull { dm(monday(today).plusDays(it.toLong())) }.sum()
        val mon = (1..today.dayOfMonth).mapNotNull { dm(today.withDayOfMonth(it)) }.sum()

        var last: Triple<LocalDate, Long, Long>? = null
        for (i in 0..7) {
            val d = today.minusDays(i.toLong())
            val s = Tracker.daySessions(ctx, d, app).filter { it[1] - it[0] >= 60_000 }
            if (s.isNotEmpty()) { last = Triple(d, s.last()[0], s.last()[1]); break }
        }

        val isSel = app.key == sel.key
        val days = if (nav == 1 && isSel) {
            val range = if (tab == 0) (0..6).map { weekStart.plusDays(it.toLong()) }
            else (1..month.lengthOfMonth()).map { month.atDay(it) }
            range.map { it to dm(it) }
        } else emptyList()

        val hist = if (nav == 2 && isSel) {
            (0..30).map { today.minusDays(it.toLong()) }.filter { !it.isBefore(start) }.mapNotNull { d ->
                val t = dm(d) ?: 0L
                if (t > 0) DayHist(d, t, Tracker.daySessions(ctx, d, app).filter { it[1] - it[0] >= 60_000 }.reversed())
                else null
            }
        } else emptyList()

        return AppSnap(Tracker.isPlayingNow(ctx, app), todayMs, week, mon, last, days, hist)
    }

    return Snap(Tracker.hasPermission(ctx), start, build(Apps.ML), build(Apps.TT))
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncWorker.schedule(this)
        Kuota.boot(this)
        StreakReminder.schedule(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8B5CF6))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0720), contentColor = Color.White) {
                    var splash by remember { mutableStateOf(true) }
                    LaunchedEffect(Unit) { delay(1500); splash = false }
                    val appCtx = LocalContext.current
                    var mode by remember { mutableStateOf(Cloud.mode(appCtx)) }
                    Box(Modifier.fillMaxSize()) {
                        if (mode == "none") AuthScreen(onDone = { mode = it })
                        else Screen(mode = mode, onMode = { mode = it })
                        AnimatedVisibility(visible = splash, exit = fadeOut(tween(600))) { Splash() }
                    }
                }
            }
        }
    }
}

@Composable
fun Splash() {
    val t = rememberInfiniteTransition(label = "splash")
    val scale by t.animateFloat(
        initialValue = 0.94f, targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse"
    )
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0720)), contentAlignment = Alignment.Center) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground), null,
            Modifier.fillMaxWidth().aspectRatio(1f).scale(scale)
        )
    }
}

enum class IcKind { Home, Chart, Clock, Cal, Game, Alarm, Trophy, User }

/** Icon garis neon (digambar sendiri, tanpa emoji) dengan efek glow. */
@Composable
fun Ic(kind: IcKind, sz: Dp = 20.dp, tint: Color = Color(0xFFE9D5FF)) {
    Canvas(Modifier.size(sz)) {
        val u = this.size.minDimension / 24f
        for (pass in 0..1) {
            val c = if (pass == 0) tint.copy(alpha = 0.28f) else tint
            val sw = (if (pass == 0) 5.5f else 2f) * u
            val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (kind) {
                IcKind.Home -> {
                    val roof = Path().apply {
                        moveTo(3f * u, 11f * u); lineTo(12f * u, 3.5f * u); lineTo(21f * u, 11f * u)
                    }
                    val wall = Path().apply {
                        moveTo(5.5f * u, 9.5f * u); lineTo(5.5f * u, 20f * u); lineTo(10f * u, 20f * u)
                        lineTo(10f * u, 14f * u); lineTo(14f * u, 14f * u); lineTo(14f * u, 20f * u)
                        lineTo(18.5f * u, 20f * u); lineTo(18.5f * u, 9.5f * u)
                    }
                    drawPath(roof, c, style = st)
                    drawPath(wall, c, style = st)
                }
                IcKind.Chart -> {
                    val w = sw * 1.5f
                    drawLine(c, Offset(6f * u, 20f * u), Offset(6f * u, 13f * u), w, StrokeCap.Round)
                    drawLine(c, Offset(12f * u, 20f * u), Offset(12f * u, 5f * u), w, StrokeCap.Round)
                    drawLine(c, Offset(18f * u, 20f * u), Offset(18f * u, 10f * u), w, StrokeCap.Round)
                }
                IcKind.Clock -> {
                    drawCircle(c, radius = 9f * u, center = Offset(12f * u, 12f * u), style = st)
                    drawLine(c, Offset(12f * u, 7f * u), Offset(12f * u, 12f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(12f * u, 12f * u), Offset(15.5f * u, 14f * u), sw, StrokeCap.Round)
                }
                IcKind.Cal -> {
                    drawRoundRect(c, topLeft = Offset(3.5f * u, 5.5f * u), size = Size(17f * u, 15f * u),
                        cornerRadius = CornerRadius(3f * u, 3f * u), style = st)
                    drawLine(c, Offset(3.5f * u, 10.5f * u), Offset(20.5f * u, 10.5f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(8f * u, 3f * u), Offset(8f * u, 7f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(16f * u, 3f * u), Offset(16f * u, 7f * u), sw, StrokeCap.Round)
                }
                IcKind.Alarm -> {
                    drawCircle(c, radius = 7.5f * u, center = Offset(12f * u, 13.5f * u), style = st)
                    drawLine(c, Offset(12f * u, 9.5f * u), Offset(12f * u, 13.5f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(12f * u, 13.5f * u), Offset(14.5f * u, 15f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(3.5f * u, 6f * u), Offset(6.5f * u, 3.5f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(20.5f * u, 6f * u), Offset(17.5f * u, 3.5f * u), sw, StrokeCap.Round)
                }
                IcKind.Trophy -> {
                    val cup = Path().apply {
                        moveTo(7f * u, 4f * u); lineTo(17f * u, 4f * u); lineTo(17f * u, 10f * u)
                        quadraticBezierTo(17f * u, 14.5f * u, 12f * u, 14.5f * u)
                        quadraticBezierTo(7f * u, 14.5f * u, 7f * u, 10f * u); close()
                    }
                    val hl = Path().apply {
                        moveTo(7f * u, 6f * u); lineTo(4.5f * u, 6f * u); lineTo(4.5f * u, 8.5f * u); lineTo(7f * u, 9.5f * u)
                    }
                    val hr = Path().apply {
                        moveTo(17f * u, 6f * u); lineTo(19.5f * u, 6f * u); lineTo(19.5f * u, 8.5f * u); lineTo(17f * u, 9.5f * u)
                    }
                    drawPath(cup, c, style = st)
                    drawPath(hl, c, style = st)
                    drawPath(hr, c, style = st)
                    drawLine(c, Offset(12f * u, 14.5f * u), Offset(12f * u, 18f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(8f * u, 20f * u), Offset(16f * u, 20f * u), sw, StrokeCap.Round)
                }
                IcKind.User -> {
                    drawCircle(c, radius = 4f * u, center = Offset(12f * u, 8f * u), style = st)
                    val body = Path().apply {
                        moveTo(4.5f * u, 20f * u)
                        quadraticBezierTo(4.5f * u, 13.5f * u, 12f * u, 13.5f * u)
                        quadraticBezierTo(19.5f * u, 13.5f * u, 19.5f * u, 20f * u)
                    }
                    drawPath(body, c, style = st)
                }
                IcKind.Game -> {
                    drawRoundRect(c, topLeft = Offset(2.5f * u, 7f * u), size = Size(19f * u, 11f * u),
                        cornerRadius = CornerRadius(5.5f * u, 5.5f * u), style = st)
                    drawLine(c, Offset(7f * u, 10.5f * u), Offset(7f * u, 14.5f * u), sw, StrokeCap.Round)
                    drawLine(c, Offset(5f * u, 12.5f * u), Offset(9f * u, 12.5f * u), sw, StrokeCap.Round)
                    drawCircle(c, radius = 1.1f * u, center = Offset(15.2f * u, 11.5f * u))
                    drawCircle(c, radius = 1.1f * u, center = Offset(18f * u, 13.5f * u))
                }
            }
        }
    }
}

@Composable
fun IconLabel(
    kind: IcKind, text: String, modifier: Modifier = Modifier,
    fontSize: TextUnit = TextUnit.Unspecified, color: Color = SOFT, bold: Boolean = false
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Ic(kind, 16.dp, color)
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = fontSize, color = color, fontWeight = if (bold) FontWeight.Bold else null)
    }
}

/** Titik hijau berdenyut pengganti emoji bulat hijau. */
@Composable
fun LiveDot() {
    val a by rememberInfiniteTransition(label = "live").animateFloat(
        0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Canvas(Modifier.size(12.dp)) {
        drawCircle(GREEN.copy(alpha = a * 0.35f), radius = this.size.minDimension / 2f)
        drawCircle(GREEN, radius = this.size.minDimension / 4.5f)
    }
}

/** Teks berkilau: cahaya putih menyapu teks + glow ungu. */
@Composable
fun shimmerStyle(
    glow: Color = Color(0xFFA78BFA), blur: Float = 18f,
    base: Color = Color(0xFFD8B4FE), hi: Color = Color.White,
    span: Float = 1200f, ms: Int = 2600
): TextStyle {
    val x by rememberInfiniteTransition(label = "shim").animateFloat(
        -400f, span, infiniteRepeatable(tween(ms, easing = LinearEasing)), label = "x")
    return TextStyle(
        brush = Brush.linearGradient(
            colors = listOf(base, base, hi, base, base),
            start = Offset(x, 0f), end = Offset(x + 400f, 0f)
        ),
        shadow = Shadow(glow, Offset.Zero, blur)
    )
}

@Composable
fun Glass(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.clip(shape).background(CARD).border(1.dp, EDGE, shape).padding(16.dp), content = content)
}

@Composable
fun Screen(mode: String, onMode: (String) -> Unit) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    var nav by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) } // 0 = tab biasa, 1 = Explore Features, 2 = Kalender, 3 = Lexiaa Widget, 4 = Virtual Pet, 5 = Game, 6 = Lexiaa Music
    var tab by remember { mutableIntStateOf(0) }
    var weekStart by remember { mutableStateOf(monday(today)) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var tick by remember { mutableIntStateOf(0) }
    var snap by remember { mutableStateOf<Snap?>(null) }
    var selApp by remember { mutableStateOf(Apps.ML) } // aplikasi yang dipilih di Statistik / Riwayat / Peringkat
    val loggedIn = mode == "user"
    var lb by remember { mutableStateOf<Map<String, List<LbRow>>>(emptyMap()) }
    var me by remember { mutableStateOf<Map<String, MyStats>>(emptyMap()) }
    var celebrate by remember { mutableStateOf<Pair<PlayApp, Int>?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val iconMl = remember {
        try { Apps.icon(ctx, Apps.ML)?.toBitmap(160, 160)?.asImageBitmap() } catch (e: Exception) { null }
    }
    val iconTt = remember {
        try { Apps.icon(ctx, Apps.TT)?.toBitmap(160, 160)?.asImageBitmap() } catch (e: Exception) { null }
    }

    LaunchedEffect(Unit) { while (true) { delay(15_000); tick++ } }
    LaunchedEffect(nav, tab, weekStart, month, tick, selApp) {
        snap = withContext(Dispatchers.IO) { Tracker.sync(ctx); load(ctx, nav, tab, weekStart, month, selApp) }
    }

    // Leaderboard + profil online (ML dan TikTok): dikirim/diambil tiap ~1 menit
    LaunchedEffect(tick / 4, mode, refreshKey) {
        val res = withContext(Dispatchers.IO) {
            if (loggedIn) { try { Cloud.pushDays(ctx) } catch (e: Exception) { } }
            val l = Apps.ALL.mapNotNull { a ->
                try { a.key to Cloud.leaderboard(a) } catch (e: Exception) { null }
            }.toMap()
            val m = if (loggedIn) Apps.ALL.mapNotNull { a ->
                try { a.key to Cloud.myStats(ctx, a) } catch (e: Exception) { null }
            }.toMap() else emptyMap()
            try { StreakWidget.refresh(ctx) } catch (e: Exception) { }
            Pair(l, m)
        }
        if (res.first.isNotEmpty()) lb = lb + res.first
        me = if (!loggedIn) emptyMap() else me + res.second
        if (loggedIn && Cloud.expired(ctx)) { Cloud.logout(ctx); onMode("none"); return@LaunchedEffect }
        val p = ctx.getSharedPreferences("online", Context.MODE_PRIVATE)
        for (a in Apps.ALL) {
            val st = res.second[a.key] ?: continue
            val ck = a.prefix + "celebrated"
            val last = p.getInt(ck, 0)
            if (st.streak < last) {
                p.edit().putInt(ck, if (st.streak >= 3) st.streak else 0).apply()
            } else if (st.streak >= 3 && st.streak > last) {
                p.edit().putInt(ck, st.streak).apply()
                celebrate = a to st.streak
            }
        }
    }

    val onRestore: (PlayApp) -> Unit = { app ->
        scope.launch {
            val ok = withContext(Dispatchers.IO) { try { Cloud.restore(ctx, app) } catch (e: Exception) { false } }
            Toast.makeText(ctx, if (ok) "Api ${app.name} dipulihkan!" else "Gagal memulihkan api ${app.name}", Toast.LENGTH_SHORT).show()
            refreshKey++
        }
    }

    BackHandler(enabled = page != 0) { page = if (page == 2 || page == 3 || page == 4 || page == 5 || page == 6 || page == 7) 1 else 0 }

    ProvideTextStyle(TextStyle(color = Color.White, shadow = Shadow(Color(0xAAA78BFA), Offset.Zero, 14f))) {
    Box(Modifier.fillMaxSize()) {
        celebrate?.let { c -> StreakCelebrate(c.second, c.first) { celebrate = null } }
        Image(painterResource(R.drawable.bg_ungu), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x220B0720), Color(0xDD0B0720)))))
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Box(Modifier.weight(1f)) {
                val s = snap
                if (page == 7) KuotaScreen(onBack = { page = 1 })
                else if (page == 6) MusicScreen(onBack = { page = 1 })
                else if (page == 5) GamesScreen(onBack = { page = 1 })
                else if (page == 4) VirtualPetScreen(onBack = { page = 1 })
                else if (page == 3) LexiaaWidgetScreen(onBack = { page = 1 })
                else if (page == 2) KalenderScreen(onBack = { page = 1 })
                else if (page == 1) ExploreScreen(onBack = { page = 0 }, onKalender = { page = 2 }, onWidget = { page = 3 }, onPet = { page = 4 }, onGame = { page = 5 }, onMusic = { page = 6 }, onKuota = { page = 7 })
                else if (nav == 3) AlarmScreen()
                else if (nav == 4) LeaderboardScreen(
                    selApp, { selApp = it }, lb[selApp.key], me[selApp.key], loggedIn,
                    onRefresh = { refreshKey++ }
                )
                else if (nav == 5) ProfileScreen(
                    me, loggedIn, onRestore,
                    onAuth = { Cloud.setMode(ctx, "none"); onMode("none") },
                    onLogout = { Cloud.logout(ctx); onMode("none") },
                    onRefresh = { refreshKey++ }
                )
                else if (s != null) when (nav) {
                    0 -> Home(
                        s, iconMl, iconTt,
                        onStat = { t -> selApp = Apps.ML; tab = t; nav = 1 },
                        onAll = { a -> selApp = a; nav = 2 },
                        lb = lb, me = me, loggedIn = loggedIn, onRestore = onRestore,
                        onExplore = { page = 1 }
                    )
                    1 -> Stats(s, selApp, { selApp = it }, tab, { tab = it }, weekStart, { weekStart = it }, month, { month = it })
                    else -> History(s, selApp, { selApp = it }, if (selApp.isMl) iconMl else iconTt)
                }
            }
            NavigationBar(containerColor = Color(0xEE120A2E)) {
                listOf(
                    IcKind.Home to "Beranda", IcKind.Chart to "Statistik", IcKind.Clock to "Riwayat",
                    IcKind.Alarm to "Alarm", IcKind.Trophy to "Peringkat", IcKind.User to "Profil"
                ).forEachIndexed { i, (k, l) ->
                    NavigationBarItem(
                        selected = page == 0 && nav == i, onClick = { nav = i; page = 0 },
                        icon = { Ic(k, 24.dp, if (nav == i) Color.White else SOFT) }, label = { Text(l, fontSize = 10.sp, maxLines = 1) },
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
        Text(now.format(clockFmt), fontSize = 34.sp, fontWeight = FontWeight.Bold,
            style = shimmerStyle(glow = Color(0xFFC4B5FD), blur = pulse.value, span = 900f, ms = 2200))
        Text(now.format(topFmt), fontSize = 13.sp, color = SOFT)
    }
}

@Composable
fun Title() {
    val pulse = rememberInfiniteTransition(label = "glow2").animateFloat(
        18f, 40f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "p2")
    val glow = shimmerStyle(blur = pulse.value)
    Column(Modifier.padding(top = 8.dp)) {
        Text("Lexiaa", fontSize = 54.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Bold, style = glow)
        Text("Time", fontSize = 40.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.Bold, style = glow)
        Text("— Track Your PlayTime —", fontSize = 13.sp, color = SOFT, fontStyle = FontStyle.Italic)
        Spacer(Modifier.height(4.dp))
    }
}

/** Kartu "Playtime Hari Ini" satu aplikasi. */
@Composable
private fun TodayCard(app: PlayApp, a: AppSnap, icon: ImageBitmap?) {
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                IconLabel(IcKind.Game, "Playtime Hari Ini ${if (app.isMl) "ML" else "TikTok"}")
                Text(fmt(a.today), fontSize = 26.sp, fontWeight = FontWeight.Bold, style = shimmerStyle(blur = 14f, span = 700f, ms = 2400))
                Text("≈ ${a.today / 60_000} menit", fontSize = 13.sp, color = SOFT)
                if (a.playing) Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveDot(); Spacer(Modifier.width(6.dp))
                    Text(if (app.isMl) "Lagi main ML..." else "Lagi nonton TikTok...", fontSize = 13.sp, color = GREEN)
                }
            }
            if (icon != null) Image(icon, null, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)))
        }
    }
}

/** Kartu "Aktivitas Terakhir" satu aplikasi. */
@Composable
private fun LastCard(app: PlayApp, a: AppSnap, icon: ImageBitmap?, onAll: () -> Unit) {
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconLabel(
                IcKind.Clock, "Aktivitas Terakhir ${if (app.isMl) "ML" else "TikTok"}", Modifier.weight(1f),
                color = Color(0xFFF3E8FF), bold = true
            )
            TextButton(onClick = onAll) { Text("Lihat Semua ›") }
        }
        val l = a.last
        if (l == null) Text(if (app.isMl) "Belum ada sesi main tercatat." else "Belum ada sesi TikTok tercatat.", color = SOFT)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Image(icon, null, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(app.verb, fontWeight = FontWeight.Bold)
                val day = if (l.first == LocalDate.now()) "Hari ini" else l.first.format(sFmt)
                Text("$day, ${hm(l.second)} – ${hm(l.third)}", fontSize = 13.sp, color = SOFT)
            }
            Text(fmtShort(l.third - l.second), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun Home(
    s: Snap, iconMl: ImageBitmap?, iconTt: ImageBitmap?,
    onStat: (Int) -> Unit, onAll: (PlayApp) -> Unit,
    lb: Map<String, List<LbRow>>, me: Map<String, MyStats>, loggedIn: Boolean,
    onRestore: (PlayApp) -> Unit, onExplore: () -> Unit
) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Clock()
                ExploreButton(onExplore)
            }
        }
        item { Title() }
        if (!s.granted) item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Izin Usage Access belum aktif. Aktifkan untuk \"Lexiaa Time\".")
                Spacer(Modifier.height(8.dp))
                Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Buka Pengaturan") }
            }
        }
        // Juara 1: ML di kiri, TikTok di kanan
        item {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Apps.ALL.forEach { app ->
                    val rows = lb[app.key]
                    Spotlight(rows?.firstOrNull(), rows != null, app, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        // Api streak: ML (oranye) lalu TikTok (biru)
        if (loggedIn) {
            Apps.ALL.forEach { app ->
                item { StreakCard(me[app.key], { onRestore(app) }, app) }
            }
        }
        item { TodayCard(Apps.ML, s.ml, iconMl) }
        item { TodayCard(Apps.TT, s.tt, iconTt) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Glass(Modifier.weight(1f)) {
                    IconLabel(IcKind.Cal, "Total Perminggu", fontSize = 13.sp)
                    Text(fmt(s.ml.week), fontSize = 18.sp, fontWeight = FontWeight.Bold, style = shimmerStyle(blur = 10f, span = 500f))
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onStat(0) }) { Text("Lihat Detail", fontSize = 12.sp) }
                }
                Glass(Modifier.weight(1f)) {
                    IconLabel(IcKind.Cal, "Total 1 Bulan", fontSize = 13.sp)
                    Text(fmt(s.ml.month), fontSize = 18.sp, fontWeight = FontWeight.Bold, style = shimmerStyle(blur = 10f, span = 500f))
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { onStat(1) }) { Text("Lihat Detail", fontSize = 12.sp) }
                }
            }
        }
        item { LastCard(Apps.ML, s.ml, iconMl) { onAll(Apps.ML) } }
        item { LastCard(Apps.TT, s.tt, iconTt) { onAll(Apps.TT) } }
    }
}

@Composable
fun Stats(
    s: Snap, app: PlayApp, onApp: (PlayApp) -> Unit, tab: Int, onTab: (Int) -> Unit,
    weekStart: LocalDate, onWeek: (LocalDate) -> Unit,
    month: YearMonth, onMonth: (YearMonth) -> Unit
) {
    val today = LocalDate.now()
    val days = s.of(app).days
    val valid = days.mapNotNull { it.second }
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
        AppSwitch(app, onApp, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
        TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = Color.White) {
            Tab(selected = tab == 0, onClick = { onTab(0) }, text = { Text("Mingguan") })
            Tab(selected = tab == 1, onClick = { onTab(1) }, text = { Text("Bulanan") })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Text("Statistik ${app.name} · dihitung sejak ${s.start.format(startFmt)}", fontSize = 12.sp, color = SOFT) }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (tab == 0) onWeek(weekStart.minusWeeks(1)) else onMonth(month.minusMonths(1))
                    }, enabled = canPrev) { Text("‹", fontSize = 24.sp) }
                    Text(label, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center)
                    TextButton(onClick = {
                        if (tab == 0) onWeek(weekStart.plusWeeks(1)) else onMonth(month.plusMonths(1))
                    }, enabled = canNext) { Text("›", fontSize = 24.sp) }
                }
            }
            item {
                Glass(Modifier.fillMaxWidth()) {
                    Text(if (tab == 0) "Total minggu ini" else "Total bulan ini", fontSize = 13.sp, color = SOFT)
                    Text(fmt(total), fontSize = 28.sp, fontWeight = FontWeight.Bold, style = shimmerStyle(blur = 14f, span = 700f, ms = 2400))
                    Spacer(Modifier.height(8.dp))
                    Text("Rata-rata/hari: ${fmt(avg)}")
                    Text("Hari terlama: ${fmt(best)}")
                }
            }
            items(days.filter { tab == 0 || it.second != null }) { (date, ms) ->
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
fun History(s: Snap, app: PlayApp, onApp: (PlayApp) -> Unit, icon: ImageBitmap?) {
    val hist = s.of(app).hist
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Riwayat", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        item { AppSwitch(app, onApp) }
        if (hist.isEmpty()) item { Text("Belum ada riwayat ${app.name}.", color = SOFT) }
        items(hist) { h ->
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
