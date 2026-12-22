package com.example.alarm

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

class AlarmTest {
    private fun time(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun oneShotAlwaysSchedulesInFuture() {
        val alarm = Alarm(hour = 7)
        val now = time("2026-01-12T07:00:00Z")
        assertEquals(now, alarm.nextAfter(now - 1, ZoneId.of("UTC")))
        assertEquals(time("2026-01-13T07:00:00Z"), alarm.nextAfter(now, ZoneId.of("UTC")))
    }

    @Test fun repeatKeepsLocalHourThroughDaylightSavingChange() {
        val alarm = Alarm(hour = 7, days = DayOfWeek.MONDAY.bit)
        val next = alarm.nextAfter(time("2026-03-02T12:00:00Z"), ZoneId.of("America/New_York"))
        assertEquals(time("2026-03-09T11:00:00Z"), next)
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroLiftIsNotAValidAlarm() {
        Alarm(liftCm = 0)
    }
}
