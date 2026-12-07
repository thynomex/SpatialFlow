package com.codetrio.spatialflow.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagArtworkTest {
    @Test fun cameraPhotosAreSampledBeforeDecodingAndFitWithinCoverBounds() {
        assertEquals(TagArtworkSize(4, 1200, 800), tagArtworkSize(6000, 4000))
        assertEquals(TagArtworkSize(4, 800, 1200), tagArtworkSize(4000, 6000))
        assertEquals(TagArtworkSize(8, 1200, 900), tagArtworkSize(12000, 9000))
    }

    @Test fun smallCoversKeepTheirOriginalPixelsAndExtremeAspectRatiosStayValid() {
        assertEquals(TagArtworkSize(1, 320, 240), tagArtworkSize(320, 240))
        assertEquals(TagArtworkSize(1, 1200, 1200), tagArtworkSize(1200, 1200))
        assertEquals(1, tagArtworkSize(Int.MAX_VALUE, 1).height)
        for (width in listOf(1, 1199, 1201, 2399, 2400, 10000, Int.MAX_VALUE)) {
            val size = tagArtworkSize(width, width / 2 + 1)
            assertTrue(size.width <= 1200 && size.height <= 1200)
            assertTrue(size.sampleSize > 0)
            assertTrue(width / size.sampleSize < 2400)
        }
    }

    @Test(expected = IllegalArgumentException::class) fun corruptImageDimensionsFailBeforeAllocation() {
        tagArtworkSize(-1, 0)
    }
}
