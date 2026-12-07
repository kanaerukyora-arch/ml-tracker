package com.mltracker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

class CloudException(msg: String) : Exception(msg)

/** Hasil satu kali "kirim aktivitas" ke Supabase: [ok] dari [total] permintaan berhasil. */
data class PingResult(val ok: Int, val total: Int, val error: String?)

data class LbRow(
    val rank: Int, val name: String, val username: String,
    val todayMs: Long, val weekMs: Long, val monthMs: Long
)

data class MyStats(
    val name: String, val username: String,
    val todayMs: Long, val weekMs: Long, val monthMs: Long,
    val rank: Int?, val streak: Int, val todayOk: Boolean,
    val restoresLeft: Int, val canRestore: Boolean
)

/**
 * Klien Supabase tanpa library tambahan (HttpURLConnection + org.json).
 * Semua fungsi di sini BLOCKING: panggil dari Dispatchers.IO.
 * mode: "none" (belum pilih) | "guest" | "user".
 */
object Cloud {
    private const val BASE = "https://aouwwdudxxgcmfveoxvv.supabase.co"
    private const val KEY = "sb_publishable_DIc5N8Ga3PsH08n4HtGkdw_EIXnrHca"

    // Supabase minta format email, jadi username diubah jadi email internal (tidak ada email yang dikirim).
    private const val EMAIL_DOMAIN = "gmail.com"
    private fun email(u: String) = "mlt.${u.lowercase()}@$EMAIL_DOMAIN"

    private fun prefs(c: Context) = c.getSharedPreferences("online", Context.MODE_PRIVATE)

    fun mode(c: Context): String = prefs(c).getString("mode", "none") ?: "none"
    fun setMode(c: Context, m: String) { prefs(c).edit().putString("mode", m).apply() }
    fun expired(c: Context): Boolean = prefs(c).getBoolean("dead", false)
    fun logout(c: Context) { prefs(c).edit().clear().apply() }

    // ---------- HTTP ----------
    private fun http(method: String, path: String, body: String?, token: String?): Pair<Int, String> {
        try {
            val conn = URL(BASE + path).openConnection() as HttpURLConnection
            conn.requestMethod = method
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("apikey", KEY)
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            return Pair(code, text)
        } catch (e: IOException) {
            throw CloudException("Tidak ada koneksi internet")
        }
    }

    private fun friendly(raw: String): String {
        val m = try {
            val j = JSONObject(raw)
            j.optString("msg").ifBlank { j.optString("error_description") }
                .ifBlank { j.optString("message") }.ifBlank { j.optString("error") }
        } catch (e: Exception) {
            raw
        }
        val l = m.lowercase()
        return when {
            "invalid login" in l -> "Username atau password salah"
            "already" in l && "registered" in l -> "Username sudah dipakai"
            "database error" in l -> "Gagal membuat akun. Username/nama tidak valid atau sudah dipakai"
            "email" in l && "invalid" in l -> "Gagal daftar: server menolak format akun internal"
            m.isBlank() -> "Terjadi kesalahan, coba lagi"
            else -> m.take(120)
        }
    }

    // ---------- Sesi ----------
    private fun saveSession(c: Context, j: JSONObject) {
        val exp = System.currentTimeMillis() + j.optLong("expires_in", 3600L) * 1000L
        prefs(c).edit()
            .putString("access", j.getString("access_token"))
            .putString("refresh", j.getString("refresh_token"))
            .putLong("exp", exp)
            .putBoolean("dead", false)
            .apply()
    }

    @Synchronized
    private fun accessToken(c: Context): String? {
        val p = prefs(c)
        val tok = p.getString("access", null) ?: return null
        if (System.currentTimeMillis() < p.getLong("exp", 0L) - 60_000L) return tok
        val rt = p.getString("refresh", null) ?: return null
        val r = http(
            "POST", "/auth/v1/token?grant_type=refresh_token",
            JSONObject().put("refresh_token", rt).toString(), null
        )
        if (r.first in 200..299) {
            saveSession(c, JSONObject(r.second))
            return p.getString("access", null)
        }
        if (r.first == 400 || r.first == 401 || r.first == 403) p.edit().putBoolean("dead", true).apply()
        return null
    }

    // ---------- Akun ----------
    fun signUp(c: Context, username: String, display: String, password: String) {
        val u = username.trim().lowercase()
        val ok = rpcRaw("username_available", JSONObject().put("u", u), null)
        if (ok.trim() != "true") throw CloudException("Username sudah dipakai")
        val body = JSONObject()
            .put("email", email(u))
            .put("password", password)
            .put("data", JSONObject().put("username", u).put("display_name", display.trim()))
        val r = http("POST", "/auth/v1/signup", body.toString(), null)
        if (r.first !in 200..299) throw CloudException(friendly(r.second))
        login(c, u, password)
    }

    fun login(c: Context, username: String, password: String) {
        val u = username.trim().lowercase()
        val body = JSONObject().put("email", email(u)).put("password", password)
        val r = http("POST", "/auth/v1/token?grant_type=password", body.toString(), null)
        if (r.first !in 200..299) throw CloudException(friendly(r.second))
        saveSession(c, JSONObject(r.second))
        prefs(c).edit().putString("mode", "user").putString("username", u).apply()
    }

    // ---------- RPC ----------
    private fun rpcRaw(name: String, body: JSONObject, token: String?): String {
        val r = http("POST", "/rest/v1/rpc/$name", body.toString(), token)
        if (r.first !in 200..299) throw CloudException(friendly(r.second))
        return r.second
    }

    private fun rpc(c: Context, name: String, body: JSONObject): String {
        val tok = accessToken(c) ?: throw CloudException("Sesi habis, login lagi")
        return rpcRaw(name, body, tok)
    }

    /** Param p_app hanya dikirim untuk app selain ML: server default-nya 'ml', jadi panggilan ML tetap kompatibel. */
    private fun withApp(o: JSONObject, app: PlayApp): JSONObject {
        if (!app.isMl) o.put("p_app", app.key)
        return o
    }

    /** Kirim jam main 9 hari terakhir, per aplikasi. Hanya yang berubah (per menit) yang dikirim. */
    fun pushDays(c: Context) {
        if (mode(c) != "user") return
        for (app in Apps.ALL) {
            try { pushApp(c, app) } catch (e: Exception) { /* satu app gagal tidak boleh menghalangi yang lain */ }
        }
    }

    private fun pushApp(c: Context, app: PlayApp) {
        val p = prefs(c)
        val today = LocalDate.now()
        for (i in 0..8) {
            val d = today.minusDays(i.toLong())
            val ms = Tracker.dayMillis(c, d, app)
            if (ms <= 0L) continue
            val key = "${app.prefix}pushed_$d"
            val minutes = ms / 60_000L
            if (p.getLong(key, -1L) == minutes) continue
            rpc(c, "upload_day", withApp(JSONObject().put("p_day", d.toString()).put("p_millis", ms), app))
            p.edit().putLong(key, minutes).apply()
        }
    }

    /** Boleh dipanggil tanpa login (guest). */
    fun leaderboard(app: PlayApp = Apps.ML): List<LbRow> {
        val raw = rpcRaw("leaderboard", withApp(JSONObject().put("p_limit", 50), app), null)
        val a = JSONArray(raw)
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            LbRow(
                o.optInt("rank"), o.optString("display_name"), o.optString("username"),
                o.optLong("today_ms"), o.optLong("week_ms"), o.optLong("month_ms")
            )
        }
    }

    /** Streak terakhir yang diketahui (dipakai widget dan pengingat tanpa perlu internet). */
    fun cachedStreak(c: Context, app: PlayApp = Apps.ML): Int = prefs(c).getInt("${app.prefix}w_streak", 0)

    /** Apakah server terakhir bilang hari INI sudah 30 menit (hanya berlaku di tanggal yang sama). */
    fun cachedTodayOk(c: Context, app: PlayApp = Apps.ML): Boolean =
        prefs(c).getBoolean("${app.prefix}w_ok", false) &&
            prefs(c).getString("${app.prefix}w_date", "") == LocalDate.now().toString()

    fun myStats(c: Context, app: PlayApp = Apps.ML): MyStats {
        val o = JSONObject(rpc(c, "my_stats", withApp(JSONObject(), app)))
        prefs(c).edit()
            .putInt("${app.prefix}w_streak", o.optInt("streak"))
            .putBoolean("${app.prefix}w_ok", o.optBoolean("today_ok"))
            .putString("${app.prefix}w_date", LocalDate.now().toString())
            .apply()
        return MyStats(
            o.optString("display_name"), o.optString("username"),
            o.optLong("today_ms"), o.optLong("week_ms"), o.optLong("month_ms"),
            if (o.isNull("rank")) null else o.optInt("rank"),
            o.optInt("streak"), o.optBoolean("today_ok"),
            o.optInt("restores_left"), o.optBoolean("can_restore")
        )
    }

    // ---------- Aktivitas (supaya project Supabase gratis tidak kena pause) ----------
    private fun pingPrefs(c: Context) = c.getSharedPreferences("supabase_ping", Context.MODE_PRIVATE)

    /** Waktu (epoch ms) terakhir aktivitas berhasil dikirim dari tombol di Profil; 0 kalau belum pernah. */
    fun lastPing(c: Context): Long = pingPrefs(c).getLong("last", 0L)

    /**
     * Kirim beberapa query asli ke database Supabase (leaderboard tiap app + cek username; kalau login
     * ditambah statistik akun). Query-query ini dihitung sebagai aktivitas database oleh Supabase.
     * Tidak mengubah/menulis data apa pun. BLOCKING: panggil dari Dispatchers.IO.
     */
    fun pingActivity(c: Context): PingResult {
        var ok = 0
        var total = 0
        var err: String? = null
        fun step(block: () -> Unit) {
            total++
            try { block(); ok++ } catch (e: Exception) { if (err == null) err = e.message }
        }
        for (app in Apps.ALL) step { leaderboard(app) }
        step { rpcRaw("username_available", JSONObject().put("u", "ping" + (System.currentTimeMillis() % 100000L)), null) }
        if (mode(c) == "user") for (app in Apps.ALL) step { myStats(c, app) }
        if (ok > 0) pingPrefs(c).edit().putLong("last", System.currentTimeMillis()).apply()
        return PingResult(ok, total, err)
    }

    fun restore(c: Context, app: PlayApp = Apps.ML): Boolean =
        rpc(c, "restore_streak", withApp(JSONObject(), app)).trim() == "true"
}
