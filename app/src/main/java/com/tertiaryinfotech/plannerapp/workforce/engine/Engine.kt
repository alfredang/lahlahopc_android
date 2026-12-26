package com.tertiaryinfotech.plannerapp.workforce.engine

import com.tertiaryinfotech.plannerapp.workforce.mcp.McpClient
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpTool
import com.tertiaryinfotech.plannerapp.workforce.model.Board
import com.tertiaryinfotech.plannerapp.workforce.model.CARD_STATUSES
import com.tertiaryinfotech.plannerapp.workforce.model.Card
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_A2A
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_HUB
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_KANBAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.TOOL_BOARD
import com.tertiaryinfotech.plannerapp.workforce.model.TOOL_PLANNER
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.cut
import com.tertiaryinfotech.plannerapp.workforce.model.int
import com.tertiaryinfotech.plannerapp.workforce.model.iso
import com.tertiaryinfotech.plannerapp.workforce.model.strOrNull
import com.tertiaryinfotech.plannerapp.workforce.provider.ModelGateway
import com.tertiaryinfotech.plannerapp.workforce.provider.ModelRequest
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import com.tertiaryinfotech.plannerapp.workforce.provider.ProviderErrors
import com.tertiaryinfotech.plannerapp.workforce.provider.Stop
import com.tertiaryinfotech.plannerapp.workforce.provider.ToolResult
import com.tertiaryinfotech.plannerapp.workforce.provider.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Runs one agent: system prompt, tools, the model loop, hand-offs, the run record, outgoing webhooks. */
class Engine(
    val teams: TeamStore,
    val runs: RunStore,
    val settings: DeviceSettings,
    val secrets: SecretStore,
    private val gateway: ModelGateway,
    private val mcp: McpClient,
    private val planner: PlannerPort,
    private val webhooks: WebhookSender = WebhookSender(),
    val clock: () -> Instant = { Instant.now() },
    val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private class Outcome(val text: String, val isError: Boolean = false)

    private class BoundTool(val spec: ToolSpec, val handoff: Boolean = false, val call: suspend (JsonObject) -> Outcome)

    private class Failure(message: String) : Exception(message)

    /** What one top-level run shares with the runs under it. */
    private class Shared {
        val runCount = AtomicInteger(0)
        val connectors = ConcurrentHashMap<String, Pair<McpClient.Session, List<McpTool>>>()
        val deadConnectors = ConcurrentHashMap.newKeySet<String>()
    }

    /** A top-level run. Never throws (except when cancelled): a failure ends up on the returned record. */
    suspend fun run(memberId: String, input: String, origin: String): RunRecord {
        val member = teams.team.member(memberId)
        if (member == null) {
            val record = runs.start(memberId, origin, input, null, clock())
            return runs.finish(record.id, "", "That team member is no longer on the team.", clock()) ?: record
        }
        return runInternal(member, input, origin, 0, null, Shared())
    }

    private suspend fun runInternal(
        member: Member, input: String, origin: String, depth: Int, parentRunId: String?, shared: Shared,
    ): RunRecord {
        shared.runCount.incrementAndGet()
        val record = runs.start(member.id, origin, input, parentRunId, clock())
        var output = ""
        var error: String? = null
        try {
            output = converse(member, input, depth, record, shared)
        } catch (e: CancellationException) {
            runs.finish(record.id, output, "The run was cancelled.", clock())
            throw e
        } catch (e: Exception) {
            error = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        }
        val done = runs.finish(record.id, output, error, clock()) ?: record
        if (depth == 0) sendWebhooks(member, done)
        return runs.get(record.id) ?: done
    }

    private suspend fun converse(member: Member, input: String, depth: Int, record: RunRecord, shared: Shared): String {
        if (!settings.consent) throw Failure(NO_CONSENT)
        if (!member.isAgent) throw Failure("${member.name} is a human, so there is no agent to run.")
        if (!member.enabled) throw Failure("${member.name} is switched off. Turn the member on in Team.")
        val provider = Provider.of(member.model.provider)
            ?: throw Failure("${member.name} uses a model provider this app does not know (${member.model.provider}).")
        val key = secrets.get(SecretStore.providerKey(provider.id))?.takeIf { it.isNotBlank() }
            ?: throw Failure(ProviderErrors.noKey(provider))
        if (member.model.model.isBlank()) throw Failure("Choose a model for ${member.name} in the member editor.")

        val team = teams.team
        val tools = tools(team, member, depth, record, shared)
        val byName = tools.associateBy { it.spec.name }
        val conversation = gateway.open(
            ModelRequest(
                provider = provider, baseUrl = settings.baseUrl(provider), apiKey = key,
                model = member.model.model.trim(),
                effort = if (provider == Provider.ANTHROPIC) member.model.effort else "",
                system = Prompts.system(team, member, LocalDate.now(zone())),
                tools = tools.map { it.spec }, input = input,
            ),
        )
        var lastText = ""
        var calls = 0
        while (true) {
            calls++
            val turn = conversation.send()
            if (turn.text.isNotBlank()) lastText = turn.text
            when (turn.stop) {
                Stop.REFUSAL -> throw Failure(REFUSED)
                Stop.MAX_TOKENS -> return listOf(turn.text, CUT_OFF).filter { it.isNotBlank() }.joinToString("\n\n")
                Stop.END -> return turn.text
                Stop.TOOL_USE -> {
                    if (calls >= MAX_CALLS) {
                        return listOf(lastText, STOPPED).filter { it.isNotBlank() }.joinToString("\n\n")
                    }
                    val results = ArrayList<ToolResult>()
                    for (call in turn.calls) {
                        val tool = byName[call.name]
                        val outcome = when {
                            tool == null -> Outcome("There is no tool called \"${call.name}\".", true)
                            call.input == null -> Outcome(call.inputError ?: "The tool input could not be read.", true)
                            else -> try {
                                tool.call(call.input)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Outcome(e.message?.takeIf { it.isNotBlank() } ?: "The tool failed.", true)
                            }
                        }
                        if (tool?.handoff != true) {
                            runs.step(
                                record.id, RunRecord.STEP_TOOL, call.name,
                                "${call.input ?: ""}\n→ ${if (outcome.isError) "Error: " else ""}${outcome.text}", clock(),
                            )
                        }
                        results += ToolResult(call.id, outcome.text, outcome.isError)
                    }
                    conversation.addToolResults(results)
                }
            }
        }
    }

    // ---- tools ---------------------------------------------------------------------------------

    private suspend fun tools(team: Team, member: Member, depth: Int, record: RunRecord, shared: Shared): List<BoundTool> {
        val out = ArrayList<BoundTool>()
        val mode = team.mode
        if (mode != MODE_KANBAN && mode != MODE_A2A && Prompts.enabledReports(team, member).isNotEmpty()) {
            val reports = Prompts.enabledReports(team, member)
            out += BoundTool(DELEGATE.copy(description = DELEGATE.description + " Your direct reports: " + roster(reports) + "."), handoff = true) { input ->
                val reachable = Prompts.enabledReports(teams.team, member)
                handOff(member, record, shared, depth, input.strOrNull("to").orEmpty(), input.strOrNull("task").orEmpty(), reachable, "delegate", "delegate_task")
            }
        }
        if (mode == MODE_A2A) {
            val others = team.members.filter { it.enabled && it.id != member.id }
            val who = if (others.isEmpty()) " There is no one else on the team yet." else " You can reach: " + roster(others) + "."
            out += BoundTool(SEND_MESSAGE.copy(description = SEND_MESSAGE.description + who), handoff = true) { input ->
                val reachable = teams.team.members.filter { it.enabled && it.id != member.id }
                handOff(member, record, shared, depth, input.strOrNull("to").orEmpty(), input.strOrNull("message").orEmpty(), reachable, "message", "send_message")
            }
        }
        if (mode == MODE_KANBAN || TOOL_BOARD in member.builtinTools) {
            out += BoundTool(BOARD_LIST) { boardList(it) }
            out += BoundTool(BOARD_ADD) { boardAdd(member, it) }
            out += BoundTool(BOARD_UPDATE) { boardUpdate(member, it) }
        }
        if (TOOL_PLANNER in member.builtinTools) {
            out += BoundTool(PLANNER_LIST) { input ->
                Outcome(PlannerTools.list(planner.active(), input.int("days", 7), clock(), zone()))
            }
            out += BoundTool(PLANNER_ADD) { input ->
                val (entry, line) = PlannerTools.prepare(
                    input.strOrNull("title").orEmpty(), input.strOrNull("kind").orEmpty(), input.strOrNull("date"), zone(),
                    input.strOrNull("project"), planner.projects(),
                )
                planner.add(entry)
                Outcome(line)
            }
        }
        val taken = out.map { it.spec.name }.toHashSet()
        for (id in member.connectorIds) {
            val connector = team.connectors.firstOrNull { it.id == id && it.enabled } ?: continue
            if (id in shared.deadConnectors) continue
            val loaded = shared.connectors[id] ?: try {
                withContext(Dispatchers.IO) {
                    val session = mcp.session(connector.url, secrets.get(SecretStore.connectorToken(id)))
                    session.initialize()
                    session to session.listTools()
                }.also { shared.connectors[id] = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                shared.deadConnectors += id
                runs.step(record.id, RunRecord.STEP_NOTE, "Connector ${connector.name} is not available", e.message.orEmpty(), clock())
                continue
            }
            val (session, list) = loaded
            for (tool in list) {
                val name = McpClient.toolName(connector.name, tool.name).replace(Regex("[^A-Za-z0-9_-]"), "_")
                if (!taken.add(name)) continue
                val schema = if (tool.inputSchema.containsKey("type")) tool.inputSchema
                else JsonObject(mapOf<String, JsonElement>("type" to JsonPrimitive("object")) + tool.inputSchema)
                out += BoundTool(ToolSpec(name, tool.description.ifBlank { "${connector.name}: ${tool.name}" }.cut(1000), schema)) { input ->
                    val result = withContext(Dispatchers.IO) { session.call(tool.name, input) }
                    Outcome(result.text, result.isError)
                }
            }
        }
        return out
    }

    private fun find(candidates: List<Member>, text: String): Member? {
        val t = text.trim()
        return candidates.firstOrNull { it.id == t } ?: candidates.firstOrNull { it.name.trim().equals(t, ignoreCase = true) }
    }

    private fun noMember(text: String, reachable: List<Member>): String {
        val names = reachable.joinToString(", ") { it.name }.ifEmpty { "no one" }
        return "No member called \"$text\". You can reach: $names."
    }

    private suspend fun handOff(
        from: Member, record: RunRecord, shared: Shared, depth: Int, to: String, text: String,
        reachable: List<Member>, origin: String, toolName: String,
    ): Outcome {
        val outcome = when {
            depth >= MAX_DEPTH -> Outcome(TOO_MANY_HANDOFFS, true)
            else -> {
                val target = find(reachable.filter { it.id != from.id }, to)
                when {
                    target == null -> Outcome(noMember(to, reachable.filter { it.id != from.id }), true)
                    text.isBlank() -> Outcome("Say what you need from ${target.name}.", true)
                    target.isHuman -> {
                        val now = iso(clock())
                        val card = Card(
                            title = text.lineSequence().first().cut(80), detail = text, status = "todo",
                            assigneeId = target.id, createdBy = from.id, createdAt = now, updatedAt = now,
                        )
                        teams.update { Board.add(it, card) }
                        Outcome("Asked ${target.name}. They will answer on the board (card ${card.id8}).")
                    }
                    shared.runCount.get() >= MAX_RUNS -> Outcome(TOO_MANY_RUNS, true)
                    else -> {
                        val child = runInternal(target, text, origin, depth + 1, record.id, shared)
                        if (child.status == RunRecord.SUCCEEDED) Outcome(child.output.ifBlank { "(${target.name} gave no answer)" })
                        else Outcome("${target.name} could not finish: ${child.error}", true)
                    }
                }
            }
        }
        runs.step(
            record.id, RunRecord.STEP_HANDOFF, "$toolName → ${to.ifBlank { "?" }}",
            "$text\n→ ${if (outcome.isError) "Error: " else ""}${outcome.text}", clock(),
        )
        return outcome
    }

    private fun boardList(input: JsonObject): Outcome {
        val team = teams.team
        val status = input.strOrNull("status")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (status != null && status !in CARD_STATUSES) {
            return Outcome("status must be one of ${CARD_STATUSES.joinToString(", ")}.", true)
        }
        val cards = team.cards.filter { status == null || it.status == status }
        return Outcome(
            JsonArray(cards.map {
                JsonObject(
                    linkedMapOf(
                        "id" to JsonPrimitive(it.id8),
                        "title" to JsonPrimitive(it.title),
                        "status" to JsonPrimitive(it.status),
                        "assignee" to (team.member(it.assigneeId)?.name?.let { n -> JsonPrimitive(n) } ?: JsonNull),
                        "lastComment" to (it.comments.lastOrNull()?.text?.let { c -> JsonPrimitive(c.cut(300)) } ?: JsonNull),
                    ),
                )
            }).toString(),
        )
    }

    private fun boardAdd(member: Member, input: JsonObject): Outcome {
        val title = input.strOrNull("title")?.trim().orEmpty()
        if (title.isEmpty()) return Outcome("A card needs a title.", true)
        val team = teams.team
        val assigneeText = input.strOrNull("assignee")?.trim().orEmpty()
        val assignee = if (assigneeText.isEmpty()) null
        else find(team.members, assigneeText) ?: return Outcome(noMember(assigneeText, team.members.filter { it.enabled }), true)
        val now = iso(clock())
        val card = Card(
            title = title.cut(200), detail = input.strOrNull("detail").orEmpty(),
            status = if (assignee != null) "todo" else "triage", assigneeId = assignee?.id,
            createdBy = member.id, createdAt = now, updatedAt = now,
        )
        teams.update { Board.add(it, card) }
        return Outcome("Added card ${card.id8}.")
    }

    private fun boardUpdate(member: Member, input: JsonObject): Outcome {
        val ref = input.strOrNull("card")?.trim().orEmpty()
        val team = teams.team
        val card = team.card(ref) ?: return Outcome("No card with the id \"$ref\". Use board_list to see the cards.", true)
        val status = input.strOrNull("status")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (status == "done" && team.reviewBeforeDone) return Outcome(DONE_REFUSED, true)
        if (status != null && status !in AGENT_STATUSES && status != "done") {
            return Outcome("Agents can set the status to todo, blocked or review.", true)
        }
        val assigneeText = input.strOrNull("assignee")?.trim().orEmpty()
        val assignee = if (assigneeText.isEmpty()) null
        else find(team.members, assigneeText) ?: return Outcome(noMember(assigneeText, team.members.filter { it.enabled }), true)
        val comment = input.strOrNull("comment")?.trim().orEmpty()
        if (status == null && assignee == null && comment.isEmpty()) {
            return Outcome("Give a status, an assignee or a comment to change.", true)
        }
        val now = clock()
        teams.update { t ->
            Board.update(t, card.id, now) { c ->
                var next = c
                if (status != null) next = next.copy(status = status, runningOn = "")
                if (assignee != null) next = next.copy(assigneeId = assignee.id)
                if (comment.isNotEmpty()) next = Board.comment(next, member.id, comment, now)
                next
            }
        }
        return Outcome("Updated card ${card.id8}.")
    }

    // ---- outgoing webhooks ---------------------------------------------------------------------

    private suspend fun sendWebhooks(member: Member, run: RunRecord) {
        val event = if (run.status == RunRecord.SUCCEEDED) "run.succeeded" else "run.failed"
        val hooks = member.webhooks.filter { it.enabled && it.direction == "out" && event in it.events && it.url.isNotBlank() }
        if (hooks.isEmpty()) return
        val body = WebhookSender.payload(event, iso(clock()), member, run)
        for (hook in hooks) {
            val problem = withContext(Dispatchers.IO) {
                webhooks.send(hook, secrets.get(SecretStore.webhookSecret(hook.id)), body)
            }
            val name = hook.name.ifBlank { hook.url }
            if (problem == null) runs.step(run.id, RunRecord.STEP_NOTE, "Webhook sent: $name", event, clock())
            else runs.step(run.id, RunRecord.STEP_NOTE, "Webhook failed: $name", problem, clock())
        }
    }

    companion object {
        const val MAX_CALLS = 12
        const val MAX_DEPTH = 3
        const val MAX_RUNS = 20
        const val REFUSED = "The model declined this request."
        const val CUT_OFF = "(cut off at the length limit)"
        const val STOPPED = "(stopped after 12 steps)"
        const val TOO_MANY_HANDOFFS = "Too many hand-offs in a row. Answer with what you have."
        const val TOO_MANY_RUNS = "Too many runs under this task. Answer with what you have."
        const val NO_CONSENT = "Agents cannot run until you agree to the notice about model providers (Workforce ▸ Settings)."
        const val DONE_REFUSED = "You cannot mark a card done on this team: a human approves finished work. Set the status to review instead."
        val AGENT_STATUSES = setOf("todo", "blocked", "review")

        private fun schema(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

        /** The members a hand-off tool can reach, as the model is told: name, role, and a tag for people. */
        fun roster(members: List<Member>): String = members.joinToString(", ") { m ->
            m.name + (if (m.role.isBlank()) "" else " (${m.role})") + (if (m.isHuman) " [human]" else "")
        }

        val DELEGATE = ToolSpec(
            "delegate_task",
            "Hand a task to one of your direct reports and get their answer back. `to` is the report's name or id.",
            schema("""{"type":"object","properties":{"to":{"type":"string"},"task":{"type":"string"}},"required":["to","task"]}"""),
        )
        val SEND_MESSAGE = ToolSpec(
            "send_message",
            "Send a message to any other team member and get their reply. `to` is the member's name or id.",
            schema("""{"type":"object","properties":{"to":{"type":"string"},"message":{"type":"string"}},"required":["to","message"]}"""),
        )
        val BOARD_LIST = ToolSpec(
            "board_list",
            "List the cards on the team board: short id, title, status, assignee and last comment. Optionally only one status.",
            schema("""{"type":"object","properties":{"status":{"type":"string"}}}"""),
        )
        val BOARD_ADD = ToolSpec(
            "board_add",
            "Add a card to the team board. With an assignee (a member's name or id) it starts in todo, otherwise in triage.",
            schema("""{"type":"object","properties":{"title":{"type":"string"},"detail":{"type":"string"},"assignee":{"type":"string"}},"required":["title"]}"""),
        )
        val BOARD_UPDATE = ToolSpec(
            "board_update",
            "Change a card: set its status (todo, blocked or review), reassign it, or add a comment. `card` is the card's id or short id.",
            schema("""{"type":"object","properties":{"card":{"type":"string"},"status":{"type":"string"},"assignee":{"type":"string"},"comment":{"type":"string"}},"required":["card"]}"""),
        )
        val PLANNER_LIST = ToolSpec(
            "planner_list",
            "List the owner's open to-dos and the appointments in the next `days` days (default 7, at most 60). An item that belongs to a project has its name in `project`.",
            schema("""{"type":"object","properties":{"days":{"type":"integer"}}}"""),
        )
        val PLANNER_ADD = ToolSpec(
            "planner_add",
            "Add a to-do or an appointment to the owner's planner. `date` is yyyy-MM-dd or yyyy-MM-dd HH:mm in local time; an appointment needs one. `project` is optional: the name of the project the item belongs to; a name no project has yet creates the project.",
            schema("""{"type":"object","properties":{"title":{"type":"string"},"kind":{"type":"string","enum":["task","appointment"]},"date":{"type":"string"},"project":{"type":"string"}},"required":["title","kind"]}"""),
        )
    }
}
