package com.rudi.cliker

import android.content.SharedPreferences
import kotlin.math.pow

/** Barang yang dibeli sekali dan membuka kegiatan baru. */
class Item(
    val id: String,
    val name: String,
    val desc: String,
    val price: Long,
    val ready: Boolean = true,   // false = gambarnya belum ada, tampil sebagai "Segera"
)

/** Skill yang dilatih bertingkat. Harga naik 1,6 kali tiap tingkat. */
class Skill(
    val id: String,
    val name: String,
    val desc: String,
    val base: Long,
    val needs: String?,          // id barang yang harus dimiliki dulu
    val maxLevel: Int = 50,
    val ready: Boolean = true,
) {
    fun cost(level: Int): Long = (base * 1.6.pow(level)).toLong()
}

/** Semua kemajuan pemain: koin, tingkat ketukan, barang, dan skill. Disimpan di SharedPreferences. */
class Progress(private val prefs: SharedPreferences) {

    var coins: Long = prefs.getLong("coins", 0L)
    var tapLevel: Int = prefs.getInt("level", 0)
    var totalTaps: Long = prefs.getLong("taps", 0L)
    private val owned = HashSet<String>(prefs.getStringSet("owned", emptySet()) ?: emptySet())
    private val skillLv = HashMap<String, Int>().apply {
        for (s in SKILLS) put(s.id, prefs.getInt("skill_${s.id}", 0))
    }
    private var passiveCarry = 0.0

    fun owns(id: String) = id in owned
    fun level(id: String) = skillLv[id] ?: 0

    val tapUpgradeCost: Long get() = (10.0 * 1.55.pow(tapLevel)).toLong()

    /** Koin per ketuk: dasar dari upgrade ketukan, ditambah 10% per tingkat Membaca. */
    val perTap: Long get() = ((1L + tapLevel) * (1.0 + 0.10 * level("baca"))).toLong().coerceAtLeast(1L)

    /** Koin otomatis per detik dari Lari pagi. */
    val perSecond: Long get() = level("lari").toLong() * (1L + tapLevel / 5)

    /** Peluang ketukan bintang (5 kali koin) dari Gaya: 3% per tingkat, paling tinggi 60%. */
    val critChance: Float get() = (0.03f * level("gaya")).coerceAtMost(0.6f)

    fun buyTapUpgrade(): Boolean {
        val c = tapUpgradeCost
        if (coins < c) return false
        coins -= c; tapLevel++; return true
    }

    fun buyItem(item: Item): Boolean {
        if (!item.ready || owns(item.id) || coins < item.price) return false
        coins -= item.price; owned.add(item.id); return true
    }

    fun skillLocked(s: Skill) = !s.ready || (s.needs != null && !owns(s.needs))

    fun buySkill(s: Skill): Boolean {
        val lv = level(s.id)
        if (skillLocked(s) || lv >= s.maxLevel) return false
        val c = s.cost(lv)
        if (coins < c) return false
        coins -= c; skillLv[s.id] = lv + 1; return true
    }

    /** Tambah koin otomatis untuk [seconds] detik. */
    fun addPassive(seconds: Double) {
        passiveCarry += perSecond * seconds
        val whole = passiveCarry.toLong()
        coins += whole
        passiveCarry -= whole
    }

    /** Koin yang terkumpul selama game ditutup, paling lama 2 jam. */
    fun offlineEarnings(nowMs: Long): Long {
        val last = prefs.getLong("last_seen", 0L)
        if (last <= 0L || perSecond <= 0L) return 0L
        val secs = ((nowMs - last) / 1000L).coerceIn(0L, 2L * 3600L)
        return secs * perSecond
    }

    fun save(nowMs: Long) {
        val e = prefs.edit()
            .putLong("coins", coins)
            .putInt("level", tapLevel)
            .putLong("taps", totalTaps)
            .putStringSet("owned", HashSet(owned))
            .putLong("last_seen", nowMs)
        for ((k, v) in skillLv) e.putInt("skill_$k", v)
        e.apply()
    }

    companion object {
        val ITEMS = listOf(
            Item("kursi", "Kursi kayu", "Duduk, membaca, berpose. Membuka Membaca", 150, ready = false),
            Item("sepatu", "Sepatu lari", "Lari pagi. Membuka Lari pagi", 400, ready = false),
            Item("tirai", "Tirai ganti baju", "Ganti baju di balik tirai. Membuka Gaya", 1_000, ready = false),
            Item("tanaman", "Pot tanaman", "Menyiram tanaman. Membuka Berkebun", 2_000, ready = false),
            Item("rak", "Rak buku", "Mengambil dan menyusun buku. Membuka Belajar", 3_000, ready = false),
            Item("sajadah", "Sajadah dan Al-Quran", "Mengaji dengan tenang di sudut kamar", 4_000, ready = false),
            Item("teh", "Meja teh", "Minum teh sambil bersantai", 5_000, ready = false),
            Item("dapur", "Dapur kecil", "Memasak dan mencicipi. Membuka Memasak", 6_000, ready = false),
            Item("kanvas", "Kanvas dan cat", "Melukis di kanvas. Membuka Melukis", 7_500, ready = false),
            Item("lemari", "Lemari baju", "Memilih baju dari lemari. Menambah Gaya", 8_000, ready = false),
            Item("gitar", "Gitar", "Bermain gitar dan bernyanyi. Membuka Musik", 10_000, ready = false),
            Item("matras", "Matras dan baju senam", "Senam pagi. Membuka Senam", 12_000, ready = false),
            Item("yoga", "Matras yoga", "Yoga dan peregangan. Membuka Yoga", 15_000, ready = false),
            Item("jahit", "Mesin jahit", "Menjahit baju sendiri. Membuka Menjahit", 20_000, ready = false),
            Item("kamera", "Kamera", "Berfoto dan memotret. Membuka Fotografi", 25_000, ready = false),
            Item("laptop", "Meja belajar dan laptop", "Belajar dan mengetik. Menambah Belajar", 30_000, ready = false),
        )
        val SKILLS = listOf(
            Skill("baca", "Membaca", "+10% koin per ketuk tiap tingkat", 100, "kursi"),
            Skill("lari", "Lari pagi", "+1 koin per detik, juga saat game ditutup", 80, "sepatu"),
            Skill("gaya", "Gaya", "+3% peluang ketukan bintang, 5 kali koin", 300, "tirai", maxLevel = 20),
            Skill("kebun", "Berkebun", "+2 koin per detik tiap tingkat", 600, "tanaman", ready = false),
            Skill("belajar", "Belajar", "+1 koin per ketuk tiap tingkat", 900, "rak", ready = false),
            Skill("masak", "Memasak", "Koin saat game ditutup terkumpul 1 jam lebih lama", 1_200, "dapur", ready = false),
            Skill("lukis", "Melukis", "Ketukan bintang dapat 1 kali koin lebih banyak", 1_500, "kanvas", ready = false),
            Skill("musik", "Musik", "+5% semua koin otomatis tiap tingkat", 2_000, "gitar", ready = false),
            Skill("senam", "Senam", "+4 koin per detik tiap tingkat", 2_500, "matras", ready = false),
            Skill("yoga", "Yoga", "+10% koin saat game ditutup tiap tingkat", 3_000, "yoga", ready = false),
            Skill("jahit", "Menjahit", "Harga skill lain 2% lebih murah tiap tingkat", 4_000, "jahit", ready = false),
            Skill("foto", "Fotografi", "Kadang muncul hati emas, 50 kali koin", 5_000, "kamera", ready = false),
        )
    }
}
