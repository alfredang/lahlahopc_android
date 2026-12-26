package com.tertiaryinfotech.plannerapp.workforce.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The logic behind `planner_list` and `planner_add`. */
object PlannerTools {
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val SPOKEN = DateTimeFormatter.ofPattern("EEE d MMM yyyy 'at' HH:mm", Locale.ENGLISH)
    private val SPOKEN_DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)

    const val MAX_PROJECT_NAME = 80

    class BadInput(message: String) : Exception(message)

    private fun local(millis: Long, zone: ZoneId) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)

    /** Open to-dos and the next `days` of appointments, as compact JSON. */
    fun list(entries: List<PlanEntry>, days: Int, now: Instant, zone: ZoneId): String {
        val span = days.coerceIn(1, 60)
        val until = now.plusSeconds(span * 86_400L).toEpochMilli()
        val todos = entries.filter { !it.isAppointment }.map {
            val o = LinkedHashMap<String, JsonPrimitive>()
            o["title"] = JsonPrimitive(it.title)
            it.dateMillis?.let { d -> o["due"] = JsonPrimitive(STAMP.format(local(d, zone))) }
            it.project?.let { p -> o["project"] = JsonPrimitive(p) }
            JsonObject(o)
        }
        val appointments = entries
            .filter { it.isAppointment && it.dateMillis != null && it.dateMillis >= now.toEpochMilli() - 3_600_000 && it.dateMillis <= until }
            .sortedBy { it.dateMillis }
            .map {
                val o = linkedMapOf(
                    "title" to JsonPrimitive(it.title),
                    "when" to JsonPrimitive(STAMP.format(local(it.dateMillis!!, zone))),
                )
                it.project?.let { p -> o["project"] = JsonPrimitive(p) }
                JsonObject(o)
            }
        return JsonObject(
            linkedMapOf("days" to JsonPrimitive(span), "todos" to JsonArray(todos), "appointments" to JsonArray(appointments)),
        ).toString()
    }

    /** `yyyy-MM-dd` or `yyyy-MM-dd HH:mm`, local time. The boolean says whether a time was given. */
    fun parseDate(text: String): Pair<LocalDateTime, Boolean>? {
        val t = text.trim().replace('T', ' ')
        runCatching { return LocalDateTime.parse(t, STAMP) to true }
        runCatching { return LocalDate.parse(t).atStartOfDay() to false }
        return null
    }

    /**
     * Checks the input and builds the entry plus the confirmation line.
     * `project` is optional. It is matched against `projects` (the existing names) without regard
     * to case; a name no project has yet means a new project, and the line says so.
     */
    fun prepare(
        title: String, kind: String, date: String?, zone: ZoneId,
        project: String? = null, projects: List<String> = emptyList(),
    ): Pair<PlanEntry, String> {
        val name = title.trim()
        if (name.isEmpty()) throw BadInput("A title is needed.")
        val appointment = when (kind.trim().lowercase()) {
            "appointment" -> true
            "task" -> false
            else -> throw BadInput("kind must be \"task\" or \"appointment\".")
        }
        val parsed = date?.takeIf { it.isNotBlank() }?.let {
            parseDate(it) ?: throw BadInput("date must be yyyy-MM-dd or yyyy-MM-dd HH:mm.")
        }
        if (appointment && parsed == null) throw BadInput("An appointment needs a date (yyyy-MM-dd or yyyy-MM-dd HH:mm).")
        // A date without a time: 09:00 for an appointment, the start of the day for a to-do.
        val at = parsed?.let { (dt, hasTime) -> if (!hasTime && appointment) dt.toLocalDate().atTime(LocalTime.of(9, 0)) else dt }
        val millis = at?.atZone(zone)?.toInstant()?.toEpochMilli()
        val line = when {
            appointment -> "Added the appointment \"$name\" on ${SPOKEN.format(at)}."
            at != null && parsed.second -> "Added the to-do \"$name\", due ${SPOKEN.format(at)}."
            at != null -> "Added the to-do \"$name\", due ${SPOKEN_DAY.format(at)}."
            else -> "Added the to-do \"$name\"."
        }
        val wanted = project?.trim()?.take(MAX_PROJECT_NAME)?.takeIf { it.isNotEmpty() }
            ?: return PlanEntry(name, appointment, millis) to line
        val existing = projects.firstOrNull { it.trim().equals(wanted, ignoreCase = true) }
        val projectName = existing ?: wanted
        return PlanEntry(name, appointment, millis, projectName) to
            line + (if (existing != null) " Project: $projectName." else " New project: $projectName.")
    }
}
