package com.mltracker

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle as JTextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val kLoc = Locale("id", "ID")
private val K_PINK = Color(0xFFFF2D87)       // libur nasional
private val K_PINK_SOFT = Color(0xFFFFA6D5)  // cuti bersama
private val K_SUN = Color(0xFFFF6FB1)        // hari Minggu
private val K_GOLD = Color(0xFFFBBF24)       // tanggal penting buatan sendiri
private val K_BLUE = Color(0xFF7DD3FC)       // peringatan (bukan libur)
private val K_TODAY = Color(0xFF5B3FE0)
private val K_HEADS = listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min")

private fun monthName(m: Int): String =
    Month.of(m).getDisplayName(JTextStyle.FULL, kLoc).replaceFirstChar { it.uppercase() }

private fun monthShort(m: Int): String =
    Month.of(m).getDisplayName(JTextStyle.SHORT, kLoc).replaceFirstChar { it.uppercase() }

private fun dayName(d: DayOfWeek): String =
    d.getDisplayName(JTextStyle.FULL, kLoc).replaceFirstChar { it.uppercase() }

private fun dayShort(d: DayOfWeek): String =
    d.getDisplayName(JTextStyle.SHORT, kLoc).replaceFirstChar { it.uppercase() }

private fun longDate(d: LocalDate): String =
    "${dayName(d.dayOfWeek)}, ${d.dayOfMonth} ${monthName(d.monthValue)} ${d.year}"

private fun relText(today: LocalDate, d: LocalDate): String {
    val n = ChronoUnit.DAYS.between(today, d)
    return when {
        n == 0L -> "Hari ini"
        n == 1L -> "Besok"
        n == -1L -> "Kemarin"
        n > 0L -> "$n hari lagi"
        else -> "${-n} hari yang lalu"
    }
}

// =================================================================================================
// Tanggal penting buatan pengguna (disimpan lokal di SharedPreferences)
// =================================================================================================
class MyDate(val id: Long, val date: LocalDate, val name: String, val yearly: Boolean)

object ImportantDates {
    private fun prefs(c: Context) = c.getSharedPreferences("kalender", Context.MODE_PRIVATE)

    fun all(c: Context): List<MyDate> {
        val raw = prefs(c).getString("items", "[]") ?: "[]"
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                MyDate(o.getLong("id"), LocalDate.parse(o.getString("d")), o.getString("n"), o.optBoolean("y"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(c: Context, list: List<MyDate>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("id", it.id).put("d", it.date.toString()).put("n", it.name).put("y", it.yearly))
        }
        prefs(c).edit().putString("items", a.toString()).apply()
    }

    fun add(c: Context, date: LocalDate, name: String, yearly: Boolean): List<MyDate> {
        val l = all(c) + MyDate(System.currentTimeMillis(), date, name.trim(), yearly)
        save(c, l)
        return l
    }

    fun remove(c: Context, id: Long): List<MyDate> {
        val l = all(c).filter { it.id != id }
        save(c, l)
        return l
    }

    /** Apakah tanggal penting [m] jatuh pada tanggal [d]. Yang "tiap tahun" ikut muncul di tahun berikutnya. */
    fun matches(m: MyDate, d: LocalDate): Boolean =
        m.date == d || (m.yearly && d.year > m.date.year &&
            m.date.monthValue == d.monthValue && m.date.dayOfMonth == d.dayOfMonth)

    /** Semua kemunculan tanggal penting dalam bulan [ym], urut tanggal. */
    fun inMonth(list: List<MyDate>, ym: YearMonth): List<Pair<LocalDate, MyDate>> =
        list.mapNotNull { m ->
            when {
                !m.yearly && YearMonth.from(m.date) == ym -> m.date to m
                m.yearly && ym.year >= m.date.year && m.date.monthValue == ym.monthValue &&
                    m.date.dayOfMonth <= ym.lengthOfMonth() -> ym.atDay(m.date.dayOfMonth) to m
                else -> null
            }
        }.sortedBy { it.first }
}

// =================================================================================================
// Layar utama
// =================================================================================================
@Composable
fun KalenderScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    val minYear = today.year - 5
    val maxYear = today.year + 5

    var ym by remember { mutableStateOf(YearMonth.from(today)) }
    var selected by remember { mutableStateOf(today) }
    var items by remember { mutableStateOf(ImportantDates.all(ctx)) }
    var showAdd by remember { mutableStateOf(false) }

    fun go(n: YearMonth) {
        if (n.year < minYear || n.year > maxYear) return
        ym = n
        selected = if (n == YearMonth.from(today)) today else n.atDay(1)
    }

    val holMap = remember(ym.year) { Holidays.year(ym.year).groupBy { it.date } }
    val monthHol = remember(ym) { Holidays.month(ym) }
    val titleGlow = shimmerStyle(blur = 26f)

    if (showAdd) {
        AddDialog(
            date = selected,
            onClose = { showAdd = false },
            onSave = { name, yearly ->
                items = ImportantDates.add(ctx, selected, name, yearly)
                showAdd = false
            }
        )
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---------- Header ----------
        item {
            Box(Modifier.fillMaxWidth().height(180.dp)) {
                Moon(Modifier.size(150.dp).align(Alignment.TopEnd))
                TextButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) {
                    Text("‹ Kembali", color = SOFT)
                }
                Column(Modifier.align(Alignment.BottomStart)) {
                    Text(
                        "Kalender", fontSize = 44.sp, fontFamily = FontFamily.Serif,
                        fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold, style = titleGlow
                    )
                    Text(
                        "Lihat tanggal, hari libur, dan keterangan penting lainnya.",
                        Modifier.fillMaxWidth(0.72f), fontSize = 14.sp,
                        fontStyle = FontStyle.Italic, color = SOFT
                    )
                }
            }
        }

        // ---------- Pilih tahun & bulan ----------
        item {
            val years = (minYear..maxYear).toList()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Tahun", ym.year.toString(), Modifier.weight(1f), years.map { it.toString() }) { i ->
                    go(YearMonth.of(years[i], ym.monthValue))
                }
                Picker("Bulan", monthName(ym.monthValue), Modifier.weight(1f), (1..12).map { monthName(it) }) { i ->
                    go(YearMonth.of(ym.year, i + 1))
                }
            }
        }

        // ---------- Bulan lalu / Hari ini / Bulan depan ----------
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { go(ym.minusMonths(1)) },
                    enabled = ym.minusMonths(1).year >= minYear
                ) { Text("‹ Bulan lalu") }
                Spacer(Modifier.weight(1f))
                if (ym != YearMonth.from(today) || selected != today) {
                    OutlinedButton(onClick = { go(YearMonth.from(today)) }) { Text("Hari Ini", fontSize = 12.sp) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { go(ym.plusMonths(1)) },
                    enabled = ym.plusMonths(1).year <= maxYear
                ) { Text("Bulan depan ›") }
            }
        }

        // ---------- Grid kalender ----------
        item {
            MonthGrid(ym, today, selected, holMap, items) { selected = it }
        }
        item { Legend() }

        // ---------- Informasi tanggal ----------
        item {
            InfoCard(
                sel = selected, today = today,
                hol = holMap[selected].orEmpty(),
                obs = Holidays.observance(selected),
                mine = items.filter { ImportantDates.matches(it, selected) }
            )
        }

        // ---------- Daftar hari libur bulan ini ----------
        item { HolidayList(ym, monthHol) { selected = it } }

        // ---------- Tanggal penting ----------
        item {
            MyDatesCard(
                ym = ym, selected = selected, items = items,
                onAdd = { showAdd = true },
                onDelete = { items = ImportantDates.remove(ctx, it) },
                onPick = { selected = it }
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// =================================================================================================
// Komponen
// =================================================================================================
@Composable
private fun Picker(
    label: String, value: String, modifier: Modifier,
    options: List<String>, onPick: (Int) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(shape).background(CARD).border(1.dp, EDGE, shape)
                .clickable { open = true }.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Ic(IcKind.Cal, 24.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 11.sp, color = SOFT)
                Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Text("▾", fontSize = 16.sp, color = SOFT)
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 320.dp)
        ) {
            options.forEachIndexed { i, t ->
                DropdownMenuItem(text = { Text(t) }, onClick = { open = false; onPick(i) })
            }
        }
    }
}

@Composable
private fun MonthGrid(
    ym: YearMonth, today: LocalDate, selected: LocalDate,
    holMap: Map<LocalDate, List<Holiday>>, mine: List<MyDate>,
    onPick: (LocalDate) -> Unit
) {
    val shape = RoundedCornerShape(20.dp)
    val offset = ym.atDay(1).dayOfWeek.value - 1 // Senin = 0
    val len = ym.lengthOfMonth()
    val rows = (offset + len + 6) / 7
    Column(Modifier.fillMaxWidth().clip(shape).background(CARD).border(1.dp, EDGE, shape).padding(8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            K_HEADS.forEachIndexed { i, h ->
                Text(
                    h, Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, color = if (i == 6) K_SUN else Color.White
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val n = r * 7 + c - offset + 1
                    if (n < 1 || n > len) {
                        Box(Modifier.weight(1f).height(50.dp))
                    } else {
                        val d = ym.atDay(n)
                        DayCell(
                            d = d, today = today, selected = d == selected,
                            hol = holMap[d].orEmpty(),
                            mineCount = mine.count { ImportantDates.matches(it, d) },
                            obs = Holidays.observance(d) != null,
                            modifier = Modifier.weight(1f),
                            onClick = { onPick(d) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    d: LocalDate, today: LocalDate, selected: Boolean, hol: List<Holiday>,
    mineCount: Int, obs: Boolean, modifier: Modifier, onClick: () -> Unit
) {
    val isToday = d == today
    val national = hol.any { !it.cuti }
    val cutiOnly = hol.isNotEmpty() && !national
    val sunday = d.dayOfWeek == DayOfWeek.SUNDAY

    val color = when {
        national -> K_PINK
        cutiOnly -> K_PINK_SOFT
        sunday -> K_SUN
        else -> Color.White
    }
    // kekuatan cahaya: libur nasional paling terang, Minggu paling redup
    val glowAlpha = when {
        national -> 0.55f
        cutiOnly -> 0.35f
        sunday -> 0.18f
        else -> 0f
    }
    val shape = RoundedCornerShape(12.dp)
    val base = LocalTextStyle.current
    val textStyle = when {
        isToday -> base.copy(shadow = Shadow(Color.White.copy(alpha = 0.7f), Offset.Zero, 16f))
        national -> base.copy(shadow = Shadow(color.copy(alpha = 0.95f), Offset.Zero, 34f))
        cutiOnly -> base.copy(shadow = Shadow(color.copy(alpha = 0.85f), Offset.Zero, 24f))
        sunday -> base.copy(shadow = Shadow(color.copy(alpha = 0.7f), Offset.Zero, 12f))
        else -> base
    }

    Box(
        modifier.height(50.dp).padding(2.dp).clip(shape)
            .background(if (isToday) K_TODAY else Color.Transparent)
            .drawBehind {
                if (glowAlpha > 0f && !isToday) {
                    drawCircle(
                        Brush.radialGradient(
                            colors = listOf(color.copy(alpha = glowAlpha), Color.Transparent),
                            center = center, radius = size.minDimension * 0.62f
                        ),
                        radius = size.minDimension * 0.62f, center = center
                    )
                }
            }
            .then(if (selected && !isToday) Modifier.border(1.5.dp, SOFT, shape) else Modifier)
            .then(if (selected && isToday) Modifier.border(1.5.dp, Color.White, shape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            d.dayOfMonth.toString(), fontSize = 20.sp, fontFamily = FontFamily.Serif,
            fontWeight = if (national || cutiOnly || isToday) FontWeight.Bold else FontWeight.SemiBold,
            color = if (isToday) Color.White else color, style = textStyle
        )
        if (mineCount > 0 || obs) {
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (mineCount > 0) Dot(K_GOLD, 5.dp)
                if (obs) Dot(K_BLUE, 5.dp)
            }
        }
    }
}

@Composable
private fun Dot(c: Color, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(c))
}

@Composable
private fun Legend() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        LegendItem(K_PINK, "Libur nasional")
        LegendItem(K_PINK_SOFT, "Cuti bersama")
        LegendItem(K_GOLD, "Pentingmu")
        LegendItem(K_BLUE, "Peringatan")
    }
}

@Composable
private fun LegendItem(c: Color, t: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(c, 8.dp)
        Spacer(Modifier.width(4.dp))
        Text(t, fontSize = 10.sp, color = SOFT, maxLines = 1)
    }
}

@Composable
private fun InfoCard(
    sel: LocalDate, today: LocalDate, hol: List<Holiday>, obs: String?, mine: List<MyDate>
) {
    Glass(Modifier.fillMaxWidth()) {
        IconLabel(IcKind.Cal, "Informasi Tanggal", color = Color(0xFFF3E8FF), bold = true)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Column(Modifier.width(78.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    sel.dayOfMonth.toString(), fontSize = 40.sp, fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    style = shimmerStyle(blur = 14f, span = 500f, ms = 2600)
                )
                Text(monthShort(sel.monthValue), fontSize = 15.sp)
                Text(sel.year.toString(), fontSize = 13.sp, color = SOFT)
            }
            Box(Modifier.padding(horizontal = 12.dp).fillMaxHeight().width(1.dp).background(EDGE))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(Color(0x554C2A9A))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) { Text("Hari ${dayName(sel.dayOfWeek)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    Spacer(Modifier.width(8.dp))
                    Text(relText(today, sel), fontSize = 12.sp, color = SOFT)
                }
                Spacer(Modifier.height(6.dp))
                if (hol.isNotEmpty()) {
                    hol.forEach { h ->
                        val c = if (h.cuti) K_PINK_SOFT else K_PINK
                        Text(
                            if (h.cuti) "CUTI BERSAMA" else "LIBUR NASIONAL",
                            fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c
                        )
                        Text(h.name, fontSize = 18.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                        Text(h.desc, fontSize = 13.sp, color = SOFT)
                        Spacer(Modifier.height(4.dp))
                    }
                } else when (sel.dayOfWeek) {
                    DayOfWeek.SUNDAY -> {
                        Text("Hari Minggu", fontSize = 18.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                        Text("Libur akhir pekan.", fontSize = 13.sp, color = SOFT)
                    }
                    DayOfWeek.SATURDAY -> {
                        Text("Akhir pekan", fontSize = 18.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                        Text("Bukan hari libur nasional.", fontSize = 13.sp, color = SOFT)
                    }
                    else -> {
                        Text("Hari kerja biasa", fontSize = 18.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
                        Text("Tidak ada hari libur pada tanggal ini.", fontSize = 13.sp, color = SOFT)
                    }
                }
                if (obs != null) {
                    Spacer(Modifier.height(2.dp))
                    Text("Peringatan: $obs", fontSize = 13.sp, color = K_BLUE)
                }
                mine.forEach {
                    Text("✦ ${it.name}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = K_GOLD)
                }
            }
        }
    }
}

@Composable
private fun HolidayList(ym: YearMonth, list: List<Holiday>, onPick: (LocalDate) -> Unit) {
    Glass(Modifier.fillMaxWidth()) {
        IconLabel(
            IcKind.Cal, "Daftar Hari Libur di Bulan ${monthName(ym.monthValue)}",
            color = Color(0xFFF3E8FF), bold = true
        )
        Spacer(Modifier.height(6.dp))
        if (list.isEmpty()) {
            Text("Tidak ada hari libur nasional atau cuti bersama di bulan ini.", fontSize = 13.sp, color = SOFT)
        }
        list.forEach { h ->
            val c = if (h.cuti) K_PINK_SOFT else K_PINK
            Row(
                Modifier.fillMaxWidth().clickable { onPick(h.date) }.padding(vertical = 8.dp)
                    .height(IntrinsicSize.Min)
            ) {
                Box(Modifier.padding(top = 6.dp).size(12.dp).clip(CircleShape).background(c))
                Column(Modifier.width(62.dp).padding(start = 10.dp)) {
                    Text("${h.date.dayOfMonth} ${monthShort(h.date.monthValue)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(dayShort(h.date.dayOfWeek), fontSize = 11.sp, color = SOFT)
                }
                Box(Modifier.padding(horizontal = 8.dp).fillMaxHeight().width(1.dp).background(EDGE))
                Column(Modifier.weight(1f)) {
                    Text(h.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(h.desc, fontSize = 12.sp, color = SOFT)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        val r = Holidays.officialRange()
        Text(
            if (Holidays.isOfficial(ym.year))
                "Sumber: SKB 3 Menteri tentang Hari Libur Nasional dan Cuti Bersama ${ym.year}."
            else
                "Data resmi SKB 3 Menteri baru ada untuk ${r.first}–${r.last}. Untuk ${ym.year}: hari libur tetap, " +
                    "Jumat Agung/Paskah/Kenaikan, dan perkiraan hari besar Islam (bisa beda ±1 hari). " +
                    "Imlek, Nyepi, dan Waisak belum ikut.",
            fontSize = 11.sp, color = SOFT
        )
    }
}

@Composable
private fun MyDatesCard(
    ym: YearMonth, selected: LocalDate, items: List<MyDate>,
    onAdd: () -> Unit, onDelete: (Long) -> Unit, onPick: (LocalDate) -> Unit
) {
    val occ = ImportantDates.inMonth(items, ym)
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StarIc(20.dp)
            Spacer(Modifier.width(8.dp))
            Text("Tanggal Penting", fontWeight = FontWeight.Bold, color = Color(0xFFF3E8FF))
        }
        Spacer(Modifier.height(4.dp))
        if (occ.isEmpty()) {
            Text("Belum ada tanggal penting di bulan ${monthName(ym.monthValue)}.", fontSize = 13.sp, color = SOFT)
        }
        occ.forEach { (d, m) ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(d) }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Dot(K_GOLD, 10.dp)
                Text(
                    "${d.dayOfMonth} ${monthShort(d.monthValue)}", Modifier.width(66.dp).padding(start = 10.dp),
                    fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (m.yearly) Text("Berulang tiap tahun", fontSize = 11.sp, color = SOFT)
                }
                TextButton(onClick = { onDelete(m.id) }) { Text("Hapus", fontSize = 12.sp, color = K_PINK_SOFT) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onAdd).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlusIc(30.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Tambah Tanggal Penting", fontSize = 16.sp)
                Text("Untuk ${longDate(selected)}", fontSize = 11.sp, color = SOFT)
            }
            Text("›", fontSize = 24.sp, color = SOFT)
        }
    }
}

@Composable
private fun AddDialog(date: LocalDate, onClose: () -> Unit, onSave: (String, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var yearly by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose) {
        Glass(Modifier.fillMaxWidth()) {
            Text("Tanggal Penting Baru", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(longDate(date), fontSize = 13.sp, color = SOFT)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = name, onValueChange = { if (it.length <= 40) name = it },
                label = { Text("Nama tanggal penting") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().clickable { yearly = !yearly },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = yearly, onCheckedChange = { yearly = it })
                Text("Ulangi tiap tahun (ulang tahun, dll)", fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onClose) { Text("Batal") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onSave(name.trim(), yearly) }, enabled = name.isNotBlank()) { Text("Simpan") }
            }
        }
    }
}

// =================================================================================================
// Gambar kecil (digambar sendiri, tanpa emoji / file gambar)
// =================================================================================================
@Composable
private fun Moon(modifier: Modifier) {
    Canvas(modifier) {
        val c = center
        val outer = size.minDimension / 2f
        val r = outer * 0.62f
        drawCircle(
            Brush.radialGradient(
                colors = listOf(Color(0x77A78BFA), Color.Transparent), center = c, radius = outer
            ),
            radius = outer, center = c
        )
        drawCircle(
            Brush.radialGradient(
                colors = listOf(Color(0xFFF5EDFF), Color(0xFFC4B5FD), Color(0xFF7C3AED)),
                center = Offset(c.x - r * 0.25f, c.y - r * 0.25f), radius = r * 1.35f
            ),
            radius = r, center = c
        )
        val crater = Color(0x2A4C1D95)
        drawCircle(crater, radius = r * 0.18f, center = Offset(c.x + r * 0.32f, c.y + r * 0.22f))
        drawCircle(crater, radius = r * 0.12f, center = Offset(c.x - r * 0.35f, c.y + r * 0.35f))
        drawCircle(crater, radius = r * 0.10f, center = Offset(c.x + r * 0.05f, c.y - r * 0.40f))
    }
}

@Composable
private fun StarIc(sz: Dp, tint: Color = K_GOLD) {
    Canvas(Modifier.size(sz)) {
        val u = size.minDimension / 24f
        val path = Path()
        for (i in 0 until 10) {
            val ang = -PI / 2 + i * PI / 5
            val rad = (if (i % 2 == 0) 10f else 4.4f) * u
            val x = 12f * u + (rad * cos(ang)).toFloat()
            val y = 12.8f * u + (rad * sin(ang)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, tint.copy(alpha = 0.28f), style = Stroke(5.5f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, tint, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun PlusIc(sz: Dp, tint: Color = Color(0xFFE9D5FF)) {
    Canvas(Modifier.size(sz)) {
        val u = size.minDimension / 24f
        drawCircle(tint.copy(alpha = 0.28f), radius = 10.5f * u, center = center, style = Stroke(5f * u))
        drawCircle(tint, radius = 10.5f * u, center = center, style = Stroke(1.8f * u))
        drawLine(tint, Offset(7.5f * u, 12f * u), Offset(16.5f * u, 12f * u), 1.8f * u, StrokeCap.Round)
        drawLine(tint, Offset(12f * u, 7.5f * u), Offset(12f * u, 16.5f * u), 1.8f * u, StrokeCap.Round)
    }
}
