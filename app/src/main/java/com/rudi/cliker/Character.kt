package com.rudi.cliker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Karakter dari layer PNG (koordinat kanvas asli 1024x1024) dan semua gerakannya:
 * napas, kedip, rambut, pantulan, ekspresi, pipi merona, bicara, miring/menoleh, dan melambai.
 */
class Character(context: Context) {

    enum class Area { HEAD, HAIR, CHEEK, BODY }
    enum class Mood { NONE, HAPPY, SURPRISED, POUT }

    private class Layer(val id: Int, val name: String, val x: Float, val y: Float) {
        lateinit var bmp: Bitmap
    }

    // Urutan dari bawah ke atas. x,y = posisi potongan PNG di kanvas 1024x1024.
    // id = nomor layer asli; 0 = isian buatan: kulit dada, leher di bawah dagu,
    // dan kain hoodie yang bolong di gambar asli (di bawah rambut, kerah, dan tepi lengan).
    private val layers = listOf(
        Layer(1, "01-back-hair", 112f, 0f),
        Layer(0, "01b-chest-fill", 232f, 293f),
        Layer(2, "02-pleated-skirt", 272f, 907f),
        Layer(3, "03-neck", 464f, 335f),
        Layer(4, "04-hoodie-body", 278f, 478f),
        Layer(5, "05-sailor-collar", 358f, 361f),
        Layer(6, "06-left-sleeve-hand", 74f, 423f),
        Layer(7, "07-right-sleeve-hand", 659f, 443f),
        Layer(8, "08-hoodie-drawstrings", 438f, 473f),
        Layer(9, "09-chest-bow-ribbon", 448f, 494f),
        Layer(10, "10-face-ears", 388f, 118f),
        Layer(11, "11-mouth-interior-tongue", 489f, 290f),
        Layer(12, "12-upper-lip-line", 489f, 290f),
        Layer(13, "13-left-eye", 398f, 226f),
        Layer(14, "14-right-eye", 527f, 193f),
        Layer(15, "15-left-eyebrow", 404f, 187f),
        Layer(16, "16-right-eyebrow", 512f, 164f),
        Layer(17, "17-left-side-hair", 294f, 1f),
        Layer(18, "18-right-side-hair", 605f, 65f),
        Layer(19, "19-front-bangs", 368f, 8f),
        Layer(20, "20-braided-side-lock", 576f, 109f),
        Layer(21, "21-hair-ribbon", 611f, 145f),
        Layer(22, "22-star-hair-clip", 582f, 121f),
    )
    private val byId = layers.associateBy { it.id }

    init {
        for (l in layers) {
            context.assets.open("layers/${l.name}.png").use { l.bmp = BitmapFactory.decodeStream(it) }
        }
    }

    // ---------- Keadaan ----------

    var time = 0f
        private set

    private var tapEnergy = 0f      // 0..1: pantulan, mulut, rambut
    private var hairBoost = 0f      // 0..1: rambut bergoyang kencang
    private var bounceTime = -10f
    private var patBob = 0f         // kepala sedikit turun saat dielus
    private var blush = 0f

    private var mood = Mood.NONE
    private var moodUntil = 0f
    private var happyW = 0f
    private var surpW = 0f
    private var poutW = 0f

    private var nextBlink = 2f
    private var blinkStart = -1f
    private var doubleBlink = false

    private var tiltExtra = 0f
    private var tiltTarget = 0f
    private var turn = 0f
    private var turnTarget = 0f
    private var nextGesture = 7f
    private var gestureUntil = 0f

    private var waveStart = -10f

    var speech: String? = null
        private set
    private var speechStart = 0f
    private var speechUntil = 0f

    val isWaving: Boolean get() = time - waveStart in 0f..WAVE_DUR
    val isTalking: Boolean get() = speech != null && time < speechUntil

    // ---------- Aksi ----------

    fun say(text: String, duration: Float = 2.2f) {
        speech = text
        speechStart = time
        speechUntil = time + duration
    }

    fun setMood(m: Mood, duration: Float) {
        mood = m
        moodUntil = time + duration
    }

    fun bounce() {
        tapEnergy = min(1f, tapEnergy + 0.35f)
        bounceTime = time
    }

    fun pat() {
        patBob = 1f
        tapEnergy = min(1f, tapEnergy + 0.1f)
        setMood(Mood.HAPPY, 1.6f)
    }

    fun ruffleHair() {
        hairBoost = min(1f, hairBoost + 0.6f)
        tapEnergy = min(1f, tapEnergy + 0.15f)
        setMood(Mood.SURPRISED, 1.2f)
    }

    fun blushCheeks() {
        blush = 1f
        setMood(Mood.SURPRISED, 1.4f)
    }

    fun wave() {
        if (!isWaving) waveStart = time
    }

    fun cheer() {
        tapEnergy = 1f
        bounceTime = time
        setMood(Mood.HAPPY, 1.8f)
    }

    // ---------- Pembaruan per frame ----------

    fun update(t: Float, dt: Float) {
        time = t
        tapEnergy *= exp(-dt * 1.6f)
        hairBoost *= exp(-dt * 1.2f)
        patBob *= exp(-dt * 5f)
        blush = (blush - dt * 0.35f).coerceAtLeast(0f)

        val active = t < moodUntil
        val k = min(1f, dt * 8f)
        happyW += ((if (active && mood == Mood.HAPPY) 1f else 0f) - happyW) * k
        surpW += ((if (active && mood == Mood.SURPRISED) 1f else 0f) - surpW) * k
        poutW += ((if (active && mood == Mood.POUT) 1f else 0f) - poutW) * k

        if (t >= nextBlink) {
            blinkStart = t
            doubleBlink = Random.nextFloat() < 0.25f
            nextBlink = t + 2f + Random.nextFloat() * 3f
        }

        // Sesekali memiringkan kepala dan menoleh sedikit.
        if (t >= nextGesture) {
            tiltTarget = (if (Random.nextBoolean()) 1f else -1f) * (3f + Random.nextFloat() * 3f)
            turnTarget = (if (Random.nextBoolean()) 1f else -1f) * (0.5f + Random.nextFloat() * 0.5f)
            gestureUntil = t + 2.2f + Random.nextFloat()
            nextGesture = t + 7f + Random.nextFloat() * 6f
        }
        if (t > gestureUntil) {
            tiltTarget = 0f
            turnTarget = 0f
        }
        val g = min(1f, dt * 2.5f)
        tiltExtra += (tiltTarget - tiltExtra) * g
        turn += (turnTarget - turn) * g

        if (speech != null && t > speechUntil + 0.3f) speech = null
    }

    /** 0 = mata terbuka, 1 = tertutup. */
    private fun blinkAmount(t: Float): Float {
        if (blinkStart < 0f) return 0f
        val d = 0.16f
        var p = t - blinkStart
        if (doubleBlink && p > d + 0.08f) p -= d + 0.08f
        if (p < 0f || p > d) return 0f
        return 1f - abs(p / d * 2f - 1f)
    }

    private fun smooth(x: Float): Float {
        val c = x.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /** Sudut lengan kanan saat melambai (derajat, negatif = ke luar). */
    private fun waveAngle(t: Float): Float {
        val wt = t - waveStart
        if (wt < 0f || wt > WAVE_DUR) return 0f
        val env = smooth(wt / 0.35f) * smooth((WAVE_DUR - wt) / 0.45f)
        return -env * (11f + 6f * sin(wt * TWO_PI * 1.7f))
    }

    /** Seberapa terbuka mulut saat bicara (0.3..1), 1 kalau diam. */
    private fun talkOpen(t: Float): Float {
        if (!isTalking) return 1f
        return 0.3f + 0.7f * abs(sin((t - speechStart) * 14f))
    }

    // ---------- Gambar ----------

    private val layerMatrix = Matrix()
    private val headMatrix = Matrix()
    private val world = Matrix()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(
            0f, 0f, 1f, Color.argb(255, 255, 110, 140), Color.argb(0, 255, 110, 140), Shader.TileMode.CLAMP
        )
    }
    private val pt = FloatArray(2)

    /** scale/left/top: letak kanvas 1024 di layar. */
    fun draw(canvas: Canvas, scale: Float, left: Float, top: Float) {
        val t = time
        val breath = sin(t * TWO_PI / 3.6f)
        val e = tapEnergy
        val tilt = sin(t * TWO_PI / 5.3f) * 1.3f + e * 2.2f * sin(t * 9f) + tiltExtra
        val headDy = -5f * breath - 6f * e + 5f * patBob
        val turnX = turn

        val he = e + hairBoost * 1.5f
        val swayL = sin(t * TWO_PI / 3.1f) + he * 2.6f * sin(t * 13f)
        val swayR = sin(t * TWO_PI / 3.1f + 0.9f) + he * 2.6f * sin(t * 13f + 1.1f)

        val blink = blinkAmount(t)
        val eyeScale = (1f - 0.88f * blink) * (1f - 0.5f * happyW) * (1f + 0.08f * surpW) * (1f - 0.12f * poutW)
        val browDy = -7f * e + 3f * blink - 4f * happyW - 10f * surpW + 2f * poutW
        val browRot = 9f * poutW
        val mouthOpen = (1f + 0.4f * e + 0.3f * happyW + 0.5f * surpW) * (1f - 0.75f * poutW) * talkOpen(t)
        val mouthW = 1f - 0.2f * poutW
        val wave = waveAngle(t)

        val bt = t - bounceTime
        val bounce = if (bt < 1.2f) 0.04f * exp(-bt * 7f) * cos(bt * 24f) else 0f

        world.reset()
        world.postScale(1f + bounce, 1f - bounce, 512f, 1024f)
        world.postScale(scale, scale)
        world.postTranslate(left, top)

        headMatrix.setRotate(tilt, 530f, 430f)
        headMatrix.postTranslate(0f, headDy)
        headMatrix.postConcat(world)

        for (l in layers) {
            val n = l.id
            layerMatrix.setTranslate(l.x, l.y)

            when (n) {
                1 -> { // rambut belakang
                    layerMatrix.postSkew(swayL * 0.010f, 0f, 512f, 80f)
                    layerMatrix.postTranslate(-3f * turnX, 0f)
                }
                6 -> layerMatrix.postRotate(-0.9f * breath, 350f, 470f)          // lengan kiri
                7 -> layerMatrix.postRotate(0.9f * breath + wave, 690f, 470f)    // lengan kanan (+ melambai)
                10 -> layerMatrix.postTranslate(2f * turnX, 0f)                  // wajah
                11 -> { // mulut bagian dalam
                    layerMatrix.postScale(mouthW, mouthOpen, 515f, 292f)
                    layerMatrix.postTranslate(6f * turnX, 0f)
                }
                12 -> {
                    layerMatrix.postScale(mouthW, 1f, 515f, 292f)
                    layerMatrix.postTranslate(6f * turnX, 0f)
                }
                13 -> {
                    layerMatrix.postScale(1f, eyeScale, 435f, 262f)
                    layerMatrix.postTranslate(6f * turnX, 0f)
                }
                14 -> {
                    layerMatrix.postScale(1f, eyeScale, 566f, 230f)
                    layerMatrix.postTranslate(6f * turnX, 0f)
                }
                15 -> {
                    layerMatrix.postRotate(browRot, 435f, 202f)
                    layerMatrix.postTranslate(6f * turnX, browDy)
                }
                16 -> {
                    layerMatrix.postRotate(-browRot, 551f, 173f)
                    layerMatrix.postTranslate(6f * turnX, browDy)
                }
                17 -> {
                    layerMatrix.postSkew(swayL * 0.020f, 0f, 400f, 60f)
                    layerMatrix.postTranslate(-2f * turnX, 0f)
                }
                18 -> {
                    layerMatrix.postSkew(swayR * 0.020f, 0f, 640f, 90f)
                    layerMatrix.postTranslate(-2f * turnX, 0f)
                }
                19 -> {
                    layerMatrix.postSkew(swayL * 0.006f, 0f, 490f, 20f)
                    layerMatrix.postTranslate(4f * turnX, 0f)
                }
                20 -> {
                    layerMatrix.postRotate(swayR * 1.2f, 590f, 115f)
                    layerMatrix.postTranslate(3f * turnX, 0f)
                }
                21 -> {
                    layerMatrix.postRotate(swayR * 3.5f, 625f, 150f)
                    layerMatrix.postTranslate(3f * turnX, 0f)
                }
                22 -> layerMatrix.postTranslate(3f * turnX, 0f)
            }

            if (n == 1 || n >= 10) {
                layerMatrix.postConcat(headMatrix)
            } else {
                layerMatrix.postScale(1f - 0.004f * breath, 1f + 0.009f * breath, 512f, 1024f)
                layerMatrix.postConcat(world)
            }
            canvas.drawBitmap(l.bmp, layerMatrix, bmpPaint)

            if (n == 10 && blush > 0.01f) drawBlush(canvas, turnX)
        }
    }

    private fun drawBlush(canvas: Canvas, turnX: Float) {
        blushPaint.alpha = (smooth(blush) * 150f).toInt()
        canvas.save()
        canvas.concat(headMatrix)
        for ((cx, cy) in CHEEKS) {
            canvas.save()
            canvas.translate(cx + 4f * turnX, cy)
            canvas.scale(36f, 24f)
            canvas.drawCircle(0f, 0f, 1f, blushPaint)
            canvas.restore()
        }
        canvas.restore()
    }

    /** Titik di layar tempat ekor balon teks menempel (di samping kepala). */
    fun speechAnchor(out: FloatArray) {
        pt[0] = 700f
        pt[1] = 120f
        headMatrix.mapPoints(pt)
        out[0] = pt[0]
        out[1] = pt[1]
    }

    /** 0..1 untuk muncul/hilang balon teks. */
    fun speechAlpha(): Float {
        if (speech == null) return 0f
        val inA = ((time - speechStart) / 0.15f).coerceIn(0f, 1f)
        val outA = ((speechUntil + 0.3f - time) / 0.3f).coerceIn(0f, 1f)
        return min(inA, outA)
    }

    // ---------- Area sentuh ----------

    /** cx, cy dalam koordinat kanvas 1024. */
    fun areaAt(cx: Float, cy: Float): Area {
        for ((x, y) in CHEEKS) {
            val dx = (cx - x) / 42f
            val dy = (cy - y) / 30f
            if (dx * dx + dy * dy <= 1f) return Area.CHEEK
        }
        val hairIds = intArrayOf(1, 17, 18, 19, 20, 21, 22)
        if (cy < 205f && cx in 350f..700f && (hit(10, cx, cy) || hairIds.any { hit(it, cx, cy) })) return Area.HEAD
        if (hit(10, cx, cy)) return Area.HEAD
        if (hairIds.any { hit(it, cx, cy) }) return Area.HAIR
        return Area.BODY
    }

    private fun hit(id: Int, cx: Float, cy: Float): Boolean {
        val l = byId[id] ?: return false
        val px = (cx - l.x).toInt()
        val py = (cy - l.y).toInt()
        if (px < 0 || py < 0 || px >= l.bmp.width || py >= l.bmp.height) return false
        return Color.alpha(l.bmp.getPixel(px, py)) > 60
    }

    companion object {
        const val WAVE_DUR = 2.4f
        private const val TWO_PI = (2.0 * PI).toFloat()
        private val CHEEKS = listOf(452f to 285f, 572f to 258f)
    }
}
