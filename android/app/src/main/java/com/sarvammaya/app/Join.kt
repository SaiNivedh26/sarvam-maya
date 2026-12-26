package com.sarvammaya.app

import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.util.Log

/** Brings Maya into an ordinary call: she rings us, we answer and merge the two calls. */
object Join {
    enum class Step { IDLE, CALLING, CONNECTING, MERGING, ON }

    var step = Step.IDLE
        private set
    var note = ""
        private set

    /** Maya replies by herself. The owner's mic is muted so all she hears is the other person. */
    var auto = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private var presses = 0
    private var reportedMerged = false

    private val timeout = Runnable {
        if (step == Step.CALLING) reset("Maya did not ring. Is call waiting on?")
    }

    // A Twilio trial plays a message until a key is pressed, so press one until Maya is through.
    private val pressKey = object : Runnable {
        override fun run() {
            val maya = Calls.maya() ?: return
            if (step != Step.CONNECTING || presses >= 10) return
            if (Calls.stateOf(maya) == Call.STATE_ACTIVE) {
                Calls.press('1', maya)
                presses++
            }
            main.postDelayed(this, 2500)
        }
    }

    private var mergeChecks = 0

    private val watchMerge = object : Runnable {
        override fun run() {
            if (step != Step.MERGING) return
            trace("waiting for merge")
            if (Calls.all().any { Calls.isConference(it) || it.parent != null }) {
                if (!reportedMerged) Server.send("merged")
                reportedMerged = true
                set(Step.MERGING, "Merged. Maya is starting…")
            } else if (++mergeChecks < 30) {
                main.postDelayed(this, 1000)
            } else {
                reset("The calls did not merge")
            }
        }
    }

    // Android adds and removes calls one at a time during a merge, so judge only once it settles.
    private val settle = Runnable {
        val left = Calls.all()
        trace("settled")
        if (step == Step.IDLE || step == Step.CALLING || step == Step.MERGING || left.isEmpty()) return@Runnable
        if (left.any { Calls.isConference(it) }) return@Runnable
        if (left.all { Calls.isMaya(it) }) {
            Calls.endAll() // the other person hung up
        } else if (left.none { Calls.isMaya(it) }) {
            reset("Maya left the call")
        }
    }

    /** Call shapes only, never numbers. */
    private fun trace(what: String) {
        val calls = Calls.all().joinToString { c ->
            "maya=${Calls.isMaya(c)} state=${Calls.stateOf(c)} conf=${Calls.isConference(c)} child=${c.parent != null}"
        }
        Log.i("Maya", "$what step=$step [$calls]")
    }

    fun start() {
        if (step != Step.IDLE) return
        set(Step.CALLING, "Asking Maya to call you…")
        CallService.instance?.let(Server::sendPerson)
        Server.send("join")
        main.postDelayed(timeout, 45_000)
    }

    fun onCallAdded(call: Call) {
        if (step == Step.CALLING && Calls.isMaya(call) && Calls.stateOf(call) == Call.STATE_RINGING) {
            call.answer(0) // the system puts the other person on hold
            presses = 0
            reportedMerged = false
            set(Step.CONNECTING, "Connecting Maya… the other person is on hold")
            main.postDelayed(pressKey, 2000)
        }
    }

    fun onCallRemoved() {
        trace("call removed")
        main.removeCallbacks(settle)
        if (Calls.all().isEmpty()) reset("") else main.postDelayed(settle, 3000)
    }

    /** Messages from the server about Maya's side. */
    fun onServer(state: String) {
        when (state) {
            "ready" -> if (step == Step.CONNECTING) {
                set(Step.MERGING, "Merging…")
                merge()
            }
            "on" -> {
                step = Step.ON
                setAuto(true)
            }
            "failed" -> reset("Could not call Maya")
            "off" -> if (step != Step.IDLE) reset("Maya left the call")
        }
    }

    fun merge() {
        val maya = Calls.maya() ?: return
        val other = maya.conferenceableCalls.firstOrNull() ?: Calls.friend()
        when {
            other != null && maya.conferenceableCalls.isNotEmpty() -> maya.conference(other)
            maya.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> maya.mergeConference()
            other != null -> other.conference(maya)
        }
        mergeChecks = 0
        main.removeCallbacks(watchMerge)
        main.postDelayed(watchMerge, 1000)
    }

    fun setAuto(on: Boolean) {
        auto = on
        CallService.instance?.setMuted(on)
        Server.send("auto", "on" to on)
        set(step, if (on) "Maya is replying for you. Your mic is muted." else "You're talking. Tap a line to have Maya say it.")
    }

    fun stopAi() {
        Server.stopAi()
        if (auto) setAuto(false)
    }

    private fun set(next: Step, text: String) {
        step = next
        note = text
        Calls.changed()
    }

    private fun reset(text: String) {
        main.removeCallbacks(timeout)
        main.removeCallbacks(pressKey)
        main.removeCallbacks(watchMerge)
        main.removeCallbacks(settle)
        if (auto) CallService.instance?.setMuted(false)
        auto = false
        set(Step.IDLE, text)
    }
}
