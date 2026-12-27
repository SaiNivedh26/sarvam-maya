package com.sarvammaya.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.widget.ScrollView
import android.widget.TextView

/** Who is signed in, the number Maya rings, and which build this is. */
class AccountActivity : Activity() {
    private lateinit var name: TextView
    private lateinit var email: TextView
    private lateinit var rings: TextView
    private lateinit var status: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        name = label("", 24f, INK, 700, wide = true)
        email = label("", 17f, GREY, 400)
        rings = label("", 17f, INK, 400)
        status = label("", 17f, INK, 400)
        val current = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val version = label(current, 16f, GREY, 400)
        fun head(text: String) = label(text, 24f, INK, 700, wide = true)
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_maya, DAY_SKY, label("Account", 28f, DUSK, 700, wide = true)))
                addView(column().apply {
                    setPadding(dp(22), dp(24), dp(22), dp(34))
                    addView(name)
                    addView(email, box(top = 2))
                    addView(status, box(top = 12))
                    addView(head("How Maya joins"), box(top = 36))
                    addView(rings, box(top = 6))
                    addView(head("This app"), box(top = 36))
                    addView(version, box(top = 4))
                    addView(pill("Check for an update", WHITE, BLUE, R.drawable.ic_update) {
                        version.text = "Checking…"
                        Update.check(this@AccountActivity, now = true) { update ->
                            version.text = current + if (update == null) ", the newest" else ""
                            update?.let { Update.offer(this@AccountActivity, it) }
                        }
                    }, box(top = 14))
                    addView(pill("Sign out", CREAM, RED) { askSignOut() }, box(top = 14))
                })
            })
        })
        bars(DAY_SKY, true, CREAM, true)
    }

    private fun askSignOut() {
        AlertDialog.Builder(this).setTitle("Sign out?")
            .setMessage("Your people, notes and settings leave this phone. They are kept in your account for when you sign in again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Sign out") { _, _ ->
                status.text = "Saving…"
                Account.signOut(this) { safe ->
                    if (safe) finish() else {
                        look()
                        Update.toast(this, "Your latest changes couldn’t be saved, so you are still signed in. Check the internet and try again.")
                    }
                }
            }.show()
    }

    private fun look() {
        if (!Account.ready) return finish()
        name.text = Account.name.ifEmpty { Account.email }
        email.text = Account.email
        status.text = if (Server.connected) "Connected. Maya is ready for your calls." else "${Server.status}. Check that this phone is online."
        rings.text = if (Account.phone.isEmpty()) "Maya doesn’t have your phone number yet, so she can’t join your calls. Ask the admin to add it."
        else "She rings ${People.shown(Account.phone)}, and your phone merges her in. That must be the SIM in this phone. If it isn’t, ask the admin to change it."
    }

    override fun onResume() {
        super.onResume()
        Calls.onChange = ::look
        look()
        Server.connect(this)
        Account.refresh(this, ::look)
    }

    override fun onPause() {
        Calls.onChange = {}
        super.onPause()
    }
}
