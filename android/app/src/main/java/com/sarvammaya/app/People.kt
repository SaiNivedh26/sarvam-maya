package com.sarvammaya.app

import android.content.Context
import android.telephony.PhoneNumberUtils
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
const val MAX_MEMORIES = 20

/** How someone seemed, with the colour of its dot. The names match the server's. */
val FEELINGS = linkedMapOf(
    "happy" to 0xFFF2A900.toInt(), "excited" to 0xFFFF6B35.toInt(), "calm" to 0xFF4FA3E0.toInt(),
    "loving" to 0xFFE0559A.toInt(), "lonely" to 0xFF7A5CC2.toInt(), "tired" to 0xFF8A8D9C.toInt(),
    "worried" to 0xFF2E8B7A.toInt(), "sad" to 0xFF3C4FB0.toInt(), "upset" to 0xFFC43C2E.toInt(),
)

/** Something to ask or tell a person on the next call. */
data class Card(val id: String, val kind: String, val line: String, val about: String, val created: String)

/** What one call was about and how they seemed. */
data class Memory(val date: String, val summary: String, val feeling: String)

data class Friend(
    val number: String,
    val name: String = "",
    val relationship: String = "",
    /** What the owner says to their face: thatha, acha, sir. Often not the name they are saved under. */
    val calls: String = "",
    /** How the owner talks with them. Empty means the owner's usual mix. */
    val mix: String = "",
    val cards: List<Card> = emptyList(),
    val memories: List<Memory> = emptyList(),
    val lastCall: Long = 0,
    /** The owner asked not to be shown the note screen for this number. */
    val muted: Boolean = false,
    /** When any of this last changed, so two phones can agree. */
    val changed: Long = 0,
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

fun readMemory(o: JSONObject) = Memory(o.getString("date"), o.getString("summary"), o.optString("feeling"))

fun writeMemories(memories: List<Memory>) = JSONArray(memories.map {
    JSONObject().put("date", it.date).put("summary", it.summary).put("feeling", it.feeling)
})

fun readFriend(o: JSONObject) = Friend(
    o.getString("number"), o.optString("name"), o.optString("relationship"), o.optString("calls"),
    o.optString("mix").ifEmpty { mixFromCode(o.optString("language")) },
    readCards(o.getJSONArray("cards")),
    o.optJSONArray("memories")?.let { m -> List(m.length()) { readMemory(m.getJSONObject(it)) } }.orEmpty(),
    o.optLong("lastCall"), o.optBoolean("muted"), o.optLong("changed"),
)

fun writeFriend(f: Friend): JSONObject = JSONObject().put("number", f.number).put("name", f.name).put("relationship", f.relationship)
    .put("calls", f.calls).put("mix", f.mix).put("cards", writeCards(f.cards)).put("memories", writeMemories(f.memories))
    .put("lastCall", f.lastCall).put("muted", f.muted).put("changed", f.changed)

/** Everyone the owner keeps notes for. On this phone and in their own store. Use from the main thread. */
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
            for (key in all.keys()) found[key] = readFriend(all.getJSONObject(key))
        } catch (e: org.json.JSONException) {
            // keep the damaged file aside: the next save would overwrite it
            file.copyTo(File(file.path + ".damaged"), overwrite = true)
        }
        return found
    }

    private fun store(context: Context) {
        val all = JSONObject()
        loaded(context).forEach { (key, f) -> all.put(key, writeFriend(f)) }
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

    fun shown(number: String): String = PhoneNumberUtils.formatNumber(number, "IN") ?: number

    /** The name saved for a number, or the number itself. */
    fun nameOf(context: Context, number: String): String =
        Practice.person(context, number)?.let { "${it.name} (practice)" } ?: find(context, number)?.name?.ifEmpty { null } ?: PhoneBook.nameOf(context, number) ?: shown(number)

    fun save(context: Context, friend: Friend) {
        loaded(context)[personKey(friend.number) ?: return] = friend.copy(changed = System.currentTimeMillis())
        store(context)
        Books.soon(context)
    }

    fun delete(context: Context, number: String) {
        val key = personKey(number) ?: return
        loaded(context).remove(key)
        store(context)
        saveGone(context, gone(context) + (key to System.currentTimeMillis())) // or another phone would bring them back
        Books.soon(context)
    }

    fun map(context: Context): Map<String, Friend> = loaded(context).toMap()

    private fun lost(context: Context) = context.getSharedPreferences("gone", Context.MODE_PRIVATE)

    fun gone(context: Context): Map<String, Long> = lost(context).all.mapValues { it.value as Long }

    private fun saveGone(context: Context, gone: Map<String, Long>) =
        lost(context).edit().clear().apply { gone.forEach { (key, at) -> putLong(key, at) } }.apply()

    fun replace(context: Context, people: Map<String, Friend>, gone: Map<String, Long>) {
        friends = people.toMutableMap()
        store(context)
        saveGone(context, gone)
    }

    fun finishCall(context: Context, number: String, endedAt: Long) {
        find(context, number)?.let { save(context, it.afterCall(ticked, endedAt)) }
        ticked.clear()
    }
}
