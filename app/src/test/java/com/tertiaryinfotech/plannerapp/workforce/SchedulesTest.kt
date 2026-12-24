package com.tertiaryinfotech.plannerapp.workforce

import com.tertiaryinfotech.plannerapp.workforce.model.Cron
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Schedule
import com.tertiaryinfotech.plannerapp.workforce.model.Schedules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

/** Spec section 10: schedules, all in the fixed zone Asia/Singapore. */
class SchedulesTest {
    private val sg = ZoneId.of("Asia/Singapore")
    private fun t(text: String): Instant = OffsetDateTime.parse(text).toInstant()

    @Test fun dailyBeforeAndAtTheTime() {
        val s = Schedule(kind = "daily", time = "07:00")
        assertEquals(t("2026-12-24T07:00:00+08:00"), Schedules.nextRun(s, t("2026-12-24T06:59:00+08:00"), sg))
        assertEquals(t("2026-12-25T07:00:00+08:00"), Schedules.nextRun(s, t("2026-12-24T07:00:00+08:00"), sg))
    }

    @Test fun weeklyMondayAndWednesday() {
        val after = t("2026-12-24T10:00:00+08:00")
        assertEquals(DayOfWeek.THURSDAY, after.atZone(sg).dayOfWeek)
        val s = Schedule(kind = "weekly", time = "09:30", weekdays = listOf(1, 3))
        val next = Schedules.nextRun(s, after, sg)
        assertEquals(t("2026-12-28T09:30:00+08:00"), next)
        assertEquals(DayOfWeek.MONDAY, next!!.atZone(sg).dayOfWeek)
    }

    @Test fun cronWorkingHours() {
        val after = t("2026-12-25T17:45:00+08:00")
        assertEquals(DayOfWeek.FRIDAY, after.atZone(sg).dayOfWeek)
        val s = Schedule(kind = "cron", cron = "*/15 9-17 * * 1-5")
        assertEquals(t("2026-12-28T09:00:00+08:00"), Schedules.nextRun(s, after, sg))
        // and inside the window it moves a quarter of an hour
        assertEquals(t("2026-12-25T17:45:00+08:00"), Schedules.nextRun(s, t("2026-12-25T17:30:00+08:00"), sg))
    }

    @Test fun cronDayOfMonthOrDayOfWeek() {
        val s = Schedule(kind = "cron", cron = "0 0 1 * 0")
        val next = Schedules.nextRun(s, t("2026-12-24T00:00:00+08:00"), sg)
        assertEquals(t("2026-12-27T00:00:00+08:00"), next)
        assertEquals(DayOfWeek.SUNDAY, next!!.atZone(sg).dayOfWeek)
        // the day-of-month side matches too: after that Sunday comes Friday 1 January
        assertEquals(t("2027-01-01T00:00:00+08:00"), Schedules.nextRun(s, next, sg))
        // 7 is Sunday as well
        assertEquals(next, Schedules.nextRun(Schedule(kind = "cron", cron = "0 0 1 * 7"), t("2026-12-24T00:00:00+08:00"), sg))
    }

    @Test fun invalidCronIsRejected() {
        assertFalse(Cron.isValid("61 * * * *"))
        assertFalse(Cron.isValid("* * *"))
        assertNotNull(Schedules.problem(Schedule(kind = "cron", cron = "61 * * * *")))
        assertNotNull(Schedules.problem(Schedule(kind = "cron", cron = "* * *")))
        assertNull(Schedules.nextRun(Schedule(kind = "cron", cron = "61 * * * *"), t("2026-12-24T00:00:00+08:00"), sg))
        assertFalse(Cron.isValid("* * * * MON"))
        assertFalse(Cron.isValid("? * * * *"))
        assertFalse(Cron.isValid("5-1 * * * *"))
        assertFalse(Cron.isValid("*/0 * * * *"))
        assertTrue(Cron.isValid("0,30 8-18/2 1,15 * 1-5"))
        assertNull(Schedules.problem(Schedule(kind = "cron", cron = "*/15 9-17 * * 1-5")))
    }

    @Test fun intervalCountsFromTheLastRun() {
        val s = Schedule(kind = "interval", everyMinutes = 60, lastRunAt = "2026-12-24T01:00:00Z")
        assertEquals(Instant.parse("2026-12-24T02:00:00Z"), Schedules.nextRun(s, Instant.parse("2026-12-24T01:10:00Z"), sg))
        // never earlier than `after`
        assertEquals(Instant.parse("2026-12-24T05:00:00Z"), Schedules.nextRun(s, Instant.parse("2026-12-24T05:00:00Z"), sg))
        // no last run: counted from `after`
        val fresh = Schedule(kind = "interval", everyMinutes = 30)
        assertEquals(Instant.parse("2026-12-24T01:40:00Z"), Schedules.nextRun(fresh, Instant.parse("2026-12-24T01:10:00Z"), sg))
    }

    @Test fun dueOnceAfterManyMissedRuns() {
        val agent = Member(name = "Atlas")
        val firstSeen = t("2026-12-20T08:00:00+08:00")
        val now = t("2026-12-24T12:00:00+08:00")
        val s = Schedule(kind = "daily", time = "07:00")
        assertTrue(Schedules.isDue(s, agent, firstSeen, now, sg))
        // firing sets lastRunAt = now, after which it is not due again until the next 07:00
        val fired = s.copy(lastRunAt = "2026-12-24T04:00:00Z")
        assertFalse(Schedules.isDue(fired, agent, firstSeen, now, sg))
        assertTrue(Schedules.isDue(fired, agent, firstSeen, t("2026-12-25T07:00:00+08:00"), sg))
        // not due when switched off, when the member is off, or when the member is a human
        assertFalse(Schedules.isDue(s.copy(enabled = false), agent, firstSeen, now, sg))
        assertFalse(Schedules.isDue(s, agent.copy(enabled = false), firstSeen, now, sg))
        assertFalse(Schedules.isDue(s, agent.copy(kind = "human"), firstSeen, now, sg))
        // a schedule seen only a minute ago is not due yet
        assertFalse(Schedules.isDue(s, agent, t("2026-12-24T11:59:00+08:00"), now, sg))
    }
}
