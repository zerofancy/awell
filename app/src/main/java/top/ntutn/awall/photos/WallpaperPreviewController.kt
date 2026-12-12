package top.ntutn.awall.photos

import android.graphics.Bitmap
import android.net.Uri
import java.io.FileNotFoundException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

val PREVIEW_SLIDESHOW_INTERVAL: Duration = 5.seconds

/**
 * Drives fullscreen preview mode in randomized no-repeat rounds without mutating
 * the live desktop wallpaper state or schedule.
 */
class WallpaperPreviewController(
    private val repository: WallpaperPhotoSource,
    private val scope: CoroutineScope,
    private val interval: Duration = PREVIEW_SLIDESHOW_INTERVAL,
    private val timeout: Duration = PHOTO_TIMEOUT,
    private val retryDelay: Duration = PREVIEW_SLIDESHOW_INTERVAL,
    private val waitForNext: suspend (Duration) -> Unit = { delay(it) },
    private val random: Random = Random.Default,
    initialPhotoUri: Uri? = null,
) {
    private val requests = RequestVersion()
    private var client: WallpaperPhotoClient? = null
    private var configuration: WallpaperState? = null
    private var directory: PhotoDirectory? = null
    private var photos: List<Uri>? = null
    private var scene = WallpaperScene(null, null)
    private var hasDisplayedScene = false
    private var waitingForFrameScene: WallpaperScene? = null
    private var restoring = initialPhotoUri != null
    private var exhausted = false
    private var blocked = false
    private var closed = false
    private var task: Job? = null
    private var timer: Job? = null
    private var currentIndex: Int = 0

    var currentPhotoUri: Uri? = initialPhotoUri
        private set

    private val configurationJob = scope.launch {
        combine(repository.state, repository.directory) { state, source -> state to source }
            .collect { (state, source) ->
                if (state == null || !state.matchesDirectory(source)) return@collect
                val previous = configuration
                val changedDirectory = previous != null && directory != source
                if (previous?.backgroundStyle != state.backgroundStyle) {
                    client?.backgroundStyleChanged(state.backgroundStyle)
                }
                if (previous?.nightDimmingEnabled != state.nightDimmingEnabled) {
                    client?.nightDimmingChanged(state.nightDimmingEnabled)
                }
                configuration = state
                directory = source
                if (changedDirectory) {
                    invalidate()
                    photos = null
                    restoring = false
                    currentIndex = 0
                    currentPhotoUri = null
                    hasDisplayedScene = false
                    waitingForFrameScene = null
                    exhausted = false
                    blocked = false
                    scene = WallpaperScene(source?.uri, null)
                    client?.commit(scene, null)
                }
                reconcile()
            }
    }

    fun attach(client: WallpaperPhotoClient) {
        this.client = client
        client.backgroundStyleChanged(configuration?.backgroundStyle ?: BackgroundStyle.RANDOM_RECTANGLES)
        client.nightDimmingChanged(configuration?.nightDimmingEnabled ?: false)
        client.sceneChanged(scene)
        reconcile()
    }

    fun detach(client: WallpaperPhotoClient) {
        if (this.client === client) {
            this.client = null
            visibilityChanged()
        }
    }

    fun visibilityChanged() {
        val activeClient = client
        if (activeClient?.ready != true) {
            invalidate()
            if (waitingForFrameScene != null) {
                waitingForFrameScene = null
                hasDisplayedScene = false
            }
            return
        }
        blocked = false
        reconcile()
    }

    fun frameDrawn(drawnScene: WallpaperScene) {
        if (closed || drawnScene !== waitingForFrameScene) return
        waitingForFrameScene = null
        if (task == null && !exhausted) scheduleNext()
    }

    private fun invalidate() {
        requests.next()
        task?.cancel()
        task = null
        timer?.cancel()
        timer = null
    }

    private fun reconcile() {
        val activeClient = client ?: return
        if (closed || configuration == null || task != null || !activeClient.ready) return
        val state = repository.state.value ?: return
        val source = repository.directory.value
        if (!state.matchesDirectory(source) || blocked) return

        if (source == null) {
            if (!hasDisplayedScene) {
                val empty = WallpaperScene(null, null)
                scene = empty
                currentIndex = 0
                currentPhotoUri = null
                hasDisplayedScene = true
                waitingForFrameScene = null
                exhausted = true
                activeClient.commit(empty, null)
            }
            return
        }

        if (photos == null || !hasDisplayedScene) {
            loadInitial(activeClient, source)
            return
        }

        if (!exhausted && (photos?.size ?: 0) > 1 && waitingForFrameScene == null) {
            scheduleNext()
        }
    }

    private fun loadInitial(activeClient: WallpaperPhotoClient, source: PhotoDirectory) {
        timer?.cancel()
        timer = null
        val token = requests.next()
        task = scope.launch {
            val tree = source.uri
            var prepared: Bitmap? = null
            var rescheduleRetry = false
            try {
                var scanned: List<Uri>? = null
                var selectedIndex: Int? = null
                val deadline = PreparationDeadline.after(timeout)
                withTimeout(timeout) {
                    val existing = photos
                    val list = existing ?: previewPhotoOrder(
                        items = repository.withDirectory(tree) { repository.scan(tree) }.uris,
                        preferredFirst = if (restoring) currentPhotoUri else null,
                        random = random,
                    )
                    scanned = list
                    if (list.isEmpty()) return@withTimeout
                    val startIndex = if (existing == null) 0 else currentIndex.coerceIn(0, list.lastIndex)
                    for (offset in list.indices) {
                        val idx = (startIndex + offset) % list.size
                        try {
                            prepared = repository.withDirectory(tree) { activeClient.prepare(list[idx], deadline) }
                            selectedIndex = idx
                            break
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // Skip corrupt or unreadable photos and continue in randomized order.
                        }
                    }
                }
                if (!requests.isCurrent(token) || !observesDirectory(source) || closed || !activeClient.ready) return@launch
                val list = scanned ?: return@launch
                photos = list
                restoring = false
                val idx = selectedIndex
                if (idx == null) {
                    val empty = WallpaperScene(tree, null)
                    scene = empty
                    currentIndex = 0
                    currentPhotoUri = null
                    hasDisplayedScene = true
                    waitingForFrameScene = null
                    exhausted = true
                    activeClient.commit(empty, null)
                } else {
                    val photo = list[idx]
                    val nextScene = WallpaperScene(tree, photo)
                    val bitmap = prepared
                    prepared = null
                    scene = nextScene
                    currentIndex = idx
                    currentPhotoUri = photo
                    hasDisplayedScene = true
                    exhausted = list.size <= 1
                    waitingForFrameScene = if (list.size > 1) nextScene else null
                    activeClient.commit(nextScene, bitmap)
                }
            } catch (_: TimeoutCancellationException) {
                if (requests.isCurrent(token) && !closed && observesDirectory(source) && activeClient.ready) {
                    if (!hasDisplayedScene) {
                        val fallback = WallpaperScene(tree, null)
                        scene = fallback
                        activeClient.commit(fallback, null)
                    }
                    rescheduleRetry = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: SecurityException) {
                if (requests.isCurrent(token) && !closed && observesDirectory(source)) {
                    blocked = true
                    exhausted = true
                    hasDisplayedScene = true
                    waitingForFrameScene = null
                    val fallback = WallpaperScene(tree, null)
                    scene = fallback
                    activeClient.commit(fallback, null)
                }
            } catch (_: FileNotFoundException) {
                if (requests.isCurrent(token) && !closed && observesDirectory(source)) {
                    blocked = true
                    exhausted = true
                    hasDisplayedScene = true
                    waitingForFrameScene = null
                    val fallback = WallpaperScene(tree, null)
                    scene = fallback
                    activeClient.commit(fallback, null)
                }
            } catch (_: Exception) {
                if (requests.isCurrent(token) && !closed && observesDirectory(source) && activeClient.ready) {
                    if (!hasDisplayedScene) {
                        val fallback = WallpaperScene(tree, null)
                        scene = fallback
                        activeClient.commit(fallback, null)
                    }
                    rescheduleRetry = true
                }
            } finally {
                prepared?.recycle()
                if (requests.isCurrent(token)) {
                    task = null
                    if (rescheduleRetry) {
                        scheduleRetry()
                    } else if (hasDisplayedScene && !exhausted && waitingForFrameScene == null) {
                        scheduleNext()
                    }
                }
            }
        }
    }

    private fun advance() {
        val activeClient = client ?: return
        if (closed || configuration == null || task != null || !activeClient.ready || blocked || exhausted) return
        val source = repository.directory.value ?: return
        if (!observesDirectory(source)) return
        val list = photos ?: run {
            reconcile()
            return
        }
        if (list.size <= 1) {
            exhausted = true
            return
        }
        val token = requests.next()
        task = scope.launch {
            val tree = source.uri
            var prepared: Bitmap? = null
            var lastAttemptedList = list
            var lastAttemptedIndex = currentIndex
            var rescheduleAfterFailure = false
            try {
                var selectedList: List<Uri>? = null
                var selectedIndex: Int? = null
                val currentPhoto = currentPhotoUri ?: list.getOrNull(currentIndex)
                val attempted = hashSetOf<Uri>()
                val deadline = PreparationDeadline.after(timeout)
                withTimeout(timeout) {
                    for (idx in (currentIndex + 1) until list.size) {
                        val candidate = list[idx]
                        if (candidate == currentPhoto || !attempted.add(candidate)) continue
                        lastAttemptedList = list
                        lastAttemptedIndex = idx
                        try {
                            prepared = repository.withDirectory(tree) { activeClient.prepare(candidate, deadline) }
                            selectedList = list
                            selectedIndex = idx
                            return@withTimeout
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // Skip corrupt or unreadable photos and continue in randomized order.
                        }
                    }
                    val nextRound = nextPreviewRound(list, currentPhoto, random)
                    for (idx in nextRound.indices) {
                        val candidate = nextRound[idx]
                        if (candidate == currentPhoto || !attempted.add(candidate)) continue
                        lastAttemptedList = nextRound
                        lastAttemptedIndex = idx
                        try {
                            prepared = repository.withDirectory(tree) { activeClient.prepare(candidate, deadline) }
                            selectedList = nextRound
                            selectedIndex = idx
                            return@withTimeout
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // Skip corrupt or unreadable photos and continue in randomized order.
                        }
                    }
                }
                if (!requests.isCurrent(token) || !observesDirectory(source) || closed || !activeClient.ready) return@launch
                val idx = selectedIndex
                val activeList = selectedList
                if (idx == null || activeList == null) {
                    // No other decodable photo exists; keep the current frame without looping.
                    exhausted = true
                } else {
                    val photo = activeList[idx]
                    val nextScene = WallpaperScene(tree, photo)
                    val bitmap = prepared
                    prepared = null
                    photos = activeList
                    scene = nextScene
                    currentIndex = idx
                    currentPhotoUri = photo
                    waitingForFrameScene = nextScene
                    activeClient.commit(nextScene, bitmap)
                }
            } catch (_: TimeoutCancellationException) {
                if (requests.isCurrent(token) && !closed && observesDirectory(source) && activeClient.ready) {
                    photos = lastAttemptedList
                    currentIndex = lastAttemptedIndex
                    rescheduleAfterFailure = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requests.isCurrent(token) && !closed && observesDirectory(source) && activeClient.ready) {
                    rescheduleAfterFailure = true
                }
            } finally {
                prepared?.recycle()
                if (requests.isCurrent(token)) {
                    task = null
                    if (rescheduleAfterFailure || (!exhausted && waitingForFrameScene == null)) {
                        scheduleNext()
                    }
                }
            }
        }
    }

    private fun scheduleNext() {
        if (closed || blocked || exhausted || client?.ready != true || task != null || timer?.isActive == true) return
        if ((photos?.size ?: 0) <= 1) return
        timer = scope.launch {
            waitForNext(interval.coerceAtLeast(1.milliseconds))
            timer = null
            advance()
        }
    }

    private fun scheduleRetry() {
        if (closed || blocked || client?.ready != true || task != null || timer?.isActive == true) return
        timer = scope.launch {
            waitForNext(retryDelay.coerceAtLeast(1.milliseconds))
            timer = null
            reconcile()
        }
    }

    private fun observesDirectory(source: PhotoDirectory?): Boolean =
        repository.directory.value == source && repository.state.value?.matchesDirectory(source) == true

    fun close() {
        closed = true
        invalidate()
        configurationJob.cancel()
        client = null
    }
}

private fun WallpaperState.matchesDirectory(source: PhotoDirectory?): Boolean =
    directoryUri == source?.uri?.toString() && (source == null || directoryRevision == source.revision)
