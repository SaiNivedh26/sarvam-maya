package com.sarvammaya.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Base64
import okhttp3.Request
import org.json.JSONObject
import java.security.SecureRandom
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Account.load(this)
    }
}

/** Who is signed in on this phone. The admin decides who may, and the server checks it on every request. */
object Account {
    private lateinit var app: Context
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences("account", Context.MODE_PRIVATE) }
    private fun saved(key: String) = prefs.getString(key, "").orEmpty()

    fun load(context: Context) {
        app = context.applicationContext
    }

    val token get() = saved("token")
    val name get() = saved("name")
    val email get() = saved("email")

    /** The number Maya rings to join a call. It has to be the SIM in this phone. */
    val phone get() = saved("phone")

    /** The number Maya calls from. */
    val maya get() = saved("maya")

    /** Whether they are signed in to Sarvam, for practice calls. */
    val practice get() = prefs.getBoolean("practice", false)

    /** Signed in once, but the admin has taken the access away. */
    val blocked get() = prefs.getBoolean("blocked", false)
    val ready get() = token.isNotEmpty() && !blocked

    private fun keep(me: JSONObject) = prefs.edit().apply {
        listOf("name", "email", "phone", "maya").forEach { putString(it, me.optString(it)) }
        putBoolean("practice", me.optBoolean("practice"))
        putBoolean("blocked", false)
    }.apply()

    /** Swaps Google's word for who this is for a sign-in of our own, then brings their people and notes to this phone. */
    fun signIn(activity: Activity, google: String, done: (Throwable?) -> Unit) = enter(activity, "/signin", JSONObject().put("access_token", google), done)

    /** The judges share one email and password. The key stays on this phone, and brings it back to its own space. */
    fun judge(activity: Activity, email: String, password: String, done: (Throwable?) -> Unit) {
        val kept = app.getSharedPreferences("judge", Context.MODE_PRIVATE)
        val key = kept.getString("key", null) ?: Base64.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
            .also { kept.edit().putString("key", it).apply() }
        enter(activity, "/signin/judge", JSONObject().put("email", email).put("password", password).put("phone_key", key), done)
    }

    private fun enter(activity: Activity, path: String, body: JSONObject, done: (Throwable?) -> Unit) = thread {
        val result = runCatching {
            body.put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            val me = JSONObject(String(Server.fetch(Request.Builder().url("${BuildConfig.SERVER}$path").post(Cloud.body(body)).build())))
            val token = me.getString("token")
            val book = JSONObject(String(Server.fetch(Request.Builder().url("${BuildConfig.SERVER}/book").header("Authorization", "Bearer $token").build())))
            Triple(me, token, book.optJSONObject("data")?.let(::readBook))
        }
        activity.runOnUiThread {
            result.onSuccess { (me, token, book) ->
                // what is on this phone may be someone else's: from another account, or from before there were any
                val same = saved("owner") == me.getString("email") || (saved("owner").isEmpty() && book != null)
                if (!same) Books.clear(app)
                prefs.edit().putString("owner", me.getString("email")).putString("token", token).apply()
                keep(me)
                if (book != null) Books.take(app, book)
                Books.soon(app)
                Server.connect(app)
            }
            done(result.exceptionOrNull())
        }
    }

    /** Asks the server who this is, since the admin can change the number or the access. */
    fun refresh(activity: Activity, done: () -> Unit = {}) {
        if (token.isEmpty()) return done()
        Cloud.ask(activity, Server.request("/me")) { result ->
            result.onSuccess(::keep)
            done()
        }
    }

    /** The server's no. 403: not allowed any more. 401: this sign-in has ended. */
    fun refused(code: Int) {
        if (token.isEmpty()) return
        when (code) {
            403 -> prefs.edit().putBoolean("blocked", true).apply()
            401 -> prefs.edit().remove("token").putBoolean("blocked", false).apply()
            else -> return
        }
        Server.drop()
    }

    /** Saves what isn't saved yet, then takes everything of theirs off this phone. */
    fun signOut(activity: Activity, done: (Boolean) -> Unit) = Books.sync(app) { safe ->
        if (safe) {
            val bye = Server.request("/signout").post(Cloud.body(JSONObject())).build()
            thread { runCatching { Server.http.newCall(bye).execute().close() } }
            Books.clear(app)
            prefs.edit().clear().apply()
            Server.drop()
        }
        if (!activity.isDestroyed) done(safe)
    }
}
