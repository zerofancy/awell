package top.ntutn.awall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import java.util.Calendar
import java.util.WeakHashMap
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import top.ntutn.awall.photos.BACKGROUND_RESERVE_BYTES
import top.ntutn.awall.photos.PHOTO_TIMEOUT
import top.ntutn.awall.photos.PhotoLoader
import top.ntutn.awall.photos.PreparationDeadline
import top.ntutn.awall.photos.RequestVersion
import top.ntutn.awall.photos.WallpaperFrameRenderer
import top.ntutn.awall.photos.WallpaperPhotoClient
import top.ntutn.awall.photos.WallpaperPhotoSource
import top.ntutn.awall.photos.WallpaperScene

/**
 * Shared SurfaceHolder rendering session used by both AWallpaperService.AWallEngine
 * and PreviewActivity so live wallpaper and fullscreen preview render identically.
 */
class WallpaperSurfaceSession(
    context: Context,
    private val repository: WallpaperPhotoSource,
    private val scope: CoroutineScope,
    private val onAvailabilityChanged: () -> Unit = {},
    private val onFrameCommitted: (WallpaperScene) -> Unit = {},
    private val maxEngineAllowance: Int = DEFAULT_MAX_ENGINE_ALLOWANCE,
    private val allowHiddenRender: () -> Boolean = { false },
) : WallpaperPhotoClient {
    private val appContext = context.applicationContext
    private val loader = PhotoLoader(appContext.contentResolver)
    private val frames = WallpaperFrameRenderer(scope, { surfaceAvailable }, ::onRendererFrameReady)
    private val preparationDeadlines = WeakHashMap<Bitmap, PreparationDeadline>()
    private val loads = RequestVersion()
    private var load: Job? = null
    private var holder: SurfaceHolder? = null
    private var desired: WallpaperScene? = null
    private var surfaceReady = false
    private var visible = false
    private var destroyed = false
    private var nightDimmingEnabled = false
    private var watchingNightClock = false
    private var nightDimmed = false
    private val nightClockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (syncNightDimming()) drawFrame()
        }
    }
    private var width = 0
    private var height = 0

    private val hasSurface: Boolean
        get() = surfaceReady && !destroyed && width > 0 && height > 0 && holder != null

    override val ready: Boolean
        get() = visible && hasSurface

    override val surfaceAvailable: Boolean
        get() = if (allowHiddenRender()) hasSurface else ready

    fun onSurfaceCreated(surfaceHolder: SurfaceHolder) {
        if (destroyed) return
        holder = surfaceHolder
        surfaceReady = true
        if (syncNightDimming()) drawFrame()
        onAvailabilityChanged()
    }

    fun onSurfaceChanged(surfaceHolder: SurfaceHolder, width: Int, height: Int) {
        if (destroyed) return
        holder = surfaceHolder
        val changed = this.width != width || this.height != height
        this.width = width
        this.height = height
        surfaceReady = true
        syncNightDimming()
        if (changed) {
            cancelLoad()
            frames.cancel()
            reloadCurrent()
        }
        drawFrame()
        onAvailabilityChanged()
    }

    fun onSurfaceRedrawNeeded(surfaceHolder: SurfaceHolder) {
        if (destroyed) return
        holder = surfaceHolder
        drawFrame()
    }

    fun onSurfaceDestroyed() {
        surfaceReady = false
        holder = null
        syncNightDimming()
        cancelLoad()
        frames.cancel()
        onAvailabilityChanged()
    }

    fun onVisibilityChanged(visible: Boolean) {
        if (destroyed) return
        this.visible = visible
        syncNightDimming()
        if (!visible) {
            cancelLoad()
            if (!surfaceAvailable) frames.cancel()
        } else {
            frames.refreshStyle()
            reloadCurrent()
            drawFrame()
        }
        onAvailabilityChanged()
    }

    override suspend fun prepare(photo: Uri): Bitmap =
        prepare(photo, PreparationDeadline.after(PHOTO_TIMEOUT))

    override suspend fun prepare(photo: Uri, deadline: PreparationDeadline): Bitmap {
        // Even with multiple Engines or a preview Activity, total live pixel buffers stay below allowance.
        val budget = min(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8) / maxEngineAllowance
        return loader.load(
            photo,
            width.coerceAtLeast(1),
            height.coerceAtLeast(1),
            (budget - BACKGROUND_RESERVE_BYTES).coerceAtLeast(1),
            retainedBuffers = 4,
        ).also { preparationDeadlines[it] = deadline }
    }

    override fun sceneChanged(scene: WallpaperScene) {
        if (destroyed) return
        if (desired !== scene) {
            cancelLoad()
            frames.cancel()
        }
        desired = scene
        if (scene.photo == null) commit(scene, null) else reloadCurrent()
    }

    override fun backgroundStyleChanged(style: String) = frames.setStyle(style)

    override fun nightDimmingChanged(enabled: Boolean) {
        nightDimmingEnabled = enabled
        if (syncNightDimming()) drawFrame()
    }

    override fun commit(scene: WallpaperScene, bitmap: Bitmap?) {
        if (destroyed) {
            bitmap?.recycle()
            return
        }
        cancelLoad()
        desired = scene
        frames.submit(scene, bitmap, width, height, deadline(bitmap))
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        surfaceReady = false
        visible = false
        holder = null
        syncNightDimming()
        cancelLoad()
        frames.close()
    }

    private fun reloadCurrent() {
        val scene = desired ?: return
        val photo = scene.photo ?: return
        if (!ready || load?.isActive == true) return
        if (frames.matches(scene, width, height)) return
        val token = loads.next()
        val loadWidth = width
        val loadHeight = height
        load = scope.launch {
            var candidate: Bitmap? = null
            try {
                candidate = withTimeout(PHOTO_TIMEOUT) {
                    val tree = scene.tree ?: return@withTimeout null
                    repository.withDirectory(tree) { prepare(photo) }
                }
                if (candidate != null && loads.isCurrent(token) && desired === scene && ready) {
                    val prepared = candidate
                    candidate = null
                    frames.submit(scene, prepared, loadWidth, loadHeight, deadline(prepared))
                }
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                // Keep the old frame. A later visibility event can retry this selection.
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Owner handles directory failures on the next request.
            } finally {
                candidate?.recycle()
                if (loads.isCurrent(token)) load = null
            }
        }
    }

    private fun deadline(image: Bitmap?): PreparationDeadline =
        preparationDeadlines.remove(image) ?: PreparationDeadline.after(PHOTO_TIMEOUT)

    private fun cancelLoad() {
        loads.next()
        load?.cancel()
        load = null
    }

    private fun isCurrentlyNightDimmed(): Boolean =
        nightDimmingEnabled && isNightDimmingHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))

    private fun syncNightDimming(): Boolean {
        val watchClock = ready && nightDimmingEnabled
        if (watchClock != watchingNightClock) {
            if (watchClock) {
                val events = IntentFilter(Intent.ACTION_TIME_TICK).apply {
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
                ContextCompat.registerReceiver(
                    appContext,
                    nightClockReceiver,
                    events,
                    ContextCompat.RECEIVER_EXPORTED,
                )
            } else {
                appContext.unregisterReceiver(nightClockReceiver)
            }
            watchingNightClock = watchClock
        }
        val dimmed = if (surfaceAvailable) isCurrentlyNightDimmed() else false
        if (nightDimmed == dimmed) return false
        nightDimmed = dimmed
        return true
    }

    private fun onRendererFrameReady() {
        drawFrame()
        frames.currentScene?.let(onFrameCommitted)
    }

    private fun drawFrame() {
        val surfaceHolder = holder ?: return
        if (!surfaceAvailable || !surfaceHolder.surface.isValid) return
        val dimmed = isCurrentlyNightDimmed()
        nightDimmed = dimmed
        val canvas = try {
            surfaceHolder.lockCanvas()
        } catch (_: RuntimeException) {
            null
        } ?: return
        try {
            frames.draw(canvas, dimmed)
        } finally {
            try {
                surfaceHolder.unlockCanvasAndPost(canvas)
            } catch (_: RuntimeException) {
                // Surface was removed.
            }
        }
    }

    companion object {
        internal const val DEFAULT_MAX_ENGINE_ALLOWANCE = 4
    }
}
