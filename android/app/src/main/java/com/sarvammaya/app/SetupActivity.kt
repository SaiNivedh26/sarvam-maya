package com.sarvammaya.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaPlayer
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.FormBody
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** How many of the everyday moments setup asks. */
const val SETUP_QUESTIONS = 10

/**
 * Ten everyday questions, answered aloud. They are all Maya knows about how this person talks: their words, how much
 * English they use, and the sound of their voice. In a mix nobody has answered, she keeps to plain speech.
 */
class SetupActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var title: TextView
    private var mix = ""
    private var at = 0
    private var answers = mutableListOf<String>()
    private var player: MediaPlayer? = null
    private var box: EditText? = null
    private val speech = SayIt(this) { status.text = it }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = label("Teach Maya to talk like you", 24f, DUSK, 700, wide = true)
        content = column().apply { setPadding(dp(20), dp(20), dp(20), dp(34)) }
        status = label("", 16f, INK, 600).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            isFillViewport = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_voice, DAY_SKY, title))
                addView(content)
            })
        })
        bars(DAY_SKY, true, CREAM, true)
        mix = intent.getStringExtra(MIX) ?: Server.profile(this, "mix")
        if (mix.isEmpty()) language() else begin(mix)
    }

    override fun onResume() {
        super.onResume()
        Server.connect(this)
    }

    override fun onPause() {
        keep()
        speech.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        player?.release()
        super.onDestroy()
    }

    private fun page(vararg views: Pair<View, Int>) {
        content.removeAllViews()
        (status.parent as? LinearLayout)?.removeView(status)
        status.text = ""
        views.forEach { (view, top) -> content.addView(view, box(top = top)) }
    }

    private fun language() {
        page(label("How do you talk with your people?", 30f, INK, 700, wide = true) to 0, label("Pick the one you use most. You can teach her the others later.", 17f, INK, 400) to 6)
        (MIXES).forEachIndexed { i, name -> content.addView(pill(name, WHITE, BLUE) { begin(name) }, box(top = if (i == 0) 18 else 8)) }
    }

    private fun begin(chosen: String) {
        mix = chosen
        Server.saveMix(this, mix)
        answers = Server.examples(this, mix).toMutableList()
        at = (0 until SETUP_QUESTIONS).firstOrNull { answers[it].isBlank() } ?: 0
        question()
    }

    // ----- one question -----
    private fun question() {
        val count = Steps(this, answers.take(SETUP_QUESTIONS).map { it.isNotBlank() }, at)
        val field = input("Your answer", answers[at], InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        box = field
        lateinit var next: View
        lateinit var mic: android.widget.Button
        fun look() {
            mic.text = if (speech.on) "Done talking" else if (field.text.isBlank()) "Answer out loud" else "Say it again"
            field.show(field.text.isNotBlank())
            next.enable(!speech.on)
            (next as android.widget.Button).text = if (field.text.isBlank()) "Skip" else if (at == SETUP_QUESTIONS - 1) "Finish" else "Next"
        }
        next = pill("", CREAM, BLUE) { keep(); if (at < SETUP_QUESTIONS - 1) { at++; question() } else finished() }
        mic = pill("", RED, WHITE) {
            speech.toggle(mix, moodOf(at), SITUATIONS[at], ::look) { text, _ ->
                field.setText(text)
                keep()
                look()
                status.text = "Fix any word she got wrong, then tap Next."
            }
        }
        page(count to 0, label("${at + 1} of $SETUP_QUESTIONS", 15f, GREY, 600) to 12, label(SITUATIONS[at], 32f, INK, 700, wide = true) to 2,
            label("What do you say back? Talk like it’s them on the phone, in your $mix.", 17f, INK, 400) to 8, mic to 22, status to 12, field to 12, next to 12)
        if (at > 0) content.addView(pill("Back", CREAM, GREY) { keep(); at--; question() })
        if (at == 0) content.addView(label(SayIt.NOTE, 15f, GREY, 400), box(top = 16))
        look()
    }

    private fun keep() {
        val said = box?.text?.toString()?.replace("\n", " ")?.trim() ?: return
        if (said == answers[at]) return
        answers[at] = said
        Server.saveAnswers(this, mix, answers)
    }

    // ----- what she learned -----
    private fun finished() {
        box = null
        page(label("Listening to how you talk…", 28f, INK, 700, wide = true) to 0, status to 10)
        ask("/clone/style", "examples" to Server.exampleText(this, mix)) { made ->
            val o = JSONObject(String(made))
            val forms = o.getJSONArray("forms").let { f -> List(f.length()) { f.getString(it) } }
            if (!o.getBoolean("ready")) {
                page(label("A few more, please", 30f, INK, 700, wide = true) to 0,
                    label("Maya needs ${o.getInt("need")} answers to talk like you, and has ${o.getInt("answers")}. Until then she keeps to simple, plain $mix.", 18f, INK, 400) to 8,
                    pill("Answer more", BLUE, WHITE) { begin(mix) } to 20, pill("Later", CREAM, BLUE) { finish() } to 6)
                return@ask
            }
            val english = when (o.getInt("english")) { in 0..9 -> "hardly any English"; in 10..29 -> "a little English"; in 30..59 -> "a lot of English"; else -> "mostly English" }
            page(label("This is how you talk", 30f, INK, 700, wide = true) to 0,
                label("You use $english, about ${o.getInt("words")} words at a time.", 18f, INK, 400) to 10,
                label(if (forms.isEmpty()) "She’ll use the words from your answers." else "Your short forms: ${forms.joinToString(", ")}", 18f, INK, 400) to 6,
                label("Something off? Go back and fix that answer, or correct her after any call.", 16f, GREY, 400) to 12,
                pill("Hear her", BLUE, WHITE, R.drawable.ic_play) { hear() } to 20, pill("Change an answer", CREAM, BLUE) { at = 0; question() } to 6,
                pill("Done", CREAM, BLUE) { finish() } to 0, status to 8)
        }
    }

    private fun hear() {
        status.text = "Getting it ready…"
        ask("/clone/preview", "language" to cloneCode(mix)) { sound ->
            val file = File(cacheDir, "setup.mp3").apply { writeBytes(sound) }
            player?.release()
            player = MediaPlayer().apply { setDataSource(file.path); setOnCompletionListener { file.delete() }; prepare(); start() }
            status.text = ""
        }
    }

    private fun ask(path: String, vararg fields: Pair<String, String>, done: (ByteArray) -> Unit) {
        val body = FormBody.Builder().add("mix", mix).apply { fields.forEach { add(it.first, it.second) } }.build()
        val request = Server.request(path).post(body).build()
        thread {
            val result = runCatching { Server.fetch(request) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.fold(done) {
                    status.text = if (it is IllegalStateException) it.message else "Can’t reach Maya’s server. Your answers are saved."
                    if (path == "/clone/style") content.addView(pill("Try again", BLUE, WHITE) { finished() }, box(top = 14))
                }
            }
        }
    }

    /** One mark for each question: filled when answered, ringed for the one on screen. */
    private class Steps(context: Context, private val done: List<Boolean>, private val now: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init { contentDescription = "${done.count { it }} of ${done.size} answered" }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(10))

        override fun onDraw(canvas: Canvas) {
            val gap = context.dp(5).toFloat()
            val each = (width - gap * (done.size - 1)) / done.size
            done.forEachIndexed { i, answered ->
                paint.color = if (i == now) RED else if (answered) BLUE else WHITE
                val x = i * (each + gap)
                canvas.drawRoundRect(x, 0f, x + each, height.toFloat(), height / 2f, height / 2f, paint)
            }
        }
    }

    companion object {
        private const val MIX = "mix"

        fun open(context: Context, mix: String) = Intent(context, SetupActivity::class.java).putExtra(MIX, mix)

        /** Signed in, and nobody has told Maya how they talk yet. */
        fun needed(context: Context) = Account.ready && Server.examples(context, Server.profile(context, "mix")).all { it.isBlank() } &&
            !context.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("offered", false)

        fun forget(context: Context) = context.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().clear().apply()

        fun offered(context: Context) = context.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("offered", true).apply()
    }
}
