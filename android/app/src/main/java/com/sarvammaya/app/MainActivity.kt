package com.sarvammaya.app

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.telecom.Call
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var caller: TextView
    private lateinit var transcript: TextView
    private lateinit var scroll: ScrollView
    private lateinit var setup: LinearLayout
    private lateinit var address: EditText
    private lateinit var roleButton: Button
    private lateinit var answer: Button
    private lateinit var mute: Button
    private lateinit var speaker: Button
    private lateinit var callRow: LinearLayout
    private lateinit var keyRow: LinearLayout
    private lateinit var choices: LinearLayout
    private lateinit var stopAi: Button
    private var shownChoices = listOf<String>()
    private lateinit var mayaNote: TextView
    private lateinit var addMaya: Button
    private lateinit var mergeAgain: Button
    private lateinit var autoButton: Button

    private val roles by lazy { getSystemService(RoleManager::class.java) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = column().apply {
            setPadding(48, 48, 48, 48)
            fitsSystemWindows = true
        }
        status = text(14f)
        caller = text(22f)
        transcript = text(18f)
        scroll = ScrollView(this).apply { addView(transcript) }

        address = EditText(this).apply {
            hint = "Server address (https://…)"
            setText(Server.url(this@MainActivity))
        }
        val token = EditText(this).apply { hint = "Pairing token" }
        roleButton = button("Make Maya my phone app") {
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER), 1)
        }
        val relationship = EditText(this).apply {
            hint = "Who are you usually calling? (e.g. my mother)"
            setText(Server.profile(this@MainActivity, "relationship"))
        }
        val interests = EditText(this).apply {
            hint = "Your interests (e.g. cricket, gardening)"
            setText(Server.profile(this@MainActivity, "interests"))
        }
        val style = EditText(this).apply {
            hint = "How you talk: a few lines you'd really say"
            setText(Server.profile(this@MainActivity, "style"))
        }
        setup = column().apply {
            addView(relationship)
            addView(interests)
            addView(style)
            addView(button("Save preferences") {
                Server.saveProfile(
                    this@MainActivity, relationship.text.toString().trim(),
                    interests.text.toString().trim(), style.text.toString().trim(),
                )
            })
            addView(address)
            addView(token)
            addView(button("Connect") {
                Server.save(this@MainActivity, address.text.toString().trim(), token.text.toString().trim())
            })
            addView(button("My voice") { startActivity(Intent(this@MainActivity, VoiceActivity::class.java)) })
            addView(roleButton)
        }

        answer = button("Answer") { Calls.answer() }
        // unmuting by hand means the owner wants to talk, so auto replies stop
        mute = button("Mute") { if (Join.auto) Join.setAuto(false) else CallService.instance?.toggleMute() }
        speaker = button("Speaker") { CallService.instance?.toggleSpeaker() }
        callRow = row(answer, button("Hang up") { Calls.hangUp() }, mute, speaker)
        keyRow = row(
            button("Press 1") { Calls.press('1') },
            button("Press 2") { Calls.press('2') },
        )

        mayaNote = text(16f)
        addMaya = button("Add Maya") { Join.start() }
        mergeAgain = button("Merge calls") { Join.merge() }
        autoButton = button("Talk myself") { Join.setAuto(!Join.auto) }
        listOf(status, caller, setup, callRow, keyRow, mayaNote, addMaya, mergeAgain, autoButton).forEach(root::addView)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        choices = column()
        stopAi = button("Stop AI") { Join.stopAi() }
        root.addView(choices)
        root.addView(stopAi)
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

    private fun render() {
        val state = Calls.state()
        val inCall = state != null && state != Call.STATE_DISCONNECTED
        status.text = "Server: ${Server.status}"
        caller.text = if (inCall) "${label(state!!)}  ${Calls.number()}" else "No call"
        setup.visibility = if (inCall) View.GONE else View.VISIBLE
        callRow.visibility = if (inCall) View.VISIBLE else View.GONE
        val primary = Calls.primary()
        // the keypad is only needed when Maya herself rang us for a practice call
        keyRow.visibility =
            if (state == Call.STATE_ACTIVE && Join.step == Join.Step.IDLE && primary != null && Calls.isMaya(primary)) View.VISIBLE
            else View.GONE
        mayaNote.text = Join.note
        mayaNote.visibility = if (inCall && Join.note.isNotEmpty()) View.VISIBLE else View.GONE
        addMaya.visibility =
            if (state == Call.STATE_ACTIVE && Join.step == Join.Step.IDLE && Calls.friend() != null && Calls.maya() == null) View.VISIBLE
            else View.GONE
        mergeAgain.visibility = if (inCall && Join.step == Join.Step.MERGING) View.VISIBLE else View.GONE
        autoButton.visibility = if (inCall && Join.step == Join.Step.ON) View.VISIBLE else View.GONE
        autoButton.text = if (Join.auto) "Talk myself" else "Let Maya talk for me"
        answer.visibility = if (state == Call.STATE_RINGING) View.VISIBLE else View.GONE
        roleButton.visibility = if (roles.isRoleHeld(RoleManager.ROLE_DIALER)) View.GONE else View.VISIBLE
        mute.text = if (CallService.instance?.isMuted() == true) "Unmute" else "Mute"
        speaker.text = if (CallService.instance?.isSpeakerOn() == true) "Earpiece" else "Speaker"
        transcript.text = Transcripts.text()
        stopAi.visibility = if (inCall) View.VISIBLE else View.GONE
        choices.visibility = stopAi.visibility
        // rebuild only when the lines change, so a tap is never lost to a redraw
        if (shownChoices != Suggestions.items) {
            shownChoices = Suggestions.items
            choices.removeAllViews()
            shownChoices.forEachIndexed { index, line ->
                choices.addView(button(line) { Server.speak(index) }.apply { isAllCaps = false })
            }
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun label(state: Int) = when (state) {
        Call.STATE_RINGING -> "Incoming"
        Call.STATE_ACTIVE -> "On call"
        Call.STATE_HOLDING -> "On hold"
        else -> "Calling"
    }

    private fun text(size: Float) = TextView(this).apply {
        textSize = size
        setPadding(0, 16, 0, 16)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    companion object {
        const val ANSWER = "com.sarvammaya.app.ANSWER"
        const val HANG_UP = "com.sarvammaya.app.HANG_UP"
    }
}
