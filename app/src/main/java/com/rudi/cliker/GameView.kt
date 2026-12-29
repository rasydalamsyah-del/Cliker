package com.rudi.cliker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Seluruh game digambar di satu View:
 * - karakter dari rangkaian gambar gerakan di panggung 1800x1300 (lihat Character),
 * - penghitung koin di atas, tombol upgrade di bawah, dan efek hati/koin saat diketuk.
 */
class GameView(context: Context) : View(context) {

    private val character = Character(context).apply {
        preload(Character.IDLE)
        preload("p_melambai", 12)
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

    private var lastInteraction = 0f    // detik, ketukan terakhir
    private var lastIdleLine = 0f
    private var greeted = false
    private var nextIdleWave = 70f
    private var nextActivity = 14f
    private var activityTurn = 0
    private val anchor = FloatArray(2)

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

    private var stageScale = 1f   // panggung 1800x1300 ke layar
    private var stageX = 0f
    private var stageY = 0f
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

    private val bubbleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val bubbleEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(170, 130, 235); style = Paint.Style.STROKE
    }
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(80, 55, 130); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val bubbleRect = RectF()
    private val tail = Path()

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
        val areaBottom = buttonRect.top - hf * 0.015f
        val areaH = areaBottom - areaTop
        // Lebar 1300 di tengah panggung muat di layar, tinggi badan (sekitar 1170) muat di antara HUD dan tombol.
        stageScale = min(wf / 1300f, areaH * 0.9f / 1170f)
        stageX = wf / 2f - 900f * stageScale
        stageY = areaBottom - 1272f * stageScale

        val cx = wf / 2f
        val cy = stageY + 650f * stageScale
        glowPaint.shader = RadialGradient(
            cx, cy, 620f * stageScale,
            Color.argb(170, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP
        )

        textPaint.textSize = hudH * 0.42f
        subTextPaint.textSize = hudH * 0.24f
        buttonTextPaint.textSize = btnH * 0.26f
        floatTextPaint.textSize = wf * 0.06f
        floatStrokePaint.textSize = wf * 0.06f
        floatStrokePaint.strokeWidth = wf * 0.008f
        coinEdgePaint.strokeWidth = hudH * 0.04f
        bubbleText.textSize = wf * 0.05f
        bubbleEdge.strokeWidth = wf * 0.006f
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
        canvas.drawCircle(width / 2f, stageY + 650f * stageScale, 620f * stageScale, glowPaint)

        drawCharacter(canvas)
        drawParticles(canvas)
        drawSpeech(canvas)
        drawHud(canvas)
        drawButton(canvas)

        postInvalidateOnAnimation()
    }

    private fun update(t: Float, dt: Float) {
        character.update(t)
        updateChatter(t)
        buttonFlash = (buttonFlash - dt * 3f).coerceAtLeast(0f)
        shakeButton = (shakeButton - dt * 3f).coerceAtLeast(0f)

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

    /** Sapaan saat dibuka, celoteh saat lama tidak diketuk, dan kegiatan sendiri saat dibiarkan. */
    private fun updateChatter(t: Float) {
        if (!greeted && t > 0.5f) {
            greeted = true
            lastInteraction = t
            character.wave()
            character.say(if (totalTaps == 0L) "Halo! Ayo main bareng!" else "Halo, selamat datang lagi!", 2.6f)
            lastIdleLine = t
        }
        val idle = t - lastInteraction
        if (idle > 12f && t > nextActivity && character.isIdle && !character.isTalking) {
            startActivity()
            nextActivity = t + 30f + Random.nextFloat() * 15f
            lastIdleLine = t
            return
        }
        if (idle > 9f && t - lastIdleLine > 9f && character.canReact && !character.isTalking) {
            lastIdleLine = t
            if (coins >= upgradeCost) {
                character.setMood(Character.Mood.HAPPY, 2f)
                character.say("Koinnya cukup buat upgrade!")
            } else {
                val (line, mood) = IDLE_LINES[Random.nextInt(IDLE_LINES.size)]
                character.setMood(mood, 2f)
                character.say(line)
            }
        }
        if (t > nextIdleWave && idle > 5f && character.canReact && !character.isTalking) {
            nextIdleWave = t + 60f + Random.nextFloat() * 30f
            lastIdleLine = t
            character.wave()
            character.say("Halo~ masih di sini?", 2.4f)
        }
    }

    /** Kegiatan bergantian: jalan, duduk di kursi, lari, ganti baju di balik tirai, berpose. */
    private fun startActivity() {
        val turn = activityTurn++ % 6
        when (turn) {
            0 -> {
                character.play("w_kanan")
                character.say("Jalan-jalan dulu ah~", 2f)
            }
            1 -> {
                val seated = Character.SEATED.toMutableList().apply { shuffle() }.take(2)
                character.play("x_kekanan", "c_dorong", "c_putar", "c_duduk", seated[0], seated[1], "c_berdiri", "r_darikiri")
                character.say("Duduk dulu ah~", 2f)
            }
            2 -> {
                character.play("w_kiri")
                character.say("Ke sana sebentar~", 2f)
            }
            3 -> {
                character.play("x_kekiri", "t_jalan", "t_tongkat", "t_tirai", "t_masuk", "t_keluar", "r_darikanan")
                character.say("Aku ganti baju dulu ya~", 2.2f)
            }
            4 -> {
                character.play("w_lari")
                character.say("Lari sebentar!", 1.8f)
            }
            else -> {
                character.pose(Character.POSES[Random.nextInt(Character.POSES.size)])
                character.say(pick(BODY_LINES), 1.8f)
            }
        }
    }

    private fun drawCharacter(canvas: Canvas) {
        character.draw(canvas, stageScale, stageX, stageY)
    }

    private fun drawSpeech(canvas: Canvas) {
        val text = character.speech ?: return
        val a = character.speechAlpha()
        if (a <= 0f) return
        character.speechAnchor(anchor)
        anchor[0] = stageX + anchor[0] * stageScale
        anchor[1] = (stageY + anchor[1] * stageScale).coerceAtLeast(hudRect.bottom + width * 0.25f)
        val pad = bubbleText.textSize * 0.6f
        val tw = bubbleText.measureText(text)
        val bw = tw + pad * 2f
        val bh = bubbleText.textSize + pad * 1.6f
        val margin = width * 0.04f
        var left = anchor[0] - bw * 0.2f
        left = left.coerceIn(margin, width - margin - bw)
        var top = anchor[1] - bh - bh * 0.6f
        top = top.coerceAtLeast(hudRect.bottom + margin * 0.5f)
        val pop = 0.85f + 0.15f * a
        canvas.save()
        canvas.scale(pop, pop, anchor[0], anchor[1])
        bubbleFill.alpha = (a * 245).toInt()
        bubbleEdge.alpha = (a * 255).toInt()
        bubbleText.alpha = (a * 255).toInt()
        bubbleRect.set(left, top, left + bw, top + bh)
        val r = bh * 0.45f
        tail.reset()
        val tx = anchor[0].coerceIn(left + r, left + bw - r)
        tail.moveTo(tx - bh * 0.22f, top + bh - 2f)
        tail.lineTo(anchor[0], anchor[1])
        tail.lineTo(tx + bh * 0.22f, top + bh - 2f)
        tail.close()
        canvas.drawPath(tail, bubbleFill)
        canvas.drawRoundRect(bubbleRect, r, r, bubbleFill)
        canvas.drawRoundRect(bubbleRect, r, r, bubbleEdge)
        canvas.drawText(text, left + bw / 2f, top + bh / 2f + bubbleText.textSize * 0.36f, bubbleText)
        canvas.restore()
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
        val t = character.time
        lastInteraction = t

        // Titik ketukan dalam koordinat panggung untuk menentukan bagian tubuh.
        val area = character.areaAt((x - stageX) / stageScale, (y - stageY) / stageScale)
        val canTalk = !character.isTalking || t - lastLineTime > 1.2f
        when (area) {
            Character.Area.HEAD -> {
                character.pat()
                if (canTalk) speak(pick(PAT_LINES))
            }
            Character.Area.BODY -> {
                character.bounce()
                if (character.canReact && Random.nextFloat() < 0.12f) {
                    character.pose(Character.POSES[Random.nextInt(Character.POSES.size)])
                    speak(pick(BODY_LINES))
                } else if (!character.isTalking && Random.nextFloat() < 0.15f) {
                    character.setMood(Character.Mood.HAPPY, 1f)
                    speak(pick(BODY_LINES))
                }
            }
            Character.Area.NONE -> {}
        }

        val u = width / 1080f
        particles.add(
            Particle(x, y - 40f * u, 0f, -260f * u, 0.9f, 0f, false, "+${formatNumber(gain)}",
                Color.rgb(255, 205, 50), 0f)
        )
        repeat(if (area == Character.Area.NONE) 1 else 2) {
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

    private var lastLineTime = -10f

    private fun speak(line: String, duration: Float = 1.8f) {
        lastLineTime = character.time
        character.say(line, duration)
    }

    private fun pick(lines: Array<String>): String = lines[Random.nextInt(lines.size)]

    private fun tryUpgrade() {
        val cost = upgradeCost
        lastInteraction = character.time
        if (coins >= cost) {
            coins -= cost
            level++
            buttonFlash = 1f
            character.cheer()
            speak(pick(UPGRADE_LINES), 2f)
            save()
        } else {
            shakeButton = 1f
            character.setMood(Character.Mood.POUT, 1.6f)
            speak("Koinnya belum cukup...", 1.8f)
        }
    }

    private fun formatNumber(n: Long): String = when {
        n < 1_000L -> n.toString()
        n < 1_000_000L -> String.format(Locale.US, "%.1fK", n / 1_000.0)
        n < 1_000_000_000L -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
        else -> String.format(Locale.US, "%.2fB", n / 1_000_000_000.0)
    }

    companion object {
        private val PAT_LINES = arrayOf("Hehe~", "M-malu ah...", "Elus lagi dong~")
        private val BODY_LINES = arrayOf("Makasih!", "Hihi, lagi!", "Semangat!")
        private val UPGRADE_LINES = arrayOf("Yay! Makin kuat!", "Asyik, upgrade!")
        private val IDLE_LINES = listOf(
            "Ketuk aku dong~" to Character.Mood.HAPPY,
            "Ayo kumpulkan koin!" to Character.Mood.HAPPY,
            "Bosen nih..." to Character.Mood.POUT,
            "Halo? Masih di sana?" to Character.Mood.SURPRISED,
        )
    }
}
