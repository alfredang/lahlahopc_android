package com.tertiaryinfotech.plannerapp.workforce.engine

import com.tertiaryinfotech.plannerapp.workforce.model.MODE_A2A
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_KANBAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object Prompts {
    const val HUB_WITH_REPORTS = "Work as the hub. Split the work, hand each part to the right direct report with " +
        "delegate_task, then combine their answers into one result. Do small things yourself."
    const val HUB_ALONE = "Do the task you are given and reply with the result. You cannot contact other team members."
    const val KANBAN = "Work happens on the team board. Use board_list to see it. Add cards for follow-up work with " +
        "board_add, and report progress with board_update (comment, or status blocked/review). Reply with the " +
        "result of your own card."
    const val A2A = "You can talk to any team member directly with send_message. Ask the member best placed to " +
        "help, and answer messages you receive. Reply with the final result."
    const val TRIAGE = "Triage this card. Either assign it to the right team member with board_update, or split it " +
        "into smaller cards with board_add and say so in a comment."

    private val DATE = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)

    fun enabledReports(team: Team, member: Member): List<Member> = Org.reports(team, member.id).filter { it.enabled }

    fun collaboration(team: Team, member: Member): String = when (team.mode) {
        MODE_KANBAN -> KANBAN
        MODE_A2A -> A2A
        else -> if (enabledReports(team, member).isNotEmpty()) HUB_WITH_REPORTS else HUB_ALONE
    }

    private fun withRole(m: Member, tagHuman: Boolean): String {
        val name = if (tagHuman && m.isHuman) "${m.name} [human]" else m.name
        return if (m.role.isBlank()) name else "$name (${m.role})"
    }

    /** The system prompt, in the order the shared spec fixes. Empty parts are left out. */
    fun system(team: Team, member: Member, today: LocalDate): String {
        val parts = ArrayList<String>()
        parts += buildString {
            append("You are ").append(member.name)
            if (member.role.isNotBlank()) append(", ").append(member.role)
            if (team.company.name.isNotBlank()) append(" at ").append(team.company.name)
            append(".")
        }
        if (team.company.mission.isNotBlank()) parts += "Company mission: ${team.company.mission}"
        if (member.systemPrompt.isNotBlank()) parts += member.systemPrompt.trim()
        for (id in member.skillIds) {
            val skill = team.skills.firstOrNull { it.id == id } ?: continue
            parts += "## Skill: ${skill.name}\n${skill.instructions}"
        }
        parts += buildString {
            append("## Your team\n")
            val manager = team.member(member.managerId)
            append(if (manager != null) "You report to ${withRole(manager, false)}." else "You are at the top of the org chart.")
            val reports = enabledReports(team, member)
            if (reports.isNotEmpty()) {
                append("\nYour direct reports: ").append(reports.joinToString(", ") { withRole(it, true) })
            }
        }
        parts += collaboration(team, member)
        parts += "Today is ${DATE.format(today)}."
        return parts.joinToString("\n\n")
    }
}
