package com.example.alarm

import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

internal data class PuzzleTiming(
    val nonstop: Int = 60,
    val total: Int = 120,
    val round: Int = 15,
    val gap: Int = 4,
) {
    init {
        require(nonstop in NONSTOP && total in TOTAL && total >= nonstop)
        require(round in ROUND && gap in GAP)
    }

    val nonstopMs get() = nonstop * 1000
    val totalMs get() = total * 1000
    val roundMs get() = round * 1000L
    val gapMs get() = gap * 1000

    fun encode() = JSONObject().put("nonstop", nonstop).put("total", total)
        .put("round", round).put("gap", gap)

    companion object {
        val NONSTOP = 5..600
        val TOTAL = 5..1200
        val ROUND = 5..120
        val GAP = 1..10

        fun decode(json: JSONObject?): PuzzleTiming {
            val defaults = PuzzleTiming()
            if (json == null) return defaults
            fun read(key: String, range: IntRange, fallback: Int) =
                json.optInt(key, fallback).takeIf { it in range } ?: fallback
            val nonstop = read("nonstop", NONSTOP, defaults.nonstop)
            return PuzzleTiming(
                nonstop, maxOf(nonstop, read("total", TOTAL, defaults.total)),
                read("round", ROUND, defaults.round), read("gap", GAP, defaults.gap)
            )
        }
    }
}

internal data class DismissalAction(val date: LocalDate, val undo: Boolean)

internal data class Alarm(
    val id: Int = 0,
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Int = 0,
    val label: String = "",
    val liftCm: Int = DEFAULT_LIFT,
    val sound: String = "",
    val soundName: String = "",
    val volume: Int = 85,
    val vibration: Int = 70,
    val enabled: Boolean = true,
    val due: Long = 0L,
    val liftEnabled: Boolean = false,
    val timing: PuzzleTiming = PuzzleTiming(),
    val dismissedOn: LocalDate? = null,
    val checkEnabled: Boolean = false,
    val checkMinutes: Int = DEFAULT_CHECK_MINUTES,
) {
    init {
        require(hour in 0..23 && minute in 0..59 && days in 0..127)
        require(liftCm in MIN_LIFT..MAX_LIFT && volume in 1..100 && vibration in 0..100)
        require(checkMinutes in CHECK_MINUTES)
    }

    val time: LocalTime get() = LocalTime.of(hour, minute)

    fun repeatsOn(day: DayOfWeek) = days and day.bit != 0

    private fun triggerOn(date: LocalDate, zone: ZoneId) =
        date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    fun dismissalAction(now: Long, zone: ZoneId = ZoneId.systemDefault()): DismissalAction? {
        // After dismissal, due points to a later ring (or zero for a one-time alarm).
        val skipped = dismissedOn?.takeIf { triggerOn(it, zone) > now }
        if (skipped == null && (!enabled || due <= now)) return null
        val date = skipped ?: due.localDate(zone)
        // Use the previous local alarm time, even on 23- or 25-hour days.
        if (now < triggerOn(date.minusDays(1), zone)) return null
        return DismissalAction(date, undo = skipped != null)
    }

    // Resolve each date in local time so DST changes do not shift later alarms.
    fun nextAfter(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val today = now.localDate(zone)
        // Allow a second week if the clock moved back before a dismissed weekly alarm.
        for (offset in 0L..14L) {
            val date = today.plusDays(offset)
            if (date == dismissedOn) continue
            if (days != 0 && !repeatsOn(date.dayOfWeek)) continue
            val trigger = triggerOn(date, zone)
            if (trigger > now) return trigger
        }
        error("No matching day")
    }

    fun encode(): JSONObject = JSONObject()
        .put("id", id).put("hour", hour).put("minute", minute).put("days", days)
        .put("label", label).put("lift", liftCm).put("sound", sound).put("name", soundName)
        .put("volume", volume).put("vibration", vibration).put("enabled", enabled).put("due", due)
        .put("liftEnabled", liftEnabled)
        .put("timing", timing.encode())
        .put("dismissedOn", dismissedOn?.toString())
        .put("checkEnabled", checkEnabled).put("checkMinutes", checkMinutes)

    companion object {
        const val DEFAULT_LIFT = 165
        const val MIN_LIFT = 50
        const val MAX_LIFT = 250
        const val DEFAULT_CHECK_MINUTES = 5
        val CHECK_MINUTES = 1..30

        fun decode(json: JSONObject) = Alarm(
            json.getInt("id"), json.getInt("hour"), json.getInt("minute"), json.getInt("days"),
            json.getString("label"), json.getInt("lift"), json.getString("sound"),
            json.getString("name"), json.getInt("volume"), json.getInt("vibration"),
            json.getBoolean("enabled"), json.getLong("due"),
            json.optBoolean("liftEnabled", true), // Older alarms were configured for lift.
            PuzzleTiming.decode(json.optJSONObject("timing")),
            json.optString("dismissedOn").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) },
            json.optBoolean("checkEnabled", false),
            json.optInt("checkMinutes").takeIf { it in CHECK_MINUTES } ?: DEFAULT_CHECK_MINUTES,
        )
    }
}

internal val DayOfWeek.bit get() = 1 shl (value - 1)

internal fun Long.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(this).atZone(zone).toLocalDate()
