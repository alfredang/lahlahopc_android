package com.tertiaryinfotech.plannerapp.workforce

import com.tertiaryinfotech.plannerapp.workforce.engine.TeamStore
import com.tertiaryinfotech.plannerapp.workforce.model.Board
import com.tertiaryinfotech.plannerapp.workforce.model.Card
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Starter
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.TeamFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Spec section 10: org chart rules and team file import/export. */
class TeamFileTest {
    private val a = Member(id = "a0000000-0000-4000-8000-000000000001", name = "A")
    private val b = Member(id = "b0000000-0000-4000-8000-000000000002", name = "B", managerId = a.id)
    private val c = Member(id = "c0000000-0000-4000-8000-000000000003", name = "C", managerId = b.id)
    private val team = Team(members = listOf(a, b, c))

    @Test fun managerCycleIsRejectedWithAReason() {
        // B's chain already leads to A, so A cannot report to B …
        val direct = Org.setManager(team, a.id, b.id)
        assertTrue(direct.isFailure)
        assertTrue(direct.exceptionOrNull()!!.message!!.contains("loop"))
        // … nor to C, whose chain reaches A through B
        val indirect = Org.setManager(team, a.id, c.id)
        assertTrue(indirect.isFailure)
        assertTrue(indirect.exceptionOrNull()!!.message!!.contains("through B"))
        // nor to itself
        assertTrue(Org.setManager(team, a.id, a.id).isFailure)
        assertTrue(Org.upsert(team, a.copy(managerId = c.id)).isFailure)
        // a harmless change goes through
        val ok = Org.setManager(team, c.id, a.id)
        assertTrue(ok.isSuccess)
        assertEquals(a.id, ok.getOrThrow().member(c.id)!!.managerId)
    }

    @Test fun deletingAMiddleManagerReparentsItsReports() {
        val withCard = team.copy(
            coordinatorId = b.id,
            cards = listOf(Card(title = "x", assigneeId = b.id), Card(title = "y", assigneeId = c.id)),
        )
        val after = Org.delete(withCard, b.id)
        assertNull(after.member(b.id))
        assertEquals(a.id, after.member(c.id)!!.managerId)
        assertNull(after.cards[0].assigneeId)
        assertEquals(c.id, after.cards[1].assigneeId)
        assertNull(after.coordinatorId)
        // deleting the top makes its reports roots
        assertNull(Org.delete(team, a.id).member(b.id)!!.managerId)
    }

    private fun file(members: String, schema: String = "lahlah.workforce/1", extra: String = "") =
        """{"schema":"$schema","company":{"name":"Acme","mission":""},"mode":"hub","coordinatorId":null,
           "reviewBeforeDone":true,"members":[$members],"connectors":[],"skills":[],"cards":[]$extra}"""

    private fun member(id: String, manager: String?, more: String = "") =
        """{"id":"$id","kind":"agent","name":"M$id","role":"","managerId":${manager?.let { "\"$it\"" } ?: "null"},
           "enabled":true,"systemPrompt":"","model":{"provider":"anthropic","model":"claude-opus-5-6","effort":""},
           "runner":"api","connectorIds":[],"builtinTools":["planner","board"],"skillIds":[],"schedules":[],
           "webhooks":[],"contact":"","updatedAt":"2026-12-24T09:30:00Z"$more}"""

    /** What the app does on import: parse and check first, replace only when the file is good. */
    private fun import(store: TeamStore, text: String): String? = try {
        val parsed = TeamFile.parse(text)
        store.replace(parsed)
        null
    } catch (e: TeamFile.Invalid) {
        e.message
    }

    @Test fun badFilesAreRejectedAndChangeNothing() {
        val before = Starter.team()
        val store = TeamStore(before)
        val cycle = file(member("1", "2") + "," + member("2", "3") + "," + member("3", "1"))
        val duplicate = file(member("1", null) + "," + member("1", null))
        val wrongSchema = file(member("1", null), schema = "lahlah.workforce/2")
        val missingManager = file(member("1", "9"))
        for (bad in listOf(cycle, duplicate, wrongSchema, missingManager, "not json", "[1,2]", "{}")) {
            assertNotNull("should be rejected: ${bad.take(60)}", import(store, bad))
            assertTrue(store.team === before)
        }
        assertTrue(import(store, cycle)!!.contains("loop"))
        assertTrue(import(store, duplicate)!!.contains("share the id"))
        assertTrue(import(store, wrongSchema)!!.contains("schema"))
        // and a good file does replace the team
        assertNull(import(store, file(member("1", null) + "," + member("2", "1"))))
        assertEquals(2, store.team.members.size)
        assertEquals("Acme", store.team.company.name)
    }

    @Test fun unknownFieldsSurviveImportAndExport() {
        val text = file(
            member("1", null, ""","futureMemberField":{"nested":[1,2,3]}"""),
            extra = ""","futureTopLevel":"keep me","futureObject":{"a":true}""",
        )
        val team = TeamFile.parse(text)
        // edit something so the export really goes through the model
        val edited = Org.upsert(team, team.members[0].copy(role = "Lead")).getOrThrow()
        val out = Json.parseToJsonElement(edited.toFileText()).jsonObject
        assertEquals(JsonPrimitive("keep me"), out["futureTopLevel"])
        assertEquals(Json.parseToJsonElement("""{"a":true}"""), out["futureObject"])
        val member = out["members"]!!.jsonArray[0].jsonObject
        assertEquals(Json.parseToJsonElement("""{"nested":[1,2,3]}"""), member["futureMemberField"])
        assertEquals(JsonPrimitive("Lead"), member["role"])
        // and the exported file imports again unchanged
        assertEquals(edited, TeamFile.parse(edited.toFileText()))
    }

    @Test fun exportHasEverySpecFieldAndNoSecrets() {
        val out = Json.parseToJsonElement(Starter.team().toFileText()) as JsonObject
        assertEquals(
            setOf("schema", "company", "mode", "coordinatorId", "reviewBeforeDone", "members", "connectors", "skills", "cards"),
            out.keys,
        )
        val m = out["members"]!!.jsonArray[1].jsonObject
        assertEquals(
            setOf(
                "id", "kind", "name", "role", "managerId", "enabled", "systemPrompt", "model", "runner", "connectorIds",
                "builtinTools", "skillIds", "schedules", "webhooks", "contact", "updatedAt",
            ),
            m.keys,
        )
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$").matches((m["id"] as JsonPrimitive).content))
        assertTrue(Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$").matches((m["updatedAt"] as JsonPrimitive).content))
    }

    @Test fun starterTeamShape() {
        val t = Starter.team()
        assertNull(TeamFile.validate(t))
        val (you, atlas, nova, quill) = t.members
        assertEquals(listOf("You", "Atlas", "Nova", "Quill"), t.members.map { it.name })
        assertEquals(listOf("Owner", "Coordinator", "Researcher", "Writer"), t.members.map { it.role })
        assertTrue(you.isHuman && you.managerId == null)
        assertEquals(you.id, atlas.managerId)
        assertEquals(atlas.id, nova.managerId)
        assertEquals(atlas.id, quill.managerId)
        assertEquals(atlas.id, t.coordinatorId)
        assertEquals(atlas.id, Org.coordinator(t)!!.id)
        for (agent in listOf(atlas, nova, quill)) {
            assertEquals("anthropic", agent.model.provider)
            assertEquals("claude-opus-5-6", agent.model.model)
            assertEquals(listOf("planner", "board"), agent.builtinTools)
            assertTrue(agent.systemPrompt.isNotBlank())
        }
    }

    @Test fun boardKeepsAtMost300CardsDroppingOldestDoneFirst() {
        fun stamp(i: Int) = "2026-01-01T00:%02d:%02dZ".format(i / 60, i % 60)
        val done = (0 until 10).map { Card(title = "done$it", status = "done", createdAt = stamp(it)) }
        val open = (10 until 300).map { Card(title = "open$it", status = "todo", createdAt = stamp(it)) }
        var t = Team(cards = done + open)
        try {
            t = Board.add(t, Card(title = "new1", createdAt = stamp(400)))
            t = Board.add(t, Card(title = "new2", createdAt = stamp(401)))
        } catch (e: Exception) {
            fail(e.message)
        }
        assertEquals(300, t.cards.size)
        assertTrue(t.cards.none { it.title == "done0" || it.title == "done1" })
        assertTrue(t.cards.any { it.title == "done2" })
        assertTrue(t.cards.any { it.title == "new2" })
    }

    // Spec section 1, "Coordinator": with no coordinatorId, a team led by a person resolves to the first
    // enabled agent whose manager is not an agent.
    @Test fun starterTeamWithoutACoordinatorIdStillResolvesToAtlas() {
        val starter = Starter.team()
        assertEquals("Atlas", Org.coordinator(starter)!!.name)
        val unset = starter.copy(coordinatorId = null)
        assertEquals("Atlas", Org.coordinator(unset)!!.name)
        // a coordinatorId that is not an enabled agent is ignored
        val you = unset.members.first { it.isHuman }
        assertEquals("Atlas", Org.coordinator(unset.copy(coordinatorId = you.id))!!.name)
        // an agent with no manager comes before one that reports to a person
        val solo = Member(name = "Solo")
        assertEquals("Solo", Org.coordinator(unset.copy(members = unset.members + solo))!!.name)
        // with Atlas disabled, the next enabled agent in member order
        val noAtlas = unset.copy(members = unset.members.map { if (it.name == "Atlas") it.copy(enabled = false) else it })
        assertEquals("Nova", Org.coordinator(noAtlas)!!.name)
        assertNull(Org.coordinator(Team(members = listOf(you))))
    }
}
