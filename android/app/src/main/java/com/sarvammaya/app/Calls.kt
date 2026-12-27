package com.sarvammaya.app

import android.os.Handler
import android.os.Looper
import android.telecom.Call

private val MAYA_DIGITS = BuildConfig.TWILIO_NUMBER.filter { it.isDigit() }.takeLast(10) // from .env

/** The phone calls, shared by the service and the screen. */
object Calls {
    var onChange: () -> Unit = {}

    private val main = Handler(Looper.getMainLooper())

    fun changed() = main.post { onChange() }

    fun all(): List<Call> = CallService.instance?.calls.orEmpty()

    @Suppress("DEPRECATION")
    fun stateOf(c: Call): Int = c.state

    private fun digits(c: Call) = c.details?.handle?.schemeSpecificPart?.filter(Char::isDigit) ?: ""

    fun isMaya(c: Call) = isMaya(digits(c))

    fun isMaya(number: String) = number.filter(Char::isDigit).endsWith(MAYA_DIGITS)

    fun isConference(c: Call) =
        c.children.isNotEmpty() || c.details?.hasProperty(Call.Details.PROPERTY_CONFERENCE) == true

    fun maya(): Call? = all().firstOrNull { isMaya(it) }

    /** The other person's call, never Maya's. */
    fun friend(): Call? = all().firstOrNull { !isMaya(it) && !isConference(it) }

    /** The call the screen is about. */
    fun primary(): Call? {
        val calls = all()
        return calls.firstOrNull { isConference(it) }
            ?: friend()
            ?: calls.firstOrNull()
    }

    fun number(): String {
        val c = friend() ?: primary() ?: return ""
        return c.details?.handle?.schemeSpecificPart ?: "Unknown number"
    }

    fun state(): Int? = primary()?.let(::stateOf)

    fun answer() = primary()?.answer(0)

    fun hangUp() {
        val c = primary() ?: return
        if (stateOf(c) == Call.STATE_RINGING) c.reject(false, null) else endAll()
    }

    fun endAll() = all().forEach { it.disconnect() }

    fun press(digit: Char, on: Call? = primary()) {
        on ?: return
        on.playDtmfTone(digit)
        main.postDelayed({ on.stopDtmfTone() }, 150)
    }
}
