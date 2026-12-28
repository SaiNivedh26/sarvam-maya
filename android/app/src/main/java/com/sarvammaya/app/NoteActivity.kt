package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID
import kotlin.concurrent.thread

private const val SECONDS = 25 // Sarvam's direct transcription takes clips under 30 seconds
private const val SENTENCE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

/** After a call: a short note becomes a memory and cards, which the owner checks before anything is saved. */
class NoteActivity : Activity() {
    private enum class Step { ASK, RECORDING, WORKING, REVIEW }

    private class Draft(val card: Card, var kind: String, val line: EditText)

    private var step = Step.ASK
    private var typing = false
    private var clip: ByteArray? = null // kept in memory so a failed upload can be retried
    private var paper: ByteArray? = null
    private var failed = false
    private val drafts = mutableListOf<Draft>()

    private lateinit var number: String
    private var known: Friend? = null

    private lateinit var name: EditText
    private lateinit var relationship: EditText
    private lateinit var calls: EditText
    private lateinit var language: Spinner
    private var mixes = emptyList<String>()
    private lateinit var typed: EditText
    private lateinit var ask: LinearLayout
    private lateinit var typeBox: LinearLayout
    private lateinit var photo: Button
    private lateinit var review: LinearLayout
    private lateinit var heard: TextView
    private lateinit var memory: EditText
    private lateinit var feelings: Spinner
    private lateinit var cards: LinearLayout
    private lateinit var addCard: Button
    private lateinit var status: TextView
    private lateinit var record: Button
    private lateinit var type: Button
    private lateinit var skip: Button
    private lateinit var controls: LinearLayout
    private lateinit var retry: Button
    private lateinit var byHand: Button
    private lateinit var save: Button

    @Volatile
    private var stop = false

    @Volatile
    private var closed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        number = intent.getStringExtra(NUMBER) ?: return finish()
        known = People.find(this, number)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val minutes = intent.getIntExtra(MINUTES, -1)
        val length = when {
            minutes < 0 -> ""
            minutes == 0 -> "  ·  under a minute"
            else -> "  ·  $minutes min"
        }
        val side = { p: LinearLayout.LayoutParams -> p.apply { marginStart = dp(20); marginEnd = dp(20) } }

        typeBox = column().apply {
            typed = field("Your note", "e.g. Her knee hurts. Ravi’s exam is on Friday.", "", SENTENCE or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            typed.minLines = 3
            typed.gravity = Gravity.TOP
            addView(pill("Write my cards", BLUE, WHITE) {
                clip = null
                paper = null
                if (typed.text.isBlank()) typed.error = "Write a few words first" else if (named()) send()
            }, box(top = 12))
        }
        ask = column().apply {
            addView(label(People.nameOf(this@NoteActivity, number) + length, 17f, GREY))
            addView(label("What did you two talk about, and how were they?", 26f, INK, 700, wide = true), box(top = 6))
            val who = column().apply {
                name = field("Their name", "e.g. Amma", known?.name ?: PhoneBook.nameOf(this@NoteActivity, number).orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
                relationship = field("Who they are to you", "e.g. my mother", known?.relationship.orEmpty(), SENTENCE)
                calls = field("What you call them", "e.g. thatha, acha, sir", known?.calls.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
                mixes = mixChoices(known?.mix.orEmpty())
                language = picker(mixes).apply { setSelection(mixes.indexOf(known?.mix.orEmpty()).coerceAtLeast(0)) }
                addView(label("How you talk with them", 15f, INK, 600).apply { labelFor = language.id }, box(top = 18))
                addView(language, box(height = dp(54), top = 7))
            }
            who.show(known == null)
            addView(who)
            addView(typeBox)
            photo = pill("Add a photo of a paper", WHITE, BLUE) {
                if (named()) startActivityForResult(
                    Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf")), PAPER)
            }
            addView(photo, box(top = 18))
            addView(label("An invitation, a school notice, a report. Maya turns it into things to say, and doesn’t keep the picture.", 15f, GREY, 400), box(top = 6))
            if (known == null) addView(pill("Never ask for this number", WHITE, GREY) {
                People.save(this@NoteActivity, Friend(number, muted = true))
                finish()
            }, box(top = 14))
        }
        review = column().apply {
            addView(label("For next time", 26f, INK, 700, wide = true))
            heard = label("", 15f, GREY, 400)
            addView(heard, box(top = 6))
            memory = field("What Maya will remember", "Nothing yet", "", SENTENCE or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            feelings = picker(listOf("Not sure") + FEELINGS.keys.map { it.replaceFirstChar(Char::uppercase) })
            addView(label("How they seemed", 15f, INK, 600).apply { labelFor = feelings.id }, box(top = 18))
            addView(feelings, box(height = dp(54), top = 7))
            addView(label("Things to say", 15f, INK, 600), box(top = 18))
            cards = column()
            addView(cards)
            addCard = pill("Add a card", WHITE, BLUE) { addDraft(Card(UUID.randomUUID().toString(), "ask", "", "", LocalDate.now().toString())) }
            addView(addCard, box(top = 8))
        }

        status = label("", 17f, WHITE, 600).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        type = round("Type\ninstead") { typing = true; render(); typed.requestFocus() }.apply { paint(R.drawable.ic_edit, DEEP, WHITE, WHITE) }
        record = round("") { if (step == Step.RECORDING) stop = true else startRecording() }
        skip = round("Skip\n") { finish() }.apply { paint(R.drawable.ic_close, DEEP, WHITE, WHITE) }
        controls = row().apply {
            gravity = Gravity.BOTTOM
            listOf(type, record, skip).forEach { addView(it, box(0, weight = 1f)) }
        }
        retry = pill("Try again", WHITE, BLUE) { send() }
        byHand = pill("Write them myself", WHITE, INK) { showReview("", null, known?.cards.orEmpty()) }
        save = pill("Save", WHITE, BLUE) { save() }
        val table = column().apply {
            setBackgroundColor(BLUE)
            addView(View(this@NoteActivity).apply { setBackgroundColor(EDGE) }, box(height = dp(7)))
            addView(column().apply {
                setPadding(dp(16), dp(14), dp(16), dp(18))
                addView(status)
                addView(retry, box(top = 10))
                addView(byHand, box(top = 10))
                addView(save, box(top = 10))
                addView(controls, box(top = 12))
            })
        }
        setContentView(column().apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(ScrollView(this@NoteActivity).apply {
                addView(column().apply {
                    setPadding(0, 0, 0, dp(24))
                    addView(titled(R.drawable.scene_voice, DAY_SKY, label("After the call", 28f, DUSK, 700, wide = true)))
                    addView(ask, side(box(top = 18)))
                    addView(review, side(box(top = 18)))
                })
            }, box(height = 0, weight = 1f))
            addView(table)
        })
        bars(DAY_SKY, true, BLUE, false)
        render()
    }

    override fun onDestroy() {
        closed = true // also ends a recording, which is then dropped
        super.onDestroy()
    }

    private fun render() {
        ask.show(step != Step.REVIEW)
        typeBox.show(typing)
        review.show(step == Step.REVIEW)
        controls.show(step != Step.REVIEW)
        save.show(step == Step.REVIEW)
        retry.show(step == Step.ASK && failed)
        byHand.show(step == Step.ASK && failed)
        type.enable(step == Step.ASK)
        photo.enable(step == Step.ASK)
        skip.enable(step != Step.RECORDING)
        record.enable(step == Step.ASK || step == Step.RECORDING)
        val busy = step == Step.RECORDING
        record.text = if (busy) "Done\n" else "Record\na note"
        record.paint(if (busy) R.drawable.ic_check else R.drawable.ic_mic, if (busy) WHITE else RED, if (busy) BLUE else WHITE, WHITE, 88)
        addCard.show(drafts.size < MAX_CARDS)
        status.show(status.text.isNotEmpty())
    }

    private fun say(text: String) {
        status.text = text
        render()
    }

    private fun named(): Boolean {
        if (name.text.isNotBlank()) return true
        name.error = "Who was this?"
        name.requestFocus()
        return false
    }

    private fun startRecording() {
        if (!named()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (Calls.all().isNotEmpty()) return say("Finish the call before recording.")
        step = Step.RECORDING
        failed = false
        stop = false
        say("Listening… $SECONDS s left")
        thread {
            val made = runCatching {
                recordWav(SECONDS, { stop || closed }) { left -> runOnUiThread { if (step == Step.RECORDING) say("Listening… $left s left") } }
            }.getOrNull()
            runOnUiThread {
                if (closed) return@runOnUiThread
                step = Step.ASK
                clip = made
                paper = null
                if (made == null) say("Recording failed. Try again, or type it.") else send()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val from = data?.data ?: return
        if (code != PAPER || result != RESULT_OK || step != Step.ASK) return
        step = Step.WORKING
        failed = false
        say("Opening…")
        thread {
            val made = runCatching { paperPicture(this, from) }.getOrNull()
            runOnUiThread {
                if (closed) return@runOnUiThread
                step = Step.ASK
                clip = null
                paper = made
                if (made == null) say("That file couldn’t be opened. Try a photo.") else send()
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) return startRecording()
        typing = true
        say("No microphone, so type it instead.")
    }

    /** Empty for the owner's usual mix. */
    private fun chosenMix() = if (language.selectedItemPosition <= 0) "" else mixes[language.selectedItemPosition]

    /** Sends the note, never the phone number. */
    private fun send() {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("today", LocalDate.now().toString())
            .addFormDataPart("name", name.text.toString().trim())
            .addFormDataPart("relationship", relationship.text.toString().trim())
            .addFormDataPart("language", chosenMix().ifEmpty { Server.profile(this, "mix") })
            .addFormDataPart("cards", writeCards(known?.cards.orEmpty().filter { it.kind != "do" }).toString())
        val audio = clip
        val picture = paper
        if (picture != null) body.addFormDataPart("paper", "paper.jpg", picture.toRequestBody("image/jpeg".toMediaType()))
        else if (audio == null) body.addFormDataPart("text", typed.text.toString().trim())
        else body.addFormDataPart("file", "note.wav", audio.toRequestBody("audio/wav".toMediaType()))
        val request = Server.request("/notes").post(body.build()).build()
        step = Step.WORKING
        failed = false
        say(if (picture != null) "Maya is reading…" else "Maya is writing…")
        thread {
            val result = runCatching {
                val reply = JSONObject(String(Server.fetch(request)))
                Triple(reply.getString("heard"), reply.optJSONObject("memory")?.let(::readMemory), readCards(reply.getJSONArray("cards")))
            }
            runOnUiThread {
                if (closed) return@runOnUiThread
                result.fold({ (words, memory, made) ->
                    clip = null
                    showReview(words, memory, known?.cards.orEmpty().filter { it.kind == "do" } + made)
                }) {
                    step = Step.ASK
                    failed = true
                    say(if (it is IllegalStateException) it.message ?: "" else "Can’t reach Maya.")
                }
            }
        }
    }

    private fun showReview(words: String, made: Memory?, list: List<Card>) {
        step = Step.REVIEW
        heard.text = if (words.isEmpty()) "" else if (paper != null) "The paper says: $words" else "Heard: “$words”"
        heard.show(words.isNotEmpty())
        memory.setText(made?.summary.orEmpty())
        feelings.setSelection(FEELINGS.keys.indexOf(made?.feeling) + 1)
        drafts.clear()
        cards.removeAllViews()
        list.forEach(::addDraft)
        say(if (words.isNotEmpty() && made == null && paper == null) "Nothing new to remember this time." else "Check it. Tap a line to change it.")
    }

    private fun addDraft(card: Card) {
        val line = input("What will you say?", card.line, SENTENCE or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val draft = Draft(card, card.kind, line)
        lateinit var row: LinearLayout
        val kind = pill("", WHITE, BLUE) {}.apply {
            setPadding(dp(4), 0, dp(4), 0)
            fun name() {
                text = kindName(draft.kind)
                contentDescription = "$text. Tap to switch between ask, tell and do"
            }
            name()
            setOnClickListener {
                draft.kind = if (draft.kind == "ask") "tell" else if (draft.kind == "tell") "do" else "ask"
                name()
            }
        }
        row = row(kind.apply { layoutParams = box(dp(56)) }).apply {
            addView(line, box(0, weight = 1f))
            addView(iconButton(R.drawable.ic_close, GREY, "Remove card") {
                drafts.remove(draft)
                cards.removeView(row)
                render()
            }, box(dp(48), dp(48)))
        }
        drafts += draft
        cards.addView(row, box(top = 8))
        render()
    }

    private fun save() {
        val summary = memory.text.toString().trim()
        val mood = FEELINGS.keys.elementAtOrNull(feelings.selectedItemPosition - 1).orEmpty()
        val made = drafts.mapNotNull { d ->
            val line = d.line.text.toString().trim()
            // the old fact may be what the owner just corrected
            if (line.isEmpty()) null else d.card.copy(kind = d.kind, line = line, about = if (line == d.card.line) d.card.about else line)
        }
        val before = People.find(this, number) ?: Friend(number)
        val new = if (summary.isEmpty() && mood.isEmpty()) emptyList() else listOf(Memory(LocalDate.now().toString(), summary, mood))
        People.save(this, before.copy(
            name = name.text.toString().trim(), relationship = relationship.text.toString().trim(),
            calls = calls.text.toString().trim().take(30),
            mix = chosenMix(), cards = made,
            memories = (before.memories + new).takeLast(MAX_MEMORIES), muted = false,
            lastCall = maxOf(before.lastCall, intent.getLongExtra(ENDED, 0)),
        ))
        finish()
    }

    companion object {
        private const val PAPER = 2
        private const val NUMBER = "number"
        private const val MINUTES = "minutes"
        private const val ENDED = "ended"

        fun open(context: Context, number: String) = Intent(context, NoteActivity::class.java).putExtra(NUMBER, number)

        fun afterCall(context: Context, number: String, minutes: Int, endedAt: Long) =
            open(context, number).putExtra(MINUTES, minutes).putExtra(ENDED, endedAt).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
