package com.chessanalyzer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.delay

class ScreenCapturer(context: Context, private val projection: MediaProjection) {

    private val width: Int
    private val height: Int
    private val densityDpi: Int
    private val imageReader: ImageReader
    private var virtualDisplay: VirtualDisplay? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            virtualDisplay?.release()
            virtualDisplay = null
        }
    }

    init {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        width = metrics.widthPixels
        height = metrics.heightPixels
        densityDpi = metrics.densityDpi

        // Required on Android 14+ (API 34) before createVirtualDisplay()
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = projection.createVirtualDisplay(
            "ChessAnalyzerCapture",
            width,
            height,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            null
        )
    }

    suspend fun captureBitmap(): Bitmap? {
        for (attempt in 0..12) {
            val image = try {
                imageReader.acquireLatestImage()
            } catch (_: Throwable) {
                null
            }
            if (image != null) {
                image.use { img ->
                    val plane = img.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = (rowStride - pixelStride * width).coerceAtLeast(0)

                    val raw = Bitmap.createBitmap(
                        width + rowPadding / pixelStride,
                        height,
                        Bitmap.Config.ARGB_8888
                    )
                    buffer.rewind()
                    raw.copyPixelsFromBuffer(buffer)
                    return if (rowPadding == 0) {
                        raw
                    } else {
                        val cropped = Bitmap.createBitmap(raw, 0, 0, width, height)
                        raw.recycle()
                        cropped
                    }
                }
            }
            delay(50)
        }
        return null
    }

    fun release() {
        try {
            projection.unregisterCallback(projectionCallback)
        } catch (_: Throwable) {
        }
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader.close()
        try {
            projection.stop()
        } catch (_: Throwable) {
        }
    }
}
