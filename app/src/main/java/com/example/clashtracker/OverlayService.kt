package com.example.clashtracker

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import org.opencv.android.OpenCVLoader

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val NOTIFICATION_CHANNEL_ID = "clash_tracker_channel"
        const val NOTIFICATION_ID = 1001

        private const val ARENA_TOP = 0.14
        private const val ARENA_BOTTOM = 0.80
        const val PROCESS_INTERVAL_MS = 160L
        private const val FIELD_INTERVAL_MS = 480L
        private const val HUD_GRACE_MS = 2_800L
        private const val TAG = "ClashTracker"
        const val UI_TICK_MS = 250L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var elixirText: TextView
    private lateinit var confidenceText: TextView
    private lateinit var lastPlayedText: TextView
    private lateinit var predictedText: TextView
    private lateinit var fieldText: TextView
    private lateinit var overlayParams: WindowManager.LayoutParams

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var lastProcessedMs = 0L
    private var lastBattleEvidenceMs: Long? = null
    private var lastModelReadMs = 0L
    private var overlayLocked = true

    private val uiHandler = Handler(Looper.getMainLooper())
    private val captureThread = HandlerThread("ClashTrackerCapture")
    private lateinit var captureHandler: Handler
    private var captureActive = false
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            captureActive = false
            stopSelf()
        }
    }

    private val deployments = TrackedDeployments()
    private val elixirTracker = ElixirTracker()
    private val cycleTracker = CycleTracker()
    private var cardDetector: CardDetector? = null
    private var battlefieldReader: BattlefieldReader? = null
    private var modelLoading = true
    private var modelReady = false
    private var inMatch = false
    private var identifyingPlay = false
    private var visibleCards = emptyList<String>()

    private data class ArenaObservation(
        val inMatch: Boolean,
        val identifyingPlay: Boolean = false,
        val plays: List<Pair<String, Double>> = emptyList(),
        val field: List<String>? = null
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        captureThread.start()
        captureHandler = Handler(captureThread.looper)
        CardDatabase.load(this)
        if (OpenCVLoader.initLocal()) {
            cardDetector = CardDetector(this).apply { loadTemplates() }
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createOverlayView()
        startUiTickLoop()
        captureHandler.post {
            battlefieldReader = try {
                BattlefieldReader(this)
            } catch (error: Exception) {
                Log.e(TAG, "Could not initialize automatic card recognition", error)
                null
            } catch (error: LinkageError) {
                Log.e(TAG, "Automatic recognition is unavailable on this device", error)
                null
            }
            val ready = battlefieldReader != null
            uiHandler.post {
                modelReady = ready
                modelLoading = false
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)

        if (captureActive) return START_NOT_STICKY
        if (resultCode == Activity.RESULT_OK && resultData != null) {
            val projectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)
            mediaProjection?.registerCallback(projectionCallback, uiHandler)
            captureActive = mediaProjection != null
            if (captureActive) startCapture() else stopSelf()
        } else {
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ClashTrackerCapture",
            width, height, density,
            android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )

        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            image.use {
                val now = SystemClock.elapsedRealtime()
                if (width >= height || now - lastProcessedMs < PROCESS_INTERVAL_MS) {
                    return@setOnImageAvailableListener
                }
                lastProcessedMs = now
                if (!ForegroundAppChecker.isClashRoyaleForeground(this)) {
                    lastBattleEvidenceMs = null
                    deployments.reset()
                    uiHandler.post { if (captureActive) applyObservation(ArenaObservation(false)) }
                    return@setOnImageAvailableListener
                }

                val observation = detectInArena(image, width, height, now)
                uiHandler.post {
                    if (captureActive) applyObservation(observation)
                }
            }
        }, captureHandler)
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width

        val bitmap = Bitmap.createBitmap(
            width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888
        )
        bitmap.copyPixelsFromBuffer(buffer)
        return bitmap
    }

    private fun detectInArena(
        image: android.media.Image,
        width: Int,
        height: Int,
        now: Long
    ): ArenaObservation {
        val frame = imageToBitmap(image, width, height)
        val screen = Bitmap.createBitmap(frame, 0, 0, width, height)
        val scaled = TemplateLibrary.scaleFrame(screen)
        val top = (scaled.height * ARENA_TOP).toInt()
        val bottom = (scaled.height * ARENA_BOTTOM).toInt()
        val arena = Bitmap.createBitmap(scaled, 0, top, scaled.width, bottom - top)
        try {
            val pixels = IntArray(arena.width * arena.height)
            arena.getPixels(pixels, 0, arena.width, 0, 0, arena.width, arena.height)
            val markers = DeploymentMarker.find(pixels, arena.width, arena.height)
            if (markers.isNotEmpty() || hasElixirBar(scaled)) lastBattleEvidenceMs = now
            val lastEvidence = lastBattleEvidenceMs
            if (lastEvidence == null || now - lastEvidence > HUD_GRACE_MS) {
                deployments.reset()
                return ArenaObservation(false)
            }

            val events = deployments.observe(markers, now)
            val reading = if (events.isNotEmpty() || now - lastModelReadMs >= FIELD_INTERVAL_MS) {
                lastModelReadMs = now
                readBattlefield(screen)
            } else null

            val scale = ArenaUnitModel.WIDTH.toDouble() / scaled.width
            val plays = events.mapNotNull { event ->
                val point = event.point
                val predicted = reading?.around(point.x * scale, (point.y + top) * scale)
                val local = predicted ?: cardDetector?.detect(arena, listOf(point))
                event.confirm(local)
            }
            return ArenaObservation(true, events.any { !it.recorded }, plays, reading?.onField())
        } finally {
            arena.recycle()
            if (scaled !== screen) scaled.recycle()
            if (screen !== frame) screen.recycle()
            frame.recycle()
        }
    }

    private fun hasElixirBar(screen: Bitmap): Boolean {
        val row = IntArray(screen.width)
        for (y in (screen.height * 0.91).toInt() until screen.height step 4) {
            screen.getPixels(row, 0, screen.width, 0, y, screen.width, 1)
            var run = 0
            for (pixel in row) {
                val red = pixel shr 16 and 255
                val green = pixel shr 8 and 255
                val blue = pixel and 255
                run = if (red >= 125 && blue >= 100 && red - green > 40 && blue - green > 35) {
                    run + 1
                } else 0
                if (run >= screen.width / 7) return true
            }
        }
        return false
    }

    private fun readBattlefield(screen: Bitmap): ArenaUnitModel.Reading? {
        val reader = battlefieldReader ?: return null
        return try {
            reader.read(screen)
        } catch (error: Exception) {
            Log.e(TAG, "Automatic recognition failed while reading a frame", error)
            reader.close()
            battlefieldReader = null
            uiHandler.post { modelReady = false }
            null
        }
    }

    private fun applyObservation(observation: ArenaObservation) {
        if (!observation.inMatch) {
            inMatch = false
            identifyingPlay = false
            visibleCards = emptyList()
            return
        }
        if (!inMatch) {
            inMatch = true
            cycleTracker.reset()
            elixirTracker.startMatch()
        }
        identifyingPlay = observation.identifyingPlay
        observation.field?.let { visibleCards = it }
        for ((card, confidence) in observation.plays) {
            elixirTracker.tick()
            elixirTracker.onCardPlayed(card, confidence)
            cycleTracker.onCardPlayed(card)
        }
    }

    private fun startUiTickLoop() {
        uiHandler.post(object : Runnable {
            override fun run() {
                if (captureActive && ForegroundAppChecker.isClashRoyaleForeground(this@OverlayService)) {
                    if (inMatch) elixirTracker.tick()
                    updateOverlayText()
                } else {
                    showPausedText()
                }
                uiHandler.postDelayed(this, UI_TICK_MS)
            }
        })
    }

    private fun updateOverlayText() {
        val plays = if (inMatch) cycleTracker.lastFour() else emptyList()
        val last = plays.firstOrNull()
        elixirText.text = if (last != null) {
            "Elixir (est.): %.1f".format(elixirTracker.currentEstimate())
        } else if (inMatch) {
            "Watching opponent"
        } else {
            "Waiting for battle"
        }
        confidenceText.text = when {
            modelLoading -> "Loading card recognition"
            !modelReady && (cardDetector?.cardCount ?: 0) == 0 -> "Automatic card recognition unavailable"
            identifyingPlay -> "Identifying deployment..."
            else -> ""
        }
        lastPlayedText.text = last?.let { "Last play: ${CardDatabase.displayName(it)}" }.orEmpty()
        fieldText.text = if (visibleCards.isEmpty()) "" else "Enemy field: ${visibleCards.joinToString(", ")}"
        val next = if (inMatch) cycleTracker.likelyNext() else emptyList()
        predictedText.text = if (next.isEmpty()) "" else "Likely in hand: ${next.joinToString(", ")}"
    }

    private fun showPausedText() {
        elixirText.text = "Paused"
        confidenceText.text = "Switch to Clash Royale"
        lastPlayedText.text = ""
        fieldText.text = ""
        predictedText.text = ""
    }

    private fun createOverlayView() {
        val inflater = LayoutInflater.from(this)
        overlayView = inflater.inflate(R.layout.overlay_layout, null)

        elixirText = overlayView.findViewById(R.id.elixirText)
        confidenceText = overlayView.findViewById(R.id.confidenceText)
        lastPlayedText = overlayView.findViewById(R.id.lastPlayedText)
        predictedText = overlayView.findViewById(R.id.predictedText)
        fieldText = overlayView.findViewById(R.id.fieldText)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            WindowManager.LayoutParams.TYPE_PHONE

        overlayParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        overlayParams.gravity = Gravity.TOP or Gravity.START
        overlayParams.x = 24
        overlayParams.y = 80

        setupDragHandle()
        windowManager.addView(overlayView, overlayParams)
    }

    private fun setupDragHandle() {
        val handle = overlayView.findViewById<View>(R.id.dragHandle)
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        handle.setOnLongClickListener {
            overlayLocked = false
            overlayParams.flags = overlayParams.flags and
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            windowManager.updateViewLayout(overlayView, overlayParams)
            true
        }

        handle.setOnTouchListener { _, event ->
            if (overlayLocked) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = overlayParams.x
                    initialY = overlayParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    overlayParams.x = initialX + (event.rawX - touchX).toInt()
                    overlayParams.y = initialY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(overlayView, overlayParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    overlayLocked = true
                    overlayParams.flags = overlayParams.flags or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    windowManager.updateViewLayout(overlayView, overlayParams)
                    true
                }
                else -> false
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return Notification.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
    }

    override fun onDestroy() {
        captureActive = false
        virtualDisplay?.release()
        imageReader?.setOnImageAvailableListener(null, null)
        val reader = imageReader
        captureHandler.post {
            reader?.close()
            cardDetector?.close()
            battlefieldReader?.close()
        }
        captureThread.quitSafely()
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        if (::overlayView.isInitialized) {
            windowManager.removeView(overlayView)
        }
        uiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
