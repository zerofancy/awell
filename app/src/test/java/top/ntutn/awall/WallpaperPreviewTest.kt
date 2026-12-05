package top.ntutn.awall

import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Test
import top.ntutn.awall.photos.PREVIEW_SLIDESHOW_INTERVAL

class WallpaperPreviewTest {
    @Test
    fun defaultPreviewSlideshowIntervalIsFiveSeconds() {
        assertEquals(5.seconds, PREVIEW_SLIDESHOW_INTERVAL)
    }
}
