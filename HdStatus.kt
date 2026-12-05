package com.mltracker

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.transformer.Composition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

class VideoInfo(val w: Int, val h: Int, val durMs: Long)
class HdClip(val index: Int, val file: File, val startMs: Long, val endMs: Long)

/**
 * Compress video di HP (H.264 + AAC, maks 720p) supaya WhatsApp tidak perlu kompres ulang agresif.
 * Video dipotong per CLIP_MS dan bitrate dihitung supaya tiap klip muat di bawah TARGET_BYTES.
 * Angka-angka ini hasil perkiraan, bisa diubah setelah dites.
 */
@OptIn(markerClass = [UnstableApi::class])
object HdStatus {
    const val CLIP_MS = 30_000L          // durasi maksimal per klip status
    const val TARGET_BYTES = 15_000_000L // target ukuran file per klip (batas WA sekitar 16 MB)
    const val WARN_BYTES = 16_000_000L
    private const val AUDIO_BPS = 128_000L
    private const val MAX_LONG = 1280f
    private const val MAX_SHORT = 720f

    fun outDir(ctx: Context): File = File(ctx.cacheDir, "hd_status").apply { mkdirs() }

    fun info(ctx: Context, uri: Uri): VideoInfo? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            if (w <= 0 || h <= 0 || d <= 0) null else VideoInfo(w, h, d)
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (e: Exception) { }
        }
    }

    /** Daftar [mulai, selesai] per klip. Sisa di akhir yang kurang dari 1 detik dibuang. */
    fun plan(durMs: Long): List<LongArray> {
        val l = mutableListOf<LongArray>()
        var s = 0L
        while (durMs - s >= 1000L) {
            val e = minOf(s + CLIP_MS, durMs)
            l.add(longArrayOf(s, e))
            s = e
        }
        return l
    }

    /** Ukuran keluaran: sisi panjang maks 1280, sisi pendek maks 720, tidak diperbesar. */
    fun targetSize(w: Int, h: Int): Pair<Int, Int> {
        val scale = minOf(1f, MAX_LONG / maxOf(w, h), MAX_SHORT / minOf(w, h))
        fun ev(x: Float): Int = (((x.roundToInt()) / 2) * 2).coerceAtLeast(2)
        return ev(w * scale) to ev(h * scale)
    }

    fun videoBitrate(clipMs: Long): Int {
        val total = TARGET_BYTES * 8L * 1000L / clipMs
        return (total - AUDIO_BPS).coerceIn(1_500_000L, 8_000_000L).toInt()
    }

    suspend fun compress(
        ctx: Context, uri: Uri, info: VideoInfo, onProgress: (Int, Int, Float) -> Unit
    ): List<HdClip> {
        val dir = outDir(ctx)
        dir.listFiles()?.forEach { it.delete() }
        val parts = plan(info.durMs)
        if (parts.isEmpty()) throw IllegalStateException("Video is too short")
        val (w, h) = targetSize(info.w, info.h)
        val stamp = System.currentTimeMillis()
        val out = ArrayList<HdClip>()
        parts.forEachIndexed { i, p ->
            val f = File(dir, "hd_status_${stamp}_${i + 1}.mp4")
            val whole = p[0] == 0L && p[1] >= info.durMs
            runOne(ctx, uri, p[0], p[1], whole, w, h, videoBitrate(p[1] - p[0]), f) {
                onProgress(i, parts.size, it)
            }
            out.add(HdClip(i + 1, f, p[0], p[1]))
        }
        return out
    }

    /** Harus dipanggil dari main thread (Transformer butuh Looper). */
    private suspend fun runOne(
        ctx: Context, uri: Uri, startMs: Long, endMs: Long, whole: Boolean,
        w: Int, h: Int, bitrate: Int, out: File, onProgress: (Float) -> Unit
    ) = suspendCancellableCoroutine<Unit> { cont ->
        if (out.exists()) out.delete()
        val enc = DefaultEncoderFactory.Builder(ctx)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .build()
        val tr = Transformer.Builder(ctx)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(enc)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (cont.isActive) cont.resume(Unit)
                }
                override fun onError(
                    composition: Composition, exportResult: ExportResult, exportException: ExportException
                ) {
                    if (cont.isActive) cont.resumeWithException(exportException)
                }
            })
            .build()
        val mb = MediaItem.Builder().setUri(uri)
        if (!whole) {
            mb.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs).setEndPositionMs(endMs).build()
            )
        }
        val fx = listOf<Effect>(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT))
        val edited = EditedMediaItem.Builder(mb.build())
            .setEffects(Effects(emptyList(), fx))
            .build()

        val handler = Handler(Looper.getMainLooper())
        val holder = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                if (!cont.isActive) return
                if (tr.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                    onProgress((holder.progress / 100f).coerceIn(0f, 1f))
                }
                handler.postDelayed(this, 300)
            }
        }
        cont.invokeOnCancellation {
            handler.removeCallbacks(poll)
            try { tr.cancel() } catch (e: Exception) { }
        }
        try {
            tr.start(edited, out.absolutePath)
            handler.post(poll)
        } catch (e: Exception) {
            if (cont.isActive) cont.resumeWithException(e)
        }
    }

    fun share(ctx: Context, clip: HdClip) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", clip.file)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            ctx.startActivity(Intent(i).setPackage("com.whatsapp"))
        } catch (e: Exception) {
            try { ctx.startActivity(Intent.createChooser(i, "Share video")) }
            catch (e2: Exception) { Toast.makeText(ctx, "No app to share with", Toast.LENGTH_SHORT).show() }
        }
    }

    /** Simpan ke galeri (Movies/LexiaaTime). Butuh Android 10+. */
    fun saveToGallery(ctx: Context, clip: HdClip): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            val cv = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, clip.file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/LexiaaTime")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val res = ctx.contentResolver
            val dst = res.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: return false
            res.openOutputStream(dst)?.use { o -> clip.file.inputStream().use { it.copyTo(o) } }
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            res.update(dst, done, null, null)
            true
        } catch (e: Exception) {
            false
        }
    }
}

private fun clock(ms: Long): String {
    val s = ms / 1000
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

@Composable
fun HdStatusScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var info by remember { mutableStateOf<VideoInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var part by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var prog by remember { mutableFloatStateOf(0f) }
    var clips by remember { mutableStateOf<List<HdClip>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) {
            clips = emptyList(); error = null
            scope.launch {
                val i = withContext(Dispatchers.IO) { HdStatus.info(ctx, u) }
                if (i == null) { uri = null; info = null; error = "Can't read this video." }
                else { uri = u; info = i }
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { TextButton(onClick = onBack) { Text("‹ Back", color = SOFT) } }
        item { Text("HD Status Video", fontSize = 24.sp, fontWeight = FontWeight.Bold) }
        item {
            Glass(Modifier.fillMaxWidth()) {
                Text(
                    "Compress your video on this phone so WhatsApp Status keeps it sharp. " +
                        "Output is H.264 MP4, up to 720p, split into ${HdStatus.CLIP_MS / 1000}s parts.",
                    color = SOFT, fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    },
                    enabled = !busy, modifier = Modifier.fillMaxWidth()
                ) { Text(if (uri == null) "Pick video" else "Pick another video") }
            }
        }
        val inf = info
        if (inf != null && uri != null) item {
            Glass(Modifier.fillMaxWidth()) {
                val (tw, th) = HdStatus.targetSize(inf.w, inf.h)
                val n = HdStatus.plan(inf.durMs).size
                Text("Selected video", fontWeight = FontWeight.Bold)
                Text("${inf.w}×${inf.h} · ${clock(inf.durMs)}", color = SOFT, fontSize = 13.sp)
                Text("Output: ${tw}×${th} · $n part${if (n > 1) "s" else ""}", color = SOFT, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                if (!busy) {
                    Button(
                        onClick = {
                            val u = uri
                            if (u != null) {
                                busy = true; error = null; clips = emptyList(); part = 1; prog = 0f
                                job = scope.launch {
                                    try {
                                        clips = HdStatus.compress(ctx, u, inf) { i, t, f -> part = i + 1; total = t; prog = f }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = "Compression failed: ${e.message ?: "unknown error"}"
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Compress") }
                } else {
                    Text("Compressing part $part of $total…", color = SOFT, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { job?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                }
            }
        }
        val err = error
        if (err != null) item {
            Glass(Modifier.fillMaxWidth()) { Text(err, color = Color(0xFFF87171)) }
        }
        if (clips.isNotEmpty()) {
            item {
                Text("Ready to post", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text("Tap Share, then choose “My status” in WhatsApp. Post the parts one by one.", color = SOFT, fontSize = 13.sp)
            }
            items(clips) { c ->
                Glass(Modifier.fillMaxWidth()) {
                    val bytes = c.file.length()
                    Text("Part ${c.index} · ${clock(c.startMs)}–${clock(c.endMs)}", fontWeight = FontWeight.Bold)
                    Text(
                        String.format(Locale.US, "%.1f MB", bytes / 1_048_576f) +
                            if (bytes > HdStatus.WARN_BYTES) " · may be re-compressed by WhatsApp" else "",
                        color = if (bytes > HdStatus.WARN_BYTES) Color(0xFFFBBF24) else SOFT, fontSize = 13.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { HdStatus.share(ctx, c) }, modifier = Modifier.weight(1f)) { Text("Share") }
                        OutlinedButton(
                            onClick = {
                                val ok = HdStatus.saveToGallery(ctx, c)
                                Toast.makeText(
                                    ctx,
                                    if (ok) "Saved to Movies/LexiaaTime" else "Save needs Android 10+, use Share",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Save") }
                    }
                }
            }
        }
    }
}
