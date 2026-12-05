package top.ntutn.awall

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import top.ntutn.awall.photos.PhotoDirectoryRepository
import top.ntutn.awall.photos.WallpaperPreviewController

class PreviewActivity : ComponentActivity() {
    private val previewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var surfaceView: SurfaceView
    private lateinit var controller: WallpaperPreviewController
    private lateinit var session: WallpaperSurfaceSession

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
        enableEdgeToEdge()
        configureFullscreenWindow()

        val repository = PhotoDirectoryRepository.get(this)
        val initialIndex = savedInstanceState?.getInt(KEY_CURRENT_INDEX, 0) ?: 0
        val initialPhotoUri = savedInstanceState?.getString(KEY_CURRENT_PHOTO_URI)?.let(Uri::parse)

        controller = WallpaperPreviewController(
            repository = repository,
            scope = previewScope,
            initialIndex = initialIndex,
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

        surfaceView = SurfaceView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            contentDescription = getString(R.string.wallpaper_preview_surface_description)
            holder.addCallback(surfaceCallback)
        }
        setContentView(surfaceView)
        enterImmersiveMode()
    }

    override fun onStart() {
        super.onStart()
        session.onVisibilityChanged(true)
    }

    override fun onStop() {
        session.onVisibilityChanged(false)
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_CURRENT_INDEX, controller.currentIndex)
        controller.currentPhotoUri?.let { outState.putString(KEY_CURRENT_PHOTO_URI, it.toString()) }
    }

    override fun onDestroy() {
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

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        private const val KEY_CURRENT_INDEX = "preview_current_index"
        private const val KEY_CURRENT_PHOTO_URI = "preview_current_photo_uri"
    }
}
