package com.sarvammaya.app

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sin

/** The round button to talk with. What it does shows without reading: rings with the voice, a sweep while it thinks. */
private class TalkButton(context: Context, private val level: () -> Float) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var loud = 0f
    private val turning = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        interpolator = null
        addUpdateListener { invalidate() }
    }
    var state = ""
        set(value) {
            field = value
            contentDescription = if (value.isEmpty()) "Talk" else if (value == "speaking") "Interrupt" else "Talking with Maya"
            if (value.isEmpty()) turning.cancel() else if (!turning.isStarted && isAttachedToWindow) turning.start()
            invalidate()
        }

    override fun onDetachedFromWindow() {
        turning.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = context.dp(56).toFloat()
        val room = minOf(x, y) - r
        val at = turning.animatedValue as? Float ?: 0f
        loud += (level() - loud) * 0.35f
        val colour = if (state == "listening") GREEN else BLUE
        val swell = when (state) {
            "listening" -> 0.12f + loud * 0.88f
            "speaking" -> 0.5f + 0.35f * sin(at * 2 * Math.PI.toFloat() * 3)
            else -> 0f
        }
        if (swell > 0f) for (ring in 2 downTo 1) {
            paint.color = colour and 0x00FFFFFF or ((if (ring == 1) 0x55 else 0x26) shl 24)
            canvas.drawCircle(x, y, r + room * swell * ring / 2, paint)
        }
        paint.color = colour
        canvas.drawCircle(x, y, r, paint)
        if (state == "thinking" || state == "connecting") {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(5).toFloat()
            paint.strokeCap = Paint.Cap.ROUND
            val wide = r + context.dp(10)
            canvas.drawArc(x - wide, y - wide, x + wide, y + wide, at * 360, 80f, false, paint)
            paint.style = Paint.Style.FILL
        }
        val icon = if (state == "speaking") R.drawable.ic_speaker else R.drawable.ic_mic
        val half = context.dp(22)
        context.icon(icon, WHITE).apply {
            setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
            draw(canvas)
        }
    }
}

/** Talk to Sarvam's Cowork about your calls and your own Google apps. You sign in on Google's page. */
class CoworkActivity : Activity() {
    private class App(val key: String, val name: String, val logo: Int)

    private lateinit var talk: LiveTalk
    private lateinit var button: TalkButton
    private lateinit var badge: TextView
    private lateinit var status: TextView
    private lateinit var yours: TextView
    private lateinit var hers: TextView
    private lateinit var starters: LinearLayout
    private lateinit var controls: LinearLayout
    private lateinit var typing: LinearLayout
    private lateinit var words: EditText
    private lateinit var cards: LinearLayout
    private lateinit var rows: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var showing = false
    private var first: JSONObject? = null // waits for the microphone's permission
    private var signingIn: App? = null
    private var until = 0L // how long to go on looking for that sign-in
    private var asking = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        talk = LiveTalk(this, ::heard)
        button = TalkButton(this) { talk.level }.apply {
            this.state = ""
            isFocusable = true
            setOnClickListener { if (!talk.live) begin(JSONObject()) else talk.hush() }
        }
        badge = label("●  LIVE", 14f, WHITE, 700).apply {
            background = rounded(RED, dp(14).toFloat())
            setPadding(dp(14), dp(5), dp(14), dp(5))
        }
        status = label("", 20f, INK, 700, wide = true).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        yours = bubble(INK, WHITE)
        hers = bubble(WHITE, INK).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        words = input("Type here", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).apply {
            filters = arrayOf(InputFilter.LengthFilter(500))
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> sendTyped(); true }
        }
        typing = row().apply {
            addView(words, box(0, weight = 1f))
            addView(pill("Send", BLUE, WHITE) { sendTyped() }, box(WRAP).apply { marginStart = dp(8) })
        }
        fun starter(name: String, icon: Int, ask: JSONObject) = round(name, 15f) { begin(ask) }.apply { paint(icon, WHITE, BLUE, INK, 60) }
        starters = row().apply {
            addView(starter("My promises", R.drawable.ic_check, JSONObject().put("about", PROMISES)), box(0, weight = 1f))
            addView(starter("Tomorrow", R.drawable.ic_calendar, JSONObject().put("ask", "What is on my calendar tomorrow?")), box(0, weight = 1f))
            addView(starter("Latest mail", R.drawable.ic_mail, JSONObject().put("ask", "Is there new mail from anyone I called this week?")), box(0, weight = 1f))
        }
        controls = row().apply {
            addView(round("Type", 15f) { showTyping(!typing.isShown) }.apply { paint(R.drawable.ic_keyboard, WHITE, BLUE, INK, 60) }, box(0, weight = 1f))
            addView(round("End", 15f) { finishTalk() }.apply { paint(R.drawable.ic_close, RED, WHITE, INK, 60) }, box(0, weight = 1f))
        }
        typing.show(false)
        cards = column()
        rows = column()
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_maya, DAY_SKY, label("Cowork", 28f, DUSK, 700, wide = true)))
                addView(column().apply {
                    setPadding(dp(22), dp(18), dp(22), dp(34))
                    addView(row(badge).apply { gravity = Gravity.CENTER; minimumHeight = dp(30) })
                    addView(button, box(height = dp(188)))
                    addView(status, box(WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL })
                    addView(yours, box(WRAP, top = 16).apply { gravity = Gravity.END; marginStart = dp(40) })
                    addView(hers, box(WRAP, top = 10).apply { gravity = Gravity.START; marginEnd = dp(40) })
                    addView(cards)
                    addView(starters, box(top = 20))
                    addView(controls, box(top = 20))
                    addView(typing, box(top = 14))
                    addView(headed("Your apps", "You sign in once on Google’s own page, only for your account.\n\nMaya can look things up, add events and tasks, and write mail drafts. " +
                        "She can’t send mail, invite anyone, or change or delete anything.\n\nShe uses your call summaries, to-dos and notes. Never recordings or phone numbers."), box(top = 32))
                    addView(rows)
                })
            })
        })
        bars(DAY_SKY, true, CREAM, true)
        APPS.forEach { rows.addView(line(it), box(top = 10)) }
        look()
        if (state == null) intent.getStringExtra(ABOUT)?.let { begin(JSONObject().put("about", it).put("what", intent.getStringExtra(WHAT).orEmpty())) }
    }

    private fun bubble(back: Int, ink: Int) = label("", 19f, ink, 500).apply {
        background = rounded(back, dp(18).toFloat())
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setTextIsSelectable(true)
        show(false)
    }

    // ----- talking -----
    private fun begin(ask: JSONObject) {
        if (talk.live) return
        if (Calls.all().isNotEmpty()) return Update.toast(this, "Finish the call first.")
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED && first == null) {
            first = ask
            return requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        first = null
        yours.show(false)
        hers.show(false)
        cards.removeAllViews()
        button.state = "connecting"
        talk.start(ask)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        look()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        val ask = first ?: return
        val allowed = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        begin(ask)
        if (!allowed) showTyping(true)
    }

    private fun heard(event: JSONObject) {
        when (event.getString("type")) {
            "state" -> button.state = event.getString("state")
            "you" -> yours.say(event.getString("text"))
            "maya" -> hers.say(event.getString("text"))
            "signin" -> event.getJSONArray("apps").items().forEach { asked -> APPS.find { it.key == asked.getString("app") }?.let { offer(it, asked.getString("url")) } }
            "notes" -> event.getJSONArray("notes").items().forEach(::note)
            "over" -> {
                ended()
                event.optString("why").takeIf { it.isNotEmpty() }?.let { hers.say(it) }
            }
        }
        look()
    }

    private fun TextView.say(line: String) {
        text = line
        show(line.isNotEmpty())
    }

    private fun finishTalk() {
        talk.end()
        ended()
        look()
    }

    private fun ended() {
        button.state = ""
        showTyping(false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun look() {
        val live = button.state.isNotEmpty()
        badge.visibility = if (live) View.VISIBLE else View.INVISIBLE
        status.text = when (button.state) {
            "" -> "Tap to talk"
            "connecting" -> "Connecting…"
            "listening" -> if (typing.isShown) "Your turn" else "Listening…"
            "thinking" -> "Checking…"
            "waiting" -> "Waiting for your sign-in"
            else -> "Tap to interrupt"
        }
        starters.show(!live)
        controls.show(live)
    }

    private fun showTyping(on: Boolean) {
        typing.show(on)
        val keys = getSystemService(InputMethodManager::class.java)
        if (on) {
            words.requestFocus()
            keys.showSoftInput(words, 0)
        } else keys.hideSoftInputFromWindow(words.windowToken, 0)
    }

    private fun sendTyped() {
        val said = words.text.toString().trim()
        if (said.isEmpty()) return
        if (talk.state != "listening" && talk.state != "speaking") return Update.toast(this, "One moment.")
        talk.hush()
        talk.send("say", "text" to said)
        words.setText("")
    }

    private fun JSONArray.items() = List(length()) { getJSONObject(it) }

    /** A note for the next call, kept only if the owner says so. */
    private fun note(note: JSONObject) {
        cards.addView(row().apply {
            background = rounded(WHITE, dp(16).toFloat())
            setPadding(dp(18), dp(12), dp(10), dp(12))
            addView(column().apply {
                addView(label("Next call with ${note.getString("name")}", 15f, GREY, 400))
                addView(label(note.getString("line"), 18f, INK, 600), box(top = 2))
            }, box(0, weight = 1f))
            lateinit var keep: Button
            keep = chip("Keep", BLUE) {
                keep.enable(false)
                Cloud.ask(this@CoworkActivity, Server.request("/cowork/note").post(Cloud.body(note))) { result ->
                    result.fold({ keep.text = "Kept" }) {
                        keep.enable(true)
                        toast(it)
                    }
                }
            }
            addView(keep, box(WRAP).apply { marginStart = dp(8) })
        }, box(top = 12))
    }

    private fun toast(e: Throwable) = Update.toast(this, (e as? Refused)?.message ?: "Can’t reach Maya. Try again.")

    // ----- the apps -----
    private val kept by lazy { getSharedPreferences("cowork", Context.MODE_PRIVATE) }
    private fun place(app: App) = "${Account.email}/${app.key}"

    private fun line(app: App) = row().apply {
        tag = app
        background = rounded(WHITE, dp(16).toFloat())
        setPadding(dp(16), dp(8), dp(8), dp(8))
        minimumHeight = dp(64)
        fill(this, app)
    }

    /** Logo, name, and what can be done: Connect, or Connected and Delete. */
    private fun fill(line: LinearLayout, app: App) = line.run {
        removeAllViews()
        addView(ImageView(context).apply { setImageResource(app.logo) }, box(dp(30), dp(30)))
        addView(label(app.name, 18f, INK, 600), box(0, weight = 1f).apply { marginStart = dp(14) })
        val busy = signingIn === app
        val known = kept.contains(place(app))
        if (busy) addView(chip("Cancel", GREY) { stopLooking() }.also { it.contentDescription = "Stop waiting for ${app.name}" })
        else if (!known) addView(label("…", 22f, GREY, 700), box(WRAP).apply { marginEnd = dp(18) })
        else if (kept.getBoolean(place(app), false)) {
            addView(label("Connected", 16f, GREEN, 700).apply {
                setCompoundDrawables(icon(R.drawable.ic_check, GREEN, 18), null, null, null)
                compoundDrawablePadding = dp(4)
                gravity = Gravity.CENTER_VERTICAL
            })
            addView(chip("Delete", RED) { remove(app) }.also { it.contentDescription = "Delete ${app.name}" }, box(WRAP).apply { marginStart = dp(12) })
        } else addView(chip("Connect", BLUE) { connect(app) }.also { it.contentDescription = "Connect ${app.name}" })
    }

    private fun mark(app: App, on: Boolean) = kept.edit().putBoolean(place(app), on).apply()

    private fun redraw() {
        for (i in 0 until rows.childCount) (rows.getChildAt(i) as LinearLayout).let { fill(it, it.tag as App) }
    }

    /** Asks which are connected. While someone is signing in, asks again until it shows. */
    private fun refresh() {
        if (asking || !Account.ready) return
        asking = true
        Cloud.ask(this, Server.request("/cowork/apps"), slow = true) { result ->
            asking = false
            result.onSuccess { o ->
                o.getJSONArray("apps").items().forEach { a -> APPS.find { it.key == a.getString("app") }?.let { mark(it, a.getBoolean("on")) } }
                signingIn?.let { if (kept.getBoolean(place(it), false)) connected(it) }
            }
            result.onFailure { if (showing && signingIn == null && APPS.none { app -> kept.contains(place(app)) }) toast(it) }
            if (signingIn != null) if (System.currentTimeMillis() < until) main.postDelayed(::refresh, 1500) else stopLooking()
            redraw()
        }
    }

    private fun connect(app: App) {
        if (signingIn != null) return
        waitFor(app)
        Cloud.ask(this, Server.request("/cowork/signin").post(Cloud.body(JSONObject().put("app", app.key))), slow = true) { result ->
            if (signingIn !== app) return@ask
            result.fold({ if (it.getBoolean("connected")) connected(app) else open(it.getString("url")) }) {
                stopLooking()
                toast(it)
            }
        }
    }

    /** The talk needs an app: its Connect button, right where they are looking. */
    private fun offer(app: App, url: String) {
        cards.removeAllViews()
        cards.addView(pill("Connect ${app.name}", BLUE, WHITE) {
            if (signingIn == null) waitFor(app)
            open(url)
        }.apply { setCompoundDrawablesRelative(getDrawable(app.logo)!!.apply { setBounds(0, 0, dp(26), dp(26)) }, null, null, null) }, box(top = 14))
    }

    private fun waitFor(app: App) {
        signingIn = app
        until = System.currentTimeMillis() + 4 * 60_000
        talk.hush()
        talk.send("wait")
        redraw()
    }

    private fun open(url: String) {
        if (!openPage(url)) {
            stopLooking()
            return Update.toast(this, "No browser on this phone.")
        }
        main.postDelayed(::refresh, 4000)
    }

    private fun connected(app: App) {
        signingIn = null
        mark(app, true)
        cards.removeAllViews()
        if (!showing) startActivity(Intent(this, CoworkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        Update.toast(this, "${app.name} is connected.")
        talk.send("connected", "name" to app.name)
        redraw()
    }

    private fun stopLooking() {
        signingIn = null
        talk.send("resume")
        redraw()
    }

    private fun remove(app: App) {
        AlertDialog.Builder(this).setTitle("Delete ${app.name}?").setMessage("Maya stops using it now. To end the sign-in itself too, remove Composio on Google’s page.")
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Google’s page") { _, _ -> drop(app) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://myaccount.google.com/connections"))) } } }
            .setPositiveButton("Delete") { _, _ -> drop(app) {} }.show()
    }

    private fun drop(app: App, then: () -> Unit) = Cloud.ask(this, Server.request("/cowork/apps/${app.key}").delete()) { result ->
        result.fold({
            mark(app, false)
            redraw()
            then()
        }, ::toast)
    }

    // ----- coming and going -----
    override fun onResume() {
        super.onResume()
        showing = true
        refresh()
        if (signingIn != null) until = minOf(until, System.currentTimeMillis() + 30_000) // back by hand: they are done, or they gave up
    }

    override fun onPause() {
        showing = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (signingIn == null) finishTalk() // the microphone is only ever on while this screen is seen
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        talk.end()
        super.onDestroy()
    }

    companion object {
        const val PROMISES = "promises"
        private const val ABOUT = "about"
        private const val WHAT = "what"
        private val APPS = listOf(
            App("googlecalendar", "Calendar", R.drawable.app_googlecalendar), App("gmail", "Gmail", R.drawable.app_gmail),
            App("googledrive", "Drive", R.drawable.app_googledrive), App("googletasks", "Tasks", R.drawable.app_googletasks),
        )

        /** Opens already talking about what the owner promised, or about one of those things. */
        fun promises(context: Context, what: String = "") = Intent(context, CoworkActivity::class.java).putExtra(ABOUT, PROMISES).putExtra(WHAT, what)
    }
}
