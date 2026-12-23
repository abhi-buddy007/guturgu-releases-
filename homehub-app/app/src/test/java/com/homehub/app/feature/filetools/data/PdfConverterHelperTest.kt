package com.homehub.app.feature.filetools.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max

class PdfConverterHelperTest {

    @Test
    fun computeRenderDimensions_normalPageCapsScaleAt2x() {
        val (w, h) = PdfConverterHelper.computeRenderDimensions(600, 400)
        assertEquals(1200, w)
        assertEquals(800, h)
    }

    @Test
    fun computeRenderDimensions_oversizedPageShrinksBelow1xAndRespectsMemoryBudget() {
        val (w, h) = PdfConverterHelper.computeRenderDimensions(10_000, 5_000)
        assertTrue(w >= 1 && h >= 1)
        assertTrue(max(w, h) <= PdfConverterHelper.MAX_RENDER_DIMENSION)
        val bytes = w.toLong() * h.toLong() * 4L
        assertTrue(bytes <= PdfConverterHelper.MAX_BITMAP_MEMORY_BYTES)
    }

    @Test
    fun computeRenderDimensions_enforcesTightMemoryBudget() {
        val budget = 1L * 1024L * 1024L // 1 MB
        val (w, h) = PdfConverterHelper.computeRenderDimensions(
            pageWidth = 1600,
            pageHeight = 1600,
            maxDimension = 1600,
            maxBitmapBytes = budget
        )
        assertTrue(w >= 1 && h >= 1)
        assertTrue(w.toLong() * h.toLong() * 4L <= budget)
    }
}
