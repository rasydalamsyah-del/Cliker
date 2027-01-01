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
import kotlin.math.sin
import kotlin.random.Random

/**
 * Seluruh game digambar di satu View:
 * - karakter dari rangkaian gambar gerakan di panggung 1800x1300 (lihat Character),
 * - koin di atas, tiga tombol di bawah (upgrade ketukan, toko, skill),
 * - layar toko dan skill sebagai panel di atas panggung, serta efek hati dan koin saat diketuk.
 */
class GameView(context: Context) : View(context) {

    private val character = Character(context).apply {
        preload(Character.IDLE)
        preload("p_melambai", 12)
    }

    // ---------- Data game ----------

    private val progress = Progress(context.getSharedPreferences("cliker", Context.MODE_PRIVATE))
    private val coins: Long get() = progress.coins
    private var offlineGain = progress.offlineEarnings(System.currentTimeMillis()).also { progress.coins += it }

    fun save() = progress.save(System.currentTimeMillis())

    // ---------- Waktu ----------

    private val startNanos = System.nanoTime()
    private var lastNanos = startNanos
    private var lastSave = 0f

    private var lastInteraction = 0f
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
    private val tapBtn = RectF()
    private val shopBtn = RectF()
    private val skillBtn = RectF()
    private var pressed = 0          // 1 ketukan, 2 toko, 3 skill
    private var buttonFlash = 0f
    private var shakeButton = 0f

    private enum class Panel { NONE, SHOP, SKILL }
    private var panel = Panel.NONE
    private val panelRect = RectF()
    private val closeRect = RectF()
    private val rowRects = ArrayList<RectF>()
    private val rowBtnRects = ArrayList<RectF>()
    private var rowFlash = -1
    private var scrollY = 0f
    private var maxScroll = 0f
    private var dragY = 0f
    private var dragMoved = 0f
    private var dragging = false
    private var listTop = 0f
    private var rowFlashT = 0f

    private val bgPaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255) }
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

    private val dimPaint = Paint().apply { color = Color.argb(110, 40, 20, 70) }
    private val sheetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(248, 255, 255, 255) }
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(70, 50, 110); typeface = Typeface.DEFAULT_BOLD
    }
    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(70, 50, 110); typeface = Typeface.DEFAULT_BOLD
    }
    private val descPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 100, 160) }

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

        val btnH = hf * 0.1f
        val bTop = hf - btnH - hf * 0.035f
        val gap = wf * 0.025f
        val inner = wf - margin * 2f - gap * 2f
        tapBtn.set(margin, bTop, margin + inner * 0.5f, bTop + btnH)
        shopBtn.set(tapBtn.right + gap, bTop, tapBtn.right + gap + inner * 0.25f, bTop + btnH)
        skillBtn.set(shopBtn.right + gap, bTop, wf - margin, bTop + btnH)

        val areaTop = hudRect.bottom + hf * 0.01f
        val areaBottom = bTop - hf * 0.015f
        val areaH = areaBottom - areaTop
        // Lebar 1300 di tengah panggung muat di layar, tinggi badan (sekitar 1170) muat di antara HUD dan tombol.
        stageScale = min(wf / 1300f, areaH * 0.9f / 1170f)
        stageX = wf / 2f - 900f * stageScale
        stageY = areaBottom - 1272f * stageScale

        glowPaint.shader = RadialGradient(
            wf / 2f, stageY + 650f * stageScale, 620f * stageScale,
            Color.argb(170, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP
        )

        panelRect.set(margin * 0.6f, hudRect.bottom + hf * 0.02f, wf - margin * 0.6f, bTop - hf * 0.02f)
        val cs = hf * 0.05f
        closeRect.set(panelRect.right - cs * 1.3f, panelRect.top + cs * 0.3f, panelRect.right - cs * 0.3f, panelRect.top + cs * 1.3f)

        textPaint.textSize = hudH * 0.42f
        subTextPaint.textSize = hudH * 0.24f
        buttonTextPaint.textSize = btnH * 0.24f
        floatTextPaint.textSize = wf * 0.06f
        floatStrokePaint.textSize = wf * 0.06f
        floatStrokePaint.strokeWidth = wf * 0.008f
        coinEdgePaint.strokeWidth = hudH * 0.04f
        bubbleText.textSize = wf * 0.05f
        bubbleEdge.strokeWidth = wf * 0.006f
        titlePaint.textSize = wf * 0.065f
        namePaint.textSize = wf * 0.045f
        descPaint.textSize = wf * 0.032f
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

        character.chairShown = progress.owns("kursi")
        character.draw(canvas, stageScale, stageX, stageY)
        drawParticles(canvas)
        drawSpeech(canvas)
        drawHud(canvas)
        drawButtons(canvas)
        if (panel != Panel.NONE) drawPanel(canvas, t)

        postInvalidateOnAnimation()
    }

    private fun update(t: Float, dt: Float) {
        character.update(t)
        progress.addPassive(dt.toDouble())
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
            character.wave(arrayOf(Character.Mood.NONE, Character.Mood.HAPPY, Character.Mood.SHY).random())
            character.setMood(Character.Mood.HAPPY, 1f)
            val line = when {
                offlineGain > 0 -> "Aku dapat ${formatNumber(offlineGain)} koin waktu kamu pergi!"
                progress.totalTaps == 0L -> "Halo! Ayo main bareng!"
                else -> "Halo, selamat datang lagi!"
            }
            character.say(line, 3f)
            lastIdleLine = t
        }
        if (panel != Panel.NONE) return
        val idle = t - lastInteraction
        if (idle > 12f && t > nextActivity && character.isIdle && !character.isTalking) {
            startActivity()
            nextActivity = t + 30f + Random.nextFloat() * 15f
            lastIdleLine = t
            return
        }
        if (idle > 9f && t - lastIdleLine > 9f && character.canReact && !character.isTalking) {
            lastIdleLine = t
            if (coins >= progress.tapUpgradeCost) {
                character.setMood(Character.Mood.LAUGH, 1f)
                character.say("Koinnya cukup buat upgrade!")
            } else if (!progress.owns("kursi") && coins >= 150) {
                character.setMood(Character.Mood.SHY, 1.2f)
                character.say("Belikan aku kursi dong~")
            } else {
                val (line, mood) = IDLE_LINES[Random.nextInt(IDLE_LINES.size)]
                // ngantuk dan sedih punya gerakan seluruh badan dari video Gemini
                val body = when (mood) { Character.Mood.SLEEPY -> "p_ngantuk"; Character.Mood.SAD -> "p_sedih"; else -> null }
                if (body == null || !character.pose(body)) character.setMood(mood, 1.2f)
                character.say(line)
            }
        }
        if (t > nextIdleWave && idle > 5f && character.canReact && !character.isTalking) {
            nextIdleWave = t + 60f + Random.nextFloat() * 30f
            lastIdleLine = t
            character.wave(arrayOf(Character.Mood.NONE, Character.Mood.HAPPY, Character.Mood.SHY).random())
            character.say("Halo~ masih di sini?", 2.4f)
        }
    }

    // ---------- Kegiatan ----------

    // Gerakan tirai sedang dibuat dari video Gemini.
    // Selama gambarnya belum ada, dia berpose atau berekspresi saja.
    private fun playOr(vararg ids: String) {
        if (!character.play(*ids) && !character.randomPose()) character.setMood(Character.Mood.HAPPY, 1.2f)
    }

    // Kursi sudah ada di kiri kamar: dia jalan ke kursi, duduk, berpose, berdiri, keluar ke kiri, lalu kembali ke tengah.
    private fun chairScene(vararg seated: String) {
        character.chairHiddenUntil = null
        playOr("w_kekursi", "c_duduk", *seated, "c_berdiri", "w_kembali")
    }

    // Saat kursi baru dibeli: dia keluar ke kanan, masuk lagi mendorong kursi ke kiri kamar, memutarnya, lalu mencobanya.
    private fun chairArrives() {
        character.chairHiddenUntil = "c_putar"
        playOr("w_keluar", "c_dorong", "c_putar", "c_duduk", "c_silang", "c_lambai", "c_berdiri", "w_kembali")
    }

    private fun curtainScene() {
        playOr("x_kekiri", "t_jalan", "t_tongkat", "t_tirai", "t_masuk", "t_keluar", "r_darikanan")
    }

    /** Kegiatan bergantian. Kursi, lari, dan tirai hanya muncul kalau barangnya sudah dibeli. */
    private fun startActivity() {
        val list = ArrayList<Int>()
        if (character.has("w_kanan")) list.add(0)
        if (character.has("w_kiri")) list.add(2)
        list.add(5)
        if (character.has("p_kesamping") && character.has("p_kedepan")) list.add(6)
        if (progress.owns("kursi") && character.has("c_duduk")) list.add(1)
        if (progress.owns("tirai") && character.has("t_jalan")) list.add(3)
        if (progress.owns("sepatu") && character.has("w_lari")) list.add(4)
        list.sort()
        val turn = list[activityTurn++ % list.size]
        when (turn) {
            0 -> { playOr("w_kanan"); character.say("Jalan-jalan dulu ah~", 2f) }
            1 -> {
                val pool = Character.SEATED.toMutableList()
                if (progress.level("baca") == 0) pool.remove("c_baca")
                pool.shuffle()
                chairScene(pool[0], pool[1])
                character.say("Duduk dulu ah~", 2f)
            }
            2 -> { playOr("w_kiri"); character.say("Ke sana sebentar~", 2f) }
            3 -> { curtainScene(); character.say("Aku ganti baju dulu ya~", 2.2f) }
            4 -> { playOr("w_lari"); character.say("Lari sebentar!", 1.8f) }
            6 -> { character.play("p_kesamping", "p_kedepan"); character.say("Ada apa di sana ya?", 2f) }
            else -> {
                if (!character.randomPose()) character.setMood(Character.Mood.HAPPY, 1.2f)
                character.say(pick(BODY_LINES), 1.8f)
            }
        }
    }

    // ---------- Gambar: gelembung, partikel, HUD, tombol ----------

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
        val left = (anchor[0] - bw * 0.2f).coerceIn(margin, (width - margin - bw).coerceAtLeast(margin))
        val top = (anchor[1] - bh - bh * 0.6f).coerceAtLeast(hudRect.bottom + margin * 0.5f)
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
        canvas.drawRoundRect(hudRect, r, r, hudPaint)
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
        canvas.drawText("+${formatNumber(progress.perTap)} per ketuk", tx, cy + r * 0.72f, subTextPaint)

        subTextPaint.textAlign = Paint.Align.RIGHT
        val right = if (progress.perSecond > 0) "+${formatNumber(progress.perSecond)} per detik"
        else "Ketukan: ${formatNumber(progress.totalTaps)}"
        canvas.drawText(right, hudRect.right - r * 0.7f, cy + r * 0.72f, subTextPaint)
        subTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawButtons(canvas: Canvas) {
        val canBuy = coins >= progress.tapUpgradeCost
        val shift = if (shakeButton > 0f) sin(shakeButton * 40f) * width * 0.012f * shakeButton else 0f
        canvas.save()
        canvas.translate(shift, if (pressed == 1) tapBtn.height() * 0.04f else 0f)
        val r = tapBtn.height() * 0.3f
        buttonPaint.color = if (canBuy) Color.rgb(140, 92, 230) else Color.rgb(170, 160, 190)
        canvas.drawRoundRect(tapBtn, r, r, buttonPaint)
        if (buttonFlash > 0f) {
            buttonPaint.color = Color.argb((buttonFlash * 160).toInt(), 255, 255, 255)
            canvas.drawRoundRect(tapBtn, r, r, buttonPaint)
        }
        val h = tapBtn.height()
        canvas.drawText("KETUKAN Lv.${progress.tapLevel + 1}", tapBtn.centerX(), tapBtn.top + h * 0.45f, buttonTextPaint)
        val old = buttonTextPaint.textSize
        buttonTextPaint.textSize = old * 0.78f
        canvas.drawText("${formatNumber(progress.tapUpgradeCost)} koin", tapBtn.centerX(), tapBtn.top + h * 0.76f, buttonTextPaint)
        buttonTextPaint.textSize = old
        canvas.restore()

        drawSmallButton(canvas, shopBtn, "TOKO", Color.rgb(236, 120, 160), pressed == 2, shopHasNew())
        drawSmallButton(canvas, skillBtn, "SKILL", Color.rgb(90, 160, 220), pressed == 3, skillHasNew())
    }

    private fun drawSmallButton(canvas: Canvas, rect: RectF, label: String, color: Int, down: Boolean, dot: Boolean) {
        canvas.save()
        canvas.translate(0f, if (down) rect.height() * 0.04f else 0f)
        val r = rect.height() * 0.3f
        buttonPaint.color = color
        canvas.drawRoundRect(rect, r, r, buttonPaint)
        canvas.drawText(label, rect.centerX(), rect.centerY() + buttonTextPaint.textSize * 0.36f, buttonTextPaint)
        if (dot) {
            buttonPaint.color = Color.rgb(255, 220, 60)
            canvas.drawCircle(rect.right - r * 0.6f, rect.top + r * 0.6f, r * 0.32f, buttonPaint)
        }
        canvas.restore()
    }

    private fun shopHasNew() = Progress.ITEMS.any { it.ready && !progress.owns(it.id) && coins >= it.price }
    private fun skillHasNew() = Progress.SKILLS.any {
        !progress.skillLocked(it) && progress.level(it.id) < it.maxLevel && coins >= it.cost(progress.level(it.id))
    }

    // ---------- Panel toko dan skill ----------

    private class Row(val name: String, val desc: String, val button: String, val state: Int) // 0 bisa beli, 1 kurang koin, 2 terkunci atau segera, 3 sudah punya

    private fun rows(): List<Row> = if (panel == Panel.SHOP) {
        Progress.ITEMS.map {
            when {
                !it.ready -> Row(it.name, it.desc, "Segera", 2)
                progress.owns(it.id) -> Row(it.name, it.desc, "Dimiliki", 3)
                else -> Row(it.name, it.desc, formatNumber(it.price), if (coins >= it.price) 0 else 1)
            }
        }
    } else {
        Progress.SKILLS.map {
            val lv = progress.level(it.id)
            val name = "${it.name}  Lv.$lv"
            val need = Progress.ITEMS.firstOrNull { i -> i.id == it.needs }?.name ?: ""
            when {
                !it.ready -> Row(name, it.desc, "Segera", 2)
                progress.skillLocked(it) -> Row(name, "Perlu $need dulu", "Terkunci", 2)
                lv >= it.maxLevel -> Row(name, it.desc, "Maks", 3)
                else -> { val c = it.cost(lv); Row(name, it.desc, formatNumber(c), if (coins >= c) 0 else 1) }
            }
        }
    }

    private fun drawPanel(canvas: Canvas, t: Float) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
        val pr = width * 0.05f
        canvas.drawRoundRect(panelRect, pr, pr, sheetPaint)
        val pad = width * 0.045f
        titlePaint.textAlign = Paint.Align.LEFT
        canvas.drawText(if (panel == Panel.SHOP) "Toko" else "Skill", panelRect.left + pad, panelRect.top + pad + titlePaint.textSize * 0.8f, titlePaint)
        // tombol tutup
        buttonPaint.color = Color.rgb(200, 190, 225)
        canvas.drawCircle(closeRect.centerX(), closeRect.centerY(), closeRect.width() / 2f, buttonPaint)
        canvas.drawText("X", closeRect.centerX(), closeRect.centerY() + buttonTextPaint.textSize * 0.36f, buttonTextPaint)

        val list = rows()
        listTop = panelRect.top + pad * 1.6f + titlePaint.textSize
        val listBottom = panelRect.bottom - pad * 0.6f
        val rowGap = width * 0.02f
        val rowH = height * 0.085f
        maxScroll = (list.size * (rowH + rowGap) - (listBottom - listTop)).coerceAtLeast(0f)
        scrollY = scrollY.coerceIn(0f, maxScroll)
        canvas.save()
        canvas.clipRect(panelRect.left, listTop, panelRect.right, listBottom)
        rowRects.clear(); rowBtnRects.clear()
        for ((i, row) in list.withIndex()) {
            val y = listTop + i * (rowH + rowGap) - scrollY
            val rr = RectF(panelRect.left + pad * 0.6f, y, panelRect.right - pad * 0.6f, y + rowH)
            rowPaint.color = if (row.state == 3) Color.rgb(232, 246, 236) else Color.rgb(244, 240, 252)
            canvas.drawRoundRect(rr, rowH * 0.25f, rowH * 0.25f, rowPaint)
            val bw = rr.width() * 0.28f
            val br = RectF(rr.right - bw - rowH * 0.15f, rr.top + rowH * 0.18f, rr.right - rowH * 0.15f, rr.bottom - rowH * 0.18f)
            rowRects.add(rr); rowBtnRects.add(br)
            namePaint.textSize = width * 0.042f
            namePaint.alpha = if (row.state == 2) 140 else 255
            descPaint.alpha = if (row.state == 2) 140 else 255
            val tx = rr.left + rowH * 0.25f
            val maxW = br.left - tx - rowH * 0.15f
            canvas.drawText(fit(row.name, namePaint, maxW), tx, rr.top + rowH * 0.42f, namePaint)
            canvas.drawText(fit(row.desc, descPaint, maxW), tx, rr.top + rowH * 0.75f, descPaint)
            buttonPaint.color = when (row.state) {
                0 -> Color.rgb(140, 92, 230)
                1 -> Color.rgb(180, 170, 200)
                2 -> Color.rgb(205, 200, 215)
                else -> Color.rgb(110, 190, 130)
            }
            canvas.drawRoundRect(br, br.height() * 0.4f, br.height() * 0.4f, buttonPaint)
            if (i == rowFlash && t - rowFlashT < 0.4f) {
                buttonPaint.color = Color.argb(((0.4f - (t - rowFlashT)) / 0.4f * 180).toInt(), 255, 255, 255)
                canvas.drawRoundRect(br, br.height() * 0.4f, br.height() * 0.4f, buttonPaint)
            }
            val old = buttonTextPaint.textSize
            buttonTextPaint.textSize = width * 0.036f
            canvas.drawText(row.button, br.centerX(), br.centerY() + buttonTextPaint.textSize * 0.36f, buttonTextPaint)
            buttonTextPaint.textSize = old
        }
        canvas.restore()
        if (maxScroll > 0f) {
            // garis kecil di kanan sebagai tanda daftar bisa digeser
            val trackH = listBottom - listTop
            val barH = trackH * trackH / (trackH + maxScroll)
            val barY = listTop + (trackH - barH) * (scrollY / maxScroll)
            buttonPaint.color = Color.rgb(200, 190, 225)
            canvas.drawRoundRect(panelRect.right - pad * 0.45f, barY, panelRect.right - pad * 0.25f, barY + barH, pad, pad, buttonPaint)
        }
    }

    private fun fit(text: String, paint: Paint, maxW: Float): String {
        if (paint.measureText(text) <= maxW) return text
        var s = text
        while (s.length > 1 && paint.measureText("$s...") > maxW) s = s.dropLast(1)
        return "$s..."
    }

    private fun onPanelTap(x: Float, y: Float) {
        if (closeRect.contains(x, y) || !panelRect.contains(x, y)) {
            panel = Panel.NONE
            return
        }
        if (y < listTop || y > panelRect.bottom - width * 0.03f) return
        val i = rowBtnRects.indexOfFirst { it.contains(x, y) }.takeIf { it >= 0 }
            ?: rowRects.indexOfFirst { it.contains(x, y) }.takeIf { it >= 0 } ?: return
        rowFlash = i; rowFlashT = character.time
        lastInteraction = character.time
        if (panel == Panel.SHOP) buyItem(Progress.ITEMS[i]) else buySkill(Progress.SKILLS[i])
    }

    private fun buyItem(item: Item) {
        if (!item.ready) { character.setMood(Character.Mood.CONFUSED, 1f); speak("Itu belum ada, tunggu ya~"); return }
        if (progress.owns(item.id)) { speak("Aku sudah punya ${item.name.lowercase(Locale.ROOT)}~"); return }
        if (!progress.buyItem(item)) { notEnough(); return }
        save()
        panel = Panel.NONE
        when (item.id) {
            "kursi" -> { chairArrives(); speak("Yay, kursi baru! Makasih!", 2.4f) }
            "sepatu" -> { playOr("w_lari"); speak("Sepatu baru! Ayo lari!", 2.2f) }
            "tirai" -> { curtainScene(); speak("Tirai baru! Aku ganti baju ya~", 2.4f) }
        }
        nextActivity = character.time + 40f
    }

    private fun buySkill(s: Skill) {
        if (!s.ready) { character.setMood(Character.Mood.CONFUSED, 1f); speak("Itu belum bisa dilatih~"); return }
        if (progress.skillLocked(s)) {
            val need = Progress.ITEMS.firstOrNull { it.id == s.needs }?.name ?: "barangnya"
            speak("Aku perlu ${need.lowercase(Locale.ROOT)} dulu~"); return
        }
        if (!progress.buySkill(s)) {
            if (progress.level(s.id) >= s.maxLevel) speak("Sudah paling tinggi!") else notEnough()
            return
        }
        save()
        panel = Panel.NONE
        val lv = progress.level(s.id)
        when (s.id) {
            "baca" -> { chairScene("c_baca", "c_baca"); speak("Membaca Lv.$lv! Makin pintar~", 2.4f) }
            "lari" -> { playOr("w_lari"); speak("Lari pagi Lv.$lv!", 2f) }
            "gaya" -> {
                if (lv == 1 || lv % 3 == 0) curtainScene() else character.pose("p_condong")
                speak("Gaya Lv.$lv! Cantik kan?", 2.2f)
            }
        }
        nextActivity = character.time + 40f
    }

    private fun notEnough() {
        character.setMood(if (Random.nextBoolean()) Character.Mood.POUT else Character.Mood.SAD, 1.2f)
        speak("Koinnya belum cukup...", 1.8f)
    }

    // ---------- Sentuhan ----------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val x = event.getX(i)
                val y = event.getY(i)
                when {
                    panel != Panel.NONE -> {
                        // ketukan di panel diputuskan saat jari diangkat, supaya daftar bisa digeser
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            dragging = true; dragY = y; dragMoved = 0f
                        }
                    }
                    tapBtn.contains(x, y) -> pressed = 1
                    shopBtn.contains(x, y) -> pressed = 2
                    skillBtn.contains(x, y) -> pressed = 3
                    y > hudRect.bottom && y < tapBtn.top -> onCharacterTap(x, y)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    val dy = event.y - dragY
                    dragY = event.y
                    dragMoved += abs(dy)
                    scrollY = (scrollY - dy).coerceIn(0f, maxScroll)
                }
            }
            MotionEvent.ACTION_UP -> {
                val x = event.x; val y = event.y
                if (dragging) {
                    dragging = false
                    if (dragMoved < width * 0.02f) onPanelTap(x, y)
                }
                when (pressed) {
                    1 -> if (tapBtn.contains(x, y)) { performClick(); tryUpgrade() }
                    2 -> if (shopBtn.contains(x, y)) { performClick(); panel = Panel.SHOP; scrollY = 0f }
                    3 -> if (skillBtn.contains(x, y)) { performClick(); panel = Panel.SKILL; scrollY = 0f }
                }
                pressed = 0
            }
            MotionEvent.ACTION_CANCEL -> { pressed = 0; dragging = false }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun onCharacterTap(x: Float, y: Float) {
        val crit = Random.nextFloat() < progress.critChance
        val gain = progress.perTap * if (crit) 5 else 1
        progress.coins += gain
        progress.totalTaps++
        val t = character.time
        lastInteraction = t

        val area = character.areaAt((x - stageX) / stageScale, (y - stageY) / stageScale)
        val canTalk = !character.isTalking || t - lastLineTime > 1.2f
        recentTaps.addLast(t)
        while (recentTaps.isNotEmpty() && t - recentTaps.first() > 2f) recentTaps.removeFirst()
        if (crit && character.canReact) {
            character.setMood(Character.Mood.SURPRISED, 0.8f)
            if (canTalk) speak("Wah, bintang!", 1.4f)
        } else if (recentTaps.size >= 12 && t - lastAngry > 15f && character.canReact) {
            lastAngry = t
            character.setMood(Character.Mood.ANGRY, 1f)
            speak("Pelan-pelan dong!", 1.8f)
        } else when (area) {
            Character.Area.HEAD -> {
                character.pat()
                if (canTalk) speak(pick(PAT_LINES))
            }
            Character.Area.BODY -> {
                character.bounce()
                if (character.canReact && Random.nextFloat() < 0.12f) {
                    character.randomPose()
                    speak(pick(BODY_LINES))
                } else if (!character.isTalking && Random.nextFloat() < 0.15f) {
                    character.setMood(if (Random.nextBoolean()) Character.Mood.HAPPY else Character.Mood.LAUGH, 1f)
                    speak(pick(BODY_LINES))
                }
            }
            Character.Area.NONE -> {}
        }

        val u = width / 1080f
        particles.add(
            Particle(x, y - 40f * u, 0f, -260f * u, if (crit) 1.2f else 0.9f, 0f, false,
                if (crit) "★ +${formatNumber(gain)}" else "+${formatNumber(gain)}",
                if (crit) Color.rgb(255, 120, 200) else Color.rgb(255, 205, 50), 0f)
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
    private val recentTaps = ArrayDeque<Float>()
    private var lastAngry = -100f

    private fun speak(line: String, duration: Float = 1.8f) {
        lastLineTime = character.time
        character.say(line, duration)
    }

    private fun pick(lines: Array<String>): String = lines[Random.nextInt(lines.size)]

    private fun tryUpgrade() {
        lastInteraction = character.time
        if (progress.buyTapUpgrade()) {
            buttonFlash = 1f
            character.cheer()
            speak(pick(UPGRADE_LINES), 2f)
            save()
        } else {
            shakeButton = 1f
            notEnough()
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
            "Ayo kumpulkan koin!" to Character.Mood.LAUGH,
            "Bosen nih..." to Character.Mood.POUT,
            "Ngantuk..." to Character.Mood.SLEEPY,
            "Halo? Masih di sana?" to Character.Mood.CONFUSED,
            "Cek toko yuk~" to Character.Mood.HAPPY,
        )
    }
}
