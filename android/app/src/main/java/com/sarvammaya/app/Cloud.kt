package com.sarvammaya.app

import android.app.Activity
import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import kotlin.concurrent.thread

/** Maya's private store. The paired server hands over the address and key, so neither is in the app's code. */
object Cloud {
    private fun prefs(context: Context) = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)

    fun ready(context: Context) = !prefs(context).getString("key", "").isNullOrEmpty()

    fun save(context: Context, url: String, key: String) {
        if (url.startsWith("https://")) prefs(context).edit().putString("url", url).putString("key", key).apply()
    }

    fun request(context: Context, path: String): Request.Builder = Request.Builder()
        .url(prefs(context).getString("url", "").orEmpty().ifEmpty { "https://not-paired.invalid" } + path)
        .header("Authorization", "Bearer ${prefs(context).getString("key", "")}")

    fun body(json: JSONObject) = json.toString().toRequestBody("application/json".toMediaType())

    /** Runs one request off the main thread, and gives the reply back on it. Nothing comes back to a closed screen. */
    fun ask(activity: Activity, request: Request.Builder, done: (Result<JSONObject>) -> Unit) = thread {
        val result = runCatching { JSONObject(String(Server.fetch(request.build()))) }
        activity.runOnUiThread { if (!activity.isDestroyed) done(result) }
    }
}
