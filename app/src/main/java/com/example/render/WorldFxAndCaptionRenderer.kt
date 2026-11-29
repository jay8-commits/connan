package com.example.render

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.model.AnimationStyle
import com.example.model.CaptionPillStyle
import com.example.model.CaptionStylePreset
import com.example.model.WordTiming
import com.example.model.WorldFx
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

object WorldFxAndCaptionRenderer {

    fun drawWorldFx(
        canvas: Canvas,
        w: Float,
        h: Float,
        fx: WorldFx,
        style: AnimationStyle,
        sceneElapsedSec: Float,
        globalTimeSec: Float
    ) {
        val u = w / 1080f
        when (fx) {
            WorldFx.NONE -> Unit
            WorldFx.COIN_RAIN -> drawCoinRain(canvas, w, h, u, globalTimeSec)
            WorldFx.FIRE_SPARKS -> drawFireSparks(canvas, w, h, u, globalTimeSec)
            WorldFx.CHALKBOARD_DRAW -> drawChalkboardDiagram(canvas, w, h, u, style, sceneElapsedSec)
        }
    }

    fun drawStyleOverlay(
        canvas: Canvas,
        w: Float,
        h: Float,
        style: AnimationStyle,
        globalTimeSec: Float
    ) {
        val u = w / 1080f
        if (style == AnimationStyle.DARK_SUSPENSE) {
            // Procedural dark vignette
            val vigPaint = Paint().apply {
                shader = RadialGradient(
                    w * 0.5f, h * 0.45f, h * 0.62f,
                    intArrayOf(0x00000000, 0xCC050509.toInt()),
                    floatArrayOf(0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, vigPaint)

            // Animated film grain overlay
            val rng = Random((globalTimeSec * 24f).toInt())
            val grainPaint = Paint().apply { color = 0x1EFFFFFF }
            for (i in 0 until 140) {
                val gx = rng.nextFloat() * w
                val gy = rng.nextFloat() * h
                canvas.drawRect(gx, gy, gx + 3f * u, gy + 3f * u, grainPaint)
            }
        }
    }

    private val DANGER_KEYWORDS = setOf(
        "UBOS", "UTANG", "MALI", "DELIKADO", "TAKOT", "MULTO", "HIRAP", "SAYANG",
        "HINDI", "BAWAL", "LUGI", "GASTOS", "PROBLEMA", "KULANG", "BROKE", "TRAP",
        "LAGOT", "CRISIS", "DANGER", "STOP", "MASAKIT"
    )

    private val HIGHLIGHT_KEYWORDS = setOf(
        "SIKRETO", "LIBRE", "TAMA", "IPON", "YAMAN", "BAKIT",
        "LAKAS", "PERA", "GRABE", "SAHOD", "SWELDO",
        "NEGOSYO", "DISKARTE", "GOAL", "SOLUSYON", "TIP", "RULE", "PAANO"
    )

    private fun cleanToken(word: String): String = buildString {
        for (ch in word.uppercase()) {
            if (ch.isLetterOrDigit() || ch == '₱' || ch == '%') append(ch)
        }
    }

    private fun isDangerWord(word: String): Boolean = cleanToken(word) in DANGER_KEYWORDS

    private fun isEmphasizedWord(word: String): Boolean {
        val clean = cleanToken(word)
        if (clean.isEmpty()) return false
        if (word.contains("₱") || word.contains("%") || clean.any { it.isDigit() }) return true
        if (clean in HIGHLIGHT_KEYWORDS) return true
        return false
    }

    fun drawKaraokeCaptions(
        canvas: Canvas,
        w: Float,
        h: Float,
        style: AnimationStyle,
        wordTimings: List<WordTiming>,
        fallbackNarration: String,
        currentMs: Double,
        captionStyle: CaptionStylePreset = CaptionStylePreset.CLASSIC_DARK
    ) {
        val u = minOf(w, h) / 1080f
        val sanitizedTimings = KaraokeCaptionRenderer.sanitizeCaptionWordTimings(wordTimings)
        val words = if (sanitizedTimings.isNotEmpty()) {
            sanitizedTimings.map { it.copy(word = it.word.uppercase()) }
        } else {
            val raw = KaraokeCaptionRenderer.extractCleanCaptionTokens(fallbackNarration)
            raw.mapIndexed { idx, s -> WordTiming(s.uppercase(), idx * 350.0, (idx + 1) * 350.0) }
        }
        if (words.isEmpty()) return

        // Group words into 1–2 punchy uppercase words for crisp readability
        val activeWordIdx = words.indexOfFirst { currentMs >= it.startMs && currentMs <= it.endMs }
            .let { if (it == -1) words.indexOfLast { w -> currentMs >= w.startMs }.coerceAtLeast(0) else it }

        val chunkSize = 2
        val chunkIndex = activeWordIdx / chunkSize
        val startIdx = chunkIndex * chunkSize
        val endIdx = (startIdx + chunkSize).coerceAtMost(words.size)
        val visibleWords = words.subList(startIdx, endIdx)

        val measurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val layout = KaraokeCaptionRenderer.fitCaptionLayout(
            words = visibleWords,
            canvasWidthPx = w,
            canvasHeightPx = h,
            fontSizeScale = captionStyle.fontSizeScale,
            measureTextWidth = { text, fontPx ->
                measurePaint.textSize = fontPx
                measurePaint.measureText(text)
            }
        )
        if (layout.lines.isEmpty()) return

        val textSizePx = layout.fontSizePx
        val lineHeightPx = layout.lineHeightPx
        val captionCenterY = if (h > w) h * 0.78f else h * 0.84f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setStyle(Paint.Style.STROKE)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            textAlign = Paint.Align.LEFT
        }

        val totalBlockH = layout.lines.size * lineHeightPx
        val padH = 24f * u
        val padV = 12f * u
        val pillWidth = (layout.maxLineWidthPx + padH * 2f).coerceAtMost(w * 0.90f)
        val pillLeft = (w - pillWidth) * 0.5f
        val pillTop = captionCenterY - totalBlockH * 0.5f - padV
        val pillBottom = captionCenterY + totalBlockH * 0.5f + padV
        val pillRect = RectF(pillLeft, pillTop, pillLeft + pillWidth, pillBottom)

        if (captionStyle.pillStyle != CaptionPillStyle.NONE) {
            val useWhiteboardOverride = captionStyle == CaptionStylePreset.CLASSIC_DARK &&
                style == AnimationStyle.STICKMAN_WHITEBOARD
            val pillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (useWhiteboardOverride) 0xE6FAF6EE.toInt() else captionStyle.pillFillArgb
            }
            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (useWhiteboardOverride) 0x44111827 else captionStyle.pillBorderArgb
                setStyle(Paint.Style.STROKE)
                strokeWidth = if (captionStyle.pillStyle == CaptionPillStyle.ACCENT_BORDER) 3.5f * u else 2f * u
            }
            val radius = when (captionStyle.pillStyle) {
                CaptionPillStyle.SOLID_DARK -> 24f * u
                CaptionPillStyle.ACCENT_BORDER -> 20f * u
                else -> 18f * u
            }
            canvas.drawRoundRect(pillRect, radius, radius, pillFill)
            canvas.drawRoundRect(pillRect, radius, radius, pillBorder)
        }

        val spaceW = fillPaint.measureText(" ")
        var globalWordOffset = 0
        val firstBaselineY = captionCenterY - (totalBlockH * 0.5f) + textSizePx * 0.88f

        layout.lines.forEachIndexed { lineIdx, line ->
            val baselineY = firstBaselineY + lineIdx * lineHeightPx
            val wordWidths = line.words.map { fillPaint.measureText(it.word) }
            val totalLineW = wordWidths.sum() + spaceW * (line.words.size - 1).coerceAtLeast(0)
            var cursorX = (w - totalLineW) * 0.5f

            line.words.forEachIndexed { localIdx, wt ->
                val globalIdx = startIdx + globalWordOffset
                val isActive = globalIdx == activeWordIdx ||
                    (visibleWords.size == 1 && line.words.size > 1 && globalWordOffset == 0)
                val isDanger = isDangerWord(wt.word)
                val isKeyword = isEmphasizedWord(wt.word)

                val popScale = if (isActive) {
                    val elapsedSec = ((currentMs - wt.startMs) / 1000.0).toFloat().coerceAtLeast(0f)
                    val popFrac = (elapsedSec / 0.12f).coerceIn(0f, 1f)
                    1.15f - 0.15f * Easing.cubicBezier(0.16f, 1f, 0.3f, 1f, popFrac)
                } else 1.0f

                canvas.save()
                val wordW = wordWidths[localIdx]
                canvas.scale(popScale, popScale, cursorX + wordW * 0.5f, baselineY - textSizePx * 0.3f)

                val dropPaint = Paint(strokePaint).apply {
                    color = if (captionStyle.pillStyle == CaptionPillStyle.NONE) 0xCC000000.toInt() else 0xAA000000.toInt()
                    strokeWidth = maxOf(6f * u, textSizePx * 0.25f)
                }
                canvas.drawText(wt.word, cursorX, baselineY + 4f * u, dropPaint)

                val useWhiteboardText = captionStyle == CaptionStylePreset.CLASSIC_DARK &&
                    style == AnimationStyle.STICKMAN_WHITEBOARD
                strokePaint.color = if (useWhiteboardText) 0xFFFAF6EE.toInt() else captionStyle.strokeColorArgb
                strokePaint.strokeWidth = maxOf(
                    if (captionStyle.pillStyle == CaptionPillStyle.NONE) 7f * u else 5f * u,
                    textSizePx * 0.23f
                )
                fillPaint.color = when {
                    isDanger -> captionStyle.dangerColorArgb
                    isKeyword || isActive -> captionStyle.highlightColorArgb
                    useWhiteboardText -> 0xFF111827.toInt()
                    else -> captionStyle.textColorArgb
                }
                canvas.drawText(wt.word, cursorX, baselineY, strokePaint)
                canvas.drawText(wt.word, cursorX, baselineY, fillPaint)

                canvas.restore()
                cursorX += wordW + spaceW
                if (visibleWords.size > 1) {
                    globalWordOffset++
                }
            }
        }
    }

    private fun drawCoinRain(canvas: Canvas, w: Float, h: Float, u: Float, globalTimeSec: Float) {
        val coinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC300.toInt() }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB45309.toInt()
            setStyle(Paint.Style.STROKE)
            strokeWidth = 4f * u
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF92400E.toInt()
            textSize = 28f * u
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        for (i in 0 until 14) {
            val seedX = ((i * 197 + 60) % 960 + 60) * u
            val speed = 380f + (i % 4) * 90f
            val cy = ((globalTimeSec * speed + i * 180f) % (h + 160f)) - 80f
            val spinScaleX = abs(cos(globalTimeSec * 5f + i)).coerceIn(0.22f, 1f)
            val r = 28f * u
            canvas.save()
            canvas.scale(spinScaleX, 1f, seedX, cy)
            canvas.drawCircle(seedX, cy, r, coinPaint)
            canvas.drawCircle(seedX, cy, r, rimPaint)
            if (spinScaleX > 0.45f) {
                canvas.drawText("₱", seedX, cy + 10f * u, textPaint)
            }
            canvas.restore()
        }
    }

    private fun drawFireSparks(canvas: Canvas, w: Float, h: Float, u: Float, globalTimeSec: Float) {
        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 22) {
            val baseX = ((i * 149 + 80) % 920 + 80) * u
            val progress = ((globalTimeSec * (0.45f + (i % 3) * 0.2f) + i * 0.13f) % 1f)
            val cy = h * 0.85f - progress * h * 0.55f
            val cx = baseX + sin(globalTimeSec * 4f + i) * 35f * u
            val alpha = ((1f - progress) * 230).toInt().coerceIn(0, 255)
            glow.color = if (i % 2 == 0) Color.argb(alpha, 255, 110, 30) else Color.argb(alpha, 255, 215, 70)
            canvas.drawCircle(cx, cy, (14f - progress * 8f) * u, glow)
        }
    }

    private fun drawChalkboardDiagram(
        canvas: Canvas,
        w: Float,
        h: Float,
        u: Float,
        style: AnimationStyle,
        sceneElapsedSec: Float
    ) {
        val progress = (sceneElapsedSec / 1.4f).coerceIn(0f, 1f)
        val strokeColor = if (style == AnimationStyle.STICKMAN_WHITEBOARD) 0xFFD9383A.toInt() else 0xFFFFD166.toInt()

        // Chalkboard backing card if not whiteboard
        if (style != AnimationStyle.STICKMAN_WHITEBOARD) {
            val boardRect = RectF(w * 0.14f, h * 0.14f, w * 0.86f, h * 0.34f)
            canvas.drawRoundRect(boardRect, 20f * u, 20f * u, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDD14362B.toInt() })
            canvas.drawRoundRect(boardRect, 20f * u, 20f * u, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF8B5E3C.toInt()
                setStyle(Paint.Style.STROKE)
                strokeWidth = 10f * u
            })
        }

        // Progressive upward growth chart arrow via PathMeasure
        val fullPath = Path().apply {
            moveTo(w * 0.22f, h * 0.30f)
            lineTo(w * 0.38f, h * 0.25f)
            lineTo(w * 0.52f, h * 0.27f)
            lineTo(w * 0.74f, h * 0.18f)
            lineTo(w * 0.70f, h * 0.22f)
            moveTo(w * 0.74f, h * 0.18f)
            lineTo(w * 0.68f, h * 0.17f)
        }

        val partial = Path()
        val pm = PathMeasure(fullPath, false)
        var remaining = pm.length * progress
        do {
            val len = pm.length
            if (remaining <= len) {
                pm.getSegment(0f, remaining, partial, true)
                break
            } else {
                pm.getSegment(0f, len, partial, true)
                remaining -= len
            }
        } while (pm.nextContour())

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            setStyle(Paint.Style.STROKE)
            strokeWidth = 10f * u
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(partial, linePaint)
    }
}
