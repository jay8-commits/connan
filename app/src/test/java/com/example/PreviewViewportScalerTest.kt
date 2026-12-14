package com.example

import com.example.ui.screens.PreviewViewportScaler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewViewportScalerTest {

    @Test
    fun targetDimensionsAndFitScale_match16x9And9x16() {
        assertEquals(1920f, PreviewViewportScaler.targetWidth(isVertical9x16 = false), 0.001f)
        assertEquals(1080f, PreviewViewportScaler.targetHeight(isVertical9x16 = false), 0.001f)

        assertEquals(1080f, PreviewViewportScaler.targetWidth(isVertical9x16 = true), 0.001f)
        assertEquals(1920f, PreviewViewportScaler.targetHeight(isVertical9x16 = true), 0.001f)

        // 16:9 container (960x540 px) -> 0.5 fit scale
        assertEquals(
            0.5f,
            PreviewViewportScaler.computeFitScale(containerW = 960, containerH = 540, targetW = 1920f, targetH = 1080f),
            0.0001f
        )

        // 9:16 container capped at 360dp @ 3x (608x1080 px) -> min(608/1080, 1080/1920) = 0.5625
        assertEquals(
            1080f / 1920f,
            PreviewViewportScaler.computeFitScale(containerW = 608, containerH = 1080, targetW = 1080f, targetH = 1920f),
            0.0001f
        )

        // Unmeasured container falls back cleanly to 1.0f
        assertEquals(1f, PreviewViewportScaler.computeFitScale(0, 540, 1920f, 1080f), 0.0001f)

        // 4:3 Classic dimensions (1440x1080)
        assertEquals(1440f, PreviewViewportScaler.targetWidth("4:3"), 0.001f)
        assertEquals(1080f, PreviewViewportScaler.targetHeight("4:3"), 0.001f)
        assertEquals(
            0.5f,
            PreviewViewportScaler.computeFitScale(containerW = 720, containerH = 540, targetW = 1440f, targetH = 1080f),
            0.0001f
        )

        // 3:4 Portrait dimensions (1080x1440)
        assertEquals(1080f, PreviewViewportScaler.targetWidth("3:4"), 0.001f)
        assertEquals(1440f, PreviewViewportScaler.targetHeight("3:4"), 0.001f)
        assertEquals(
            0.5f,
            PreviewViewportScaler.computeFitScale(containerW = 540, containerH = 720, targetW = 1080f, targetH = 1440f),
            0.0001f
        )
    }

    @Test
    fun buildViewportScaleScript_updatesAspectRatioZoomMarginsAndRendersImmediately() {
        val script16x9 = PreviewViewportScaler.buildViewportScaleScript(
            isVertical9x16 = false,
            containerW = 1080,
            containerH = 608,
            density = 3.0f,
            currentTimeSec = 2.5
        )
        assertTrue(script16x9.contains("window.setAspectRatio('16:9')"))
        assertTrue(script16x9.contains("document.documentElement.style.margin = '0'"))
        assertTrue(script16x9.contains("document.body.style.margin = '0'"))
        assertTrue(script16x9.contains("document.body.style.overflow = 'hidden'"))
        assertTrue(script16x9.contains("document.body.style.zoom ="))
        assertTrue(script16x9.contains("window.seekToTime(tNow)"))
        assertTrue(script16x9.contains("window.render(tNow)"))

        val script9x16 = PreviewViewportScaler.buildViewportScaleScript(
            isVertical9x16 = true,
            containerW = 608,
            containerH = 1080,
            density = 3.0f,
            currentTimeSec = 1.25
        )
        assertTrue(script9x16.contains("window.setAspectRatio('9:16')"))
        assertTrue(script9x16.contains("1080"))
        assertTrue(script9x16.contains("1920"))

        val script4x3 = PreviewViewportScaler.buildViewportScaleScript(
            ratioKey = "4:3",
            containerW = 1080,
            containerH = 810,
            density = 3.0f,
            currentTimeSec = 0.75
        )
        assertTrue(script4x3.contains("window.setAspectRatio('4:3')"))
        assertTrue(script4x3.contains("1440"))
        assertTrue(script4x3.contains("1080"))

        val script3x4 = PreviewViewportScaler.buildViewportScaleScript(
            ratioKey = "3:4",
            containerW = 810,
            containerH = 1080,
            density = 3.0f,
            currentTimeSec = 1.5
        )
        assertTrue(script3x4.contains("window.setAspectRatio('3:4')"))
        assertTrue(script3x4.contains("1080"))
        assertTrue(script3x4.contains("1440"))
    }
}
