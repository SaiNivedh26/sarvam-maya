package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import kotlin.concurrent.thread

private const val SAY_SECONDS = 12

/**
 * Hears the owner say one line. The words come back as text, and the sound itself goes into Maya's voice,
 * so she learns how it is said and not only what is said.
 */
class SayIt(private val activity: Activity, private val tell: (String) -> Unit) {
    @Volatile
    private var stop = false

    var on = false
        private set

    /** Starts listening, or stops if it already is. [done] gets the words, and how full (of 100) that mood's voice is. */
    fun toggle(mix: String, mood: String, about: String, changed: () -> Unit, done: (String, Int) -> Unit) {
        if (on) {
            stop = true
            return
        }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        if (Calls.all().isNotEmpty()) return tell("Finish the call before recording.")
        on = true
        stop = false
        changed()
        thread {
            val result = runCatching {
                val clip = recordWav(SAY_SECONDS, { stop || activity.isDestroyed }) { left -> activity.runOnUiThread { if (on) tell("Listening… $left s left") } }
                activity.runOnUiThread { tell("Writing it down…") }
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("mix", mix).addFormDataPart("mood", mood).addFormDataPart("about", about).addFormDataPart("consent", "true")
                    .addFormDataPart("file", "example.wav", clip.toRequestBody("audio/wav".toMediaType())).build()
                JSONObject(String(Server.fetch(Server.request(activity, "/clone/transcribe").post(body).build())))
            }
            activity.runOnUiThread {
                on = false
                if (activity.isDestroyed) return@runOnUiThread
                changed()
                result.fold({ done(it.getString("text"), it.optInt("voice")) }) { tell(if (it is IllegalStateException) it.message.orEmpty() else "Can’t reach Maya’s server.") }
            }
        }
    }

    fun cancel() {
        stop = true
    }

    companion object {
        /** What the owner reads next to every microphone that feeds her voice. */
        const val NOTE = "Say it out loud and Maya copies how you say it, not only the words. The recording is kept on your Maya computer and sent to Sarvam to shape your voice."

        fun progress(mood: String, full: Int) =
            if (full >= 100) "Her $mood voice is now being made from your own answers." else "Got it. Her $mood voice is $full% ready to be made from your answers."
    }
}
