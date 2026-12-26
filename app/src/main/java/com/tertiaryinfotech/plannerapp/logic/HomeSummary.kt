package com.tertiaryinfotech.plannerapp.logic

import com.tertiaryinfotech.plannerapp.data.PlannerItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The "Key reminders" card on the Workforce home. Worked out on the phone from the planner;
 * no model is called.
 */
object KeyReminders {
    const val MAX_LINES = 5
    const val EMPTY = "Nothing urgent. You are up to date."
    private const val DAYS_AHEAD = 7L

    /**
     * At most [MAX_LINES] lines, in this order:
     * 1. one line for everything overdue (a date in the past, not done, not archived);
     * 2. today's remaining appointments, each with its time;
     * 3. the next dated items in the coming seven days.
     */
    fun lines(items: List<PlannerItem>, nowMillis: Long, zone: ZoneId, locale: Locale = Locale.getDefault()): List<String> {
        val open = items.filter { !it.isDone && !it.isArchived && it.date != null }.sortedBy { it.date }
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val endOfToday = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val horizon = nowMillis + DAYS_AHEAD * 86_400_000L
        val time = DateTimeFormatter.ofPattern("h:mm a", locale)
        val day = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", locale)
        fun at(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone)

        val out = ArrayList<String>()
        val overdue = open.filter { it.date!! < nowMillis }
        if (overdue.isNotEmpty()) out += overdueLine(overdue.map { it.title })

        val upcoming = open.filter { it.date!! >= nowMillis && it.date <= horizon }
        val todays = upcoming.filter { it.isAppointment && it.date!! < endOfToday }
        todays.forEach { out += "Today, ${time.format(at(it.date!!))}: ${it.title}" }
        upcoming.filter { it !in todays }.forEach {
            val whenText = if (it.date!! < endOfToday) "Today, ${time.format(at(it.date))}" else day.format(at(it.date))
            out += "$whenText: ${it.title}"
        }
        return out.take(MAX_LINES)
    }

    /** "1 overdue: A", "2 overdue: A and B", "3 overdue: A, B and 1 more". */
    fun overdueLine(titles: List<String>): String = when (titles.size) {
        1 -> "1 overdue: ${titles[0]}"
        2 -> "2 overdue: ${titles[0]} and ${titles[1]}"
        else -> "${titles.size} overdue: ${titles[0]}, ${titles[1]} and ${titles.size - 2} more"
    }
}

/** The "Key opportunities" card: a normal run of the coordinator, found again by its marker. */
object OpportunityScan {
    const val MARKER = "Opportunity scan:"
    const val TASK = "Opportunity scan: look at my to-dos, appointments, projects and the team's recent work, " +
        "then list up to five business opportunities I should act on this week. " +
        "One line each, most valuable first, each with the next step."
    const val EMPTY = "No opportunities yet. Ask your team to scan for them."
    const val SHOWN_LINES = 6

    fun isScan(task: String): Boolean = task.startsWith(MARKER)

    /** The first lines of an answer, without blank ones. */
    fun preview(answer: String): String =
        answer.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() }.take(SHOWN_LINES).joinToString("\n")
}

/** What a project row shows under its name. */
object ProjectSummary {
    fun pendingTasks(items: List<PlannerItem>, projectId: String): Int =
        items.count { it.projectId == projectId && it.isPendingTask }

    /** The earliest date still to come among the project's open items. */
    fun nextDate(items: List<PlannerItem>, projectId: String, nowMillis: Long): Long? =
        items.filter { it.projectId == projectId && !it.isDone && !it.isArchived }.mapNotNull { it.date }.filter { it >= nowMillis }.minOrNull()

    fun pendingText(count: Int): String = when (count) {
        0 -> "No pending tasks"
        1 -> "1 pending task"
        else -> "$count pending tasks"
    }
}
