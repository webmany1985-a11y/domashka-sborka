package by.semya.domashka.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoSizingTest {
    @Test
    fun sampleSizeKeepsAtLeastMaxSide() {
        assertEquals(1, PhotoSizing.sampleSize(1600, 1200, 1600))
        assertEquals(1, PhotoSizing.sampleSize(3000, 2000, 1600)) // 1500 < 1600 — не делим
        assertEquals(2, PhotoSizing.sampleSize(4000, 3000, 1600))
        assertEquals(4, PhotoSizing.sampleSize(8000, 6000, 1600))
    }

    @Test
    fun scaleNeverEnlarges() {
        assertEquals(1f, PhotoSizing.scale(800, 600, 1600), 0f)
        assertEquals(0.5f, PhotoSizing.scale(3200, 1000, 1600), 0.0001f)
    }
}
