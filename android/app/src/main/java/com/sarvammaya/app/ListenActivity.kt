package com.sarvammaya.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.FormBody
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * Tuning Maya's pauses, punctuation and speed by ear. Each line is played two ways, and the owner picks one without
 * knowing which is how she talks now. Then they can tap where they would pause. It works for any mix and any voice.
 */
class ListenActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private val mix by lazy { intent.getStringExtra(MIX).orEmpty() }
    private var test = JSONObject()
    private val votes = StringBuilder()
    private var player: MediaPlayer? = null
    private var changed = emptyList<String>()
    private var settled = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        content = column().apply { setPadding(dp(20), dp(20), dp(20), dp(34)) }
        status = label("", 16f, INK, 600).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_voice, DAY_SKY, label("Listening test", 28f, DUSK, 700, wide = true)))
                addView(content)
            })
        })
        bars(DAY_SKY, true, CREAM, true)
        start()
    }

    override fun onPause() {
        quiet()
        super.onPause()
    }

    private fun page(vararg views: Pair<View, Int>) {
        quiet()
        content.removeAllViews()
        status.text = ""
        views.forEach { (view, top) -> content.addView(view, box(top = top)) }
    }

    // ----- which sounds more like you -----
    private fun start() {
        lateinit var go: Button
        go = pill("Start", BLUE, WHITE) {
            go.enable(false)
            status.text = "Making the clips…"
            ask("/rhythm/test", "moments" to SITUATIONS.joinToString("\n"), failed = { go.enable(true) }) {
                test = JSONObject(String(it))
                votes.clear()
                pair()
            }
        }
        page(label("Tune how she speaks $mix", 30f, INK, 700, wide = true) to 0,
            label("You’ll hear each line two ways. Pick the one that sounds more like you. She changes her pauses, punctuation or speed only when one way clearly wins.", 17f, INK, 400) to 8,
            go to 20, status to 12)
    }

    private fun pair() {
        val pairs = test.getJSONArray("pairs")
        if (votes.length == pairs.length()) return finished()
        val p = pairs.getJSONObject(votes.length)
        val heard = mutableSetOf<String>()
        val choices = listOf("a" to "A sounds more like me", "b" to "B sounds more like me", "-" to "Can’t tell").map { (vote, words) ->
            pill(words, WHITE, BLUE) { votes.append(vote); pair() }.apply { enable(false) }
        }
        fun side(key: String, name: String) = pill("Play $name", BLUE, WHITE, R.drawable.ic_play) {
            play(Base64.decode(p.getString(key), Base64.DEFAULT))
            heard += key
            if (heard.size == 2) choices.forEach { it.enable(true) }
        }
        page(label("${votes.length + 1} of ${pairs.length()}", 15f, GREY, 600) to 0, label(p.getString("text"), 26f, INK, 700) to 6,
            row(side("a", "A"), side("b", "B")).apply {
                (0..1).forEach { i -> (getChildAt(i).layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = 1f; if (i == 1) marginStart = dp(10) } }
            } to 18, choices[0] to 22, choices[1] to 8, choices[2] to 8, status to 10)
    }

    private fun finished() {
        page(label("Working it out…", 28f, INK, 700, wide = true) to 0, status to 10)
        ask("/rhythm/result", "id" to test.getString("id"), "votes" to votes.toString(),
            failed = { content.addView(pill("Start again", BLUE, WHITE) { start() }, box(top = 14)) }) {
            val o = JSONObject(String(it))
            changed = o.getJSONArray("changed").let { c -> List(c.length()) { i -> c.getString(i) } }
            settled = o.getBoolean("settled")
            teach(0)
        }
    }

    // ----- where would you pause -----
    private fun teach(at: Int) {
        val lines = test.getJSONArray("teach")
        if (at == lines.length()) return done()
        val words = lines.getString(at).split(" ").filter { it.isNotEmpty() }
        val was = words.map { word -> word.takeLastWhile { it in MARKS } }
        val marks = was.toMutableList()
        fun line() = words.indices.joinToString(" ") { words[it].dropLast(was[it].length) + marks[it] }
        val flow = Flow(this)
        words.forEachIndexed { i, _ ->
            lateinit var chip: Button
            fun look() {
                val on = marks[i].isNotEmpty()
                chip.text = words[i].dropLast(was[i].length) + marks[i]
                chip.background = rounded(if (on) BLUE else WHITE, dp(14).toFloat())
                chip.setTextColor(if (on) WHITE else INK)
                chip.contentDescription = chip.text.toString() + if (i == words.lastIndex) "" else if (on) ", pause after" else ", no pause"
            }
            chip = pill("", WHITE, INK) {
                if (i == words.lastIndex) return@pill
                marks[i] = if (marks[i].isNotEmpty()) "" else was[i].ifEmpty { "," }
                look()
            }
            chip.minWidth = 0
            chip.minimumWidth = 0
            chip.setPadding(dp(14), dp(10), dp(14), dp(10))
            look()
            flow.addView(chip)
        }
        lateinit var keep: Button
        keep = pill("That’s how I’d say it", BLUE, WHITE) {
            keep.enable(false)
            ask("/rhythm/teach", "text" to line(), failed = { keep.enable(true) }) { teach(at + 1) }
        }
        page(label("${at + 1} of ${lines.length()}", 15f, GREY, 600) to 0, label("Where would you pause?", 30f, INK, 700, wide = true) to 2,
            label("Tap a word to pause after it. Blue words have a pause.", 17f, INK, 400) to 6, flow to 16,
            pill("Hear it", WHITE, BLUE, R.drawable.ic_play) { status.text = "Getting it ready…"; ask("/rhythm/say", "text" to line()) { status.text = ""; play(it) } } to 20,
            keep to 8, pill("Skip this line", CREAM, BLUE) { teach(at + 1) } to 4, status to 8)
    }

    private fun done() {
        val words = if (changed.isEmpty()) "Nothing won clearly, so she keeps her pauses and speed." else "From the next call:"
        page(label(if (changed.isEmpty()) "She stays as she is" else "She changed", 30f, INK, 700, wide = true) to 0, label(words, 18f, INK, 400) to 8)
        changed.forEach { content.addView(label(it, 20f, INK, 600), box(top = 6)) }
        if (!settled) {
            content.addView(label("There’s more to compare. Each test tries the next step.", 16f, GREY, 400), box(top = 12))
            content.addView(pill("Test again", WHITE, BLUE) { start() }, box(top = 14))
        }
        content.addView(pill("Done", BLUE, WHITE) { finish() }, box(top = 10))
    }

    // ----- sound and server -----
    private fun play(sound: ByteArray) {
        quiet()
        val file = File(cacheDir, "listen.wav").apply { writeBytes(sound) }
        player = runCatching { MediaPlayer().apply { setDataSource(file.path); prepare(); start() } }
            .onFailure { status.text = "Couldn’t play that. Try again." }.getOrNull()
        file.delete()
    }

    private fun quiet() {
        player?.release()
        player = null
    }

    private fun ask(path: String, vararg fields: Pair<String, String>, failed: () -> Unit = {}, done: (ByteArray) -> Unit) {
        val body = FormBody.Builder().add("mix", mix).apply { fields.forEach { add(it.first, it.second) } }.build()
        val request = Server.request(this, path).post(body).build()
        thread {
            val result = runCatching { Server.fetch(request) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.fold(done) {
                    status.text = if (it is IllegalStateException) it.message else "Can’t reach Maya’s server."
                    failed()
                }
            }
        }
    }

    /** Words that wrap like text. */
    private class Flow(context: Context) : ViewGroup(context) {
        private val gap = context.dp(6)

        private fun place(width: Int, put: (View, Int, Int) -> Unit): Int {
            var x = 0
            var y = 0
            var tall = 0
            for (i in 0 until childCount) {
                val v = getChildAt(i)
                if (x > 0 && x + v.measuredWidth > width) { x = 0; y += tall + gap; tall = 0 }
                put(v, x, y)
                x += v.measuredWidth + gap
                tall = maxOf(tall, v.measuredHeight)
            }
            return y + tall
        }

        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            measureChildren(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            setMeasuredDimension(width, place(width) { _, _, _ -> })
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            place(r - l) { v, x, y -> v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight) }
        }
    }

    companion object {
        private const val MIX = "mix"
        private const val MARKS = ",.!?।"

        fun open(context: Context, mix: String) = Intent(context, ListenActivity::class.java).putExtra(MIX, mix)
    }
}
