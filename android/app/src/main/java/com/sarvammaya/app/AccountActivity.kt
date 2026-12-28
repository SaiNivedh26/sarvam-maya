package com.sarvammaya.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.PersistableBundle
import android.text.format.DateUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.SocketException

/** Who is signed in, the number Maya rings, and which build this is. */
class AccountActivity : Activity() {
    private lateinit var name: TextView
    private lateinit var email: TextView
    private lateinit var rings: TextView
    private lateinit var status: TextView
    private lateinit var link: LinearLayout
    private lateinit var practice: LinearLayout
    private var signingIn = false
    private var showing = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        name = label("", 24f, INK, 700, wide = true)
        email = label("", 17f, GREY, 400)
        rings = label("", 17f, INK, 400)
        status = label("", 17f, INK, 400)
        link = column()
        practice = column()
        val current = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val version = label(current, 16f, GREY, 400)
        fun head(text: String) = label(text, 24f, INK, 700, wide = true)
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(titled(R.drawable.scene_maya, DAY_SKY, label("Profile", 28f, DUSK, 700, wide = true)))
                addView(column().apply {
                    setPadding(dp(22), dp(24), dp(22), dp(34))
                    addView(name)
                    addView(email, box(top = 2))
                    addView(status, box(top = 12))
                    addView(headed("How Maya joins", "She rings this number, and your phone merges her into the call. It must be the SIM in this phone. If it isn’t, ask the admin to change it."), box(top = 30))
                    addView(rings, box(top = 6))
                    addView(headed("Practice call", "Someone to practise with. Sarvam’s voice agent rings your phone and plays a person you pick, and Maya joins as in any call.\n\nYou sign in to your own Sarvam account on Sarvam’s page, and the calls use its credits. It can only ring your own number.\n\nSarvam’s sign-in covers everything in your Voice Agents. Maya uses it only to place these calls."), box(top = 30))
                    addView(practice)
                    addView(headed("Cowork", "Talk with Maya about your promises, calendar, mail, files and tasks.\n\nIt uses who you called, short summaries, to-dos and notes. Never recordings, the words you said, or phone numbers.\n\nYou can also use Maya on Cowork’s own website, with a key you make here."), box(top = 30))
                    addView(pill("Open Cowork", BLUE, WHITE, R.drawable.ic_mic) { startActivity(Intent(this@AccountActivity, CoworkActivity::class.java)) }, box(top = 8))
                    addView(link)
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

    // ----- practice calls -----
    private fun showPractice() {
        practice.removeAllViews()
        if (signingIn) return practice.addView(pill("Cancel", WHITE, GREY) { Practice.stopSignIn() }, box(top = 8))
        if (!Account.practice) return practice.addView(pill("Sign in with Sarvam", BLUE, WHITE) { signInToSarvam() }, box(top = 8))
        practice.addView(row().apply {
            background = rounded(WHITE, dp(16).toFloat())
            setPadding(dp(18), dp(8), dp(8), dp(8))
            addView(label("Sarvam", 18f, INK, 600), box(0, weight = 1f))
            addView(label("Connected", 16f, GREEN, 700).apply {
                setCompoundDrawables(icon(R.drawable.ic_check, GREEN, 18), null, null, null)
                compoundDrawablePadding = dp(4)
                gravity = Gravity.CENTER_VERTICAL
            })
            addView(chip("Delete", RED) { forgetSarvam() }.also { it.contentDescription = "Delete the Sarvam sign-in" }, box(WRAP).apply { marginStart = dp(12) })
        }, box(top = 8))
        practice.addView(pill("Call me now", BLUE, WHITE, R.drawable.ic_call) { Practice.choose(this) }, box(top = 8))
    }

    private fun signInToSarvam() {
        signingIn = true
        showPractice()
        Practice.signIn(this) { problem ->
            signingIn = false
            if (!showing) startActivity(Intent(this, AccountActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            if (problem == null) Update.toast(this, "Signed in to Sarvam.") else if (problem !is SocketException) Update.toast(this, (problem as? Refused)?.message ?: "Can’t reach Maya. Try again.")
            Account.refresh(this, ::look)
            showPractice()
        }
    }

    private fun forgetSarvam() {
        AlertDialog.Builder(this).setTitle("Delete the Sarvam sign-in?").setMessage("Maya forgets it now, and practice calls stop until you sign in again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                Cloud.ask(this, Server.request("/sarvam").delete()) { r -> r.fold({ Account.refresh(this, ::look) }) { Update.toast(this, "It is still there. Try again.") } }
            }.show()
    }

    // ----- Cowork -----
    private fun showLink(o: JSONObject) {
        link.removeAllViews()
        val on = o.getBoolean("on")
        val seen = o.optLong("seen")
        if (on) link.addView(label(if (seen == 0L) "A key is made, but nothing has used it yet." else "Cowork’s website last used your key ${DateUtils.getRelativeTimeSpanString(seen, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}.", 17f, GREEN, 600), box(top = 12))
        link.addView(pill(if (on) "Make a new key" else "Use Maya on Cowork’s website", WHITE, BLUE) {
            if (!on) makeKey() else AlertDialog.Builder(this).setMessage("Make a new key? The old one stops working at once.")
                .setNegativeButton("Cancel", null).setPositiveButton("Make it") { _, _ -> makeKey() }.show()
        }, box(top = 14))
        if (on) link.addView(pill("Disconnect", CREAM, RED) {
            Cloud.ask(this, Server.request("/link").delete()) { r -> r.fold({ loadLink() }) { Update.toast(this, "It is still connected. Try again.") } }
        }, box(top = 8))
    }

    private fun loadLink() = Cloud.ask(this, Server.request("/link")) { it.onSuccess(::showLink) }

    private fun makeKey() = Cloud.ask(this, Server.request("/link").post(ByteArray(0).toRequestBody())) { r ->
        r.fold({
            showKey(it.getString("address"), it.getString("key"))
            loadLink()
        }) { Update.toast(this, "Can’t reach Maya. Try again.") }
    }

    private fun showKey(address: String, key: String) {
        fun copy(what: String, text: String) = pill("Copy the $what", WHITE, BLUE) {
            val clip = ClipData.newPlainText("Maya $what", text)
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, what == "key") }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        }
        AlertDialog.Builder(this).setTitle("Add Maya in Cowork").setView(column().apply {
            setPadding(dp(24), dp(12), dp(24), 0)
            addView(label("In Cowork’s connectors, add your own MCP server. Give it this address, and this key as the API key.", 16f, INK, 400))
            addView(copy("address", address), box(top = 12))
            addView(copy("key", key), box(top = 8))
            addView(label("The key is shown only now. Anyone who has it can read your call summaries, so give it to Cowork and nobody else.", 15f, GREY, 400), box(top = 12))
        }).setCancelable(false).setPositiveButton("Done", null).show()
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
        status.text = if (Server.connected) "Maya is ready" else "${Server.status}. Check that this phone is online."
        rings.text = if (Account.phone.isEmpty()) "Maya doesn’t have your phone number yet, so she can’t join your calls. Ask the admin to add it."
        else "She rings ${People.shown(Account.phone)}"
        showPractice()
    }

    override fun onResume() {
        super.onResume()
        showing = true
        Calls.onChange = ::look
        look()
        Server.connect(this)
        if (Account.ready) loadLink()
        Account.refresh(this, ::look)
    }

    override fun onPause() {
        Calls.onChange = {}
        showing = false
        super.onPause()
    }

    override fun onDestroy() {
        if (signingIn) Practice.stopSignIn()
        super.onDestroy()
    }
}
