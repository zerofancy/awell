package top.ntutn.awall

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.ntutn.awall.photos.BackgroundStyle
import top.ntutn.awall.photos.DirectoryPhotos
import top.ntutn.awall.photos.DirectoryStatus
import top.ntutn.awall.photos.PREVIEW_SLIDESHOW_INTERVAL
import top.ntutn.awall.photos.PhotoDirectory
import top.ntutn.awall.photos.WallpaperPhotoClient
import top.ntutn.awall.photos.WallpaperPhotoSource
import top.ntutn.awall.photos.WallpaperPreviewController
import top.ntutn.awall.photos.WallpaperScene
import top.ntutn.awall.photos.WallpaperState
import top.ntutn.awall.photos.nextPreviewRound
import top.ntutn.awall.photos.previewPhotoOrder

@RunWith(AndroidJUnit4::class)
class WallpaperPreviewControllerTest {
    @Test
    fun advancesInRandomizedNoRepeatRoundsWithoutWritingState() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val waits = Channel<Duration>(Channel.UNLIMITED)
            val wake = Channel<Unit>()
            val expectedRandom = Random(42)
            val expectedFirstRound = previewPhotoOrder(source.photos, random = expectedRandom)
            val expectedSecondRound = nextPreviewRound(expectedFirstRound, expectedFirstRound.last(), expectedRandom)
            lateinit var controller: WallpaperPreviewController
            val client = FakeClient { controller.frameDrawn(it) }
            controller = WallpaperPreviewController(
                repository = source,
                scope = scope,
                waitForNext = {
                    waits.send(it)
                    wake.receive()
                },
                random = Random(42),
            )
            try {
                controller.attach(client)
                await { client.commits.size == 1 }
                assertEquals(expectedFirstRound[0], client.commits[0].photo)
                assertEquals(expectedFirstRound[0], controller.currentPhotoUri)
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })

                wake.send(Unit)
                await { client.commits.size == 2 }
                assertEquals(expectedFirstRound[1], client.commits[1].photo)
                assertEquals(expectedFirstRound[1], controller.currentPhotoUri)
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })

                wake.send(Unit)
                await { client.commits.size == 3 }
                assertEquals(expectedFirstRound[2], client.commits[2].photo)
                assertEquals(expectedFirstRound[2], controller.currentPhotoUri)
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })

                wake.send(Unit)
                await { client.commits.size == 4 }
                assertEquals(expectedSecondRound[0], client.commits[3].photo)
                assertNotEquals(expectedFirstRound.last(), client.commits[3].photo)
                assertEquals(expectedSecondRound[0], controller.currentPhotoUri)
                assertEquals(1, source.scans)
                assertEquals(0, source.saves)
            } finally {
                controller.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test
    fun unselectedDirectoryShowsPureBackgroundWithoutSchedulingLoop() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource(directoryUri = null)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            var waits = 0
            val client = FakeClient()
            val controller = WallpaperPreviewController(
                repository = source,
                scope = scope,
                waitForNext = { waits++ },
            )
            try {
                controller.attach(client)
                await { client.commits.isNotEmpty() }
                delay(40.milliseconds)
                assertEquals(1, client.commits.size)
                assertNull(client.commits.single().photo)
                assertNull(client.commits.single().tree)
                assertEquals(0, waits)
                assertEquals(0, source.scans)
                assertEquals(0, source.saves)
            } finally {
                controller.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test
    fun skipsCorruptPhotoInRandomOrderAndStopsWhenNoOtherPhotoIsDecodable() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val waits = Channel<Duration>(Channel.UNLIMITED)
            val wake = Channel<Unit>()
            val expectedOrder = previewPhotoOrder(source.photos, random = Random(42))
            lateinit var controller: WallpaperPreviewController
            val client = FakeClient { controller.frameDrawn(it) }
            client.prepareHook = { uri ->
                if (uri == expectedOrder[1]) throw IOException("corrupt")
            }
            controller = WallpaperPreviewController(
                repository = source,
                scope = scope,
                waitForNext = {
                    waits.send(it)
                    wake.receive()
                },
                random = Random(42),
            )
            try {
                controller.attach(client)
                await { client.commits.size == 1 }
                assertEquals(expectedOrder[0], client.commits[0].photo)
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })

                wake.send(Unit)
                await { client.commits.size == 2 }
                assertEquals(expectedOrder[2], client.commits[1].photo)
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })

                client.prepareHook = { uri ->
                    if (uri != expectedOrder[2]) throw IOException("corrupt")
                }
                wake.send(Unit)
                delay(50.milliseconds)
                assertEquals(2, client.commits.size)
                assertTrue(waits.tryReceive().isFailure)
            } finally {
                controller.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test
    fun waitsForFrameDrawnBeforeStartingIntervalAndPausesWhenHidden() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val waits = Channel<Duration>(Channel.UNLIMITED)
            val wake = Channel<Unit>()
            val expectedOrder = previewPhotoOrder(source.photos, random = Random(42))
            val client = FakeClient()
            val controller = WallpaperPreviewController(
                repository = source,
                scope = scope,
                waitForNext = {
                    waits.send(it)
                    wake.receive()
                },
                random = Random(42),
            )
            try {
                controller.attach(client)
                await { client.commits.size == 1 }
                assertEquals(expectedOrder[0], client.commits[0].photo)
                delay(40.milliseconds)
                assertTrue(waits.tryReceive().isFailure)

                controller.frameDrawn(client.commits.last())
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })

                client.ready = false
                controller.visibilityChanged()
                delay(30.milliseconds)

                client.ready = true
                controller.visibilityChanged()
                assertEquals(PREVIEW_SLIDESHOW_INTERVAL, withTimeout(3.seconds) { waits.receive() })
                wake.send(Unit)
                await { client.commits.size == 2 }
                assertEquals(expectedOrder[1], client.commits[1].photo)
            } finally {
                controller.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test
    fun restoresSavedPhotoAndPropagatesStyleAndNightDimmingWithoutRescanning() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            lateinit var controller: WallpaperPreviewController
            val client = FakeClient { controller.frameDrawn(it) }
            controller = WallpaperPreviewController(
                repository = source,
                scope = scope,
                waitForNext = { delay(10.seconds) },
                random = Random(42),
                initialPhotoUri = source.photos[2],
            )
            try {
                controller.attach(client)
                await { client.commits.size == 1 }
                assertEquals(source.photos[2], client.commits.single().photo)
                assertEquals(source.photos[2], controller.currentPhotoUri)

                source.state.value = source.state.value!!.copy(
                    backgroundStyle = BackgroundStyle.BLURRED_PHOTO,
                    nightDimmingEnabled = true,
                )
                await { client.style == BackgroundStyle.BLURRED_PHOTO && client.nightDimming }
                delay(40.milliseconds)
                assertEquals(1, source.scans)
                assertEquals(1, client.commits.size)
            } finally {
                controller.close()
                scope.cancel()
                client.close()
            }
        }
    }

    private suspend fun await(predicate: () -> Boolean) = withTimeout(3.seconds) {
        while (!predicate()) delay(10.milliseconds)
    }

    private class FakeClient(
        private val onCommit: (WallpaperScene) -> Unit = {},
    ) : WallpaperPhotoClient {
        override var ready = true
        var style = BackgroundStyle.RANDOM_RECTANGLES
        var nightDimming = false
        var bitmap: Bitmap? = null
        var prepareHook: suspend (Uri) -> Unit = {}
        val commits = mutableListOf<WallpaperScene>()

        override fun backgroundStyleChanged(style: String) {
            this.style = style
        }

        override fun nightDimmingChanged(enabled: Boolean) {
            nightDimming = enabled
        }

        override suspend fun prepare(photo: Uri): Bitmap {
            prepareHook(photo)
            return Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        }

        override fun commit(scene: WallpaperScene, bitmap: Bitmap?) {
            this.bitmap?.recycle()
            this.bitmap = bitmap
            commits.add(scene)
            onCommit(scene)
        }

        override fun sceneChanged(scene: WallpaperScene) {}

        fun close() {
            bitmap?.recycle()
        }
    }

    private class FakeSource(directoryUri: Uri? = Uri.parse("content://photos/gallery")) : WallpaperPhotoSource {
        override val directory = MutableStateFlow(directoryUri?.let { PhotoDirectory(it, "gallery") })
        override val state = MutableStateFlow<WallpaperState?>(WallpaperState(directoryUri = directoryUri?.toString()))
        var photos = listOf(
            Uri.parse("content://photos/gallery/1"),
            Uri.parse("content://photos/gallery/2"),
            Uri.parse("content://photos/gallery/3"),
        )
        var scans = 0
        var saves = 0

        override suspend fun scan(tree: Uri): DirectoryPhotos {
            scans++
            return DirectoryPhotos(photos, partial = false)
        }

        override suspend fun <T> withDirectory(tree: Uri, block: suspend () -> T): T = block()

        override fun report(tree: Uri?, status: DirectoryStatus, count: Int, partial: Boolean) {}

        override suspend fun updateState(transform: (WallpaperState) -> WallpaperState): WallpaperState {
            saves++
            return transform(state.value!!)
        }
    }
}
