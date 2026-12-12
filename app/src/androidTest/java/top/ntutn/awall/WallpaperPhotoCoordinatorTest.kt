package top.ntutn.awall

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import top.ntutn.awall.photos.*

@RunWith(AndroidJUnit4::class)
class WallpaperPhotoCoordinatorTest {
    @Test fun lockUpdatesBackgroundAndPhotoTogetherButVisibilityDoesNot() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        val first = client.commits.single()
        repeat(3) { coordinator.visibilityChanged() }
        delay(60.milliseconds)
        assertEquals(1, client.commits.size)
        coordinator.locked()
        await { client.commits.size == 2 }
        val second = client.commits.last()
        assertNotEquals(first.photo, second.photo)
        assertNotEquals(first.background, second.background)
        assertEquals(second.photo, source.last)
    }

    @Test fun locksWithoutSurfaceCoalesceUntilVisible() = scenario { source, coordinator, client ->
        client.ready = false
        coordinator.attach(client)
        repeat(3) { coordinator.locked() }
        delay(40.milliseconds)
        assertEquals(0, source.scans)
        client.ready = true
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        assertEquals(1, source.scans)
    }

    @Test fun lockRotatesWhileHiddenWhenSurfaceRemainsAvailable() = scenario { source, coordinator, client ->
        client.surfaceAvailableOverride = true
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        val first = client.commits.single()

        client.ready = false
        coordinator.visibilityChanged()
        coordinator.locked()
        await { client.commits.size == 2 }
        val second = client.commits.last()
        assertNotEquals(first.photo, second.photo)
        assertNotEquals(first.background, second.background)
        assertEquals(second.photo, source.last)

        client.ready = true
        coordinator.visibilityChanged()
        delay(50.milliseconds)
        assertEquals(2, client.commits.size)
        assertEquals(2, source.scans)
    }

    @Test fun hidingDuringInFlightLockRotationDoesNotCancelItWhileSurfaceIsValid() = scenario { source, coordinator, client ->
        client.surfaceAvailableOverride = true
        coordinator.attach(client)
        await { client.commits.size == 1 }
        val first = client.commits.single()
        val preparing = CompletableDeferred<Unit>()
        val continueRotation = CompletableDeferred<Unit>()
        client.prepareHook = {
            preparing.complete(Unit)
            continueRotation.await()
        }

        coordinator.locked()
        withTimeout(2.seconds) { preparing.await() }
        client.ready = false
        coordinator.visibilityChanged()
        continueRotation.complete(Unit)

        await { client.commits.size == 2 }
        assertNotEquals(first.photo, client.commits.last().photo)
        assertEquals(client.commits.last().photo, source.last)
    }

    @Test fun destroyingSurfaceDuringLockRotationRetriesWhenSurfaceReturns() = scenario { source, coordinator, client ->
        client.surfaceAvailableOverride = true
        coordinator.attach(client)
        await { client.commits.size == 1 }
        val first = client.commits.single()
        val preparing = CompletableDeferred<Unit>()
        val continueRotation = CompletableDeferred<Unit>()
        client.prepareHook = {
            if (!preparing.isCompleted) {
                preparing.complete(Unit)
                continueRotation.await()
            }
        }

        coordinator.locked()
        withTimeout(2.seconds) { preparing.await() }
        client.ready = false
        client.surfaceAvailableOverride = false
        coordinator.visibilityChanged()
        continueRotation.complete(Unit)
        delay(50.milliseconds)
        assertEquals(1, client.commits.size)

        client.ready = true
        client.surfaceAvailableOverride = true
        coordinator.visibilityChanged()
        await { client.commits.size == 2 }
        assertNotEquals(first.photo, client.commits.last().photo)
    }

    @Test fun hiddenOverdueStartupDoesNotScanEvenWhenSurfaceIsAvailable() = scenario { source, coordinator, client ->
        source.last = source.photos.first()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
        client.ready = false
        client.surfaceAvailableOverride = true
        coordinator.attach(client)
        repeat(3) { coordinator.visibilityChanged() }
        delay(50.milliseconds)
        assertEquals(0, source.scans)
        assertEquals(0, source.saves)
        client.ready = true
        coordinator.visibilityChanged()
        await { client.commits.isNotEmpty() }
        assertEquals(1, source.saves)
        assertEquals(10_000L, source.state.value!!.timerBaseAtMillis)
    }

    @Test fun hiddenLockRotationUpdatesTimerBaseWithoutSchedulingWhileHidden() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            source.last = source.photos.first()
            source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 5_000L, intervalMillis = 10_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val waits = kotlinx.coroutines.channels.Channel<Duration>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            var now = 10_000L
            val coordinator = WallpaperPhotoCoordinator(source, scope, nowMillis = { now }, waitForTimer = {
                waits.send(it)
                awaitCancellation()
            })
            val client = FakeClient().apply {
                ready = false
                surfaceAvailableOverride = true
            }
            try {
                coordinator.attach(client)
                coordinator.locked()
                await { client.commits.size == 1 }
                assertEquals(10_000L, source.state.value!!.timerBaseAtMillis)
                delay(40.milliseconds)
                assertTrue(waits.tryReceive().isFailure)

                now = 12_000L
                client.ready = true
                coordinator.visibilityChanged()
                assertEquals(8.seconds, withTimeout(3.seconds) { waits.receive() })
            } finally {
                coordinator.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test fun officialEnginesShareOneScene() = scenario { _, coordinator, client ->
        val other = FakeClient()
        try {
            coordinator.attach(client)
            coordinator.attach(other)
            coordinator.visibilityChanged()
            await { client.commits.isNotEmpty() && other.commits.isNotEmpty() }
            assertSame(client.commits.last(), other.commits.last())
            assertNotSame(client.bitmap, other.bitmap)
        } finally { coordinator.detach(other); other.close() }
    }

    @Test fun previewDoesNotConsumeLockOrWriteHistory() = scenario(preview = true) { source, coordinator, client ->
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        coordinator.locked()
        delay(50.milliseconds)
        assertEquals(1, client.commits.size)
        assertEquals(0, source.saves)
    }

    @Test fun staleDecodeCannotOverwriteNewDirectory() = scenario { source, coordinator, client ->
        val oldTree = source.directory.value!!.uri
        client.prepareHook = { photo ->
            if (photo.toString().contains("old")) withContext(NonCancellable) { delay(150.milliseconds) }
        }
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.preparing }
        val newTree = Uri.parse("content://photos/new")
        source.photos = listOf(Uri.parse("content://photos/new/photo"))
        source.state.value = source.state.value!!.copy(directoryUri = newTree.toString(), currentPhotoUri = null)
        source.directory.value = PhotoDirectory(newTree, "new")
        await { client.commits.any { it.photo != null && it.tree == newTree } }
        delay(200.milliseconds)
        assertFalse(client.commits.any { it.photo != null && it.tree == oldTree })
        assertEquals(newTree, client.commits.last().tree)
    }

    @Test fun reselectingSameDirectoryWaitsForMatchingRevision() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val original = client.commits.single()

        source.directory.value = source.directory.value!!.copy(revision = 1)
        coordinator.visibilityChanged()
        delay(40.milliseconds)
        assertEquals(listOf(original), client.commits)
        assertEquals(1, source.scans)

        source.state.value = source.state.value!!.copy(directoryRevision = 1, currentPhotoUri = null)
        await { client.commits.size == 3 }
        assertNull(client.commits[1].photo)
        assertNotNull(client.commits.last().photo)
        assertEquals(2, source.scans)
    }

    @Test fun timedOutScanKeepsWholeOldFrame() = scenario(timeout = 80.milliseconds) { source, coordinator, client ->
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        val first = client.commits.last()
        source.scanDelay = 300.milliseconds
        coordinator.locked()
        await { source.status == DirectoryStatus.RETRY }
        assertEquals(listOf(first), client.commits)
    }

    @Test fun brokenAlternativesKeepOldPhotoAndBackground() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        val first = client.commits.last()
        client.prepareHook = { if (it != first.photo) throw IOException("corrupt") }
        coordinator.locked()
        await { source.status == DirectoryStatus.UNDECODABLE }
        delay(30.milliseconds)
        assertEquals(listOf(first), client.commits)
    }

    @Test fun restartRestoresRecentPhoto() = scenario { source, coordinator, client ->
        source.last = source.photos.last()
        coordinator.attach(client)
        coordinator.visibilityChanged()
        await { client.commits.size == 1 }
        assertEquals(source.photos.last(), client.commits.single().photo)
    }

    @Test fun restartBeforeDeadlineRestoresPhotoWithoutMovingBase() = scenario { source, coordinator, client ->
        source.last = source.photos.last()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 5_000L)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        assertEquals(source.last, client.commits.single().photo)
        assertEquals(5_000L, source.state.value!!.timerBaseAtMillis)
        assertEquals(0, source.saves)
    }

    @Test fun overdueRestartSkipsOldPhotoAndOnlyCatchesUpOnce() = scenario { source, coordinator, client ->
        val old = source.photos.last()
        source.last = old
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        assertNotEquals(old, client.commits.single().photo)
        assertEquals(10_000L, source.state.value!!.timerBaseAtMillis)
        repeat(5) { coordinator.visibilityChanged() }
        delay(50.milliseconds)
        assertEquals(1, source.saves)
        assertEquals(1, client.commits.size)
    }

    @Test fun hiddenOverdueStartupDoesNotScanOrAdvanceTime() = scenario { source, coordinator, client ->
        source.last = source.photos.first()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
        client.ready = false
        coordinator.attach(client)
        repeat(4) { coordinator.visibilityChanged() }
        delay(50.milliseconds)
        assertEquals(0, source.scans)
        assertEquals(0, source.saves)
        client.ready = true
        coordinator.visibilityChanged()
        await { client.commits.isNotEmpty() }
        assertEquals(1, source.saves)
        assertEquals(10_000L, source.state.value!!.timerBaseAtMillis)
    }

    @Test fun restoringEmptyBackgroundKeepsTheOriginalBase() = scenario { source, coordinator, client ->
        source.photos = emptyList()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 5_000L)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        repeat(3) { coordinator.visibilityChanged() }
        delay(40.milliseconds)
        assertNull(client.commits.single().photo)
        assertEquals(5_000L, source.state.value!!.timerBaseAtMillis)
        assertEquals(0, source.saves)
    }

    @Test fun disabledLockDoesNotChangeTheSceneOrTimerBase() = scenario { source, coordinator, client ->
        source.state.value = source.state.value!!.copy(lockEnabled = false, timerEnabled = true, timerBaseAtMillis = 5_000L)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val base = source.state.value!!.timerBaseAtMillis
        repeat(3) { coordinator.locked() }
        delay(50.milliseconds)
        assertEquals(1, client.commits.size)
        assertEquals(base, source.state.value!!.timerBaseAtMillis)
    }

    @Test fun configurationChangeKeepsCurrentBackgroundAndBase() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val first = client.commits.first()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 10_000L)
        await { source.scans == 2 }
        delay(40.milliseconds)
        assertSame(first, client.commits.last())
        assertEquals(10_000L, source.state.value!!.timerBaseAtMillis)
    }

    @Test fun failedSaveDoesNotPublishOrAdvanceDeadline() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val first = client.commits.single()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 10_000L)
        await { source.scans == 2 }
        delay(40.milliseconds)
        val before = source.state.value
        val commits = client.commits.size
        source.failWrites = true
        coordinator.locked()
        await { source.status == DirectoryStatus.RETRY }
        assertEquals(before, source.state.value)
        assertEquals(commits, client.commits.size)
        assertSame(first, client.commits.last())
    }

    @Test fun previewDoesNotConsumeAnOverdueTimer() = scenario(preview = true) { source, coordinator, client ->
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        assertEquals(0L, source.state.value!!.timerBaseAtMillis)
        assertEquals(0, source.saves)
    }

    @Test fun missingBaseIsInitializedWithoutRotatingAnExistingPhoto() = scenario { source, coordinator, client ->
        source.last = source.photos.last()
        source.state.value = source.state.value!!.copy(timerEnabled = true)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        assertEquals(source.photos.last(), client.commits.single().photo)
        assertEquals(10_000L, source.state.value!!.timerBaseAtMillis)
        assertEquals(1, source.saves)
    }

    @Test fun timerWakeupRechecksTheClockAndReschedulesAfterSuccess() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            source.last = source.photos.first()
            source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val waits = kotlinx.coroutines.channels.Channel<Duration>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val wake = kotlinx.coroutines.channels.Channel<Unit>()
            var now = 500L
            val coordinator = WallpaperPhotoCoordinator(source, scope, nowMillis = { now }, waitForTimer = {
                waits.send(it)
                wake.receive()
            })
            val client = FakeClient()
            try {
                coordinator.attach(client)
                await { client.commits.isNotEmpty() }
                assertEquals(500.milliseconds, withTimeout(3.seconds) { waits.receive() })
                val old = source.last
                now = 1_000L
                wake.send(Unit)
                await { source.state.value!!.timerBaseAtMillis == 1_000L }
                assertNotEquals(old, source.last)
                assertEquals(1.seconds, withTimeout(3.seconds) { waits.receive() })
            } finally {
                coordinator.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test fun rotationSchedulesFromDurableBaselineBeforeTheObserverCatchesUp() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            source.last = source.photos.first()
            source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
            source.publishWrites = false
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val wait = CompletableDeferred<Duration>()
            val coordinator = WallpaperPhotoCoordinator(source, scope, nowMillis = { 10_000L }, waitForTimer = {
                wait.complete(it)
                awaitCancellation()
            })
            val client = FakeClient()
            try {
                coordinator.attach(client)
                await { client.commits.isNotEmpty() }
                assertEquals(1, source.scans)
                assertEquals(1, source.saves)
                assertEquals(0L, source.state.value!!.timerBaseAtMillis)
                assertEquals(1.seconds, withTimeout(3.seconds) { wait.await() })
            } finally {
                coordinator.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test fun hidingDuringDurableCommitDoesNotCauseAnotherRotation() = scenario { source, coordinator, client ->
        source.last = source.photos.last()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L, intervalMillis = 1_000L)
        source.writeDelay = 100.milliseconds
        coordinator.attach(client)
        await { source.writing }
        client.ready = false
        coordinator.visibilityChanged()
        await { source.state.value!!.timerBaseAtMillis == 10_000L }
        delay(20.milliseconds)
        val photo = source.last
        client.ready = true
        coordinator.visibilityChanged()
        delay(70.milliseconds)
        assertEquals(photo, source.last)
        assertEquals(1, source.saves)
    }

    @Test fun lockBeforeFirstLoadIsAppliedAfterTheEnabledSettingArrives() = scenario { source, coordinator, client ->
        val old = source.photos.last()
        val loaded = source.state.value!!.copy(currentPhotoUri = old.toString())
        source.state.value = null
        coordinator.attach(client)
        coordinator.locked()
        delay(30.milliseconds)
        assertEquals(0, source.scans)
        source.state.value = loaded
        await { client.commits.isNotEmpty() }
        assertNotEquals(old, client.commits.single().photo)
    }

    @Test fun lockBeforeFirstLoadIsDiscardedWhenTheSettingIsDisabled() = scenario { source, coordinator, client ->
        val old = source.photos.last()
        val loaded = source.state.value!!.copy(currentPhotoUri = old.toString(), lockEnabled = false)
        source.state.value = null
        coordinator.attach(client)
        coordinator.locked()
        source.state.value = loaded
        await { client.commits.isNotEmpty() }
        assertEquals(old, client.commits.single().photo)
        assertEquals(0, source.saves)
    }

    @Test fun expiredRetryStartsARealAttemptInsteadOfAOneMillisecondLoop() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            source.last = source.photos.first()
            source.photos = emptyList()
            source.partial = true // A partial scan cannot prove that the old photo was deleted.
            source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 0L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val waits = kotlinx.coroutines.channels.Channel<Duration>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val wake = kotlinx.coroutines.channels.Channel<Unit>()
            var now = 0L
            val coordinator = WallpaperPhotoCoordinator(source, scope, nowMillis = { now }, waitForTimer = {
                waits.send(it)
                wake.receive()
            })
            val client = FakeClient()
            try {
                coordinator.attach(client)
                await { client.commits.isNotEmpty() }
                assertEquals(1.minutes, withTimeout(3.seconds) { waits.receive() })
                now = 60_000L
                wake.send(Unit)
                assertEquals(1.minutes, withTimeout(3.seconds) { waits.receive() })
                assertEquals(2, source.scans)
                assertEquals(0, source.saves)
            } finally {
                coordinator.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test fun disabledTimerDoesNotAutomaticallyRetryAFailedLock() = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            source.last = source.photos.first()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            var scheduled = 0
            val coordinator = WallpaperPhotoCoordinator(source, scope, nowMillis = { 10_000L }, waitForTimer = {
                scheduled++
                awaitCancellation()
            })
            val client = FakeClient()
            try {
                coordinator.attach(client)
                await { client.commits.isNotEmpty() }
                source.failWrites = true
                coordinator.locked()
                await { source.status == DirectoryStatus.RETRY }
                coordinator.visibilityChanged()
                delay(30.milliseconds)
                assertEquals(0, scheduled)
                assertEquals(1, client.commits.size)
            } finally {
                coordinator.close()
                scope.cancel()
                client.close()
            }
        }
    }

    @Test fun styleOnlyChangeDoesNotScanOrChangeSceneOrBaseline() = scenario { source, coordinator, client ->
        source.last = source.photos.first()
        source.state.value = source.state.value!!.copy(lockEnabled = false, timerEnabled = true, timerBaseAtMillis = 5_000)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val old = client.commits.single()
        val scans = source.scans
        val state = source.state.value!!
        for (style in listOf(BackgroundStyle.BLURRED_PHOTO, BackgroundStyle.DARK_TEXTURE, BackgroundStyle.LOW_POLY)) {
            source.state.value = state.copy(backgroundStyle = style)
            await { client.style == style }
            delay(40.milliseconds)
            assertEquals(scans, source.scans)
            assertEquals(listOf(old), client.commits)
            assertEquals(state.copy(backgroundStyle = style), source.state.value)
            assertEquals(0, source.saves)
        }
    }

    @Test fun styleChangeDuringLockDoesNotSwallowPreparedRotation() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        client.prepareHook = { delay(100.milliseconds) }
        val old = source.last
        coordinator.locked()
        delay(30.milliseconds)
        source.state.value = source.state.value!!.copy(backgroundStyle = BackgroundStyle.BLURRED_PHOTO)
        await { client.commits.size == 2 }
        assertNotEquals(old, source.last)
        assertEquals(BackgroundStyle.BLURRED_PHOTO, client.style)
        assertEquals(BackgroundStyle.BLURRED_PHOTO, source.state.value!!.backgroundStyle)
    }

    @Test fun nightDimmingOnlyChangeKeepsTheSceneAndTimerBaseline() = scenario { source, coordinator, client ->
        source.last = source.photos.first()
        source.state.value = source.state.value!!.copy(timerEnabled = true, timerBaseAtMillis = 5_000)
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val original = client.commits.single()
        val scans = source.scans
        val dimmingEnabled = source.state.value!!.copy(nightDimmingEnabled = true)
        source.state.value = dimmingEnabled
        await { client.nightDimming }
        assertEquals(scans, source.scans)
        assertEquals(listOf(original), client.commits)
        assertEquals(dimmingEnabled, source.state.value)
        assertEquals(0, source.saves)
    }

    @Test fun enablingNightDimmingDuringLockKeepsThePreparedRotation() = scenario { source, coordinator, client ->
        coordinator.attach(client)
        await { client.commits.isNotEmpty() }
        val old = source.last
        val preparing = CompletableDeferred<Unit>()
        val continueRotation = CompletableDeferred<Unit>()
        client.prepareHook = {
            preparing.complete(Unit)
            continueRotation.await()
        }
        coordinator.locked()
        withTimeout(2.seconds) { preparing.await() }
        source.state.value = source.state.value!!.copy(nightDimmingEnabled = true)
        await { client.nightDimming }
        continueRotation.complete(Unit)
        await { client.commits.size == 2 }
        assertNotEquals(old, source.last)
        assertTrue(source.state.value!!.nightDimmingEnabled)
    }

    private fun scenario(
        preview: Boolean = false,
        timeout: Duration = 2.seconds,
        body: suspend (FakeSource, WallpaperPhotoCoordinator, FakeClient) -> Unit,
    ) = runBlocking {
        withContext(Dispatchers.Main) {
            val source = FakeSource()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            val coordinator = WallpaperPhotoCoordinator(source, scope, preview, timeout, nowMillis = { 10_000L })
            val client = FakeClient()
            try { body(source, coordinator, client) }
            finally {
                coordinator.close()
                scope.cancel()
                client.close()
            }
        }
    }

    private suspend fun await(predicate: () -> Boolean) = withTimeout(3.seconds) {
        while (!predicate()) delay(10.milliseconds)
    }

    private class FakeClient : WallpaperPhotoClient {
        override var ready = true
        var surfaceAvailableOverride: Boolean? = null
        override val surfaceAvailable: Boolean
            get() = surfaceAvailableOverride ?: ready
        var style = BackgroundStyle.RANDOM_RECTANGLES
        override fun backgroundStyleChanged(style: String) { this.style = style }
        var nightDimming = false
        override fun nightDimmingChanged(enabled: Boolean) { nightDimming = enabled }
        var preparing = false
        var bitmap: Bitmap? = null
        var prepareHook: suspend (Uri) -> Unit = {}
        val commits = mutableListOf<WallpaperScene>()
        override suspend fun prepare(photo: Uri): Bitmap {
            preparing = true
            prepareHook(photo)
            return Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        }
        override fun commit(scene: WallpaperScene, bitmap: Bitmap?) {
            this.bitmap?.recycle()
            this.bitmap = bitmap
            commits.add(scene)
        }
        override fun sceneChanged(scene: WallpaperScene) { }
        fun close() { bitmap?.recycle() }
    }

    private class FakeSource : WallpaperPhotoSource {
        override val directory = MutableStateFlow<PhotoDirectory?>(PhotoDirectory(Uri.parse("content://photos/old"), "old"))
        override val state = MutableStateFlow<WallpaperState?>(WallpaperState(directoryUri = directory.value!!.uri.toString()))
        var photos = listOf(Uri.parse("content://photos/old/a"), Uri.parse("content://photos/old/b"))
        var scans = 0
        var saves = 0
        var last: Uri?
            get() = state.value?.currentPhotoUri?.let(Uri::parse)
            set(value) { state.value = state.value!!.copy(currentPhotoUri = value?.toString()) }
        var status = DirectoryStatus.UNSELECTED
        var scanDelay = Duration.ZERO
        var partial = false
        var failWrites = false
        var publishWrites = true
        private var unobservedWrite: WallpaperState? = null
        var writeDelay = Duration.ZERO
        var writing = false
        override suspend fun scan(tree: Uri): DirectoryPhotos {
            scans++
            delay(scanDelay)
            return DirectoryPhotos(photos, partial)
        }
        override suspend fun <T> withDirectory(tree: Uri, block: suspend () -> T): T = block()
        override fun report(tree: Uri?, status: DirectoryStatus, count: Int, partial: Boolean) { this.status = status }
        override suspend fun updateState(transform: (WallpaperState) -> WallpaperState): WallpaperState {
            if (failWrites) throw IOException("write failure")
            val previous = unobservedWrite ?: state.value!!
            val next = transform(previous)
            writing = true
            delay(writeDelay)
            if (next != previous) saves++
            if (publishWrites) {
                state.value = next
                unobservedWrite = null
            } else {
                unobservedWrite = next
            }
            writing = false
            return next
        }
    }
}
