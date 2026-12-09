package com.chessanalyzer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class ArrowOverlayView(context: Context) : View(context) {

    private var boardRect: RectF? = null
    private var bestMoveUci: String? = null
    private var whiteAtBottom: Boolean = true
    private var evalText: String? = null

    private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.argb(110, 59, 130, 246)
    }

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(210, 34, 197, 94)
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(215, 20, 20, 30)
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        isFakeBoldText = true
    }

    fun showMove(rect: RectF, uciMove: String, eval: String, whiteBottom: Boolean) {
        boardRect = rect
        bestMoveUci = uciMove
        evalText = eval
        whiteAtBottom = whiteBottom
        invalidate()
    }

    fun clear() {
        boardRect = null
        bestMoveUci = null
        evalText = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rect = boardRect ?: return
        val move = bestMoveUci ?: return
        if (move.length < 4) return

        canvas.drawRect(rect, boardPaint)

        val fromPt = squareCenter(rect, move[0], move[1]) ?: return
        val toPt = squareCenter(rect, move[2], move[3]) ?: return

        val sqSize = rect.width() / 8f
        drawArrow(canvas, fromPt.first, fromPt.second, toPt.first, toPt.second, sqSize)

        evalText?.let { text ->
            val pad = 14f
            val tw = badgeTextPaint.measureText(text)
            val bx = rect.left + 12f
            val by = (rect.top - 56f).coerceAtLeast(16f)
            val bgRect = RectF(bx, by, bx + tw + pad * 2, by + 48f)
            canvas.drawRoundRect(bgRect, 12f, 12f, badgeBgPaint)
            canvas.drawText("$move  ($text)", bx + pad, by + 35f, badgeTextPaint)
        }
    }

    private fun squareCenter(rect: RectF, fileChar: Char, rankChar: Char): Pair<Float, Float>? {
        val fileIdx = fileChar - 'a'
        val rankIdx = rankChar - '1'
        if (fileIdx !in 0..7 || rankIdx !in 0..7) return null

        val col = if (whiteAtBottom) fileIdx else (7 - fileIdx)
        val row = if (whiteAtBottom) (7 - rankIdx) else rankIdx

        val sqW = rect.width() / 8f
        val sqH = rect.height() / 8f
        return Pair(rect.left + (col + 0.5f) * sqW, rect.top + (row + 0.5f) * sqH)
    }

    private fun drawArrow(
        canvas: Canvas,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        sqSize: Float
    ) {
        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val headLen = (sqSize * 0.42f).coerceIn(24f, 56f)
        val shaftWidth = (sqSize * 0.16f).coerceIn(10f, 22f)

        val lineEndX = x2 - (headLen * 0.65f * cos(angle)).toFloat()
        val lineEndY = y2 - (headLen * 0.65f * sin(angle)).toFloat()

        arrowPaint.strokeWidth = shaftWidth
        canvas.drawLine(x1, y1, lineEndX, lineEndY, arrowPaint)

        val headAngle = Math.toRadians(28.0)
        val p1x = x2 - (headLen * cos(angle - headAngle)).toFloat()
        val p1y = y2 - (headLen * sin(angle - headAngle)).toFloat()
        val p2x = x2 - (headLen * cos(angle + headAngle)).toFloat()
        val p2y = y2 - (headLen * sin(angle + headAngle)).toFloat()

        val path = Path().apply {
            moveTo(x2, y2)
            lineTo(p1x, p1y)
            lineTo(p2x, p2y)
            close()
        }
        arrowPaint.strokeWidth = 2f
        canvas.drawPath(path, arrowPaint)
    }
}
