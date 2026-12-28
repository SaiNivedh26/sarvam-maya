package com.sarvammaya.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Lines of the current call. Kept in memory only. */
object Transcripts {
    private val finished = mutableListOf<Pair<String, String>>()
    private val partial = linkedMapOf<String, String>()

    fun clear() {
        finished.clear()
        partial.clear()
    }

    fun add(speaker: String, text: String, final: Boolean) {
        if (final) {
            partial.remove(speaker)
            finished.add(speaker to text)
        } else {
            partial[speaker] = text
        }
    }

    /** Speaker and words of each line, oldest first. */
    fun lines(): List<Pair<String, String>> = finished + partial.map { it.key to "${it.value} …" }
}

/** Lines the owner can tap. Only the server's own numbered suggestions can be spoken. */
object Suggestions {
    /** How the other person seems, going by their words. */
    var feeling = ""
    var id = 0
    var items = listOf<String>()

    fun clear() {
        items = emptyList()
        feeling = ""
    }
}

private const val BEAT_MS = 5_000L

/** The server's own words for why not. */
class Refused(val code: Int, message: String) : IllegalStateException(message)

/** The line to Maya's server, which holds all the keys. */
object Server {
    var status = "Not connected"
        private set

    val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS) // voice cloning is slow
        .build()
    private val patient = http.newBuilder().readTimeout(125, TimeUnit.SECONDS).retryOnConnectionFailure(false).build() // adds things, so never sent twice
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null

    private fun prefs(context: Context) = context.getSharedPreferences("server", Context.MODE_PRIVATE)

    /** A request to our server as the person who is signed in. */
    fun request(path: String): Request.Builder = Request.Builder().url(BuildConfig.SERVER + path).header("Authorization", "Bearer ${Account.token}")

    /** The body of a reply. Throws [Refused] with the server's own words if it said no. */
    fun fetch(request: Request, slow: Boolean = false): ByteArray = (if (slow) patient else http).newCall(request).execute().use { res ->
        val body = res.body!!.bytes()
        if (!res.isSuccessful) {
            if (request.header("Authorization") == "Bearer ${Account.token}") main.post { Account.refused(res.code) }
            throw Refused(res.code, runCatching { JSONObject(String(body)).getString("detail") }.getOrDefault("Server error ${res.code}"))
        }
        body
    }

    /** Hang up on the server: nobody is signed in any more. */
    fun drop() {
        socket?.cancel()
        socket = null
        connected = false
        update("Signed out")
    }

    /** The server has answered on this connection. */
    var connected = false
        private set

    /** Counts connections, so whoever sent something can tell that it went out on one that is gone. */
    var session = 0
        private set

    // Phones freeze apps in the background. The connection dies meanwhile, but nothing here hears of it, so a gap
    // between two beats means it can't be trusted any more.
    private var beatAt = 0L
    private val beat = object : Runnable {
        override fun run() {
            val app = beating ?: return
            if (wasFrozen()) renew(app)
            beatAt = SystemClock.elapsedRealtime()
            main.postDelayed(this, BEAT_MS)
        }
    }
    private var beating: Context? = null

    private fun wasFrozen() = beatAt > 0 && SystemClock.elapsedRealtime() - beatAt > BEAT_MS * 3

    private fun renew(app: Context) {
        beatAt = SystemClock.elapsedRealtime()
        socket?.cancel()
        socket = null
        connected = false
        connect(app)
    }

    fun send(type: String, vararg fields: Pair<String, Any>) {
        val message = JSONObject().put("type", type)
        fields.forEach { message.put(it.first, it.second) }
        socket?.send(message.toString())
    }

    fun speak(index: Int) {
        socket?.send(JSONObject().put("type", "speak").put("id", Suggestions.id).put("index", index).toString())
    }

    fun stopAi() {
        socket?.send(JSONObject().put("type", "stop").toString())
    }

    fun profile(context: Context, key: String): String = prefs(context).getString(key, "") ?: ""

    /** What is changed here follows the owner to their other phones. */
    fun saveProfile(context: Context, key: String, value: String) {
        if (value == profile(context, key)) return
        prefs(context).edit().putString(key, value).putLong("at_$key", System.currentTimeMillis()).apply()
        Books.soon(context)
    }

    private fun shared(key: String) = key == "mix" || key == "owner" || key.startsWith("examples_")

    fun settings(context: Context): Map<String, Dated> = prefs(context).all.filterKeys(::shared)
        .mapValues { Dated(it.value as String, prefs(context).getLong("at_${it.key}", 0)) }

    fun replaceSettings(context: Context, settings: Map<String, Dated>) {
        prefs(context).edit().clear().apply { settings.forEach { (key, s) -> putString(key, s.value).putLong("at_$key", s.at) } }.apply()
        sendProfile(context)
    }

    /** The owner's usual mix, or one of their own in words. */
    fun saveMix(context: Context, mix: String) {
        saveProfile(context, "mix", mix)
        sendProfile(context)
    }

    /** What the owner said they would answer, for each situation, in this mix. */
    fun examples(context: Context, mix: String): List<String> {
        val saved = profile(context, "examples_$mix")
        val given = if (saved.isEmpty()) emptyList() else saved.split("\n")
        return List(SITUATIONS.size) { given.getOrElse(it) { "" } } // more moments were added later
    }

    fun saveExamples(context: Context, mix: String, answers: List<String>) {
        saveProfile(context, "examples_$mix", answers.joinToString("\n") { it.replace("\n", " ").trim() })
        sendProfile(context)
    }

    /** One answer, here and in the private store. */
    fun saveAnswers(context: Context, mix: String, answers: List<String>) {
        saveExamples(context, mix, answers)
        if (!Account.ready) return
        val all = JSONArray(SITUATIONS.zip(answers).map { (moment, text) -> JSONObject().put("moment", moment).put("text", text) })
        val request = Server.request("/answers").put(Cloud.body(JSONObject().put("mix", mix).put("answers", all))).build()
        kotlin.concurrent.thread { runCatching { fetch(request) } }
    }

    fun exampleText(context: Context, mix: String) = SITUATIONS.zip(examples(context, mix))
        .filter { it.second.isNotBlank() }.joinToString("\n") { "${it.first}: ${it.second}" }

    private fun sendProfile(context: Context) {
        socket?.send(
            JSONObject().put("type", "profile")
                .put("mix", profile(context, "mix"))
                .put("examples", exampleText(context, profile(context, "mix"))).toString()
        )
    }

    /** Tells Maya who she is about to talk to, never their number. The server forgets it after the call. */
    fun sendPerson(context: Context) {
        val number = CallService.instance?.talkingTo.orEmpty()
        val practice = Practice.person(context, number)
        val friend = practice ?: People.find(context, number) ?: Friend("", PhoneBook.nameOf(context, number).orEmpty())
        val mix = friend.mix.ifEmpty { profile(context, "mix") }
        socket?.send(
            JSONObject().put("type", "person").put("call", Join.callId).put("practice", practice != null).put("mix", mix).put("examples", exampleText(context, mix)).put("name", friend.name).put("relationship", friend.relationship).put("calls", friend.calls)
                .put("memories", writeMemories(friend.memories.takeLast(6)))
                .put("cards", writeCards(friend.cards.filter { it.id !in People.ticked && it.kind != "do" })).toString()
        )
    }

    fun connect(context: Context) {
        val app = context.applicationContext
        if (beating == null) {
            beating = app
            beat.run()
        } else if (wasFrozen()) {
            return renew(app)
        }
        if (socket != null || !Account.ready) return
        update("Connecting…")
        socket = http.newWebSocket(request("/app").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = ui(webSocket) {
                // the server replays the current call, so start clean
                Transcripts.clear()
                Suggestions.clear()
                connected = true
                session++
                tries = 0
                sendProfile(app)
                Books.soon(app) // another phone may have changed something
                if (Join.step != Join.Step.IDLE) sendPerson(app)
                update("Connected")
                Join.onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) = ui(webSocket) {
                val msg = JSONObject(text)
                if (msg.getString("type") == "transcript") {
                    Transcripts.add(msg.getString("speaker"), msg.getString("text"), msg.getBoolean("final"))
                    Calls.changed()
                } else if (msg.getString("type") == "suggestions") {
                    val items = msg.getJSONArray("items")
                    Suggestions.id = msg.getInt("id")
                    Suggestions.items = List(items.length()) { items.getString(it) }
                    Calls.changed()
                } else if (msg.getString("type") == "feeling") {
                    Suggestions.feeling = msg.getString("value")
                    Calls.changed()
                } else if (msg.getString("type") == "maya") {
                    Join.onServer(msg.getString("state"), msg.optString("why"))
                } else if (msg.getString("type") == "receipt") {
                    Receipts.arrived(msg)
                } else {
                    update(msg.getString("text"))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
                lost(webSocket, "Lost the connection", if (code == 4403) 403 else 0)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                lost(webSocket, "Can’t reach Maya", response?.code ?: 0)

            private fun lost(webSocket: WebSocket, why: String, code: Int) = ui(webSocket) {
                socket = null
                connected = false
                update(why)
                Account.refused(code)
                main.postDelayed({ connect(app) }, if (tries++ < 3) 500 else 3000)
            }
        })
    }

    private var tries = 0

    private fun ui(from: WebSocket, block: () -> Unit) {
        main.post { if (from === socket) block() }
    }

    private fun update(text: String) {
        status = text
        Calls.changed()
    }
}
