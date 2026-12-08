package com.mltracker

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Service pemutar: musik tetap jalan saat app ditutup, dengan notifikasi kontrol otomatis. */
@OptIn(UnstableApi::class)
class MusicService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // Link YouTube Music (music.youtube.com/watch?v=ID) diubah jadi URL stream asli tepat sebelum diputar,
        // karena URL stream YouTube kedaluwarsa dalam beberapa jam.
        val http = DefaultDataSource.Factory(
            this,
            DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        )
        val resolving = ResolvingDataSource.Factory(http) { spec ->
            val u = spec.uri
            if (u.host == YtMusic.HOST) {
                val id = u.getQueryParameter("v") ?: throw java.io.IOException("ID video kosong")
                spec.withUri(Uri.parse(YtMusic.streamUrl(id)))
            } else spec
        }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }
}

/**
 * Kontrol pemutar untuk layar. Antrean awal berisi lagu yang diketuk; sebelum antrean habis,
 * lagu putar penuh bergenre sama ditambahkan otomatis (autoplay), jadi tidak pernah berhenti.
 */
@OptIn(UnstableApi::class)
object MusicPlayer {
    var controller: MediaController? = null
    val current = mutableStateOf<Track?>(null)
    val playing = mutableStateOf(false)
    val buffering = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)

    private val byKey = HashMap<String, Track>()
    private val played = LinkedHashSet<String>()
    private var appCtx: Context? = null
    private var connecting = false
    private var pending: ((MediaController) -> Unit)? = null
    private var topping = false
    private var advance = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val t = mediaItem?.mediaId?.let { byKey[it] }
            current.value = t
            if (t != null) {
                played.add(t.key)
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    appCtx?.let { MusicStore.recordPlay(it, t) }
                }
            }
            topUp()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playing.value = isPlaying
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            buffering.value = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_ENDED) {
                advance = true
                topUp()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            MusicPlayer.error.value = "Lagu ini gagal diputar, lanjut ke berikutnya"
            val c = controller ?: return
            if (c.hasNextMediaItem()) {
                c.seekToNextMediaItem()
                c.prepare()
                c.play()
            } else {
                advance = true
                topUp()
            }
        }
    }

    /** Sambungkan ke service. Aman dipanggil berulang. */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        val c0 = controller
        if (c0 != null && c0.isConnected) return
        if (connecting) return
        connecting = true
        val token = SessionToken(app, ComponentName(app, MusicService::class.java))
        val f = MediaController.Builder(app, token).buildAsync()
        f.addListener({
            connecting = false
            try {
                val c = f.get()
                controller = c
                c.addListener(listener)
                playing.value = c.isPlaying
                val id = c.currentMediaItem?.mediaId
                if (id != null) current.value = byKey[id]
                val p = pending
                pending = null
                p?.invoke(c)
            } catch (e: Exception) {
                error.value = "Pemutar gagal dimulai"
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun whenReady(ctx: Context, action: (MediaController) -> Unit) {
        val c = controller
        if (c != null && c.isConnected) {
            action(c)
            return
        }
        controller = null
        pending = action
        init(ctx)
    }

    private fun toItem(t: Track): MediaItem {
        byKey[t.key] = t
        val meta = MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
        if (t.cover.isNotBlank()) meta.setArtworkUri(Uri.parse(t.cover))
        return MediaItem.Builder()
            .setMediaId(t.key)
            .setUri(t.audioUrl)
            .setMediaMetadata(meta.build())
            .build()
    }

    /** Putar [track]; [queue] (kalau ada) jadi antrean, dimulai dari [track]. */
    fun play(ctx: Context, track: Track, queue: List<Track> = listOf(track)) {
        val q = if (queue.any { it.key == track.key }) queue else listOf(track) + queue
        val start = q.indexOfFirst { it.key == track.key }.coerceAtLeast(0)
        whenReady(ctx) { c ->
            played.clear()
            played.add(track.key)
            topping = false
            advance = false
            c.setMediaItems(q.map { toItem(it) }, start, 0L)
            c.prepare()
            c.play()
            current.value = track
            appCtx?.let { MusicStore.recordPlay(it, track) }
            topUp()
        }
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() {
        val c = controller ?: return
        if (c.hasNextMediaItem()) {
            c.seekToNextMediaItem()
        } else {
            advance = true
            topUp()
        }
    }

    fun previous() {
        controller?.seekToPrevious()
    }

    fun seekTo(ms: Long) {
        controller?.seekTo(ms)
    }

    /** Tambah lagu pilihan di urutan berikutnya. */
    fun playNext(ctx: Context, t: Track) {
        whenReady(ctx) { c ->
            val idx = (c.currentMediaItemIndex + 1).coerceAtMost(c.mediaItemCount)
            c.addMediaItem(idx, toItem(t))
        }
    }

    /**
     * Isi antrean dengan lagu bergenre sama kalau sisa lagu di antrean tinggal sedikit,
     * atau kalau antrean sudah habis (lalu langsung lanjut memutar).
     */
    private fun topUp() {
        val c = controller ?: return
        val seed = current.value ?: return
        val left = c.mediaItemCount - c.currentMediaItemIndex - 1
        if (left > 2 && !advance) return
        if (topping) return
        topping = true
        val exclude = HashSet<String>(played)
        for (i in 0 until c.mediaItemCount) exclude.add(c.getMediaItemAt(i).mediaId)
        scope.launch {
            val more = try {
                withContext(Dispatchers.IO) { MusicApi.related(seed, exclude) }
            } catch (e: Exception) {
                emptyList()
            }
            topping = false
            val ctl = controller
            if (ctl != null && more.isNotEmpty()) {
                val wasLast = !ctl.hasNextMediaItem()
                ctl.addMediaItems(more.map { toItem(it) })
                if (advance && wasLast) {
                    ctl.seekToNextMediaItem()
                    ctl.play()
                }
            }
            advance = false
        }
    }
}
