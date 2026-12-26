package com.sarvammaya.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Intent
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService

/** Android binds this while there is a call, because we are the default phone app. */
class CallService : InCallService() {

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (Calls.state() != Call.STATE_RINGING) notifyOngoing()
            Calls.changed()
        }

        override fun onChildrenChanged(call: Call, children: MutableList<Call>) {
            Calls.changed()
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            Calls.changed()
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Calls", NotificationManager.IMPORTANCE_HIGH)
                // the system already rings, so the notification stays silent
                .apply { setSound(null, null) }
        )
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        call.registerCallback(callback)
        Server.connect(this)
        if (calls.size == 1) {
            Transcripts.clear()
            Suggestions.clear()
            if (Calls.stateOf(call) == Call.STATE_RINGING) notifyIncoming() else notifyOngoing()
            startActivity(screen().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Join.onCallAdded(call)
        Calls.changed()
    }

    override fun onCallRemoved(call: Call) {
        call.unregisterCallback(callback)
        if (calls.isEmpty()) getSystemService(NotificationManager::class.java).cancel(ID)
        Join.onCallRemoved()
        Calls.changed()
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        Calls.changed()
    }

    @Suppress("DEPRECATION")
    fun isMuted(): Boolean = callAudioState?.isMuted == true

    @Suppress("DEPRECATION")
    fun isSpeakerOn(): Boolean = callAudioState?.route == CallAudioState.ROUTE_SPEAKER

    fun toggleMute() = setMuted(!isMuted())

    fun toggleSpeaker() {
        val on = callAudioState?.route == CallAudioState.ROUTE_SPEAKER
        @Suppress("DEPRECATION")
        setAudioRoute(if (on) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER)
    }

    private fun screen() = Intent(this, MainActivity::class.java)

    private fun builder(): Notification.Builder {
        val open = PendingIntent.getActivity(this, 0, screen(), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setOngoing(true)
    }

    private fun action(name: String, code: Int): PendingIntent = PendingIntent.getActivity(
        this, code, screen().setAction(name), PendingIntent.FLAG_IMMUTABLE
    )

    private fun caller() = Person.Builder().setName(Calls.number()).setImportant(true).build()

    private fun notifyIncoming() = show(
        builder().setStyle(
            Notification.CallStyle.forIncomingCall(
                caller(), action(MainActivity.HANG_UP, 2), action(MainActivity.ANSWER, 1)
            )
        )
    )

    private fun notifyOngoing() = show(
        builder().setStyle(
            Notification.CallStyle.forOngoingCall(caller(), action(MainActivity.HANG_UP, 2))
        )
    )

    private fun show(builder: Notification.Builder) {
        try {
            getSystemService(NotificationManager::class.java).notify(ID, builder.build())
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("Maya", "call notification refused: ${e.message}")
        }
    }

    companion object {
        var instance: CallService? = null
        private const val CHANNEL = "calls"
        private const val ID = 1
    }
}
