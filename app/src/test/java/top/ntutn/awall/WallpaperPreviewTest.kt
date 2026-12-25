package top.ntutn.awall

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.ntutn.awall.photos.PREVIEW_SLIDESHOW_INTERVAL

class WallpaperPreviewTest {
    @Test
    fun defaultPreviewSlideshowIntervalIsFiveSeconds() {
        assertEquals(5.seconds, PREVIEW_SLIDESHOW_INTERVAL)
    }

    @Test
    fun tappingScreenShowsStatusBarAndAutoHidesAfterTimeout() = runBlocking {
        var shows = 0
        var hides = 0
        var requestedTimeout: Duration? = null
        val timer = CompletableDeferred<Unit>()
        val controller = TemporaryStatusBarController(
            scope = this,
            onShowStatusBar = { shows++ },
            onHideSystemBars = { hides++ },
            wait = {
                requestedTimeout = it
                timer.await()
            },
        )

        controller.onScreenTap()
        yield()

        assertTrue(controller.isStatusBarVisible)
        assertEquals(1, shows)
        assertEquals(0, hides)
        assertEquals(PREVIEW_STATUS_BAR_TIMEOUT, requestedTimeout)

        timer.complete(Unit)
        yield()

        assertFalse(controller.isStatusBarVisible)
        assertEquals(1, shows)
        assertEquals(1, hides)
    }

    @Test
    fun tappingAgainWhileVisibleHidesImmediatelyAndCancelsAutoHide() = runBlocking {
        var shows = 0
        var hides = 0
        val timer = CompletableDeferred<Unit>()
        val controller = TemporaryStatusBarController(
            scope = this,
            onShowStatusBar = { shows++ },
            onHideSystemBars = { hides++ },
            wait = { timer.await() },
        )

        controller.onScreenTap()
        yield()
        assertTrue(controller.isStatusBarVisible)

        controller.onScreenTap()
        assertFalse(controller.isStatusBarVisible)
        assertEquals(1, shows)
        assertEquals(1, hides)

        timer.complete(Unit)
        yield()
        assertEquals(1, hides)
    }

    @Test
    fun cancelStopsPendingAutoHideWithoutCallingHide() = runBlocking {
        var shows = 0
        var hides = 0
        val timer = CompletableDeferred<Unit>()
        val controller = TemporaryStatusBarController(
            scope = this,
            onShowStatusBar = { shows++ },
            onHideSystemBars = { hides++ },
            wait = { timer.await() },
        )

        controller.onScreenTap()
        yield()
        controller.cancel()
        timer.complete(Unit)
        yield()

        assertFalse(controller.isStatusBarVisible)
        assertEquals(1, shows)
        assertEquals(0, hides)
    }
}
