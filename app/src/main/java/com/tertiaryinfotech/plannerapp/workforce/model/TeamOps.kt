package com.tertiaryinfotech.plannerapp.workforce.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant

/** Reading and checking a `workforce.json`. A bad file is rejected whole; nothing is changed. */
object TeamFile {
    class Invalid(message: String) : Exception(message)

    fun parse(text: String): Team {
        val root = try {
            Json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            throw Invalid("This file is not valid JSON.")
        } ?: throw Invalid("This file is not a team file.")
        val schema = root.strOrNull("schema")
        if (schema != SCHEMA) {
            throw Invalid("This is not a LahLah team file this app can read (schema \"${schema ?: ""}\", expected \"$SCHEMA\").")
        }
        val team = Team.from(root)
        validate(team)?.let { throw Invalid(it) }
        return team
    }

    /** The first problem found, or null when the team is consistent. */
    fun validate(team: Team): String? {
        if (team.schema != SCHEMA) return "Wrong schema \"${team.schema}\"."
        duplicate(team.members.map { it.id })?.let { return "Two members share the id $it." }
        duplicate(team.connectors.map { it.id })?.let { return "Two connectors share the id $it." }
        duplicate(team.skills.map { it.id })?.let { return "Two skills share the id $it." }
        duplicate(team.cards.map { it.id })?.let { return "Two cards share the id $it." }
        if (team.members.any { it.id.isBlank() }) return "A member has no id."
        val ids = team.members.map { it.id }.toSet()
        for (m in team.members) {
            if (m.managerId != null && m.managerId !in ids) {
                return "${m.name.ifBlank { "A member" }} reports to someone who is not in the file."
            }
        }
        for (m in team.members) {
            val seen = HashSet<String>()
            var cur: Member? = m
            while (cur != null) {
                if (!seen.add(cur.id)) return "The reporting lines form a loop at ${cur.name.ifBlank { cur.id }}."
                cur = team.member(cur.managerId)
            }
        }
        return null
    }

    private fun duplicate(ids: List<String>): String? {
        val seen = HashSet<String>()
        return ids.firstOrNull { !seen.add(it) }
    }
}

/** The org chart: who reports to whom. */
object Org {
    fun reports(team: Team, id: String): List<Member> = team.members.filter { it.managerId == id }

    fun roots(team: Team): List<Member> =
        team.members.filter { it.managerId == null || team.member(it.managerId) == null }

    /** The managers above a member, nearest first. */
    fun chain(team: Team, id: String): List<Member> {
        val out = ArrayList<Member>()
        val seen = hashSetOf(id)
        var cur = team.member(team.member(id)?.managerId)
        while (cur != null && seen.add(cur.id)) {
            out += cur
            cur = team.member(cur.managerId)
        }
        return out
    }

    /** Why `memberId` cannot report to `managerId`, or null when it can. */
    fun managerError(team: Team, memberId: String, managerId: String?): String? {
        if (managerId == null) return null
        val member = team.member(memberId)
        val name = member?.name?.ifBlank { "This member" } ?: "This member"
        if (managerId == memberId) return "$name cannot be their own manager."
        val manager = team.member(managerId) ?: return "That manager is not on the team."
        val above = chain(team, managerId)
        val at = above.indexOfFirst { it.id == memberId }
        if (at >= 0) {
            val through = above.take(at).joinToString(", ") { it.name }
            val via = if (through.isEmpty()) "" else " through $through"
            return "$name cannot report to ${manager.name}: ${manager.name} already reports to $name$via, " +
                "so that would make a loop."
        }
        return null
    }

    fun setManager(team: Team, memberId: String, managerId: String?, now: Instant = Instant.now()): Result<Team> {
        managerError(team, memberId, managerId)?.let { return Result.failure(IllegalArgumentException(it)) }
        return Result.success(
            team.copy(members = team.members.map {
                if (it.id == memberId) it.copy(managerId = managerId, updatedAt = iso(now)) else it
            }),
        )
    }

    /** Adds or replaces a member after checking the reporting line. */
    fun upsert(team: Team, member: Member, now: Instant = Instant.now()): Result<Team> {
        if (member.name.isBlank()) return Result.failure(IllegalArgumentException("Give the member a name."))
        val exists = team.member(member.id) != null
        val probe = if (exists) team else team.copy(members = team.members + member.copy(managerId = null))
        managerError(probe, member.id, member.managerId)?.let { return Result.failure(IllegalArgumentException(it)) }
        val stamped = member.copy(updatedAt = iso(now))
        val members = if (exists) team.members.map { if (it.id == member.id) stamped else it } else team.members + stamped
        return Result.success(team.copy(members = members))
    }

    /** Direct reports move up to the deleted member's manager; cards lose the assignee. */
    fun delete(team: Team, id: String, now: Instant = Instant.now()): Team {
        val gone = team.member(id) ?: return team
        return team.copy(
            coordinatorId = team.coordinatorId.takeIf { it != id },
            members = team.members.filter { it.id != id }.map {
                if (it.managerId == id) it.copy(managerId = gone.managerId, updatedAt = iso(now)) else it
            },
            cards = team.cards.map { if (it.assigneeId == id) it.copy(assigneeId = null, updatedAt = iso(now)) else it },
        )
    }

    fun duplicate(team: Team, id: String, now: Instant = Instant.now()): Team {
        val src = team.member(id) ?: return team
        val copy = src.copy(
            id = newId(), name = "${src.name} copy", updatedAt = iso(now),
            schedules = src.schedules.map { it.copy(id = newId(), lastRunAt = null) },
            webhooks = src.webhooks.map { it.copy(id = newId()) },
        )
        return team.copy(members = team.members + copy)
    }

    /**
     * The coordinator: `coordinatorId` when it names an enabled agent; otherwise the first enabled agent
     * with no manager; otherwise the first enabled agent whose manager is not an agent; otherwise the
     * first enabled agent.
     */
    fun coordinator(team: Team): Member? {
        val agents = team.members.filter { it.isAgent && it.enabled }
        team.member(team.coordinatorId)?.let { if (it.isAgent && it.enabled) return it }
        return agents.firstOrNull { it.managerId == null }
            ?: agents.firstOrNull { team.member(it.managerId)?.isAgent != true }
            ?: agents.firstOrNull()
    }
}

/** The Kanban board. */
object Board {
    /** At most 300 cards: the oldest `done` cards go first, then the oldest of the rest that are not running. */
    fun trim(cards: List<Card>): List<Card> {
        if (cards.size <= MAX_CARDS) return cards
        var over = cards.size - MAX_CARDS
        val drop = HashSet<String>()
        for (c in cards.filter { it.status == "done" }.sortedBy { it.createdAt }) {
            if (over == 0) break
            drop += c.id; over--
        }
        for (c in cards.filter { it.status != "done" && it.status != "running" }.sortedBy { it.createdAt }) {
            if (over == 0) break
            drop += c.id; over--
        }
        return cards.filter { it.id !in drop }
    }

    fun add(team: Team, card: Card): Team = team.copy(cards = trim(team.cards + card))

    fun update(team: Team, id: String, now: Instant, change: (Card) -> Card): Team =
        team.copy(cards = team.cards.map { if (it.id == id) change(it).copy(updatedAt = iso(now)) else it })

    fun comment(card: Card, by: String, text: String, now: Instant): Card =
        card.copy(comments = card.comments + Comment(by, iso(now), text))

    fun who(team: Team, by: String): String = if (by == "admin") "Admin" else team.member(by)?.name ?: "Someone"

    /** The card as the text an agent is given: title, detail and comments. */
    fun text(team: Team, card: Card): String = buildString {
        append("Card ").append(card.id8).append(": ").append(card.title)
        if (card.detail.isNotBlank()) append("\n\n").append(card.detail)
        team.member(card.assigneeId)?.let { append("\n\nAssigned to: ").append(it.name) }
        if (card.comments.isNotEmpty()) {
            append("\n\nComments:")
            card.comments.forEach { append("\n- ").append(who(team, it.by)).append(": ").append(it.text) }
        }
    }
}

object Starter {
    fun team(now: Instant = Instant.now(), base: Team = Team()): Team {
        val at = iso(now)
        val you = Member(kind = KIND_HUMAN, name = "You", role = "Owner", updatedAt = at)
        val atlas = Member(
            name = "Atlas", role = "Coordinator", managerId = you.id, updatedAt = at,
            systemPrompt = "You coordinate the team's work for the owner: split each request into clear parts and " +
                "give each part to the team member best suited to it. Check what comes back, fill any gaps " +
                "yourself, and reply with one clear, complete result.",
        )
        val nova = Member(
            name = "Nova", role = "Researcher", managerId = atlas.id, updatedAt = at,
            systemPrompt = "You research questions for the team and report what you find, key facts first, with " +
                "the reasoning or sources behind them. Say plainly what you could not confirm instead of guessing.",
        )
        val quill = Member(
            name = "Quill", role = "Writer", managerId = atlas.id, updatedAt = at,
            systemPrompt = "You turn notes, research and rough ideas into clear, well-organised writing in plain " +
                "English. Keep the reader's goal in mind, be concise, and ask for missing facts rather than " +
                "inventing them.",
        )
        return base.copy(schema = SCHEMA, coordinatorId = atlas.id, members = listOf(you, atlas, nova, quill))
    }
}
