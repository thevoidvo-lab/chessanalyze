package com.chessanalyzer

import android.content.Context
import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class EngineResult(
    val bestMove: String,
    val evalLabel: String
)

class StockfishEngine(context: Context) {

    companion object {
        init {
            System.loadLibrary("stockfish")
        }
    }

    private external fun nativeStart(): Boolean
    private external fun nativeSend(cmd: String)
    private external fun nativeReadLine(): String?

    private var initialized = false

    private fun copyNnueFromAssets(assetManager: AssetManager, context: Context): String {
        val nnueFile = File(context.filesDir, "nn-6abd563d6cfa.nnue")
        if (!nnueFile.exists()) {
            assetManager.open("stockfish_nnue.nnue").use { input ->
                nnueFile.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
        return nnueFile.absolutePath
    }

    fun start(): Boolean {
        if (initialized) return true
        return try {
            val nnuePath = copyNnueFromAssets(context.assets, context)
            if (!nativeStart()) return false
            nativeSend("uci")
            waitFor("uciok")
            nativeSend("setoption name EvalFile $nnuePath")
            nativeSend("setoption name Threads value 2")
            nativeSend("setoption name Hash value 32")
            nativeSend("isready")
            waitFor("readyok")
            initialized = true
            true
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun analyze(fen: String, moveTimeMs: Int = 500): EngineResult? = withContext(Dispatchers.IO) {
        if (!start()) return@withContext null

        try {
            nativeSend("ucinewgame")
            nativeSend("position fen $fen")
            nativeSend("go movetime $moveTimeMs")

            var lastScore = "0.00"
            while (true) {
                val line = nativeReadLine() ?: break
                if (line.startsWith("info ") && line.contains(" score ")) {
                    lastScore = parseScore(line)
                } else if (line.startsWith("bestmove ")) {
                    val parts = line.split(" ")
                    val move = parts.getOrNull(1) ?: return@withContext null
                    if (move == "(none)") return@withContext null
                    return@withContext EngineResult(move, lastScore)
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseScore(infoLine: String): String {
        val tokens = infoLine.split(" ")
        val idx = tokens.indexOf("score")
        if (idx == -1 || idx + 2 >= tokens.size) return "0.00"
        val type = tokens[idx + 1]
        val value = tokens[idx + 2].toIntOrNull() ?: return "0.00"
        return when (type) {
            "cp" -> {
                val pawns = value / 100.0
                if (pawns >= 0) String.format("+%.2f", pawns) else String.format("%.2f", pawns)
            }
            "mate" -> if (value >= 0) "M$value" else "-M${-value}"
            else -> "0.00"
        }
    }

    private fun waitFor(token: String) {
        while (true) {
            val line = nativeReadLine() ?: break
            if (line.contains(token)) break
        }
    }

    fun stop() {
        try {
            if (initialized) {
                nativeSend("quit")
                initialized = false
            }
        } catch (_: Throwable) {
        }
    }
}
