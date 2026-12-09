package com.chessanalyzer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max

class CalibrationOverlayView(
    context: Context,
    initialRect: RectF,
    private val onConfirm: (RectF) -> Unit
) : View(context) {

    private val rect = RectF(initialRect)
    private var dragMode = 0 // 0=none, 1=move, 2=resize-br

    private var lastX = 0f
    private var lastY = 0f

    private val dimPaint = Paint().apply {
        color = Color.argb(90, 0, 0, 0)
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.rgb(34, 197, 94)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(170, 255, 255, 255)
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(34, 197, 94)
    }

    private val btnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(34, 197, 94)
    }

    private val btnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 38f
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 32f
        textAlign = Paint.Align.CENTER
    }

    private val saveBtnRect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)

        // Draw 8x8 grid
        val sqW = rect.width() / 8f
        val sqH = rect.height() / 8f
        for (i in 1..7) {
            canvas.drawLine(rect.left + i * sqW, rect.top, rect.left + i * sqW, rect.bottom, gridPaint)
            canvas.drawLine(rect.left, rect.top + i * sqH, rect.right, rect.top + i * sqH, gridPaint)
        }
        canvas.drawRect(rect, borderPaint)

        // Resize handle at bottom-right
        canvas.drawCircle(rect.right, rect.bottom, 28f, handlePaint)

        // Instruction text above board
        canvas.drawText(
            "Geser kotak / tarik titik hijau ke papan catur",
            width / 2f,
            (rect.top - 30f).coerceAtLeast(60f),
            hintPaint
        )

        // Save button below board (or top if board is near bottom)
        val btnW = 320f
        val btnH = 88f
        val bx = (width - btnW) / 2f
        val by = if (rect.bottom + btnH + 40f < height) rect.bottom + 30f else (rect.top - btnH - 70f).coerceAtLeast(80f)
        saveBtnRect.set(bx, by, bx + btnW, by + btnH)
        canvas.drawRoundRect(saveBtnRect, 20f, 20f, btnPaint)
        canvas.drawText("Simpan Area", saveBtnRect.centerX(), saveBtnRect.centerY() + 13f, btnTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (saveBtnRect.contains(x, y)) {
                    onConfirm(RectF(rect))
                    return true
                }
                lastX = x
                lastY = y
                dragMode = if (abs(x - rect.right) < 60f && abs(y - rect.bottom) < 60f) {
                    2
                } else if (rect.contains(x, y)) {
                    1
                } else {
                    0
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y
                if (dragMode == 1) {
                    rect.offset(dx, dy)
                } else if (dragMode == 2) {
                    val delta = max(dx, dy).takeIf { abs(dx) > abs(dy) } ?: dy
                    val newSize = (rect.width() + delta).coerceIn(240f, width.toFloat())
                    rect.right = rect.left + newSize
                    rect.bottom = rect.top + newSize
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                dragMode = 0
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
