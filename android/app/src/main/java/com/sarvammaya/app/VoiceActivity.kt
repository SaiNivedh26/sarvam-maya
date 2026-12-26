package com.sarvammaya.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        val passage = TextView(this).apply {
            textSize = 20f
            setPadding(0, 24, 0, 24)
        }
        status = TextView(this).apply { textSize = 16f }
        language = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@VoiceActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("English", "Hindi", "Tamil", "Malayalam"),
            )
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, i: Int, id: Long) {
                    passage.text = passages[i]
                }

                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
        }
        consent = CheckBox(this).apply {
            text = "This is my own voice. I agree to send this recording to Sarvam to create a copy of it."
            setOnCheckedChangeListener { _, _ -> render() }
        }
        record = button("Record $SECONDS seconds") { startRecording() }
        preview = button("Play my cloned voice") { playPreview() }
        delete = button("Delete my voice") {
            call("Deleting…", request("/clone").delete().build()) { show(it) }
        }
        val intro = TextView(this).apply { text = "Pick a language. In a quiet room, say the text below the way you really talk on the phone: " +
            "lively, not like reading. Your own words are fine too. The copy sounds the way you sound here." }
        listOf(intro, language, passage, consent, record, preview, delete, status).forEach(root::addView)
        root.fitsSystemWindows = true
        setContentView(ScrollView(this).apply { addView(root) })
        render()
        call("Checking…", request("/clone").build()) { show(it) }
    }

    override fun onDestroy() {
        closed = true
        player?.release()
        super.onDestroy()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun render() {
        record.isEnabled = !busy && consent.isChecked
        preview.isEnabled = !busy && hasVoice
        delete.isEnabled = !busy && hasVoice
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
