package com.chessanalyzer

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class EngineService : Service() {

    companion object {
        const val MSG_ANALYZE = 1
        const val MSG_RESULT = 2
        const val KEY_FEN = "fen"
        const val KEY_MOVETIME = "movetime"
        const val KEY_BESTMOVE = "bestmove"
        const val KEY_EVAL = "eval"
        const val KEY_ERROR = "error"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var engine: StockfishEngine

    private val incomingHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != MSG_ANALYZE) return
            val replyTo = msg.replyTo ?: return
            val fen = msg.data.getString(KEY_FEN) ?: return
            val moveTime = msg.data.getInt(KEY_MOVETIME, 500)

            scope.launch {
                val reply = Message.obtain(null, MSG_RESULT)
                val b = Bundle()
                try {
                    val res = engine.analyze(fen, moveTime)
                    if (res != null) {
                        b.putString(KEY_BESTMOVE, res.bestMove)
                        b.putString(KEY_EVAL, res.evalLabel)
                    } else {
                        b.putString(KEY_ERROR, "Invalid FEN: ${fen.substringBefore(' ')}")
                    }
                } catch (t: Throwable) {
                    b.putString(KEY_ERROR, "${t.javaClass.simpleName}: ${t.message}")
                }
                reply.data = b
                try {
                    replyTo.send(reply)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private val messenger = Messenger(incomingHandler)

    override fun onCreate() {
        super.onCreate()
        engine = StockfishEngine(this)
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        engine.stop()
    }
}
