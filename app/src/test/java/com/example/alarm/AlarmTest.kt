package com.example.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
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

    @Test fun dismissingTheOnlyRepeatDaySkipsOneLocalDateAcrossDaylightSaving() {
        val zone = ZoneId.of("America/New_York")
        val monday = LocalDate.of(2026, 3, 2)
        val alarm = Alarm(hour = 7, days = DayOfWeek.MONDAY.bit, dismissedOn = monday)
        val before = time("2026-03-02T11:59:59Z")
        assertEquals(TodayAction.Undo, alarm.todayAction(before, zone))
        assertNull(alarm.todayAction(time("2026-03-02T12:00:00Z"), zone))
        val next = time("2026-03-09T11:00:00Z")
        assertEquals(next, alarm.nextAfter(before, zone))
        assertEquals(next, alarm.nextAfter(time("2026-03-01T12:00:00Z"), zone))
        assertEquals(TodayAction.Dismiss, alarm.copy(due = next).todayAction(next - 1, zone))
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroLiftIsNotAValidAlarm() {
        Alarm(liftCm = 0)
    }
}
