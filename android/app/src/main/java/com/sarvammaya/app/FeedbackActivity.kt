package com.sarvammaya.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

private fun JSONArray.items() = List(length()) { getJSONObject(it) }
private fun JSONObject.score(name: String) = if (isNull(name)) null else getDouble(name)
private fun Double.shown() = String.format(Locale.ENGLISH, "%.1f", this)

/** The score of each call in order, 1 to 5. */
private class Trend(context: Context, private val scores: List<Double>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init { contentDescription = "Scores of the last calls: " + scores.joinToString { it.shown() } }

    override fun onDraw(canvas: Canvas) {
        val r = context.dp(6).toFloat()
        fun x(i: Int) = if (scores.size == 1) width / 2f else r + (width - 2 * r) * i / (scores.size - 1)
        fun y(s: Double) = (height - r - (height - 2 * r) * (s - 1) / 4).toFloat()
        paint.strokeWidth = context.dp(3).toFloat()
        paint.color = BLUE
        for (i in 1 until scores.size) canvas.drawLine(x(i - 1), y(scores[i - 1]), x(i), y(scores[i]), paint)
        scores.forEachIndexed { i, s ->
            paint.color = if (i == scores.lastIndex) RED else BLUE
            canvas.drawCircle(x(i), y(s), if (i == scores.lastIndex) r else r * 0.6f, paint)
        }
    }
}

/** Every call Maya spoke on, to hear and correct. What the owner corrects, she says from the next call on. */
class FeedbackActivity : Activity() {
    private lateinit var title: TextView
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private val call: String? by lazy { intent.getStringExtra(CALL) }
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private val sound by lazy { File(cacheDir, "call-$call.wav") }
    private var mix = "" // of the call being shown
    private var hint: TextView? = null // where the open correction says what is happening
    private val speech = SayIt(this) { hint?.text = it }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = label(if (call == null) "Feedback loop" else "", 28f, DUSK, 700, wide = true).apply { maxLines = 1 }
        content = column().apply { setPadding(dp(20), dp(20), dp(20), dp(34)) }
        scroll = ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_maya, DAY_SKY, title))
                addView(content)
            })
        }
        setContentView(scroll)
        bars(DAY_SKY, true, CREAM, true)
        if (call != null) load()
    }

    override fun onResume() {
        super.onResume()
        Server.connect(this)
        if (call == null) load() // a call may have been corrected or deleted
    }

    override fun onPause() {
        player?.takeIf { it.isPlaying }?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        speech.cancel()
        player?.release()
        if (call != null) sound.delete() // recordings stay in the store, not on the phone
        super.onDestroy()
    }

    private fun say(text: String, color: Int = GREY) {
        content.removeAllViews()
        content.addView(label(text, 18f, color, 400))
    }

    private fun load() {
        if (!Account.ready) return say("Sign in, and your calls will show up here.", INK)
        if (content.childCount == 0) say("Loading…")
        val one = call
        if (one != null) {
            Cloud.ask(this, Server.request("/calls/$one")) { result ->
                result.fold(::showCall) { say("This call isn’t here yet. Give it a few seconds after hanging up.", INK) }
            }
            return
        }
        thread {
            fun get(path: String) = JSONObject(String(Server.fetch(Server.request(path).build())))
            val result = runCatching {
                ratings = get("/ratings").getJSONArray("ratings").items()
                changes = get("/changes").getJSONArray("changes").items()
                Triple(get("/stats"), get("/lessons").getJSONArray("lessons").items(), get("/calls").getJSONArray("calls").items())
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.fold({ (stats, lessons, calls) -> showAll(stats, lessons, calls) }) { say("Can’t reach your calls. Check the internet and come back.", INK) }
            }
        }
    }

    // ----- all calls -----
    private var changes = emptyList<JSONObject>()
    private var ratings = emptyList<JSONObject>()
    private var tuning = "" // the language picked under How she sounds

    /** Setting how she sounds, for the mix the owner talks in or any other. */
    private fun listening() {
        var mix = tuning.ifEmpty { Server.profile(this, "mix").ifEmpty { "English" } }
        heading("How she sounds")
        content.addView(label("Set her speed, volume, tone and pitch. The listening test tunes her pauses as well.", 17f, INK, 400), box(top = 4))
        lateinit var which: Button
        which = pill("Language: $mix", WHITE, BLUE, R.drawable.ic_down) {
            val all = (listOf(mix) + MIXES).distinct()
            AlertDialog.Builder(this).setItems(all.toTypedArray()) { _, i ->
                mix = all[i]
                tuning = mix
                which.text = "Language: $mix"
            }.show()
        }
        content.addView(which, box(top = 12))
        content.addView(pill("Set speed, volume and tone", BLUE, WHITE) { startActivity(ListenActivity.open(this, mix, tone = true)) }, box(top = 8))
        content.addView(pill("Take the listening test", WHITE, BLUE) { startActivity(ListenActivity.open(this, mix)) }, box(top = 8))
    }

    /** Where a language stands with native speakers: only they can pass it. */
    private fun nativeCheck() {
        val mix = Server.profile(this, "mix").ifEmpty { return }
        val r = ratings.firstOrNull { it.getString("mix") == mix }
        val raters = r?.optInt("raters") ?: 0
        val words = when {
            r == null -> "Nobody has checked her $mix yet. It takes 3 native speakers."
            r.optBoolean("passed") -> "Passed by $raters native speakers, ${r.score("maya")!!.shown()} of 5."
            raters < 3 -> "${r.score("maya")!!.shown()} of 5 so far. ${3 - raters} more native ${if (raters == 2) "speaker" else "speakers"} needed."
            else -> "Not passed: ${r.score("maya")!!.shown()} of 5 from $raters people, and it takes 4."
        }
        heading("Native check")
        content.addView(label(words, 17f, INK, 400), box(top = 4))
        content.addView(pill("Ask a native speaker", WHITE, BLUE) { startActivity(NativeCheckActivity.open(this, mix)) }, box(top = 10))
    }

    /** Seconds before she answers and how far her voice moves, for the last calls: old to new, so a change shows. */
    private fun measured(title: String, unit: String, values: List<Double>, better: (Double, Double) -> Boolean) = row().apply {
        val first = values.first()
        val last = values.last()
        addView(label(title, 17f, INK, 600), box(0, weight = 1f))
        addView(label(if (values.size == 1) "${last.shown()} $unit" else "${first.shown()} → ${last.shown()} $unit", 17f, if (values.size > 1 && better(last, first)) GREEN else INK, 700))
    }

    private fun changed(c: JSONObject) = content.addView(column().apply {
        background = rounded(WHITE, dp(16).toFloat())
        setPadding(dp(18), dp(12), dp(18), dp(12))
        val kind = when (c.getString("kind")) { "voice" -> "How she sounds"; "hearing" -> "How she hears"; else -> "What she says" }
        addView(label("$kind  ·  ${DateUtils.getRelativeTimeSpanString(c.getLong("at"), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}", 14f, BLUE, 600))
        addView(label(c.getString("text"), 17f, INK, 400), box(top = 2))
    }, box(top = 10))

    private fun heading(text: String, top: Int = 30) = content.addView(label(text, 24f, INK, 700, wide = true), box(top = top))

    private fun card() = column().apply {
        background = rounded(WHITE, dp(16).toFloat())
        setPadding(dp(18), dp(14), dp(18), dp(14))
    }

    private fun showAll(stats: JSONObject, lessons: List<JSONObject>, calls: List<JSONObject>) {
        content.removeAllViews()
        if (calls.isEmpty()) {
            heading("Nothing to correct yet", 0)
            content.addView(label("After Maya’s next call you can hear it here, read it, and tell her what you would have said instead.", 17f, INK, 400), box(top = 6))
        }
        val trend = stats.getJSONArray("trend").items().mapNotNull { it.score("score") }
        if (trend.isNotEmpty()) {
            content.addView(card().apply {
                addView(row(label(trend.last().shown(), 54f, INK, 700, wide = true)).apply {
                    addView(label("out of 5 for sounding like\na friend, scored by another AI", 16f, GREY, 400), box(0, weight = 1f).apply { marginStart = dp(14) })
                })
                if (trend.size > 1) addView(Trend(this@FeedbackActivity, trend), box(height = dp(64), top = 10))
            })
            stats.getJSONArray("mixes").items().filter { it.score("score") != null }.forEach {
                val corrected = it.optInt("off")
                val more = if (corrected == 0) "" else "  ·  $corrected corrected"
                content.addView(row(label(it.getString("mix").ifEmpty { "English" }, 17f, INK, 600)).apply {
                    addView(label("${it.score("score")!!.shown()}  ·  ${it.optInt("said")} lines$more", 16f, GREY, 400).apply { gravity = Gravity.END }, box(0, weight = 1f))
                }, box(top = 10))
            }
        }

        val recent = calls.take(10).reversed()
        val waits = recent.mapNotNull { it.score("wait") }
        val ranges = recent.mapNotNull { it.score("range") }
        if (waits.isNotEmpty()) content.addView(measured("Quiet before she answers", "sec", waits) { now, then -> now < then }, box(top = 14))
        if (ranges.isNotEmpty()) content.addView(measured("Ups and downs in her voice", "notes", ranges) { now, then -> now > then }, box(top = 10))
        if (changes.isNotEmpty()) {
            heading("What changed")
            changes.take(5).forEach(::changed)
        }

        listening()
        nativeCheck()
        val ideas = lessons.filter { it.getString("status") == "suggested" }
        if (ideas.isNotEmpty()) {
            heading("Would you say this?")
            ideas.take(5).forEach(::lesson)
        }

        val learned = lessons.filter { it.getString("status") == "live" || it.getString("status") == "off" }
        if (learned.isNotEmpty()) {
            heading("What she has learned")
            learned.take(6).forEach(::lesson)
            if (learned.size > 6) showMore(learned.drop(6))
        }
        if (calls.isNotEmpty()) heading("Your calls")
        calls.forEach { c ->
            val time = DateUtils.getRelativeTimeSpanString(c.getLong("started"), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            val about = listOfNotNull(time.toString(), length(c.getInt("seconds")), c.getString("mix").ifEmpty { null }, c.score("score")?.let { "${it.shown()} of 5" })
            content.addView(card().apply {
                addView(label(c.getString("name").ifEmpty { "Unknown" }, 21f, INK, 700, wide = true))
                addView(label(about.joinToString("  ·  "), 15f, GREY, 400), box(top = 2))
                val summary = c.optString("summary").takeIf { it.isNotEmpty() && it != "null" }
                if (summary != null) addView(label(summary, 16f, INK, 400).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, box(top = 6))
                isFocusable = true
                setOnClickListener { startActivity(open(context, c.getString("id"))) }
            }, box(top = 10))
        }
    }

    private fun showMore(rest: List<JSONObject>) {
        lateinit var more: View
        more = pill("Show ${rest.size} more", CREAM, BLUE) {
            val at = content.indexOfChild(more)
            content.removeView(more)
            rest.forEachIndexed { i, l -> lesson(l, at + i) }
        }
        content.addView(more, box(top = 6))
    }

    private fun lesson(l: JSONObject, at: Int = -1) {
        val swap = l.getString("kind") == "swap"
        val mine = l.getString("source") == "you"
        var on = l.getString("status") == "live"
        val idea = l.getString("status") == "suggested"
        val from = if (mine) "from you" else "won ${l.optInt("wins")} to ${l.optInt("losses")} in a blind test"
        val words = column().apply {
            addView(label(if (swap) l.getString("before") else "“${l.getString("before")}”", 15f, GREY, 400))
            addView(label(l.getString("after"), 18f, INK, 600), box(top = 2))
            addView(label("${l.getString("mix").ifEmpty { "English" }}  ·  $from", 14f, GREY, 400), box(top = 4))
        }
        content.addView(row().apply {
            background = rounded(WHITE, dp(16).toFloat())
            setPadding(dp(18), dp(12), dp(8), dp(12))
            addView(words, box(0, weight = 1f))
            addView(pill("", WHITE, BLUE) {}.apply {
                fun look() {
                    text = if (on) "On" else if (idea) "Use" else "Off"
                    contentDescription = if (on) "In use. Tap to stop using it" else "Not used. Tap to use it"
                    words.alpha = if (on || idea) 1f else 0.45f
                }
                look()
                setOnClickListener {
                    on = !on
                    look()
                    val wanted = Cloud.body(JSONObject().put("status", if (on) "live" else "off"))
                    Cloud.ask(this@FeedbackActivity, Server.request("/lessons/${l.getString("id")}").post(wanted)) {
                        it.onSuccess { Server.send("learn") }.onFailure { on = !on; look() }
                    }
                }
            }, box(dp(64)))
        }, at, box(top = 10))
    }

    // ----- one call -----
    private fun length(seconds: Int) = if (seconds < 60) "$seconds sec" else "${seconds / 60} min"

    private fun showCall(c: JSONObject) {
        content.removeAllViews()
        title.text = c.getString("name").ifEmpty { "Unknown" }
        mix = c.getString("mix")
        val time = DateUtils.formatDateTime(this, c.getLong("started"), DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        content.addView(label(listOf(time, length(c.getInt("seconds")), c.getString("mix")).filter { it.isNotEmpty() }.joinToString("  ·  "), 16f, GREY, 400))
        val receipt = c.getJSONObject("receipt")
        receipt.optString("summary").takeIf { it.isNotEmpty() }?.let { content.addView(label(it, 19f, INK, 500), box(top = 8)) }
        if (c.getBoolean("audio")) content.addView(playerBar(c.getInt("seconds")), box(top = 16))
        content.addView(label("Tap “I’d say…” and say it your way. She takes your words and how you say them into the next call.", 16f, INK, 400), box(top = 16))
        c.getJSONArray("lines").items().forEach(::line)
        content.addView(pill("Delete this call", CREAM, RED) {
            AlertDialog.Builder(this).setMessage("Delete this call, with its recording and words? This can’t be undone.").setNegativeButton("Keep", null)
                .setPositiveButton("Delete") { _, _ ->
                    Cloud.ask(this, Server.request("/calls/$call").delete()) { result ->
                        result.fold({ finish() }) { Update.toast(this, "It wasn’t deleted. Try again.") }
                    }
                }.show()
        }, box(top = 28))
    }

    private var jump: (Int) -> Unit = {}

    private fun playerBar(seconds: Int): View {
        val time = label(length(seconds), 15f, WHITE)
        val bar = SeekBar(this).apply {
            max = seconds * 1000
            progressTintList = android.content.res.ColorStateList.valueOf(WHITE)
            thumbTintList = progressTintList
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(EDGE)
            contentDescription = "Place in the recording"
        }
        lateinit var button: android.widget.ImageButton
        fun look(playing: Boolean) {
            button.setImageDrawable(icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play, WHITE))
            button.contentDescription = if (playing) "Pause" else "Play the call"
        }
        val tick = object : Runnable {
            override fun run() {
                val p = player ?: return
                bar.progress = p.currentPosition
                time.text = "%d:%02d".format(p.currentPosition / 60000, p.currentPosition / 1000 % 60)
                if (p.isPlaying) main.postDelayed(this, 200) else look(false)
            }
        }
        fun play(from: Int? = null) {
            val p = player ?: return
            from?.let(p::seekTo)
            p.start()
            look(true)
            main.removeCallbacks(tick)
            main.post(tick)
        }
        var loading = false
        fun ready(then: () -> Unit) {
            if (player != null) return then()
            if (loading) return
            loading = true
            time.text = "Loading…"
            thread {
                val result = runCatching {
                    sound.writeBytes(Server.fetch(Server.request("/calls/$call/audio").build()))
                    MediaPlayer().apply { setDataSource(sound.path); prepare() }
                }
                runOnUiThread {
                    loading = false
                    if (isDestroyed) return@runOnUiThread result.getOrNull()?.release() ?: Unit
                    result.fold({ player = it; bar.max = it.duration; then() }) { time.text = "Couldn’t load" }
                }
            }
        }
        jump = { at -> ready { play(at) } }
        button = iconButton(R.drawable.ic_play, WHITE, "Play the call") {
            ready { if (player!!.isPlaying) { player!!.pause(); look(false) } else play() }
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, to: Int, byHand: Boolean) {}
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) = ready { play(s.progress) }
        })
        return row(button.apply { layoutParams = box(dp(52), dp(52)) }).apply {
            background = rounded(BLUE, dp(16).toFloat())
            setPadding(dp(6), dp(8), dp(18), dp(8))
            addView(bar, box(0, dp(44), 1f))
            addView(time)
        }
    }

    private fun line(l: JSONObject) {
        val maya = l.getString("who") == "Maya"
        val big = dp(22).toFloat()
        val small = dp(6).toFloat()
        content.addView(column().apply {
            gravity = if (maya) Gravity.END else Gravity.START
            addView(label(l.getString("text"), 18f, if (maya) WHITE else INK, 400).apply {
                maxWidth = dp(300)
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = if (maya) rounded(BLUE, big, small, big, big) else rounded(WHITE, small, big, big, big)
                contentDescription = "$text. Tap to hear it"
                setOnClickListener { jump(l.getInt("at")) }
            }, box(WRAP))
            if (l.getString("text").any { it.isLetter() && it.code > 0x24F }) addView(english(l.getInt("n")))
            if (maya) addView(correction(l))
        }, box(top = 12))
    }

    private fun small(text: String, tap: () -> Unit) = pill(text, CREAM, BLUE, onClick = tap).apply {
        textSize = 15f
        minHeight = dp(44)
        minimumHeight = dp(44)
        setPadding(dp(12), 0, dp(12), 0)
    }

    /** What the line means, for a language the owner can't read. */
    private fun english(n: Int): View {
        lateinit var button: Button
        button = small("In English") {
            button.isEnabled = false
            button.text = "Translating…"
            Cloud.ask(this, Server.request("/calls/$call/lines/$n/english")) { result ->
                val words = result.getOrNull()?.optString("english").orEmpty()
                if (words.isEmpty()) {
                    button.isEnabled = true
                    button.text = "Couldn’t translate. Try again"
                } else {
                    val place = button.parent as LinearLayout
                    val at = place.indexOfChild(button)
                    place.removeView(button)
                    place.addView(label(words, 16f, INK, 400).apply {
                        maxWidth = dp(300)
                        setPadding(dp(16), dp(4), dp(16), dp(4))
                        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    }, at, box(WRAP))
                }
            }
        }
        button.layoutParams = box(WRAP)
        return button
    }

    /** Like me, or what the owner would have said. */
    private fun correction(l: JSONObject) = column().apply {
        gravity = Gravity.END
        val buttons = row().apply { gravity = Gravity.END }
        val better = l.optString("better")
        val field = input("How would you say it?", l.optString("fix").ifEmpty { better }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val save = pill("Teach her", BLUE, WHITE) {}
        val note = label(SayIt.NOTE, 15f, GREY, 400)
        lateinit var mic: android.widget.Button
        mic = pill("Say it", BLUE, WHITE, R.drawable.ic_mic) {
            hint = note
            speech.toggle(mix, moodOf(l.optString("feeling")), "$call ${l.getInt("n")}", { mic.text = if (speech.on) "Done" else "Say it again" }) { text, full ->
                field.setText(text)
                note.text = if (full > 0) SayIt.progress(moodOf(l.optString("feeling")), full) else "Check the words, then tap Teach her."
            }
        }
        val done = label("", 15f, GREEN, 600)

        fun send(verdict: String, fix: String) {
            val body = Cloud.body(JSONObject().put("verdict", verdict).put("fix", fix))
            Cloud.ask(this@FeedbackActivity, Server.request("/calls/$call/lines/${l.getInt("n")}").post(body)) { result ->
                result.onSuccess {
                    listOf(buttons, note, mic, field, save).forEach { it.show(false) }
                    done.show(true)
                    done.text = if (verdict == "good") "She’ll keep talking like this." else "Learned: “$fix”"
                    Server.send("learn")
                }.onFailure { Update.toast(context, "That didn’t save. Try again.") }
            }
        }
        if (!l.isNull("score")) buttons.addView(label("${l.getInt("score")} of 5", 14f, GREY, 400))
        buttons.addView(small("Sounds like me") { send("good", "") })
        buttons.addView(small("I’d say…") {
            listOf(note, mic, field, save).forEach { it.show(true) }
            save.post { save.requestRectangleOnScreen(android.graphics.Rect(0, 0, save.width, save.height + dp(24))) }
        })
        save.setOnClickListener {
            val said = field.text.toString().trim()
            if (said.isEmpty()) field.error = "Say it or write it" else send("formal", said)
        }
        addView(buttons)
        addView(note, box(top = 4))
        addView(mic, box(top = 8))
        addView(field, box(top = 8))
        addView(save, box(WRAP, top = 8))
        addView(done, box(WRAP, top = 6))
        listOf(note, mic, field, save, done).forEach { it.show(false) }
        when (l.optString("verdict")) {
            "good" -> { buttons.show(false); done.show(true); done.text = "Sounds like you" }
            "formal", "wrong" -> { buttons.show(false); done.show(true); done.text = "You’d say “${l.optString("fix")}”" }
        }
    }

    companion object {
        private const val CALL = "call"

        fun open(context: Context, call: String) = Intent(context, FeedbackActivity::class.java).putExtra(CALL, call)
    }
}
