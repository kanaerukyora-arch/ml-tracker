package com.mltracker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Switch
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.ContextCompat
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val GOLD = Color(0xFFFBBF24)
private val RED = Color(0xFFF87171)
private val USER_RE = Regex("^[a-z0-9_]{3,20}$")
private val PASS_RE = Regex("^[A-Za-z0-9]{6}$")

// ====================== API STREAK ======================

/** Api digambar sendiri. alive=false -> abu-abu padam. animate=true -> berkedip + percikan. */
@Composable
fun FlameIcon(dp: Dp, alive: Boolean, animate: Boolean, app: PlayApp = Apps.ML) {
    val t = rememberInfiniteTransition(label = "flame")
    val flick by t.animateFloat(
        0.93f, 1.07f, infiniteRepeatable(tween(520, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "flick"
    )
    val sway by t.animateFloat(
        -0.05f, 0.05f, infiniteRepeatable(tween(760, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sway"
    )
    val phase by t.animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "phase"
    )
    val on = animate && alive
    val k = if (on) flick else 1f
    val sw = if (on) sway else 0f

    Canvas(Modifier.size(dp)) {
        val u = this.size.minDimension / 24f
        fun px(x: Float, y: Float) = (x + sw * (22f - y)) * u
        fun py(y: Float) = (22f - (22f - y) * k) * u
        fun Path.mv(x: Float, y: Float) = moveTo(px(x, y), py(y))
        fun Path.cb(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) =
            cubicTo(px(x1, y1), py(y1), px(x2, y2), py(y2), px(x3, y3), py(y3))

        if (alive) {
            val c = Offset(12f * u, 15f * u)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(if (app.isMl) Color(0x66FF7A00) else Color(0x6638BDF8), Color.Transparent),
                    center = c, radius = 13f * u
                ),
                radius = 13f * u, center = c
            )
        }

        val outer = Path().apply {
            mv(12f, 2f)
            cb(13f, 6.5f, 19f, 9.5f, 19f, 15.5f)
            cb(19f, 19.5f, 16f, 22f, 12f, 22f)
            cb(8f, 22f, 5f, 19.5f, 5f, 15.5f)
            cb(5f, 12.5f, 6.8f, 10.5f, 8f, 8.5f)
            cb(8.6f, 10.2f, 9.6f, 10.8f, 10.6f, 10.4f)
            cb(10f, 7.5f, 10.4f, 4.5f, 12f, 2f)
            close()
        }
        val inner = Path().apply {
            mv(12f, 11f)
            cb(13f, 13.5f, 16f, 14.5f, 16f, 17.5f)
            cb(16f, 20f, 14f, 21.5f, 12f, 21.5f)
            cb(10f, 21.5f, 8f, 20f, 8f, 17.5f)
            cb(8f, 15.5f, 9.5f, 14.5f, 10f, 13f)
            cb(10.6f, 14f, 11.4f, 14.2f, 11.8f, 13.8f)
            cb(11.4f, 12.6f, 11.6f, 11.8f, 12f, 11f)
            close()
        }
        val outerColors = when {
            !alive -> listOf(Color(0xFF7C7898), Color(0xFF55516F))
            app.isMl -> listOf(Color(0xFFFFB020), Color(0xFFFF4500))
            else -> listOf(Color(0xFF38BDF8), Color(0xFF1D4ED8))      // api TikTok: biru
        }
        val innerColors = when {
            !alive -> listOf(Color(0xFF9C98B6), Color(0xFF7C7898))
            app.isMl -> listOf(Color(0xFFFFF176), Color(0xFFFFC107))
            else -> listOf(Color(0xFFE0F2FE), Color(0xFF7DD3FC))
        }
        drawPath(outer, Brush.verticalGradient(outerColors, startY = py(2f), endY = 22f * u))
        drawPath(inner, Brush.verticalGradient(innerColors, startY = py(11f), endY = 22f * u))

        if (on) {
            for (i in 0..2) {
                val pr = (phase + i / 3f) % 1f
                drawCircle(
                    (if (app.isMl) Color(0xFFFFD54F) else Color(0xFFBAE6FD)).copy(alpha = (1f - pr) * 0.9f),
                    radius = (1.1f - pr * 0.6f) * u,
                    center = Offset((8f + i * 4f) * u, (16f - pr * 14f) * u)
                )
            }
        }
    }
}

@Composable
fun StreakCard(me: MyStats?, onRestore: () -> Unit, app: PlayApp = Apps.ML) {
    Glass(Modifier.fillMaxWidth()) {
        if (me == null) {
            Text("Memuat streak ${app.label}...", color = SOFT)
        } else {
            val alive = me.streak > 0
            val g = app.goalMin
            val sub = when {
                me.canRestore -> "Kemarin bolong. Pulihkan sekarang sebelum api hangus!"
                alive && !me.todayOk -> "${app.verb} minimal $g menit hari ini biar api tetap nyala"
                alive -> "Aman! Target $g menit hari ini sudah tercapai"
                else -> "Api padam. ${app.verb} minimal $g menit buat nyalain lagi"
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlameIcon(64.dp, alive, me.streak >= 3, app)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (alive) "${me.streak} hari berturut-turut" else "Api padam",
                        fontSize = 20.sp, fontWeight = FontWeight.Bold
                    )
                    Text(
                        app.label, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp, color = app.accentSoft
                    )
                    Text(sub, fontSize = 13.sp, color = SOFT)
                }
            }
            if (me.canRestore) {
                Spacer(Modifier.height(10.dp))
                Button(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
                    Text("Pulihkan api ${app.name} (sisa ${me.restoresLeft} dari 3 bulan ini)")
                }
            }
        }
    }
}

@Composable
fun StreakCelebrate(n: Int, app: PlayApp, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Glass(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                FlameIcon(120.dp, true, true, app)
                Text(
                    "$n HARI", fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    style = shimmerStyle(
                        glow = if (app.isMl) Color(0xFFFF7A00) else Color(0xFF0EA5E9),
                        base = app.accentSoft, blur = 24f, span = 700f
                    )
                )
                Text(app.label, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, color = app.accentSoft)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Streak api lo nyala! ${app.verb} minimal ${app.goalMin} menit tiap hari biar ga padam.",
                    textAlign = TextAlign.Center, color = SOFT
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onClose) { Text("Mantap") }
            }
        }
    }
}

// ====================== PENGINGAT API ======================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderCard() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(StreakReminder.enabled(ctx)) }
    var h by remember { mutableIntStateOf(StreakReminder.hour(ctx)) }
    var m by remember { mutableIntStateOf(StreakReminder.minute(ctx)) }
    var editing by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun needPerm(): Boolean = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    LaunchedEffect(Unit) {
        if (on && needPerm()) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pengingat api streak", fontWeight = FontWeight.Bold)
                Text(
                    "Notifikasi jam %02d:%02d kalau target belum tercapai (ML 30 menit, TikTok 60 menit)".format(h, m),
                    fontSize = 12.sp, color = SOFT
                )
            }
            Switch(checked = on, onCheckedChange = { v ->
                on = v
                StreakReminder.setEnabled(ctx, v)
                if (v && needPerm()) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            })
        }
        Row {
            TextButton(onClick = { editing = true }) { Text("Ubah jam") }
            TextButton(onClick = { StreakReminder.test(ctx) }) { Text("Tes notifikasi") }
        }
    }

    if (editing) {
        val ts = rememberTimePickerState(h, m, true)
        Dialog(onDismissRequest = { editing = false }) {
            Glass(Modifier.fillMaxWidth()) {
                Text("Jam pengingat", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimeInput(state = ts) }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editing = false }, modifier = Modifier.weight(1f)) { Text("Batal") }
                    Button(onClick = {
                        h = ts.hour
                        m = ts.minute
                        StreakReminder.setTime(ctx, h, m)
                        editing = false
                    }, modifier = Modifier.weight(1f)) { Text("Simpan") }
                }
            }
        }
    }
}

// ====================== SPOTLIGHT JUARA 1 ======================

@Composable
private fun MiniStat(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 11.sp, color = SOFT, maxLines = 1)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Kartu Juara 1 versi ringkas (setengah lebar): ML di kiri, TikTok di kanan. */
@Composable
fun Spotlight(top: LbRow?, loaded: Boolean, app: PlayApp, modifier: Modifier = Modifier) {
    Glass(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ic(IcKind.Trophy, 16.dp, GOLD)
            Spacer(Modifier.width(6.dp))
            Text("JUARA 1", fontSize = 12.sp, color = GOLD, letterSpacing = 2.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Text(
            app.label, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
            color = app.accentSoft, maxLines = 1
        )
        Spacer(Modifier.height(6.dp))
        if (top == null) {
            Text(
                if (loaded) "Belum ada juara minggu ini." else "Memuat...",
                color = SOFT, fontSize = 12.sp
            )
        } else {
            Text(
                top.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = shimmerStyle(glow = GOLD, base = Color(0xFFFDE68A), blur = 14f, span = 600f)
            )
            Text("@${top.username}", fontSize = 12.sp, color = SOFT, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            MiniStat("Hari ini", fmtShort(top.todayMs))
            MiniStat("Minggu ini", fmtShort(top.weekMs))
            MiniStat("Bulan ini", fmtShort(top.monthMs))
        }
    }
}

// ====================== LEADERBOARD ======================

@Composable
private fun LbItem(r: LbRow, mine: Boolean, app: PlayApp) {
    val medal = when (r.rank) {
        1 -> GOLD
        2 -> Color(0xFFD1D5DB)
        3 -> Color(0xFFD97706)
        else -> Color(0x33FFFFFF)
    }
    Glass(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(medal), contentAlignment = Alignment.Center) {
                Text(
                    "${r.rank}", fontWeight = FontWeight.Bold,
                    color = if (r.rank <= 3) Color(0xFF1F1147) else Color.White
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name + if (mine) " (kamu)" else "", fontWeight = FontWeight.Bold, maxLines = 1)
                Text("@${r.username}", fontSize = 12.sp, color = SOFT)
                Text("Hari ini ${fmtShort(r.todayMs)} · Bulan ${fmtShort(r.monthMs)}", fontSize = 12.sp, color = SOFT)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(fmtShort(r.weekMs), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("minggu ini", fontSize = 11.sp, color = SOFT)
            }
        }
    }
}

@Composable
fun LeaderboardScreen(
    app: PlayApp, onApp: (PlayApp) -> Unit,
    rows: List<LbRow>?, me: MyStats?, loggedIn: Boolean, onRefresh: () -> Unit
) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Leaderboard", Modifier.weight(1f), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onRefresh) { Text("Segarkan") }
                }
                Text(
                    "Urut dari jam ${app.name} minggu ini. Hanya akun yang sudah login yang masuk.",
                    fontSize = 12.sp, color = SOFT
                )
            }
        }
        item { AppSwitch(app, onApp) }
        if (!loggedIn) item {
            Glass(Modifier.fillMaxWidth()) {
                Text("Kamu masuk sebagai Guest. Login atau daftar di menu Profil supaya jam mainmu masuk leaderboard.", color = SOFT)
            }
        }
        if (rows == null) {
            item { Text("Memuat...", color = SOFT) }
        } else if (rows.isEmpty()) {
            item { Text("Belum ada yang masuk leaderboard ${app.name} minggu ini.", color = SOFT) }
        } else {
            items(rows) { r -> LbItem(r, loggedIn && r.username == me?.username, app) }
        }
    }
}

// ====================== PROFIL ======================

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), color = SOFT)
        Text(value, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ProfileScreen(
    me: Map<String, MyStats>, loggedIn: Boolean,
    onRestore: (PlayApp) -> Unit, onAuth: () -> Unit, onLogout: () -> Unit, onRefresh: () -> Unit
) {
    val any = me.values.firstOrNull()
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Text("Profil", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        if (!loggedIn) {
            item {
                Glass(Modifier.fillMaxWidth()) {
                    Text("Guest", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Kamu belum login. Jam main guest tidak masuk leaderboard dan tidak ada api streak.",
                        color = SOFT
                    )
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = onAuth, modifier = Modifier.fillMaxWidth()) { Text("Login / Daftar") }
                }
            }
        } else if (any == null) {
            item {
                Glass(Modifier.fillMaxWidth()) {
                    Text("Memuat profil...", color = SOFT)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onRefresh) { Text("Coba lagi") }
                }
            }
        } else {
            item {
                Glass(Modifier.fillMaxWidth()) {
                    Text(
                        any.name, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        style = shimmerStyle(blur = 14f, span = 800f)
                    )
                    Text("@${any.username}", color = SOFT)
                    Spacer(Modifier.height(8.dp))
                    Apps.ALL.forEach { app ->
                        val r = me[app.key]?.rank
                        Text(
                            if (r != null) "${app.name}: No $r dalam leaderboard"
                            else "${app.name}: belum masuk leaderboard minggu ini",
                            fontWeight = FontWeight.Bold, color = if (r != null) GOLD else SOFT
                        )
                    }
                }
            }
            Apps.ALL.forEach { app ->
                val m = me[app.key]
                if (m != null) {
                    item {
                        Glass(Modifier.fillMaxWidth()) {
                            Text(
                                app.label, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                                color = app.accentSoft
                            )
                            Spacer(Modifier.height(4.dp))
                            StatRow("Jam hari ini", fmt(m.todayMs))
                            StatRow("Jam seminggu", fmt(m.weekMs))
                            StatRow("Jam sebulan", fmt(m.monthMs))
                            StatRow("Api streak", "${m.streak} hari")
                        }
                    }
                }
            }
            Apps.ALL.forEach { app ->
                item { StreakCard(me[app.key], { onRestore(app) }, app) }
            }
            item { ReminderCard() }
            item {
                OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) { Text("Keluar") }
            }
        }
        // tampil untuk guest maupun user yang login
        item { SupabaseActivityCard() }
    }
}

/** Tombol manual: kirim aktivitas ke Supabase supaya project paket gratis tidak di-pause karena sepi seminggu. */
@Composable
fun SupabaseActivityCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf(Cloud.lastPing(ctx)) }
    var msg by remember { mutableStateOf("") }
    Glass(Modifier.fillMaxWidth()) {
        Text("Aktivitas Supabase", fontWeight = FontWeight.Bold)
        Text(
            "Supabase paket gratis bisa di-pause kalau seminggu sepi. Tekan tombol ini untuk mengirim aktivitas " +
                "ke database supaya tidak kena pause.",
            fontSize = 12.sp, color = SOFT
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (last > 0L) "Terakhir dikirim: " +
                java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale("id", "ID")).format(java.util.Date(last))
            else "Belum pernah dikirim dari app ini",
            fontSize = 12.sp, color = SOFT
        )
        if (msg.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(msg, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                if (!busy) {
                    busy = true
                    msg = ""
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Cloud.pingActivity(ctx) }
                        busy = false
                        last = Cloud.lastPing(ctx)
                        msg = if (r.ok > 0) "Berhasil: ${r.ok} dari ${r.total} permintaan terkirim ke Supabase."
                        else "Gagal: ${r.error ?: "tidak ada respon"}"
                    }
                }
            },
            enabled = !busy, modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Mengirim..." else "Kirim aktivitas sekarang") }
    }
}

// ====================== DAFTAR / LOGIN / GUEST ======================

@Composable
fun AuthScreen(onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf("menu") }
    var display by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    BackHandler(enabled = step != "menu") { step = "menu"; err = null }

    fun submit() {
        val reg = step == "register"
        val u = username.trim().lowercase()
        val d = display.trim()
        if (reg && (d.isEmpty() || d.length > 24)) { err = "Nama display 1-24 karakter"; return }
        if (!USER_RE.matches(u)) { err = "Username 3-20 karakter: huruf kecil, angka, atau _"; return }
        if (!PASS_RE.matches(pass)) { err = "Password harus tepat 6 karakter huruf/angka"; return }
        busy = true
        err = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { if (reg) Cloud.signUp(ctx, u, d, pass) else Cloud.login(ctx, u, pass) }
            }
            busy = false
            if (r.isSuccess) onDone("user") else err = r.exceptionOrNull()?.message ?: "Gagal, coba lagi"
        }
    }

    Box(Modifier.fillMaxSize()) {
        Image(painterResource(R.drawable.bg_ungu), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x220B0720), Color(0xDD0B0720)))))
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ProvideTextStyle(TextStyle(color = Color.White, shadow = Shadow(Color(0xAAA78BFA), Offset.Zero, 14f))) {
                Title()
                if (step == "menu") {
                    Button(
                        onClick = { step = "register"; err = null },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) { Text("Daftar", fontSize = 18.sp) }
                    OutlinedButton(
                        onClick = { step = "login"; err = null },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) { Text("Login", fontSize = 18.sp) }
                    TextButton(
                        onClick = { Cloud.setMode(ctx, "guest"); onDone("guest") },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Masuk sebagai Guest") }
                    Text(
                        "Guest bisa lihat leaderboard, tapi jam mainnya tidak masuk peringkat dan tidak ada api streak.",
                        fontSize = 12.sp, color = SOFT, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    val reg = step == "register"
                    Glass(Modifier.fillMaxWidth()) {
                        Text(if (reg) "Daftar Akun" else "Login", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        if (reg) {
                            OutlinedTextField(
                                value = display, onValueChange = { display = it.take(24) },
                                label = { Text("Nama display") }, singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        OutlinedTextField(
                            value = username,
                            onValueChange = { v ->
                                username = v.lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }.take(20)
                            },
                            label = { Text("Username") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = pass,
                            onValueChange = { v ->
                                pass = v.filter { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' }.take(6)
                            },
                            label = { Text("Password (6 huruf/angka)") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (reg) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Username: huruf kecil, angka, atau _ (3-20). Catat passwordmu, belum ada fitur reset password.",
                                fontSize = 12.sp, color = SOFT
                            )
                        }
                        val e = err
                        if (e != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(e, color = RED, fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { submit() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Text(if (busy) "Tunggu..." else if (reg) "Daftar" else "Login", fontSize = 16.sp)
                        }
                        TextButton(
                            onClick = { step = "menu"; err = null },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Kembali") }
                    }
                }
            }
        }
    }
}
