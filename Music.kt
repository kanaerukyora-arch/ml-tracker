package com.mltracker

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Kunci API Lexiaa Music. Semua boleh kosong: sumber yang kuncinya kosong dilewati.
 * - Audius: tanpa kunci pun jalan (kunci gratis hanya menaikkan batas request).
 * - Jamendo: daftar gratis di devportal.jamendo.com untuk dapat client_id.
 * - Genius: token gratis (genius.com/api-clients), dipakai untuk cari lewat potongan lirik.
 * Kunci gratis yang tertanam di APK itu wajar, tapi kuotanya dipakai bersama semua pengguna.
 */
object MusicKeys {
    val APP_NAME: String = "LexiaaTime"
    val AUDIUS_API_KEY: String = ""
    val JAMENDO_CLIENT_ID: String = ""
    val GENIUS_TOKEN: String = ""
}

/** Satu lagu. [full] = true kalau bisa diputar penuh, false kalau hanya preview 30 detik. */
data class Track(
    val key: String,
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val cover: String,
    val durationMs: Long,
    val genre: String,
    val audioUrl: String,
    val full: Boolean,
    val link: String
)

data class Playlist(val name: String, val tracks: List<Track>)

fun Track.toJson(): JSONObject = JSONObject()
    .put("key", key).put("source", source).put("title", title).put("artist", artist)
    .put("album", album).put("cover", cover).put("dur", durationMs).put("genre", genre)
    .put("url", audioUrl).put("full", full).put("link", link)

fun trackFrom(o: JSONObject): Track = Track(
    key = o.optString("key"), source = o.optString("source"), title = o.optString("title"),
    artist = o.optString("artist"), album = o.optString("album"), cover = o.optString("cover"),
    durationMs = o.optLong("dur"), genre = o.optString("genre"), audioUrl = o.optString("url"),
    full = o.optBoolean("full"), link = o.optString("link")
)

// ---------------------------------------------------------------------------
// Pencocokan kasar (toleran salah ketik)
// ---------------------------------------------------------------------------

internal fun musicNorm(s: String): String =
    s.lowercase()
        .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

private fun tokens(s: String): List<String> = musicNorm(s).split(' ').filter { it.isNotBlank() }

private fun lev(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
        cur[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
        }
        val t = prev; prev = cur; cur = t
    }
    return prev[b.length]
}

private fun sim(a: String, b: String): Double {
    if (a == b) return 1.0
    if (a.isEmpty() || b.isEmpty()) return 0.0
    if (a.length >= 3 && b.startsWith(a)) return 0.92
    return 1.0 - lev(a, b).toDouble() / maxOf(a.length, b.length)
}

private fun scoreOf(t: Track, q: String): Double {
    val qt = tokens(q)
    val tt = tokens(t.title + " " + t.artist)
    if (qt.isEmpty() || tt.isEmpty()) return 0.0
    var sum = 0.0
    for (w in qt) {
        var best = 0.0
        for (x in tt) { val s = sim(w, x); if (s > best) best = s }
        sum += best
    }
    var s = sum / qt.size
    if (musicNorm(t.title).contains(musicNorm(q))) s += 0.2
    if (t.full) s += 0.1
    return s
}

private fun rank(q: String, list: List<Track>): List<Track> {
    val scored = list.map { it to scoreOf(it, q) }.sortedByDescending { it.second }
    val good = scored.filter { it.second >= 0.4 }
    return (if (good.size >= 5) good else scored).map { it.first }.take(50)
}

private fun dedupe(list: List<Track>): List<Track> {
    val m = LinkedHashMap<String, Track>()
    for (t in list) {
        val k = musicNorm(t.title) + "|" + musicNorm(t.artist)
        val old = m[k]
        if (old == null || (!old.full && t.full)) m[k] = t
    }
    return m.values.toList()
}

// ---------------------------------------------------------------------------
// Sumber musik. Semua fungsi provider BLOCKING (panggil dari Dispatchers.IO).
// ---------------------------------------------------------------------------

object MusicApi {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(url: String, headers: Map<String, String> = emptyMap()): String? {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 12_000
            c.setRequestProperty("User-Agent", "LexiaaTime/1.0")
            c.setRequestProperty("Accept", "application/json")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            val code = c.responseCode
            if (code !in 200..299) {
                c.disconnect()
                null
            } else {
                val t = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                t
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---- Audius (putar penuh, musik independen) ----
    private fun audiusParse(arr: JSONArray?): List<Track> {
        val out = ArrayList<Track>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            if (!o.optBoolean("is_streamable", true)) continue
            if (o.optBoolean("is_stream_gated", false)) continue
            val art = o.optJSONObject("artwork")
            val cover = art?.let { a -> a.optString("480x480").ifBlank { a.optString("150x150") } } ?: ""
            val keyPart = if (MusicKeys.AUDIUS_API_KEY.isNotEmpty()) "&api_key=${enc(MusicKeys.AUDIUS_API_KEY)}" else ""
            val perma = o.optString("permalink")
            out.add(
                Track(
                    key = "audius:$id", source = "Audius",
                    title = o.optString("title"),
                    artist = o.optJSONObject("user")?.optString("name") ?: "",
                    album = "", cover = cover,
                    durationMs = o.optLong("duration") * 1000L,
                    genre = o.optString("genre"),
                    audioUrl = "https://api.audius.co/v1/tracks/$id/stream?app_name=${MusicKeys.APP_NAME}$keyPart",
                    full = true,
                    link = if (perma.isNotBlank()) "https://audius.co$perma" else ""
                )
            )
        }
        return out
    }

    private fun audiusBase(): String {
        val k = if (MusicKeys.AUDIUS_API_KEY.isNotEmpty()) "&api_key=${enc(MusicKeys.AUDIUS_API_KEY)}" else ""
        return "app_name=${MusicKeys.APP_NAME}$k"
    }

    private fun audiusSearch(q: String): List<Track> {
        val r = httpGet("https://api.audius.co/v1/tracks/search?query=${enc(q)}&limit=20&${audiusBase()}") ?: return emptyList()
        return try { audiusParse(JSONObject(r).optJSONArray("data")) } catch (e: Exception) { emptyList() }
    }

    private fun audiusTrending(genre: String?): List<Track> {
        val g = if (genre.isNullOrBlank()) "" else "&genre=${enc(genre)}"
        val r = httpGet("https://api.audius.co/v1/tracks/trending?time=week&limit=20$g&${audiusBase()}") ?: return emptyList()
        return try { audiusParse(JSONObject(r).optJSONArray("data")) } catch (e: Exception) { emptyList() }
    }

    // ---- Jamendo (putar penuh, Creative Commons; perlu client_id) ----
    private fun jamendoParse(r: String?): List<Track> {
        val out = ArrayList<Track>()
        if (r == null) return out
        try {
            val arr = JSONObject(r).optJSONArray("results") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val audio = o.optString("audio")
                if (!audio.startsWith("https://")) continue
                val genres = o.optJSONObject("musicinfo")?.optJSONObject("tags")?.optJSONArray("genres")
                val genre = if (genres != null && genres.length() > 0) genres.optString(0) else ""
                out.add(
                    Track(
                        key = "jamendo:${o.optString("id")}", source = "Jamendo",
                        title = o.optString("name"), artist = o.optString("artist_name"),
                        album = o.optString("album_name"), cover = o.optString("image"),
                        durationMs = o.optLong("duration") * 1000L, genre = genre,
                        audioUrl = audio, full = true, link = o.optString("shareurl")
                    )
                )
            }
        } catch (e: Exception) { /* abaikan */ }
        return out
    }

    private fun jamendoUrl(extra: String): String =
        "https://api.jamendo.com/v3.0/tracks/?client_id=${enc(MusicKeys.JAMENDO_CLIENT_ID)}&format=json&limit=20" +
            "&include=musicinfo&audioformat=mp32&imagesize=300&$extra"

    private fun jamendoSearch(q: String): List<Track> {
        if (MusicKeys.JAMENDO_CLIENT_ID.isEmpty()) return emptyList()
        return jamendoParse(httpGet(jamendoUrl("search=${enc(q)}")))
    }

    private fun jamendoTag(tag: String?): List<Track> {
        if (MusicKeys.JAMENDO_CLIENT_ID.isEmpty()) return emptyList()
        val t = if (tag.isNullOrBlank()) "" else "tags=${enc(tag)}&"
        return jamendoParse(httpGet(jamendoUrl("${t}order=popularity_week")))
    }

    // ---- Openverse (putar penuh, lisensi terbuka, tanpa kunci) ----
    private fun openverseSearch(q: String): List<Track> {
        val r = httpGet("https://api.openverse.org/v1/audio/?q=${enc(q)}&page_size=12&category=music") ?: return emptyList()
        val out = ArrayList<Track>()
        try {
            val arr = JSONObject(r).optJSONArray("results") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url")
                if (!url.startsWith("https://")) continue
                val genres = o.optJSONArray("genres")
                out.add(
                    Track(
                        key = "openverse:${o.optString("id")}", source = "Openverse",
                        title = o.optString("title"), artist = o.optString("creator"),
                        album = "", cover = if (o.isNull("thumbnail")) "" else o.optString("thumbnail"),
                        durationMs = o.optLong("duration"),
                        genre = if (genres != null && genres.length() > 0) genres.optString(0) else "",
                        audioUrl = url, full = true, link = o.optString("foreign_landing_url")
                    )
                )
            }
        } catch (e: Exception) { /* abaikan */ }
        return out
    }

    // ---- Deezer (preview 30 detik, katalog pop besar) ----
    private fun deezerSearch(q: String): List<Track> {
        val r = httpGet("https://api.deezer.com/search?q=${enc(q)}&limit=20") ?: return emptyList()
        val out = ArrayList<Track>()
        try {
            val arr = JSONObject(r).optJSONArray("data") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val prev = o.optString("preview")
                if (!prev.startsWith("https://")) continue
                val album = o.optJSONObject("album")
                out.add(
                    Track(
                        key = "deezer:${o.optString("id")}", source = "Deezer",
                        title = o.optString("title"),
                        artist = o.optJSONObject("artist")?.optString("name") ?: "",
                        album = album?.optString("title") ?: "",
                        cover = album?.optString("cover_medium") ?: "",
                        durationMs = 30_000L, genre = "", audioUrl = prev, full = false,
                        link = o.optString("link")
                    )
                )
            }
        } catch (e: Exception) { /* abaikan */ }
        return out
    }

    // ---- iTunes (preview 30 detik, ada genre) ----
    private fun itunesSearch(q: String): List<Track> {
        val r = httpGet("https://itunes.apple.com/search?term=${enc(q)}&media=music&entity=song&limit=20") ?: return emptyList()
        val out = ArrayList<Track>()
        try {
            val arr = JSONObject(r).optJSONArray("results") ?: return out
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val prev = o.optString("previewUrl")
                if (!prev.startsWith("https://")) continue
                out.add(
                    Track(
                        key = "itunes:${o.optString("trackId")}", source = "iTunes",
                        title = o.optString("trackName"), artist = o.optString("artistName"),
                        album = o.optString("collectionName"),
                        cover = o.optString("artworkUrl100").replace("100x100", "300x300"),
                        durationMs = 30_000L, genre = o.optString("primaryGenreName"),
                        audioUrl = prev, full = false, link = o.optString("trackViewUrl")
                    )
                )
            }
        } catch (e: Exception) { /* abaikan */ }
        return out
    }

    // ---- Genius (hanya untuk cari lewat potongan lirik; tanpa audio) ----
    private fun geniusHits(q: String): List<Pair<String, String>> {
        if (MusicKeys.GENIUS_TOKEN.isEmpty()) return emptyList()
        val r = httpGet(
            "https://api.genius.com/search?q=${enc(q)}",
            mapOf("Authorization" to "Bearer ${MusicKeys.GENIUS_TOKEN}")
        ) ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        try {
            val hits = JSONObject(r).optJSONObject("response")?.optJSONArray("hits") ?: return out
            for (i in 0 until hits.length()) {
                val res = hits.optJSONObject(i)?.optJSONObject("result") ?: continue
                val title = res.optString("title")
                val artist = res.optJSONObject("primary_artist")?.optString("name") ?: ""
                if (title.isNotBlank()) out.add(title to artist)
                if (out.size >= 3) break
            }
        } catch (e: Exception) { /* abaikan */ }
        return out
    }

    // ---- Genre ----
    private class GenreMap(val keyword: String, val audius: String, val jamendo: String)

    private val GENRES = listOf(
        GenreMap("hip", "Hip-Hop/Rap", "hiphop"), GenreMap("rap", "Hip-Hop/Rap", "hiphop"),
        GenreMap("r&b", "R&B/Soul", "rnb"), GenreMap("soul", "R&B/Soul", "rnb"),
        GenreMap("lo-fi", "Lo-Fi", "lofi"), GenreMap("lofi", "Lo-Fi", "lofi"),
        GenreMap("ambient", "Ambient", "ambient"), GenreMap("metal", "Metal", "metal"),
        GenreMap("punk", "Punk", "punk"), GenreMap("rock", "Rock", "rock"),
        GenreMap("alternative", "Alternative", "alternative"), GenreMap("indie", "Alternative", "indie"),
        GenreMap("jazz", "Jazz", "jazz"), GenreMap("classic", "Classical", "classical"),
        GenreMap("country", "Country", "country"), GenreMap("folk", "Folk", "folk"),
        GenreMap("reggae", "Reggae", "reggae"), GenreMap("latin", "Latin", "latin"),
        GenreMap("blues", "Blues", "blues"), GenreMap("funk", "Funk", "funk"),
        GenreMap("acoustic", "Acoustic", "acoustic"), GenreMap("soundtrack", "Soundtrack", "soundtrack"),
        GenreMap("techno", "Techno", "techno"), GenreMap("house", "House", "house"),
        GenreMap("dance", "Electronic", "electronic"), GenreMap("electro", "Electronic", "electronic"),
        GenreMap("pop", "Pop", "pop")
    )

    private fun mapGenre(g: String): GenreMap? {
        val l = g.lowercase()
        return GENRES.firstOrNull { l.contains(it.keyword) }
    }

    // ---- Pencarian gabungan ----
    private val cache = HashMap<String, Pair<Long, List<Track>>>()

    private suspend fun fan(text: String): List<Track> = coroutineScope {
        listOf(
            async(Dispatchers.IO) { YtMusic.search(text) },
            async(Dispatchers.IO) { audiusSearch(text) },
            async(Dispatchers.IO) { jamendoSearch(text) },
            async(Dispatchers.IO) { openverseSearch(text) },
            async(Dispatchers.IO) { deezerSearch(text) },
            async(Dispatchers.IO) { itunesSearch(text) }
        ).awaitAll().flatten()
    }

    private suspend fun playable(text: String): List<Track> = coroutineScope {
        listOf(
            async(Dispatchers.IO) { YtMusic.search(text) },
            async(Dispatchers.IO) { audiusSearch(text) },
            async(Dispatchers.IO) { jamendoSearch(text) }
        ).awaitAll().flatten()
    }

    /**
     * Cari lagu di semua sumber sekaligus. Salah ketik tetap muncul karena:
     * (1) hasil diurutkan dengan kemiripan kata, bukan kecocokan persis,
     * (2) kalau kosong, dicoba lagi dengan kata terpanjang / tanpa huruf terakhir,
     * (3) lagu preview teratas (mesin Deezer/iTunes toleran typo) dipakai untuk mencari
     *     versi putar penuhnya di sumber lain, dan
     * (4) kalau token Genius diisi, potongan lirik dicocokkan ke judul + artis lalu dicari lagi.
     */
    suspend fun search(q: String): List<Track> {
        val query = q.trim()
        if (query.length < 2) return emptyList()
        val ck = query.lowercase()
        cache[ck]?.let { if (System.currentTimeMillis() - it.first < 600_000L) return it.second }

        var all = fan(query)
        if (all.isEmpty()) {
            val alt = query.split(" ").filter { it.length > 2 }.maxByOrNull { it.length }
            if (alt != null && alt != query) all = fan(alt)
            if (all.isEmpty() && query.length > 4) all = fan(query.dropLast(1))
        }

        val extra = ArrayList<Track>()

        // Pencarian lewat lirik (opsional)
        if (query.split(" ").size >= 3 && MusicKeys.GENIUS_TOKEN.isNotEmpty()) {
            val hits = withContext(Dispatchers.IO) { geniusHits(query) }
            for ((title, artist) in hits) {
                val want = musicNorm("$title $artist")
                val found = fan("$title $artist")
                val best = found.maxByOrNull { sim(want, musicNorm(it.title + " " + it.artist)) + (if (it.full) 0.05 else 0.0) }
                if (best != null && sim(want, musicNorm(best.title + " " + best.artist)) >= 0.6) {
                    extra.add(best)
                    extra.addAll(found.filter { it.full && sim(want, musicNorm(it.title + " " + it.artist)) >= 0.7 })
                }
            }
        }

        // Cari versi putar penuh dari lagu preview teratas
        val metas = rank(query, all).filter { !it.full }.take(2)
        for (m in metas) {
            val nm = musicNorm(m.title + " " + m.artist)
            val has = all.any { it.full && sim(nm, musicNorm(it.title + " " + it.artist)) >= 0.8 }
            if (!has) extra.addAll(playable("${m.title} ${m.artist}"))
        }

        val result = rank(query, dedupe(all + extra))
        cache[ck] = System.currentTimeMillis() to result
        return result
    }

    // ---- Beranda ----
    private var trendCache: Pair<Long, List<Track>>? = null

    suspend fun trending(): List<Track> {
        trendCache?.let { if (System.currentTimeMillis() - it.first < 900_000L && it.second.isNotEmpty()) return it.second }
        val lists = coroutineScope {
            listOf(
                async(Dispatchers.IO) { YtMusic.search("lagu indonesia terpopuler") },
                async(Dispatchers.IO) { audiusTrending(null) },
                async(Dispatchers.IO) { jamendoTag(null) }
            ).awaitAll()
        }
        val mixed = ArrayList<Track>()
        for (i in 0 until lists.maxOf { it.size }) {
            for (l in lists) if (i < l.size) mixed.add(l[i])
        }
        val r = dedupe(mixed)
        trendCache = System.currentTimeMillis() to r
        return r
    }

    /** Lagu putar penuh bergenre sama (genre bebas, mis. "Pop", "Hip-Hop/Rap", "Lo-Fi"). */
    suspend fun byGenre(genre: String): List<Track> {
        val gm = mapGenre(genre)
        val lists = coroutineScope {
            listOf(
                async(Dispatchers.IO) { if (gm != null) audiusTrending(gm.audius) else audiusSearch(genre) },
                async(Dispatchers.IO) { jamendoTag(gm?.jamendo ?: genre.lowercase().replace(Regex("[^a-z]"), "")) }
            ).awaitAll()
        }
        val mixed = ArrayList<Track>()
        val a = lists[0]
        val b = lists[1]
        for (i in 0 until maxOf(a.size, b.size)) {
            if (i < a.size) mixed.add(a[i])
            if (i < b.size) mixed.add(b[i])
        }
        return dedupe(mixed)
    }

    /**
     * Lagu berikutnya untuk autoplay: putar penuh, genre sama dengan [seed],
     * tidak termasuk yang ada di [exclude]. Genre kosong -> lagu trending.
     */
    suspend fun related(seed: Track, exclude: Set<String>): List<Track> {
        val pool = ArrayList<Track>()
        if (seed.source == YtMusic.SOURCE) {
            val yt = withContext(Dispatchers.IO) { YtMusic.related(seed) }
            val seedN = musicNorm(seed.title)
            val picks = yt.filter { it.key !in exclude && musicNorm(it.title) != seedN }.shuffled().take(8)
            if (picks.size >= 3) return picks
            pool.addAll(picks)
        }
        pool.addAll(if (seed.genre.isNotBlank()) byGenre(seed.genre) else trending())
        if (pool.size < 8 && seed.artist.isNotBlank()) pool.addAll(playable(seed.artist))
        if (pool.size < 4) pool.addAll(trending())
        val seedNorm = musicNorm(seed.title)
        return dedupe(pool)
            .filter { it.full && it.key !in exclude && musicNorm(it.title) != seedNorm }
            .shuffled()
            .take(8)
    }
}

// ---------------------------------------------------------------------------
// Penyimpanan lokal: love, playlist, riwayat putar (SharedPreferences)
// ---------------------------------------------------------------------------

object MusicStore {
    /** Naik tiap ada perubahan supaya layar yang membacanya ikut diperbarui. */
    val rev = mutableIntStateOf(0)
    const val LOVE = "__love__"

    private var loveCache: List<Track>? = null

    private fun sp(c: Context) = c.getSharedPreferences("music_store", Context.MODE_PRIVATE)

    private fun readArr(c: Context, k: String): JSONArray =
        try { JSONArray(sp(c).getString(k, "[]") ?: "[]") } catch (e: Exception) { JSONArray() }

    private fun parse(a: JSONArray): List<Track> {
        val out = ArrayList<Track>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { out.add(trackFrom(it)) }
        return out
    }

    private fun toArr(l: List<Track>): JSONArray {
        val a = JSONArray()
        l.forEach { a.put(it.toJson()) }
        return a
    }

    // ---- Love ----
    fun loves(c: Context): List<Track> {
        loveCache?.let { return it }
        val l = parse(readArr(c, "loves"))
        loveCache = l
        return l
    }

    fun isLoved(c: Context, key: String): Boolean = loves(c).any { it.key == key }

    /** Mengembalikan status baru (true = sekarang di-love). */
    fun toggleLove(c: Context, t: Track): Boolean {
        val cur = loves(c).toMutableList()
        val idx = cur.indexOfFirst { it.key == t.key }
        val now = idx < 0
        if (now) cur.add(0, t) else cur.removeAt(idx)
        sp(c).edit().putString("loves", toArr(cur).toString()).apply()
        loveCache = cur
        rev.intValue++
        return now
    }

    // ---- Playlist ----
    fun playlists(c: Context): List<Playlist> {
        val a = readArr(c, "playlists")
        val out = ArrayList<Playlist>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            out.add(Playlist(o.optString("name"), parse(o.optJSONArray("tracks") ?: JSONArray())))
        }
        return out
    }

    private fun savePlaylists(c: Context, l: List<Playlist>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("name", it.name).put("tracks", toArr(it.tracks))) }
        sp(c).edit().putString("playlists", a.toString()).apply()
        rev.intValue++
    }

    fun createPlaylist(c: Context, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val cur = playlists(c)
        if (cur.any { it.name.equals(n, ignoreCase = true) }) return false
        savePlaylists(c, cur + Playlist(n, emptyList()))
        return true
    }

    fun deletePlaylist(c: Context, name: String) {
        savePlaylists(c, playlists(c).filter { it.name != name })
    }

    fun addToPlaylist(c: Context, name: String, t: Track) {
        savePlaylists(c, playlists(c).map {
            if (it.name == name && it.tracks.none { x -> x.key == t.key }) Playlist(it.name, it.tracks + t) else it
        })
    }

    fun removeFromPlaylist(c: Context, name: String, key: String) {
        savePlaylists(c, playlists(c).map {
            if (it.name == name) Playlist(it.name, it.tracks.filter { x -> x.key != key }) else it
        })
    }

    // ---- Riwayat ----
    fun recordPlay(c: Context, t: Track) {
        try {
            val o = try { JSONObject(sp(c).getString("plays", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
            val prev = o.optJSONObject(t.key)
            val n = (prev?.optInt("n") ?: 0) + 1
            o.put(t.key, JSONObject().put("n", n).put("ts", System.currentTimeMillis()).put("t", t.toJson()))
            if (o.length() > 300) {
                val keys = ArrayList<String>()
                val it = o.keys()
                while (it.hasNext()) keys.add(it.next())
                keys.sortBy { k -> o.optJSONObject(k)?.optLong("ts") ?: 0L }
                for (k in keys.take(50)) o.remove(k)
            }
            sp(c).edit().putString("plays", o.toString()).apply()
            rev.intValue++
        } catch (e: Exception) { /* abaikan */ }
    }

    fun topPlayed(c: Context, limit: Int): List<Track> {
        val o = try { JSONObject(sp(c).getString("plays", "{}") ?: "{}") } catch (e: Exception) { return emptyList() }
        val rows = ArrayList<Triple<Int, Long, Track>>()
        val it = o.keys()
        while (it.hasNext()) {
            val j = o.optJSONObject(it.next()) ?: continue
            val tj = j.optJSONObject("t") ?: continue
            rows.add(Triple(j.optInt("n"), j.optLong("ts"), trackFrom(tj)))
        }
        return rows.sortedWith(compareByDescending<Triple<Int, Long, Track>> { r -> r.first }.thenByDescending { r -> r.second })
            .take(limit).map { r -> r.third }
    }
}
