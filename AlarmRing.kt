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
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

class AlarmService : Service() {
    companion object {
        const val ACTION_STOP = "com.mltracker.ALARM_STOP"
        const val ACTION_SNOOZE = "com.mltracker.ALARM_SNOOZE"
        const val ACTION_DISMISSED = "com.mltracker.ALARM_DISMISSED"
        const val CHANNEL = "alarm_ring_v1"
        const val NOTIF_ID = 4242
        private const val TIMEOUT_MS = 5 * 60_000L
    }

    private var player: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null
    private var oldVol = -1
    private var current: AlarmItem? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { endRinging() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> endRinging()
            ACTION_SNOOZE -> {
                current?.let { AlarmScheduler.snooze(this, it) }
                endRinging()
            }
            else -> begin(intent?.getIntExtra(AlarmScheduler.EXTRA_ID, -1) ?: -1)
        }
        return START_NOT_STICKY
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

    private fun buildNotif(a: AlarmItem?): Notification {
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, AlarmActivity::class.java).putExtra(AlarmScheduler.EXTRA_ID, a?.id ?: -1)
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
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (a == null || a.label.isBlank()) "Alarm" else a.label)
            .setContentText(time)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(0, "Tunda", snz)
            .addAction(0, "Matikan", stop)
            .build()
    }

    private fun begin(id: Int) {
        val a = AlarmStore.get(this, id)
        ensureChannel()
        // wajib segera dipanggil setelah startForegroundService
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotif(a), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        if (a == null) { endRinging(); return }

        releaseRinging()
        current = a

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mltracker:alarm").apply {
            acquire(TIMEOUT_MS + 10_000L)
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
        handler.postDelayed(timeout, TIMEOUT_MS)
    }

    @Suppress("DEPRECATION")
    private fun vibrate(on: Boolean) {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        if (!on) { v.cancel(); return }
        val aa = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        // getar kekuatan penuh (255) dan hampir tanpa jeda: 1200 ms nyala, 80 ms jeda
        val timings = longArrayOf(0, 1200, 80)
        val effect = if (v.hasAmplitudeControl())
            VibrationEffect.createWaveform(timings, intArrayOf(0, 255, 0), 0)
        else
            VibrationEffect.createWaveform(timings, 0)
        v.vibrate(effect, aa)
    }

    private fun releaseRinging() {
        handler.removeCallbacks(timeout)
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
    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { finish() }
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
        ContextCompat.registerReceiver(
            this, dismissReceiver, IntentFilter(AlarmService.ACTION_DISMISSED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val a = AlarmStore.get(this, intent.getIntExtra(AlarmScheduler.EXTRA_ID, -1))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8B5CF6))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0720), contentColor = Color.White) {
                    RingScreen(
                        time = if (a != null) "%02d:%02d".format(a.hour, a.minute) else "--:--",
                        label = a?.label ?: "",
                        snooze = a?.snooze ?: 5,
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
        super.onDestroy()
    }
}

@Composable
private fun RingScreen(time: String, label: String, snooze: Int, onSnooze: () -> Unit, onStop: () -> Unit) {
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
                Text(time, fontSize = 84.sp, fontWeight = FontWeight.Bold, style = shimmerStyle(blur = 26f, span = 1400f))
                if (label.isNotBlank()) Text(label, fontSize = 20.sp, color = SOFT, textAlign = TextAlign.Center)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                    Text("Tunda $snooze menit", fontSize = 18.sp)
                }
                Spacer(Modifier.height(14.dp))
                Button(onClick = onStop, modifier = Modifier.fillMaxWidth().height(68.dp)) {
                    Text("Matikan", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
