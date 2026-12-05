package top.ntutn.awall

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import top.ntutn.awall.photos.PhotoDirectoryRepository
import top.ntutn.awall.photos.WallpaperPhotoCoordinator

class AWallpaperService : WallpaperService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repository: PhotoDirectoryRepository
    private lateinit var coordinator: WallpaperPhotoCoordinator
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT -> coordinator.unlocked()
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> coordinator.timeChanged()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = PhotoDirectoryRepository.get(this)
        coordinator = WallpaperPhotoCoordinator(repository, serviceScope)
        val events = IntentFilter(Intent.ACTION_USER_PRESENT).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, unlockReceiver, events,
            ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onCreateEngine(): Engine = AWallEngine()

    override fun onDestroy() {
        unregisterReceiver(unlockReceiver)
        coordinator.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    inner class AWallEngine : Engine() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private var owner: WallpaperPhotoCoordinator? = null
        private val session = WallpaperSurfaceSession(
            context = this@AWallpaperService,
            repository = repository,
            scope = scope,
            onAvailabilityChanged = { owner?.visibilityChanged() },
        )

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            owner = if (isPreview) WallpaperPhotoCoordinator(repository, scope, preview = true) else coordinator
            owner?.attach(session)
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            session.onSurfaceCreated(holder)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            session.onSurfaceChanged(holder, width, height)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            super.onVisibilityChanged(visible)
            session.onVisibilityChanged(visible)
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) {
            super.onSurfaceRedrawNeeded(holder)
            session.onSurfaceRedrawNeeded(holder)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            session.onSurfaceDestroyed()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            session.destroy()
            owner?.detach(session)
            if (isPreview) owner?.close()
            scope.cancel()
            super.onDestroy()
        }
    }
}

internal fun isNightDimmingHour(hourOfDay: Int): Boolean = hourOfDay >= 22 || hourOfDay < 6
