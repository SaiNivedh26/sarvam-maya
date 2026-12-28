package com.sarvammaya.app

import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Sarvam's voice agent rings this phone and plays someone the owner knows, so Maya can be tried without troubling them. */
object Practice {
    private const val LASTS = 10 * 60_000L // time to ring, and five minutes of talk
    private const val RINGS = 2 * 60_000L
    private const val SIGN_IN = 5 * 60_000
    private var number = ""
    private var who = ""
    private var until = 0L
    private var asked = 0L
    private var door: ServerSocket? = null

    /**
     * Who [from] is playing, if a practice call was asked for just now. Sarvam doesn't always ring from the same number,
     * so the first call from a number nobody here knows is taken to be it.
     */
    fun person(context: Context, from: String?): Friend? {
        val now = System.currentTimeMillis()
        val key = personKey(from)
        if (now > until || key == null) return null
        if (key != personKey(number)) {
            if (now > asked + RINGS || Calls.isMaya(from!!) || People.find(context, from) != null || PhoneBook.nameOf(context, from) != null) return null
            number = from
            asked = 0 // only the first
        }
        return People.find(context, who)
    }

    /**
     * Opens Sarvam's own sign-in page, which hands its answer back to this phone. Only the page this asked for has the
     * right state, and the answer is no use without what the server kept.
     */
    fun signIn(activity: Activity, done: (Throwable?) -> Unit) = thread {
        val result = runCatching {
            door?.close()
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { listening ->
                door = listening
                listening.soTimeout = SIGN_IN
                val page = post("/sarvam/signin", JSONObject().put("port", listening.localPort))
                activity.runOnUiThread { if (!activity.openPage(page.getString("url"))) listening.close() }
                val code = wait(listening, page.getString("state"))
                post("/sarvam/back", JSONObject().put("code", code).put("state", page.getString("state")))
            }
        }
        activity.runOnUiThread { if (!activity.isDestroyed) done(result.exceptionOrNull()) }
    }

    fun stopSignIn() = runCatching { door?.close() }

    private fun post(path: String, body: JSONObject) = JSONObject(String(Server.fetch(Server.request(path).post(Cloud.body(body)).build())))

    private fun wait(listening: ServerSocket, state: String): String {
        val end = System.currentTimeMillis() + SIGN_IN
        while (System.currentTimeMillis() < end) listening.accept().use { visitor ->
            visitor.soTimeout = 5000
            val line = runCatching { visitor.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
            val page = Uri.parse("http://127.0.0.1" + line.split(' ').getOrElse(1) { "/" })
            val ours = page.path == "/back" && page.getQueryParameter("state") == state
            val words = if (ours) "Going back to Maya." else "Nothing here."
            val html = "<!doctype html><meta name=viewport content='width=device-width'><body style='background:#fff4dc;font:20px sans-serif;padding:40px'>$words"
            runCatching {
                visitor.getOutputStream().write("HTTP/1.1 ${if (ours) 200 else 404} OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.toByteArray().size}\r\nConnection: close\r\n\r\n$html".toByteArray())
            }
            if (ours) return page.getQueryParameter("code") ?: throw Refused(400, "You didn’t finish signing in to Sarvam.")
        }
        throw Refused(408, "The sign-in took too long. Try again.")
    }

    /** Asks who should call. */
    fun choose(activity: Activity) {
        val people = People.all(activity).filter { !it.muted && it.name.isNotEmpty() }
        if (people.isEmpty()) {
            Update.toast(activity, "Add someone from your phone first.")
            return activity.startActivity(Intent(activity, PhoneActivity::class.java))
        }
        AlertDialog.Builder(activity).setTitle("Who should call you?")
            .setItems(people.map { it.name }.toTypedArray()) { _, i -> start(activity, people[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    fun start(activity: Activity, friend: Friend) {
        if (!activity.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_DIALER)) {
            return Update.toast(activity, "Make Maya your phone app first, on the home screen.")
        }
        if (Calls.all().isNotEmpty()) return Update.toast(activity, "Finish this call first.")
        Update.toast(activity, "Calling you as ${friend.name}…")
        // from here on, since it can ring before the server has answered
        who = friend.number
        number = ""
        asked = System.currentTimeMillis()
        until = asked + LASTS
        val body = JSONObject().put("who", personKey(friend.number)).put("mix", Server.profile(activity, "mix"))
        Cloud.ask(activity, Server.request("/practice").post(Cloud.body(body)), slow = true) { result ->
            result.fold({
                if (number.isEmpty()) number = it.getString("number")
                Update.toast(activity, "Your phone will ring. Pick up, and Maya joins.")
            }) {
                until = 0
                Update.toast(activity, (it as? Refused)?.message ?: "Can’t reach Maya. Try again.")
                Account.refresh(activity)
            }
        }
    }
}
