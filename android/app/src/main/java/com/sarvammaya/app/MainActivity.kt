package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.telecom.Call
import android.telephony.PhoneNumberUtils
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var home: View
    private lateinit var ringing: View
    private lateinit var talking: View
    private val chips = mutableListOf<TextView>()

    // home
    private lateinit var address: EditText
    private lateinit var roleRow: View
    private lateinit var serverState: TextView

    // ringing
    private lateinit var ringingNumber: TextView

    // on a call
    private lateinit var callState: TextView
    private lateinit var number: TextView
    private lateinit var wave: View
    private lateinit var quietWave: View
    private lateinit var autoRow: LinearLayout
    private lateinit var autoNote: TextView
    private lateinit var letMaya: Button
    private lateinit var lines: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var mayaNote: TextView
    private lateinit var choices: LinearLayout
    private lateinit var mergeAgain: Button
    private lateinit var keyRow: LinearLayout
    private lateinit var addMaya: Button
    private lateinit var mute: Button
    private lateinit var speaker: Button
    private lateinit var stopAi: Button
    private lateinit var hangUp: Button
    private var shownChoices = listOf<String>()

    private val roles by lazy { getSystemService(RoleManager::class.java) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        home = homeScreen()
        ringing = ringingScreen()
        talking = talkingScreen()
        root = FrameLayout(this).apply {
            fitsSystemWindows = true
            listOf(home, ringing, talking).forEach { addView(it, FrameLayout.LayoutParams(FILL, FILL)) }
        }
        setContentView(root)

        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        handle(intent)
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
    }

    override fun onPause() {
        Calls.onChange = {}
        super.onPause()
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            ANSWER -> Calls.answer()
            HANG_UP -> Calls.hangUp()
        }
        // debug builds only: lets the developer pair over adb
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val url = intent.getStringExtra("url")
        val token = intent.getStringExtra("token")
        if (debuggable && url != null && token != null) {
            Server.save(this, url, token)
            address.setText(url)
        }
    }

    /** Laid out like the phone's own settings: a title, then groups of plain rows. */
    private fun homeScreen(): View {
        roleRow = group(
            settingsRow("Make Maya my phone app") {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER), 1)
            },
            rule(),
        )
        val sentence = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        val preferences = group()
        val relationship = preferences.field(
            "Who are you usually calling?", "e.g. my mother", Server.profile(this, "relationship"), sentence,
        )
        val interests = preferences.field(
            "Your interests", "e.g. cricket, gardening", Server.profile(this, "interests"), sentence,
        )
        val style = preferences.field(
            "How you talk", "A few lines you’d really say", Server.profile(this, "style"),
            sentence or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        ).apply { minLines = 2 }
        preferences.addView(settingsAction("Save preferences") {
            Server.saveProfile(
                this, relationship.text.toString().trim(),
                interests.text.toString().trim(), style.text.toString().trim(),
            )
        })

        val pairing = group()
        address = pairing.field(
            "Server address", "https://…", Server.url(this),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        val token = pairing.field(
            "Pairing token", "Paste the token", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        pairing.addView(settingsAction("Connect") {
            Server.save(this, address.text.toString().trim(), token.text.toString().trim())
        })
        serverState = label("", 16f, GREY, 400).apply { gravity = Gravity.END }

        val inset = { v: LinearLayout.LayoutParams -> v.apply { marginStart = dp(18); marginEnd = dp(18) } }
        val page = column().apply {
            setPadding(dp(14), dp(40), dp(14), dp(36))
            addView(label("Sarvam Maya", 34f, INK, 600), inset(box()))
            addView(label("No call", 17f, GREY, 400), inset(box(top = 4)))
            addView(group(
                roleRow,
                settingsRow("My voice") { startActivity(Intent(this@MainActivity, VoiceActivity::class.java)) },
            ), box(top = 24))
            addView(label("Preferences", 16f, INK, 600), inset(box(top = 30)))
            addView(preferences, box(top = 10))
            addView(row(label("Server", 16f, INK, 600)).apply {
                addView(serverState, box(0, weight = 1f).apply { marginStart = dp(12) })
            }, inset(box(top = 30)))
            addView(pairing, box(top = 10))
        }
        return ScrollView(this).apply { addView(page) }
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
        return column().apply {
            setPadding(0, dp(22), 0, dp(36))
            val side = { v: LinearLayout.LayoutParams -> v.apply { marginStart = dp(22); marginEnd = dp(22) } }
            addView(topRow(Space(this@MainActivity)), side(box()))
            addView(label("Incoming", 22f, WHITE), side(box(top = 40)))
            addView(ringingNumber, side(box(height = dp(136), top = 4)))
            addView(Wave(this@MainActivity, WHITE, 9, 5, 1.15), box(height = 0, weight = 1f, top = 24).apply { bottomMargin = dp(24) })
            addView(row().apply {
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
        wave = Wave(this, BLUE, 5, 5, .9)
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
        quietWave = Wave(this, 0xFF3A3D4D.toInt(), 9, 5, 1.15)
        val middle = FrameLayout(this).apply {
            addView(quietWave, FrameLayout.LayoutParams(FILL, dp(230), Gravity.CENTER))
            addView(scroll, FrameLayout.LayoutParams(FILL, FILL))
        }

        mayaNote = label("", 16f, WHITE)
        choices = column()
        mergeAgain = pill("Merge calls", BLUE, WHITE) { Join.merge() }
        keyRow = row().apply {
            addView(pill("Press 1", WHITE, INK) { Calls.press('1') }, box(0, weight = 1f))
            addView(pill("Press 2", WHITE, INK) { Calls.press('2') }, box(0, weight = 1f).apply { marginStart = dp(10) })
        }
        addMaya = pill("Add Maya", BLUE, WHITE, R.drawable.ic_call, radius = 34) { Join.start() }.apply {
            textSize = 20f
            minHeight = dp(68)
        }

        // unmuting by hand means the owner wants to talk, so auto replies stop
        mute = round("Mute") { if (Join.auto) Join.setAuto(false) else CallService.instance?.toggleMute() }
        speaker = round("Speaker") { CallService.instance?.toggleSpeaker() }
        stopAi = round("Stop AI") { Join.stopAi() }
        hangUp = round("Hang up") { Calls.hangUp() }

        return column().apply {
            val side = { v: LinearLayout.LayoutParams -> v.apply { marginStart = dp(20); marginEnd = dp(20) } }
            setPadding(0, dp(22), 0, dp(18))
            addView(topRow(callState), side(box()))
            addView(number, side(box(height = dp(44), top = 10)))
            addView(wave, box(height = dp(56), top = 8))
            addView(autoRow, side(box(top = 12)))
            addView(letMaya, side(box(top = 12)))
            addView(middle, box(height = 0, weight = 1f, top = 8))
            addView(mayaNote, side(box(top = 10)))
            addView(choices, side(box()))
            addView(mergeAgain, side(box(top = 10)))
            addView(keyRow, side(box(top = 10)))
            addView(addMaya, side(box(top = 10)))
            addView(row().apply {
                setPadding(dp(12), dp(18), dp(12), 0)
                listOf(mute, speaker, stopAi, hangUp).forEach { addView(it, box(0, weight = 1f)) }
            })
        }
    }

    /** A line with [start] on the left and the server's state on the right. */
    private fun topRow(start: View): LinearLayout {
        val chip = label("", 14f, WHITE).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = rounded(CHIP, dp(16).toFloat())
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
        // the light screen means Maya is talking for the owner
        val light = inCall && !isRinging && Join.step == Join.Step.ON && Join.auto
        val ground = if (!inCall) GROUND else if (light) PALE else INK
        root.setBackgroundColor(ground)
        bars(ground, light || !inCall)

        home.show(!inCall)
        ringing.show(isRinging)
        talking.show(inCall && !isRinging)
        serverState.text = Server.status
        chips.forEach { it.text = "Server: ${Server.status}" }
        roleRow.show(!roles.isRoleHeld(RoleManager.ROLE_DIALER))
        if (!inCall) return

        val shown = Calls.number().let { PhoneNumberUtils.formatNumber(it, "IN") ?: it }
        if (isRinging) {
            ringingNumber.text = shown
            return
        }
        renderCall(state!!, shown, light)
    }

    private fun renderCall(state: Int, shown: String, light: Boolean) {
        val ink = if (light) INK else WHITE
        callState.text = stateName(state)
        number.text = shown
        listOf(callState, number, mayaNote, chips.last()).forEach { it.setTextColor(ink) }
        chips.last().background = rounded(if (light) WHITE else CHIP, dp(16).toFloat())

        val on = Join.step == Join.Step.ON
        wave.show(light)
        autoRow.show(light)
        autoNote.text = Join.note
        letMaya.show(on && !light)
        mayaNote.text = Join.note
        mayaNote.show(!light && Join.note.isNotEmpty())

        val primary = Calls.primary()
        val idle = state == Call.STATE_ACTIVE && Join.step == Join.Step.IDLE
        // the keypad is only needed when Maya herself rang us for a practice call
        keyRow.show(idle && primary != null && Calls.isMaya(primary))
        addMaya.show(idle && Calls.friend() != null && Calls.maya() == null)
        mergeAgain.show(Join.step == Join.Step.MERGING)

        val plain = if (light) WHITE else DIM
        val muted = CallService.instance?.isMuted() == true
        val loud = CallService.instance?.isSpeakerOn() == true
        // a switched-on control is filled with the opposite colour
        val lit = if (light) BLUE else WHITE
        val onLit = if (light) WHITE else INK
        mute.text = if (muted) "Unmute" else "Mute"
        mute.paint(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic, if (muted) lit else plain, if (muted) onLit else ink, ink)
        speaker.text = if (loud) "Earpiece" else "Speaker"
        speaker.paint(R.drawable.ic_speaker, if (loud) lit else plain, if (loud) onLit else ink, ink)
        stopAi.paint(R.drawable.ic_stop, if (light) INK else DIM, WHITE, ink)
        hangUp.paint(R.drawable.ic_hang_up, RED, WHITE, ink)

        renderLines(light)
        // rebuild only when the lines change, so a tap is never lost to a redraw
        if (shownChoices != Suggestions.items) {
            shownChoices = Suggestions.items
            choices.removeAllViews()
            shownChoices.forEachIndexed { index, line ->
                choices.addView(pill(line, WHITE, INK, radius = 18) { Server.speak(index) }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }, box(top = 8))
            }
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** Chat bubbles: the other person on the left, the owner and Maya on the right. */
    private fun renderLines(light: Boolean) {
        val all = Transcripts.lines()
        quietWave.show(all.isEmpty() && !light)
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

    private fun View.show(on: Boolean) {
        visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun stateName(state: Int) = when (state) {
        Call.STATE_RINGING -> "Incoming"
        Call.STATE_ACTIVE -> "On call"
        Call.STATE_HOLDING -> "On hold"
        else -> "Calling"
    }

    companion object {
        private const val CHIP = 0x24FFFFFF // see-through white
        const val ANSWER = "com.sarvammaya.app.ANSWER"
        const val HANG_UP = "com.sarvammaya.app.HANG_UP"
    }
}
