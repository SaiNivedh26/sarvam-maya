package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.MediaPlayer
import android.os.Bundle
import android.provider.ContactsContract
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import android.widget.TextView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.FormBody
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

private const val SECONDS = 20 // the server trims this to under 15
private const val SENTENCE_LINES =
    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE

private const val EXAMPLE_SECONDS = 12
private const val OWN_MIX = "My own mix"

/** How the owner sounds in each language mix: their recorded takes, and what they would really say. */
class VoiceActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var chips: LinearLayout
    private lateinit var ownMix: EditText
    private lateinit var heading: TextView
    private lateinit var sums: TextView
    private lateinit var takes: LinearLayout
    private lateinit var moods: LinearLayout
    private lateinit var how: TextView
    private lateinit var passage: TextView
    private lateinit var consent: CheckBox
    private lateinit var count: TextView
    private lateinit var moment: TextView
    private lateinit var answer: EditText
    private lateinit var sayIt: Button
    private lateinit var next: Button
    private lateinit var record: Button
    private lateinit var hear: Button

    private var mix = MIXES[0]
    private var mood = MOODS[0]
    private var at = 0 // which moment is on the card
    private var answers = mutableListOf<String>()
    private var voices = emptyList<JSONObject>()
    private var scores = emptyMap<String, Double>()
    private var owner = ""
    private var player: MediaPlayer? = null
    private var saying = false

    @Volatile
    private var stop = false
    private var busy = false

    @Volatile
    private var closed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        mix = Server.profile(this, "mix").ifEmpty { MIXES[0] }
        owner = ownerName()
        val side = { p: LinearLayout.LayoutParams -> p.apply { marginStart = dp(20); marginEnd = dp(20) } }

        chips = row().apply { setPadding(dp(20), 0, dp(12), 0) }
        ownMix = input("e.g. Tamil, Hindi and English", if (mix in MIXES) "" else mix, InputType.TYPE_CLASS_TEXT).apply {
            setOnFocusChangeListener { _, on -> if (!on) typedMix() }
        }
        heading = label("", 30f, INK, 700, wide = true)
        sums = label("", 16f, GREY, 400)
        takes = column()
        moods = row()
        how = label("", 16f, INK, 400)
        passage = label("", 21f, INK).apply {
            setBackgroundColor(WHITE)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        consent = CheckBox(this).apply {
            text = "This is my own voice. I agree to send this recording to Sarvam to create a copy of it."
            textSize = 15f
            setTextColor(INK)
            anek(400)
            buttonTintList = ColorStateList.valueOf(BLUE)
            setPadding(dp(8), dp(8), 0, dp(8))
        }
        count = label("", 15f, GREY, 600)
        moment = label("", 24f, INK, 700, wide = true)
        answer = input("What would you say?", "", SENTENCE_LINES).apply { minLines = 2; gravity = Gravity.TOP }
        sayIt = pill("Say it", CREAM, BLUE, R.drawable.ic_mic) { say() }
        next = pill("Next", BLUE, WHITE) { keepAnswer(); turn(1) }
        val card = column().apply {
            background = rounded(WHITE, dp(20).toFloat())
            setPadding(dp(18), dp(16), dp(18), dp(18))
            addView(row(count.apply { layoutParams = box(0, weight = 1f) }).apply {
                addView(iconButton(R.drawable.ic_back, INK, "The moment before") { keepAnswer(); turn(-1) }, box(dp(44), dp(44)))
            })
            addView(moment)
            addView(answer, box(top = 12))
            addView(row().apply {
                addView(sayIt, box(0, weight = 1f))
                addView(next, box(0, weight = 1f).apply { marginStart = dp(10) })
            }, box(top = 10))
        }

        status = label("", 17f, WHITE, 600).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        hear = round("Hear Maya") { using("everyday")?.let(::play) }.apply { paint(R.drawable.ic_play, DEEP, WHITE, WHITE) }
        record = round("Record\n$SECONDS seconds") { startRecording() }.apply { paint(R.drawable.ic_mic, RED, WHITE, WHITE, 88) }
        val teach = round("Teach her") { scrollTo(card) }.apply { paint(R.drawable.ic_edit, DEEP, WHITE, WHITE) }

        val content = column().apply {
            setPadding(0, 0, 0, dp(28))
            addView(titled(R.drawable.scene_voice, DAY_SKY, label("My voice", 28f, DUSK, 700, wide = true)))
            addView(HorizontalScrollView(this@VoiceActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(chips)
            }, box(top = 16))
            addView(ownMix, side(box(top = 10)))
            addView(row(heading.apply { layoutParams = box(0, weight = 1f) }).apply {
                addView(iconButton(R.drawable.ic_edit, BLUE, "Change your name") { rename() }, box(dp(48), dp(48)))
            }, side(box(top = 16)))
            addView(sums, side(box(top = 2)))
            addView(takes, side(box(top = 8)))
            addView(label("Record a new take", 24f, INK, 700, wide = true), side(box(top = 30)))
            addView(moods, side(box(top = 10)))
            addView(how, side(box(top = 10)))
            addView(passage, box(top = 14))
            addView(consent, side(box(top = 10)))
            addView(label("What would you say?", 24f, INK, 700, wide = true), side(box(top = 28)))
            addView(label("Answer like you would on the phone. Maya copies these before anything else. A spoken answer is sent to " +
                "Sarvam to be written down.", 16f, INK, 400), side(box(top = 4)))
            addView(card, side(box(top = 12)))
        }
        scroll = ScrollView(this).apply { addView(content) }
        setContentView(column().apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(scroll, box(height = 0, weight = 1f))
            addView(column().apply {
                setBackgroundColor(BLUE)
                addView(View(this@VoiceActivity).apply { setBackgroundColor(EDGE) }, box(height = dp(7)))
                addView(status, box(top = 12))
                addView(row().apply {
                    setPadding(dp(12), 0, dp(12), dp(14))
                    gravity = Gravity.BOTTOM
                    listOf(hear, record, teach).forEach { addView(it, box(0, weight = 1f)) }
                }, box(top = 10))
            })
        })
        bars(DAY_SKY, true, BLUE, false)
        use(mix)
        loadScores()
    }

    private lateinit var scroll: ScrollView

    private fun scrollTo(card: View) = scroll.smoothScrollTo(0, card.top - dp(80))

    private fun rename() {
        val name = input("Your name", owner, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        AlertDialog.Builder(this).setTitle("What should this profile be called?")
            .setView(column().apply { setPadding(dp(22), dp(10), dp(22), 0); addView(name) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                owner = name.text.toString().trim()
                Server.saveProfile(this, "owner", owner)
                render()
            }.show()
    }

    /** What the owner typed, or the first name on the phone's own profile if Maya may read contacts. */
    private fun ownerName(): String {
        Server.profile(this, "owner").ifEmpty { null }?.let { return it }
        if (!PhoneBook.allowed(this, Manifest.permission.READ_CONTACTS)) return ""
        return runCatching {
            contentResolver.query(ContactsContract.Profile.CONTENT_URI, arrayOf(ContactsContract.Profile.DISPLAY_NAME_PRIMARY), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull().orEmpty().trim().split(" ").first().lowercase().replaceFirstChar(Char::uppercase)
    }

    // ----- one language mix -----
    private fun use(chosen: String) {
        mix = chosen
        Server.saveMix(this, chosen)
        answers = Server.examples(this, chosen).toMutableList()
        at = answers.indexOfFirst { it.isBlank() }.coerceAtLeast(0)
        turn(0)
        render()
        load()
    }

    /** The owner's own mix is typed, so pick it up before using it. */
    private fun typedMix() {
        val typed = ownMix.text.toString().trim()
        if (typed.isNotEmpty() && ownMix.visibility == View.VISIBLE && typed != mix) use(typed)
    }

    private fun load() = call("Loading your takes…", request("/clone/voices?mix=${java.net.URLEncoder.encode(mix, "UTF-8")}").build()) {
        val list = JSONObject(String(it)).getJSONArray("voices")
        voices = List(list.length()) { i -> list.getJSONObject(i) }
        status.text = if (voices.isEmpty()) "Record a take and Maya can speak." else "Maya speaks with the take marked Everyday."
    }

    private fun loadScores() {
        if (!Cloud.ready(this)) return
        Cloud.ask(this, Cloud.request(this, "/stats")) { result ->
            result.onSuccess {
                val mixes = it.getJSONArray("mixes")
                scores = List(mixes.length()) { i -> mixes.getJSONObject(i) }.filter { m -> !m.isNull("score") }
                    .associate { m -> m.getString("mix") to m.getDouble("score") }
                render()
            }
        }
    }

    private fun used(v: JSONObject): List<String> = v.getJSONArray("using").let { u -> List(u.length()) { u.getString(it) } }
    private fun using(mood: String) = voices.firstOrNull { mood in used(it) }

    private fun render() {
        chips.removeAllViews()
        (MIXES + OWN_MIX).forEach { name ->
            val on = name == mix || (name == OWN_MIX && mix !in MIXES)
            chips.addView(pill(name, if (on) BLUE else WHITE, if (on) WHITE else BLUE, radius = 28) {
                keepAnswer()
                if (name != OWN_MIX) use(name) else {
                    ownMix.show(true)
                    ownMix.requestFocus()
                }
            }.apply { isEnabled = !busy; isSelected = on }, box(WRAP).apply { marginEnd = dp(8) })
        }
        ownMix.show(mix !in MIXES || ownMix.hasFocus())
        heading.text = if (owner.isEmpty()) "You in $mix" else "$owner in $mix"
        val made = voices.count { it.getString("mix") == mix }
        sums.text = listOfNotNull(
            if (made == 0) "no take of its own yet" else "$made ${if (made == 1) "take" else "takes"}",
            "${answers.count { it.isNotBlank() }} of ${SITUATIONS.size} moments taught",
            scores[mix]?.let { "sounds %.1f of 5".format(it) },
        ).joinToString("  ·  ").replaceFirstChar(Char::uppercase)

        takes.removeAllViews()
        // this mix's own takes first, then every other one: any voice can speak any language
        voices.sortedByDescending { (if (used(it).isNotEmpty()) 2 else 0) + if (it.getString("mix") == mix) 1 else 0 }.forEach(::take)

        moods.removeAllViews()
        MOODS.forEachIndexed { i, m ->
            val on = m == mood
            moods.addView(pill(m.name, if (on) BLUE else WHITE, if (on) WHITE else BLUE) { mood = m; render() }.apply { setPadding(dp(4), 0, dp(4), 0); isSelected = on },
                box(0, weight = 1f).apply { marginStart = if (i == 0) 0 else dp(8) })
        }
        how.text = mood.how
        passage.text = PASSAGES.getValue(cloneCode(mix))[MOODS.indexOf(mood)]
        record.text = "Record\n${mood.name.lowercase()}"
        record.enable(!busy)
        hear.enable(!busy && using("everyday") != null)
        sayIt.enable(!busy || saying)
        sayIt.text = if (saying) "Done" else sayIt.contentDescription.toString()
        next.enable(!busy)
    }

    private fun take(v: JSONObject) {
        val uses = used(v)
        val made = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(v.getLong("made")))
        val name = v.getString("name").ifEmpty { (MOODS.firstOrNull { it.key == v.getString("mood") } ?: MOODS[0]).name + " take" }
        val about = listOf(v.getString("mix").ifEmpty { "" }, made).filter { it.isNotEmpty() }.joinToString("  ·  ")
        takes.addView(row().apply {
            background = rounded(WHITE, dp(16).toFloat()).apply { if (uses.isNotEmpty()) setStroke(dp(2), BLUE) }
            setPadding(dp(4), dp(8), dp(4), dp(8))
            addView(iconButton(R.drawable.ic_play, BLUE, "Hear $name") { play(v) }.apply { enable(!busy) }, box(dp(48), dp(48)))
            addView(column().apply {
                addView(label(name, 18f, INK, 700))
                addView(label(about, 14f, GREY, 400))
                if (uses.isNotEmpty()) addView(label("Used for: " + uses.joinToString { it }, 14f, BLUE, 600))
            }, box(0, weight = 1f))
            addView(pill("Use", WHITE, BLUE) { pick(v) }.apply { enable(!busy); setPadding(dp(10), 0, dp(10), 0) }, box(WRAP))
            addView(iconButton(R.drawable.ic_delete, GREY, "Delete $name") { remove(v, name) }.apply { enable(!busy) }, box(dp(44), dp(48)))
        }, box(top = 8))
    }

    private fun pick(v: JSONObject) {
        AlertDialog.Builder(this).setTitle("Use this take in $mix for").setItems(MOODS.map { "${it.name} talk" }.toTypedArray()) { _, i ->
            val body = FormBody.Builder().add("voice_id", v.getString("id")).add("mix", mix).add("mood", MOODS[i].key).build()
            call("Saving…", request("/clone/use").post(body).build()) { load() }
        }.show()
    }

    private fun remove(v: JSONObject, name: String) {
        val last = if (voices.size == 1) " Maya can’t speak without a voice." else ""
        AlertDialog.Builder(this).setMessage("Delete “$name” for good?$last").setNegativeButton("Keep", null)
            .setPositiveButton("Delete") { _, _ -> call("Deleting…", request("/clone/voices/${v.getString("id")}").delete().build()) { load() } }.show()
    }

    // ----- moments -----
    private fun turn(by: Int) {
        at = Math.floorMod(at + by, SITUATIONS.size)
        count.text = "${at + 1} of ${SITUATIONS.size}"
        moment.text = SITUATIONS[at]
        answer.setText(answers[at])
    }

    private fun keepAnswer() {
        val said = answer.text.toString().replace("\n", " ").trim()
        if (said == answers[at]) return
        answers[at] = said
        Server.saveExamples(this, mix, answers)
        render()
        if (!Cloud.ready(this)) return
        val all = JSONArray(SITUATIONS.zip(answers).map { (moment, text) -> JSONObject().put("moment", moment).put("text", text) })
        Cloud.ask(this, Cloud.request(this, "/answers").put(Cloud.body(JSONObject().put("mix", mix).put("answers", all)))) {}
    }

    /** Records one answer and writes it into its box, in the words and scripts really used. */
    private fun say() {
        if (saying) {
            stop = true
            return
        }
        if (!micReady()) return
        busy = true
        saying = true
        stop = false
        render()
        thread {
            val clip = runCatching {
                recordWav(EXAMPLE_SECONDS, { stop || closed }) { left -> runOnUiThread { status.text = "Listening… $left s left" } }
            }.getOrNull()
            runOnUiThread {
                busy = false
                saying = false
                if (closed) return@runOnUiThread
                if (clip == null) {
                    status.text = "Recording failed."
                    render()
                    return@runOnUiThread
                }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", "example.wav", clip.toRequestBody("audio/wav".toMediaType()))
                    .build()
                call("Writing it down…", request("/clone/transcribe").post(body).build()) {
                    answer.setText(JSONObject(String(it)).getString("text"))
                    keepAnswer()
                    status.text = "Check it, and fix anything Maya got wrong."
                }
            }
        }
    }

    private fun micReady(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return false
        }
        if (Calls.all().isNotEmpty()) {
            status.text = "Finish the call before recording."
            return false
        }
        return true
    }

    override fun onPause() {
        keepAnswer()
        super.onPause()
    }

    override fun onDestroy() {
        closed = true
        player?.release()
        super.onDestroy()
    }

    private fun request(path: String): Request.Builder = Server.request(this, path)

    /** Run one request off the main thread and hand the body back on it. */
    private fun call(progress: String, request: Request, done: (ByteArray) -> Unit) {
        busy = true
        status.text = progress
        render()
        thread {
            val result = runCatching { Server.fetch(request) }
            runOnUiThread {
                if (closed) return@runOnUiThread
                busy = false
                result.fold(done) { status.text = if (it is IllegalStateException) it.message else "Can’t reach Maya’s server." }
                render()
            }
        }
    }

    private fun startRecording() {
        if (!consent.isChecked) {
            status.text = "Tick the box to say it’s your voice, then record."
            return scroll.smoothScrollTo(0, passage.top - dp(80)) // the words and the box, together
        }
        if (!micReady()) return
        typedMix()
        busy = true
        render()
        thread {
            val clip = runCatching {
                recordWav(SECONDS, { closed }) { left -> runOnUiThread { status.text = "Recording… $left s left" } }
            }.getOrNull()
            runOnUiThread {
                busy = false
                if (closed) return@runOnUiThread
                if (clip == null) {
                    status.text = "Recording failed."
                    render()
                    return@runOnUiThread
                }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("language", cloneCode(mix)).addFormDataPart("mix", mix).addFormDataPart("mood", mood.key)
                    .addFormDataPart("consent", "true")
                    .addFormDataPart("file", "reference.wav", clip.toRequestBody("audio/wav".toMediaType()))
                    .build()
                call("Creating your voice…", request("/clone").post(body).build()) { load() }
            }
        }
    }

    /** A take saying an everyday line in this mix, at the pace and accent used on calls. */
    private fun play(v: JSONObject) {
        val body = FormBody.Builder().add("voice_id", v.getString("id")).add("language", cloneCode(mix)).build()
        call("Getting it ready…", request("/clone/preview").post(body).build()) { audio ->
            val file = File(cacheDir, "preview.mp3").apply { writeBytes(audio) }
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.path)
                setOnCompletionListener { file.delete() }
                prepare()
                start()
            }
            status.text = "Playing in $mix"
        }
    }
}
