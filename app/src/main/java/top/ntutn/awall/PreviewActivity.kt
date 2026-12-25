package top.ntutn.awall

import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.ntutn.awall.photos.PhotoDirectoryRepository
import top.ntutn.awall.photos.WallpaperPreviewController

internal val PREVIEW_STATUS_BAR_TIMEOUT = 3.seconds

internal class TemporaryStatusBarController(
    private val scope: CoroutineScope,
    private val timeout: Duration = PREVIEW_STATUS_BAR_TIMEOUT,
    private val onShowStatusBar: () -> Unit,
    private val onHideSystemBars: () -> Unit,
    private val wait: suspend (Duration) -> Unit = { delay(it) },
) {
    private var hideJob: Job? = null
    var isStatusBarVisible: Boolean = false
        private set

    fun onScreenTap() {
        if (isStatusBarVisible) {
            hideImmediately()
        } else {
            showTemporarily()
        }
    }

    fun hideImmediately() {
        hideJob?.cancel()
        hideJob = null
        isStatusBarVisible = false
        onHideSystemBars()
    }

    fun cancel() {
        hideJob?.cancel()
        hideJob = null
        isStatusBarVisible = false
    }

    private fun showTemporarily() {
        hideJob?.cancel()
        isStatusBarVisible = true
        onShowStatusBar()
        hideJob = scope.launch {
            wait(timeout)
            hideJob = null
            isStatusBarVisible = false
            onHideSystemBars()
        }
    }
}

class PreviewActivity : ComponentActivity() {
    private val previewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var surfaceView: SurfaceView
    private lateinit var controller: WallpaperPreviewController
    private lateinit var session: WallpaperSurfaceSession
    private lateinit var statusBarController: TemporaryStatusBarController

    private val surfaceCallback = object : SurfaceHolder.Callback2 {
        override fun surfaceCreated(holder: SurfaceHolder) {
            session.onSurfaceCreated(holder)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            session.onSurfaceChanged(holder, width, height)
        }

        override fun surfaceRedrawNeeded(holder: SurfaceHolder) {
            session.onSurfaceRedrawNeeded(holder)
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            session.onSurfaceDestroyed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        configureFullscreenWindow()

        val repository = PhotoDirectoryRepository.get(this)
        val initialPhotoUri = savedInstanceState?.getString(KEY_CURRENT_PHOTO_URI)?.let(Uri::parse)

        controller = WallpaperPreviewController(
            repository = repository,
            scope = previewScope,
            initialPhotoUri = initialPhotoUri,
        )
        session = WallpaperSurfaceSession(
            context = this,
            repository = repository,
            scope = previewScope,
            onAvailabilityChanged = { controller.visibilityChanged() },
            onFrameCommitted = { controller.frameDrawn(it) },
        )
        controller.attach(session)
        statusBarController = TemporaryStatusBarController(
            scope = previewScope,
            onShowStatusBar = ::showStatusBar,
            onHideSystemBars = ::enterImmersiveMode,
        )

        surfaceView = SurfaceView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            contentDescription = getString(R.string.wallpaper_preview_surface_description)
            isSoundEffectsEnabled = false
            setOnClickListener { statusBarController.onScreenTap() }
            holder.addCallback(surfaceCallback)
        }
        setContentView(surfaceView)
        statusBarController.hideImmediately()
    }

    override fun onStart() {
        super.onStart()
        session.onVisibilityChanged(true)
    }

    override fun onStop() {
        statusBarController.cancel()
        session.onVisibilityChanged(false)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) statusBarController.hideImmediately()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        controller.currentPhotoUri?.let { outState.putString(KEY_CURRENT_PHOTO_URI, it.toString()) }
    }

    override fun onDestroy() {
        statusBarController.cancel()
        surfaceView.holder.removeCallback(surfaceCallback)
        session.destroy()
        controller.detach(session)
        controller.close()
        previewScope.cancel()
        super.onDestroy()
    }

    private fun configureFullscreenWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }

    private fun showStatusBar() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            show(WindowInsetsCompat.Type.statusBars())
        }
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val KEY_CURRENT_PHOTO_URI = "preview_current_photo_uri"
    }
}
