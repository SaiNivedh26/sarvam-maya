package com.sarvammaya.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.sqrt

private const val HEARD_AT = 8000
private const val TENTH = HEARD_AT / 5 // bytes in 100 ms

/**
 * A spoken talk with Cowork. The microphone goes out only while the screen says it is listening, so it never hears its
 * own answer. [on] gets every event on the main thread: state, you, maya, signin, notes and over.
 */
class LiveTalk(private val activity: Activity, private val on: (JSONObject) -> Unit) {
    @Volatile
    private var socket: WebSocket? = null
    private var player: MediaPlayer? = null

    @Volatile
    var state = ""
        private set

    /** How loud the owner is right now, from 0 to 1. */
    @Volatile
    var level = 0f
        private set
    val live get() = socket != null

    fun start(first: JSONObject) {
        if (live) return
        val mic = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        socket = Server.http.newWebSocket(Server.request("/talk").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(first.put("type", "start").put("mic", mic).toString())
                thread { if (mic) listen(webSocket) else tick(webSocket) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) = ui(webSocket) {
                val event = JSONObject(text)
                if (event.getString("type") == "state") state = event.getString("state")
                if (event.getString("type") == "over") end()
                on(event)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = ui(webSocket) { play(bytes.toByteArray()) }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)

            private fun lost(webSocket: WebSocket) = ui(webSocket) {
                end()
                on(JSONObject().put("type", "over").put("why", "Can’t reach Maya. Try again."))
            }
        })
    }

    private fun ui(from: WebSocket, work: () -> Unit) = activity.runOnUiThread { if (from === socket && !activity.isDestroyed) work() }

    private fun mine(ws: WebSocket) = ws === socket

    /** With no microphone, only shows that the phone is still there. */
    private fun tick(ws: WebSocket) {
        while (mine(ws)) {
            ws.send(ByteString.EMPTY)
            Thread.sleep(1000)
        }
    }

    @SuppressLint("MissingPermission") // checked in start
    private fun listen(ws: WebSocket) {
        val size = AudioRecord.getMinBufferSize(HEARD_AT, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, HEARD_AT, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(size, HEARD_AT))
        try {
            recorder.startRecording()
            val chunk = ByteArray(TENTH)
            var quiet = 0
            while (mine(ws)) {
                val read = recorder.read(chunk, 0, chunk.size)
                if (read <= 0) return tick(ws) // something else took the microphone. Typing still works
                if (state == "listening") {
                    level = loudness(chunk, read)
                    ws.send(chunk.toByteString(0, read))
                } else {
                    level = 0f
                    if (++quiet % 10 == 0) ws.send(ByteString.EMPTY)
                }
            }
        } catch (e: IllegalStateException) {
            tick(ws)
        } finally {
            recorder.release()
            level = 0f
        }
    }

    private fun loudness(chunk: ByteArray, size: Int): Float {
        var sum = 0.0
        for (i in 0 until size - 1 step 2) {
            val v = (chunk[i + 1].toInt() shl 8) or (chunk[i].toInt() and 0xFF)
            sum += v.toDouble() * v
        }
        return (sqrt(sum / (size / 2)) / 4000).toFloat().coerceIn(0f, 1f)
    }

    private fun play(sound: ByteArray) {
        quiet()
        val file = File(activity.cacheDir, "live.mp3")
        val made = runCatching {
            file.writeBytes(sound)
            MediaPlayer().apply { setDataSource(file.path); prepare() }
        }
        file.delete() // the player keeps what it has open
        player = made.getOrNull()?.apply {
            setOnCompletionListener { hush() }
            start()
        }
        if (player == null) send("played")
    }

    private fun quiet() {
        player?.release()
        player = null
    }

    /** Stops the answer being read out, and listens. */
    fun hush() {
        if (player == null) return
        quiet()
        send("played")
    }

    fun send(type: String, vararg fields: Pair<String, Any>) {
        val message = JSONObject().put("type", type)
        fields.forEach { message.put(it.first, it.second) }
        socket?.send(message.toString())
    }

    fun end() {
        val old = socket ?: return
        socket = null
        state = ""
        quiet()
        old.close(1000, null)
    }
}
