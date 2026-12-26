package com.tertiaryinfotech.plannerapp.logic

import com.tertiaryinfotech.plannerapp.data.PlannerItem
import com.tertiaryinfotech.plannerapp.data.PlannerKind
import com.tertiaryinfotech.plannerapp.workforce.engine.PlannerTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class HomeSummaryTest {
    private val zone = ZoneId.of("Asia/Singapore")

    /** Thursday 24 December 2026, 09:30 in Singapore. */
    private val now = Instant.parse("2026-12-24T01:30:00Z").toEpochMilli()
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun todo(title: String, date: Long? = null, done: Boolean = false, archived: Boolean = false, project: String? = null) =
        PlannerItem(title = title, kindRaw = PlannerKind.TASK.raw, date = date, isDone = done, isArchived = archived, projectId = project)

    private fun appointment(title: String, date: Long, project: String? = null) =
        PlannerItem(title = title, kindRaw = PlannerKind.APPOINTMENT.raw, date = date, projectId = project)

    private fun lines(vararg items: PlannerItem) = KeyReminders.lines(items.toList(), now, zone, Locale.ENGLISH)

    @Test fun nothingDatedMeansNoReminders() {
        assertEquals(emptyList<String>(), lines())
        assertEquals(emptyList<String>(), lines(todo("Buy milk"), todo("Old", now - day, done = true, archived = true)))
        assertEquals("Nothing urgent. You are up to date.", KeyReminders.EMPTY)
    }

    @Test fun theOverdueLineNamesTwoAndCountsTheRest() {
        assertEquals(listOf("1 overdue: A"), lines(todo("A", now - hour)))
        assertEquals(listOf("2 overdue: A and B"), lines(todo("B", now - hour), appointment("A", now - day)))
        assertEquals(
            listOf("3 overdue: A, B and 1 more"),
            lines(todo("C", now - hour), todo("A", now - 3 * day), appointment("B", now - day)),
        )
        assertEquals("5 overdue: A, B and 3 more", KeyReminders.overdueLine(listOf("A", "B", "C", "D", "E")))
    }

    @Test fun doneArchivedAndUndatedItemsAreNeverOverdue() {
        assertEquals(
            listOf("1 overdue: Late"),
            lines(todo("Late", now - hour), todo("Done", now - hour, done = true, archived = true), todo("Archived", now - hour, archived = true), todo("No date")),
        )
    }

    @Test fun overdueThenTodaysAppointmentsThenTheComingWeek() {
        assertEquals(
            listOf(
                "1 overdue: File the return",
                "Today, 2:00 PM: Client call",
                "Today, 6:00 PM: Send the quote",
                "Fri, Dec 25, 10:00 AM: Lunch with Sam",
                "Wed, Dec 30, 9:00 AM: Renew the licence",
            ),
            lines(
                appointment("Lunch with Sam", Instant.parse("2026-12-25T02:00:00Z").toEpochMilli()),
                todo("Renew the licence", Instant.parse("2026-12-30T01:00:00Z").toEpochMilli()),
                todo("Send the quote", Instant.parse("2026-12-24T10:00:00Z").toEpochMilli()),
                appointment("Client call", Instant.parse("2026-12-24T06:00:00Z").toEpochMilli()),
                todo("File the return", now - 2 * day),
                todo("No date"),
            ),
        )
    }

    @Test fun itemsPastSevenDaysAreLeftOutAndTheListStopsAtFive() {
        assertEquals(emptyList<String>(), lines(appointment("Far away", now + 7 * day + 1)))
        assertEquals(listOf("Thu, Dec 31, 9:30 AM: Just inside"), lines(appointment("Just inside", now + 7 * day)))
        val many = (1..8).map { appointment("Meeting $it", now + it * hour) }.toTypedArray()
        val shown = lines(todo("Late", now - hour), *many)
        assertEquals(KeyReminders.MAX_LINES, shown.size)
        assertEquals("1 overdue: Late", shown.first())
        assertEquals("Today, 1:30 PM: Meeting 4", shown.last())
    }

    @Test fun theScanIsFoundByItsMarkerAndShowsSixLines() {
        assertTrue(OpportunityScan.TASK.startsWith(OpportunityScan.MARKER))
        assertEquals(
            "Opportunity scan: look at my to-dos, appointments, projects and the team's recent work, then list up to five business " +
                "opportunities I should act on this week. One line each, most valuable first, each with the next step.",
            OpportunityScan.TASK,
        )
        assertTrue(OpportunityScan.isScan(OpportunityScan.TASK))
        assertFalse(OpportunityScan.isScan("Find opportunities. Opportunity scan: later"))
        assertEquals("1\n2\n3\n4\n5\n6", OpportunityScan.preview("1\n\n2  \n3\n \n4\n5\n6\n7\n8"))
        assertEquals("", OpportunityScan.preview("  \n"))
        assertEquals("No opportunities yet. Ask your team to scan for them.", OpportunityScan.EMPTY)
    }

    @Test fun aProjectRowCountsPendingToDosAndFindsTheNextDate() {
        val items = listOf(
            todo("A", project = "p1"),
            todo("B", now + 2 * day, project = "p1"),
            todo("Done", now + hour, done = true, archived = true, project = "p1"),
            appointment("Call", now + day, project = "p1"),
            appointment("Past", now - day, project = "p1"),
            todo("Other", now + hour, project = "p2"),
            todo("Loose", now + hour),
        )
        assertEquals(2, ProjectSummary.pendingTasks(items, "p1"))
        assertEquals(now + day, ProjectSummary.nextDate(items, "p1", now))
        assertEquals(1, ProjectSummary.pendingTasks(items, "p2"))
        assertEquals(0, ProjectSummary.pendingTasks(items, "p3"))
        assertNull(ProjectSummary.nextDate(items, "p3", now))
        assertEquals(3, items.count { it.isPendingTask && it.projectId != null })
        assertEquals("No pending tasks", ProjectSummary.pendingText(0))
        assertEquals("1 pending task", ProjectSummary.pendingText(1))
        assertEquals("4 pending tasks", ProjectSummary.pendingText(4))
    }

    @Test fun plannerAddMatchesAProjectWithoutRegardToCase() {
        val names = listOf("Acme launch", "Investor day")
        val (known, knownLine) = PlannerTools.prepare("Book the venue", "task", null, zone, "  ACME Launch ", names)
        assertEquals("Acme launch", known.project)
        assertEquals("Added the to-do \"Book the venue\". Project: Acme launch.", knownLine)

        val (fresh, freshLine) = PlannerTools.prepare("Kick-off", "appointment", "2026-12-25 13:00", zone, "Website", names)
        assertEquals("Website", fresh.project)
        assertEquals("Added the appointment \"Kick-off\" on Fri 25 Dec 2026 at 13:00. New project: Website.", freshLine)

        val (none, noneLine) = PlannerTools.prepare("Call the bank", "task", null, zone, "   ", names)
        assertNull(none.project)
        assertEquals("Added the to-do \"Call the bank\".", noneLine)
        // Without the new argument the result is what it was before projects existed.
        assertEquals(PlannerTools.prepare("Call the bank", "task", null, zone), none to noneLine)

        val (long, _) = PlannerTools.prepare("X", "task", null, zone, "p".repeat(200), names)
        assertEquals(PlannerTools.MAX_PROJECT_NAME, long.project!!.length)
    }
}
