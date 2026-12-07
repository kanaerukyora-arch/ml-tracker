package com.mltracker

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import java.time.LocalTime

private val DAY_SHORT = listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min")
private val DAY_LETTER = listOf("S", "S", "R", "K", "J", "S", "M")

fun daysText(days: Int): String = when (days) {
    0 -> "Sekali"
    127 -> "Setiap hari"
    else -> DAY_SHORT.filterIndexed { i, _ -> (days and (1 shl i)) != 0 }.joinToString(", ")
}

private fun toneText(a: AlarmItem): String =
    if (a.tone.startsWith("u:")) (a.toneName.ifBlank { "MP3 pilihan" })
    else AlarmSound.names.getOrElse(a.tone.drop(1).toIntOrNull() ?: 0) { AlarmSound.names[0] }

private fun isBatteryOk(ctx: Context): Boolean =
    (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

private fun openAppInfo(ctx: Context) {
    try {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
    } catch (e: Exception) { }
}

private fun openBattery(ctx: Context) {
    try {
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
        )
    } catch (e: Exception) { openAppInfo(ctx) }
}

/** Layar Autostart khusus Xiaomi / Poco (MIUI & HyperOS). Gagal -> info aplikasi biasa. */
private fun openAutostart(ctx: Context) {
    try {
        ctx.startActivity(
            Intent().setComponent(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
        )
    } catch (e: Exception) { openAppInfo(ctx) }
}

private fun displayName(ctx: Context, uri: Uri): String {
    val n = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }
    return n ?: "MP3 pilihan"
}

@Composable
fun AlarmScreen() {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(AlarmStore.all(ctx)) }
    var editing by remember { mutableStateOf<AlarmItem?>(null) }
    var isNew by remember { mutableStateOf(false) }
    var needNotif by remember { mutableStateOf(false) }
    var needFull by remember { mutableStateOf(false) }
    var batteryOk by remember { mutableStateOf(true) }
    val uiPrefs = remember { ctx.getSharedPreferences("alarm_ui", Context.MODE_PRIVATE) }
    var setupDone by remember { mutableStateOf(uiPrefs.getBoolean("setup_done", false)) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        while (true) {
            if (editing == null) list = AlarmStore.all(ctx)
            batteryOk = isBatteryOk(ctx)
            needNotif = !NotificationManagerCompat.from(ctx).areNotificationsEnabled()
            needFull = Build.VERSION.SDK_INT >= 34 &&
                !ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            delay(2000)
        }
    }

    fun refresh() { list = AlarmStore.all(ctx) }

    val e = editing
    if (e != null) {
        AlarmEditor(
            init = e, isNew = isNew,
            onSave = { a ->
                val a2 = a.copy(skipUntil = 0L) // edit manual membatalkan "lewati kali ini"
                AlarmStore.save(ctx, a2)
                val t = AlarmScheduler.schedule(ctx, a2)
                Toast.makeText(ctx, AlarmScheduler.untilText(t), Toast.LENGTH_SHORT).show()
                editing = null; refresh()
            },
            onDelete = {
                AlarmScheduler.cancel(ctx, e.id)
                AlarmStore.delete(ctx, e.id)
                editing = null; refresh()
            },
            onClose = { editing = null }
        )
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Alarm", Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    AlarmScheduler.scheduleTest(ctx)
                    Toast.makeText(ctx, "Tes: alarm bunyi 10 detik lagi. Kunci layar sekarang.", Toast.LENGTH_LONG).show()
                }) { Text("Tes") }
                Button(onClick = {
                    val now = LocalTime.now()
                    editing = AlarmItem(AlarmStore.nextId(ctx), now.hour, now.minute)
                    isNew = true
                }) { Text("+ Tambah") }
            }
        }
        if (needNotif) item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Notifikasi dimatikan. Alarm bisa tidak muncul di layar. Aktifkan notifikasi untuk app ini.")
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    )
                }) { Text("Buka Pengaturan") }
            }
        }
        if (needFull) item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Izinkan \"layar penuh\" supaya layar alarm muncul saat HP terkunci.")
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}"))
                    )
                }) { Text("Buka Pengaturan") }
            }
        }
        if (!setupDone) item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Biar alarm pasti bunyi (sekali setup)", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "HP Xiaomi/Poco suka mematikan app di background. Lakukan 3 langkah ini sekali saja.",
                    fontSize = 13.sp, color = SOFT
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    if (batteryOk) "Baterai: tanpa batasan (sudah beres)" else "Baterai: masih dibatasi",
                    fontSize = 13.sp, color = if (batteryOk) GREEN else Color(0xFFFBBF24)
                )
                OutlinedButton(onClick = { openBattery(ctx) }, enabled = !batteryOk, modifier = Modifier.fillMaxWidth()) {
                    Text("1. Matikan pembatas baterai")
                }
                OutlinedButton(onClick = { openAutostart(ctx) }, modifier = Modifier.fillMaxWidth()) {
                    Text("2. Buka Autostart, nyalakan app ini")
                }
                OutlinedButton(onClick = {
                    AlarmScheduler.scheduleTest(ctx)
                    Toast.makeText(ctx, "Tes: alarm bunyi 10 detik lagi. Kunci layar sekarang.", Toast.LENGTH_LONG).show()
                }, modifier = Modifier.fillMaxWidth()) { Text("3. Tes alarm 10 detik") }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Tips: di Recent apps, tahan kartu app ini lalu tekan ikon gembok. Jangan force stop app.",
                    fontSize = 12.sp, color = SOFT
                )
                TextButton(onClick = {
                    uiPrefs.edit().putBoolean("setup_done", true).apply(); setupDone = true
                }) { Text("Sudah beres, sembunyikan") }
            }
        }
        if (list.isEmpty()) item { Text("Belum ada alarm. Tekan + Tambah.", color = SOFT) }
        if (setupDone) item {
            TextButton(onClick = {
                uiPrefs.edit().putBoolean("setup_done", false).apply(); setupDone = false
            }) { Text("Panduan setup alarm", color = SOFT) }
        }
        items(list, key = { it.id }) { a ->
            Glass(Modifier.fillMaxWidth().clickable { editing = a; isNew = false }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "%02d:%02d".format(a.hour, a.minute), fontSize = 36.sp, fontWeight = FontWeight.Bold,
                            color = if (a.enabled) Color.White else Color(0x88FFFFFF)
                        )
                        val sub = if (a.label.isBlank()) daysText(a.days) else "${a.label} · ${daysText(a.days)}"
                        Text(sub, fontSize = 13.sp, color = SOFT)
                        Text(toneText(a) + if (a.needCode) " · Pakai kode" else "", fontSize = 12.sp, color = SOFT)
                    }
                    Switch(checked = a.enabled, onCheckedChange = { on ->
                        val u = a.copy(enabled = on, skipUntil = 0L)
                        AlarmStore.save(ctx, u)
                        if (on) {
                            val t = AlarmScheduler.schedule(ctx, u)
                            Toast.makeText(ctx, AlarmScheduler.untilText(t), Toast.LENGTH_SHORT).show()
                        } else AlarmScheduler.cancel(ctx, u.id)
                        refresh()
                    })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmEditor(
    init: AlarmItem, isNew: Boolean,
    onSave: (AlarmItem) -> Unit, onDelete: () -> Unit, onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val ts = rememberTimePickerState(init.hour, init.minute, true)
    var days by remember { mutableIntStateOf(init.days) }
    var label by remember { mutableStateOf(init.label) }
    var tone by remember { mutableStateOf(init.tone) }
    var toneName by remember { mutableStateOf(init.toneName) }
    var snooze by remember { mutableIntStateOf(init.snooze) }
    var needCode by remember { mutableStateOf(init.needCode) }
    var previewing by remember { mutableStateOf<String?>(null) }
    var typing by remember { mutableStateOf(true) } // true = ketik jam manual, false = jam putar

    BackHandler { onClose() }
    DisposableEffect(Unit) { onDispose { AlarmSound.stopPreview() } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (ex: Exception) { }
            AlarmSound.stopPreview(); previewing = null
            toneName = displayName(ctx, uri)
            tone = "u:$uri"
        }
    }

    fun togglePreview(t: String) {
        if (previewing == t) { AlarmSound.stopPreview(); previewing = null }
        else { AlarmSound.startPreview(ctx, t); previewing = t }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(if (isNew) "Alarm Baru" else "Edit Alarm", fontSize = 24.sp, fontWeight = FontWeight.Bold)

        Glass(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (typing) TimeInput(state = ts) else TimePicker(state = ts)
            }
            if (typing) Text(
                "Ketik jam (00-23) dan menit (00-59).", fontSize = 12.sp, color = SOFT,
                modifier = Modifier.fillMaxWidth()
            )
            TextButton(onClick = { typing = !typing }, modifier = Modifier.fillMaxWidth()) {
                Text(if (typing) "Pakai jam putar" else "Ketik jam manual")
            }
        }

        Glass(Modifier.fillMaxWidth()) {
            Text("Ulangi", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (i in 0..6) {
                    val on = (days and (1 shl i)) != 0
                    Box(
                        Modifier.size(40.dp).clip(CircleShape)
                            .background(if (on) Color(0xFF6D3FD8) else Color(0x33FFFFFF))
                            .clickable { days = days xor (1 shl i) },
                        contentAlignment = Alignment.Center
                    ) { Text(DAY_LETTER[i], fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(daysText(days), fontSize = 13.sp, color = SOFT)
        }

        Glass(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = label, onValueChange = { label = it.take(40) },
                label = { Text("Label (opsional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            if (!needCode) {
                Spacer(Modifier.height(12.dp))
                Text("Tunda (snooze)", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15).forEach { m ->
                        FilterChip(selected = snooze == m, onClick = { snooze = m }, label = { Text("$m menit") })
                    }
                }
            }
        }

        Glass(Modifier.fillMaxWidth()) {
            Text("Cara mematikan alarm", fontWeight = FontWeight.Bold)
            Text("Dua-duanya berbunyi terus sampai kamu matikan sendiri.", fontSize = 12.sp, color = SOFT)
            Row(
                Modifier.fillMaxWidth().clickable { needCode = false },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = !needCode, onClick = { needCode = false })
                Text("Bisa dimatikan langsung (ada tombol Tunda)", Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth().clickable { needCode = true },
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = needCode, onClick = { needCode = true })
                Text("Harus ketik kode acak (${AlarmKey.LENGTH} huruf/angka)", Modifier.weight(1f))
            }
            if (needCode) Text(
                "Kode beda tiap alarm dan tampil di layar saat alarm berbunyi. Tanpa tombol Tunda. Di notifikasi 1 jam sebelumnya, tombol Matikan juga minta kode.",
                fontSize = 12.sp, color = SOFT
            )
        }

        Glass(Modifier.fillMaxWidth()) {
            Text("Dering", fontWeight = FontWeight.Bold)
            Text("Volume alarm otomatis dimaksimalkan dan dijaga terus saat berdering. Tidak berhenti sendiri.", fontSize = 12.sp, color = SOFT)
            AlarmSound.names.forEachIndexed { i, name ->
                val t = "b$i"
                Row(
                    Modifier.fillMaxWidth().clickable { tone = t },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = tone == t, onClick = { tone = t })
                    Text(name, Modifier.weight(1f))
                    TextButton(onClick = { togglePreview(t) }) { Text(if (previewing == t) "Stop" else "Tes") }
                }
            }
            if (tone.startsWith("u:")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = true, onClick = { })
                    Text(toneName.ifBlank { "MP3 pilihan" }, Modifier.weight(1f), maxLines = 1)
                    TextButton(onClick = { togglePreview(tone) }) { Text(if (previewing == tone) "Stop" else "Tes") }
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                Text("Pilih MP3 sendiri")
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f)) { Text("Batal") }
            Button(onClick = {
                onSave(
                    init.copy(
                        hour = ts.hour, minute = ts.minute, days = days, enabled = true,
                        label = label.trim(), tone = tone, toneName = toneName, snooze = snooze, needCode = needCode
                    )
                )
            }, modifier = Modifier.weight(1f)) { Text("Simpan") }
        }
        if (!isNew) TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
            Text("Hapus alarm", color = Color(0xFFF87171))
        }
        Spacer(Modifier.height(8.dp))
    }
}
