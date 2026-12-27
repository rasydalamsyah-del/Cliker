package com.rudi.cliker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Seluruh game digambar di satu View:
 * - karakter dari 22 layer PNG (koordinat asli kanvas 1024x1024) yang digerakkan lewat Matrix,
 * - penghitung koin di atas, tombol upgrade di bawah, dan efek hati/koin saat diketuk.
 */
class GameView(context: Context) : View(context) {

    // ---------- Layer karakter ----------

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

    init {
        for (l in layers) {
            context.assets.open("layers/${l.name}.png").use { l.bmp = BitmapFactory.decodeStream(it) }
        }
    }

    // ---------- Data game ----------

    private val prefs = context.getSharedPreferences("cliker", Context.MODE_PRIVATE)
    private var coins: Long = prefs.getLong("coins", 0L)
    private var level: Int = prefs.getInt("level", 0)
    private var totalTaps: Long = prefs.getLong("taps", 0L)

    private val perTap: Long get() = 1L + level
    private val upgradeCost: Long get() = (10.0 * 1.55.pow(level)).toLong()

    fun save() {
        prefs.edit()
            .putLong("coins", coins)
            .putInt("level", level)
            .putLong("taps", totalTaps)
            .apply()
    }

    // ---------- Waktu & animasi ----------

    private val startNanos = System.nanoTime()
    private var lastNanos = startNanos
    private var lastSave = 0f

    private var tapEnergy = 0f          // 0..1, naik saat diketuk, turun pelan
    private var lastTapTime = -10f      // detik
    private var nextBlink = 2f
    private var blinkStart = -1f
    private var doubleBlink = false

    private val layerMatrix = Matrix()
    private val world = Matrix()        // kanvas 1024 -> layar (+ pantulan)
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // ---------- Partikel ----------

    private class Particle(
        var x: Float, var y: Float, val vx: Float, var vy: Float,
        val life: Float, val size: Float, val heart: Boolean, val text: String?,
        val color: Int, val spin: Float,
    ) {
        var age = 0f
    }

    private val particles = ArrayList<Particle>()

    private val heartPath = Path().apply {
        moveTo(0f, 0.35f)
        cubicTo(-0.05f, 0.2f, -0.5f, 0.15f, -0.5f, -0.15f)
        cubicTo(-0.5f, -0.45f, -0.1f, -0.5f, 0f, -0.2f)
        cubicTo(0.1f, -0.5f, 0.5f, -0.45f, 0.5f, -0.15f)
        cubicTo(0.5f, 0.15f, 0.05f, 0.2f, 0f, 0.35f)
        close()
    }

    // ---------- Tata letak ----------

    private var charScale = 1f
    private var charLeft = 0f
    private var charTop = 0f
    private val hudRect = RectF()
    private val buttonRect = RectF()
    private var buttonPressed = false
    private var buttonFlash = 0f
    private var shakeButton = 0f

    private val bgPaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255) }
    private val coinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 196, 40) }
    private val coinEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(214, 140, 10); style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(70, 50, 110); typeface = Typeface.DEFAULT_BOLD
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(110, 90, 150) }
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buttonTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val floatTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val floatStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE; color = Color.rgb(120, 60, 0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wf = w.toFloat()
        val hf = h.toFloat()
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, hf,
            intArrayOf(Color.rgb(255, 214, 232), Color.rgb(222, 214, 255), Color.rgb(196, 226, 255)),
            null, Shader.TileMode.CLAMP
        )

        val margin = wf * 0.05f
        val hudH = hf * 0.085f
        hudRect.set(margin, hf * 0.04f, wf - margin, hf * 0.04f + hudH)

        val btnH = hf * 0.11f
        buttonRect.set(margin, hf - btnH - hf * 0.04f, wf - margin, hf - hf * 0.04f)

        val areaTop = hudRect.bottom + hf * 0.01f
        val areaBottom = buttonRect.top - hf * 0.01f
        val areaH = areaBottom - areaTop
        // Bagian bawah karakter (rok terpotong) disembunyikan di balik tombol.
        val under = btnH * 0.5f
        charScale = min(wf * 1.3f / 1024f, (areaH + under) / 1024f)
        charLeft = (wf - 1024f * charScale) / 2f
        charTop = areaBottom + under - 1024f * charScale

        val cx = wf / 2f
        val cy = charTop + 420f * charScale
        glowPaint.shader = RadialGradient(
            cx, cy, 520f * charScale,
            Color.argb(170, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP
        )

        textPaint.textSize = hudH * 0.42f
        subTextPaint.textSize = hudH * 0.24f
        buttonTextPaint.textSize = btnH * 0.26f
        floatTextPaint.textSize = wf * 0.06f
        floatStrokePaint.textSize = wf * 0.06f
        floatStrokePaint.strokeWidth = wf * 0.008f
        coinEdgePaint.strokeWidth = hudH * 0.04f
    }

    // ---------- Gambar ----------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.nanoTime()
        val t = (now - startNanos) / 1e9f
        val dt = ((now - lastNanos) / 1e9f).coerceIn(0f, 0.05f)
        lastNanos = now

        update(t, dt)

        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        canvas.drawCircle(width / 2f, charTop + 420f * charScale, 520f * charScale, glowPaint)

        drawCharacter(canvas, t)
        drawParticles(canvas)
        drawHud(canvas)
        drawButton(canvas)

        postInvalidateOnAnimation()
    }

    private fun update(t: Float, dt: Float) {
        tapEnergy *= exp(-dt * 1.6f)
        buttonFlash = (buttonFlash - dt * 3f).coerceAtLeast(0f)
        shakeButton = (shakeButton - dt * 3f).coerceAtLeast(0f)

        // Kedip acak tiap 2-5 detik, kadang dua kali.
        if (t >= nextBlink) {
            blinkStart = t
            doubleBlink = Random.nextFloat() < 0.25f
            nextBlink = t + 2f + Random.nextFloat() * 3f
        }

        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.age += dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.vy += (if (p.heart) -60f else 900f) * dt * (width / 1080f)
            if (p.age >= p.life) it.remove()
        }

        if (t - lastSave > 5f) {
            lastSave = t
            save()
        }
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

    private fun drawCharacter(canvas: Canvas, t: Float) {
        val twoPi = (2.0 * PI).toFloat()
        val breath = sin(t * twoPi / 3.6f)
        val tilt = sin(t * twoPi / 5.3f) * 1.3f + tapEnergy * 2.2f * sin(t * 9f)
        val headDy = -5f * breath - 6f * tapEnergy

        // Goyangan rambut: pelan saat diam, kencang sesudah diketuk.
        val swayL = sin(t * twoPi / 3.1f) + tapEnergy * 2.6f * sin(t * 13f)
        val swayR = sin(t * twoPi / 3.1f + 0.9f) + tapEnergy * 2.6f * sin(t * 13f + 1.1f)

        val blink = blinkAmount(t)
        val eyeScale = 1f - 0.88f * blink

        // Pantulan saat diketuk (melebar lalu memanjang).
        val bt = t - lastTapTime
        val bounce = if (bt < 1.2f) 0.04f * exp(-bt * 7f) * cos(bt * 24f) else 0f

        world.reset()
        world.postScale(1f + bounce, 1f - bounce, 512f, 1024f)
        world.postScale(charScale, charScale)
        world.postTranslate(charLeft, charTop)

        for (l in layers) {
            val n = l.id
            layerMatrix.setTranslate(l.x, l.y)

            // Gerak lokal tiap layer.
            when (n) {
                1 -> layerMatrix.postSkew(swayL * 0.010f, 0f, 512f, 80f)          // rambut belakang
                6 -> layerMatrix.postRotate(-0.9f * breath, 350f, 470f)          // lengan kiri
                7 -> layerMatrix.postRotate(0.9f * breath, 690f, 480f)           // lengan kanan
                11 -> layerMatrix.postScale(1f, 1f + 0.4f * tapEnergy, 515f, 292f) // mulut makin terbuka
                13 -> layerMatrix.postScale(1f, eyeScale, 435f, 260f)            // mata kiri
                14 -> layerMatrix.postScale(1f, eyeScale, 566f, 228f)            // mata kanan
                15, 16 -> layerMatrix.postTranslate(0f, -7f * tapEnergy + 3f * blink) // alis
                17 -> layerMatrix.postSkew(swayL * 0.020f, 0f, 400f, 60f)        // rambut samping kiri
                18 -> layerMatrix.postSkew(swayR * 0.020f, 0f, 640f, 90f)        // rambut samping kanan
                19 -> layerMatrix.postSkew(swayL * 0.006f, 0f, 490f, 20f)        // poni
                20 -> layerMatrix.postRotate(swayR * 1.2f, 590f, 115f)           // kepang
                21 -> layerMatrix.postRotate(swayR * 3.5f, 625f, 150f)           // pita rambut
            }

            // Gerak kelompok: kepala atau badan.
            if (n == 1 || n >= 10) { // kepala
                layerMatrix.postRotate(tilt, 530f, 430f)
                layerMatrix.postTranslate(0f, headDy)
            } else {
                layerMatrix.postScale(1f - 0.004f * breath, 1f + 0.009f * breath, 512f, 1024f)
            }

            layerMatrix.postConcat(world)
            canvas.drawBitmap(l.bmp, layerMatrix, bmpPaint)
        }
    }

    private fun drawParticles(canvas: Canvas) {
        for (p in particles) {
            val k = p.age / p.life
            val alpha = ((1f - k) * 255f).toInt().coerceIn(0, 255)
            if (p.text != null) {
                floatStrokePaint.alpha = alpha
                floatTextPaint.color = p.color
                floatTextPaint.alpha = alpha
                canvas.drawText(p.text, p.x, p.y, floatStrokePaint)
                canvas.drawText(p.text, p.x, p.y, floatTextPaint)
            } else if (p.heart) {
                particlePaint.color = p.color
                particlePaint.alpha = alpha
                canvas.save()
                canvas.translate(p.x, p.y)
                canvas.rotate(p.spin * p.age * 40f)
                val s = p.size * (0.6f + 0.4f * min(1f, p.age * 6f))
                canvas.scale(s, s)
                canvas.drawPath(heartPath, particlePaint)
                canvas.restore()
            } else {
                coinPaint.alpha = alpha
                coinEdgePaint.alpha = alpha
                val r = p.size * 0.5f * abs(cos(p.age * 9f + p.spin)).coerceAtLeast(0.15f)
                canvas.drawOval(p.x - r, p.y - p.size * 0.5f, p.x + r, p.y + p.size * 0.5f, coinPaint)
                canvas.drawOval(p.x - r, p.y - p.size * 0.5f, p.x + r, p.y + p.size * 0.5f, coinEdgePaint)
            }
        }
        coinPaint.alpha = 255
        coinEdgePaint.alpha = 255
    }

    private fun drawHud(canvas: Canvas) {
        val r = hudRect.height() / 2f
        canvas.drawRoundRect(hudRect, r, r, panelPaint)

        val cx = hudRect.left + r
        val cy = hudRect.centerY()
        val cr = r * 0.62f
        canvas.drawCircle(cx, cy, cr, coinPaint)
        canvas.drawCircle(cx, cy, cr, coinEdgePaint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.rgb(160, 95, 0)
        canvas.drawText("C", cx, cy + textPaint.textSize * 0.36f, textPaint)

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.rgb(70, 50, 110)
        val tx = hudRect.left + r * 2f
        canvas.drawText(formatNumber(coins), tx, cy + textPaint.textSize * 0.1f, textPaint)
        canvas.drawText("+${formatNumber(perTap)} per ketuk", tx, cy + r * 0.72f, subTextPaint)

        subTextPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Ketukan: ${formatNumber(totalTaps)}", hudRect.right - r * 0.7f, cy + r * 0.72f, subTextPaint)
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawButton(canvas: Canvas) {
        val canBuy = coins >= upgradeCost
        val shift = if (shakeButton > 0f) sin(shakeButton * 40f) * width * 0.012f * shakeButton else 0f
        canvas.save()
        canvas.translate(shift, if (buttonPressed) buttonRect.height() * 0.04f else 0f)

        val r = buttonRect.height() * 0.32f
        buttonPaint.color = if (canBuy) Color.rgb(140, 92, 230) else Color.rgb(170, 160, 190)
        canvas.drawRoundRect(buttonRect, r, r, buttonPaint)
        if (buttonFlash > 0f) {
            buttonPaint.color = Color.argb((buttonFlash * 160).toInt(), 255, 255, 255)
            canvas.drawRoundRect(buttonRect, r, r, buttonPaint)
        }

        val cx = buttonRect.centerX()
        val h = buttonRect.height()
        canvas.drawText("UPGRADE KETUKAN  Lv.${level + 1}", cx, buttonRect.top + h * 0.43f, buttonTextPaint)
        val old = buttonTextPaint.textSize
        buttonTextPaint.textSize = old * 0.75f
        canvas.drawText(
            "Biaya ${formatNumber(upgradeCost)} koin  →  +${formatNumber(perTap + 1)} per ketuk",
            cx, buttonRect.top + h * 0.75f, buttonTextPaint
        )
        buttonTextPaint.textSize = old
        canvas.restore()
    }

    // ---------- Sentuhan ----------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val x = event.getX(i)
                val y = event.getY(i)
                if (buttonRect.contains(x, y)) {
                    buttonPressed = true
                } else if (y > hudRect.bottom) {
                    onCharacterTap(x, y)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (buttonPressed && buttonRect.contains(event.x, event.y)) {
                    performClick()
                    tryUpgrade()
                }
                buttonPressed = false
            }
            MotionEvent.ACTION_CANCEL -> buttonPressed = false
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun onCharacterTap(x: Float, y: Float) {
        val gain = perTap
        coins += gain
        totalTaps++
        tapEnergy = min(1f, tapEnergy + 0.35f)
        lastTapTime = (System.nanoTime() - startNanos) / 1e9f

        val u = width / 1080f
        particles.add(
            Particle(x, y - 40f * u, 0f, -260f * u, 0.9f, 0f, false, "+${formatNumber(gain)}",
                Color.rgb(255, 205, 50), 0f)
        )
        repeat(2) {
            particles.add(
                Particle(
                    x + (Random.nextFloat() - 0.5f) * 80f * u, y,
                    (Random.nextFloat() - 0.5f) * 260f * u, (-300f - Random.nextFloat() * 220f) * u,
                    1.1f + Random.nextFloat() * 0.5f, (48f + Random.nextFloat() * 36f) * u, true, null,
                    if (Random.nextBoolean()) Color.rgb(255, 82, 120) else Color.rgb(255, 130, 170),
                    (Random.nextFloat() - 0.5f)
                )
            )
        }
        particles.add(
            Particle(
                x, y, (Random.nextFloat() - 0.5f) * 500f * u, (-650f - Random.nextFloat() * 250f) * u,
                0.8f, 44f * u, false, null, 0, Random.nextFloat() * 3f
            )
        )
        while (particles.size > 120) particles.removeAt(0)
    }

    private fun tryUpgrade() {
        val cost = upgradeCost
        if (coins >= cost) {
            coins -= cost
            level++
            buttonFlash = 1f
            tapEnergy = 1f
            save()
        } else {
            shakeButton = 1f
        }
    }

    private fun formatNumber(n: Long): String = when {
        n < 1_000L -> n.toString()
        n < 1_000_000L -> String.format(Locale.US, "%.1fK", n / 1_000.0)
        n < 1_000_000_000L -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
        else -> String.format(Locale.US, "%.2fB", n / 1_000_000_000.0)
    }
}
