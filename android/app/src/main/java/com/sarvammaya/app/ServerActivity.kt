package com.sarvammaya.app

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ScrollView
import android.widget.TextView

/** How this phone reaches Maya, and which build it runs. Rarely needed: the address updates by itself. */
class ServerActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var help: TextView
    private val paired by lazy { Server.url(this).isNotEmpty() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        status = label("", 24f, INK, 700, wide = true)
        help = label("", 17f, INK, 400)
        // the address changes by itself, so once paired it only confuses
        val pairing = column().apply {
            val address = field("Server address", "https://…", Server.url(this@ServerActivity), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
            val token = field("Pairing token", "Paste the token", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
            addView(pill("Connect", BLUE, WHITE) {
                Server.save(this@ServerActivity, address.text.toString().trim(), token.text.toString().trim())
            }, box(top = 18))
            show(!paired)
        }
        lateinit var change: View
        change = pill("Pair with another computer", CREAM, BLUE) { pairing.show(true); change.show(false) }.apply { show(paired) }
        val version = label("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", 16f, GREY, 400)
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_maya, DAY_SKY, label("Server", 28f, DUSK, 700, wide = true)))
                addView(column().apply {
                    setPadding(dp(22), dp(24), dp(22), dp(34))
                    addView(status)
                    addView(help, box(top = 6))
                    addView(pairing, box())
                    addView(change, box(top = 10))
                    addView(label("This app", 24f, INK, 700, wide = true), box(top = 36))
                    addView(version, box(top = 4))
                    addView(pill("Check for an update", WHITE, BLUE, R.drawable.ic_update) {
                        version.text = "Checking…"
                        Update.check(this@ServerActivity, now = true) { update ->
                            version.text = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})" + if (update == null) ", the newest" else ""
                            update?.let { Update.offer(this@ServerActivity, it) }
                        }
                    }, box(top = 14))
                })
            })
        })
        bars(DAY_SKY, true, CREAM, true)
    }

    private fun look() {
        status.text = if (Server.connected) "Connected to your computer" else Server.status
        help.text = when {
            !paired -> "Pair this phone once with the computer Maya runs on."
            Server.connected -> "This phone is set up. It works on any internet, without a cable."
            else -> "This phone is set up. Check that Maya’s server is running on your computer and that both are online."
        }
    }

    override fun onResume() {
        super.onResume()
        Calls.onChange = ::look
        look()
        Server.connect(this)
    }

    override fun onPause() {
        Calls.onChange = {}
        super.onPause()
    }
}
