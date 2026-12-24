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
        assertEquals(DismissalAction(monday, undo = true), alarm.dismissalAction(before, zone))
        assertNull(alarm.dismissalAction(time("2026-03-02T12:00:00Z"), zone))
        val next = time("2026-03-09T11:00:00Z")
        assertEquals(next, alarm.nextAfter(before, zone))
        assertEquals(next, alarm.nextAfter(time("2026-03-01T12:00:00Z"), zone))
        val following = alarm.copy(due = next)
        val opens = time("2026-03-08T11:00:00Z")
        assertNull(following.dismissalAction(opens - 1, zone))
        assertEquals(DismissalAction(monday.plusWeeks(1), undo = false), following.dismissalAction(opens, zone))
    }

    @Test fun dailyAlarmOffersTheFollowingDayAsSoonAsUndoExpires() {
        val zone = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 1, 12)
        val seven = time("2026-01-12T07:00:00Z")
        val skipped = Alarm(days = 127, dismissedOn = today, due = time("2026-01-13T07:00:00Z"))
        val backup = Alarm(hour = 8, days = 127, due = time("2026-01-12T08:00:00Z"))
        assertEquals(DismissalAction(today, undo = true), skipped.dismissalAction(seven - 1, zone))
        assertEquals(DismissalAction(today.plusDays(1), undo = false), skipped.dismissalAction(seven, zone))
        assertEquals(DismissalAction(today, undo = false), backup.dismissalAction(seven, zone))
    }

    @Test fun dismissalWindowOpensAtLocalAlarmTimeAcrossDaylightSavingChanges() {
        val zone = ZoneId.of("America/New_York")
        for (saturday in listOf(LocalDate.of(2026, 3, 7), LocalDate.of(2026, 10, 31))) {
            val opens = saturday.atTime(7, 15).atZone(zone).toInstant().toEpochMilli()
            val weekend = Alarm(hour = 7, minute = 15, days = 96)
            val sunday = weekend.copy(due = weekend.nextAfter(opens, zone))
            val action = DismissalAction(saturday.plusDays(1), undo = false)
            assertNull(sunday.dismissalAction(opens - 1, zone))
            assertEquals(action, sunday.dismissalAction(opens, zone))
            assertEquals(action, sunday.dismissalAction(sunday.due - 1, zone))
            assertNull(sunday.dismissalAction(sunday.due, zone))
            val weekdays = weekend.copy(days = 31)
            val monday = weekdays.copy(due = weekdays.nextAfter(opens, zone))
            assertNull(monday.dismissalAction(sunday.due - 1, zone))
            assertEquals(DismissalAction(saturday.plusDays(2), undo = false), monday.dismissalAction(sunday.due, zone))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun zeroLiftIsNotAValidAlarm() {
        Alarm(liftCm = 0)
    }
}
