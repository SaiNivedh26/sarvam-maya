package com.sarvammaya.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PeopleTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun numbersMatchByLastTenDigits() {
        assertEquals("9800000001", personKey("+91 98000 00001"))
        assertEquals("9800000001", personKey("09800000001"))
        assertNull(personKey(null)) // hidden
        assertNull(personKey("Unknown number"))
        assertNull(personKey("121")) // the operator's own service
    }

    @Test
    fun tickedCardsGoWhenTheCallEnds() {
        val cards = listOf("a", "b").map { Card(it, "ask", "How are you?", "", "2026-12-26") }
        val after = Friend("+919800000001", "Amma", cards = cards).afterCall(setOf("a"), 5)
        assertEquals(listOf("b"), after.cards.map { it.id })
        assertEquals(5, after.lastCall)
    }

    @Test
    fun mixesPickTheRecordingLanguage() {
        assertEquals("ta-IN", cloneCode("Tanglish"))
        assertEquals("ml-IN", cloneCode("Manglish"))
        assertEquals("ta-IN", cloneCode("tamil, hindi and english"))
        assertEquals("en-IN", cloneCode("English"))
        assertEquals("", mixFromCode("en-IN"))
        assertEquals("Malayalam", mixFromCode("ml-IN"))
    }

    @Test
    fun lastCallReadsNaturally() {
        val now = at("2026-12-26T09:00")
        assertEquals("", lastCallText(0, now, zone))
        assertEquals("last call today", lastCallText(at("2026-12-26T00:10"), now, zone))
        assertEquals("last call yesterday", lastCallText(at("2026-12-25T23:50"), now, zone))
        assertEquals("last call Sunday", lastCallText(at("2026-12-20T10:00"), now, zone))
        assertEquals("last call 19 Dec", lastCallText(at("2026-12-19T10:00"), now, zone))
    }
}
