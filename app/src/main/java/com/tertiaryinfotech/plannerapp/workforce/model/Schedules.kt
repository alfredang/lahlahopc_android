package com.tertiaryinfotech.plannerapp.workforce.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Five-field cron: "m h dom mon dow". Supports stars, numbers, lists (a,b), ranges (a-b) and steps (star/n, a-b/n).
class Cron private constructor(
    private val minutes: BooleanArray,
    private val hours: BooleanArray,
    private val days: BooleanArray,
    private val months: BooleanArray,
    private val weekdays: BooleanArray, // index 0 = Sunday … 6 = Saturday
    private val domAny: Boolean,
    private val dowAny: Boolean,
) {
    private fun dayMatches(date: LocalDate): Boolean {
        if (!months[date.monthValue]) return false
        val dom = days[date.dayOfMonth]
        val dow = weekdays[date.dayOfWeek.value % 7]
        // Both restricted: either one is enough. Otherwise both must hold (the `*` one always does).
        return if (!domAny && !dowAny) dom || dow else dom && dow
    }

    /** The first matching minute strictly after `after`, or null when there is none in the next 8 years. */
    fun next(after: Instant, zone: ZoneId): Instant? {
        val start = LocalDateTime.ofInstant(after, zone).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
        var date = start.toLocalDate()
        val lastDate = date.plusYears(8)
        var first = true
        while (!date.isAfter(lastDate)) {
            if (dayMatches(date)) {
                val fromHour = if (first) start.hour else 0
                for (h in fromHour..23) {
                    if (!hours[h]) continue
                    val fromMinute = if (first && h == start.hour) start.minute else 0
                    for (m in fromMinute..59) {
                        if (!minutes[m]) continue
                        val at = LocalDateTime.of(date, LocalTime.of(h, m)).atZone(zone).toInstant()
                        if (at.isAfter(after)) return at
                    }
                }
            }
            first = false
            date = date.plusDays(1)
        }
        return null
    }

    companion object {
        fun parse(expression: String): Cron? {
            val f = expression.trim().split(Regex("\\s+"))
            if (f.size != 5) return null
            val minutes = field(f[0], 0, 59) ?: return null
            val hours = field(f[1], 0, 23) ?: return null
            val days = field(f[2], 1, 31) ?: return null
            val months = field(f[3], 1, 12) ?: return null
            val dowRaw = field(f[4], 0, 7) ?: return null
            val weekdays = BooleanArray(7) { dowRaw[it] || (it == 0 && dowRaw[7]) }
            return Cron(minutes, hours, days, months, weekdays, f[2] == "*", f[4] == "*")
        }

        fun isValid(expression: String): Boolean = parse(expression) != null

        private fun field(text: String, min: Int, max: Int): BooleanArray? {
            val out = BooleanArray(max + 1)
            if (text.isEmpty()) return null
            for (part in text.split(",")) {
                val pieces = part.split("/")
                if (pieces.size > 2) return null
                val step = if (pieces.size == 2) number(pieces[1])?.takeIf { it >= 1 } ?: return null else 1
                val range = pieces[0]
                val (from, to) = when {
                    range == "*" -> min to max
                    range.contains("-") -> {
                        val ends = range.split("-")
                        if (ends.size != 2) return null
                        (number(ends[0]) ?: return null) to (number(ends[1]) ?: return null)
                    }
                    else -> {
                        if (pieces.size == 2) return null // "a/n" is not supported
                        val n = number(range) ?: return null
                        n to n
                    }
                }
                if (from < min || to > max || from > to) return null
                var i = from
                while (i <= to) { out[i] = true; i += step }
            }
            return out
        }

        private fun number(text: String): Int? =
            if (text.isNotEmpty() && text.length <= 4 && text.all { it in '0'..'9' }) text.toInt() else null
    }
}

object Schedules {
    const val MIN_INTERVAL = 5
    const val MAX_INTERVAL = 10080

    fun parseTime(text: String): LocalTime? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(text.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
    }

    /** Why this schedule cannot be saved, or null when it is fine. */
    fun problem(s: Schedule): String? = when (s.kind) {
        "interval" -> if (s.everyMinutes in MIN_INTERVAL..MAX_INTERVAL) null
        else "The interval must be between $MIN_INTERVAL and $MAX_INTERVAL minutes."
        "daily" -> if (parseTime(s.time) != null) null else "Enter the time as HH:mm, for example 07:00."
        "weekly" -> when {
            parseTime(s.time) == null -> "Enter the time as HH:mm, for example 09:30."
            s.weekdays.none { it in 1..7 } -> "Pick at least one weekday."
            else -> null
        }
        "cron" -> if (Cron.isValid(s.cron)) null
        else "That is not a valid cron line. Use five fields: minute hour day-of-month month day-of-week."
        else -> "Unknown schedule type."
    }

    /** The first time strictly after `after` (for an interval: never earlier than `after`). */
    fun nextRun(s: Schedule, after: Instant, zone: ZoneId): Instant? = when (s.kind) {
        "interval" -> {
            val every = s.everyMinutes.coerceIn(MIN_INTERVAL, MAX_INTERVAL).toLong()
            val candidate = (parseIso(s.lastRunAt) ?: after).plus(every, ChronoUnit.MINUTES)
            if (candidate.isBefore(after)) after else candidate
        }
        "daily" -> parseTime(s.time)?.let { nextLocal(it, after, zone) { true } }
        "weekly" -> parseTime(s.time)?.let { t ->
            val days = s.weekdays.filter { it in 1..7 }.toSet()
            if (days.isEmpty()) null else nextLocal(t, after, zone) { it.value in days }
        }
        "cron" -> Cron.parse(s.cron)?.next(after, zone)
        else -> null
    }

    private fun nextLocal(time: LocalTime, after: Instant, zone: ZoneId, dayOk: (DayOfWeek) -> Boolean): Instant? {
        var date = LocalDateTime.ofInstant(after, zone).toLocalDate()
        repeat(9) {
            if (dayOk(date.dayOfWeek)) {
                val at = LocalDateTime.of(date, time).atZone(zone).toInstant()
                if (at.isAfter(after)) return at
            }
            date = date.plusDays(1)
        }
        return null
    }

    /**
     * Due when it is enabled, its member is an enabled agent, and the next run counted from the last run
     * (or from when this device first saw the schedule) has arrived. A schedule missed many times while
     * the app was closed is therefore due once.
     */
    fun isDue(s: Schedule, member: Member, firstSeen: Instant, now: Instant, zone: ZoneId): Boolean {
        if (!s.enabled || !member.enabled || !member.isAgent) return false
        val next = nextRun(s, parseIso(s.lastRunAt) ?: firstSeen, zone) ?: return false
        return !next.isAfter(now)
    }

    fun describe(s: Schedule): String = when (s.kind) {
        "interval" -> "Every ${s.everyMinutes} min"
        "daily" -> "Daily at ${s.time}"
        "weekly" -> "Weekly ${s.weekdays.sorted().joinToString(" ") { DAY_NAMES.getOrElse(it - 1) { "?" } }} at ${s.time}"
        "cron" -> "Cron ${s.cron}"
        else -> s.kind
    }

    val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
}
