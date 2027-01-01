package com.rudi.cliker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.sin

/**
 * Karakter baru: setiap gerakan sudah digambar sebagai rangkaian gambar (assets/anim/N.webp),
 * dan assets/anim/clips.json berisi urutan gambar per klip beserta posisinya di panggung 1800x1300.
 * Kelas ini memutar klip satu per satu, memuat gambar di latar belakang, dan mengatur gelembung bicara.
 */
class Character(context: Context) {

    enum class Area { HEAD, BODY, NONE }
    enum class Mood { NONE, HAPPY, LAUGH, SURPRISED, POUT, SAD, ANGRY, SHY, SLEEPY, CONFUSED }

    private class Clip(val id: String, val idx: IntArray, val x: IntArray, val y: IntArray, val fps: Float) {
        val n get() = idx.size
    }

    private val assets = context.assets
    val fps: Float
    private val scale: Float
    private val frameW: IntArray
    private val frameH: IntArray
    private val clips = HashMap<String, Clip>()
    /** Per pose seluruh badan: ekspresi yang punya gambar kepala. */
    private val faceNames = HashMap<String, HashSet<String>>()
    /** Per pose, per tick: matriks gambar kepala ke panggung (a, b, tx, c, d, ty). */
    private val head = HashMap<String, Array<FloatArray>>()
    /** Kursi yang tetap di kamar setelah dibeli: nomor gambar dan posisinya di panggung. */
    private var chairIdx = -1
    private var chairX = 0
    private var chairY = 0
    /** Diisi GameView: kursi sudah dibeli, jadi kursinya ada di kamar. */
    var chairShown = false
    /** Saat kursi baru dibeli, kursinya belum ada di kamar sampai klip ini mulai (kursi sudah didorong masuk). */
    var chairHiddenUntil: String? = null

    init {
        val text = assets.open("anim/clips.json").bufferedReader().use { it.readText() }
        val root = JSONObject(text)
        fps = root.getDouble("fps").toFloat()
        scale = root.getDouble("scale").toFloat()
        val fr = root.getJSONArray("frames")
        frameW = IntArray(fr.length()) { fr.getJSONArray(it).getInt(0) }
        frameH = IntArray(fr.length()) { fr.getJSONArray(it).getInt(1) }
        val cs = root.getJSONObject("clips")
        for (id in cs.keys()) {
            val cj = cs.getJSONObject(id)
            val seq = cj.getJSONArray("frames")
            val n = seq.length()
            val idx = IntArray(n); val xs = IntArray(n); val ys = IntArray(n)
            for (i in 0 until n) {
                val e = seq.getJSONArray(i)
                idx[i] = e.getInt(0); xs[i] = e.getInt(1); ys[i] = e.getInt(2)
            }
            // Gerakan dari video Gemini diputar 20 gambar per detik, gerakan lama tetap pada kecepatan umumnya.
            clips[id] = Clip(id, idx, xs, ys, cj.optDouble("fps", fps.toDouble()).toFloat())
        }
        root.optJSONObject("props")?.optJSONArray("kursi")?.let {
            chairIdx = it.getInt(0); chairX = it.getInt(1); chairY = it.getInt(2)
        }
        // Wajah ekspresi Gemini yang sudah ditempel rapi ke pose seluruh badan (melambai, condong), satu gambar kepala per tick.
        try {
            val f = JSONObject(assets.open("anim/faces.json").bufferedReader().use { it.readText() })
            val fs = f.getJSONObject("faces")
            for (id in fs.keys()) {
                val a = fs.getJSONArray(id); faceNames[id] = HashSet<String>().apply { for (i in 0 until a.length()) add(a.getString(i)) }
            }
            val hs = f.getJSONObject("head")
            for (id in hs.keys()) {
                val rows = hs.getJSONArray(id)
                head[id] = Array(rows.length()) { r -> val a = rows.getJSONArray(r); FloatArray(6) { a.getDouble(it).toFloat() } }
            }
        } catch (e: Exception) { }
    }


    fun has(id: String) = clips.containsKey(id)

    // ---------- Pemuatan gambar ----------

    private val cache = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 4).toInt()) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }
    private val pending = ConcurrentHashMap.newKeySet<Int>()
    private val loader = Executors.newSingleThreadExecutor()

    private fun decode(i: Int): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        assets.open("anim/$i.webp").use { BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) {
        null
    }

    private fun bitmap(i: Int): Bitmap? = synchronized(cache) { cache.get(i) }

    private fun request(i: Int) {
        if (i < 0 || bitmap(i) != null || !pending.add(i)) return
        loader.execute {
            decode(i)?.let { synchronized(cache) { cache.put(i, it) } }
            pending.remove(i)
        }
    }

    private val faceCache = LruCache<String, Bitmap>(40)
    private val facePending = ConcurrentHashMap.newKeySet<String>()

    private fun faceBitmap(key: String): Bitmap? {
        synchronized(faceCache) { faceCache.get(key) }?.let { return it }
        if (facePending.add(key)) loader.execute {
            try {
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                assets.open("anim/fx/$key.webp").use { BitmapFactory.decodeStream(it, null, opts) }
                    ?.let { synchronized(faceCache) { faceCache.put(key, it) } }
            } catch (e: Exception) { }
            facePending.remove(key)
        }
        return null
    }

    /** Muat beberapa gambar pertama klip ini sekarang juga, supaya layar pertama tidak kosong. */
    fun preload(id: String, count: Int = 8) {
        val c = clips[id] ?: return
        for (k in 0 until minOf(count, c.n)) {
            val i = c.idx[k]
            if (i >= 0 && bitmap(i) == null) decode(i)?.let { synchronized(cache) { cache.put(i, it) } }
        }
    }

    // ---------- Pemutar klip ----------

    var time = 0f
        private set
    private var current: Clip = clips.getValue(IDLE)
    private var clipStart = 0f
    private val queue = ArrayDeque<String>()
    private var lastIdx = -1      // gambar terakhir yang berhasil tampil
    private var lastX = 900
    private var lastY = 0
    private var holdTick = -1     // ekspresi yang sedang ditahan (-1 = tidak ada)
    private var holdUntil = 0f

    /** Berdiri diam di tengah (boleh sambil bicara atau berekspresi) dan siap bereaksi. */
    val canReact: Boolean
        get() = queue.isEmpty() && (current.id == IDLE || current.id == TALK || current.id == EXPR || current.id == FACES)

    /** Sedang diam total, tanpa bicara. */
    val isIdle: Boolean get() = queue.isEmpty() && current.id == IDLE

    val clipId: String get() = current.id

    /** Mainkan beberapa klip berurutan, menggantikan apa pun yang sedang berjalan. */
    fun play(vararg ids: String): Boolean {
        val list = ids.filter { clips.containsKey(it) }
        if (list.isEmpty()) return false
        queue.clear()
        queue.addAll(list.drop(1))
        start(list[0])
        return true
    }

    private fun start(id: String) {
        current = clips.getValue(id)
        if (id == chairHiddenUntil) chairHiddenUntil = null
        clipStart = time
        holdTick = -1
        comboFace = null
    }

    /** Ekspresi yang sedang ditempel ke pose seluruh badan, null kalau wajah asli dari video. */
    private var comboFace: String? = null

    private fun faceName(m: Mood): String? = when (m) {
        Mood.HAPPY -> "senyum"; Mood.LAUGH -> "tertawa"; Mood.SURPRISED -> "kaget"; Mood.POUT -> "cemberut"
        Mood.SAD -> "sedih"; Mood.ANGRY -> "marah"; Mood.SHY -> "malu"; Mood.SLEEPY -> "ngantuk"
        Mood.CONFUSED -> "bingung"; Mood.NONE -> null
    }

    /** Pose seluruh badan dengan ekspresi tertentu, misalnya melambai sambil malu. */
    fun poseWith(id: String, mood: Mood): Boolean {
        if (!canReact || !play(id)) return false
        val f = faceName(mood)
        if (f != null && faceNames[id]?.contains(f) == true && head[id]?.size == current.n) comboFace = f
        return true
    }

    private fun tick(): Int = ((time - clipStart) * current.fps).toInt()

    // ---------- Ekspresi, bicara, pantulan ----------

    var speech: String? = null
        private set
    private var speechStart = 0f
    private var speechEnd = 0f
    val isTalking: Boolean get() = speech != null && time < speechEnd
    // pantulan saat diketuk: pegas teredam, jadi ketukan beruntun menyambung halus tanpa patah
    private var springY = 0f
    private var springV = 0f
    private var lastUpdate = 0f

    private val lip: Clip? get() = clips[LIP]

    /**
     * Bentuk mulut untuk huruf yang sedang diucapkan: 0 diam, 1 A, 2 I, 3 U, 4 E, 5 O, 6 M (juga B dan P).
     * Konsonan lain memakai bentuk vokal sesudahnya, seperti orang bicara sungguhan.
     */
    private fun viseme(): Int {
        val text = speech ?: return 0
        if (!isTalking || text.isEmpty()) return 0
        val per = ((speechEnd - speechStart) * 0.8f / text.length).coerceIn(0.055f, 0.11f)
        val i = ((time - speechStart) / per).toInt()
        if (i < 0 || i >= text.length) return 0
        fun shape(c: Char): Int = when (c.lowercaseChar()) {
            'a' -> 1; 'i', 'y' -> 2; 'u', 'w' -> 3; 'e' -> 4; 'o' -> 5
            'm', 'b', 'p' -> 6
            else -> -1
        }
        val c = text[i]
        val v = shape(c)
        if (v >= 0) return v
        if (!c.isLetter()) return 0
        for (j in i + 1 until minOf(i + 3, text.length)) {
            val n = shape(text[j]); if (n in 1..5) return n
            if (!text[j].isLetter()) break
        }
        return 4
    }

    /** Kedip singkat sesekali saat bicara. */
    private fun blinking(): Boolean {
        val p = (time - speechStart - 0.9f) % 2.6f
        return time - speechStart > 0.9f && p < 0.12f
    }

    fun say(text: String, duration: Float = 2.2f) {
        speech = text
        speechStart = time
        speechEnd = time + duration
        // Saat diam, mulutnya ikut bergerak.
        if (isIdle) start(TALK)
    }

    fun setMood(m: Mood, duration: Float) {
        if (m == Mood.NONE || !canReact) return
        val moving = when (m) {
            Mood.HAPPY -> "p_x_senyum"; Mood.LAUGH -> "p_x_tertawa"; Mood.SURPRISED -> "p_x_kaget"
            Mood.POUT -> "p_x_cemberut"; Mood.SAD -> "p_x_sedih"; Mood.ANGRY -> "p_x_marah"
            Mood.SHY -> "p_x_malu"; Mood.SLEEPY -> "p_x_ngantuk"; Mood.CONFUSED -> "p_x_bingung"; Mood.NONE -> ""
        }
        if (clips.containsKey(moving)) {
            // wajah bergerak dari video: berubah, ditahan, lalu kembali sendiri
            play(moving)
            return
        }
        val faces = clips[FACES]
        if (faces != null) {
            // wajah baru buatan Rudi, urutannya sama dengan klip p_ekspresi
            val e = when (m) {
                Mood.HAPPY -> 0; Mood.LAUGH -> 1; Mood.SURPRISED -> 2; Mood.POUT -> 3; Mood.SAD -> 4
                Mood.ANGRY -> 5; Mood.SHY -> 6; Mood.SLEEPY -> 7; Mood.CONFUSED -> 8; Mood.NONE -> 0
            }
            current = faces
            holdTick = (3 * e + 1).coerceAtMost(faces.n - 1)
        } else {
            val e = when (m) {
                Mood.HAPPY, Mood.LAUGH -> EXPR_HAPPY
                Mood.SURPRISED, Mood.CONFUSED -> EXPR_SURPRISED
                else -> EXPR_POUT
            }
            current = clips.getValue(EXPR)
            holdTick = (6 + 9 * e + 4).coerceAtMost(current.n - 1)
        }
        clipStart = time
        holdUntil = time + duration
    }

    fun bounce() {
        springV = (springV - 2.2f).coerceAtLeast(-6f)
    }

    fun pat() {
        bounce()
        // menunduk malu dari video kalau ada, kalau belum ada cukup wajah malu
        if (canReact && !play("p_malu")) setMood(Mood.SHY, 1f)
    }

    fun wave(mood: Mood = Mood.NONE) { if (canReact) poseWith("p_melambai", mood) }

    fun cheer() {
        bounce()
        if (canReact && !play("p_depan")) setMood(Mood.LAUGH, 1f)
    }

    fun pose(id: String): Boolean = canReact && play(id)

    /** Pose acak dari yang sudah ada gambarnya, kadang dengan ekspresi Gemini yang ditempel. */
    fun randomPose(): Boolean {
        val have = POSES.filter { has(it) }
        if (have.isEmpty()) return false
        return poseWith(have.random(), FRIENDLY.random())
    }

    fun update(t: Float) {
        val dt = (t - lastUpdate).coerceIn(0f, 0.05f)
        lastUpdate = t
        time = t
        // pegas: kekakuan dan redaman dipilih supaya memantul 2 sampai 3 kali dalam setengah detik
        var left = dt
        while (left > 0f) {
            val h = minOf(left, 0.008f)
            val a = -260f * springY - 14f * springV
            springV += a * h
            springY = (springY + springV * h).coerceIn(-1.5f, 1.5f)
            left -= h
        }
        if (holdTick >= 0) {
            if (time >= holdUntil) start(if (isTalking) TALK else IDLE)
        } else if (tick() >= current.n) {
            val next = queue.removeFirstOrNull()
            when {
                next != null -> start(next)
                isTalking -> start(TALK)
                else -> start(IDLE)
            }
        }
        // Muat gambar yang akan segera dipakai.
        if (current.id == IDLE || current.id == TALK) lip?.let { c -> for (j in 0 until c.n step 3) request(c.idx[j + 1]) }
        val k = if (holdTick >= 0) holdTick else tick()
        for (j in k until minOf(k + 16, current.n)) request(current.idx[j])
        queue.firstOrNull()?.let { id -> clips[id]?.let { c -> for (j in 0 until minOf(10, c.n)) request(c.idx[j]) } }
        comboFace?.let { f ->
            val rows = head[current.id]
            if (rows != null) for (j in k until minOf(k + 8, rows.size)) faceBitmap("${current.id}_${f}_$j")
        }
    }

    // ---------- Gambar ----------

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF()
    private val chairDst = RectF()
    private val box = RectF(700f, 100f, 1100f, 1270f)   // kotak gambar sekarang, koordinat panggung

    /** Panggung 1800x1300 digambar dengan skala [s], titik (0,0) panggung ada di ([ox],[oy]) layar. */
    fun draw(canvas: Canvas, s: Float, ox: Float, oy: Float) {
        // Klip kursi (c_...) sudah berisi kursinya sendiri; di luar klip itu kursi digambar di tempatnya, di belakang dia.
        if (chairShown && chairHiddenUntil == null && chairIdx >= 0 && !current.id.startsWith("c_")) {
            request(chairIdx)
            bitmap(chairIdx)?.let { cb ->
                chairDst.set(ox + chairX * s, oy + chairY * s,
                    ox + (chairX + frameW[chairIdx] / scale) * s, oy + (chairY + frameH[chairIdx] / scale) * s)
                canvas.drawBitmap(cb, null, chairDst, paint)
            }
        }
        var k = (if (holdTick >= 0) holdTick else tick()).coerceIn(0, current.n - 1)
        var clip = current
        // Saat bicara sambil berdiri, mulut mengikuti huruf di gelembung bicara.
        val lipClip = lip
        if (lipClip != null && current.id == TALK && holdTick < 0) {
            clip = lipClip
            val v = viseme()
            k = (3 * (if (v > 0 && blinking()) 6 + v else v) + 1).coerceIn(0, lipClip.n - 1)
        }
        val want = clip.idx[k]
        if (want < 0) {            // dia sedang di luar layar
            lastIdx = -1
            return
        }
        val bmp = bitmap(want)
        if (bmp != null) {
            lastIdx = want; lastX = clip.x[k]; lastY = clip.y[k]
        }
        val i = lastIdx
        if (i < 0) return
        val b = bmp ?: bitmap(i) ?: return
        val w = frameW[i] / scale
        val h = frameH[i] / scale
        box.set(lastX.toFloat(), lastY.toFloat(), lastX + w, lastY + h)

        // Napas pelan saat berdiri dan pantulan kecil saat diketuk, berporos di kaki.
        val standing = current.id.startsWith("p_")
        val breath = if (standing) 1f + 0.006f * sin(time * 2f * Math.PI.toFloat() / 3.6f) else 1f
        val sy = breath * (1f + 0.045f * springY)
        val sx = 1f - 0.03f * springY
        val footX = box.centerX()
        val floor = box.bottom
        dst.set(
            ox + (footX + (box.left - footX) * sx) * s,
            oy + (floor + (box.top - floor) * sy) * s,
            ox + (footX + (box.right - footX) * sx) * s,
            oy + floor * s
        )
        canvas.drawBitmap(b, null, dst, paint)

        // Ekspresi Gemini di atas pose seluruh badan, mengikuti kepala tiap tick.
        val f = comboFace ?: return
        val rows = head[current.id] ?: return
        val kk = tick().coerceIn(0, rows.size - 1)
        val fb = faceBitmap("${current.id}_${f}_$kk") ?: return
        val r = rows[kk]
        val ax = s * sx; val ay = s * sy
        faceMatrix.setValues(floatArrayOf(
            ax * r[0], ax * r[1], ax * r[2] + ox + s * footX * (1f - sx),
            ay * r[3], ay * r[4], ay * r[5] + oy + s * floor * (1f - sy),
            0f, 0f, 1f))
        canvas.drawBitmap(fb, faceMatrix, facePaint)
    }

    private val faceMatrix = Matrix()
    private val facePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    fun speechAlpha(): Float {
        if (speech == null) return 0f
        val inA = ((time - speechStart) / 0.15f).coerceIn(0f, 1f)
        val outA = ((speechEnd - time) / 0.3f).coerceIn(0f, 1f)
        return minOf(inA, outA)
    }

    /** Titik di atas kepala (koordinat panggung) untuk ekor gelembung bicara. */
    fun speechAnchor(out: FloatArray) {
        out[0] = box.centerX()
        out[1] = box.top + 30f
    }

    /** Bagian yang diketuk, dari titik panggung (x, y). */
    fun areaAt(x: Float, y: Float): Area {
        if (!box.contains(x, y)) return Area.NONE
        return if (y < box.top + box.height() * 0.2f) Area.HEAD else Area.BODY
    }

    fun release() { loader.shutdownNow() }

    companion object {
        const val IDLE = "p_idle"
        const val TALK = "p_talk"
        const val EXPR = "p_expr"
        const val LIP = "p_lip"
        const val FACES = "p_ekspresi"
        // nomor ekspresi di klip p_expr
        private const val EXPR_HAPPY = 4      // senang
        private const val EXPR_SURPRISED = 9  // terkejut
        private const val EXPR_POUT = 2       // sedih

        // Hanya gerakan dari video Gemini yang dipasang sekarang. Yang lain menyusul.
        val POSES = arrayOf("p_melambai", "p_condong", "p_melipat", "p_depan", "p_belakang", "p_membungkuk", "p_miring", "p_napas")
        // wajah yang cocok untuk pose ramah; NONE memakai wajah asli dari video
        val FRIENDLY = arrayOf(Mood.NONE, Mood.NONE, Mood.HAPPY, Mood.LAUGH, Mood.SHY, Mood.SURPRISED, Mood.CONFUSED)
        val SEATED = arrayOf("c_silang", "c_dagu", "c_sandar", "c_baca", "c_lambai")
    }
}
