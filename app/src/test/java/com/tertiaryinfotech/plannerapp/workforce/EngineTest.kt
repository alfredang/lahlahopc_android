package com.tertiaryinfotech.plannerapp.workforce

import com.tertiaryinfotech.plannerapp.workforce.engine.Dispatcher
import com.tertiaryinfotech.plannerapp.workforce.engine.Engine
import com.tertiaryinfotech.plannerapp.workforce.engine.PlanEntry
import com.tertiaryinfotech.plannerapp.workforce.engine.Prompts
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.model.Card
import com.tertiaryinfotech.plannerapp.workforce.model.Company
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_A2A
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_KANBAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Schedule
import com.tertiaryinfotech.plannerapp.workforce.model.Skill
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.Webhook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** Spec section 10, "Engine, against a fake provider": the provider is a local stub that scripts model answers. */
class EngineTest {
    private lateinit var server: MockWebServer
    private val atlas = agent("Atlas", "Coordinator")
    private val nova = agent("Nova", "Researcher", atlas.id)
    private val quill = agent("Quill", "Writer", atlas.id)
    private val hub = Team(company = Company("Acme", "Ship things"), coordinatorId = atlas.id, members = listOf(atlas, nova, quill))

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    // (a) a hub run where the coordinator calls delegate_task to a report and then answers
    @Test fun hubRunDelegatesToAReportAndAnswers() = runBlocking {
        val h = Harness(server, hub)
        server.enqueue(OpenAiScript.toolCall("delegate_task", """{"to":"nova","task":"Find three facts about otters"}"""))
        server.enqueue(OpenAiScript.text("Otters hold hands. Otters use tools. Otters have pockets."))
        server.enqueue(OpenAiScript.text("Summary: otters are clever."))

        val run = h.engine.run(atlas.id, "Tell me about otters", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertEquals("Summary: otters are clever.", run.output)
        assertEquals(3, server.requestCount)

        val first = server.takeRequest()
        assertEquals("/v1/chat/completions", first.path)
        assertEquals("Bearer $TEST_KEY", first.getHeader("Authorization"))
        val body = first.json()
        assertEquals("test-model", body.text("model"))
        for (banned in listOf("temperature", "max_tokens", "tool_choice")) assertFalse(body.containsKey(banned))
        assertEquals("system", body.messages()[0].text("role"))
        assertTrue(body.messages()[0].text("content").contains(Prompts.HUB_WITH_REPORTS))
        assertEquals("Tell me about otters", body.messages()[1].text("content"))
        assertTrue("delegate_task" in body.toolNames())
        assertFalse("send_message" in body.toolNames())

        // the report ran with the delegated task and has no delegate tool of its own
        val second = server.takeRequest().json()
        assertTrue(second.messages()[0].text("content").startsWith("You are Nova, Researcher at Acme."))
        assertTrue(second.messages()[0].text("content").contains(Prompts.HUB_ALONE))
        assertEquals("Find three facts about otters", second.messages()[1].text("content"))
        assertFalse("delegate_task" in second.toolNames())

        // the coordinator got the report's answer back as the tool result
        val third = server.takeRequest().json().messages()
        assertEquals("tool", third[3].text("role"))
        assertEquals("call_1", third[3].text("tool_call_id"))
        assertEquals("Otters hold hands. Otters use tools. Otters have pockets.", third[3].text("content"))

        // run records: the child is nested under the top-level run, which shows the hand-off as a step
        val child = h.runs.children(run.id).single()
        assertEquals(nova.id, child.memberId)
        assertEquals("delegate", child.origin)
        assertEquals(RunRecord.SUCCEEDED, child.status)
        assertEquals(RunRecord.STEP_HANDOFF, run.steps.single().kind)
        assertTrue(run.steps.single().detail.contains("Otters hold hands"))
    }

    // (b) the same call to an unknown name gets the "No member called" result and the run still succeeds
    @Test fun delegatingToAnUnknownNameReturnsNoMemberCalled() = runBlocking {
        val h = Harness(server, hub)
        server.enqueue(OpenAiScript.toolCall("delegate_task", """{"to":"Zed","task":"x"}"""))
        server.enqueue(OpenAiScript.text("I did it myself."))

        val run = h.engine.run(atlas.id, "Do something", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertEquals("I did it myself.", run.output)
        assertEquals(2, server.requestCount)
        server.takeRequest()
        val tool = server.takeRequest().json().messages().last()
        assertEquals("No member called \"Zed\". You can reach: Nova, Quill.", tool.text("content"))
        assertTrue(h.runs.children(run.id).isEmpty())
    }

    // (c) a 13th model call is never made
    @Test fun aThirteenthModelCallIsNeverMade() = runBlocking {
        val h = Harness(server, hub)
        repeat(20) { server.enqueue(OpenAiScript.toolCall("board_list", "{}", id = "call_$it")) }

        val run = h.engine.run(nova.id, "Loop forever", "task")

        assertEquals(12, server.requestCount)
        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertEquals(Engine.STOPPED, run.output)
        assertEquals(11, run.steps.size)
    }

    @Test fun theStepLimitKeepsTheLastText() = runBlocking {
        val h = Harness(server, hub)
        val withText = OpenAiScript.toolCallMessage("board_list", "{}").let {
            OpenAiScript.message(kotlinx.serialization.json.JsonObject(it + ("content" to JsonPrimitive("Still looking"))))
        }
        repeat(12) { server.enqueue(withText) }
        val run = h.engine.run(nova.id, "Loop", "task")
        assertEquals("Still looking\n\n(stopped after 12 steps)", run.output)
        assertEquals(12, server.requestCount)
    }

    // (d) board_update to done is refused when reviewBeforeDone is true
    @Test fun boardUpdateToDoneIsRefusedWhenAHumanReviews() = runBlocking {
        val card = Card(title = "Write the post", status = "running", assigneeId = quill.id, createdAt = "2026-12-24T01:00:00Z")
        val h = Harness(server, hub.copy(reviewBeforeDone = true, cards = listOf(card)))
        server.enqueue(OpenAiScript.toolCall("board_update", """{"card":"${card.id8}","status":"done"}"""))
        server.enqueue(OpenAiScript.toolCall("board_update", """{"card":"${card.id}","status":"review","comment":"Ready"}""", id = "call_2"))
        server.enqueue(OpenAiScript.text("Sent for review."))

        val run = h.engine.run(quill.id, "Finish the card", "card")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        server.takeRequest()
        val refused = server.takeRequest().json().messages().last().text("content")
        assertEquals(Engine.DONE_REFUSED, refused)
        assertTrue(refused.contains("human approves"))
        val after = h.teams.team.cards.single()
        assertEquals("review", after.status)
        assertEquals("Ready", after.comments.single().text)
        assertEquals(quill.id, after.comments.single().by)

        // with reviewBeforeDone off the agent may close the card
        val h2 = Harness(server, hub.copy(reviewBeforeDone = false, cards = listOf(card)))
        server.enqueue(OpenAiScript.toolCall("board_update", """{"card":"${card.id8}","status":"done"}"""))
        server.enqueue(OpenAiScript.text("Closed."))
        h2.engine.run(quill.id, "Finish the card", "card")
        assertEquals("done", h2.teams.team.cards.single().status)
    }

    // (e) the dispatcher moves a todo card to running then review
    @Test fun dispatcherMovesATodoCardToRunningThenReview() = runBlocking {
        val card = Card(title = "Research otters", detail = "Three facts", status = "todo", assigneeId = nova.id, createdAt = "2026-12-24T01:00:00Z")
        val h = Harness(server, hub.copy(mode = MODE_KANBAN, cards = listOf(card)))
        val seenDuringRun = ArrayList<String>()
        val seenRunningOn = ArrayList<String>()
        val requests = ArrayList<RecordedRequest>()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                h.teams.team.cards.single().let { seenDuringRun += it.status; seenRunningOn += it.runningOn }
                return OpenAiScript.text("Fact one. Fact two. Fact three.")
            }
        }
        val dispatcher = Dispatcher(h.engine, CoroutineScope(SupervisorJob() + Dispatchers.Default))

        dispatcher.tickBoard().joinAll()

        assertEquals(listOf("running"), seenDuringRun)
        assertEquals(listOf("Test device"), seenRunningOn)
        val after = h.teams.team.cards.single()
        assertEquals("review", after.status)
        assertEquals("Fact one. Fact two. Fact three.", after.result)
        assertEquals("", after.runningOn)
        val body = requests.single().json()
        assertTrue(body.messages()[0].text("content").contains(Prompts.KANBAN))
        assertTrue(body.messages()[1].text("content").contains("Research otters"))
        assertTrue(body.messages()[1].text("content").contains("Three facts"))
        assertTrue(body.toolNames().containsAll(listOf("board_list", "board_add", "board_update")))
        assertEquals("card", h.runs.runs.single().origin)

        // nothing is left to do on the next pass
        assertTrue(dispatcher.tickBoard().isEmpty())
    }

    @Test fun dispatcherFinishesAsDoneWithoutReviewAndBlocksOnFailure() = runBlocking {
        val ok = Card(title = "A", status = "todo", assigneeId = nova.id, createdAt = "2026-12-24T01:00:00Z")
        val h = Harness(server, hub.copy(mode = MODE_KANBAN, reviewBeforeDone = false, cards = listOf(ok)))
        server.enqueue(OpenAiScript.text("done it"))
        val d = Dispatcher(h.engine, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        d.tickBoard().joinAll()
        assertEquals("done", h.teams.team.cards.single().status)

        val bad = Card(title = "B", status = "todo", assigneeId = quill.id, createdAt = "2026-12-24T01:00:00Z")
        val h2 = Harness(server, hub.copy(mode = MODE_KANBAN, cards = listOf(bad)))
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"message":"overloaded"}}"""))
        Dispatcher(h2.engine, CoroutineScope(SupervisorJob() + Dispatchers.Default)).tickBoard().joinAll()
        val after = h2.teams.team.cards.single()
        assertEquals("blocked", after.status)
        assertEquals("OpenAI 500: overloaded", after.comments.single().text)
    }

    @Test fun dispatcherTriagesStaleAndHumanCards() = runBlocking {
        val you = Member(kind = "human", name = "You", role = "Owner")
        val stale = Card(title = "Stale", status = "running", assigneeId = nova.id, createdAt = "2026-12-24T00:00:00Z", updatedAt = "2026-12-24T00:50:00Z")
        val human = Card(title = "For a human", status = "todo", assigneeId = you.id, createdAt = "2026-12-24T00:10:00Z")
        val triage = Card(title = "Sort me", status = "triage", createdAt = "2026-12-24T00:20:00Z")
        val h = Harness(server, hub.copy(mode = MODE_KANBAN, members = hub.members + you, cards = listOf(stale, human, triage)))
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val user = request.json().messages()[1].text("content")
                return when {
                    user.startsWith(Prompts.TRIAGE) && request.json().messages().size == 2 ->
                        OpenAiScript.toolCall("board_update", """{"card":"${triage.id8}","assignee":"Quill"}""")
                    else -> OpenAiScript.text("ok")
                }
            }
        }
        val d = Dispatcher(h.engine, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        d.tickBoard().joinAll()

        val cards = h.teams.team.cards.associateBy { it.title }
        // over 30 minutes in "running": queued again with the comment, then picked up in the same pass
        assertEquals(Dispatcher.TIMED_OUT, cards["Stale"]!!.comments.first().text)
        assertEquals("review", cards["Stale"]!!.status)
        // a human's card waits for the human
        assertEquals("todo", cards["For a human"]!!.status)
        // the coordinator assigned the triage card, so it moved to todo
        assertEquals(quill.id, cards["Sort me"]!!.assigneeId)
        assertEquals("todo", cards["Sort me"]!!.status)

        // a triage card nobody takes ends up blocked for a human
        val h2 = Harness(server, hub.copy(mode = MODE_KANBAN, cards = listOf(triage)))
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest) = OpenAiScript.text("Not sure.")
        }
        Dispatcher(h2.engine, CoroutineScope(SupervisorJob() + Dispatchers.Default)).tickBoard().joinAll()
        val left = h2.teams.team.cards.single()
        assertEquals("blocked", left.status)
        assertEquals(Dispatcher.NEEDS_HUMAN, left.comments.single().text)
    }

    // (f) a provider 401 fails the run with the Settings hint and no key in the message
    @Test fun provider401FailsWithTheSettingsHintAndNoKey() = runBlocking {
        val h = Harness(server, hub)
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided: $TEST_KEY.","type":"invalid_request_error"}}"""),
        )

        val run = h.engine.run(nova.id, "Hello", "task")

        assertEquals(RunRecord.FAILED, run.status)
        assertEquals("OpenAI 401: Incorrect API key provided: [key]. Check the API key in Settings ▸ Model providers.", run.error)
        assertFalse(run.error.contains(TEST_KEY))
        assertFalse(com.tertiaryinfotech.plannerapp.workforce.store_free.dump(h.runs.runs).contains(TEST_KEY))
        assertEquals(1, server.requestCount)
    }

    @Test fun noKeyFailsBeforeAnyRequestAndNoConsentMakesNoCalls() = runBlocking {
        val noKey = Harness(server, hub, withKey = false)
        val run = noKey.engine.run(nova.id, "Hello", "task")
        assertEquals(RunRecord.FAILED, run.status)
        assertEquals("Add a OpenAI API key in Settings ▸ Model providers.", run.error)
        val claude = agent("Sol", provider = "anthropic", model = "claude-opus-5-6")
        val run2 = Harness(server, Team(members = listOf(claude)), withKey = false).engine.run(claude.id, "Hello", "task")
        assertEquals("Add a Claude API key in Settings ▸ Model providers.", run2.error)

        val noConsent = Harness(server, hub, consent = false)
        val run3 = noConsent.engine.run(nova.id, "Hello", "task")
        assertEquals(RunRecord.FAILED, run3.status)
        assertEquals(Engine.NO_CONSENT, run3.error)
        assertTrue(Dispatcher(noConsent.engine, CoroutineScope(Dispatchers.Default)).tickBoard().isEmpty())
        assertEquals(0, server.requestCount)
    }

    // (g) an OpenAI-format assistant message with reasoning_content is sent back unchanged
    @Test fun assistantMessageWithReasoningContentIsSentBackUnchanged() = runBlocking {
        val h = Harness(server, hub)
        val received = OpenAiScript.toolCallMessage(
            "board_list", """{"status":"todo"}""",
            extra = mapOf(
                "reasoning_content" to JsonPrimitive("Let me look at the board first."),
                "some_future_field" to Json.parseToJsonElement("""{"x":[1,2]}"""),
            ),
        )
        server.enqueue(OpenAiScript.message(received))
        server.enqueue(OpenAiScript.text("Nothing to do."))

        val run = h.engine.run(nova.id, "Check the board", "task")

        assertEquals("Nothing to do.", run.output)
        server.takeRequest()
        val messages = server.takeRequest().json().messages()
        assertEquals(4, messages.size)
        assertEquals(received, messages[2])
        assertEquals("Let me look at the board first.", messages[2].text("reasoning_content"))
        assertEquals("tool", messages[3].text("role"))
        assertEquals("[]", messages[3].text("content"))
    }

    @Test fun a400AboutReasoningContentIsRetriedOnceWithoutIt() = runBlocking {
        val h = Harness(server, hub)
        server.enqueue(OpenAiScript.toolCall("board_list", "{}", extra = mapOf("reasoning_content" to JsonPrimitive("hmm"))))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown parameter: reasoning_content"}}"""))
        server.enqueue(OpenAiScript.text("Fine."))

        val run = h.engine.run(nova.id, "Check", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertEquals("Fine.", run.output)
        assertEquals(3, server.requestCount)
        server.takeRequest()
        assertTrue(server.takeRequest().json().messages()[2].containsKey("reasoning_content"))
        assertFalse(server.takeRequest().json().messages()[2].containsKey("reasoning_content"))
    }

    @Test fun badToolArgumentsComeBackAsTheToolResult() = runBlocking {
        val h = Harness(server, hub)
        server.enqueue(OpenAiScript.toolCall("board_add", "{not json"))
        server.enqueue(OpenAiScript.toolCall("no_such_tool", "{}", id = "call_2"))
        server.enqueue(OpenAiScript.text("Gave up."))
        val run = h.engine.run(nova.id, "Add a card", "task")
        assertEquals(RunRecord.SUCCEEDED, run.status)
        server.takeRequest()
        assertTrue(server.takeRequest().json().messages().last().text("content").startsWith("The tool arguments were not valid JSON"))
        assertEquals("There is no tool called \"no_such_tool\".", server.takeRequest().json().messages().last().text("content"))
        assertTrue(h.teams.team.cards.isEmpty())
    }

    @Test fun a2aMessagesAnyMemberAndHumansGetACard() = runBlocking {
        val you = Member(kind = "human", name = "You", role = "Owner")
        val h = Harness(server, hub.copy(mode = MODE_A2A, members = hub.members + you))
        server.enqueue(OpenAiScript.toolCall("send_message", """{"to":"QUILL","message":"Draft a line"}"""))
        server.enqueue(OpenAiScript.text("A line."))
        server.enqueue(OpenAiScript.toolCall("send_message", """{"to":"You","message":"Please approve the line\nIt is short."}""", id = "call_2"))
        server.enqueue(OpenAiScript.toolCall("send_message", """{"to":"Nova","message":"me"}""", id = "call_3"))
        server.enqueue(OpenAiScript.text("Waiting for approval."))

        val run = h.engine.run(nova.id, "Get a line approved", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        val first = server.takeRequest().json()
        assertTrue("send_message" in first.toolNames())
        assertFalse("delegate_task" in first.toolNames())
        assertTrue(first.messages()[0].text("content").contains(Prompts.A2A))
        assertEquals("message", h.runs.children(run.id).single().origin)
        val card = h.teams.team.cards.single()
        assertEquals("todo", card.status)
        assertEquals(you.id, card.assigneeId)
        assertEquals(nova.id, card.createdBy)
        assertEquals("Please approve the line", card.title)
        server.takeRequest(); server.takeRequest()
        assertEquals(
            "Asked You. They will answer on the board (card ${card.id8}).",
            server.takeRequest().json().messages().last().text("content"),
        )
        // a member never calls itself
        assertEquals(
            "No member called \"Nova\". You can reach: Atlas, Quill, You.",
            server.takeRequest().json().messages().last().text("content"),
        )
    }

    @Test fun handOffsStopAtDepthThree() = runBlocking {
        // a chain A → B → C → D → E in A2A: the run at depth 3 may not hand off again
        val names = listOf("A", "B", "C", "D", "E")
        val members = names.map { agent(it) }
        val h = Harness(server, Team(mode = MODE_A2A, members = members))
        for (i in 0..3) server.enqueue(OpenAiScript.toolCall("send_message", """{"to":"${names[i + 1]}","message":"go"}"""))
        repeat(4) { server.enqueue(OpenAiScript.text("done")) }

        val run = h.engine.run(members[0].id, "start", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertEquals(4, h.runs.runs.size) // A, B, C, D ran; E never did
        assertTrue(h.runs.runs.none { it.memberId == members[4].id })
        val all = (1..8).map { server.takeRequest().json().messages() }
        assertTrue(all.any { m -> m.last().text("role") == "tool" && m.last().text("content") == Engine.TOO_MANY_HANDOFFS })
    }

    @Test fun systemPromptFollowsTheSpecOrder() {
        val you = Member(kind = "human", name = "You", role = "Owner")
        val skill = Skill(name = "House style", instructions = "Write in plain English.")
        val lead = atlas.copy(managerId = you.id, systemPrompt = "Coordinate the work.", skillIds = listOf(skill.id))
        val helper = Member(kind = "human", name = "Sam", role = "", managerId = lead.id)
        val off = agent("Off", managerId = lead.id).copy(enabled = false)
        val team = Team(company = Company("Acme", "Ship things"), members = listOf(you, lead, nova, helper, off), skills = listOf(skill))
        assertEquals(
            listOf(
                "You are Atlas, Coordinator at Acme.",
                "Company mission: Ship things",
                "Coordinate the work.",
                "## Skill: House style\nWrite in plain English.",
                "## Your team\nYou report to You (Owner).\nYour direct reports: Nova (Researcher), Sam [human]",
                Prompts.HUB_WITH_REPORTS,
                "Today is Thursday 24 December 2026.",
            ).joinToString("\n\n"),
            Prompts.system(team, lead, LocalDate.of(2026, 12, 24)),
        )
        val bare = Team(members = listOf(Member(name = "Solo")))
        assertEquals(
            "You are Solo.\n\n## Your team\nYou are at the top of the org chart.\n\n${Prompts.HUB_ALONE}\n\nToday is Thursday 24 December 2026.",
            Prompts.system(bare, bare.members[0], LocalDate.of(2026, 12, 24)),
        )
    }

    @Test fun plannerToolsReadAndWriteThePlanner() = runBlocking {
        val h = Harness(server, hub)
        h.planner.items += PlanEntry("Buy milk", false, null)
        server.enqueue(OpenAiScript.toolCall("planner_list", "{}"))
        server.enqueue(OpenAiScript.toolCall("planner_add", """{"title":"Lunch with Sam","kind":"appointment","date":"2026-12-25 13:00"}""", id = "c2"))
        server.enqueue(OpenAiScript.toolCall("planner_add", """{"title":"No date","kind":"appointment"}""", id = "c3"))
        server.enqueue(OpenAiScript.toolCall("planner_add", """{"title":"Call the bank","kind":"task"}""", id = "c4"))
        server.enqueue(OpenAiScript.text("Planned."))

        val run = h.engine.run(nova.id, "Plan my week", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        server.takeRequest()
        assertEquals("""{"days":7,"todos":[{"title":"Buy milk"}],"appointments":[]}""", server.takeRequest().json().messages().last().text("content"))
        assertEquals("Added the appointment \"Lunch with Sam\" on Fri 25 Dec 2026 at 13:00.", server.takeRequest().json().messages().last().text("content"))
        assertEquals("An appointment needs a date (yyyy-MM-dd or yyyy-MM-dd HH:mm).", server.takeRequest().json().messages().last().text("content"))
        assertEquals("Added the to-do \"Call the bank\".", server.takeRequest().json().messages().last().text("content"))
        assertEquals(listOf("Buy milk", "Lunch with Sam", "Call the bank"), h.planner.items.map { it.title })
        // 13:00 Singapore time on 25 December
        assertEquals(java.time.Instant.parse("2026-12-25T05:00:00Z").toEpochMilli(), h.planner.items[1].dateMillis)
        assertNull(h.planner.items[2].dateMillis)
    }

    @Test fun plannerToolsCarryTheProject() = runBlocking {
        val h = Harness(server, hub)
        h.planner.items += PlanEntry("Send the quote", false, null, "Acme launch")
        h.planner.items += PlanEntry("Kick-off call", true, java.time.Instant.parse("2026-12-25T02:00:00Z").toEpochMilli(), "Acme launch")
        h.planner.items += PlanEntry("Buy milk", false, null)
        server.enqueue(OpenAiScript.toolCall("planner_list", "{}"))
        server.enqueue(OpenAiScript.toolCall("planner_add", """{"title":"Book the venue","kind":"task","project":" acme LAUNCH "}""", id = "c2"))
        server.enqueue(OpenAiScript.toolCall("planner_add", """{"title":"Draft the deck","kind":"task","project":"Investor day"}""", id = "c3"))
        server.enqueue(OpenAiScript.toolCall("planner_add", """{"title":"Call the bank","kind":"task","project":"  "}""", id = "c4"))
        server.enqueue(OpenAiScript.text("Planned."))

        val run = h.engine.run(nova.id, "Plan my week", "task")

        assertEquals(RunRecord.SUCCEEDED, run.status)
        val first = server.takeRequest().json()
        // The schema offers `project` and still requires only title and kind.
        val add = first["tools"]!!.jsonArray.map { it.jsonObject["function"]!!.jsonObject }.first { it.text("name") == "planner_add" }
        val schema = add["parameters"]!!.jsonObject
        assertTrue(schema["properties"]!!.jsonObject.containsKey("project"))
        assertEquals("""["title","kind"]""", schema["required"].toString())
        assertEquals(
            """{"days":7,"todos":[{"title":"Send the quote","project":"Acme launch"},{"title":"Buy milk"}],""" +
                """"appointments":[{"title":"Kick-off call","when":"2026-12-25 10:00","project":"Acme launch"}]}""",
            server.takeRequest().json().messages().last().text("content"),
        )
        assertEquals("Added the to-do \"Book the venue\". Project: Acme launch.", server.takeRequest().json().messages().last().text("content"))
        assertEquals("Added the to-do \"Draft the deck\". New project: Investor day.", server.takeRequest().json().messages().last().text("content"))
        assertEquals("Added the to-do \"Call the bank\".", server.takeRequest().json().messages().last().text("content"))
        assertEquals(listOf("Acme launch", "Investor day", null), h.planner.items.takeLast(3).map { it.project })
    }

    @Test fun schedulesFireOnceAndSetLastRunBeforeTheRun() = runBlocking {
        val schedule = Schedule(name = "Brief", prompt = "Morning brief please", kind = "daily", time = "07:00")
        val member = nova.copy(schedules = listOf(schedule))
        val h = Harness(server, hub.copy(members = listOf(atlas, member, quill)))
        var lastRunSeenByModel: String? = "unset"
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                lastRunSeenByModel = h.teams.team.member(member.id)!!.schedules.single().lastRunAt
                return OpenAiScript.text("Here is the brief.")
            }
        }
        val d = Dispatcher(h.engine, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        h.now = java.time.Instant.parse("2026-12-20T00:00:00Z") // first seen
        assertTrue(d.tickSchedules().isEmpty())
        h.now = java.time.Instant.parse("2026-12-24T01:30:00Z") // four 07:00s were missed
        d.tickSchedules().also { assertEquals(1, it.size) }.joinAll()
        assertEquals("2026-12-24T01:30:00Z", lastRunSeenByModel)
        assertEquals("schedule", h.runs.runs.single().origin)
        assertEquals("Morning brief please", h.runs.runs.single().input)
        assertTrue(d.tickSchedules().isEmpty())
    }

    @Test fun outgoingWebhooksFireForTopLevelRunsOnly() = runBlocking {
        val hook = Webhook(name = "Tell Slack", url = "https://example.com/hook", events = listOf("run.succeeded"))
        val failing = Webhook(name = "Broken", url = "https://example.com/fail", events = listOf("run.succeeded", "run.failed"))
        val lead = atlas.copy(webhooks = listOf(hook, failing, hook.copy(id = "off", enabled = false)))
        val worker = nova.copy(webhooks = listOf(hook))
        val h = Harness(server, hub.copy(members = listOf(lead, worker, quill)))
        h.secrets.set(SecretStore.webhookSecret(hook.id), "s3cret")
        server.enqueue(OpenAiScript.toolCall("delegate_task", """{"to":"Nova","task":"x"}"""))
        server.enqueue(OpenAiScript.text("child"))
        server.enqueue(OpenAiScript.text("parent"))

        val run = h.engine.run(lead.id, "go", "task")

        // only the top-level run's member fires, once per enabled matching webhook
        assertEquals(listOf("https://example.com/hook", "https://example.com/fail"), h.webhookCalls.map { it.first })
        assertEquals("s3cret", h.webhookCalls[0].second)
        val body = Json.parseToJsonElement(String(h.webhookCalls[0].third)).jsonObject
        assertEquals(listOf("event", "at", "agent", "runId", "origin", "input", "output"), body.keys.toList())
        assertEquals("run.succeeded", body.text("event"))
        assertEquals(run.id, body.text("runId"))
        assertEquals("parent", body.text("output"))
        assertEquals("Atlas", body["agent"]!!.jsonObject.text("name"))
        // the failure is logged on the run and does not fail it
        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertTrue(run.steps.any { it.kind == RunRecord.STEP_NOTE && it.title == "Webhook failed: Broken" && it.detail == "HTTP 500" })
    }

    // The hand-off tools tell the model who it can reach, by name and role.
    @Test fun handOffToolDescriptionsNameTheMembersInReach() = runBlocking {
        fun description(body: kotlinx.serialization.json.JsonObject, tool: String): String =
            (body["tools"] as kotlinx.serialization.json.JsonArray).map { it.jsonObject["function"]!!.jsonObject }
                .first { it.text("name") == tool }.text("description")

        val h = Harness(server, hub)
        server.enqueue(OpenAiScript.text("done"))
        h.engine.run(atlas.id, "hello", "task")
        val delegate = description(server.takeRequest().json(), "delegate_task")
        assertTrue(delegate, delegate.contains("Nova (Researcher), Quill (Writer)"))
        assertFalse(delegate.contains("Atlas"))

        val owner = Member(kind = "human", name = "Sam", role = "Owner")
        val a2a = Harness(server, hub.copy(mode = MODE_A2A, members = hub.members + owner))
        server.enqueue(OpenAiScript.text("done"))
        a2a.engine.run(nova.id, "hello", "task")
        val message = description(server.takeRequest().json(), "send_message")
        assertTrue(message, message.contains("Atlas (Coordinator), Quill (Writer), Sam (Owner) [human]"))
        assertFalse(message.contains("Nova"))
    }
}
