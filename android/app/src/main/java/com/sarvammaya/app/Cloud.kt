package com.sarvammaya.app

import android.app.Activity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import kotlin.concurrent.thread

/** Small requests with a reply in JSON. */
object Cloud {
    fun body(json: JSONObject) = json.toString().toRequestBody("application/json".toMediaType())

    /** Runs one request off the main thread, and gives the reply back on it. Nothing comes back to a closed screen. */
    fun ask(activity: Activity, request: Request.Builder, slow: Boolean = false, done: (Result<JSONObject>) -> Unit) = thread {
        val result = runCatching { JSONObject(String(Server.fetch(request.build(), slow))) }
        activity.runOnUiThread { if (!activity.isDestroyed) done(result) }
    }
}
