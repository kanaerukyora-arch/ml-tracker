package com.mltracker

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val loc = Locale("id", "ID")
private val dFmt = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", loc)
private val sFmt = DateTimeFormatter.ofPattern("d MMM", loc)
private val mFmt = DateTimeFormatter.ofPattern("MMMM yyyy", loc)
private val startFmt = DateTimeFormatter.ofPattern("d MMMM yyyy", loc)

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

data class Data(
    val days: List<Pair<LocalDate, Long?>>, // null = di luar periode hitung
    val granted: Boolean, val playing: Boolean, val start: LocalDate
)

fun monday(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

fun load(ctx: Context, tab: Int, weekStart: LocalDate, month: YearMonth): Data {
    val today = LocalDate.now()
    val start = Tracker.startDate(ctx)
    val range = if (tab == 0) (0..6).map { weekStart.plusDays(it.toLong()) }
    else (1..month.lengthOfMonth()).map { month.atDay(it) }
    val days = range.map { d ->
        d to (if (d.isBefore(start) || d.isAfter(today)) null else Tracker.dayMillis(ctx, d))
    }
    return Data(days, Tracker.hasPermission(ctx), Tracker.isPlayingNow(ctx), start)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SyncWorker.schedule(this)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }
}

@Composable
fun Screen() {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    var tab by remember { mutableIntStateOf(0) }
    var weekStart by remember { mutableStateOf(monday(today)) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var tick by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<Data?>(null) }

    LaunchedEffect(Unit) { while (true) { delay(15_000); tick++ } }
    LaunchedEffect(tab, weekStart, month, tick) {
        data = withContext(Dispatchers.IO) { Tracker.sync(ctx); load(ctx, tab, weekStart, month) }
    }
    val d = data ?: return

    val valid = d.days.mapNotNull { it.second }
    val total = valid.sum()
    val avg = if (valid.isEmpty()) 0L else total / valid.size
    val best = valid.maxOrNull() ?: 0L
    val canPrev = if (tab == 0) weekStart.isAfter(monday(d.start)) else month.isAfter(YearMonth.from(d.start))
    val canNext = if (tab == 0) !weekStart.plusDays(7).isAfter(today) else month.isBefore(YearMonth.now())
    val label = if (tab == 0) {
        val end = weekStart.plusDays(6)
        "${weekStart.format(sFmt)} – ${end.format(sFmt)} ${end.year}"
    } else month.format(mFmt).replaceFirstChar { it.uppercase() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Mingguan") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Bulanan") })
        }
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text("Dihitung sejak ${d.start.format(startFmt)}", fontSize = 12.sp)
                if (d.playing) Text("🟢 Lagi main ML...", color = MaterialTheme.colorScheme.primary)
            }
            if (!d.granted) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Izin Usage Access belum aktif. Aktifkan untuk \"ML Time Tracker\".")
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                            Text("Buka Pengaturan")
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (tab == 0) weekStart = weekStart.minusWeeks(1) else month = month.minusMonths(1)
                    }, enabled = canPrev) { Text("◀") }
                    Text(label, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    TextButton(onClick = {
                        if (tab == 0) weekStart = weekStart.plusWeeks(1) else month = month.plusMonths(1)
                    }, enabled = canNext) { Text("▶") }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(if (tab == 0) "Total minggu ini" else "Total bulan ini", fontSize = 13.sp)
                        Text(fmt(total), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("Rata-rata/hari: ${fmt(avg)}")
                        Text("Hari terlama: ${fmt(best)}")
                    }
                }
            }
            items(d.days.filter { tab == 0 || it.second != null }) { (date, ms) ->
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (date == today) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(date.format(dFmt), Modifier.weight(1f))
                        Text(if (ms == null) "–" else fmt(ms), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
