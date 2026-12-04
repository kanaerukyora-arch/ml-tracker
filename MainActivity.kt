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
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private val ID = Locale("id", "ID")
private val dayFmt = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", ID)
private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", ID)

fun fmt(ms: Long): String {
    val h = ms / 3_600_000
    val m = (ms / 60_000) % 60
    return if (h == 0L && m == 0L) "0 jam"
    else if (h == 0L) "$m menit"
    else if (m == 0L) "$h jam"
    else "$h jam $m menit"
}

data class Stats(
    val days: List<Pair<LocalDate, Long>>, val week: Long, val month: Long,
    val granted: Boolean, val playing: Boolean
)

fun load(ctx: Context): Stats {
    val today = LocalDate.now()
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val days = (0..6).map { monday.plusDays(it.toLong()).let { d -> d to Tracker.dayMillis(ctx, d) } }
    var month = 0L
    var d = today.withDayOfMonth(1)
    while (!d.isAfter(today)) { month += Tracker.dayMillis(ctx, d); d = d.plusDays(1) }
    return Stats(days, days.sumOf { it.second }, month, Tracker.hasPermission(ctx), Tracker.isPlayingNow(ctx))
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
    var s by remember { mutableStateOf<Stats?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            s = withContext(Dispatchers.IO) { Tracker.sync(ctx); load(ctx) }
            delay(15_000)
        }
    }
    val st = s ?: return
    val today = LocalDate.now()

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Text("ML Time Tracker", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        if (!st.granted) item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("Izin Usage Access belum aktif. Aktifkan untuk \"ML Time Tracker\" supaya waktu main bisa dihitung.")
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                        Text("Buka Pengaturan")
                    }
                }
            }
        }
        if (st.playing) item { Text("🟢 Lagi main ML...", color = MaterialTheme.colorScheme.primary) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Total("Minggu ini", st.week, Modifier.weight(1f))
                Total(today.format(monthFmt).replaceFirstChar { it.uppercase() }, st.month, Modifier.weight(1f))
            }
        }
        items(st.days) { (date, ms) ->
            val isToday = date == today
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (isToday) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(date.format(dayFmt), Modifier.weight(1f))
                    Text(fmt(ms), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun Total(label: String, ms: Long, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, fontSize = 13.sp)
            Text(fmt(ms), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }
}
