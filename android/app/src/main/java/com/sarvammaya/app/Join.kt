package com.sarvammaya.app

import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.util.Log

/**
 * A call asked for while the first is still ringing out is often lost, and one asked for on an answered line rings
 * within 4 to 8 s. So once the other person is there, a call that should have rung by now is asked for again. Asking
 * takes back the call before it, so asking too early takes back one that is just about to ring.
 */
private const val RINGS_MS = 10_000L
private const val MOST_ASKS = 4

/**
 * Brings Maya into every call by herself: she is asked for as soon as we dial (or answer), rings us,
 * and once the other person is on the line we answer and merge the two calls.
 */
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

    /** Names this call on the server, so its receipt can be told from an older one. */
    var callId = java.util.UUID.randomUUID().toString()
        private set

    /** Maya was really on this call, so a receipt is coming. */
    var joined = false
        private set

    fun newCall() {
        callId = java.util.UUID.randomUUID().toString()
        joined = false
    }

    private var tried = false // once for each call, so a Maya who left is not called straight back
    private var askedAt = 0L
    private var asks = 0
    private var askedOn = 0 // the connection it went out on
    private var talkedFrom = 0L // when the other person answered
    private var cancelledAt = 0L

    private val timeout = Runnable {
        if (step == Step.CALLING) {
            Server.send("cancel")
            reset("Maya did not ring. Is call waiting on?")
        }
    }

    private val askAgain = Runnable {
        if (step != Step.CALLING || Calls.maya() != null) return@Runnable
        ask()
        consider()
    }

    private fun ask() {
        asks++
        askedOn = Server.session
        askedAt = System.currentTimeMillis()
        trace("asking for Maya, time $asks")
        Server.send("join")
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 75_000)
    }

    private val retry = Runnable { consider() }

    /** A request sent on a connection that has died since never got there, so send it again on the new one. */
    fun onConnected() {
        if (step == Step.CALLING && askedOn != Server.session && Calls.maya() == null) {
            main.removeCallbacks(askAgain)
            ask()
        }
    }

    // A Twilio trial plays a message until a key is pressed, so press one until Maya is through.
    private val pressKey = object : Runnable {
        override fun run() {
            val maya = Calls.maya() ?: return
            if (step != Step.CONNECTING || presses >= 20) return
            if (Calls.stateOf(maya) == Call.STATE_ACTIVE) {
                Calls.press('1', maya)
                presses++
            }
            main.postDelayed(this, 1000)
        }
    }

    private var mergeChecks = 0

    private val watchMerge = object : Runnable {
        override fun run() {
            if (step != Step.MERGING) return
            trace("waiting for merge")
            if (Calls.all().any { Calls.isConference(it) || it.parent != null }) {
                if (!reportedMerged) Server.send("merged", "talked" to (System.currentTimeMillis() - talkedFrom) / 1000)
                reportedMerged = true
                set(Step.MERGING, "Merged. Maya is starting…")
            } else if (++mergeChecks < 120) {
                if (mergeChecks % 12 == 0) tryMerge() // the network sometimes drops a request
                main.postDelayed(this, 250)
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

    /** Looks at the calls after every change and does the next thing by itself. */
    fun consider() {
        main.removeCallbacks(retry)
        val friend = Calls.all().singleOrNull { !Calls.isMaya(it) && !Calls.isConference(it) && it.parent == null }
        val state = friend?.let(Calls::stateOf)
        val maya = Calls.maya()
        if (state == Call.STATE_ACTIVE && talkedFrom == 0L) talkedFrom = System.currentTimeMillis()
        val ringing = maya != null && Calls.stateOf(maya) == Call.STATE_RINGING

        // asked for, then not needed: don't let her ring on by herself
        if (ringing && step == Step.IDLE && friend == null && System.currentTimeMillis() - cancelledAt < 60_000) {
            maya!!.reject(false, null)
            return
        }
        // hidden and short numbers (emergency, operator) are left alone
        if (step == Step.IDLE && !tried && friend != null && maya == null &&
            personKey(friend.details?.handle?.schemeSpecificPart) != null &&
            (state == Call.STATE_DIALING || state == Call.STATE_ACTIVE)
        ) {
            if (!Server.connected) {
                main.postDelayed(retry, 500)
                return
            }
            tried = true
            asks = 0
            set(Step.CALLING, "Maya is joining…")
            CallService.instance?.let(Server::sendPerson)
            ask()
        }
        if (step != Step.CALLING || state != Call.STATE_ACTIVE) return
        if (ringing) {
            main.removeCallbacks(askAgain)
            main.removeCallbacks(timeout)
            CallService.instance?.let(Server::sendPerson) // only now is it known who answered
            maya!!.answer(0) // the system puts the other person on hold
            presses = 0
            reportedMerged = false
            set(Step.CONNECTING, "Connecting Maya… the other person is on hold")
            main.postDelayed(pressKey, 300)
        } else if (maya == null && asks < MOST_ASKS && !main.hasCallbacks(askAgain)) {
            // a second and a half in case the first call is only now getting through
            main.postDelayed(askAgain, maxOf(1_500, askedAt + RINGS_MS - System.currentTimeMillis()))
        }
    }

    fun onCallRemoved() {
        trace("call removed")
        main.removeCallbacks(settle)
        val left = Calls.all()
        if (step == Step.CONNECTING && !left.all(Calls::isMaya) && left.filter(Calls::isMaya).all { Calls.stateOf(it) == Call.STATE_RINGING }) {
            // her call was taken back just as we answered it. Another is on its way, or will be asked for
            main.removeCallbacks(pressKey)
            Calls.friend()?.let { if (Calls.stateOf(it) == Call.STATE_HOLDING) it.unhold() }
            set(Step.CALLING, "Maya is joining…")
            main.removeCallbacks(timeout)
            main.postDelayed(timeout, 40_000)
            consider()
        }
        if (step == Step.CALLING && left.all { Calls.isMaya(it) }) {
            // the other person never came on the line
            cancelledAt = System.currentTimeMillis()
            Server.send("cancel")
            left.forEach { it.disconnect() }
            reset("")
        }
        if (left.isEmpty()) {
            reset("")
            tried = false
            talkedFrom = 0L
        } else {
            main.postDelayed(settle, 3000)
        }
    }

    /** Messages from the server about Maya's side. */
    fun onServer(state: String, why: String = "") {
        when (state) {
            "ready" -> if (step == Step.CONNECTING) {
                set(Step.MERGING, "Merging…")
                merge()
            }
            "on" -> {
                step = Step.ON
                joined = true
                setAuto(true)
            }
            "failed" -> reset(why.ifEmpty { "Could not call Maya" })
            "off" -> if (step != Step.IDLE) reset("Maya left the call")
        }
    }

    private fun merge() {
        tryMerge()
        mergeChecks = 0
        main.removeCallbacks(watchMerge)
        main.postDelayed(watchMerge, 250)
    }

    private fun tryMerge() {
        val maya = Calls.maya() ?: return
        val other = maya.conferenceableCalls.firstOrNull() ?: Calls.friend()
        when {
            other != null && maya.conferenceableCalls.isNotEmpty() -> maya.conference(other)
            maya.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> maya.mergeConference()
            other != null -> other.conference(maya)
        }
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
        main.removeCallbacks(askAgain)
        main.removeCallbacks(retry)
        if (auto) CallService.instance?.setMuted(false)
        auto = false
        set(Step.IDLE, text)
    }
}
