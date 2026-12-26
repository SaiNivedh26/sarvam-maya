package com.sarvammaya.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

private const val RATE = 16000
private const val SECONDS = 15

/** Record a short clip of the phone's owner and turn it into a saved voice. */
class VoiceActivity : Activity() {
    private val languages = listOf("en-IN", "hi-IN", "ta-IN", "ml-IN")
    private val passages = listOf(
        "Hey, how's it going? I was just thinking about you! Honestly, it's been such a long week, " +
            "but it's all good now. Wait, did you eat? Tell me, what's new at home? " +
            "Oh nice, that's really good. Okay, I'll call you again this weekend, yeah?",
        "नमस्ते, आप कैसे हैं? मैं अभी आपके बारे में ही सोच रहा था। यह हफ़्ता थोड़ा लंबा था, " +
            "पर सब ठीक है। बताइए घर पर क्या नया है, और आज खाने में क्या बनाया?",
        "வணக்கம், எப்படி இருக்கீங்க? இப்பதான் உங்கள பத்தி நினைச்சுட்டு இருந்தேன். இந்த வாரம் " +
            "கொஞ்சம் பெரிசா போச்சு, ஆனா எல்லாம் நல்லா இருக்கு. வீட்ல என்ன புதுசு, சாப்பிட்டீங்களா?",
        "നമസ്കാരം, സുഖമാണോ? ഞാൻ ഇപ്പോൾ നിങ്ങളെക്കുറിച്ച് ആലോചിക്കുകയായിരുന്നു. ഈ ആഴ്ച " +
            "കുറച്ച് തിരക്കായിരുന്നു, പക്ഷേ എല്ലാം നന്നായി പോകുന്നു. വീട്ടിൽ എന്താണ് വിശേഷം?",
    )

    private lateinit var status: TextView
    private lateinit var language: Spinner
    private lateinit var consent: CheckBox
    private lateinit var record: Button
    private lateinit var preview: Button
    private lateinit var delete: Button
    private var player: MediaPlayer? = null
    private var hasVoice = false
    private var busy = false

    @Volatile
    private var closed = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val passage = label("", 22f, INK).apply {
            setBackgroundColor(WHITE)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        status = label("", 17f, WHITE, 600).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        language = Spinner(this).apply {
            id = View.generateViewId()
            adapter = object : ArrayAdapter<String>(
                this@VoiceActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("English", "Hindi", "Tamil", "Malayalam"),
            ) {
                override fun getView(position: Int, old: View?, parent: ViewGroup) = super.getView(position, old, parent).styled()
                override fun getDropDownView(position: Int, old: View?, parent: ViewGroup) =
                    super.getDropDownView(position, old, parent).styled()

                private fun View.styled() = apply {
                    (this as TextView).anek(400)
                    textSize = 17f
                    setTextColor(INK)
                }
            }
            // our own outline replaces the default background, so draw its arrow too
            background = LayerDrawable(arrayOf(fieldBox(), icon(R.drawable.ic_down, INK))).apply {
                setLayerSize(1, dp(20), dp(20))
                setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL)
                setLayerInsetEnd(1, dp(14))
            }
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, i: Int, id: Long) {
                    passage.text = passages[i]
                }

                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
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

        val back = ImageButton(this).apply {
            setImageDrawable(icon(R.drawable.ic_back, DUSK))
            contentDescription = "Back"
            background = RippleDrawable(ColorStateList.valueOf(LINE and 0x55FFFFFF), null, null)
            setOnClickListener { finish() }
        }
        val header = FrameLayout(this).apply {
            addView(Scene(this@VoiceActivity, R.drawable.scene_voice, DAY_SKY), FrameLayout.LayoutParams(FILL, WRAP))
            addView(row().apply {
                setPadding(dp(8), dp(10), dp(20), 0)
                addView(back, box(dp(48), dp(48)))
                addView(label("My voice", 28f, DUSK, 700, wide = true))
            }, FrameLayout.LayoutParams(FILL, WRAP))
        }
        val side = { p: LinearLayout.LayoutParams -> p.apply { marginStart = dp(20); marginEnd = dp(20) } }
        val content = column().apply {
            setPadding(0, 0, 0, dp(20))
            addView(header)
            addView(label("Pick a language. In a quiet room, say the text below the way you really talk on the phone: " +
                "lively, not like reading. Your own words are fine too. The copy sounds the way you sound here.", 16f, INK, 400),
                side(box(top = 18)))
            addView(row().apply {
                addView(label("Language", 16f, INK, 600).apply { labelFor = language.id })
                addView(language, box(0, dp(50), 1f).apply { marginStart = dp(14) })
            }, side(box(top = 16)))
            addView(passage, box(top = 16))
            addView(consent, side(box(top = 12)))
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
        render()
        call("Checking…", request("/clone").build()) { show(it) }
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
            val result = runCatching {
                Server.http.newCall(request).execute().use { res ->
                    val body = res.body!!.bytes()
                    check(res.isSuccessful) {
                        runCatching { JSONObject(String(body)).getString("detail") }
                            .getOrDefault("Server error ${res.code}")
                    }
                    body
                }
            }
            runOnUiThread {
                if (closed) return@runOnUiThread
                busy = false
                result.fold(done) { status.text = it.message ?: "Server unreachable" }
                render()
            }
        }
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (Calls.all().isNotEmpty()) {
            status.text = "Finish the call before recording."
            return
        }
        busy = true
        render()
        thread {
            val clip = runCatching { capture() }.getOrNull()
            runOnUiThread {
                busy = false
                if (closed) return@runOnUiThread
                if (clip == null) {
                    status.text = "Recording failed."
                    render()
                    return@runOnUiThread
                }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("language", languages[language.selectedItemPosition])
                    .addFormDataPart("consent", "true")
                    .addFormDataPart("file", "reference.wav", clip.toRequestBody("audio/wav".toMediaType()))
                    .build()
                call("Creating your voice…", request("/clone").post(body).build()) { show(it) }
            }
        }
    }

    /** 16 kHz mono WAV, held in memory only. */
    @SuppressLint("MissingPermission")
    private fun capture(): ByteArray? {
        val size = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(size, RATE),
        )
        val pcm = ByteArrayOutputStream()
        val chunk = ByteArray(RATE / 5) // 100 ms
        try {
            recorder.startRecording()
            var tenths = 0
            while (tenths < SECONDS * 10 && !closed) {
                val read = recorder.read(chunk, 0, chunk.size)
                check(read > 0)
                pcm.write(chunk, 0, read)
                if (++tenths % 10 == 0) {
                    val left = SECONDS - tenths / 10
                    runOnUiThread { status.text = "Recording… $left s left" }
                }
            }
        } finally {
            recorder.release()
        }
        if (closed) return null
        val data = pcm.toByteArray()
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data.size)
        return header.array() + data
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
