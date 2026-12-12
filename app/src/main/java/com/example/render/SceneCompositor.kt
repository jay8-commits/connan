package com.example.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import com.example.model.AnimationStyle
import com.example.model.CaptionStylePreset
import com.example.model.ProductionMode
import com.example.model.TimelineScene

object SceneCompositor {

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun shouldDrawBurnedInCaptions(
        burnCaptionsEnabled: Boolean,
        scenes: List<TimelineScene>
    ): Boolean = burnCaptionsEnabled && scenes.isNotEmpty()

    @Suppress("UNUSED_PARAMETER")
    fun drawFrame(
        canvas: Canvas,
        width: Float,
        height: Float,
        scenes: List<TimelineScene>,
        style: AnimationStyle = AnimationStyle.ATMOSPHERIC_2D_STORY,
        currentMs: Double,
        fallbackBackdropCache: MutableMap<Int, Bitmap>? = null,
        productionMode: ProductionMode = ProductionMode.FULL_AI_STORY,
        customSprites: Map<com.example.model.ActorRole, Bitmap> = emptyMap(),
        externalClipFrameProvider: ((sceneIndex: Int, localTimeMs: Double) -> Bitmap?)? = null,
        captionStyle: CaptionStylePreset = CaptionStylePreset.CLASSIC_DARK,
        burnCaptionsEnabled: Boolean = true
    ) {
        if (scenes.isEmpty()) {
            canvas.drawColor(Color.parseColor("#07080B"))
            return
        }

        val activeIndex = scenes.indexOfFirst { currentMs >= it.startMs && currentMs < it.endMs }
            .let { if (it == -1) (scenes.size - 1) else it }
        val active = scenes[activeIndex]

        val sceneElapsedMs = (currentMs - active.startMs).coerceAtLeast(0.0)
        val sceneProgress = (sceneElapsedMs / active.durationMs).toFloat().coerceIn(0f, 1f)

        // Base Obsidian canvas
        canvas.drawColor(0xFF07080B.toInt())

        val mediaBitmap = externalClipFrameProvider?.invoke(activeIndex, sceneElapsedMs)
            ?: active.backdropBitmap

        if (mediaBitmap != null && !mediaBitmap.isRecycled) {
            val zoomScale = 1.0f + 0.045f * sceneProgress
            canvas.save()
            canvas.scale(zoomScale, zoomScale, width * 0.5f, height * 0.5f)
            val src = Rect(0, 0, mediaBitmap.width, mediaBitmap.height)
            val dst = Rect(0, 0, width.toInt(), height.toInt())
            canvas.drawBitmap(mediaBitmap, src, dst, bitmapPaint)
            canvas.restore()

            // Subtle contrast scrims for burned-in caption legibility over user videos/photos
            val topScrim = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, 0f, height * 0.22f,
                    intArrayOf(0x8807080B.toInt(), 0x0007080B),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            val bottomScrim = Paint().apply {
                shader = LinearGradient(
                    0f, height * 0.62f, 0f, height,
                    intArrayOf(0x0007080B, 0xCC07080B.toInt()),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width, height * 0.22f, topScrim)
            canvas.drawRect(0f, height * 0.62f, width, height, bottomScrim)
        } else {
            // Subtle Obsidian & Champagne Gold ambient backdrop when a scene has no uploaded media
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    width * 0.5f,
                    height * 0.42f,
                    width.coerceAtLeast(height) * 0.65f,
                    intArrayOf(0x28E6B14A, 0x1011141C, 0xFF07080B.toInt()),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width, height, glowPaint)
        }

        if (burnCaptionsEnabled) {
            WorldFxAndCaptionRenderer.drawKaraokeCaptions(
                canvas = canvas,
                w = width,
                h = height,
                style = style,
                wordTimings = active.wordTimings,
                fallbackNarration = active.scene.tagalogNarration,
                currentMs = currentMs,
                captionStyle = captionStyle
            )
        }
    }
}
