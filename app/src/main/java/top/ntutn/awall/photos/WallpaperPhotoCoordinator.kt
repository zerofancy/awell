package top.ntutn.awall.photos

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import java.io.FileNotFoundException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Metadata is shared by official Engines; each Engine owns its size-specific Bitmap. */
data class WallpaperScene(
    val tree: Uri?,
    val photo: Uri?,
    val background: List<BackgroundRectangle> = BackgroundRenderer.create(),
)

interface WallpaperPhotoClient {
    val ready: Boolean
    /** True when the client has a valid render target and can prepare/draw a frame even while hidden. */
    val surfaceAvailable: Boolean get() = ready
    fun backgroundStyleChanged(style: String) {}
    fun nightDimmingChanged(enabled: Boolean) {}
    suspend fun prepare(photo: Uri): Bitmap
    suspend fun prepare(photo: Uri, deadline: PreparationDeadline): Bitmap = prepare(photo)
    fun commit(scene: WallpaperScene, bitmap: Bitmap?)
    fun sceneChanged(scene: WallpaperScene)
}

/** Main owns lifecycle and scene transitions; only the guarded state transform runs on DataStore. */
class WallpaperPhotoCoordinator(
    private val repository: WallpaperPhotoSource,
    private val scope: CoroutineScope,
    private val preview: Boolean = false,
    private val timeout: Duration = PHOTO_TIMEOUT,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val retryDelay: Duration = 1.minutes,
    private val waitForTimer: suspend (Duration) -> Unit = { delay(it) },
) {
    private val clients = linkedSetOf<WallpaperPhotoClient>()
    private val requests = RequestVersion()
    private var task: Job? = null
    private var timer: Job? = null
    private var restore = true
    private var directoryPending = false
    private var lockPending = false
    private var rotating = false
    private var backgroundRotation = false
    private var committing = false
    private var blocked = false
    private var retryAtMillis: Long? = null
    private var closed = false
    private var scene = WallpaperScene(null, null)
    private var configuration: WallpaperState? = null
    private var directory: PhotoDirectory? = null
    private val configurationJob = scope.launch {
        combine(repository.state, repository.directory) { state, source -> state to source }
            .collect { (state, source) ->
                if (state == null || !state.matchesDirectory(source)) return@collect
                val previous = configuration
                val changedDirectory = previous != null && directory != source
                val changedSettings = previous != null && !sameSettings(previous, state)
                if (previous?.backgroundStyle != state.backgroundStyle) {
                    clients.forEach { it.backgroundStyleChanged(state.backgroundStyle) }
                }
                if (previous?.nightDimmingEnabled != state.nightDimmingEnabled) {
                    clients.forEach { it.nightDimmingChanged(state.nightDimmingEnabled) }
                }
                configuration = state
                directory = source
                if (!changedDirectory && previous?.matchesIgnoringNightDimming(state) == true) return@collect
                if (!state.lockEnabled) lockPending = false
                if (changedDirectory || changedSettings) {
                    invalidate()
                    retryAtMillis = null
                    blocked = false
                    restore = true
                    if (changedDirectory) {
                        directoryPending = true
                        scene = WallpaperScene(source?.uri, null)
                        clients.forEach { it.commit(scene, null) }
                    }
                }
                // Our own URI/base writes are state changes, not new rotation requests.
                reconcile()
            }
    }

    fun attach(client: WallpaperPhotoClient) {
        clients.add(client)
        client.backgroundStyleChanged(configuration?.backgroundStyle ?: BackgroundStyle.RANDOM_RECTANGLES)
        client.nightDimmingChanged(configuration?.nightDimmingEnabled ?: false)
        client.sceneChanged(scene)
        reconcile()
    }

    fun detach(client: WallpaperPhotoClient) {
        clients.remove(client)
        visibilityChanged()
    }

    fun visibilityChanged() {
        val hasVisibleClient = clients.any { it.ready }
        val hasRenderableClient = clients.any { it.surfaceAvailable }
        if (!hasVisibleClient) {
            timer?.cancel()
            timer = null
            // Keep a lock-triggered rotation running while a valid surface exists,
            // and let any prepared scene finish its short durable commit.
            val keepRunning = committing || (backgroundRotation && hasRenderableClient)
            if (task != null && !keepRunning) {
                invalidate()
                restore = true
            }
        } else {
            // A lifecycle entry may revalidate previously inaccessible storage.
            blocked = false
        }
        reconcile()
    }

    fun locked() {
        if (preview || repository.state.value?.lockEnabled == false) return
        if (task != null && rotating) {
            // The in-flight change also satisfies this lock; allow it to finish after screen off.
            backgroundRotation = true
            return
        }
        lockPending = true
        retryAtMillis = null
        blocked = false
        if (task != null) invalidate() // Upgrade an in-flight restore to a change.
        reconcile()
    }

    /** System time changes must recompute the remaining interval, rather than trust an old delay. */
    fun timeChanged() {
        timer?.cancel()
        timer = null
        retryAtMillis = null
        reconcile()
    }

    private fun invalidate() {
        requests.next()
        task?.cancel()
        task = null
        committing = false
        rotating = false
        backgroundRotation = false
        timer?.cancel()
        timer = null
    }

    private fun reconcile() {
        if (closed || configuration == null || task != null) return
        val hasVisibleClient = clients.any { it.ready }
        val hasRenderableClient = clients.any { it.surfaceAvailable }
        if (!hasVisibleClient && !hasRenderableClient) return
        val state = repository.state.value ?: return
        val source = repository.directory.value
        if (!state.matchesDirectory(source)) return
        if (blocked) return
        val lockRotate = !preview && lockPending && state.lockEnabled
        if (!hasVisibleClient && !lockRotate) return
        val now = nowMillis()
        val retryRemaining = retryAtMillis?.let { (it - now).milliseconds } ?: Duration.ZERO
        if (retryRemaining > Duration.ZERO) {
            if (!preview && state.timerEnabled && hasVisibleClient) schedule(retryRemaining)
            return
        }
        if (retryAtMillis != null) {
            retryAtMillis = null
            restore = true
        }
        val needsBase = !preview && state.timerEnabled &&
            (state.timerBaseAtMillis == null || now < state.timerBaseAtMillis)
        val due = !preview && timerRemaining(state, now) == Duration.ZERO
        val rotate = !preview && (directoryPending || lockRotate || due)
        if (!restore && !rotate && !needsBase) {
            scheduleNext(state)
            return
        }
        timer?.cancel()
        timer = null
        val token = requests.next()
        rotating = rotate
        backgroundRotation = lockRotate
        task = scope.launch {
            var savedState: WallpaperState? = null
            try {
                val snapshot = if (needsBase) {
                    withContext(NonCancellable) {
                        repository.updateState { latest ->
                            if (requests.isCurrent(token) && latest.matchesIgnoringNightDimming(state)) latest.copy(timerBaseAtMillis = now)
                            else latest
                        }
                    }.also { savedState = it }
                } else state
                if (requests.isCurrent(token) && snapshot.matchesDirectory(source)) {
                    prepareScene(token, snapshot, source, rotate)?.let { savedState = it }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (requests.isCurrent(token)) {
                    repository.report(source?.uri, DirectoryStatus.RETRY)
                    retryAtMillis = nowMillis() + retryDelay.inWholeMilliseconds
                }
            } finally {
                if (requests.isCurrent(token)) {
                    task = null
                    committing = false
                    rotating = false
                    backgroundRotation = false
                    // The observer may still hold the previous photo and timer baseline.
                    scheduleNext(savedState ?: repository.state.value ?: state)
                }
            }
        }
    }

    private suspend fun prepareScene(
        token: Long,
        snapshot: WallpaperState,
        source: PhotoDirectory?,
        rotate: Boolean,
    ): WallpaperState? {
        val primary = clients.firstOrNull { it.ready }
            ?: clients.firstOrNull { backgroundRotation && it.surfaceAvailable }
            ?: return null
        val tree = source?.uri
        val current = snapshot.currentPhotoUri?.let(Uri::parse)
        val prepared = linkedMapOf<WallpaperPhotoClient, Bitmap>()
        var currentKnownMissing = false
        try {
            var next: WallpaperScene? = null
            var changed = rotate
            val deadline = PreparationDeadline.after(timeout)
            withTimeout(timeout) {
                if (tree == null) {
                    next = WallpaperScene(null, null)
                    return@withTimeout
                }
                repository.withDirectory(tree) {
                    repository.report(tree, DirectoryStatus.SCANNING)
                    val files = repository.scan(tree)
                    currentKnownMissing = current != null && current !in files.uris && !files.partial
                    val preferred = if (!rotate) current?.takeIf { it in files.uris } else null
                    val candidates = if (preferred != null) {
                        listOf(preferred) + photoCandidates(files.uris.filterNot { it == preferred }, null)
                    } else photoCandidates(files.uris, current)
                    var selected: Uri? = null
                    for (photo in candidates) {
                        try {
                            prepared[primary] = primary.prepare(photo, deadline)
                            selected = photo
                            break
                        } catch (error: CancellationException) { throw error }
                        catch (_: Exception) { /* Try the remaining candidates, not just the first broken photo. */ }
                    }
                    repository.report(tree, when {
                        files.uris.isEmpty() -> DirectoryStatus.EMPTY
                        selected == null -> DirectoryStatus.UNDECODABLE
                        else -> DirectoryStatus.READY
                    }, files.uris.size, files.partial)
                    if (selected == null && current != null && !currentKnownMissing) {
                        try {
                            val old = primary.prepare(current, deadline)
                            if (scene.photo == null) {
                                prepared[primary] = old
                                next = WallpaperScene(tree, current)
                                changed = false
                            } else old.recycle()
                            retryAtMillis = nowMillis() + retryDelay.inWholeMilliseconds
                            return@withDirectory
                        } catch (error: CancellationException) { throw error }
                        catch (_: Exception) { currentKnownMissing = true }
                    }
                    if (selected == null && files.uris.isNotEmpty()) {
                        // Corrupt candidates are a failure, not a successful empty-directory rotation.
                        retryAtMillis = nowMillis() + retryDelay.inWholeMilliseconds
                        if (currentKnownMissing) next = WallpaperScene(tree, null)
                        changed = false
                        return@withDirectory
                    }
                    next = WallpaperScene(tree, selected)
                    changed = rotate || selected != current
                }
                val selected = next?.photo
                if (selected != null) {
                    clients.filter { it !== primary && (it.ready || (backgroundRotation && it.surfaceAvailable)) }.forEach { client ->
                        try { prepared[client] = client.prepare(selected, deadline) }
                        catch (error: CancellationException) { throw error }
                        catch (_: Exception) { /* The secondary Engine reloads the shared choice later. */ }
                    }
                }
            }
            val result = next ?: return null
            val candidate = if (!changed && scene.tree == result.tree && scene.photo == result.photo) scene else result
            return publish(token, snapshot, source, candidate, prepared, changed)
        } catch (_: TimeoutCancellationException) {
            if (requests.isCurrent(token)) {
                repository.report(tree, DirectoryStatus.RETRY)
                retryAtMillis = nowMillis() + retryDelay.inWholeMilliseconds
                if (currentKnownMissing) return publish(token, snapshot, source, WallpaperScene(tree, null), linkedMapOf(), false)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SecurityException) {
            return inaccessible(token, snapshot, source)
        } catch (_: FileNotFoundException) {
            return inaccessible(token, snapshot, source)
        } catch (_: Exception) {
            if (requests.isCurrent(token)) {
                repository.report(tree, DirectoryStatus.RETRY)
                retryAtMillis = nowMillis() + retryDelay.inWholeMilliseconds
            }
        } finally {
            prepared.values.forEach(Bitmap::recycle)
            Log.d("WallpaperPhotos", "request=$token completed current=${requests.isCurrent(token)}")
        }
        return null
    }

    private suspend fun inaccessible(token: Long, snapshot: WallpaperState, source: PhotoDirectory?): WallpaperState? {
        if (!requests.isCurrent(token)) return null
        blocked = true
        repository.report(source?.uri, DirectoryStatus.INACCESSIBLE)
        return publish(token, snapshot, source, WallpaperScene(source?.uri, null), linkedMapOf(), false)
    }

    private suspend fun publish(
        token: Long,
        snapshot: WallpaperState,
        source: PhotoDirectory?,
        next: WallpaperScene,
        prepared: MutableMap<WallpaperPhotoClient, Bitmap>,
        changed: Boolean,
    ): WallpaperState? {
        if (!requests.isCurrent(token) || !observesDirectory(source) || closed) return null
        var savedState: WallpaperState? = null
        if (!preview && (changed || next.photo?.toString() != snapshot.currentPhotoUri)) {
            committing = true
            var accepted = false
            savedState = withContext(NonCancellable) {
                repository.updateState { latest ->
                    val matchingState = latest.copy(backgroundStyle = snapshot.backgroundStyle)
                        .matchesIgnoringNightDimming(snapshot)
                    if (requests.isCurrent(token) && matchingState && repository.directory.value == source) {
                        accepted = true
                        latest.copy(
                            currentPhotoUri = next.photo?.toString(),
                            timerBaseAtMillis = if (changed && latest.timerEnabled) nowMillis() else latest.timerBaseAtMillis,
                        )
                    } else latest
                }
            }
            if (requests.isCurrent(token)) committing = false
            if (!accepted) return savedState
            // The commit is durable even if lifecycle/configuration changed while it was writing.
            lockPending = false
            if (observesDirectory(source)) directoryPending = false
        }
        if (!requests.isCurrent(token) || !observesDirectory(source) || closed) return savedState
        scene = next
        restore = false
        if (changed) {
            lockPending = false
            directoryPending = false
            retryAtMillis = null
        }
        clients.forEach { client ->
            val bitmap = prepared.remove(client)
            if (next.photo == null || bitmap != null) client.commit(next, bitmap)
            else client.sceneChanged(next)
        }
        return savedState
    }

    private fun observesDirectory(source: PhotoDirectory?): Boolean =
        repository.directory.value == source && repository.state.value?.matchesDirectory(source) == true

    private fun scheduleNext(state: WallpaperState) {
        if (closed || preview || blocked || clients.none { it.ready } || task != null) return
        if (!state.matchesDirectory(repository.directory.value)) return
        val retry = retryAtMillis
        if (retry != null) {
            if (state.timerEnabled) schedule((retry - nowMillis()).milliseconds)
            return
        }
        timerRemaining(state, nowMillis())?.let(::schedule)
    }

    private fun schedule(remaining: Duration) {
        if (timer?.isActive == true) return
        timer = scope.launch {
            waitForTimer(remaining.coerceAtLeast(1.milliseconds))
            timer = null
            reconcile()
        }
    }

    fun close() {
        closed = true
        invalidate()
        configurationJob.cancel()
        clients.clear()
    }
}

/** null disables scheduling; this calculation is also used after process recreation. */
internal fun timerRemaining(state: WallpaperState, nowMillis: Long): Duration? {
    if (!state.timerEnabled) return null
    val base = state.timerBaseAtMillis ?: return state.interval
    val elapsed = if (nowMillis < base) 0L else nowMillis - base
    return (state.interval - elapsed.milliseconds).coerceAtLeast(Duration.ZERO)
}

private fun sameSettings(first: WallpaperState, second: WallpaperState): Boolean =
    first.lockEnabled == second.lockEnabled && first.timerEnabled == second.timerEnabled &&
        first.interval == second.interval

private fun WallpaperState.matchesDirectory(source: PhotoDirectory?): Boolean =
    directoryUri == source?.uri?.toString() && (source == null || directoryRevision == source.revision)

private fun WallpaperState.matchesIgnoringNightDimming(other: WallpaperState): Boolean =
    copy(nightDimmingEnabled = other.nightDimmingEnabled) == other
