package com.chessanalyzer

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.RectF
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class OverlayService : Service() {

    companion object {
        const val ACTION_START = "com.chessanalyzer.ACTION_START"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_WHITE_BOTTOM = "white_bottom"
        const val EXTRA_WHITE_TO_MOVE = "white_to_move"
        private const val CHANNEL_ID = "chess_analyzer_channel"
        private const val NOTIF_ID = 1001
        private const val PREFS_NAME = "chess_analyzer_prefs"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var windowManager: WindowManager
    private lateinit var arrowView: ArrowOverlayView
    private lateinit var panelView: View
    private lateinit var tvBestMove: TextView
    private lateinit var btnTurnToggle: Button
    private var calibrationView: CalibrationOverlayView? = null

    private var capturer: ScreenCapturer? = null
    private var whiteAtBottom = true
    private var whiteToMove = true
    private var calibratedRect: RectF? = null

    private var engineMessenger: Messenger? = null
    private var engineBound = false
    private var pendingAnalysis: CompletableDeferred<Pair<EngineResult?, String?>>? = null

    private val replyMessenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != EngineService.MSG_RESULT) return
            val best = msg.data.getString(EngineService.KEY_BESTMOVE)
            val eval = msg.data.getString(EngineService.KEY_EVAL) ?: "0.00"
            val err = msg.data.getString(EngineService.KEY_ERROR)
            val result = if (best != null) EngineResult(best, eval) else null
            pendingAnalysis?.complete(result to err)
        }
    })

    private val engineConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            engineMessenger = Messenger(service)
            engineBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            engineMessenger = null
            engineBound = false
            pendingAnalysis?.complete(null to "Engine crash / restart")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        calibratedRect = loadCalibratedRect()
        createNotificationChannel()
        setupOverlays()
        bindEngineService()
    }

    private fun bindEngineService() {
        val intent = Intent(this, EngineService::class.java)
        bindService(intent, engineConn, Context.BIND_AUTO_CREATE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START) {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }

            whiteAtBottom = intent.getBooleanExtra(EXTRA_WHITE_BOTTOM, true)
            whiteToMove = intent.getBooleanExtra(EXTRA_WHITE_TO_MOVE, true)
            updateTurnButton()

            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            @Suppress("DEPRECATION")
            val resultData: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
            if (resultCode == Activity.RESULT_OK && resultData != null) {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val projection = mpm.getMediaProjection(resultCode, resultData)
                capturer?.release()
                capturer = ScreenCapturer(this, projection)
            }
        }
        return START_NOT_STICKY
    }

    private fun setupOverlays() {
        val overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        arrowView = ArrowOverlayView(this)
        val arrowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(arrowView, arrowParams)

        panelView = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null)
        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 180
        }
        windowManager.addView(panelView, panelParams)

        tvBestMove = panelView.findViewById(R.id.tvBestMove)
        btnTurnToggle = panelView.findViewById(R.id.btnTurnToggle)
        val btnScan = panelView.findViewById<Button>(R.id.btnScan)
        val btnCalibrate = panelView.findViewById<Button>(R.id.btnCalibrate)
        val btnClear = panelView.findViewById<Button>(R.id.btnClear)
        val dragHandle = panelView.findViewById<View>(R.id.btnDragHandle)

        btnTurnToggle.setOnClickListener {
            whiteToMove = !whiteToMove
            updateTurnButton()
        }

        btnCalibrate.setOnClickListener {
            openCalibrationOverlay()
        }

        btnClear.setOnClickListener {
            arrowView.clear()
            tvBestMove.text = "Siap scan (atau klik Atur)"
        }

        btnScan.setOnClickListener {
            scanAndAnalyze()
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        dragHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = panelParams.x
                    initialY = panelParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = initialX + (event.rawX - touchX).toInt()
                    panelParams.y = initialY + (event.rawY - touchY).toInt()
                    windowManager.updateViewLayout(panelView, panelParams)
                    true
                }
                else -> false
            }
        }
    }

    private fun openCalibrationOverlay() {
        if (calibrationView != null) return
        val dm = resources.displayMetrics
        val defaultSize = (minOf(dm.widthPixels, dm.heightPixels) * 0.92f)
        val initial = calibratedRect ?: RectF(
            (dm.widthPixels - defaultSize) / 2f,
            (dm.heightPixels - defaultSize) / 2f,
            (dm.widthPixels + defaultSize) / 2f,
            (dm.heightPixels + defaultSize) / 2f
        )

        val calView = CalibrationOverlayView(this, initial) { savedRect ->
            calibratedRect = savedRect
            saveCalibratedRect(savedRect)
            windowManager.removeView(calibrationView)
            calibrationView = null
            tvBestMove.text = "Area papan tersimpan! Tekan Scan"
        }
        calibrationView = calView

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(calView, params)
    }

    private fun saveCalibratedRect(r: RectF) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putFloat("left", r.left)
            .putFloat("top", r.top)
            .putFloat("right", r.right)
            .putFloat("bottom", r.bottom)
            .apply()
    }

    private fun loadCalibratedRect(): RectF? {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains("left")) return null
        return RectF(
            prefs.getFloat("left", 0f),
            prefs.getFloat("top", 0f),
            prefs.getFloat("right", 0f),
            prefs.getFloat("bottom", 0f)
        )
    }

    private fun updateTurnButton() {
        btnTurnToggle.text = if (whiteToMove) "W" else "B"
    }

    private fun scanAndAnalyze() {
        val cap = capturer
        if (cap == null) {
            tvBestMove.text = "Capture belum siap"
            return
        }

        serviceScope.launch {
            try {
                tvBestMove.text = "1/3 Capture..."
                arrowView.clear()
                delay(80)

                val bitmap = withContext(Dispatchers.Default) { cap.captureBitmap() }
                if (bitmap == null) {
                    tvBestMove.text = "Gagal capture layar"
                    return@launch
                }

                tvBestMove.text = "2/3 Deteksi papan..."
                val detection = withContext(Dispatchers.Default) {
                    try {
                        BoardDetector.detect(bitmap, whiteAtBottom, whiteToMove, calibratedRect)
                    } finally {
                        bitmap.recycle()
                    }
                }

                if (detection == null) {
                    tvBestMove.text = "Papan tidak ketemu (klik Atur)"
                    return@launch
                }

                tvBestMove.text = "3/3 Hitung (${detection.pieceCount} bidak)..."
                val messenger = engineMessenger
                if (messenger == null) {
                    bindEngineService()
                    tvBestMove.text = "Engine belum siap, coba lagi"
                    return@launch
                }

                val deferred = CompletableDeferred<Pair<EngineResult?, String?>>()
                pendingAnalysis = deferred

                val msg = Message.obtain(null, EngineService.MSG_ANALYZE).apply {
                    replyTo = replyMessenger
                    data = Bundle().apply {
                        putString(EngineService.KEY_FEN, detection.fen)
                        putInt(EngineService.KEY_MOVETIME, 500)
                    }
                }
                messenger.send(msg)

                val outcome = withTimeoutOrNull(8000) { deferred.await() }
                if (outcome == null) {
                    tvBestMove.text = "Engine timeout"
                    return@launch
                }

                val (eval, err) = outcome
                if (eval == null) {
                    tvBestMove.text = err ?: "Stockfish gagal"
                    return@launch
                }

                arrowView.showMove(detection.boardRect, eval.bestMove, eval.evalLabel, whiteAtBottom)
                tvBestMove.text = "${eval.bestMove} (${eval.evalLabel})"
            } catch (t: Throwable) {
                tvBestMove.text = "Err: ${t.javaClass.simpleName}: ${t.message?.take(35)}"
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Chess Analyzer Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Chess Analyzer Aktif")
            .setContentText("Tekan Scan di overlay untuk analisa papan")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        if (engineBound) {
            try {
                unbindService(engineConn)
            } catch (_: Throwable) {
            }
            engineBound = false
        }
        capturer?.release()
        if (::arrowView.isInitialized) windowManager.removeView(arrowView)
        if (::panelView.isInitialized) windowManager.removeView(panelView)
        calibrationView?.let { windowManager.removeView(it) }
    }
}
