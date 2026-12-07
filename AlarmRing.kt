package com.mltracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

class AlarmService : Service() {
    companion object {
        const val ACTION_STOP = "com.mltracker.ALARM_STOP"
        const val ACTION_SNOOZE = "com.mltracker.ALARM_SNOOZE"
        const val ACTION_DISMISSED = "com.mltracker.ALARM_DISMISSED"
        const val ACTION_RINGING = "com.mltracker.ALARM_RINGING" // alarm baru mulai berbunyi (mengganti yang lama)
        const val EXTRA_CODE = "alarm_code"
        private const val PREF_RING = "alarm_ring" // alarm yang sedang berbunyi, supaya bisa lanjut kalau service dimatikan sistem
        const val CHANNEL = "alarm_ring_v1"
        const val NOTIF_ID = 4242
        private const val TICK_MS = 1000L // jaga volume tetap maksimal & dering tetap menyala
    }

    private var player: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null
    private var oldVol = -1
    private var current: AlarmItem? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            keepLoud()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> endRinging()
            ACTION_SNOOZE -> {
                // alarm mode kata kunci tidak bisa ditunda, hanya bisa dimatikan dengan kata kunci
                if (current?.needCode != true) {
                    current?.let { AlarmScheduler.snooze(this, it) }
                    endRinging()
                }
            }
            else -> if (intent == null) resume() // dihidupkan ulang sistem setelah sempat dimatikan
            else begin(intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1))
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Alarm", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotif(a: AlarmItem?, code: String): Notification {
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, AlarmActivity::class.java).putExtra(AlarmScheduler.EXTRA_ID, a?.id ?: -1)
                .putExtra(EXTRA_CODE, code)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            fl
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, AlarmService::class.java).setAction(ACTION_STOP), fl
        )
        val snz = PendingIntent.getService(
            this, 3, Intent(this, AlarmService::class.java).setAction(ACTION_SNOOZE), fl
        )
        val time = if (a != null) "%02d:%02d".format(a.hour, a.minute) else ""
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (a == null || a.label.isBlank()) "Alarm" else a.label)
            .setContentText(if (code.isNotEmpty()) "$time · ketik kode untuk mematikan" else time)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
        // mode kata kunci: tidak ada tombol Tunda/Matikan di notifikasi, harus buka layar alarm dan mengetik kata kunci
        if (a?.needCode != true) {
            b.addAction(0, "Tunda", snz)
            b.addAction(0, "Matikan", stop)
        }
        return b.build()
    }

    /**
     * Mulai berbunyi. Kalau ada alarm lain yang masih berbunyi, alarm lama otomatis berhenti dan
     * digantikan alarm baru ini (releaseRinging di bawah), dan alarm baru ini juga tidak berhenti sendiri.
     */
    private fun begin(id: Int, savedCode: String? = null) {
        val a = AlarmStore.get(this, id)
        // mode kode: kode acak baru tiap alarm berbunyi (atau kode yang sama kalau service hanya dihidupkan ulang)
        val code = if (a?.needCode == true) (savedCode?.takeIf { it.isNotEmpty() } ?: AlarmKey.generate()) else ""
        ensureChannel()
        // wajib segera dipanggil setelah startForegroundService
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotif(a, code), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        if (a == null) { endRinging(); return }

        releaseRinging()
        current = a
        getSharedPreferences(PREF_RING, Context.MODE_PRIVATE).edit()
            .putInt("id", a.id).putString("code", code).apply()

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mltracker:alarm").apply {
            acquire() // tanpa batas waktu, dilepas di releaseRinging()
        }

        // volume alarm dipaksa maksimal selama berdering, dikembalikan setelah dimatikan
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        oldVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
        try {
            am.setStreamVolume(AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (e: SecurityException) { }

        try {
            player = AlarmSound.create(this, a.tone).also { it.start() }
        } catch (e: Exception) { }
        vibrate(true)
        handler.postDelayed(tick, TICK_MS)
        // kalau layar alarm lama masih terbuka, isinya diganti alarm yang baru
        sendBroadcast(
            Intent(ACTION_RINGING).setPackage(packageName)
                .putExtra(AlarmScheduler.EXTRA_ID, a.id).putExtra(EXTRA_CODE, code)
        )
    }

    /** Service sempat dimatikan sistem saat alarm berbunyi: lanjutkan alarm yang tadi (kode yang sama). */
    private fun resume() {
        val p = getSharedPreferences(PREF_RING, Context.MODE_PRIVATE)
        val id = p.getInt("id", -1)
        if (id < 0) { stopSelf(); return }
        try { begin(id, p.getString("code", null)) } catch (e: Exception) { stopSelf() }
    }

    /** Dipanggil tiap detik: volume alarm dipaksa maksimal lagi dan dering dihidupkan lagi kalau sempat berhenti. */
    private fun keepLoud() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (am.getStreamVolume(AudioManager.STREAM_ALARM) < max) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
            }
        } catch (e: Exception) { }
        val playing = try { player?.isPlaying == true } catch (e: Exception) { false }
        if (!playing) {
            val a = current ?: return
            try { player?.release() } catch (e: Exception) { }
            player = try { AlarmSound.create(this, a.tone).also { it.start() } } catch (e: Exception) { null }
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(on: Boolean) {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (!on) { v.cancel(); return }
        val aa = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 500), 0), aa)
    }

    private fun releaseRinging() {
        handler.removeCallbacks(tick)
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        try { vibrate(false) } catch (e: Exception) { }
        if (oldVol >= 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_ALARM, oldVol, 0)
            } catch (e: Exception) { }
            oldVol = -1
        }
        try { if (wake?.isHeld == true) wake?.release() } catch (e: Exception) { }
        wake = null
    }

    private fun endRinging() {
        releaseRinging()
        current = null
        getSharedPreferences(PREF_RING, Context.MODE_PRIVATE).edit().clear().apply()
        sendBroadcast(Intent(ACTION_DISMISSED).setPackage(packageName))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        releaseRinging()
        super.onDestroy()
    }
}

/** Layar alarm penuh yang muncul di atas lockscreen. */
class AlarmActivity : ComponentActivity() {
    private var alarm by mutableStateOf<AlarmItem?>(null)
    private var ringCode by mutableStateOf("")

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { finish() }
    }

    // alarm baru menyusul saat layar ini terbuka: isi layar langsung diganti alarm yang baru
    private val ringingReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { if (i != null) load(i) }
    }

    private fun load(i: Intent) {
        alarm = AlarmStore.get(this, i.getIntExtra(AlarmScheduler.EXTRA_ID, -1))
        ringCode = i.getStringExtra(AlarmService.EXTRA_CODE) ?: ""
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(intent)
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) // keyboard tidak menutupi kolom kode
        ContextCompat.registerReceiver(
            this, dismissReceiver, IntentFilter(AlarmService.ACTION_DISMISSED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this, ringingReceiver, IntentFilter(AlarmService.ACTION_RINGING),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        load(intent)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8B5CF6))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0720), contentColor = Color.White) {
                    val a = alarm
                    RingScreen(
                        time = if (a != null) "%02d:%02d".format(a.hour, a.minute) else "--:--",
                        label = a?.label ?: "",
                        snooze = a?.snooze ?: 5,
                        needCode = a?.needCode ?: false,
                        code = ringCode,
                        onSnooze = { send(AlarmService.ACTION_SNOOZE) },
                        onStop = { send(AlarmService.ACTION_STOP) }
                    )
                }
            }
        }
    }

    private fun send(action: String) {
        startService(Intent(this, AlarmService::class.java).setAction(action))
        finish()
    }

    override fun onDestroy() {
        try { unregisterReceiver(dismissReceiver) } catch (e: Exception) { }
        try { unregisterReceiver(ringingReceiver) } catch (e: Exception) { }
        super.onDestroy()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun RingScreen(
    time: String, label: String, snooze: Int, needCode: Boolean, code: String,
    onSnooze: () -> Unit, onStop: () -> Unit
) {
    // state di-reset tiap kali alarm (kode) berganti
    var typed by remember(code) { mutableStateOf("") }
    var wrong by remember(code) { mutableStateOf(false) }
    var asking by remember(code) { mutableStateOf(false) } // true setelah "Matikan" ditekan: kolom ketik + keyboard muncul
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    fun tryStop() { if (AlarmKey.matches(typed, code)) onStop() else wrong = true }
    BackHandler(enabled = needCode) { } // mode kode: tombol back tidak menutup layar alarm

    LaunchedEffect(asking, code) {
        if (asking) {
            delay(150)
            try { focus.requestFocus() } catch (e: Exception) { }
            keyboard?.show()
        }
    }

    ProvideTextStyle(TextStyle(color = Color.White, shadow = Shadow(Color(0xAAA78BFA), Offset.Zero, 14f))) {
        Box(Modifier.fillMaxSize()) {
            Image(painterResource(R.drawable.bg_ungu), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x440B0720), Color(0xEE0B0720)))))
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.weight(1f))
                Text("ALARM", fontSize = 14.sp, color = SOFT, letterSpacing = 4.sp)
                Text(
                    time, fontSize = if (asking) 48.sp else 84.sp, fontWeight = FontWeight.Bold,
                    style = shimmerStyle(blur = 26f, span = 1400f)
                )
                if (label.isNotBlank()) Text(label, fontSize = 20.sp, color = SOFT, textAlign = TextAlign.Center)
                if (needCode) {
                    Spacer(Modifier.height(18.dp))
                    Text("Kode untuk mematikan alarm", fontSize = 14.sp, color = SOFT)
                    Text(code, fontSize = 52.sp, fontWeight = FontWeight.Bold, letterSpacing = 10.sp)
                }
                Spacer(Modifier.weight(1f))
                if (needCode) {
                    if (asking) {
                        OutlinedTextField(
                            value = typed,
                            onValueChange = { typed = it.take(AlarmKey.LENGTH + 4); wrong = false },
                            singleLine = true, isError = wrong,
                            label = { Text("Ketik kode di atas") },
                            supportingText = if (wrong) { { Text("Kode salah") } } else null,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { tryStop() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus)
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    Button(
                        onClick = { if (!asking) asking = true else tryStop() },
                        modifier = Modifier.fillMaxWidth().height(68.dp)
                    ) {
                        Text("Matikan", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                        Text("Tunda $snooze menit", fontSize = 18.sp)
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = onStop, modifier = Modifier.fillMaxWidth().height(68.dp)) {
                        Text("Matikan", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
