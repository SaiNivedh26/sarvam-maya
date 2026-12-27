package com.sarvammaya.app

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class WeekTest {
    private val now = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()

    private fun call(number: String, daysAgo: Long, seconds: Long) = PastCall("", number, 2, now - daysAgo * 86_400_000L, seconds)

    @Test
    fun minutesLandOnTheirDay() {
        val week = Week(listOf(call("+915550100001", 0, 120), call("+915550100001", 6, 600), call("+915550100002", 7, 900), call("+915550100002", 1, 0)), now, ZoneOffset.UTC)
        assertEquals(listOf(10, 0, 0, 0, 0, 0, 2), week.minutes)
        assertEquals("Su", week.names.last())
        assertEquals(1, week.people)
        assertEquals(12, week.total)
    }

    @Test
    fun onlyPeopleTalkedToAreMissed() {
        val week = Week(listOf(
            call("+915550100001", 12, 900), call("+915550100001", 20, 900), // used to talk, now quiet
            call("+915550100002", 1, 900), call("+915550100002", 9, 900), // spoke yesterday
            call("+915550100003", 12, 900), // once only
        ), now, ZoneOffset.UTC)
        assertEquals(listOf("+915550100001"), week.quiet.map { it.number })
    }
}
