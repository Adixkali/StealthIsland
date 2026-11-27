package com.stealthisland.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.stealthisland.app.MainActivity
import com.stealthisland.app.R
import com.stealthisland.app.core.IslandEvent
import com.stealthisland.app.core.IslandEventBus
import com.stealthisland.app.core.IslandEventCoordinator
import com.stealthisland.app.core.IslandEventKind
import com.stealthisland.app.core.IslandServiceState
import com.stealthisland.app.ui.IslandOverlayContent

class IslandOverlayService : Service() {
    private val overlayLifecycleOwner = OverlayLifecycleOwner()
    private var windowManager: WindowManager? = null
    private var overlayView: ComposeView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var cameraAnchor: CameraAnchor? = null
    private var lastPluggedState: Int? = null
    private var batteryReceiverRegistered = false
    private var stopRequested = false
    private var cleanupFailed = false
    private var lastBatteryPercentage = -1

    private data class CameraAnchor(
        val centerXpx: Int,
        val centerYpx: Int,
        val displayCenterXpx: Int,
        val radiusPx: Float,
    )

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                IslandEventBus.updateDisplayOn(false)
                IslandEventBus.clearEvent()
                overlayLifecycleOwner.pause()
                return
            }
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                IslandEventBus.updateDisplayOn(true)
                overlayLifecycleOwner.resume()
                return
            }
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                IslandEventBus.updateDisplayOn(true)
                overlayLifecycleOwner.resume()
                return
            }
            if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED) {
                handleConfigurationChange()
                return
            }
            if (intent.action == Intent.ACTION_BATTERY_LOW) {
                IslandEventBus.postTemporary(
                    IslandEvent(
                        id = IslandEventBus.nextId(),
                        key = "low-battery",
                        kind = IslandEventKind.CHARGING,
                        source = "BATTERY WARNING",
                        title = "Low battery",
                        body = if (lastBatteryPercentage >= 0) {
                            "Battery at $lastBatteryPercentage%. Connect a charger."
                        } else {
                            "Connect a charger soon."
                        },
                        priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY,
                        durationMs = 8_000L
                    )
                )
                return
            }
            if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
            val plugged = intent.getIntExtra("plugged", 0)
            val level = intent.getIntExtra("level", -1)
            val scale = intent.getIntExtra("scale", 100).coerceAtLeast(1)
            val percentage = if (level >= 0) (level * 100 / scale).coerceIn(0, 100) else -1
            lastBatteryPercentage = percentage
            val wasPlugged = lastPluggedState
            lastPluggedState = plugged
            if (wasPlugged == null) return

            val nowPlugged = plugged != 0
            val previouslyPlugged = wasPlugged != 0
            if (nowPlugged != previouslyPlugged) {
                val title = if (nowPlugged) "Charging started" else "Charging disconnected"
                val body = if (percentage >= 0) "Battery at $percentage%" else "Power connection changed"
                IslandEventBus.postTemporary(
                    IslandEvent(
                        id = IslandEventBus.nextId(),
                        key = "power-event-${System.currentTimeMillis()}",
                        kind = IslandEventKind.CHARGING,
                        source = "POWER",
                        title = title,
                        body = body,
                        priority = IslandEventCoordinator.CHARGING_PRIORITY,
                        durationMs = 3_200L
                    )
                )
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "onCreate")
        try {
            IslandEventBus.initialize(this)
            IslandEventBus.updateDisplayOn(
                getSystemService(PowerManager::class.java)?.isInteractive ?: true
            )
            windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
                ?: error("WindowManager service is unavailable")
            createNotificationChannel()
        } catch (error: RuntimeException) {
            fail("Service initialization failed", error)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand; action=${intent?.action ?: "default"}, startId=$startId")
        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            IslandEventBus.clearEvent()
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to remove foreground notification during stop", error)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (windowManager == null) {
            if (IslandEventBus.serviceState != IslandServiceState.FAILED) {
                fail("WindowManager is unavailable", IllegalStateException("WindowManager service is unavailable"), startId)
            }
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            fail("Overlay permission is not granted", SecurityException("SYSTEM_ALERT_WINDOW permission is required"), startId)
            return START_NOT_STICKY
        }

        try {
            if (overlayView != null) {
                if (intent?.action == ACTION_SET_POSITION) {
                    val offset = intent.getIntExtra(
                        EXTRA_TOP_OFFSET,
                        IslandEventBus.topOffsetDp
                    ).coerceIn(0, 24)
                    IslandEventBus.setTopOffset(this, offset)
                    updateOverlayPosition()
                }
                IslandEventBus.updateServiceState(IslandServiceState.OVERLAY_ATTACHED)
                return START_STICKY
            }

            IslandEventBus.updateServiceState(IslandServiceState.STARTING)
            startAsForeground()
            IslandEventBus.updateServiceState(IslandServiceState.RUNNING)
            attachOverlay()
            registerBatteryReceiver()
            if (IslandEventBus.displayOn) overlayLifecycleOwner.resume()
            else overlayLifecycleOwner.pause()

            if (intent?.action == ACTION_SET_POSITION) {
                val offset = intent.getIntExtra(
                    EXTRA_TOP_OFFSET,
                    IslandEventBus.topOffsetDp
                ).coerceIn(0, 24)
                IslandEventBus.setTopOffset(this, offset)
                updateOverlayPosition()
            }
            IslandEventBus.updateServiceState(IslandServiceState.OVERLAY_ATTACHED)
            Log.i(TAG, "Overlay attached successfully")
        } catch (error: WindowManager.BadTokenException) {
            fail("WindowManager rejected overlay attachment", error, startId)
            return START_NOT_STICKY
        } catch (error: SecurityException) {
            fail("Overlay attachment was denied", error, startId)
            return START_NOT_STICKY
        } catch (error: RuntimeException) {
            fail("Unable to start and attach overlay service", error, startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun fail(message: String, error: Throwable, startId: Int? = null) {
        Log.e(TAG, message, error)
        IslandEventBus.clearEvent()
        IslandEventBus.updateServiceState(IslandServiceState.FAILED)
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (cleanupError: RuntimeException) {
            Log.e(TAG, "Unable to remove foreground notification after failure", cleanupError)
        }
        if (startId != null) stopSelf(startId) else stopSelf()
    }

    private fun startAsForeground() {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPendingIntent = PendingIntent.getActivity(
            this, 100, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, IslandOverlayService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this, 101, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(getString(R.string.service_notification_text))
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.service_notification_stop), stopPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun attachOverlay() {
        if (overlayView != null) return
        if (!Settings.canDrawOverlays(this)) {
            throw SecurityException("Overlay permission was revoked before attachment")
        }
        val manager = windowManager ?: error("WindowManager service is unavailable")
        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(overlayLifecycleOwner)
            setViewTreeSavedStateRegistryOwner(overlayLifecycleOwner)
            setContent { IslandOverlayContent() }
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            // The camera-relative canvas starts slightly above the physical cutout and grows down.
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        cameraAnchor = detectCameraAnchor()
        IslandEventBus.updateCameraRadius(cameraAnchor?.radiusPx, resources.displayMetrics.density)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = cameraAnchor?.let { it.centerXpx - it.displayCenterXpx } ?: 0
            y = cameraAnchor?.let {
                it.centerYpx + dpToPx(IslandEventBus.topOffsetDp - DEFAULT_TOP_OFFSET_DP) -
                    dpToPx(CAMERA_ANCHOR_LOCAL_Y_DP)
            } ?: dpToPx(IslandEventBus.topOffsetDp + DEFAULT_OVERLAY_HALF_HEIGHT_DP - CAMERA_ANCHOR_LOCAL_Y_DP)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }

        // The camera-local top edge stays fixed when the Compose canvas is measured or changes
        // width for expansion. Entrance/exit geometry itself never resizes the WindowManager view.
        composeView.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val anchor = cameraAnchor ?: return@addOnLayoutChangeListener
            val targetCenterY = anchor.centerYpx +
                dpToPx(IslandEventBus.topOffsetDp - DEFAULT_TOP_OFFSET_DP)
            val targetY = targetCenterY - dpToPx(CAMERA_ANCHOR_LOCAL_Y_DP)
            val targetX = anchor.centerXpx - anchor.displayCenterXpx
            if (params.y != targetY || params.x != targetX) {
                params.y = targetY
                params.x = targetX
                if (view.isAttachedToWindow) {
                    runCatching { manager.updateViewLayout(view, params) }
                        .onFailure { Log.w(TAG, "Unable to keep overlay aligned to camera cutout", it) }
                }
            }
        }

        try {
            manager.addView(composeView, params)
            overlayView = composeView
            overlayParams = params
        } catch (error: RuntimeException) {
            composeView.disposeComposition()
            throw error
        }
    }

    private fun updateOverlayPosition() {
        val view = overlayView ?: return
        val params = overlayParams ?: return
        val anchor = cameraAnchor
        if (anchor != null) {
            params.x = anchor.centerXpx - anchor.displayCenterXpx
            params.y = anchor.centerYpx +
                dpToPx(IslandEventBus.topOffsetDp - DEFAULT_TOP_OFFSET_DP) -
                dpToPx(CAMERA_ANCHOR_LOCAL_Y_DP)
        } else {
            params.x = 0
            params.y = dpToPx(
                IslandEventBus.topOffsetDp + DEFAULT_OVERLAY_HALF_HEIGHT_DP - CAMERA_ANCHOR_LOCAL_Y_DP
            )
        }
        val manager = windowManager ?: error("WindowManager service is unavailable")
        manager.updateViewLayout(view, params)
    }

    /**
     * Resolve the actual camera cutout from WindowManager's maximum display metrics. This avoids
     * guessing a fixed status-bar offset. Some OEMs expose a tall top cutout region, so in that
     * case the lens centre is estimated from the bottom edge of that region.
     */
    private fun detectCameraAnchor(): CameraAnchor? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val manager = windowManager ?: return null
            val metrics = manager.maximumWindowMetrics
            val bounds = metrics.bounds
            val cutout = metrics.windowInsets.displayCutout ?: return null
            val cutoutBounds = RectF()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val path = cutout.cutoutPath
                if (path != null && !path.isEmpty) path.computeBounds(cutoutBounds, true)
            }

            if (cutoutBounds.isEmpty || cutoutBounds.top >= bounds.height() / 4f) {
                val rect = cutout.boundingRectTop.takeIf { !it.isEmpty }
                    ?: cutout.boundingRects
                        .filter { !it.isEmpty && it.top < bounds.height() / 4 }
                        .minByOrNull { it.top }
                    ?: return null
                cutoutBounds.set(rect)
            }

            val width = cutoutBounds.width()
            val height = cutoutBounds.height()
            if (width <= 0f || height <= 0f) return null
            val centerY = if (height > width * 1.25f) {
                cutoutBounds.bottom - width / 2f
            } else {
                cutoutBounds.centerY()
            }
            CameraAnchor(
                centerXpx = cutoutBounds.centerX().toInt(),
                centerYpx = centerY.toInt(),
                displayCenterXpx = bounds.centerX(),
                radiusPx = width / 2f,
            )
        }.onFailure { Log.w(TAG, "Display cutout detection failed; using manual top offset", it) }
            .getOrNull()
    }

    private fun handleConfigurationChange() {
        if (IslandEventBus.serviceState != IslandServiceState.OVERLAY_ATTACHED) return
        try {
            cameraAnchor = detectCameraAnchor()
            IslandEventBus.updateCameraRadius(cameraAnchor?.radiusPx, resources.displayMetrics.density)
            updateOverlayPosition()
        } catch (error: RuntimeException) {
            fail("Unable to update overlay after display configuration change", error)
        }
    }

    private fun registerBatteryReceiver() {
        if (batteryReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(batteryReceiver, filter)
            }
            batteryReceiverRegistered = true
        } catch (error: RuntimeException) {
            batteryReceiverRegistered = false
            Log.e(TAG, "Unable to register battery and display lifecycle receiver", error)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.service_channel_description)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun dpToPx(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dpToPx(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Log.i(TAG, "onConfigurationChanged")
        handleConfigurationChange()
    }

    override fun onDestroy() {
        Log.i(TAG, "onDestroy; stopRequested=$stopRequested, state=${IslandEventBus.serviceState}")
        if (batteryReceiverRegistered) {
            try {
                unregisterReceiver(batteryReceiver)
            } catch (error: RuntimeException) {
                cleanupFailed = true
                Log.e(TAG, "Unable to unregister battery and display lifecycle receiver", error)
            }
            batteryReceiverRegistered = false
        }
        overlayView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (error: RuntimeException) {
                cleanupFailed = true
                Log.e(TAG, "Unable to remove overlay window during service destruction", error)
            } finally {
                try {
                    view.disposeComposition()
                } catch (error: RuntimeException) {
                    cleanupFailed = true
                    Log.e(TAG, "Unable to dispose overlay composition during service destruction", error)
                }
            }
        }
        overlayView = null
        overlayParams = null
        overlayLifecycleOwner.destroy()
        IslandEventBus.clearEvent()
        if (cleanupFailed) {
            IslandEventBus.updateServiceState(IslandServiceState.FAILED)
        } else if (stopRequested) {
            IslandEventBus.updateServiceState(IslandServiceState.STOPPED)
        } else if (IslandEventBus.serviceState != IslandServiceState.FAILED) {
            IslandEventBus.updateServiceState(IslandServiceState.STOPPED)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry get() = savedStateController.savedStateRegistry

        init {
            savedStateController.performAttach()
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun pause() {
            if (registry.currentState == Lifecycle.State.RESUMED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            }
            if (registry.currentState == Lifecycle.State.STARTED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
        }

        fun start() {
            if (registry.currentState == Lifecycle.State.CREATED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            }
        }

        fun resume() {
            if (registry.currentState == Lifecycle.State.CREATED) start()
            if (registry.currentState == Lifecycle.State.STARTED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            }
        }

        fun destroy() {
            if (registry.currentState == Lifecycle.State.RESUMED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            }
            if (registry.currentState == Lifecycle.State.STARTED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            if (registry.currentState == Lifecycle.State.CREATED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        }
    }

    companion object {
        private const val DEFAULT_TOP_OFFSET_DP = 4
        // Fallback places the camera centre at the old 30dp vertical centre of the overlay.
        private const val DEFAULT_OVERLAY_HALF_HEIGHT_DP = 30
        // Local Y of the physical camera centre inside the camera-originating drawing canvas.
        private const val CAMERA_ANCHOR_LOCAL_Y_DP = 26
        const val ACTION_STOP = "com.stealthisland.app.action.STOP"
        const val ACTION_SET_POSITION = "com.stealthisland.app.action.SET_POSITION"
        const val EXTRA_TOP_OFFSET = "top_offset"
        private const val CHANNEL_ID = "stealth_island_active"
        private const val NOTIFICATION_ID = 7201
        private const val TAG = "StealthIsland"
    }
}
