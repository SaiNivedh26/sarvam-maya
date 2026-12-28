package com.sarvammaya.app

import android.app.Activity
import android.media.MediaPlayer
import android.widget.Button
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** Who to call next, what to ask and what the owner promised, from the receipts of the last seven days. */
class YourWeek(private val activity: Activity) {
    val view = activity.column()
    private var shown = ""
    private var asking = false
    private var player: MediaPlayer? = null
    private var listen: Button? = null
    private var loading = false

    fun load() {
        if (!Account.ready) {
            shown = ""
            return view.removeAllViews()
        }
        if (asking) return
        asking = true
        Cloud.ask(activity, Server.request("/week")) { result ->
            asking = false
            result.fold({ if (it.toString() + People.all(activity).size != shown) show(it) }) { if (shown.isEmpty()) failed() }
        }
    }

    private fun failed() = view.run {
        removeAllViews()
        addView(activity.label("Your week", 24f, INK, 700, wide = true), activity.box(top = 30))
        addView(activity.label("Can’t reach Maya for it just now.", 17f, INK, 400), activity.box(top = 4))
        addView(activity.pill("Try again", WHITE, BLUE) { load() }, activity.box(top = 10))
    }

    private fun JSONArray.items() = List(length()) { getJSONObject(it) }

    private fun show(week: JSONObject) {
        stop()
        view.removeAllViews()
        shown = week.toString() + People.all(activity).size // their numbers may arrive later than the week
        val headline = week.optString("headline")
        if (headline.isEmpty()) return // no calls with Maya this week
        listen = activity.chip("Listen", BLUE) { if (player == null) play() else stop() }
        view.addView(activity.row().apply {
            addView(activity.label("Your week", 24f, INK, 700, wide = true), activity.box(0, weight = 1f))
            addView(listen)
        }, activity.box(top = 30))
        view.addView(activity.label(headline, 17f, INK, 400), activity.box(top = 4))
        week.getJSONArray("calls").items().forEach { c ->
            val name = c.getString("name")
            val number = People.all(activity).firstOrNull { it.name.equals(name, true) }?.number
            view.addView(activity.row().apply {
                background = rounded(WHITE, activity.dp(16).toFloat())
                setPadding(activity.dp(18), activity.dp(12), activity.dp(6), activity.dp(12))
                addView(activity.column().apply {
                    addView(activity.label(name, 19f, INK, 700))
                    addView(activity.label(c.getString("ask").ifEmpty { c.getString("why") }, 16f, INK, 400), activity.box(top = 2))
                }, activity.box(0, weight = 1f))
                if (number != null) addView(activity.iconButton(R.drawable.ic_call, GREEN, "Call $name") { activity.call(number) }, activity.box(activity.dp(48), activity.dp(48)))
            }, activity.box(top = 10))
        }
        val promises = week.getJSONArray("promises").items()
        if (promises.isEmpty()) return
        view.addView(activity.label("You promised", 19f, INK, 700, wide = true), activity.box(top = 18))
        promises.forEach { p ->
            val what = p.getString("what")
            fun plan() = activity.startActivity(CoworkActivity.promises(activity, "$what, promised to ${p.getString("name")}"))
            view.addView(activity.row().apply {
                background = rounded(WHITE, activity.dp(16).toFloat())
                setPadding(activity.dp(18), activity.dp(10), activity.dp(6), activity.dp(10))
                addView(activity.column().apply {
                    addView(activity.label(what, 18f, INK, 600))
                    addView(activity.label(p.getString("name"), 15f, GREY, 400), activity.box(top = 2))
                }, activity.box(0, weight = 1f))
                addView(activity.iconButton(R.drawable.ic_calendar, BLUE, "Plan: $what") { plan() }, activity.box(activity.dp(48), activity.dp(48)))
                isFocusable = true
                setOnClickListener { plan() }
            }, activity.box(top = 10))
        }
        view.addView(activity.pill("Plan them with Maya", BLUE, WHITE, R.drawable.ic_mic) { activity.startActivity(CoworkActivity.promises(activity)) }, activity.box(top = 12))
    }

    private fun play() {
        if (loading) return
        loading = true
        listen?.text = "Loading…"
        val file = File(activity.cacheDir, "week.mp3")
        thread {
            val result = runCatching {
                file.writeBytes(Server.fetch(Server.request("/week/audio").build()))
                MediaPlayer().apply { setDataSource(file.path); prepare() }
            }
            file.delete() // the player keeps what it has open
            activity.runOnUiThread {
                val wanted = loading && !activity.isDestroyed
                loading = false
                if (!wanted) return@runOnUiThread result.getOrNull()?.release() ?: Unit
                result.fold({
                    player = it
                    it.setOnCompletionListener { stop() }
                    it.start()
                    listen?.text = "Stop"
                }) { listen?.text = "Couldn’t load. Try again" }
            }
        }
    }

    fun stop() {
        loading = false
        player?.release()
        player = null
        listen?.text = "Listen"
    }
}
