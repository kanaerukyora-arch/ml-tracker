package com.mltracker

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Sumber YouTube Music lewat NewPipeExtractor (open-source).
 * Cuma buat pemakaian pribadi: cara ini melanggar ketentuan layanan YouTube dan bisa
 * sewaktu-waktu rusak kalau YouTube mengubah sistemnya (update versi library kalau begitu).
 */
object YtMusic {
    const val SOURCE = "YouTube Music"
    const val HOST = "music.youtube.com"

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile private var ready = false

    private fun ensure() {
        if (ready) return
        synchronized(this) {
            if (!ready) {
                NewPipe.init(Dl(client), Localization("id", "ID"), ContentCountry("ID"))
                ready = true
            }
        }
    }

    private class Dl(val c: OkHttpClient) : Downloader() {
        override fun execute(request: org.schabi.newpipe.extractor.downloader.Request): Response {
            val method = request.httpMethod()
            val data = request.dataToSend()
            val body = when {
                data != null -> data.toRequestBody()
                method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody()
                else -> null
            }
            val rb = Request.Builder().url(request.url()).method(method, body)
            rb.header("User-Agent", UA)
            for ((k, vs) in request.headers()) {
                rb.removeHeader(k)
                for (v in vs) rb.addHeader(k, v)
            }
            c.newCall(rb.build()).execute().use { r ->
                if (r.code == 429) throw ReCaptchaException("reCaptcha diminta", request.url())
                val text = r.body?.string() ?: ""
                return Response(r.code, r.message, r.headers.toMultimap(), text, r.request.url.toString())
            }
        }
    }

    /** Link "music.youtube.com/watch?v=ID" -> ID. */
    fun videoId(url: String): String? =
        Regex("[?&]v=([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
            ?: Regex("youtu\\.be/([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)

    private fun toTrack(it: StreamInfoItem): Track? {
        val id = videoId(it.url) ?: return null
        val cover = it.thumbnails.maxByOrNull { th -> th.height }?.url ?: ""
        return Track(
            key = "yt:$id", source = SOURCE,
            title = it.name ?: "", artist = (it.uploaderName ?: "").removeSuffix(" - Topic"),
            album = "", cover = cover,
            durationMs = if (it.duration > 0) it.duration * 1000L else 0L,
            genre = "", audioUrl = "https://$HOST/watch?v=$id", full = true,
            link = "https://$HOST/watch?v=$id"
        )
    }

    /** BLOCKING: panggil dari Dispatchers.IO. Gagal -> list kosong. */
    fun search(q: String): List<Track> = try {
        ensure()
        val ex = ServiceList.YouTube.getSearchExtractor(
            q, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), ""
        )
        ex.fetchPage()
        ex.initialPage.items.filterIsInstance<StreamInfoItem>().mapNotNull { toTrack(it) }
    } catch (e: Exception) {
        emptyList()
    }

    /** Lagu serupa buat autoplay: lagu lain dari artis yang sama. */
    fun related(seed: Track): List<Track> = search(seed.artist.ifBlank { seed.title })

    private val cache = HashMap<String, Pair<Long, String>>()

    /** BLOCKING: ambil URL stream audio terbaik (biasanya Opus) untuk satu video. URL kedaluwarsa, jadi di-cache singkat. */
    fun streamUrl(id: String): String {
        synchronized(cache) {
            cache[id]?.let { if (System.currentTimeMillis() - it.first < 4 * 3600_000L) return it.second }
        }
        ensure()
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id")
        val best = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { it.averageBitrate }
            ?: throw IOException("Stream audio tidak ditemukan")
        val url = best.content
        synchronized(cache) { cache[id] = System.currentTimeMillis() to url }
        return url
    }
}
