package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.MediaPlayer
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

private const val SECONDS = 20 // the server trims this to under 15
private const val SENTENCE_LINES =
    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE

private const val EXAMPLE_SECONDS = 12

/** Everyday moments the owner answers in their own words, so Maya learns how they mix languages. */
val SITUATIONS = listOf(
    "They ask if you have eaten", "They had a rough day at work", "They ask you to come over this weekend",
)

/** Something to read aloud for the voice copy, mixed the way people talk. */
private val PASSAGES = mapOf(
    "en-IN" to "Hey, how's it going? I was just thinking about you! Honestly, it's been such a long week, " +
        "but it's all good now. Wait, did you eat? Tell me, what's new at home? " +
        "Oh nice, that's really good. Okay, I'll call you again this weekend, yeah?",
    "ta-IN" to "Hello, எப்படி இருக்கீங்க? நான் இப்பதான் உங்கள பத்தி think பண்ணிட்டு இருந்தேன். இந்த week " +
        "செம்ம busy, ஆனா எல்லாம் okay தான். சாப்பிட்டீங்களா? வீட்ல என்ன special? Super! " +
        "சரி, நான் weekend call பண்றேன், okay வா?",
    "ml-IN" to "Hello, സുഖമാണോ? ഞാൻ ഇപ്പോ നിങ്ങളെ കുറിച്ച് think ചെയ്യുവായിരുന്നു. ഈ week ഭയങ്കര busy ആയിരുന്നു, " +
        "പക്ഷേ എല്ലാം okay ആണ്. Food കഴിച്ചോ? വീട്ടിൽ എന്താ special? Super! ശരി, ഞാൻ weekend call ചെയ്യാം, okay?",
    "hi-IN" to "Hello, कैसे हो? मैं अभी आपके बारे में ही think कर रहा था। यह week बहुत busy था, " +
        "पर सब okay है। खाना खाया? घर पे क्या special है? Super! चलो, मैं weekend पे call करता हूँ, okay?",
    "te-IN" to "Hello, ఎలా ఉన్నారు? నేను ఇప్పుడే మీ గురించి think చేస్తున్నా. ఈ week చాలా busy గా ఉంది, " +
        "కానీ అంతా okay. భోజనం చేశారా? ఇంట్లో ఏంటి special? Super! సరే, నేను weekend call చేస్తా, okay నా?",
    "kn-IN" to "Hello, ಹೇಗಿದ್ದೀರಾ? ನಾನು ಈಗ ತಾನೇ ನಿಮ್ಮ ಬಗ್ಗೆ think ಮಾಡ್ತಿದ್ದೆ. ಈ week ತುಂಬಾ busy ಇತ್ತು, " +
        "ಆದ್ರೆ ಎಲ್ಲಾ okay. ಊಟ ಆಯ್ತಾ? ಮನೇಲಿ ಏನು special? Super! ಸರಿ, ನಾನು weekend call ಮಾಡ್ತೀನಿ, okay ನಾ?",
    "bn-IN" to "Hello, কেমন আছো? আমি এখনই তোমার কথা think করছিলাম। এই week টা খুব busy ছিল, " +
        "কিন্তু সব okay আছে। খেয়েছো? বাড়িতে কী special? Super! আচ্ছা, আমি weekend এ call করব, okay?",
)

private const val OWN_MIX = "My own mix"

/** Record a short clip of the phone's owner, and learn the way they talk. */
class VoiceActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var language: Spinner
    private lateinit var consent: CheckBox
    private lateinit var record: Button
    private lateinit var preview: Button
    private lateinit var delete: Button
    private var player: MediaPlayer? = null
    private lateinit var passage: TextView
    private lateinit var ownMix: EditText
    private lateinit var answers: List<EditText>
    private lateinit var sayButtons: List<Button>
    private lateinit var saveTalk: Button
    private var mix = MIXES[0]
    private var saying = -1 // which example is being recorded

    @Volatile
    private var stop = false
    private var hasVoice = false
    private var busy = false

    @Volatile
    private var closed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        mix = Server.profile(this, "mix").ifEmpty { MIXES[0] }
        passage = label("", 22f, INK).apply {
            setBackgroundColor(WHITE)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        status = label("", 17f, WHITE, 600).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val choices = MIXES + OWN_MIX
        ownMix = input("e.g. Tamil, Hindi and English", if (mix in MIXES) "" else mix, InputType.TYPE_CLASS_TEXT)
        language = picker(choices).apply {
            setSelection(if (mix in MIXES) MIXES.indexOf(mix) else MIXES.size)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, i: Int, id: Long) {
                    ownMix.show(i == MIXES.size)
                    val chosen = if (i < MIXES.size) MIXES[i] else ownMix.text.toString().trim()
                    if (chosen.isNotEmpty()) use(chosen)
                }

                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
        }
        ownMix.show(mix !in MIXES)
        answers = SITUATIONS.map { input("What would you say?", "", SENTENCE_LINES) }
        sayButtons = SITUATIONS.indices.map { i -> pill("Say it", WHITE, BLUE, R.drawable.ic_mic) { say(i) } }
        saveTalk = pill("Save how I talk", BLUE, WHITE) {
            typedMix()
            keepExamples()
            status.text = "Saved. Maya will talk like this in $mix."
        }
        consent = CheckBox(this).apply {
            text = "This is my own voice. I agree to send this recording to Sarvam to create a copy of it."
            textSize = 15f
            setTextColor(INK)
            anek(400)
            buttonTintList = ColorStateList.valueOf(BLUE)
            setPadding(dp(8), dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, _ -> render() }
        }
        preview = round("Play my\ncloned voice") { playPreview() }.apply { paint(R.drawable.ic_play, DEEP, WHITE, WHITE) }
        record = round("Record\n$SECONDS seconds") { startRecording() }.apply { paint(R.drawable.ic_mic, RED, WHITE, WHITE, 88) }
        delete = round("Delete\nmy voice") {
            call("Deleting…", request("/clone").delete().build()) { show(it) }
        }.apply { paint(R.drawable.ic_delete, DEEP, WHITE, WHITE) }

        val header = titled(R.drawable.scene_voice, DAY_SKY, label("My voice", 28f, DUSK, 700, wide = true))
        val side = { p: LinearLayout.LayoutParams -> p.apply { marginStart = dp(20); marginEnd = dp(20) } }
        val content = column().apply {
            setPadding(0, 0, 0, dp(20))
            addView(header)
            addView(label("Pick how you talk. In a quiet room, say the text below the way you really talk on the phone: " +
                "lively, not like reading. Your own words are fine too. The copy sounds the way you sound here.", 16f, INK, 400),
                side(box(top = 18)))
            addView(row().apply {
                addView(label("I talk in", 16f, INK, 600).apply { labelFor = language.id })
                addView(language, box(0, dp(50), 1f).apply { marginStart = dp(14) })
            }, side(box(top = 16)))
            addView(ownMix, side(box(top = 10)))
            addView(passage, box(top = 16))
            addView(consent, side(box(top = 12)))
            addView(label("Show Maya how you talk", 22f, INK, 700, wide = true), side(box(top = 24)))
            addView(label("Answer each one the way you would on the phone. Say it or type it. A spoken answer is sent " +
                "to Sarvam to be written down.", 16f, INK, 400), side(box(top = 6)))
            SITUATIONS.forEachIndexed { i, situation ->
                addView(label(situation, 15f, INK, 600).apply { labelFor = answers[i].id }, side(box(top = 16)))
                addView(answers[i], side(box(top = 7)))
                addView(sayButtons[i], side(box(top = 7)))
            }
            addView(saveTalk, side(box(top = 16)))
        }
        val table = column().apply {
            setBackgroundColor(BLUE)
            addView(View(this@VoiceActivity).apply { setBackgroundColor(EDGE) }, box(height = dp(7)))
            addView(status, box(top = 14))
            addView(row().apply {
                setPadding(dp(12), 0, dp(12), dp(18))
                gravity = Gravity.BOTTOM
                listOf(preview, record, delete).forEach { addView(it, box(0, weight = 1f)) }
            }, box(top = 14))
        }
        setContentView(column().apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(ScrollView(this@VoiceActivity).apply { addView(content) }, box(height = 0, weight = 1f))
            addView(table)
        })
        bars(DAY_SKY, true, BLUE, false)
        use(mix)
        render()
        call("Checking…", request("/clone").build()) { show(it) }
    }

    /** Shows this mix's passage and the answers already given in it. */
    private fun use(chosen: String) {
        mix = chosen
        Server.saveMix(this, chosen)
        passage.text = PASSAGES.getValue(cloneCode(chosen))
        Server.examples(this, chosen).zip(answers).forEach { (saved, field) -> field.setText(saved) }
    }

    /** The owner's own mix is typed, so pick it up before using it. */
    private fun typedMix() {
        val typed = ownMix.text.toString().trim()
        if (language.selectedItemPosition != MIXES.size || typed.isEmpty() || typed == mix) return
        val written = answers.map { it.text.toString() }
        mix = typed
        Server.saveMix(this, typed)
        passage.text = PASSAGES.getValue(cloneCode(typed))
        written.zip(answers).forEach { (text, field) -> field.setText(text) }
    }

    private fun keepExamples() = Server.saveExamples(this, mix, answers.map { it.text.toString() })

    /** Records one answer and writes it into its box, in the words and scripts really used. */
    private fun say(index: Int) {
        if (saying == index) {
            stop = true
            return
        }
        if (!micReady()) return
        typedMix()
        busy = true
        saying = index
        stop = false
        render()
        thread {
            val clip = runCatching {
                recordWav(EXAMPLE_SECONDS, { stop || closed }) { left -> runOnUiThread { status.text = "Listening… $left s left" } }
            }.getOrNull()
            runOnUiThread {
                busy = false
                saying = -1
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
                    answers[index].setText(JSONObject(String(it)).getString("text"))
                    keepExamples()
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

    override fun onDestroy() {
        closed = true
        player?.release()
        super.onDestroy()
    }

    private fun render() {
        record.enable(!busy && consent.isChecked)
        preview.enable(!busy && hasVoice)
        delete.enable(!busy && hasVoice)
        sayButtons.forEachIndexed { i, button ->
            button.enable(!busy || saying == i)
            button.text = if (saying == i) "Done" else "Say it"
        }
        saveTalk.enable(!busy)
        language.isEnabled = !busy
    }

    private fun show(body: ByteArray) {
        hasVoice = JSONObject(String(body)).getBoolean("exists")
        status.text = if (hasVoice) "Your voice is saved." else "No saved voice yet."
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
                result.fold(done) { status.text = it.message ?: "Server unreachable" }
                render()
            }
        }
    }

    private fun startRecording() {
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
                    .addFormDataPart("language", cloneCode(mix))
                    .addFormDataPart("consent", "true")
                    .addFormDataPart("file", "reference.wav", clip.toRequestBody("audio/wav".toMediaType()))
                    .build()
                call("Creating your voice…", request("/clone").post(body).build()) { show(it) }
            }
        }
    }

    private fun playPreview() {
        val body = ByteArray(0).toRequestBody()
        call("Generating…", request("/clone/preview").post(body).build()) { audio ->
            val file = File(cacheDir, "preview.wav").apply { writeBytes(audio) }
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.path)
                setOnCompletionListener { file.delete() }
                prepare()
                start()
            }
            status.text = "Playing your cloned voice."
        }
    }
}
