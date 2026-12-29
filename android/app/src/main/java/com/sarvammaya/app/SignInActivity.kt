package com.sarvammaya.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope

/** The way in. Anyone can sign in with Google, but only people the admin allows get further. */
class SignInActivity : Activity() {
    private lateinit var title: TextView
    private lateinit var about: TextView
    private lateinit var button: Button
    private lateinit var judge: Button
    private lateinit var form: LinearLayout
    private lateinit var email: EditText
    private lateinit var password: EditText
    private lateinit var go: Button
    private val google by lazy { Identity.getAuthorizationClient(this) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = label("", 34f, INK, 700, wide = true)
        about = label("", 18f, INK, 400)
        button = pill("Sign in with Google", BLUE, WHITE) { ask() }
        judge = pill("Judge sign-in", WHITE, BLUE) {
            asJudge(true)
            email.requestFocus()
        }
        go = pill("Sign in", BLUE, WHITE) { enterAsJudge() }
        form = column().apply {
            email = field("Email", "", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
            // shown as it is typed: it is shared, long, and easy to get wrong on a phone
            password = field("Password", "", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            password.imeOptions = EditorInfo.IME_ACTION_GO
            password.setOnEditorActionListener { _, _, _ -> enterAsJudge(); true }
            addView(go, box(top = 24))
            addView(pill("Back", WHITE, BLUE) { asJudge(false) }, box(top = 10))
            show(false)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            isFillViewport = true
            setBackgroundColor(CREAM)
            addView(column().apply {
                addView(Scene(this@SignInActivity, R.drawable.scene_maya, DAY_SKY))
                addView(column().apply {
                    setPadding(dp(22), dp(28), dp(22), dp(34))
                    addView(title)
                    addView(about, box(top = 8))
                    addView(button, box(top = 24))
                    addView(judge, box(top = 10))
                    addView(form)
                })
            })
        })
        bars(DAY_SKY, true, CREAM, true)
        show(Account.blocked)
    }

    private fun show(blocked: Boolean, why: String = "") {
        title.text = if (blocked) "No access" else "Meet Maya"
        about.text = why.ifEmpty { if (blocked) NO_ACCESS else "She keeps the talk going on your calls, in your own voice. Sign in with the Google account the admin added." }
        button.text = if (blocked) "Use another account" else "Sign in with Google"
        busy(false)
    }

    private fun busy(on: Boolean) = listOf(button, judge, go).forEach { it.enable(!on) }

    private fun asJudge(on: Boolean) {
        form.show(on)
        button.show(!on)
        judge.show(!on)
        title.text = if (on) "Judge sign-in" else "Meet Maya"
        if (on) {
            about.text = "Use the email and password you were given. Your phone gets a space of its own, with example people and calls."
            go.text = "Sign in"
            busy(false)
        } else {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(form.windowToken, 0)
            show(Account.blocked)
        }
    }

    private fun enterAsJudge() {
        val (who, word) = email.text.toString().trim() to password.text.toString().trim()
        if (!go.isEnabled) return
        if (who.isEmpty() || word.isEmpty()) {
            about.text = "Fill in the email and the password."
            return
        }
        busy(true)
        go.text = "Signing in…"
        Account.judge(this, who, word) { problem ->
            if (isDestroyed) return@judge
            if (problem == null) return@judge finish()
            asJudge(true)
            password.requestFocus()
            password.selectAll()
            about.text = (problem as? Refused)?.message ?: "Can’t reach Maya. Check the internet and try again."
        }
    }

    override fun onResume() {
        super.onResume()
        // the admin may have let them back in
        if (Account.blocked) Account.refresh(this) { if (Account.ready) finish() }
    }

    private fun ask() {
        busy(true)
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf("openid", "email", "profile").map(::Scope))
            .setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT).build()
        google.authorize(request).addOnSuccessListener(this) { made ->
            val choose = made.pendingIntent
            if (made.hasResolution() && choose != null) startIntentSenderForResult(choose.intentSender, CHOOSE, null, 0, 0, 0) else enter(made)
        }.addOnFailureListener(this, ::failed)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(asked: Int, result: Int, data: Intent?) {
        if (asked != CHOOSE) return
        try {
            enter(google.getAuthorizationResultFromIntent(data))
        } catch (e: ApiException) {
            failed(e)
        }
    }

    private fun enter(made: AuthorizationResult) {
        val token = made.accessToken ?: return show(false, "Google didn’t confirm this sign-in. Try again.")
        button.text = "Signing in…"
        Account.signIn(this, token) { problem ->
            if (isDestroyed) return@signIn
            when {
                problem == null -> finish()
                problem is Refused && problem.code == 403 -> show(true)
                problem is Refused -> show(false, problem.message.orEmpty())
                else -> show(false, "Can’t reach Maya. Check the internet and try again.")
            }
        }
    }

    private fun failed(e: Exception) {
        val code = (e as? ApiException)?.statusCode
        android.util.Log.w("Maya", "Google sign-in: $code ${e.message}")
        when (code) {
            CommonStatusCodes.CANCELED -> show(Account.blocked)
            CommonStatusCodes.NETWORK_ERROR -> show(false, "Can’t reach Google. Check the internet and try again.")
            else -> show(false, "Google sign-in didn’t work (${code ?: "?"}). Try again, or tell the admin this number.")
        }
    }

    /** There is nothing behind this screen for them. Calls still ring as usual. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (form.visibility == View.VISIBLE) return asJudge(false)
        moveTaskToBack(true)
    }

    companion object {
        private const val CHOOSE = 1
        private const val NO_ACCESS = "You don’t have access to use this app. Contact the admin."
        fun open(activity: Activity) = activity.startActivity(Intent(activity, SignInActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
}
