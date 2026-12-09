package com.chessanalyzer

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class DetectionResult(
    val boardRect: RectF,
    val fen: String,
    val pieceCount: Int
)

object BoardDetector {

    fun detect(
        bitmap: Bitmap,
        whiteAtBottom: Boolean,
        whiteToMove: Boolean,
        calibratedRect: RectF? = null
    ): DetectionResult? {
        val boardRect = calibratedRect ?: findBoardRect(bitmap) ?: return null
        val grid = Array(8) { CharArray(8) { '.' } }

        val sqW = boardRect.width() / 8f
        val sqH = boardRect.height() / 8f
        var pieceCount = 0

        for (row in 0 until 8) {
            for (col in 0 until 8) {
                val x = (boardRect.left + col * sqW).toInt().coerceIn(0, bitmap.width - 1)
                val y = (boardRect.top + row * sqH).toInt().coerceIn(0, bitmap.height - 1)
                val w = sqW.toInt().coerceAtLeast(8).coerceAtMost(bitmap.width - x)
                val h = sqH.toInt().coerceAtLeast(8).coerceAtMost(bitmap.height - y)
                val ch = classifySquare(bitmap, x, y, w, h)
                grid[row][col] = ch
                if (ch != '.') pieceCount++
            }
        }

        if (pieceCount < 2) return null
        sanitizeGrid(grid, whiteAtBottom)
        val fen = buildFen(grid, whiteAtBottom, whiteToMove)
        return DetectionResult(boardRect, fen, pieceCount)
    }

    /**
     * Downsamples the screenshot by 4x and scans for an 8x8 square grid with alternating square colors.
     */
    private fun findBoardRect(bmp: Bitmap): RectF? {
        val scale = 4
        val sw = (bmp.width / scale).coerceAtLeast(64)
        val sh = (bmp.height / scale).coerceAtLeast(64)
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        val pixels = IntArray(sw * sh)
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        small.recycle()

        val rowEdge = FloatArray(sh)
        val colEdge = FloatArray(sw)

        for (y in 1 until sh - 1) {
            var sum = 0f
            for (x in 0 until sw) {
                sum += colorDiff(pixels[(y - 1) * sw + x], pixels[(y + 1) * sw + x])
            }
            rowEdge[y] = sum
        }

        for (x in 1 until sw - 1) {
            var sum = 0f
            for (y in 0 until sh) {
                sum += colorDiff(pixels[y * sw + (x - 1)], pixels[y * sw + (x + 1)])
            }
            colEdge[x] = sum
        }

        val minSize = (min(sw, sh) * 0.50f).toInt()
        val maxSize = min(sw, sh) - 2

        var bestScore = -1f
        var bestRect: RectF? = null

        var size = maxSize
        while (size >= minSize) {
            val sq = size / 8f
            for (x0 in 0..(sw - size) step 2) {
                var colScore = 0f
                for (i in 0..8) {
                    val gx = (x0 + i * sq).toInt().coerceIn(1, sw - 2)
                    colScore += maxOf(colEdge[gx - 1], colEdge[gx], colEdge[gx + 1])
                }
                if (colScore < bestScore * 0.45f) continue

                val yStart = (sh * 0.05f).toInt()
                val yEnd = (sh - size - sh * 0.03f).toInt()
                for (y0 in yStart..yEnd step 2) {
                    var rowScore = 0f
                    for (i in 0..8) {
                        val gy = (y0 + i * sq).toInt().coerceIn(1, sh - 2)
                        rowScore += maxOf(rowEdge[gy - 1], rowEdge[gy], rowEdge[gy + 1])
                    }
                    val total = colScore + rowScore
                    if (total > bestScore && verifyAlternatingBoard(pixels, sw, x0, y0, size)) {
                        bestScore = total
                        bestRect = RectF(
                            (x0 * scale).toFloat(),
                            (y0 * scale).toFloat(),
                            ((x0 + size) * scale).toFloat(),
                            ((y0 + size) * scale).toFloat()
                        )
                    }
                }
            }
            size -= 4
        }
        return bestRect
    }

    private fun verifyAlternatingBoard(pixels: IntArray, stride: Int, x0: Int, y0: Int, size: Int): Boolean {
        val sq = size / 8f
        var diffSum = 0f
        var checks = 0
        for (r in 2..5) {
            for (c in 0..6) {
                val x1 = (x0 + c * sq + sq * 0.15f).toInt()
                val y1 = (y0 + r * sq + sq * 0.15f).toInt()
                val x2 = (x0 + (c + 1) * sq + sq * 0.15f).toInt()
                diffSum += colorDiff(pixels[y1 * stride + x1], pixels[y1 * stride + x2])
                checks++
            }
        }
        return checks > 0 && (diffSum / checks) > 12f
    }

    private fun classifySquare(bmp: Bitmap, sx: Int, sy: Int, sw: Int, sh: Int): Char {
        // Sample 4 edge midpoints (away from corner coordinate labels) and take median RGB
        val samples = intArrayOf(
            bmp.getPixel(sx + sw / 2, sy + (sh * 0.04f).toInt()),
            bmp.getPixel(sx + (sw * 0.04f).toInt(), sy + sh / 2),
            bmp.getPixel(sx + (sw * 0.96f).toInt(), sy + sh / 2),
            bmp.getPixel(sx + sw / 2, sy + (sh * 0.96f).toInt())
        )
        val rs = samples.map { Color.red(it) }.sorted()
        val gs = samples.map { Color.green(it) }.sorted()
        val bs = samples.map { Color.blue(it) }.sorted()
        val bgR = (rs[1] + rs[2]) / 2f
        val bgG = (gs[1] + gs[2]) / 2f
        val bgB = (bs[1] + bs[2]) / 2f

        val marginX = (sw * 0.12f).toInt()
        val marginY = (sh * 0.10f).toInt()
        val ix0 = sx + marginX
        val iy0 = sy + marginY
        val iw = (sw - 2 * marginX).coerceAtLeast(4)
        val ih = (sh - 2 * marginY).coerceAtLeast(4)

        var fgCount = 0
        var total = 0
        var lumSum = 0f
        var topFg = 0
        var midFg = 0
        var botFg = 0
        var minY = ih
        var maxY = 0
        var topWidthMin = iw
        var topWidthMax = 0
        var botWidthMin = iw
        var botWidthMax = 0

        for (y in 0 until ih) {
            for (x in 0 until iw) {
                val p = bmp.getPixel(ix0 + x, iy0 + y)
                val dist = abs(Color.red(p) - bgR) + abs(Color.green(p) - bgG) + abs(Color.blue(p) - bgB)
                total++
                if (dist > 45f) {
                    fgCount++
                    lumSum += 0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    when {
                        y < ih / 3 -> {
                            topFg++
                            topWidthMin = min(topWidthMin, x)
                            topWidthMax = max(topWidthMax, x)
                        }
                        y < (2 * ih) / 3 -> midFg++
                        else -> {
                            botFg++
                            botWidthMin = min(botWidthMin, x)
                            botWidthMax = max(botWidthMax, x)
                        }
                    }
                }
            }
        }

        val fgRatio = fgCount.toFloat() / total.coerceAtLeast(1)
        if (fgRatio < 0.055f) return '.'

        val isWhite = (lumSum / fgCount) > 130f
        val heightSpan = (maxY - minY).toFloat() / ih
        val topSpan = if (topWidthMax > topWidthMin) (topWidthMax - topWidthMin).toFloat() / iw else 0f
        val botSpan = if (botWidthMax > botWidthMin) (botWidthMax - botWidthMin).toFloat() / iw else 0f
        val topRatio = topFg.toFloat() / fgCount
        val midRatio = midFg.toFloat() / fgCount

        val pieceChar = when {
            heightSpan < 0.68f && topRatio < 0.18f -> 'p'
            topSpan > 0.65f && midRatio < 0.30f && botSpan > 0.60f -> 'r'
            topSpan > 0.58f && topRatio > 0.26f && fgRatio > 0.30f -> 'q'
            topRatio > 0.28f && midRatio > 0.32f && fgRatio > 0.32f -> 'k'
            topSpan > 0.45f && midRatio > 0.34f -> 'n'
            else -> 'b'
        }

        return if (isWhite) pieceChar.uppercaseChar() else pieceChar
    }

    /**
     * Ensures the FEN always has exactly 1 'K', 1 'k', and no pawns on rank 1 or 8 so Stockfish never rejects it.
     */
    private fun sanitizeGrid(grid: Array<CharArray>, whiteAtBottom: Boolean) {
        for (c in 0 until 8) {
            if (grid[0][c] == 'P' || grid[0][c] == 'p') {
                grid[0][c] = if (grid[0][c] == 'P') 'Q' else 'q'
            }
            if (grid[7][c] == 'P' || grid[7][c] == 'p') {
                grid[7][c] = if (grid[7][c] == 'P') 'Q' else 'q'
            }
        }

        fixSingleKing(grid, isWhite = true, defaultRow = if (whiteAtBottom) 7 else 0)
        fixSingleKing(grid, isWhite = false, defaultRow = if (whiteAtBottom) 0 else 7)
    }

    private fun fixSingleKing(grid: Array<CharArray>, isWhite: Boolean, defaultRow: Int) {
        val king = if (isWhite) 'K' else 'k'
        val queen = if (isWhite) 'Q' else 'q'
        val positions = mutableListOf<Pair<Int, Int>>()
        var fallback: Pair<Int, Int>? = null

        for (r in 0 until 8) {
            for (c in 0 until 8) {
                val ch = grid[r][c]
                if (ch == king) {
                    positions.add(r to c)
                } else if (ch != '.' && ch.isUpperCase() == isWhite && fallback == null) {
                    fallback = r to c
                }
            }
        }

        if (positions.isEmpty()) {
            val target = fallback ?: (defaultRow to 4)
            grid[target.first][target.second] = king
        } else if (positions.size > 1) {
            for (i in 1 until positions.size) {
                val (r, c) = positions[i]
                grid[r][c] = queen
            }
        }
    }

    private fun buildFen(grid: Array<CharArray>, whiteAtBottom: Boolean, whiteToMove: Boolean): String {
        val sb = StringBuilder()
        for (r in 0 until 8) {
            val row = if (whiteAtBottom) r else 7 - r
            var empty = 0
            for (c in 0 until 8) {
                val col = if (whiteAtBottom) c else 7 - c
                val ch = grid[row][col]
                if (ch == '.') {
                    empty++
                } else {
                    if (empty > 0) {
                        sb.append(empty)
                        empty = 0
                    }
                    sb.append(ch)
                }
            }
            if (empty > 0) sb.append(empty)
            if (r < 7) sb.append('/')
        }

        val turn = if (whiteToMove) "w" else "b"
        val castling = StringBuilder()
        val r7 = if (whiteAtBottom) grid[7] else grid[0].reversedArray()
        val r0 = if (whiteAtBottom) grid[0] else grid[7].reversedArray()
        if (r7[4] == 'K') {
            if (r7[7] == 'R') castling.append('K')
            if (r7[0] == 'R') castling.append('Q')
        }
        if (r0[4] == 'k') {
            if (r0[7] == 'r') castling.append('k')
            if (r0[0] == 'r') castling.append('q')
        }
        val castlingStr = if (castling.isEmpty()) "-" else castling.toString()

        sb.append(" ").append(turn).append(" ").append(castlingStr).append(" - 0 1")
        return sb.toString()
    }

    private fun colorDiff(c1: Int, c2: Int): Float {
        return (abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))) / 3f
    }
}
