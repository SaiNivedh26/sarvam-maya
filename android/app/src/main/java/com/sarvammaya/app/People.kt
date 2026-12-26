package com.sarvammaya.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

const val MAX_CARDS = 5
val LANGUAGES = listOf("English", "Hindi", "Tamil", "Malayalam", "Other")
val LANGUAGE_CODES = listOf("en-IN", "hi-IN", "ta-IN", "ml-IN", "")

/** Something to ask or tell a person on the next call. */
data class Card(val id: String, val kind: String, val line: String, val about: String, val created: String)

data class Friend(
    val number: String,
    val name: String = "",
    val relationship: String = "",
    val language: String = "",
    val cards: List<Card> = emptyList(),
    val lastCall: Long = 0,
    /** The owner asked not to be shown the note screen for this number. */
    val muted: Boolean = false,
)

/** The last 10 digits, so +91 and 0 forms match. Null for hidden and short numbers. */
fun personKey(number: String?): String? = number.orEmpty().filter { it in '0'..'9' }.takeLast(10).takeIf { it.length == 10 }

/** Cards ticked during a call are done with once it ends. */
fun Friend.afterCall(ticked: Set<String>, endedAt: Long) = copy(cards = cards.filter { it.id !in ticked }, lastCall = endedAt)

fun lastCallText(then: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (then == 0L) return ""
    val day: LocalDate = Instant.ofEpochMilli(then).atZone(zone).toLocalDate()
    val ago = ChronoUnit.DAYS.between(day, Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
    return "last call " + when {
        ago <= 0L -> "today"
        ago == 1L -> "yesterday"
        ago < 7L -> day.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))
        else -> day.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
    }
}

fun readCards(list: JSONArray): List<Card> = List(list.length()) { list.getJSONObject(it) }.map {
    Card(it.getString("id"), it.getString("kind"), it.getString("line"), it.optString("about"), it.optString("created"))
}

fun writeCards(cards: List<Card>) = JSONArray(cards.map {
    JSONObject().put("id", it.id).put("kind", it.kind).put("line", it.line).put("about", it.about).put("created", it.created)
})

/** Everyone the owner keeps notes for. Saved only on this phone. Use from the main thread. */
object People {
    /** Cards ticked off during the current call. */
    val ticked = mutableSetOf<String>()

    private var friends: MutableMap<String, Friend>? = null

    private fun file(context: Context) = File(context.applicationContext.filesDir, "people.json")

    private fun loaded(context: Context): MutableMap<String, Friend> = friends ?: load(file(context)).also { friends = it }

    private fun load(file: File): MutableMap<String, Friend> {
        val found = mutableMapOf<String, Friend>()
        val text = try {
            String(AtomicFile(file).readFully())
        } catch (e: java.io.FileNotFoundException) {
            return found
        }
        try {
            val all = JSONObject(text)
            for (key in all.keys()) {
                val o = all.getJSONObject(key)
                found[key] = Friend(
                    o.getString("number"), o.optString("name"), o.optString("relationship"), o.optString("language"),
                    readCards(o.getJSONArray("cards")), o.optLong("lastCall"), o.optBoolean("muted"),
                )
            }
        } catch (e: org.json.JSONException) {
            // keep the damaged file aside: the next save would overwrite it
            file.copyTo(File(file.path + ".damaged"), overwrite = true)
        }
        return found
    }

    private fun store(context: Context) {
        val all = JSONObject()
        loaded(context).forEach { (key, f) ->
            all.put(key, JSONObject().put("number", f.number).put("name", f.name).put("relationship", f.relationship)
                .put("language", f.language).put("cards", writeCards(f.cards)).put("lastCall", f.lastCall).put("muted", f.muted))
        }
        val target = AtomicFile(file(context))
        val out = target.startWrite()
        try {
            out.write(all.toString().toByteArray())
            target.finishWrite(out)
        } catch (e: java.io.IOException) {
            target.failWrite(out)
            throw e
        }
    }

    fun all(context: Context): List<Friend> = loaded(context).values.sortedByDescending { it.lastCall }

    fun find(context: Context, number: String?): Friend? = personKey(number)?.let { loaded(context)[it] }

    /** The name saved for a number, or the number itself. */
    fun nameOf(context: Context, number: String): String =
        find(context, number)?.name?.ifEmpty { null } ?: android.telephony.PhoneNumberUtils.formatNumber(number, "IN") ?: number

    fun save(context: Context, friend: Friend) {
        loaded(context)[personKey(friend.number) ?: return] = friend
        store(context)
    }

    fun delete(context: Context, number: String) {
        loaded(context).remove(personKey(number))
        store(context)
    }

    fun finishCall(context: Context, number: String, endedAt: Long) {
        find(context, number)?.let { save(context, it.afterCall(ticked, endedAt)) }
        ticked.clear()
    }
}
