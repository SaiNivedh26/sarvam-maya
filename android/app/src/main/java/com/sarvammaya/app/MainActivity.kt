package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.telecom.Call
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView

private const val OPENING_MS = 950L

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var home: Home
    private lateinit var ringing: View
    private lateinit var talking: View
    private val chips = mutableListOf<TextView>()

    // ringing
    private lateinit var ringingNumber: TextView

    // on a call
    private lateinit var callState: TextView
    private lateinit var number: TextView
    private lateinit var header: FrameLayout
    private lateinit var sky: LinearLayout
    private lateinit var lastTime: TextView
    private lateinit var cardList: LinearLayout
    private lateinit var cardScroll: ScrollView
    private var shownCards: List<Card>? = null
    private lateinit var fullScene: View
    private lateinit var dayScene: View
    private lateinit var nightScene: View
    private lateinit var chat: LinearLayout
    private lateinit var tableEdge: View
    private lateinit var tableNote: TextView
    private lateinit var autoRow: LinearLayout
    private lateinit var autoNote: TextView
    private lateinit var letMaya: Button
    private lateinit var lines: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var mayaNote: TextView
    private lateinit var choices: LinearLayout
    private lateinit var keyRow: LinearLayout
    private lateinit var mute: Button
    private lateinit var speaker: Button
    private lateinit var stopAi: Button
    private lateinit var hangUp: Button
    private var shownChoices = listOf<String>()
    private var shownFull: Boolean? = null
    private var leaving = false

    private val roles by lazy { getSystemService(RoleManager::class.java) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        home = Home(this) { startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER), 1) }
        ringing = ringingScreen()
        talking = talkingScreen()
        root = FrameLayout(this).apply {
            fitsSystemWindows = true
            listOf(home.view, ringing, talking).forEach { addView(it, FrameLayout.LayoutParams(FILL, FILL)) }
        }
        setContentView(root)
        if (state == null && intent.action == Intent.ACTION_MAIN) letItTurn()

        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        handle(intent)
    }

    /** On a cold start, keeps the opening screen until its dial has gone round once. A call never waits for it. */
    private fun letItTurn() {
        val until = Process.getStartUptimeMillis() + OPENING_MS
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (Calls.state() == null && SystemClock.uptimeMillis() < until) return false
                root.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        Calls.onChange = ::render
        Server.connect(this)
        render()
        if (Calls.state() != null || !Account.ready) return
        home.refresh(roles.isRoleHeld(RoleManager.ROLE_DIALER))
        // once, as soon as someone is signed in and this is the phone app. Later it is under My voice
        if (roles.isRoleHeld(RoleManager.ROLE_DIALER) && SetupActivity.needed(this)) {
            SetupActivity.offered(this)
            startActivity(Intent(this, SetupActivity::class.java))
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) =
        home.refresh(roles.isRoleHeld(RoleManager.ROLE_DIALER))

    override fun onPause() {
        leaving = false
        Calls.onChange = {}
        home.pause()
        super.onPause()
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            ANSWER -> Calls.answer()
            HANG_UP -> Calls.hangUp()
            Intent.ACTION_DIAL -> intent.data?.takeIf { it.scheme == "tel" }?.let { home.type(it.schemeSpecificPart.filter { c -> c.isDigit() || c == '+' }) }
        }
    }

    private fun ringingScreen(): View {
        ringingNumber = label("", 50f, WHITE, 700, wide = true).apply {
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(24, 50, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val reject = round("Hang up", 18f) { Calls.hangUp() }.apply {
            paint(R.drawable.ic_hang_up, RED, WHITE, WHITE, 92)
        }
        val answer = round("Answer", 18f) { Calls.answer() }.apply {
            paint(R.drawable.ic_call, GREEN, WHITE, WHITE, 92)
        }
        val scene = FrameLayout(this).apply {
            addView(RingingScene(this@MainActivity), FrameLayout.LayoutParams(FILL, FILL))
            addView(column().apply {
                setPadding(dp(22), dp(22), dp(22), 0)
                addView(topRow(Space(this@MainActivity)))
                addView(label("Incoming", 22f, WHITE), box(top = 24))
                addView(ringingNumber, box(height = dp(124), top = 4))
            })
        }
        return column().apply {
            setBackgroundColor(BLUE)
            addView(scene, box(height = 0, weight = 1f))
            addView(row().apply {
                setPadding(dp(16), dp(20), dp(16), dp(28))
                addView(reject, box(0, weight = 1f))
                addView(answer, box(0, weight = 1f))
            })
        }
    }

    private fun talkingScreen(): View {
        callState = label("", 17f, WHITE)
        number = label("", 30f, WHITE, 700, wide = true).apply {
            maxLines = 1
            gravity = Gravity.CENTER_VERTICAL
            setAutoSizeTextTypeUniformWithConfiguration(16, 30, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        autoNote = label("", 17f, INK)
        autoRow = row().apply {
            addView(autoNote, box(0, weight = 1f))
            addView(pill("Talk myself", BLUE, WHITE, R.drawable.ic_mic) { Join.setAuto(false) }, box(WRAP).apply { marginStart = dp(14) })
        }
        letMaya = pill("Let Maya talk for me", BLUE, WHITE) { Join.setAuto(true) }

        lines = column().apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(20), dp(6), dp(20), dp(6))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(lines)
        }
        mayaNote = label("", 16f, WHITE)
        tableNote = label("", 16f, WHITE)
        choices = column()
        keyRow = row().apply {
            addView(pill("Press 1", WHITE, INK) { Calls.press('1') }, box(0, weight = 1f))
            addView(pill("Press 2", WHITE, INK) { Calls.press('2') }, box(0, weight = 1f).apply { marginStart = dp(10) })
        }

        // unmuting by hand means the owner wants to talk, so auto replies stop
        mute = round("Mute") { if (Join.auto) Join.setAuto(false) else CallService.instance?.toggleMute() }
        speaker = round("Speaker") { CallService.instance?.toggleSpeaker() }
        stopAi = round("Stop AI") { Join.stopAi() }
        hangUp = round("Hang up") { Calls.hangUp() }

        lastTime = label("", 16f, WHITE)
        cardList = column()
        cardScroll = ScrollView(this).apply { addView(cardList) }

        fullScene = Scene(this, R.drawable.scene_on_call, NIGHT_SKY)
        dayScene = Scene(this, R.drawable.scene_maya, DAY_SKY)
        nightScene = Scene(this, R.drawable.scene_talk, NIGHT_SKY)
        header = FrameLayout(this).apply {
            addView(fullScene, FrameLayout.LayoutParams(FILL, FILL))
            addView(dayScene, FrameLayout.LayoutParams(FILL, WRAP))
            addView(nightScene, FrameLayout.LayoutParams(FILL, WRAP))
            sky = column().apply {
                setPadding(dp(22), dp(20), dp(22), 0)
                addView(topRow(callState))
                addView(number, box(height = dp(44), top = 2))
                addView(lastTime)
            }
            addView(sky)
        }
        val side = { v: LinearLayout.LayoutParams -> v.apply { marginStart = dp(20); marginEnd = dp(20) } }
        chat = column().apply {
            setPadding(0, 0, 0, dp(14))
            addView(autoRow, side(box(top = 6)))
            addView(letMaya, side(box(top = 6)))
            addView(scroll, box(height = 0, weight = 1f, top = 8))
            addView(mayaNote, side(box(top = 8)))
            addView(choices, side(box()))
        }
        tableEdge = View(this).apply { setBackgroundColor(EDGE) }
        val table = column().apply {
            setBackgroundColor(BLUE)
            addView(tableEdge, box(height = dp(7)))
            addView(tableNote, side(box(top = 6)))
            addView(keyRow, side(box(top = 10)))
            addView(row().apply {
                setPadding(dp(12), dp(14), dp(12), dp(18))
                listOf(mute, speaker, stopAi, hangUp).forEach { addView(it, box(0, weight = 1f)) }
            })
        }
        return column().apply {
            addView(header, box())
            addView(chat, box(height = 0, weight = 1f))
            addView(table)
        }
    }

    /** With nothing said yet the drawing fills the screen; after that it makes room for the chat. */
    private fun showScene(full: Boolean) {
        if (shownFull == full) return
        shownFull = full
        chat.show(!full)
        tableEdge.show(!full)
        // the cards lie on the drawing until the chat needs the room; then two show at a time
        (cardScroll.parent as? ViewGroup)?.removeView(cardScroll)
        if (full) sky.addView(cardScroll, box(height = 0, weight = 1f, top = 14))
        else chat.addView(cardScroll, 0, box().apply { marginStart = dp(20); marginEnd = dp(20) })
        header.layoutParams = if (full) box(height = 0, weight = 1f) else box()
    }

    /** A line with [start] on the left and the server's state on the right. */
    private fun topRow(start: View, color: Int = WHITE): LinearLayout {
        val chip = label("", 16f, color).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minHeight = dp(44)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { if (Calls.state() == null) startActivity(Intent(this@MainActivity, AccountActivity::class.java)) }
        }
        chips += chip
        return row(start).apply {
            addView(FrameLayout(this@MainActivity).apply {
                addView(chip, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END))
            }, box(0, weight = 1f).apply { marginStart = dp(12) })
        }
    }

    private fun render() {
        val state = Calls.state()
        val inCall = state != null && state != Call.STATE_DISCONNECTED
        val isRinging = state == Call.STATE_RINGING
        // daylight means Maya is talking for the owner
        val light = inCall && !isRinging && Join.step == Join.Step.ON && Join.auto
        val ground = if (!inCall) EVENING_SKY else if (light) DAY_SKY else NIGHT_SKY
        root.setBackgroundColor(ground)
        bars(ground, light || !inCall, if (!inCall) CREAM else BLUE, !inCall)

        home.view.show(!inCall)
        ringing.show(isRinging)
        talking.show(inCall && !isRinging)
        chips.forEach { it.text = "Maya: ${Server.status}" }
        home.connection()
        if (!inCall) {
            // calls always work, but the rest is for people the admin allows
            if (!Account.ready && !leaving) SignInActivity.open(this).also { leaving = true }
            return
        }

        val shown = Calls.number().let { People.nameOf(this, it) }
        if (isRinging) {
            ringingNumber.text = shown
            return
        }
        renderCall(state!!, shown, light)
    }

    private fun renderCall(state: Int, shown: String, light: Boolean) {
        val ink = if (light) DUSK else WHITE
        callState.text = stateName(state)
        number.text = shown
        listOf(callState, number, lastTime, mayaNote, chips.last()).forEach { it.setTextColor(ink) }

        val on = Join.step == Join.Step.ON
        val full = !on && Transcripts.lines().isEmpty() && Suggestions.items.isEmpty()
        showScene(full)
        fullScene.show(full)
        renderCards()
        dayScene.show(light)
        nightScene.show(!full && !light)
        chat.setBackgroundColor(if (light) CREAM else LAND)
        autoRow.show(light)
        autoNote.text = Join.note
        letMaya.show(on && !light)
        mayaNote.text = Join.note
        mayaNote.show(!light && Join.note.isNotEmpty())
        tableNote.text = Join.note
        tableNote.show(full && Join.note.isNotEmpty())

        val primary = Calls.primary()
        val idle = state == Call.STATE_ACTIVE && Join.step == Join.Step.IDLE
        // the keypad is only needed when Maya herself rang us for a practice call
        keyRow.show(idle && primary != null && Calls.isMaya(primary))

        // a switched-on control is white
        val muted = CallService.instance?.isMuted() == true
        val loud = CallService.instance?.isSpeakerOn() == true
        mute.text = if (muted) "Unmute" else "Mute"
        mute.paint(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic, if (muted) WHITE else DEEP, if (muted) BLUE else WHITE, WHITE)
        speaker.text = if (loud) "Earpiece" else "Speaker"
        speaker.paint(R.drawable.ic_speaker, if (loud) WHITE else DEEP, if (loud) BLUE else WHITE, WHITE)
        stopAi.paint(R.drawable.ic_stop, INK, WHITE, WHITE)
        hangUp.paint(R.drawable.ic_hang_up, RED, WHITE, WHITE)

        renderLines(light)
        // rebuild only when the lines change, so a tap is never lost to a redraw
        if (shownChoices != Suggestions.items) {
            shownChoices = Suggestions.items
            choices.removeAllViews()
            shownChoices.forEachIndexed { index, line ->
                choices.addView(pill(line, CREAM, INK) { Server.speak(index) }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }, box(top = 8))
            }
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** What the owner can say to this person. Shown only once the call was answered. */
    private fun renderCards() {
        val friend = People.find(this, CallService.instance?.talkingTo)
        val before = friend?.memories?.lastOrNull()?.feeling.orEmpty()
        lastTime.text = if (Suggestions.feeling.isNotEmpty()) "Seems ${Suggestions.feeling} now" else listOf(
            lastCallText(friend?.lastCall ?: 0, System.currentTimeMillis()), if (before.isEmpty()) "" else "seemed $before",
        ).filter { it.isNotEmpty() }.joinToString("  ·  ")
        lastTime.show(lastTime.text.isNotEmpty())
        val cards = friend?.cards.orEmpty()
        cardScroll.show(cards.isNotEmpty())
        if (cardScroll.parent === chat) {
            val height = if (cards.size > 2) dp(124) else WRAP
            if (cardScroll.layoutParams.height != height) cardScroll.layoutParams = cardScroll.layoutParams.apply { this.height = height }
        }
        if (shownCards == cards) return
        shownCards = cards
        cardList.removeAllViews()
        cards.forEach { card ->
            cardList.addView(CheckBox(this).apply {
                text = cardText(card)
                textSize = 18f
                anek(500)
                setTextColor(INK)
                buttonTintList = ColorStateList.valueOf(BLUE)
                background = rounded(WHITE, dp(14).toFloat())
                minHeight = dp(54)
                setPadding(dp(6), dp(8), dp(14), dp(8))
                isChecked = card.id in People.ticked
                alpha = if (isChecked) 0.5f else 1f
                setOnCheckedChangeListener { _, done ->
                    if (done) People.ticked += card.id else People.ticked -= card.id
                    alpha = if (done) 0.5f else 1f
                }
            }, box().apply { bottomMargin = dp(8) })
        }
    }

    /** Chat bubbles: the other person on the left, the owner and Maya on the right. */
    private fun renderLines(light: Boolean) {
        val all = Transcripts.lines()
        while (lines.childCount > all.size) lines.removeViewAt(lines.childCount - 1)
        while (lines.childCount < all.size) {
            lines.addView(column().apply {
                addView(label("", 14f, WHITE), LinearLayout.LayoutParams(WRAP, WRAP))
                addView(label("", 18f, WHITE, 400).apply {
                    maxWidth = dp(292)
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                }, box(WRAP, top = 4))
            }, box(top = 12))
        }
        all.forEachIndexed { index, line ->
            val row = lines.getChildAt(index) as LinearLayout
            val look = line to light
            if (row.tag == look) return@forEachIndexed
            row.tag = look
            val (speaker, words) = line
            val mine = speaker.startsWith("You")
            row.gravity = if (mine) Gravity.END else Gravity.START
            (row.getChildAt(0) as TextView).apply {
                text = speaker
                setTextColor(if (light) INK else WHITE)
            }
            val big = dp(22).toFloat()
            val small = dp(6).toFloat()
            val (fill, ink) = when {
                speaker == "You (AI)" -> BLUE to WHITE
                mine -> if (light) INK to WHITE else WHITE to INK
                else -> if (light) WHITE to INK else BUBBLE to WHITE
            }
            (row.getChildAt(1) as TextView).apply {
                text = words
                setTextColor(ink)
                background = if (mine) rounded(fill, big, small, big, big) else rounded(fill, small, big, big, big)
            }
        }
    }

    private fun stateName(state: Int) = when (state) {
        Call.STATE_RINGING -> "Incoming"
        Call.STATE_ACTIVE -> "On call"
        Call.STATE_HOLDING -> "On hold"
        else -> "Calling"
    }

    companion object {
        const val ANSWER = "com.sarvammaya.app.ANSWER"
        const val HANG_UP = "com.sarvammaya.app.HANG_UP"
    }
}
