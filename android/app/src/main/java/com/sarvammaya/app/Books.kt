package com.sarvammaya.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import kotlin.concurrent.thread

/** A setting and when it was last changed. */
data class Dated(val value: String, val at: Long)

/** What follows the owner to another phone: their people and notes, their usual mix, and their answers from setup. */
data class Book(val people: Map<String, Friend> = emptyMap(), val gone: Map<String, Long> = emptyMap(), val prefs: Map<String, Dated> = emptyMap())

/** Both phones' changes together. For anything changed on both, the later change stands, and [mine] in a tie. */
fun merge(mine: Book, other: Book): Book {
    fun <T> latest(a: Map<String, T>, b: Map<String, T>, at: (T) -> Long) =
        (a.keys + b.keys).associateWith { k -> listOfNotNull(a[k], b[k]).maxBy(at) } // the first of equals
    val gone = latest(mine.gone, other.gone) { it }
    val people = latest(mine.people, other.people) { it.changed }.filter { (k, f) -> f.changed > (gone[k] ?: -1) }
    return Book(people, gone.filterKeys { it !in people }, latest(mine.prefs, other.prefs) { it.at })
}

private fun <T> JSONObject?.map(read: (JSONObject, String) -> T): Map<String, T> = this?.keys()?.asSequence()?.associateWith { read(this, it) }.orEmpty()

fun readBook(o: JSONObject) = Book(
    o.optJSONObject("people").map { all, k -> readFriend(all.getJSONObject(k)) },
    o.optJSONObject("gone").map { all, k -> all.getLong(k) },
    o.optJSONObject("prefs").map { all, k -> all.getJSONObject(k).let { Dated(it.getString("v"), it.getLong("at")) } },
)

fun writeBook(b: Book): JSONObject = JSONObject()
    .put("people", JSONObject(b.people.mapValues { writeFriend(it.value) }))
    .put("gone", JSONObject(b.gone))
    .put("prefs", JSONObject(b.prefs.mapValues { JSONObject().put("v", it.value.value).put("at", it.value.at) }))

/** Keeps this phone and the owner's private store the same. Use from the main thread. */
object Books {
    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    private fun mine(context: Context) = Book(People.map(context), People.gone(context), Server.settings(context))

    /** Bring in what another phone changed. */
    fun take(context: Context, other: Book) {
        val now = mine(context)
        val both = merge(now, other)
        if (both == now) return
        People.replace(context, both.people, both.gone)
        Server.replaceSettings(context, both.prefs)
    }

    fun clear(context: Context) {
        pending?.let(main::removeCallbacks)
        People.replace(context, emptyMap(), emptyMap())
        Server.replaceSettings(context, emptyMap())
        SetupActivity.forget(context)
    }

    /** After a change, once the owner has stopped changing things for a moment. */
    fun soon(context: Context) {
        val app = context.applicationContext
        pending?.let(main::removeCallbacks)
        pending = Runnable { sync(app) {} }.also { main.postDelayed(it, 1500) }
    }

    /** [done] gets whether everything here is now in the store. */
    fun sync(context: Context, done: (Boolean) -> Unit) {
        if (!Account.ready) return done(false)
        val owner = Account.email
        val before = mine(context)
        thread {
            val result = runCatching { exchange(before) }
            main.post {
                val both = result.getOrNull()
                if (both != null && Account.email == owner) take(context, both)
                done(both != null)
            }
        }
    }

    private fun exchange(before: Book): Book {
        repeat(4) {
            val reply = JSONObject(String(Server.fetch(Server.request("/book").build())))
            val there = reply.optJSONObject("data")?.let(::readBook)
            val both = merge(before, there ?: Book())
            if (both == there) return both
            try {
                Server.fetch(Server.request("/book").put(Cloud.body(JSONObject().put("version", reply.getInt("version")).put("data", writeBook(both)))).build())
                return both
            } catch (e: Refused) {
                if (e.code != 409) throw e // another phone saved in between, so start from what it saved
            }
        }
        error("The store is busy")
    }
}
