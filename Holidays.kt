package com.mltracker

import java.time.LocalDate
import java.time.YearMonth
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField

/**
 * Data hari libur Indonesia.
 *
 * - 2025, 2026, 2027: DATA RESMI dari SKB 3 Menteri (Menag, Menaker, MenPANRB).
 *   2025 : SKB 1017/2024, 2/2024, 2/2024 + perubahan (cuti bersama 18 Agustus 2025)
 *   2026 : SKB 1497/2025, 2/2025, 5/2025
 *   2027 : SKB 1205/2026, 3/2026, 2/2026
 * - Tahun lain: hanya yang bisa dihitung pasti (Tahun Baru, Buruh, Pancasila, 17 Agustus, Natal,
 *   Jumat Agung / Paskah / Kenaikan) + PERKIRAAN hari besar Islam (Umm al-Qura, bisa beda ±1 hari
 *   dari penetapan Menag). Imlek, Nyepi, dan Waisak tidak ikut karena tidak bisa dihitung akurat.
 */
enum class HolKind { NASIONAL, CUTI }

class Holiday(
    val date: LocalDate,
    val name: String,
    val desc: String,
    val kind: HolKind,
    val approx: Boolean = false
) {
    val cuti: Boolean get() = kind == HolKind.CUTI
}

private enum class HT {
    BARU, ISRA, IMLEK, NYEPI, FITRI, WAFAT, PASKAH, BURUH, KENAIKAN,
    WAISAK, ADHA, PANCASILA, MUHARAM, PROKLAMASI, MAULID, NATAL
}

private class HRow(val m: Int, val d: Int, val t: HT, val label: String, val cuti: Boolean)

private fun libur(m: Int, d: Int, t: HT, label: String) = HRow(m, d, t, label, false)
private fun cuti(m: Int, d: Int, t: HT, label: String) = HRow(m, d, t, label, true)

private const val APPROX_NOTE = " (Tanggal perkiraan, belum ada ketetapan pemerintah.)"

private fun descOf(t: HT): String = when (t) {
    HT.BARU -> "Hari pertama tahun baru dalam kalender Masehi."
    HT.ISRA -> "Peringatan perjalanan malam Nabi Muhammad SAW dan diterimanya perintah salat lima waktu."
    HT.IMLEK -> "Perayaan tahun baru Tionghoa menurut kalender lunar."
    HT.NYEPI -> "Hari raya umat Hindu menyambut tahun baru Saka, dirayakan dengan hening dan tanpa aktivitas."
    HT.FITRI -> "Hari raya umat Islam setelah sebulan berpuasa di bulan Ramadan."
    HT.WAFAT -> "Peringatan wafatnya Yesus Kristus (Jumat Agung)."
    HT.PASKAH -> "Perayaan kebangkitan Yesus Kristus."
    HT.BURUH -> "Peringatan perjuangan hak-hak pekerja di seluruh dunia."
    HT.KENAIKAN -> "Peringatan kenaikan Yesus Kristus ke surga."
    HT.WAISAK -> "Peringatan kelahiran, pencerahan, dan wafatnya Buddha Gautama."
    HT.ADHA -> "Hari raya kurban untuk mengenang ketaatan Nabi Ibrahim AS."
    HT.PANCASILA -> "Peringatan lahirnya Pancasila sebagai dasar negara, 1 Juni 1945."
    HT.MUHARAM -> "Hari pertama tahun baru dalam kalender Hijriah."
    HT.PROKLAMASI -> "Peringatan Proklamasi Kemerdekaan Republik Indonesia."
    HT.MAULID -> "Peringatan hari kelahiran Nabi Muhammad SAW."
    HT.NATAL -> "Perayaan hari kelahiran Yesus Kristus."
}

private fun toHoliday(year: Int, r: HRow): Holiday {
    val date = LocalDate.of(year, r.m, r.d)
    return if (r.cuti) Holiday(
        date, "Cuti Bersama ${r.label}",
        "Hari libur tambahan untuk ${r.label}. Mengurangi jatah cuti tahunan.",
        HolKind.CUTI
    ) else Holiday(date, r.label, descOf(r.t), HolKind.NASIONAL)
}

// ---------------------------------------------------------------------------------------------
// DATA RESMI SKB 3 MENTERI
// ---------------------------------------------------------------------------------------------
private val DATA: Map<Int, List<HRow>> = mapOf(
    2025 to listOf(
        libur(1, 1, HT.BARU, "Tahun Baru 2025 Masehi"),
        libur(1, 27, HT.ISRA, "Isra Mikraj Nabi Muhammad SAW"),
        libur(1, 29, HT.IMLEK, "Tahun Baru Imlek 2576 Kongzili"),
        libur(3, 29, HT.NYEPI, "Hari Suci Nyepi (Tahun Baru Saka 1947)"),
        libur(3, 31, HT.FITRI, "Hari Raya Idulfitri 1446 H"),
        libur(4, 1, HT.FITRI, "Hari Raya Idulfitri 1446 H"),
        libur(4, 18, HT.WAFAT, "Wafat Yesus Kristus"),
        libur(4, 20, HT.PASKAH, "Kebangkitan Yesus Kristus (Paskah)"),
        libur(5, 1, HT.BURUH, "Hari Buruh Internasional"),
        libur(5, 12, HT.WAISAK, "Hari Raya Waisak 2569 BE"),
        libur(5, 29, HT.KENAIKAN, "Kenaikan Yesus Kristus"),
        libur(6, 1, HT.PANCASILA, "Hari Lahir Pancasila"),
        libur(6, 6, HT.ADHA, "Hari Raya Iduladha 1446 H"),
        libur(6, 27, HT.MUHARAM, "1 Muharam Tahun Baru Islam 1447 H"),
        libur(8, 17, HT.PROKLAMASI, "Proklamasi Kemerdekaan RI"),
        libur(9, 5, HT.MAULID, "Maulid Nabi Muhammad SAW"),
        libur(12, 25, HT.NATAL, "Hari Raya Natal"),
        cuti(1, 28, HT.IMLEK, "Tahun Baru Imlek 2576 Kongzili"),
        cuti(3, 28, HT.NYEPI, "Hari Suci Nyepi (Tahun Baru Saka 1947)"),
        cuti(4, 2, HT.FITRI, "Hari Raya Idulfitri 1446 H"),
        cuti(4, 3, HT.FITRI, "Hari Raya Idulfitri 1446 H"),
        cuti(4, 4, HT.FITRI, "Hari Raya Idulfitri 1446 H"),
        cuti(4, 7, HT.FITRI, "Hari Raya Idulfitri 1446 H"),
        cuti(5, 13, HT.WAISAK, "Hari Raya Waisak 2569 BE"),
        cuti(5, 30, HT.KENAIKAN, "Kenaikan Yesus Kristus"),
        cuti(6, 9, HT.ADHA, "Hari Raya Iduladha 1446 H"),
        cuti(8, 18, HT.PROKLAMASI, "Proklamasi Kemerdekaan RI (HUT ke-80)"),
        cuti(12, 26, HT.NATAL, "Hari Raya Natal")
    ),
    2026 to listOf(
        libur(1, 1, HT.BARU, "Tahun Baru 2026 Masehi"),
        libur(1, 16, HT.ISRA, "Isra Mikraj Nabi Muhammad SAW"),
        libur(2, 17, HT.IMLEK, "Tahun Baru Imlek 2577 Kongzili"),
        libur(3, 19, HT.NYEPI, "Hari Suci Nyepi (Tahun Baru Saka 1948)"),
        libur(3, 21, HT.FITRI, "Hari Raya Idulfitri 1447 H"),
        libur(3, 22, HT.FITRI, "Hari Raya Idulfitri 1447 H"),
        libur(4, 3, HT.WAFAT, "Wafat Yesus Kristus"),
        libur(4, 5, HT.PASKAH, "Kebangkitan Yesus Kristus (Paskah)"),
        libur(5, 1, HT.BURUH, "Hari Buruh Internasional"),
        libur(5, 14, HT.KENAIKAN, "Kenaikan Yesus Kristus"),
        libur(5, 27, HT.ADHA, "Hari Raya Iduladha 1447 H"),
        libur(5, 31, HT.WAISAK, "Hari Raya Waisak 2570 BE"),
        libur(6, 1, HT.PANCASILA, "Hari Lahir Pancasila"),
        libur(6, 16, HT.MUHARAM, "1 Muharam Tahun Baru Islam 1448 H"),
        libur(8, 17, HT.PROKLAMASI, "Proklamasi Kemerdekaan RI"),
        libur(8, 25, HT.MAULID, "Maulid Nabi Muhammad SAW"),
        libur(12, 25, HT.NATAL, "Hari Raya Natal"),
        cuti(2, 16, HT.IMLEK, "Tahun Baru Imlek 2577 Kongzili"),
        cuti(3, 18, HT.NYEPI, "Hari Suci Nyepi (Tahun Baru Saka 1948)"),
        cuti(3, 20, HT.FITRI, "Hari Raya Idulfitri 1447 H"),
        cuti(3, 23, HT.FITRI, "Hari Raya Idulfitri 1447 H"),
        cuti(3, 24, HT.FITRI, "Hari Raya Idulfitri 1447 H"),
        cuti(5, 15, HT.KENAIKAN, "Kenaikan Yesus Kristus"),
        cuti(5, 28, HT.ADHA, "Hari Raya Iduladha 1447 H"),
        cuti(12, 24, HT.NATAL, "Hari Raya Natal")
    ),
    2027 to listOf(
        libur(1, 1, HT.BARU, "Tahun Baru 2027 Masehi"),
        libur(1, 5, HT.ISRA, "Isra Mikraj Nabi Muhammad SAW"),
        libur(2, 6, HT.IMLEK, "Tahun Baru Imlek 2578 Kongzili"),
        libur(3, 8, HT.NYEPI, "Hari Suci Nyepi (Tahun Baru Saka 1949)"),
        libur(3, 10, HT.FITRI, "Hari Raya Idulfitri 1448 H"),
        libur(3, 11, HT.FITRI, "Hari Raya Idulfitri 1448 H"),
        libur(3, 26, HT.WAFAT, "Wafat Yesus Kristus"),
        libur(3, 28, HT.PASKAH, "Kebangkitan Yesus Kristus (Paskah)"),
        libur(5, 1, HT.BURUH, "Hari Buruh Internasional"),
        libur(5, 6, HT.KENAIKAN, "Kenaikan Yesus Kristus"),
        libur(5, 17, HT.ADHA, "Hari Raya Iduladha 1448 H"),
        libur(5, 20, HT.WAISAK, "Hari Raya Waisak 2571 BE"),
        libur(6, 1, HT.PANCASILA, "Hari Lahir Pancasila"),
        libur(6, 6, HT.MUHARAM, "1 Muharam Tahun Baru Islam 1449 H"),
        libur(8, 15, HT.MAULID, "Maulid Nabi Muhammad SAW"),
        libur(8, 17, HT.PROKLAMASI, "Proklamasi Kemerdekaan RI"),
        libur(12, 25, HT.NATAL, "Hari Raya Natal"),
        libur(12, 26, HT.ISRA, "Isra Mikraj Nabi Muhammad SAW"),
        cuti(2, 5, HT.IMLEK, "Tahun Baru Imlek 2578 Kongzili"),
        cuti(3, 9, HT.FITRI, "Hari Raya Idulfitri 1448 H"),
        cuti(3, 12, HT.FITRI, "Hari Raya Idulfitri 1448 H"),
        cuti(3, 15, HT.FITRI, "Hari Raya Idulfitri 1448 H"),
        cuti(3, 25, HT.WAFAT, "Wafat Yesus Kristus"),
        cuti(5, 18, HT.ADHA, "Hari Raya Iduladha 1448 H"),
        cuti(5, 19, HT.WAISAK, "Hari Raya Waisak 2571 BE"),
        cuti(12, 24, HT.NATAL, "Hari Raya Natal")
    )
)

// ---------------------------------------------------------------------------------------------
// Peringatan (BUKAN libur), tanggalnya tetap setiap tahun.
// ---------------------------------------------------------------------------------------------
private val OBS: Map<Pair<Int, Int>, String> = mapOf(
    (4 to 21) to "Hari Kartini",
    (4 to 22) to "Hari Bumi",
    (5 to 2) to "Hari Pendidikan Nasional",
    (5 to 20) to "Hari Kebangkitan Nasional",
    (7 to 23) to "Hari Anak Nasional",
    (10 to 1) to "Hari Kesaktian Pancasila",
    (10 to 28) to "Hari Sumpah Pemuda",
    (11 to 10) to "Hari Pahlawan",
    (11 to 25) to "Hari Guru Nasional",
    (12 to 22) to "Hari Ibu"
)

// ---------------------------------------------------------------------------------------------
// Perhitungan untuk tahun yang belum ada SKB-nya
// ---------------------------------------------------------------------------------------------
/** Paskah (kalender Gregorian), algoritma Meeus/Jones/Butcher. */
private fun easter(y: Int): LocalDate {
    val a = y % 19
    val b = y / 100
    val c = y % 100
    val d = b / 4
    val e = b % 4
    val f = (b + 8) / 25
    val g = (b - f + 1) / 3
    val h = (19 * a + b - d - g + 15) % 30
    val i = c / 4
    val k = c % 4
    val l = (32 + 2 * e + 2 * i - h - k) % 7
    val m = (a + 11 * h + 22 * l) / 451
    val month = (h + l - 7 * m + 114) / 31
    val day = (h + l - 7 * m + 114) % 31 + 1
    return LocalDate.of(y, month, day)
}

private class HijriDay(val date: LocalDate, val year: Int, val month: Int, val day: Int)

private fun hijriDays(y: Int): List<HijriDay> {
    val out = ArrayList<HijriDay>(366)
    try {
        var d = LocalDate.of(y, 1, 1)
        while (d.year == y) {
            val h = HijrahDate.from(d)
            out.add(
                HijriDay(
                    d, h.get(ChronoField.YEAR),
                    h.get(ChronoField.MONTH_OF_YEAR), h.get(ChronoField.DAY_OF_MONTH)
                )
            )
            d = d.plusDays(1)
        }
    } catch (e: Exception) {
        return emptyList()
    }
    return out
}

private fun approxYear(y: Int): List<Holiday> {
    val out = ArrayList<Holiday>()
    fun add(d: LocalDate, t: HT, label: String, approx: Boolean) {
        out.add(Holiday(d, label, descOf(t) + if (approx) APPROX_NOTE else "", HolKind.NASIONAL, approx))
    }
    add(LocalDate.of(y, 1, 1), HT.BARU, "Tahun Baru $y Masehi", false)
    add(LocalDate.of(y, 5, 1), HT.BURUH, "Hari Buruh Internasional", false)
    add(LocalDate.of(y, 6, 1), HT.PANCASILA, "Hari Lahir Pancasila", false)
    add(LocalDate.of(y, 8, 17), HT.PROKLAMASI, "Proklamasi Kemerdekaan RI", false)
    add(LocalDate.of(y, 12, 25), HT.NATAL, "Hari Raya Natal", false)

    val e = easter(y)
    add(e.minusDays(2), HT.WAFAT, "Wafat Yesus Kristus", false)
    add(e, HT.PASKAH, "Kebangkitan Yesus Kristus (Paskah)", false)
    add(e.plusDays(39), HT.KENAIKAN, "Kenaikan Yesus Kristus", false)

    for (h in hijriDays(y)) {
        when {
            h.month == 10 && (h.day == 1 || h.day == 2) ->
                add(h.date, HT.FITRI, "Hari Raya Idulfitri ${h.year} H", true)
            h.month == 12 && h.day == 10 ->
                add(h.date, HT.ADHA, "Hari Raya Iduladha ${h.year} H", true)
            h.month == 1 && h.day == 1 ->
                add(h.date, HT.MUHARAM, "1 Muharam Tahun Baru Islam ${h.year} H", true)
            h.month == 3 && h.day == 12 ->
                add(h.date, HT.MAULID, "Maulid Nabi Muhammad SAW", true)
            h.month == 7 && h.day == 27 ->
                add(h.date, HT.ISRA, "Isra Mikraj Nabi Muhammad SAW", true)
        }
    }
    return out
}

object Holidays {
    private val cache = HashMap<Int, List<Holiday>>()

    /** True kalau tahun ini punya data resmi SKB 3 Menteri. */
    fun isOfficial(y: Int): Boolean = DATA.containsKey(y)

    /** Rentang tahun yang punya data resmi, mis. 2025..2027. */
    fun officialRange(): IntRange = DATA.keys.min()..DATA.keys.max()

    fun year(y: Int): List<Holiday> = cache.getOrPut(y) {
        val rows = DATA[y]
        (if (rows != null) rows.map { toHoliday(y, it) } else approxYear(y))
            .sortedWith(compareBy({ it.date }, { it.cuti }))
    }

    fun month(ym: YearMonth): List<Holiday> = year(ym.year).filter { it.date.month == ym.month }

    fun on(d: LocalDate): List<Holiday> = year(d.year).filter { it.date == d }

    fun observance(d: LocalDate): String? = OBS[d.monthValue to d.dayOfMonth]
}
