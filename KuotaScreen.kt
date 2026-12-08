package com.mltracker

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val K_RED = Color(0xFFF87171)
private val K_OK = Color(0xFF4ADE80)

private fun ago(ts: Long): String {
    if (ts <= 0L) return "belum pernah"
    val s = (System.currentTimeMillis() - ts) / 1000
    return when {
        s < 60 -> "baru saja"
        s < 3600 -> "${s / 60} mnt lalu"
        s < 86400 -> "${s / 3600} jam lalu"
        else -> "${s / 86400} hari lalu"
    }
}

private fun clock(ts: Long): String = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ts))

private fun kuotaToneName(ctx: Context, uri: Uri): String {
    val n = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) { null }
    return n ?: "MP3 pilihan"
}

@Composable
private fun KRow(label: String, value: String, color: Color = Color.White) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = SOFT, fontSize = 14.sp)
        Text(value, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = color)
    }
}

@Composable
private fun KChip(text: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text(text, fontSize = 12.sp) }
    else OutlinedButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) { Text(text, fontSize = 12.sp) }
}

@Composable
fun KuotaScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf<String?>(null) }

    var code by remember { mutableStateOf(KuotaStore.code(ctx)) }
    var steps by remember { mutableStateOf(KuotaStore.steps(ctx)) }
    var filter by remember { mutableStateOf(KuotaStore.filter(ctx)) }
    var auto by remember { mutableStateOf(KuotaStore.auto(ctx)) }
    var interval by remember { mutableIntStateOf(KuotaStore.intervalMin(ctx)) }
    var threshold by remember { mutableIntStateOf(KuotaStore.thresholdMb(ctx)) }
    var thText by remember { mutableStateOf(KuotaStore.thresholdMb(ctx).toString()) }
    var tone by remember { mutableStateOf(KuotaStore.tone(ctx)) }
    var toneName by remember { mutableStateOf(KuotaStore.toneName(ctx)) }

    DisposableEffect(Unit) { onDispose { AlarmSound.stopPreview() } }
    LaunchedEffect(Unit) {
        while (true) {
            try { KuotaUsage.sample(ctx) } catch (e: Exception) { }
            tick++
            delay(3000)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        Kuota.boot(ctx)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
            AlarmSound.stopPreview(); previewing = null
            toneName = kuotaToneName(ctx, uri)
            tone = "u:$uri"
            KuotaStore.setTone(ctx, tone, toneName)
        }
    }

    fun togglePreview(t: String) {
        if (previewing == t) { AlarmSound.stopPreview(); previewing = null }
        else { AlarmSound.startPreview(ctx, t); previewing = t }
    }

    // dibaca ulang tiap 3 detik (tick berubah)
    val remain = remember(tick) { KuotaStore.remainMb(ctx) }
    val okTs = remember(tick) { KuotaStore.lastOkTs(ctx) }
    val err = remember(tick) { KuotaStore.lastError(ctx) }
    val raw = remember(tick) { KuotaStore.lastRaw(ctx) }
    val hist = remember(tick) { KuotaStore.history(ctx) }
    val usage = remember(tick) { KuotaUsage.snapshot(ctx) }
    val hasCall = remember(tick) { KuotaUssd.hasPerm(ctx) }
    val notifOk = remember(tick) {
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val fsOk = remember(tick) {
        Build.VERSION.SDK_INT < 34 || ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
    }
    val battOk = remember(tick) {
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }
    val accOn = remember(tick) { KuotaUssdAcc.isEnabled(ctx) }
    val overlayOk = remember(tick) { Settings.canDrawOverlays(ctx) }
    var preferAcc by remember { mutableStateOf(KuotaStore.preferAcc(ctx)) }
    val low = remain >= 0 && remain <= threshold

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) }
        Text("Lexiaa Kuota", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Sisa kuota XL diambil langsung dari balasan USSD XL, bukan hitungan sendiri.", color = SOFT, fontSize = 13.sp)

        // ---- sisa kuota
        Glass(Modifier.fillMaxWidth()) {
            Text("Sisa kuota XL", color = SOFT, fontSize = 13.sp)
            Text(
                if (remain >= 0) kuotaFmtMb(remain) else "—",
                fontSize = 44.sp, fontWeight = FontWeight.Bold, color = if (low) K_RED else Color.White
            )
            Text(
                when {
                    remain < 0 -> "Belum ada data. Tekan Cek sekarang."
                    low -> "Rendah (batas peringatan ${kuotaFmtMb(threshold.toDouble())})"
                    else -> "Aman"
                } + if (okTs > 0) " · dicek ${ago(okTs)}" else "",
                color = if (low) K_RED else K_OK, fontSize = 13.sp
            )
            if (err.isNotEmpty()) Text(err, color = K_RED, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    if (!checking) {
                        if (!hasCall) {
                            Toast.makeText(ctx, "Izinkan akses Telepon dulu (lihat kartu Izin)", Toast.LENGTH_LONG).show()
                        } else {
                            checking = true
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { KuotaUssd.check(ctx) }
                                checking = false
                                tick++
                                Toast.makeText(
                                    ctx, if (r.ok) "Sisa kuota: ${kuotaFmtMb(r.remainMb)}" else "Gagal: ${r.error}", Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (checking) "Menunggu balasan XL…" else "Cek sekarang") }
        }

        // ---- izin
        if (!hasCall || !notifOk || !fsOk || !battOk) {
            Glass(Modifier.fillMaxWidth()) {
                Text("Izin yang dibutuhkan", fontWeight = FontWeight.Bold)
                if (!hasCall || !notifOk) {
                    Text("Telepon (kirim USSD), info SIM, dan notifikasi.", fontSize = 12.sp, color = SOFT)
                    Button(onClick = {
                        val list = mutableListOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
                        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
                        permLauncher.launch(list.toTypedArray())
                    }, modifier = Modifier.fillMaxWidth()) { Text("Izinkan akses") }
                }
                if (!fsOk && Build.VERSION.SDK_INT >= 34) {
                    Text("Layar penuh untuk peringatan di atas lockscreen.", fontSize = 12.sp, color = SOFT)
                    OutlinedButton(onClick = {
                        try {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) { }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Izinkan layar penuh") }
                }
                if (!battOk) {
                    Text("Supaya pemeriksaan tetap jalan di latar belakang.", fontSize = 12.sp, color = SOFT)
                    OutlinedButton(onClick = {
                        try {
                            ctx.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: Exception) { }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Izinkan jalan di latar belakang") }
                }
            }
        }

        // ---- mode layar (aksesibilitas)
        Glass(Modifier.fillMaxWidth()) {
            Text("Mode layar (Aksesibilitas)", fontWeight = FontWeight.Bold)
            Text(
                "Cadangan kalau XL menolak cara biasa. App membuka dialer asli, membaca popup USSD, lalu memilih menunya sendiri. " +
                    "Status: " + (if (accOn) "AKTIF" else "belum aktif"),
                fontSize = 12.sp, color = if (accOn) K_OK else SOFT
            )
            if (!accOn) {
                Button(onClick = {
                    try { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                }, modifier = Modifier.fillMaxWidth()) { Text("1. Buka Pengaturan Aksesibilitas") }
                Text(
                    "Cari \"Lexiaa Kuota\" lalu nyalakan. Kalau tombolnya abu-abu (Android 13+ untuk app di luar Play Store), buka Info app, " +
                        "tekan titik tiga di kanan atas, pilih \"Izinkan pengaturan terbatas\", lalu ulangi.",
                    fontSize = 11.sp, color = SOFT
                )
                OutlinedButton(onClick = {
                    try {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }, modifier = Modifier.fillMaxWidth()) { Text("Buka Info app") }
            }
            if (!overlayOk) {
                Text("Supaya dialer bisa dibuka otomatis saat cek berkala di latar belakang:", fontSize = 12.sp, color = SOFT)
                OutlinedButton(onClick = {
                    try {
                        ctx.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) { }
                }, modifier = Modifier.fillMaxWidth()) { Text("Izinkan tampil di atas app lain") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Selalu pakai mode ini", Modifier.weight(1f))
                Switch(checked = preferAcc, onCheckedChange = { preferAcc = it; KuotaStore.setPreferAcc(ctx, it) })
            }
        }

        // ---- pemakaian
        Glass(Modifier.fillMaxWidth()) {
            Text("Pemakaian data seluler", fontWeight = FontWeight.Bold)
            KRow("Kecepatan sekarang", kuotaFmtBytes(usage.rate.toLong()) + "/dtk")
            KRow("Menit ini", kuotaFmtBytes(usage.thisMin))
            KRow("Menit lalu", kuotaFmtBytes(usage.prevMin))
            KRow("1 jam terakhir", kuotaFmtBytes(usage.lastHour))
            KRow("Hari ini", kuotaFmtBytes(usage.today))
            KRow("Kemarin", kuotaFmtBytes(usage.yesterday))
            KRow("7 hari terakhir", kuotaFmtBytes(usage.week))
            Text(
                "Diukur dari data seluler HP (wifi tidak dihitung), mulai sejak fitur ini aktif. Angka XL tetap yang paling benar untuk sisa kuota.",
                fontSize = 11.sp, color = SOFT
            )
        }

        // ---- pengaturan
        Glass(Modifier.fillMaxWidth()) {
            Text("Pengaturan", fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Cek kuota otomatis", Modifier.weight(1f))
                Switch(checked = auto, onCheckedChange = { auto = it; KuotaStore.setAuto(ctx, it) })
            }
            Text("Cek tiap", color = SOFT, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 15, 30, 60).forEach { m ->
                    KChip("$m mnt", interval == m) { interval = m; KuotaStore.setIntervalMin(ctx, m) }
                }
            }
            Text("Peringatan bunyi kalau sisa kuota di bawah", color = SOFT, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(200, 500, 1000, 2000).forEach { mb ->
                    KChip(if (mb >= 1000) "${mb / 1000} GB" else "$mb MB", threshold == mb) {
                        threshold = mb; thText = mb.toString(); KuotaStore.setThresholdMb(ctx, mb)
                    }
                }
            }
            OutlinedTextField(
                value = thText,
                onValueChange = { v ->
                    thText = v.filter { it.isDigit() }.take(6)
                    val n = thText.toIntOrNull()
                    if (n != null && n >= 10) { threshold = n; KuotaStore.setThresholdMb(ctx, n) }
                },
                singleLine = true, label = { Text("Batas custom (MB)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = code, onValueChange = { code = it; KuotaStore.setCode(ctx, it.trim()) },
                singleLine = true, label = { Text("Kode USSD cek kuota") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = steps, onValueChange = { steps = it; KuotaStore.setSteps(ctx, it) },
                singleLine = true, label = { Text("Langkah lanjutan (opsional, misal 1,2)") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = filter, onValueChange = { filter = it; KuotaStore.setFilter(ctx, it) },
                singleLine = true, label = { Text("Hitung hanya baris berisi kata (opsional)") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Kalau *808# langsung menampilkan kuota, kosongkan Langkah lanjutan. Kalau berupa menu, isi pilihan menunya berurutan dipisah koma. " +
                    "Kalau ada beberapa jenis kuota (utama, malam, dll), isi kata kunci misal: utama",
                fontSize = 11.sp, color = SOFT
            )
        }

        // ---- dering
        Glass(Modifier.fillMaxWidth()) {
            Text("Dering peringatan", fontWeight = FontWeight.Bold)
            Text("Volume alarm otomatis dimaksimalkan dan baru berhenti setelah kamu tekan \"Baik, Otw\".", fontSize = 12.sp, color = SOFT)
            AlarmSound.names.forEachIndexed { i, name ->
                val t = "b$i"
                Row(
                    Modifier.fillMaxWidth().clickable { tone = t; KuotaStore.setTone(ctx, t, "") },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = tone == t, onClick = { tone = t; KuotaStore.setTone(ctx, t, "") })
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
            OutlinedButton(onClick = { picker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Pilih MP3 sendiri") }
        }

        // ---- tes peringatan
        Glass(Modifier.fillMaxWidth()) {
            Text("Tes peringatan", fontWeight = FontWeight.Bold)
            Text("Munculkan layar peringatan + dering seperti saat kuota benar-benar menipis.", fontSize = 12.sp, color = SOFT)
            Button(onClick = {
                AlarmSound.stopPreview(); previewing = null
                try { KuotaAlert.fireSoon(ctx, true) } catch (e: Exception) { }
                try {
                    ctx.startActivity(
                        Intent(ctx, KuotaAlertActivity::class.java)
                            .putExtra(KuotaAlertService.EXTRA_TEST, true)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) { }
            }, modifier = Modifier.fillMaxWidth()) { Text("Tes peringatan sekarang") }
        }

        // ---- balasan terakhir & riwayat
        Glass(Modifier.fillMaxWidth()) {
            Text("Balasan XL terakhir", fontWeight = FontWeight.Bold)
            Text(if (raw.isBlank()) "Belum ada." else raw, fontSize = 12.sp, color = SOFT)
            if (hist.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Riwayat pemeriksaan", fontWeight = FontWeight.Bold)
                hist.take(10).forEach { (ts, mb) -> KRow(clock(ts), kuotaFmtMb(mb)) }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
