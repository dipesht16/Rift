package com.dipesht16.riftwalls.service

import android.app.KeyguardManager
import android.app.WallpaperColors
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import com.dipesht16.riftwalls.data.model.AppSettings
import com.dipesht16.riftwalls.data.model.WallpaperConfig
import com.dipesht16.riftwalls.ui.theme.FontHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

class DepthWallpaperService : WallpaperService() {

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            ClockGlassRenderer.clearCache()
        }
    }

    override fun onCreateEngine(): Engine {
        return DepthWallpaperEngine()
    }

    companion object {
        private val FALLBACK_BG_COLOR = Color.parseColor("#121212")
    }

    inner class DepthWallpaperEngine : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val TAG = "DepthWallpaperEngine"
        private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private var loadJob: Job? = null

        private var backgroundBitmap: Bitmap? = null
        private var blurBackgroundBitmap: Bitmap? = null
        private var homeBackgroundBitmap: Bitmap? = null
        private var foregroundBitmap: Bitmap? = null
        private var foregroundShadowBitmap: Bitmap? = null
        private var depthMapBitmap: Bitmap? = null
        private val depthParallaxRenderer = DepthParallaxRenderer()
        private val destRectF = android.graphics.RectF()
        private val stickerBitmaps = mutableMapOf<String, Bitmap>()
        private var shadowOffsetX: Float = 0f
        private var shadowOffsetY: Float = 0f

        private var loadedBgPath: String? = null
        private var loadedHomeBgPath: String? = null
        private var loadedFgPath: String? = null
        private var loadedDepthPath: String? = null
        private var loadedWidth: Int = 0
        private var loadedHeight: Int = 0
        private var loadedQualityPreset: String? = null
        private var cachedEffectiveQualityPreset: String = "high"
        private var cachedBatteryPct: Int = 100
        private var lastBatteryReadMs: Long = 0L
        private var loadedRevision: Long = -1L
        private var shadowSrcWidth: Int = 0
        private var shadowSrcHeight: Int = 0

        private var loadingBgPath: String? = null
        private var loadingHomeBgPath: String? = null
        private var loadingFgPath: String? = null
        private var loadingDepthPath: String? = null
        private var loadingWidth: Int = 0
        private var loadingHeight: Int = 0
        private var loadingQualityPreset: String? = null
        private var loadingRevision: Long = -1L

        private lateinit var config: WallpaperConfig
        private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = Color.BLACK
            alpha = 65
        }
        private val destRect = Rect()
        private val shadowDestRect = Rect()
        private val homeSrcRect = Rect()

        // Cached formatters, date object, and typefaces to avoid per-frame allocations at 120Hz
        private val reusableDate = Date()
        private var cachedTimePattern: String? = null
        private var cachedTimeLocale: Locale? = null
        private var cachedTimeFormat: SimpleDateFormat? = null
        private var cachedDatePattern: String? = null
        private var cachedDateLocaleTag: String? = null
        private var cachedDateFormat: SimpleDateFormat? = null
        private var cachedDateLocaleObj: Locale = Locale.ENGLISH
        private var cachedClockTypeface: Typeface? = null
        private var cachedClockFontName: String? = null
        private var cachedDateTypeface: Typeface? = null
        private var cachedDateFontName: String? = null
        private var cachedCustomTextTypeface: Typeface? = null
        private var cachedCustomTextFontName: String? = null
        private var cachedWallpaperColors: WallpaperColors? = null
        private var cachedColorsKey: String? = null

        private var canvasWidth: Int = 0
        private var canvasHeight: Int = 0
        private var isVisible = false
        private var animStartTimeMs: Long = System.currentTimeMillis()
        private var currentSurfaceFps: Float = -1f

        // Continuous unlock transition (ColorOS / OriginOS-style layer handoff)
        private val unlockDurationMs = 620L
        private var wasLocked: Boolean = false

        private var isUnlockAnimating: Boolean = false
        private var unlockAnimStartMs: Long = 0L
        private var lastUnlockTriggerMs: Long = 0L
        private var wakeHandoffActive: Boolean = false
        private var wakeHandoffElapsedMs: Float = 0f
        private var cePrefsRegistered: Boolean = false
        private var dePrefsRegistered: Boolean = false
        private val homeFadePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var cachedToneHour: Int = -1
        private var cachedToneFilter: ColorMatrixColorFilter? = null

        // Screen wake-up animation (Clock stretch/pop + Wallpaper zoom settle)
        private var isWakeAnimating: Boolean = false
        private var wakeStartNanos: Long = 0L
        private var wakeFrameNanos: Long = 0L
        private var wakeLoopStartNanos: Long = 0L
        private var lastWakeTriggerMs: Long = 0L
        private val wakeFrameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isWakeAnimating || !isVisible) {
                    stopWakeLoop()
                    handler.removeCallbacks(updateRunnable)
                    scheduleNextUpdate()
                    return
                }
                wakeFrameNanos = frameTimeNanos
                if (wakeLoopStartNanos == 0L) wakeLoopStartNanos = frameTimeNanos
                drawWallpaper()
                // 10 s safety stop in case drawing never succeeds
                if (isWakeAnimating && frameTimeNanos - wakeLoopStartNanos < 10_000_000_000L) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    stopWakeLoop()
                    handler.removeCallbacks(updateRunnable)
                    scheduleNextUpdate()
                }
            }
        }

        private fun setSurfaceFrameRate(requested: Float) {
            if (requested == currentSurfaceFps) return
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    surfaceHolder.surface.setFrameRate(requested, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
                    currentSurfaceFps = requested
                } catch (_: Exception) {
                }
            }
        }

        private fun stopWakeLoop() {
            isWakeAnimating = false
            Choreographer.getInstance().removeFrameCallback(wakeFrameCallback)
            setSurfaceFrameRate(0f)
        }

        private var isMotionLoopActive: Boolean = false
        private val motionFrameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isVisible || (!isUnlockAnimating && !isSwipeSpringing)) {
                    stopMotionLoop()
                    handler.removeCallbacks(updateRunnable)
                    if (isVisible) scheduleNextUpdate()
                    return
                }
                drawWallpaper()
                if (isVisible && (isUnlockAnimating || isSwipeSpringing)) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    stopMotionLoop()
                    handler.removeCallbacks(updateRunnable)
                    if (isVisible) scheduleNextUpdate()
                }
            }
        }

        private fun startMotionLoop() {
            if (!isVisible || isWakeAnimating || isMotionLoopActive) return
            isMotionLoopActive = true
            Choreographer.getInstance().postFrameCallback(motionFrameCallback)
        }

        private fun stopMotionLoop() {
            if (!isMotionLoopActive) return
            isMotionLoopActive = false
            Choreographer.getInstance().removeFrameCallback(motionFrameCallback)
        }
        private var pendingWakeOnVisible: Boolean = false

        // Multi-plane parallax (launcher swipe + optional gyro tilt)
        private var swipeOffsetX: Float = 0f
        private var touchSwipeX: Float = 0f
        private var touchDownX: Float = 0f
        private var isTouchDragging: Boolean = false
        private val swipeSpringDurationMs = 280L
        private var isSwipeSpringing: Boolean = false
        private var swipeSpringStartX: Float = 0f
        private var swipeSpringStartMs: Long = 0L
        private var tiltX: Float = 0f
        private var tiltY: Float = 0f
        private var basePitch: Float = 0f
        private var baseRoll: Float = 0f
        private var hasTiltBaseline: Boolean = false
        private var lastGyroRedrawMs: Long = 0L
        private var isGyroRegistered: Boolean = false
        private val rotationMatrix = FloatArray(9)
        private val orientationAngles = FloatArray(3)

        private val sensorManager by lazy {
            getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        }
        private val gyroListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (!isVisible || !::config.isInitialized || !config.parallaxEnabled || !config.gyroParallaxEnabled) {
                    return
                }
                if (powerManager?.isPowerSaveMode == true) return
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                SensorManager.getOrientation(rotationMatrix, orientationAngles)
                val pitch = orientationAngles[1]
                val roll = orientationAngles[2]
                if (!hasTiltBaseline) {
                    basePitch = pitch
                    baseRoll = roll
                    hasTiltBaseline = true
                    return
                }
                // Slowly re-center baseline so natural viewing angles stay balanced
                basePitch += (pitch - basePitch) * 0.02f
                baseRoll += (roll - baseRoll) * 0.02f

                val maxAngle = 0.35f // ~20 deg
                val targetX = ((roll - baseRoll) / maxAngle).coerceIn(-1f, 1f)
                val targetY = ((pitch - basePitch) / maxAngle).coerceIn(-1f, 1f)
                val nextX = tiltX + (targetX - tiltX) * 0.25f
                val nextY = tiltY + (targetY - tiltY) * 0.25f

                val delta = abs(nextX - tiltX) + abs(nextY - tiltY)
                tiltX = nextX
                tiltY = nextY
                val now = SystemClock.elapsedRealtime()
                if (delta > 0.005f && now - lastGyroRedrawMs >= 32L && !isUnlockAnimating) {
                    lastGyroRedrawMs = now
                    drawWallpaper()
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        private val keyguardManager by lazy {
            getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }
        private val powerManager by lazy {
            getSystemService(Context.POWER_SERVICE) as? PowerManager
        }
        private val lockStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (!::config.isInitialized) return
                when (intent?.action) {
                    Intent.ACTION_USER_PRESENT -> {
                        if (isWakeAnimating && config.unlockTransitionEnabled) {
                            wakeHandoffElapsedMs = if (wakeStartNanos > 0L) {
                                ((System.nanoTime() - wakeStartNanos) / 1_000_000f).coerceAtLeast(0f)
                            } else 0f
                            wakeHandoffActive = true
                        }
                        stopWakeLoop()
                        pendingWakeOnVisible = false
                        triggerUnlockTransition()
                        handler.removeCallbacks(updateRunnable)
                        if (isUnlockAnimating || isWakeAnimating) {
                            scheduleNextUpdate()
                        } else {
                            handler.post(updateRunnable)
                        }
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        if (isVisible) {
                            updateGyroRegistration()
                            triggerWakeAnimation()
                        } else {
                            pendingWakeOnVisible = true
                        }
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        if (powerManager?.isPowerSaveMode == true) {
                            stopWakeLoop()
                            stopMotionLoop()
                            unregisterGyroSensor()
                        } else if (isVisible) {
                            updateGyroRegistration()
                        }
                        drawWallpaper()
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        isUnlockAnimating = false
                        isSwipeSpringing = false
                        touchSwipeX = 0f
                        stopWakeLoop()
                        stopMotionLoop()
                        lastWakeTriggerMs = 0L
                        lastUnlockTriggerMs = 0L
                        wakeHandoffActive = false
                        unregisterGyroSensor()
                        handler.removeCallbacks(updateRunnable)
                        handler.removeCallbacks(midnightRunnable)
                        pendingWakeOnVisible = true
                        wasLocked = true
                    }
                    Intent.ACTION_USER_UNLOCKED -> {
                        registerPrefsListeners()
                        loadConfigAndBitmaps()
                    }
                }
                if (intent?.action != Intent.ACTION_SCREEN_OFF &&
                    intent?.action != Intent.ACTION_USER_PRESENT &&
                    intent?.action != PowerManager.ACTION_POWER_SAVE_MODE_CHANGED &&
                    (config.liveDisplayTarget != "both" || isUnlockAnimating || isWakeAnimating)
                ) {
                    drawWallpaper()
                    if (isUnlockAnimating || isWakeAnimating) {
                        handler.removeCallbacks(updateRunnable)
                        scheduleNextUpdate()
                    }
                }
            }
        }

        private val handler = Handler(Looper.getMainLooper())
        private val updateRunnable = object : Runnable {
            override fun run() {
                drawWallpaper()
                if (isVisible) {
                    scheduleNextUpdate()
                }
            }
        }

        private val midnightRunnable = object : Runnable {
            override fun run() {
                drawWallpaper()
                if (isVisible && config.showDate) {
                    handler.postDelayed(this, 24 * 60 * 60 * 1000L)
                }
            }
        }

        private fun registerPrefsListeners() {
            if (!dePrefsRegistered) {
                val deCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    createDeviceProtectedStorageContext()
                } else this@DepthWallpaperService
                deCtx.getSharedPreferences(WallpaperConfig.PREFS_NAME, Context.MODE_PRIVATE)
                    .registerOnSharedPreferenceChangeListener(this)
                dePrefsRegistered = true
            }
            val unlocked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                getSystemService(android.os.UserManager::class.java)?.isUserUnlocked ?: true
            } else true
            if (unlocked && !cePrefsRegistered) {
                try {
                    getSharedPreferences(WallpaperConfig.PREFS_NAME, Context.MODE_PRIVATE)
                        .registerOnSharedPreferenceChangeListener(this)
                    cePrefsRegistered = true
                } catch (_: Exception) {
                }
            }
        }

        private fun unregisterPrefsListeners() {
            if (dePrefsRegistered) {
                try {
                    val deCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        createDeviceProtectedStorageContext()
                    } else this@DepthWallpaperService
                    deCtx.getSharedPreferences(WallpaperConfig.PREFS_NAME, Context.MODE_PRIVATE)
                        .unregisterOnSharedPreferenceChangeListener(this)
                } catch (_: Exception) {
                }
                dePrefsRegistered = false
            }
            if (cePrefsRegistered) {
                try {
                    getSharedPreferences(WallpaperConfig.PREFS_NAME, Context.MODE_PRIVATE)
                        .unregisterOnSharedPreferenceChangeListener(this)
                } catch (_: Exception) {
                }
                cePrefsRegistered = false
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            setTouchEventsEnabled(true)
            registerPrefsListeners()
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_UNLOCKED)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            androidx.core.content.ContextCompat.registerReceiver(
                this@DepthWallpaperService,
                lockStateReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            loadConfigAndBitmaps()
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder?) {
            super.onSurfaceDestroyed(holder)
            stopWakeLoop()
            stopMotionLoop()
            unregisterGyroSensor()
            handler.removeCallbacks(updateRunnable)
            handler.removeCallbacks(midnightRunnable)
            loadJob?.cancel()
            loadJob = null
        }

        override fun onDestroy() {
            super.onDestroy()
            stopWakeLoop()
            stopMotionLoop()
            unregisterGyroSensor()
            try {
                unregisterReceiver(lockStateReceiver)
            } catch (_: Exception) {
            }
            unregisterPrefsListeners()
            handler.removeCallbacksAndMessages(null)
            loadJob?.cancel()
            serviceScope.cancel()
            recycleBitmaps()
            ClockGlassRenderer.clearCache()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.isVisible = visible
            if (visible) {
                loadConfigAndBitmaps()
                updateGyroRegistration()
                if (pendingWakeOnVisible) {
                    pendingWakeOnVisible = false
                    triggerWakeAnimation()
                }
                drawWallpaper()
                handler.removeCallbacks(updateRunnable)
                handler.removeCallbacks(midnightRunnable)
                scheduleNextUpdate()
                if (config.showDate) scheduleMidnightUpdate()
            } else {
                isUnlockAnimating = false
                isSwipeSpringing = false
                touchSwipeX = 0f
                stopWakeLoop()
                stopMotionLoop()
                unregisterGyroSensor()
                handler.removeCallbacks(updateRunnable)
                handler.removeCallbacks(midnightRunnable)
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            swipeOffsetX = ((xOffset - 0.5f) * 2f).coerceIn(-1f, 1f)
            if (isVisible && ::config.isInitialized && config.parallaxEnabled && !isUnlockAnimating) {
                drawWallpaper()
            }
        }

        override fun onTouchEvent(event: MotionEvent?) {
            super.onTouchEvent(event)
            if (event == null || !isVisible || !::config.isInitialized || !config.parallaxEnabled) return
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.x
                    isTouchDragging = true
                    isSwipeSpringing = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isTouchDragging && canvasWidth > 0) {
                        val dx = event.x - touchDownX
                        touchSwipeX = (dx / (canvasWidth * 0.45f)).coerceIn(-1f, 1f)
                        if (!isUnlockAnimating) drawWallpaper()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isTouchDragging = false
                    if (abs(touchSwipeX) > 0.01f) {
                        if (powerManager?.isPowerSaveMode == true) {
                            touchSwipeX = 0f
                            if (!isUnlockAnimating) drawWallpaper()
                        } else {
                            swipeSpringStartX = touchSwipeX
                            swipeSpringStartMs = SystemClock.elapsedRealtime()
                            isSwipeSpringing = true
                            if (!isUnlockAnimating) drawWallpaper()
                            handler.removeCallbacks(updateRunnable)
                            scheduleNextUpdate()
                        }
                    } else {
                        touchSwipeX = 0f
                    }
                }
            }
        }

        private fun triggerUnlockTransition() {
            if (!::config.isInitialized || !config.unlockTransitionEnabled) return
            if (powerManager?.isPowerSaveMode == true) return
            val now = SystemClock.elapsedRealtime()
            if (isUnlockAnimating || now - lastUnlockTriggerMs < 650L) return
            lastUnlockTriggerMs = now
            isUnlockAnimating = true
            unlockAnimStartMs = now
        }

        private fun triggerWakeAnimation() {
            if (!::config.isInitialized) return
            val hasBgWake = config.wakeWallpaperMotion != "off"
            val hasFgWake = config.wakeSubjectMotion != "off" && (config.wakeSubjectMotion != "sync" || hasBgWake)
            val hasCustomTextWake = config.customTextEnabled && config.customText.isNotBlank() && config.customTextAnimStyle != "off"
            if (config.wakeClockStyle == "off" && !hasBgWake && !hasFgWake && !hasCustomTextWake) return
            if (powerManager?.isPowerSaveMode == true) return
            val isLockedNow = keyguardManager?.isKeyguardLocked == true
            if (!isLockedNow) return
            // Screen-on and visibility can both fire: don't restart mid-wake
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastWakeTriggerMs < 1500L) return
            lastWakeTriggerMs = nowMs
            stopWakeLoop()
            isWakeAnimating = true
            wakeStartNanos = 0L
            wakeFrameNanos = 0L
            wakeLoopStartNanos = 0L
            setSurfaceFrameRate(120f)
            Choreographer.getInstance().postFrameCallback(wakeFrameCallback)
        }

        private fun updateGyroRegistration() {
            val wantGyro = isVisible &&
                ::config.isInitialized &&
                config.parallaxEnabled &&
                config.gyroParallaxEnabled &&
                powerManager?.isPowerSaveMode != true
            if (wantGyro && !isGyroRegistered) {
                val mgr = sensorManager ?: return
                val sensor = mgr.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                    ?: mgr.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                    ?: return
                hasTiltBaseline = false
                isGyroRegistered = mgr.registerListener(gyroListener, sensor, SensorManager.SENSOR_DELAY_GAME)
            } else if (!wantGyro && isGyroRegistered) {
                unregisterGyroSensor()
            }
        }

        private fun unregisterGyroSensor() {
            if (isGyroRegistered) {
                sensorManager?.unregisterListener(gyroListener)
                isGyroRegistered = false
            }
            hasTiltBaseline = false
            tiltX = 0f
            tiltY = 0f
        }

        override fun onSurfaceCreated(holder: SurfaceHolder?) {
            super.onSurfaceCreated(holder)
            currentSurfaceFps = -1f
            val frame = holder?.surfaceFrame
            if (frame != null && frame.width() > 0 && frame.height() > 0) {
                this.canvasWidth = frame.width()
                this.canvasHeight = frame.height()
            }
            loadConfigAndBitmaps()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            currentSurfaceFps = -1f
            this.canvasWidth = width
            this.canvasHeight = height
            loadConfigAndBitmaps()
            drawWallpaper()
            if (isVisible) {
                handler.removeCallbacks(updateRunnable)
                scheduleNextUpdate()
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder?) {
            super.onSurfaceRedrawNeeded(holder)
            loadConfigAndBitmaps()
            drawWallpaper()
        }

        private var prefsReloadRunnable: Runnable? = null

        override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
            prefsReloadRunnable?.let { handler.removeCallbacks(it) }
            val r = Runnable {
                prefsReloadRunnable = null
                loadConfigAndBitmaps()
                updateGyroRegistration()
                drawWallpaper()
            }
            prefsReloadRunnable = r
            handler.postDelayed(r, 40L)
        }

        private fun resolveClockTypeface(): Typeface {
            val name = config.fontFamily
            if (cachedClockFontName != name || cachedClockTypeface == null) {
                cachedClockFontName = name
                cachedClockTypeface = FontHelper.getTypeface(this@DepthWallpaperService, name)
            }
            return cachedClockTypeface!!
        }

        private fun resolveDateTypeface(): Typeface {
            val name = config.dateFont
            if (cachedDateFontName != name || cachedDateTypeface == null) {
                cachedDateFontName = name
                cachedDateTypeface = FontHelper.getTypeface(this@DepthWallpaperService, name)
            }
            return cachedDateTypeface!!
        }

        private fun resolveCustomTextTypeface(): Typeface {
            val name = config.customTextFont
            if (cachedCustomTextFontName != name || cachedCustomTextTypeface == null) {
                cachedCustomTextFontName = name
                cachedCustomTextTypeface = FontHelper.getTypeface(this@DepthWallpaperService, name)
            }
            return cachedCustomTextTypeface!!
        }

        private fun loadConfigAndBitmaps() {
            config = WallpaperConfig.fromSharedPreferences(this@DepthWallpaperService)
            setupPaints()

            if (canvasWidth <= 0 || canvasHeight <= 0) return

            val settings = AppSettings.load(this@DepthWallpaperService)
            val qualityPreset = settings.qualityPreset
            val effectivePreset = settings.effectiveQualityPreset(this@DepthWallpaperService)
            cachedEffectiveQualityPreset = effectivePreset
            val activeStickerPaths = config.stickers.map { it.imagePath }.toSet()
            val stickerIterator = stickerBitmaps.entries.iterator()
            while (stickerIterator.hasNext()) {
                val entry = stickerIterator.next()
                if (entry.key !in activeStickerPaths) {
                    stickerIterator.remove()
                }
            }
            val missingStickerPaths = activeStickerPaths.filter {
                val bmp = stickerBitmaps[it]
                bmp == null || bmp.isRecycled
            }
            val (targetW, targetH) = BitmapLoader.resolveQualitySize(this@DepthWallpaperService, canvasWidth, canvasHeight)
            val useInpaintedCandidate = config.depthEnabled &&
                config.parallaxEnabled &&
                !config.foregroundPath.isNullOrEmpty() &&
                !config.inpaintedBackgroundPath.isNullOrEmpty()
            val targetBgPath = if (useInpaintedCandidate) config.inpaintedBackgroundPath else config.backgroundPath
            val fallbackBgPath = config.backgroundPath
            val targetHomeBgPath = config.homeBackgroundPath
            val targetFgPath = if (config.depthEnabled) config.foregroundPath else null
            val allowRelief = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                effectivePreset != "low" &&
                effectivePreset != "battery_saver"
            val targetDepthPath = if (
                allowRelief &&
                config.depthEnabled &&
                !config.depthMapPath.isNullOrEmpty()
            ) {
                config.depthMapPath
            } else null
            val qualityChanged = loadedQualityPreset != qualityPreset
            val revisionChanged = config.wallpaperRevision != 0L && config.wallpaperRevision != loadedRevision

            // Always clear any layer that is no longer present in the new wallpaper config
            // (drop refs on API 26+ instead of immediate recycle() so RenderThread stays safe).
            if (targetBgPath.isNullOrEmpty() && backgroundBitmap != null) {
                depthParallaxRenderer.release()
                backgroundBitmap = null
                blurBackgroundBitmap = null
                loadedBgPath = null
            }
            if (targetHomeBgPath.isNullOrEmpty() && homeBackgroundBitmap != null) {
                homeBackgroundBitmap = null
                loadedHomeBgPath = null
            }
            if (targetFgPath.isNullOrEmpty() && foregroundBitmap != null) {
                foregroundBitmap = null
                foregroundShadowBitmap = null
                loadedFgPath = null
            }
            if (targetDepthPath.isNullOrEmpty() && depthMapBitmap != null) {
                depthParallaxRenderer.release()
                depthMapBitmap = null
                loadedDepthPath = null
            }

            val needBg = (revisionChanged || backgroundBitmap == null || backgroundBitmap?.isRecycled == true ||
                loadedBgPath != targetBgPath || loadedWidth != targetW || loadedHeight != targetH || qualityChanged) &&
                !targetBgPath.isNullOrEmpty()
            val needHomeBg = (revisionChanged || homeBackgroundBitmap == null || homeBackgroundBitmap?.isRecycled == true ||
                loadedHomeBgPath != targetHomeBgPath || loadedWidth != targetW || loadedHeight != targetH || qualityChanged) &&
                !targetHomeBgPath.isNullOrEmpty()
            val needFg = (revisionChanged || foregroundBitmap == null || foregroundBitmap?.isRecycled == true ||
                loadedFgPath != targetFgPath || loadedWidth != targetW || loadedHeight != targetH || qualityChanged) &&
                !targetFgPath.isNullOrEmpty()
            val needDepth = (revisionChanged || depthMapBitmap == null || depthMapBitmap?.isRecycled == true ||
                loadedDepthPath != targetDepthPath || qualityChanged) &&
                !targetDepthPath.isNullOrEmpty()

            if (!needBg && !needHomeBg && !needFg && !needDepth && missingStickerPaths.isEmpty()) {
                loadedRevision = config.wallpaperRevision
                return
            }

            if (loadJob?.isActive == true &&
                loadingBgPath == targetBgPath &&
                loadingHomeBgPath == targetHomeBgPath &&
                loadingFgPath == targetFgPath &&
                loadingDepthPath == targetDepthPath &&
                loadingWidth == targetW &&
                loadingHeight == targetH &&
                loadingQualityPreset == qualityPreset &&
                loadingRevision == config.wallpaperRevision
            ) {
                return
            }

            loadingBgPath = targetBgPath
            loadingHomeBgPath = targetHomeBgPath
            loadingFgPath = targetFgPath
            loadingDepthPath = targetDepthPath
            loadingWidth = targetW
            loadingHeight = targetH
            loadingQualityPreset = qualityPreset
            loadingRevision = config.wallpaperRevision

            loadJob?.cancel()
            val density = resources.displayMetrics.density
            loadJob = serviceScope.launch {
                var newBg: Bitmap? = null
                var resolvedBgPath: String? = null
                var newBlur: Bitmap? = null
                var newHomeBg: Bitmap? = null
                var newFg: Bitmap? = null
                var newDepth: Bitmap? = null
                var newShadow: Bitmap? = null
                var newShadowOffsetX = 0f
                var newShadowOffsetY = 0f
                val loadedStickers = HashMap<String, Bitmap>()
                try {
                    if (needBg) {
                        val effectiveBgPath = if (useInpaintedCandidate && !targetBgPath.isNullOrEmpty() && File(targetBgPath).exists()) {
                            targetBgPath
                        } else fallbackBgPath
                        resolvedBgPath = effectiveBgPath
                        newBg = BitmapLoader.loadOptimizedBitmap(effectiveBgPath, targetW, targetH)
                    }
                    newBlur = if (needBg && newBg != null && effectivePreset == "high") {
                        DepthParallaxRenderer.createQuarterResBlur(newBg)
                    } else null

                    if (needHomeBg) {
                        newHomeBg = BitmapLoader.loadOptimizedBitmap(
                            targetHomeBgPath,
                            targetW,
                            targetH,
                            preferredConfig = Bitmap.Config.RGB_565
                        )
                    }

                    if (needFg) {
                        newFg = BitmapLoader.loadOptimizedBitmap(targetFgPath, targetW, targetH)
                    }

                    if (needDepth && !targetDepthPath.isNullOrEmpty() && File(targetDepthPath).exists()) {
                        newDepth = BitmapLoader.loadOptimizedBitmap(targetDepthPath, 720, 1280)
                    }

                    for (sPath in missingStickerPaths) {
                        try {
                            val file = File(sPath)
                            if (!file.exists()) continue
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(sPath, bounds)
                            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                            var sample = 1
                            while (bounds.outWidth / sample > 768 || bounds.outHeight / sample > 768) {
                                sample *= 2
                            }
                            BitmapFactory.decodeFile(
                                sPath,
                                BitmapFactory.Options().apply { inSampleSize = sample }
                            )?.let { loadedStickers[sPath] = it }
                        } catch (_: Exception) {
                        }
                    }

                    if (newFg != null) {
                        try {
                            val qW = (newFg.width / 4).coerceAtLeast(1)
                            val qH = (newFg.height / 4).coerceAtLeast(1)
                            val smallFg = Bitmap.createScaledBitmap(newFg, qW, qH, true)
                            val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                maskFilter = BlurMaskFilter((12f * density * 0.25f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                            }
                            val offsetXY = IntArray(2)
                            newShadow = smallFg.extractAlpha(blurPaint, offsetXY)
                            newShadowOffsetX = offsetXY[0] * 4f
                            newShadowOffsetY = offsetXY[1] * 4f + 4f * density
                            if (smallFg !== newFg) smallFg.recycle()
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to create foreground shadow", e)
                        }
                    }

                    withContext(Dispatchers.Main) {
                        val (currentTargetW, currentTargetH) = BitmapLoader.resolveQualitySize(
                            this@DepthWallpaperService, canvasWidth, canvasHeight
                        )
                        if (targetW != currentTargetW || targetH != currentTargetH) {
                            return@withContext
                        }
                        if (needBg || needDepth) {
                            depthParallaxRenderer.release()
                        }
                        if (needBg) {
                            backgroundBitmap = newBg
                            blurBackgroundBitmap = newBlur
                            loadedBgPath = if (newBg != null) resolvedBgPath else null
                        }
                        if (needHomeBg) {
                            homeBackgroundBitmap = newHomeBg
                            loadedHomeBgPath = if (newHomeBg != null) targetHomeBgPath else null
                        }
                        if (needFg) {
                            foregroundBitmap = newFg
                            foregroundShadowBitmap = newShadow
                            shadowOffsetX = newShadowOffsetX
                            shadowOffsetY = newShadowOffsetY
                            shadowSrcWidth = (newFg?.width ?: 0)
                            shadowSrcHeight = (newFg?.height ?: 0)
                            loadedFgPath = if (newFg != null) targetFgPath else null
                        }
                        if (needDepth) {
                            depthMapBitmap = newDepth
                            loadedDepthPath = if (newDepth != null) targetDepthPath else null
                        }
                        if (loadedStickers.isNotEmpty()) {
                            stickerBitmaps.putAll(loadedStickers)
                        }
                        loadedWidth = targetW
                        loadedHeight = targetH
                        loadedQualityPreset = qualityPreset
                        loadedRevision = config.wallpaperRevision
                        if (needBg || needHomeBg) {
                            cachedWallpaperColors = null
                            cachedColorsKey = null
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                                notifyColorsChanged()
                            }
                        }
                        drawWallpaper()
                    }
                } finally {
                    withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                        if (loadingWidth == targetW && loadingHeight == targetH) {
                            loadingWidth = 0
                            loadingHeight = 0
                        }
                    }
                }
            }
        }

        override fun onComputeColors(): WallpaperColors? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return super.onComputeColors()
            val homeBmp = homeBackgroundBitmap?.takeIf { !it.isRecycled }
            val bgBmp = backgroundBitmap?.takeIf { !it.isRecycled }
            val sourceBmp = homeBmp ?: bgBmp ?: return super.onComputeColors()
            val key = if (homeBmp != null) "home:$loadedHomeBgPath" else "bg:$loadedBgPath"
            if (key == cachedColorsKey && cachedWallpaperColors != null) {
                return cachedWallpaperColors
            }
            return try {
                WallpaperColors.fromBitmap(sourceBmp).also {
                    cachedColorsKey = key
                    cachedWallpaperColors = it
                }
            } catch (_: Exception) {
                super.onComputeColors()
            }
        }

        private fun setupPaints() {
            val density = resources.displayMetrics.density
            val tf = resolveClockTypeface()
            // Warm date typeface cache too if date or custom text is enabled
            if (config.showDate) {
                resolveDateTypeface()
            }
            if (config.customTextEnabled) {
                resolveCustomTextTypeface()
            }

            clockPaint.apply {
                color = config.fontColor
                textSize = config.fontSize * canvasWidth
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                typeface = tf
                letterSpacing = config.letterSpacing / 100f
                alpha = (config.textOpacity * 255).toInt()

                if (config.shadowEnabled) {
                    setShadowLayer(8f * density, 0f, 4f * density, Color.BLACK)
                } else {
                    clearShadowLayer()
                }
            }

            strokePaint.apply {
                color = if (config.strokeEnabled) config.strokeColor else Color.BLACK
                textSize = config.fontSize * canvasWidth
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                style = Paint.Style.STROKE
                val strokeDp = (if (config.strokeEnabled) config.strokeWidth else 0f) + (if (config.edgeStrokeEnabled) 2f else 0f)
                strokeWidth = strokeDp * density
                typeface = tf
                letterSpacing = clockPaint.letterSpacing
            }
        }

        private fun recycleBitmaps() {
            backgroundBitmap = null
            blurBackgroundBitmap = null
            homeBackgroundBitmap = null
            foregroundBitmap = null
            foregroundShadowBitmap = null
            depthMapBitmap = null
            depthParallaxRenderer.release()
            loadedDepthPath = null
            stickerBitmaps.clear()
            loadedBgPath = null
            loadedHomeBgPath = null
            loadedFgPath = null
            loadedWidth = 0
            loadedHeight = 0
            loadedRevision = -1L
        }

        private fun shouldAnimateNow(): Boolean {
            if (!isVisible || !::config.isInitialized) return false
            if (!config.animatedGradientEnabled && !config.glassShimmerEnabled) return false
            // Respect Android Battery Saver — pause animations automatically
            if (powerManager?.isPowerSaveMode == true) return false
            val isLocked = keyguardManager?.isKeyguardLocked ?: false
            // If a separate plain Home wallpaper is active and the phone is unlocked, stay static
            if (!isLocked && homeBackgroundBitmap != null && homeBackgroundBitmap?.isRecycled == false) {
                return false
            }
            return when (config.liveDisplayTarget) {
                "lock" -> isLocked
                "home" -> !isLocked
                else -> true
            }
        }

        private fun getCurrentAnimPhase(): Float {
            if (!shouldAnimateNow()) return 0f
            val durationMs = (5000f / config.animationSpeed.coerceIn(0.25f, 3f)).coerceAtLeast(1500f)
            val elapsed = (System.currentTimeMillis() - animStartTimeMs).toFloat()
            return (elapsed % durationMs) / durationMs
        }

        private fun drawWallpaper() {
            if (!isVisible || canvasWidth <= 0 || canvasHeight <= 0 || surfaceHolder.surface?.isValid != true) return

            val isLocked = keyguardManager?.isKeyguardLocked ?: false
            val needBgNow = !::config.isInitialized ||
                ((!config.backgroundPath.isNullOrEmpty() || !config.inpaintedBackgroundPath.isNullOrEmpty()) &&
                    (backgroundBitmap == null || backgroundBitmap?.isRecycled == true))
            val needHomeBgNow = ::config.isInitialized && !isLocked &&
                !config.homeBackgroundPath.isNullOrEmpty() && (homeBackgroundBitmap == null || homeBackgroundBitmap?.isRecycled == true)
            val needFgNow = ::config.isInitialized && config.depthEnabled &&
                !config.foregroundPath.isNullOrEmpty() && (foregroundBitmap == null || foregroundBitmap?.isRecycled == true)

            if (needBgNow || needHomeBgNow || needFgNow) {
                if (loadJob?.isActive != true) {
                    loadConfigAndBitmaps()
                }
                // Avoid painting a black #121212 + clock frame while the background bitmap is still decoding.
                if (needBgNow || needHomeBgNow) {
                    return
                }
            }

            val canvas = try {
                surfaceHolder.lockHardwareCanvas()
            } catch (_: Exception) {
                surfaceHolder.lockCanvas()
            } ?: return
            try {
                if (wasLocked && !isLocked) {
                    triggerUnlockTransition()
                }
                wasLocked = isLocked

                val baseAnimPhase = getCurrentAnimPhase()
                val nowElapsed = SystemClock.elapsedRealtime()
                val effectiveUnlockDurMs = (unlockDurationMs.toFloat() / config.animationSpeed.coerceIn(0.4f, 2.5f))
                    .toLong().coerceIn(300L, 1500L)
                val unlockProgress = if (isUnlockAnimating) {
                    val elapsed = nowElapsed - unlockAnimStartMs
                    if (elapsed >= effectiveUnlockDurMs) {
                        isUnlockAnimating = false
                        wakeHandoffActive = false
                        1f
                    } else {
                        val t = (elapsed.toFloat() / effectiveUnlockDurMs.toFloat()).coerceIn(0f, 1f)
                        val k = 5.5f
                        val raw = 1f - (1f + k * t) * exp(-k * t)
                        val endVal = 1f - (1f + k) * exp(-k)
                        (raw / endVal).coerceIn(0f, 1f)
                    }
                } else {
                    wakeHandoffActive = false
                    1f
                }

                val handoffBlend = if (wakeHandoffActive && isUnlockAnimating) (1f - unlockProgress).coerceIn(0f, 1f) else 1f
                val effectiveWakeActive = isWakeAnimating || (wakeHandoffActive && isUnlockAnimating)
                if (isWakeAnimating && wakeStartNanos == 0L) wakeStartNanos = wakeFrameNanos
                val wakeElapsedMs = when {
                    isWakeAnimating -> (wakeFrameNanos - wakeStartNanos) / 1_000_000f
                    wakeHandoffActive && isUnlockAnimating -> wakeHandoffElapsedMs
                    else -> 0f
                }
                val speedFactor = if (::config.isInitialized) config.animationSpeed.coerceIn(0.4f, 2.5f) else 1f
                val motionScale = if (::config.isInitialized) config.motionIntensity.coerceIn(0.4f, 1.6f) else 1f
                val bgWakeMode = if (::config.isInitialized) config.wakeWallpaperMotion else "off"
                val rawSubjMode = if (::config.isInitialized) config.wakeSubjectMotion else "sync"
                val fgWakeMode = if (rawSubjMode == "sync") bgWakeMode else rawSubjMode

                val clockDurMs = if (config.wakeClockStyle == "off") 0f else (config.wakeClockDurationMs.coerceIn(500, 5000) / speedFactor)
                val bgWallDurMs = if (bgWakeMode == "off") 0f else (config.wakeWallpaperDurationMs.coerceIn(500, 5000) / speedFactor)
                val fgWallDurMs = when {
                    fgWakeMode == "off" -> 0f
                    rawSubjMode == "sync" -> config.wakeWallpaperDurationMs.coerceIn(500, 5000) / speedFactor
                    else -> config.wakeSubjectDurationMs.coerceIn(500, 5000) / speedFactor
                }
                val hasCustomTextWake = config.customTextEnabled && config.customText.isNotBlank() && config.customTextAnimStyle != "off"
                val customTextDelayMs = if (hasCustomTextWake) config.customTextAnimDelayMs.coerceIn(0, 2000) / speedFactor else 0f
                val customTextDurMs = if (hasCustomTextWake) config.customTextAnimDurationMs.coerceIn(500, 5000) / speedFactor else 0f
                val customTextTotalMs = if (hasCustomTextWake) customTextDelayMs + customTextDurMs else 0f

                val maxWakeDurMs = maxOf(clockDurMs, bgWallDurMs, fgWallDurMs, customTextTotalMs)
                if (isWakeAnimating && wakeElapsedMs >= maxWakeDurMs) isWakeAnimating = false

                val wakeT = if (effectiveWakeActive && clockDurMs > 0f) (wakeElapsedMs / clockDurMs).coerceIn(0f, 1f) else 1f
                val bgWallT = if (effectiveWakeActive && bgWallDurMs > 0f) (wakeElapsedMs / bgWallDurMs).coerceIn(0f, 1f) else 1f
                val fgWallT = if (effectiveWakeActive && fgWallDurMs > 0f) (wakeElapsedMs / fgWallDurMs).coerceIn(0f, 1f) else 1f
                val customTextT = if (effectiveWakeActive && hasCustomTextWake && customTextDurMs > 0f) {
                    ((wakeElapsedMs - customTextDelayMs) / customTextDurMs).coerceIn(0f, 1f)
                } else 1f

                // Quartic ease-out: quick start, long gentle settle
                val invWake = 1f - wakeT
                val easedWake = 1f - invWake * invWake * invWake * invWake
                val invBg = 1f - bgWallT
                val easedBg = 1f - invBg * invBg * invBg * invBg
                val invFg = 1f - fgWallT
                val easedFg = 1f - invFg * invFg * invFg * invFg

                if (isSwipeSpringing) {
                    val elapsed = nowElapsed - swipeSpringStartMs
                    if (elapsed >= swipeSpringDurationMs) {
                        isSwipeSpringing = false
                        touchSwipeX = 0f
                    } else {
                        val t = (elapsed.toFloat() / swipeSpringDurationMs.toFloat()).coerceIn(0f, 1f)
                        touchSwipeX = (swipeSpringStartX * exp(-7.0f * t) * cos(6.0f * t)).coerceIn(-1f, 1f)
                    }
                }

                val density = resources.displayMetrics.density
                val parallaxActive = ::config.isInitialized && config.parallaxEnabled
                val strength = if (parallaxActive) config.parallaxStrength.coerceIn(0.2f, 1.0f) else 0f
                val maxShiftPx = 22f * density * strength
                val activeSwipe = if (isLocked) 0f else (swipeOffsetX + touchSwipeX).coerceIn(-1f, 1f)
                val glintSync = if (::config.isInitialized && config.liquidGlassClockEnabled && config.glassShimmerEnabled) {
                    val unlockGlint = if (isUnlockAnimating) (1f - unlockProgress) * 0.25f else 0f
                    tiltX * 0.18f + activeSwipe * 0.12f + unlockGlint
                } else {
                    0f
                }
                val animPhase = ((baseAnimPhase + glintSync) % 1f + 1f) % 1f
                val combinedX = (activeSwipe + tiltX * 0.85f).coerceIn(-1f, 1f)
                val combinedY = (tiltY * 0.85f).coerceIn(-1f, 1f)
                val shiftX = combinedX * maxShiftPx
                val shiftY = combinedY * maxShiftPx
                val parallaxScalePad = if (parallaxActive) 0.08f * strength else 0f

                val settleProgress = if (isUnlockAnimating) (1f - unlockProgress) * motionScale else 0f
                val bgAnimActive = effectiveWakeActive && bgWallT < 1f
                val fgAnimActive = effectiveWakeActive && fgWallT < 1f
                val bgRem = (1f - easedBg) * motionScale * handoffBlend
                val fgRem = (1f - easedFg) * motionScale * handoffBlend

                val wakeBgExtra = when (bgWakeMode) {
                    "zoom_out" -> if (bgAnimActive) 0.055f * bgRem else 0f
                    "drift", "drift_right", "rise", "drop" -> if (bgAnimActive) 0.055f * bgRem else 0f
                    "tilt_cw", "tilt_ccw" -> if (bgAnimActive) 0.075f * bgRem else 0f
                    "fade_in" -> if (bgAnimActive) 0.032f * bgRem else 0f
                    "zoom_in" -> when {
                        bgAnimActive -> 0.042f * easedBg
                        isLocked -> 0.042f
                        isUnlockAnimating -> 0.042f * (1f - unlockProgress).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    else -> 0f
                }
                val wakeFgExtra = if (rawSubjMode == "sync") wakeBgExtra else when (fgWakeMode) {
                    "zoom_out" -> if (fgAnimActive) 0.055f * fgRem else 0f
                    "drift", "drift_right", "rise", "drop" -> if (fgAnimActive) 0.055f * fgRem else 0f
                    "tilt_cw", "tilt_ccw" -> if (fgAnimActive) 0.075f * fgRem else 0f
                    "fade_in" -> if (fgAnimActive) 0.032f * fgRem else 0f
                    "zoom_in" -> when {
                        fgAnimActive -> 0.042f * easedFg
                        isLocked -> 0.042f
                        isUnlockAnimating -> 0.042f * (1f - unlockProgress).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    else -> 0f
                }

                val wakeBgShiftX = when {
                    bgAnimActive && bgWakeMode == "drift" -> -18f * density * bgRem
                    bgAnimActive && bgWakeMode == "drift_right" -> 18f * density * bgRem
                    else -> 0f
                }
                val wakeBgShiftY = when {
                    bgAnimActive && (bgWakeMode == "drift" || bgWakeMode == "drift_right") -> 10f * density * bgRem
                    bgAnimActive && bgWakeMode == "rise" -> 20f * density * bgRem
                    bgAnimActive && bgWakeMode == "drop" -> -20f * density * bgRem
                    else -> 0f
                }
                val wakeBgRotateDeg = when {
                    bgAnimActive && bgWakeMode == "tilt_cw" -> 2.4f * bgRem
                    bgAnimActive && bgWakeMode == "tilt_ccw" -> -2.4f * bgRem
                    else -> 0f
                }
                val wakeBgAlpha = if (bgAnimActive && bgWakeMode == "fade_in") {
                    (0.15f + 0.85f * easedBg).coerceIn(0f, 1f)
                } else 1f

                val wakeFgShiftX = if (rawSubjMode == "sync") wakeBgShiftX else when {
                    fgAnimActive && fgWakeMode == "drift" -> -28f * density * fgRem
                    fgAnimActive && fgWakeMode == "drift_right" -> 28f * density * fgRem
                    else -> 0f
                }
                val wakeFgShiftY = if (rawSubjMode == "sync") wakeBgShiftY else when {
                    fgAnimActive && (fgWakeMode == "drift" || fgWakeMode == "drift_right") -> 16f * density * fgRem
                    fgAnimActive && fgWakeMode == "rise" -> 38f * density * fgRem
                    fgAnimActive && fgWakeMode == "drop" -> -32f * density * fgRem
                    else -> 0f
                }
                val wakeFgRotateDeg = if (rawSubjMode == "sync") wakeBgRotateDeg else when {
                    fgAnimActive && fgWakeMode == "tilt_cw" -> 3.0f * fgRem
                    fgAnimActive && fgWakeMode == "tilt_ccw" -> -3.0f * fgRem
                    else -> 0f
                }
                val wakeFgAlpha = if (fgAnimActive && fgWakeMode == "fade_in") {
                    (0.08f + 0.92f * easedFg).coerceIn(0f, 1f)
                } else 1f

                val bgSettleScale = 1f + parallaxScalePad + 0.018f * settleProgress + wakeBgExtra
                val fgSettleScale = 1f + parallaxScalePad + 0.018f * settleProgress + wakeFgExtra

                // Separate Lock vs Home framing interpolation across unlockProgress
                val hasDualFraming = ::config.isInitialized && config.separateHomeFraming
                val framingT = when {
                    !hasDualFraming -> 0f
                    isUnlockAnimating -> unlockProgress.coerceIn(0f, 1.03f)
                    isLocked -> 0f
                    else -> 1f
                }
                val lockScale = if (::config.isInitialized) config.photoScale.coerceIn(1f, 3f) else 1f
                val lockOffX = if (::config.isInitialized) config.photoOffsetX else 0f
                val lockOffY = if (::config.isInitialized) config.photoOffsetY else 0f
                val activePhotoScale = if (hasDualFraming) {
                    val hScale = config.homePhotoScale.coerceIn(1f, 3f)
                    lockScale + (hScale - lockScale) * framingT
                } else lockScale
                val activePhotoOffX = if (hasDualFraming) {
                    lockOffX + (config.homePhotoOffsetX - lockOffX) * framingT
                } else lockOffX
                val activePhotoOffY = if (hasDualFraming) {
                    lockOffY + (config.homePhotoOffsetY - lockOffY) * framingT
                } else lockOffY

                val wakeClockMode = if (::config.isInitialized && effectiveWakeActive && wakeT < 1f) config.wakeClockStyle else "off"
                var clockWakeScaleX = 1f
                var clockWakeScaleY = 1f
                var clockWakeAlpha = 1f
                var clockWakeTranslateY = 0f
                var clockWakeRotateDeg = 0f
                var clockWakePivotTop: Float? = null
                var clockCurtainClipTop: Float? = null
                when (wakeClockMode) {
                    "stretch_down" -> {
                        clockWakeScaleY = 0.38f + 0.62f * easedWake
                        clockWakePivotTop = ClockGlassRenderer.clockTopY(
                            canvasWidth, canvasHeight, config,
                            resolveClockTypeface(),
                            getCurrentTime()
                        )
                    }
                    "curtain" -> {
                        val box = ClockGlassRenderer.clockBox(
                            canvasWidth, canvasHeight, config,
                            resolveClockTypeface(),
                            getCurrentTime()
                        )
                        val pad = 18f * density
                        val fullH = (box.height() + pad * 2f).coerceAtLeast(1f)
                        clockCurtainClipTop = (box.bottom + pad) - fullH * easedWake
                        clockWakeTranslateY = canvasHeight * 0.022f * (1f - easedWake)
                        clockWakeAlpha = (0.45f + 0.55f * easedWake).coerceIn(0f, 1f)
                    }
                    "stretch" -> {
                        val rem = 1f - easedWake
                        clockWakeScaleY = 1f + 0.14f * rem
                        clockWakeScaleX = 1f - 0.05f * rem
                        clockWakeAlpha = (0.65f + 0.35f * easedWake).coerceIn(0f, 1f)
                    }
                    "pop" -> {
                        val rawPop = 1f - 0.18f * exp(-6.5f * wakeT) * cos(7.5f * wakeT)
                        clockWakeScaleX = rawPop
                        clockWakeScaleY = rawPop
                        clockWakeAlpha = (0.35f + 0.65f * (wakeT * 2.2f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
                    }
                    "elastic" -> {
                        val rawBounce = 1f - 0.30f * exp(-5.0f * wakeT) * cos(10.5f * wakeT)
                        clockWakeScaleX = rawBounce
                        clockWakeScaleY = rawBounce
                        clockWakeAlpha = (0.20f + 0.80f * (wakeT * 2.5f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
                    }
                    "rise" -> {
                        val rem = 1f - easedWake
                        clockWakeTranslateY = canvasHeight * 0.038f * rem
                        val s = 0.95f + 0.05f * easedWake
                        clockWakeScaleX = s
                        clockWakeScaleY = s
                        clockWakeAlpha = (0.25f + 0.75f * easedWake).coerceIn(0f, 1f)
                    }
                    "drop" -> {
                        val springY = exp(-5.8f * wakeT) * cos(6.2f * wakeT)
                        clockWakeTranslateY = -canvasHeight * 0.044f * springY
                        val s = 0.96f + 0.04f * easedWake
                        clockWakeScaleX = s
                        clockWakeScaleY = s
                        clockWakeAlpha = (0.20f + 0.80f * (wakeT * 2.2f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
                    }
                    "zoom_focus" -> {
                        val rem = 1f - easedWake
                        val s = 1f + 0.22f * rem
                        clockWakeScaleX = s
                        clockWakeScaleY = s
                        clockWakeAlpha = (0.18f + 0.82f * easedWake).coerceIn(0f, 1f)
                    }
                    "expand_x" -> {
                        val rem = 1f - easedWake
                        clockWakeScaleX = 0.52f + 0.48f * easedWake
                        clockWakeScaleY = 1f + 0.05f * rem
                        clockWakeAlpha = (0.25f + 0.75f * easedWake).coerceIn(0f, 1f)
                    }
                    "swing" -> {
                        val rem = 1f - easedWake
                        clockWakeScaleY = 0.16f + 0.84f * easedWake
                        clockWakeScaleX = 0.94f + 0.06f * easedWake
                        clockWakeRotateDeg = 5.5f * rem
                        clockWakeAlpha = (0.20f + 0.80f * easedWake).coerceIn(0f, 1f)
                    }
                    "tilt" -> {
                        val springDecay = exp(-6.0f * wakeT) * cos(7.0f * wakeT)
                        clockWakeRotateDeg = -3.8f * springDecay
                        val s = 1f - 0.08f * (1f - easedWake)
                        clockWakeScaleX = s
                        clockWakeScaleY = s
                        clockWakeAlpha = (0.4f + 0.6f * easedWake).coerceIn(0f, 1f)
                    }
                    "breathe" -> {
                        val rem = 1f - easedWake
                        val s = 1f + 0.12f * rem
                        clockWakeScaleX = s
                        clockWakeScaleY = s
                        clockWakeAlpha = (0.3f + 0.7f * easedWake).coerceIn(0f, 1f)
                    }
                }
                val wakePivotX = canvasWidth * (if (::config.isInitialized) config.horizontalPos else 0.48f)
                val wakePivotY = clockWakePivotTop ?: canvasHeight * (if (::config.isInitialized) config.verticalPos else 0.24f)

                val homeBg = homeBackgroundBitmap
                val showSeparateHome = !isLocked && homeBg != null && !homeBg.isRecycled

                if (showSeparateHome && !isUnlockAnimating) {
                    drawHomeBackground(canvas, homeBg, shiftX * 0.4f, shiftY * 0.4f, 1f + parallaxScalePad)
                    return
                }

                // Layer 1: Background
                drawBackground(
                    canvas,
                    shiftX * 0.4f + wakeBgShiftX,
                    shiftY * 0.4f + wakeBgShiftY,
                    bgSettleScale,
                    activePhotoScale,
                    activePhotoOffX,
                    activePhotoOffY,
                    wakeBgRotateDeg,
                    wakeBgAlpha
                )

                val target = if (::config.isInitialized) config.liveDisplayTarget else "both"
                val showDepthClock = when (target) {
                    "lock" -> isLocked
                    "home" -> !isLocked
                    else -> true
                }
                val fadingOutLockClock = isUnlockAnimating && target == "lock" && !isLocked
                val clockAlpha = (if (fadingOutLockClock) (1f - unlockProgress).coerceIn(0f, 1f) else 1f) * clockWakeAlpha
                if (showDepthClock || fadingOutLockClock) {
                    val splitDepth = ::config.isInitialized && config.depthEnabled && config.depthMode != "Standard"
                    val clockShiftX = shiftX * 0.7f
                    val clockShiftY = shiftY * 0.7f

                    val drawClockPassTransformed: (ClockDrawPass) -> Unit = { pass ->
                        if (clockAlpha < 0.999f) {
                            canvas.saveLayerAlpha(
                                0f, 0f, canvasWidth.toFloat(), canvasHeight.toFloat(),
                                (clockAlpha * 255).toInt().coerceIn(0, 255)
                            )
                        }
                        canvas.save()
                        clockCurtainClipTop?.let { clipTop ->
                            canvas.clipRect(0f, clipTop, canvasWidth.toFloat(), canvasHeight.toFloat())
                        }
                        canvas.translate(clockShiftX, clockShiftY + clockWakeTranslateY)
                        if (clockWakeRotateDeg != 0f) {
                            canvas.rotate(clockWakeRotateDeg, wakePivotX, wakePivotY)
                        }
                        if (clockWakeScaleX != 1f || clockWakeScaleY != 1f) {
                            canvas.scale(clockWakeScaleX, clockWakeScaleY, wakePivotX, wakePivotY)
                        }
                        drawClock(canvas, pass, animPhase)
                        canvas.restore()
                        if (clockAlpha < 0.999f) canvas.restore()
                    }
                    drawClockPassTransformed(if (splitDepth) ClockDrawPass.BACK_ONLY else ClockDrawPass.ALL)

                    if (::config.isInitialized && config.stickers.any { it.layer == "behind_subject" }) {
                        canvas.save()
                        canvas.translate(shiftX * 0.85f, shiftY * 0.85f)
                        ClockGlassRenderer.drawStickersLayer(
                            canvas, canvasWidth, canvasHeight, config.stickers, "behind_subject", ::resolveStickerBitmap
                        )
                        canvas.restore()
                    }
                    // Layer 3: Subject PNG / Foreground Cutout
                    if (::config.isInitialized && config.depthEnabled) {
                        drawForeground(
                            canvas,
                            shiftX * 0.48f + wakeFgShiftX,
                            shiftY * 0.48f + wakeFgShiftY,
                            fgSettleScale,
                            activePhotoScale,
                            activePhotoOffX,
                            activePhotoOffY,
                            wakeFgRotateDeg,
                            wakeFgAlpha
                        )
                    }

                    if (splitDepth) {
                        drawClockPassTransformed(ClockDrawPass.FRONT_ONLY)
                    }
                    if (::config.isInitialized && config.stickers.any { it.layer == "in_front" }) {
                        canvas.save()
                        canvas.translate(shiftX * 1.2f, shiftY * 1.2f)
                        ClockGlassRenderer.drawStickersLayer(
                            canvas, canvasWidth, canvasHeight, config.stickers, "in_front", ::resolveStickerBitmap
                        )
                        canvas.restore()
                    }
                    if (::config.isInitialized && config.showDate) {
                        if (clockAlpha < 0.999f) {
                            canvas.saveLayerAlpha(
                                0f, 0f, canvasWidth.toFloat(), canvasHeight.toFloat(),
                                (clockAlpha * 255).toInt().coerceIn(0, 255)
                            )
                        }
                        canvas.save()
                        canvas.translate(clockShiftX, clockShiftY)
                        drawDate(canvas, animPhase)
                        canvas.restore()
                        if (clockAlpha < 0.999f) canvas.restore()
                    }
                    if (::config.isInitialized && config.customTextEnabled && config.customText.isNotBlank()) {
                        val batteryPct = if (config.customText.contains("{BATTERY}", ignoreCase = true)) {
                            if (lastBatteryReadMs == 0L || nowElapsed - lastBatteryReadMs >= 30_000L) {
                                cachedBatteryPct = ClockGlassRenderer.readBatteryPercent(this@DepthWallpaperService)
                                lastBatteryReadMs = nowElapsed
                            }
                            cachedBatteryPct
                        } else null
                        val customTypeface = resolveCustomTextTypeface()
                        val customFadeAlpha = if (fadingOutLockClock) (1f - unlockProgress).coerceIn(0f, 1f) else 1f
                        if (customFadeAlpha < 0.999f) {
                            canvas.saveLayerAlpha(
                                0f, 0f, canvasWidth.toFloat(), canvasHeight.toFloat(),
                                (customFadeAlpha * 255).toInt().coerceIn(0, 255)
                            )
                        }
                        canvas.save()
                        canvas.translate(clockShiftX, clockShiftY)
                        ClockGlassRenderer.drawCustomTextLayer(
                            canvas = canvas,
                            canvasWidth = canvasWidth,
                            canvasHeight = canvasHeight,
                            density = density,
                            rawText = config.customText,
                            config = config,
                            typeface = customTypeface,
                            backgroundBitmap = backgroundBitmap,
                            batteryPercent = batteryPct,
                            animPhase = animPhase,
                            animProgress = customTextT
                        )
                        canvas.restore()
                        if (customFadeAlpha < 0.999f) canvas.restore()
                    }
                } else if (::config.isInitialized && config.depthEnabled) {
                    // When clock is hidden on Home (e.g. Lock-only target without separate Home wallpaper),
                    // still draw the subject cutout so the inpainted background never leaves a blurry hole.
                    drawForeground(
                        canvas,
                        shiftX * 0.48f + wakeFgShiftX,
                        shiftY * 0.48f + wakeFgShiftY,
                        fgSettleScale,
                        activePhotoScale,
                        activePhotoOffX,
                        activePhotoOffY,
                        wakeFgRotateDeg,
                        wakeFgAlpha
                    )
                }

                if (showSeparateHome && isUnlockAnimating) {
                    homeFadePaint.alpha = (unlockProgress * 255).toInt().coerceIn(0, 255)
                    val homeSettle = 1f + parallaxScalePad + 0.024f * settleProgress
                    drawHomeBackground(canvas, homeBg, shiftX * 0.4f, shiftY * 0.4f, homeSettle, homeFadePaint)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error drawing wallpaper", e)
            } finally {
                surfaceHolder.unlockCanvasAndPost(canvas)
            }
        }

        private fun drawHomeBackground(
            canvas: Canvas,
            bmp: Bitmap,
            shiftX: Float = 0f,
            shiftY: Float = 0f,
            extraScale: Float = 1f,
            paint: Paint = bitmapPaint
        ) {
            val srcRatio = bmp.width.toFloat() / bmp.height.toFloat()
            val dstRatio = canvasWidth.toFloat() / canvasHeight.toFloat()
            if (srcRatio > dstRatio) {
                val newW = (bmp.height * dstRatio).toInt()
                val left = (bmp.width - newW) / 2
                homeSrcRect.set(left, 0, left + newW, bmp.height)
            } else {
                val newH = (bmp.width / dstRatio).toInt()
                val top = (bmp.height - newH) / 2
                homeSrcRect.set(0, top, bmp.width, top + newH)
            }
            canvas.save()
            canvas.translate(shiftX, shiftY)
            if (extraScale != 1f) {
                canvas.scale(extraScale, extraScale, canvasWidth / 2f, canvasHeight / 2f)
            }
            destRect.set(0, 0, canvasWidth, canvasHeight)
            canvas.drawBitmap(bmp, homeSrcRect, destRect, paint)
            canvas.restore()
        }

        private fun activeToneFilter(): ColorMatrixColorFilter? {
            if (!::config.isInitialized || !config.timeOfDayToneEnabled) return null
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (hour != cachedToneHour || cachedToneFilter == null) {
                cachedToneHour = hour
                cachedToneFilter = ColorMatrixColorFilter(
                    ClockGlassRenderer.buildTimeOfDayColorMatrix("auto", hour)
                )
            }
            return cachedToneFilter
        }

        private fun drawBackground(
            canvas: Canvas,
            shiftX: Float = 0f,
            shiftY: Float = 0f,
            extraScale: Float = 1f,
            photoScaleOverride: Float = if (::config.isInitialized) config.photoScale.coerceIn(1f, 3f) else 1f,
            photoOffsetXOverride: Float = if (::config.isInitialized) config.photoOffsetX else 0f,
            photoOffsetYOverride: Float = if (::config.isInitialized) config.photoOffsetY else 0f,
            rotateDeg: Float = 0f,
            alpha: Float = 1f
        ) {
            val bg = backgroundBitmap
            if (bg != null && !bg.isRecycled) {
                if (alpha < 0.999f) {
                    canvas.drawColor(FALLBACK_BG_COLOR)
                }
                canvas.save()
                val scale = photoScaleOverride * extraScale
                canvas.translate(photoOffsetXOverride * canvasWidth * 0.5f + shiftX, photoOffsetYOverride * canvasHeight * 0.5f + shiftY)
                if (rotateDeg != 0f) {
                    canvas.rotate(rotateDeg, canvasWidth / 2f, canvasHeight / 2f)
                }
                canvas.scale(scale, scale, canvasWidth / 2f, canvasHeight / 2f)
                destRect.set(0, 0, canvasWidth, canvasHeight)
                val toneFilter = activeToneFilter()
                val alphaInt = (alpha * 255).toInt().coerceIn(0, 255)
                val depthBmp = depthMapBitmap
                val dollyDepthScale = (0.9f + (extraScale - 1f).coerceIn(0f, 0.35f) * 1.4f).coerceIn(0.6f, 1.45f)
                val drewRelief = if (
                    depthBmp != null &&
                    !depthBmp.isRecycled &&
                    ::config.isInitialized &&
                    config.depthEnabled &&
                    config.parallaxEnabled
                ) {
                    destRectF.set(0f, 0f, canvasWidth.toFloat(), canvasHeight.toFloat())
                    val isHigh = cachedEffectiveQualityPreset == "high"
                    depthParallaxRenderer.drawReliefBackground(
                        canvas = canvas,
                        destRect = destRectF,
                        bgBitmap = bg,
                        depthBitmap = depthBmp,
                        shiftXNorm = (shiftX / canvasWidth.toFloat().coerceAtLeast(1f)),
                        shiftYNorm = (shiftY / canvasHeight.toFloat().coerceAtLeast(1f)),
                        depthScale = dollyDepthScale,
                        highQuality = isHigh,
                        colorFilter = toneFilter,
                        alpha = alphaInt,
                        blurBitmap = blurBackgroundBitmap,
                        dofStrength = config.depthOfFieldStrength,
                        depthLightStrength = if (config.depthLightingEnabled) 1f else 0f
                    )
                } else false

                if (!drewRelief) {
                    bitmapPaint.colorFilter = toneFilter
                    bitmapPaint.alpha = alphaInt
                    canvas.drawBitmap(bg, null, destRect, bitmapPaint)
                    bitmapPaint.alpha = 255
                    bitmapPaint.colorFilter = null
                }
                canvas.restore()
            } else {
                canvas.drawColor(FALLBACK_BG_COLOR)
            }
        }

        private fun drawClock(canvas: Canvas, pass: ClockDrawPass = ClockDrawPass.ALL, animPhase: Float = 0f) {
            val time = getCurrentTime()
            val density = resources.displayMetrics.density
            ClockGlassRenderer.drawClockLayer(
                canvas = canvas,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                density = density,
                timeText = time,
                config = config,
                typeface = resolveClockTypeface(),
                backgroundBitmap = backgroundBitmap,
                pass = pass,
                animPhase = animPhase
            )
        }

        private fun resolveStickerBitmap(path: String): Bitmap? {
            return stickerBitmaps[path]?.takeIf { !it.isRecycled }
        }

        private fun drawForeground(
            canvas: Canvas,
            shiftX: Float = 0f,
            shiftY: Float = 0f,
            extraScale: Float = 1f,
            photoScaleOverride: Float = if (::config.isInitialized) config.photoScale.coerceIn(1f, 3f) else 1f,
            photoOffsetXOverride: Float = if (::config.isInitialized) config.photoOffsetX else 0f,
            photoOffsetYOverride: Float = if (::config.isInitialized) config.photoOffsetY else 0f,
            rotateDeg: Float = 0f,
            alpha: Float = 1f
        ) {
            val fg = foregroundBitmap
            if (fg != null && !fg.isRecycled) {
                canvas.save()
                val scale = photoScaleOverride * extraScale
                canvas.translate(photoOffsetXOverride * canvasWidth * 0.5f + shiftX, photoOffsetYOverride * canvasHeight * 0.5f + shiftY)
                if (rotateDeg != 0f) {
                    canvas.rotate(rotateDeg, canvasWidth / 2f, canvasHeight / 2f)
                }
                canvas.scale(scale, scale, canvasWidth / 2f, canvasHeight / 2f)
                val shadow = foregroundShadowBitmap
                if (shadow != null && !shadow.isRecycled) {
                    shadowPaint.alpha = (65 * alpha).toInt().coerceIn(0, 65)
                    val sx = if (shadowSrcWidth > 0) canvasWidth.toFloat() / shadowSrcWidth else 1f
                    val sy = if (shadowSrcHeight > 0) canvasHeight.toFloat() / shadowSrcHeight else 1f
                    val left = (shadowOffsetX * sx).toInt()
                    val top = (shadowOffsetY * sy).toInt()
                    shadowDestRect.set(
                        left,
                        top,
                        left + (shadow.width * sx).toInt(),
                        top + (shadow.height * sy).toInt()
                    )
                    canvas.drawBitmap(shadow, null, shadowDestRect, shadowPaint)
                    shadowPaint.alpha = 65
                }
                destRect.set(0, 0, canvasWidth, canvasHeight)
                bitmapPaint.colorFilter = activeToneFilter()
                bitmapPaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
                canvas.drawBitmap(fg, null, destRect, bitmapPaint)
                bitmapPaint.alpha = 255
                bitmapPaint.colorFilter = null
                canvas.restore()
            }
        }

        private fun getCurrentTime(): String {
            val hourToken = if (config.is24HourFormat) "HH" else "hh"
            val pattern = when (config.clockFormat) {
                "HHMM" -> "${hourToken}mm"
                "HH:MM:SS" -> "$hourToken:mm:ss"
                "HH.MM" -> "$hourToken.mm"
                "HH/MM" -> "$hourToken/mm"
                "HH MM" -> "$hourToken mm"
                else -> "$hourToken:mm"
            }
            val locale = Locale.getDefault()
            val fmt = if (cachedTimeFormat != null && cachedTimePattern == pattern && cachedTimeLocale == locale) {
                cachedTimeFormat!!
            } else {
                SimpleDateFormat(pattern, locale).also {
                    cachedTimeFormat = it
                    cachedTimePattern = pattern
                    cachedTimeLocale = locale
                }
            }
            reusableDate.time = System.currentTimeMillis()
            return fmt.format(reusableDate)
        }

        private fun scheduleNextUpdate() {
            if (!isVisible) return
            if (isWakeAnimating) return // Choreographer drives these frames
            if (isUnlockAnimating || isSwipeSpringing) {
                startMotionLoop()
                return
            }
            stopMotionLoop()
            if (shouldAnimateNow()) {
                // ~12 fps is smooth for slow breathing gradients/shimmer with much lower battery use
                handler.postDelayed(updateRunnable, 85L)
                return
            }
            val intervalMs = getUpdateInterval()
            if (intervalMs == 1000L) {
                handler.postDelayed(updateRunnable, 1000L)
            } else {
                val now = Calendar.getInstance()
                val seconds = now.get(Calendar.SECOND)
                val milliseconds = now.get(Calendar.MILLISECOND)
                val delayToNextMinute = ((60 - seconds) * 1000 - milliseconds).toLong()
                val safeDelay = if (delayToNextMinute < 100L) 60000L else delayToNextMinute
                handler.postDelayed(updateRunnable, safeDelay)
            }
        }

        private fun getUpdateInterval(): Long {
            return if (::config.isInitialized && config.clockFormat.contains("SS")) {
                1000L
            } else {
                60000L
            }
        }

        private fun drawDate(canvas: Canvas, animPhase: Float = 0f) {
            var dateText = getFormattedDate()
            if (config.dateAllCaps) dateText = dateText.uppercase(cachedDateLocaleObj)

            ClockGlassRenderer.drawDateLayer(
                canvas = canvas,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
                density = resources.displayMetrics.density,
                dateText = dateText,
                config = config,
                backgroundBitmap = backgroundBitmap,
                alignTop = true,
                dateTypeface = resolveDateTypeface(),
                shimmerPhase = animPhase
            )
        }

        private fun getFormattedDate(): String {
            val tag = config.dateLocale
            val pattern = when (config.dateFormat) {
                "MMM dd, yyyy" -> "MMM dd, yyyy"
                "dd/MM/yyyy" -> "dd/MM/yyyy"
                "MM-dd-yyyy" -> "MM-dd-yyyy"
                "EEEE, MMMM dd" -> "EEEE, MMMM dd"
                else -> "EEE, MMM dd"
            }
            val fmt = if (cachedDateFormat != null && cachedDatePattern == pattern && cachedDateLocaleTag == tag) {
                cachedDateFormat!!
            } else {
                val locale = if (tag.isBlank()) Locale.ENGLISH else Locale.forLanguageTag(tag)
                cachedDateLocaleObj = locale
                val created = try {
                    SimpleDateFormat(pattern, locale)
                } catch (_: Exception) {
                    SimpleDateFormat("EEE, MMM dd", locale)
                }
                cachedDateFormat = created
                cachedDatePattern = pattern
                cachedDateLocaleTag = tag
                created
            }
            reusableDate.time = System.currentTimeMillis()
            return fmt.format(reusableDate)
        }

        private fun scheduleMidnightUpdate() {
            if (!isVisible || !::config.isInitialized || !config.showDate) return
            val now = Calendar.getInstance()
            val tomorrow = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val delayToMidnight = tomorrow.timeInMillis - now.timeInMillis
            handler.postDelayed(midnightRunnable, delayToMidnight)
        }
    }
}
