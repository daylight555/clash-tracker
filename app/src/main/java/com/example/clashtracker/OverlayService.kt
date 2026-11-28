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
        private const val DEPLOYMENT_HINT_MS = 2_000L
        const val UI_TICK_MS = 250L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: View
    private lateinit var elixirText: TextView
    private lateinit var confidenceText: TextView
    private lateinit var lastPlayedText: TextView
    private lateinit var predictedText: TextView
    private lateinit var overlayParams: WindowManager.LayoutParams

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var lastProcessedMs = 0L
    private var lastMarkerMs: Long? = null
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

    private val confirmation = PlayConfirmation()
    private val elixirTracker = ElixirTracker()
    private val cycleTracker = CycleTracker()
    private lateinit var cardDetector: CardDetector
    private var detectorReady = false

    private data class ArenaObservation(
        val hasRedMarker: Boolean,
        val card: Pair<String, Double>?
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        captureThread.start()
        captureHandler = Handler(captureThread.looper)
        CardDatabase.load(this)
        if (OpenCVLoader.initLocal()) {
            cardDetector = CardDetector(this)
            cardDetector.loadTemplates()
            detectorReady = true
        }

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createOverlayView()
        elixirTracker.startMatch()
        startUiTickLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)

        if (captureActive) return START_NOT_STICKY
        if (resultCode == Activity.RESULT_OK && resultData != null && detectorReady) {
            val projectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = projectionManager.getMediaProjection(resultCode, resultData)
            mediaProjection?.registerCallback(projectionCallback, uiHandler)
            captureActive = mediaProjection != null
            if (captureActive) startCapture() else stopSelf()
        } else if (detectorReady) {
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
                    confirmation.reset()
                    return@setOnImageAvailableListener
                }

                val observation = detectInArena(image, width, height)
                val play = confirmation.observe(observation.card, now)
                if (observation.hasRedMarker) {
                    uiHandler.post {
                        if (captureActive) {
                            lastMarkerMs = now
                            if (play != null) processPlay(play)
                        }
                    }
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

    private fun detectInArena(image: android.media.Image, width: Int, height: Int): ArenaObservation {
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
            return ArenaObservation(markers.isNotEmpty(), cardDetector.detect(arena, markers))
        } finally {
            arena.recycle()
            if (scaled !== screen) scaled.recycle()
            if (screen !== frame) screen.recycle()
            frame.recycle()
        }
    }

    private fun processPlay(play: Pair<String, Double>) {
        val (cardName, confidence) = play
        elixirTracker.tick()
        elixirTracker.onCardPlayed(cardName, confidence)
        cycleTracker.onCardPlayed(cardName)
    }

    private fun startUiTickLoop() {
        uiHandler.post(object : Runnable {
            override fun run() {
                val inGame = ForegroundAppChecker.isClashRoyaleForeground(this@OverlayService)
                when {
                    !detectorReady -> {
                        elixirText.text = "Recognition unavailable"
                        confidenceText.text = "Could not load the card detector."
                        lastPlayedText.text = ""
                        predictedText.text = ""
                    }
                    captureActive && inGame -> {
                        elixirTracker.tick()
                        updateOverlayText()
                    }
                    else -> showPausedText()
                }
                uiHandler.postDelayed(this, UI_TICK_MS)
            }
        })
    }

    private fun updateOverlayText() {
        val lastMarker = lastMarkerMs
        val markerVisible = lastMarker != null &&
            SystemClock.elapsedRealtime() - lastMarker < DEPLOYMENT_HINT_MS
        if (cardDetector.cardCount == 0) {
            elixirText.text = if (markerVisible) "Red deployment detected" else "Watching for red deployments"
            confidenceText.text = "Add samples to identify cards and estimate elixir."
            lastPlayedText.text = ""
            predictedText.text = ""
            return
        }
        elixirText.text = "Elixir (est.): %.1f".format(elixirTracker.currentEstimate())
        confidenceText.text = "Confidence: %.0f%%".format(elixirTracker.confidence * 100)
        val last4 = cycleTracker.lastFour()
        lastPlayedText.text = "Last 4: ${if (last4.isEmpty()) "--" else last4.joinToString(", ")}"
        val next = cycleTracker.likelyNext()
        predictedText.text = "Likely available: ${if (next.isEmpty()) "--" else next.joinToString(", ")}"
    }

    private fun showPausedText() {
        elixirText.text = "Paused — waiting for Clash Royale"
        confidenceText.text = ""
        lastPlayedText.text = ""
        predictedText.text = ""
    }

    private fun createOverlayView() {
        val inflater = LayoutInflater.from(this)
        overlayView = inflater.inflate(R.layout.overlay_layout, null)

        elixirText = overlayView.findViewById(R.id.elixirText)
        confidenceText = overlayView.findViewById(R.id.confidenceText)
        lastPlayedText = overlayView.findViewById(R.id.lastPlayedText)
        predictedText = overlayView.findViewById(R.id.predictedText)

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
            if (::cardDetector.isInitialized) cardDetector.close()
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
