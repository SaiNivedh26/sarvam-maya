package com.sarvammaya.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class BooksTest {
    private fun friend(name: String, at: Long) = Friend("+919800000001", name, changed = at)
    private val key = "9800000001"

    @Test
    fun theLaterChangeStandsWhicheverPhoneMadeIt() {
        val old = Book(mapOf(key to friend("Amma", 1)), prefs = mapOf("mix" to Dated("Tanglish", 5)))
        val new = Book(mapOf(key to friend("Amma home", 2)), prefs = mapOf("mix" to Dated("Manglish", 3)))
        for (both in listOf(merge(old, new), merge(new, old))) {
            assertEquals("Amma home", both.people[key]!!.name)
            assertEquals("Tanglish", both.prefs["mix"]!!.value)
        }
    }

    @Test
    fun deletedPeopleStayDeletedUnlessAddedAgain() {
        val had = Book(mapOf(key to friend("Amma", 1)))
        val deleted = Book(gone = mapOf(key to 2))
        assertEquals(emptyMap<String, Friend>(), merge(had, deleted).people)
        assertEquals(emptyMap<String, Friend>(), merge(deleted, had).people)
        val again = merge(merge(had, deleted), Book(mapOf(key to friend("Amma", 3))))
        assertEquals("Amma", again.people[key]!!.name)
        assertEquals(emptyMap<String, Long>(), again.gone)
    }

    @Test
    fun aPhoneFromBeforeAccountsKeepsItsOwnEdits() {
        val phone = Book(mapOf(key to friend("Edited today", 0)))
        assertEquals("Edited today", merge(phone, Book(mapOf(key to friend("From the backup", 0)))).people[key]!!.name)
    }

    @Test
    fun aBookSurvivesTheTrip() {
        val f = Friend("+919800000001", "Amma", "Mother", "Amma", "Tanglish", listOf(Card("a", "ask", "Knee?", "pain", "2026-12-27")),
            listOf(Memory("2026-12-27", "Knee pain", "worried")), 7, true, 9)
        val book = Book(mapOf(key to f), mapOf("9800000002" to 4L), mapOf("mix" to Dated("Tanglish", 5)))
        assertEquals(book, readBook(JSONObject(writeBook(book).toString())))
    }
}
