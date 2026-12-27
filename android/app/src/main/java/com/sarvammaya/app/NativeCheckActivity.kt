package com.sarvammaya.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import okhttp3.FormBody
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * A native speaker scores replies without knowing which are Maya's and which the owner really said.
 * A language is passed once three different people give Maya 4 of 5 or more on average. Nothing from a real call is shown.
 */
class NativeCheckActivity : Activity() {
    private lateinit var content: LinearLayout
    private val mix by lazy { intent.getStringExtra(MIX).orEmpty() }
    private var rater = ""
    private var items = emptyList<JSONObject>()
    private val scores = mutableListOf<Int>()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        content = column().apply { setPadding(dp(20), dp(20), dp(20), dp(34)) }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_maya, DAY_SKY, label("Native check", 28f, DUSK, 700, wide = true)))
                addView(content)
            })
        })
        bars(DAY_SKY, true, CREAM, true)
        start()
    }

    private fun page(vararg views: Pair<View, Int>) {
        content.removeAllViews()
        views.forEach { (view, top) -> content.addView(view, box(top = top)) }
    }

    private fun start() {
        val name = input("First name", rater, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val note = label("", 16f, RED, 600)
        page(label("Hand the phone to someone who grew up speaking $mix", 28f, INK, 700, wide = true) to 0,
            label("They read 12 short replies and score how natural each one sounds. Some are Maya’s and some are yours, and they won’t know which.", 17f, INK, 400) to 8,
            label("Their name, so each person counts once", 15f, INK, 600) to 18, name to 6,
            pill("Start", BLUE, WHITE) {
                rater = name.text.toString().trim()
                if (rater.isEmpty()) name.error = "Add a name" else {
                    note.text = "Getting the replies ready…"
                    load { note.text = it }
                }
            } to 14, note to 10)
    }

    private fun load(failed: (String) -> Unit) {
        val body = FormBody.Builder().add("mix", mix).add("examples", Server.exampleText(this, mix)).build()
        val request = Server.request(this, "/clone/check").post(body).build()
        thread {
            val result = runCatching { JSONObject(String(Server.fetch(request))).getJSONArray("items") }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.fold({ found -> items = List(found.length()) { found.getJSONObject(it) }; scores.clear(); next() }) {
                    failed(if (it is IllegalStateException) it.message.orEmpty() else "Can’t reach Maya’s server.")
                }
            }
        }
    }

    private fun next() {
        val item = items.getOrNull(scores.size) ?: return save()
        page(label("${scores.size + 1} of ${items.size}", 15f, GREY, 600) to 0, label(item.getString("moment"), 18f, INK, 400) to 6,
            label("“${item.getString("text")}”", 28f, INK, 700) to 14, label("Would someone really say this on the phone?", 17f, INK, 600) to 24)
        listOf("Exactly how we talk", "Natural", "Okay", "A bit odd", "Nobody says this").forEachIndexed { i, words ->
            content.addView(pill(words, WHITE, BLUE) { scores += 5 - i; next() }, box(top = 8))
        }
    }

    private fun save() {
        fun average(maya: Boolean) = items.zip(scores).filter { it.first.getBoolean("maya") == maya }.map { it.second }.average()
        val rating = JSONObject().put("mix", mix).put("rater", rater).put("maya", average(true)).put("own", average(false))
        page(label("Saving…", 18f, GREY, 400) to 0)
        Cloud.ask(this, Cloud.request(this, "/ratings").post(Cloud.body(rating))) { result ->
            val thanks = if (result.isSuccess) "Thank you, $rater" else "That didn’t save"
            page(label(thanks, 30f, INK, 700, wide = true) to 0,
                if (result.isSuccess) label("Maya %.1f of 5, the real answers %.1f of 5.".format(average(true), average(false)), 18f, INK, 400) to 8 else label("Check the internet and try again.", 18f, INK, 400) to 8,
                if (result.isSuccess) pill("Next person", BLUE, WHITE) { rater = ""; start() } to 20 else pill("Try again", BLUE, WHITE) { save() } to 20,
                pill("Done", CREAM, BLUE) { finish() } to 6)
        }
    }

    companion object {
        private const val MIX = "mix"

        fun open(context: Context, mix: String) = Intent(context, NativeCheckActivity::class.java).putExtra(MIX, mix)
    }
}
