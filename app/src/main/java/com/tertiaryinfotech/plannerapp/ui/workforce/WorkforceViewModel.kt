package com.tertiaryinfotech.plannerapp.ui.workforce

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tertiaryinfotech.plannerapp.logic.OpportunityScan
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpTool
import com.tertiaryinfotech.plannerapp.workforce.model.Board
import com.tertiaryinfotech.plannerapp.workforce.model.Card
import com.tertiaryinfotech.plannerapp.workforce.model.Connector
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_A2A
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_KANBAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Skill
import com.tertiaryinfotech.plannerapp.workforce.model.Starter
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.TeamFile
import com.tertiaryinfotech.plannerapp.workforce.model.iso
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import com.tertiaryinfotech.plannerapp.workforce.provider.ProviderErrors
import com.tertiaryinfotech.plannerapp.workforce.store.Workforce
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** The Workforce screens talk to the device's workforce (team, runs, settings, engine) through this. */
class WorkforceViewModel(app: Application) : AndroidViewModel(app) {
    private val wf = Workforce.get(app)

    val team: StateFlow<Team> = wf.teams.flow
    val runs: StateFlow<List<RunRecord>> = wf.runs.flow
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    var consent by mutableStateOf(wf.settings.consent)
        private set
    var runOnThisDevice by mutableStateOf(wf.settings.runOnThisDevice)
        private set
    var showConsent by mutableStateOf(false)
        private set
    /** Bumped when a key, token or base URL changes, so screens that show their state refresh. */
    var secretsVersion by mutableIntStateOf(0)
        private set
    private var afterConsent: (() -> Unit)? = null

    val deviceName: String get() = wf.settings.deviceName

    fun say(text: String) { messages.tryEmit(text) }
    fun update(change: (Team) -> Team) { wf.teams.update(change) }

    // ---- consent --------------------------------------------------------------------------------

    /** Runs `action` now when the admin has agreed, otherwise after they agree in the dialog. */
    fun withConsent(action: () -> Unit) {
        if (consent) action() else { afterConsent = action; showConsent = true }
    }

    fun askConsent() { afterConsent = null; showConsent = true }

    fun answerConsent(agree: Boolean) {
        showConsent = false
        val next = afterConsent
        afterConsent = null
        if (agree) {
            wf.settings.consent = true
            consent = true
            next?.invoke()
            wf.kick()
        } else if (next != null) {
            say("Nothing was sent. Agents run after you agree.")
        }
    }

    fun withdrawConsent() {
        wf.settings.consent = false
        consent = false
        say("Consent withdrawn. Agents will not call a model until you agree again.")
    }

    // ---- team -----------------------------------------------------------------------------------

    fun createStarter() = update { if (it.members.isEmpty()) Starter.team(Instant.now(), it) else it }

    /** Saves a member. Returns why it could not be saved, or null. */
    fun saveMember(member: Member, coordinator: Boolean?, secrets: Map<String, String?> = emptyMap()): String? {
        val result = Org.upsert(team.value, member)
        result.exceptionOrNull()?.let { return it.message }
        update { t ->
            val next = Org.upsert(t, member).getOrElse { return@update t }
            when (coordinator) {
                true -> next.copy(coordinatorId = member.id)
                false -> if (next.coordinatorId == member.id) next.copy(coordinatorId = null) else next
                null -> next
            }
        }
        secrets.forEach { (id, value) -> wf.secrets.set(SecretStore.webhookSecret(id), value) }
        if (secrets.isNotEmpty()) secretsVersion++
        return null
    }

    fun setMemberEnabled(id: String, on: Boolean) = update { t ->
        t.copy(members = t.members.map { if (it.id == id) it.copy(enabled = on, updatedAt = iso(Instant.now())) else it })
    }

    fun deleteMember(id: String) = update { Org.delete(it, id) }
    fun duplicateMember(id: String) = update { Org.duplicate(it, id) }

    fun hasSecret(name: String): Boolean = wf.secrets.get(name) != null

    // ---- connectors and skills ------------------------------------------------------------------

    /** `token`: null keeps what is stored, "" removes it, anything else replaces it. */
    fun saveConnector(connector: Connector, token: String?) {
        val stamped = connector.copy(updatedAt = iso(Instant.now()))
        update { t ->
            if (t.connectors.any { it.id == stamped.id }) t.copy(connectors = t.connectors.map { if (it.id == stamped.id) stamped else it })
            else t.copy(connectors = t.connectors + stamped)
        }
        if (token != null) { wf.secrets.set(SecretStore.connectorToken(connector.id), token); secretsVersion++ }
    }

    fun deleteConnector(id: String) {
        update { t ->
            t.copy(
                connectors = t.connectors.filter { it.id != id },
                members = t.members.map { if (id in it.connectorIds) it.copy(connectorIds = it.connectorIds - id) else it },
            )
        }
        wf.secrets.set(SecretStore.connectorToken(id), null)
    }

    /** "Test": initialize, initialized, tools/list. */
    suspend fun testConnector(connector: Connector, typedToken: String?): Result<List<McpTool>> = withContext(Dispatchers.IO) {
        runCatching {
            val token = typedToken?.takeIf { it.isNotEmpty() } ?: wf.secrets.get(SecretStore.connectorToken(connector.id))
            val session = wf.mcp.session(connector.url.trim(), token)
            session.initialize()
            session.listTools()
        }
    }

    fun saveSkill(skill: Skill) {
        val stamped = skill.copy(updatedAt = iso(Instant.now()))
        update { t ->
            if (t.skills.any { it.id == stamped.id }) t.copy(skills = t.skills.map { if (it.id == stamped.id) stamped else it })
            else t.copy(skills = t.skills + stamped)
        }
    }

    fun deleteSkill(id: String) = update { t ->
        t.copy(
            skills = t.skills.filter { it.id != id },
            members = t.members.map { if (id in it.skillIds) it.copy(skillIds = it.skillIds - id) else it },
        )
    }

    // ---- board ----------------------------------------------------------------------------------

    fun addCard(title: String, detail: String, assigneeId: String?) {
        val now = iso(Instant.now())
        val card = Card(
            title = title.trim(), detail = detail.trim(), status = if (assigneeId != null) "todo" else "triage",
            assigneeId = assigneeId, createdBy = "admin", createdAt = now, updatedAt = now,
        )
        update { Board.add(it, card) }
    }

    fun changeCard(id: String, change: (Card) -> Card) {
        update { Board.update(it, id, Instant.now(), change) }
        wf.kick()
    }

    fun commentCard(id: String, text: String) = changeCard(id) { Board.comment(it, "admin", text.trim(), Instant.now()) }
    fun deleteCard(id: String) = update { t -> t.copy(cards = t.cards.filter { it.id != id }) }

    // ---- work -----------------------------------------------------------------------------------

    /**
     * The composer. Kanban: the task becomes a card. Hub: it runs on the coordinator.
     * A2A: it runs on the agent the admin picked (the coordinator when none was picked).
     */
    fun submit(text: String, targetId: String?) {
        val task = text.trim()
        if (task.isEmpty()) return
        val t = team.value
        if (t.mode == MODE_KANBAN) {
            addCard(task.lineSequence().first().take(120), if (task.contains('\n') || task.length > 120) task else "", targetId)
            withConsent {
                if (!runOnThisDevice) say("Card added. Turn on \"Run agents on this device\" so the agents pick it up.")
                wf.kick()
            }
            return
        }
        val agent = (if (t.mode == MODE_A2A) t.member(targetId)?.takeIf { it.isAgent && it.enabled } else null) ?: Org.coordinator(t)
        if (agent == null) {
            say("Add an agent to the team first.")
            return
        }
        withConsent { runAgent(agent.id, task, "task") }
    }

    /**
     * "Key opportunities" on the home page: the fixed scan task goes to the coordinator as a normal
     * task run, with the same consent step and the same errors as any other task.
     */
    fun scanOpportunities() {
        val coordinator = Org.coordinator(team.value)
        if (coordinator == null) {
            say("Add an agent to the team first.")
            return
        }
        withConsent { runAgent(coordinator.id, OpportunityScan.TASK, "task") }
    }

    fun runAgent(memberId: String, input: String, origin: String) {
        wf.scope.launch {
            val run = wf.engine.run(memberId, input, origin)
            if (run.status == RunRecord.FAILED) say(run.error)
        }
    }

    fun clearRuns() = wf.runs.clear()

    // ---- settings -------------------------------------------------------------------------------

    fun changeRunOnThisDevice(on: Boolean) {
        wf.settings.runOnThisDevice = on
        runOnThisDevice = on
        wf.syncBackgroundWork()
        if (on) wf.kick()
    }

    fun hasKey(provider: Provider): Boolean = wf.secrets.get(SecretStore.providerKey(provider.id)) != null

    fun setKey(provider: Provider, key: String?) {
        wf.secrets.set(SecretStore.providerKey(provider.id), key?.trim())
        secretsVersion++
    }

    fun baseUrlOverride(provider: Provider): String = wf.settings.baseUrlOverride(provider).orEmpty()

    fun setBaseUrl(provider: Provider, url: String) {
        wf.settings.setBaseUrlOverride(provider, url.trim().takeIf { it.isNotEmpty() && it != provider.defaultBaseUrl })
        secretsVersion++
    }

    /** "Load models" and the provider "Test". */
    suspend fun loadModels(provider: Provider): Result<List<String>> {
        val key = wf.secrets.get(SecretStore.providerKey(provider.id))
            ?: return Result.failure(IllegalStateException(ProviderErrors.noKey(provider)))
        if (!consent) return Result.failure(IllegalStateException("Agree to the notice about model providers first (Workforce ▸ Settings)."))
        return runCatching { wf.gateway.listModels(provider, wf.settings.baseUrl(provider), key) }
    }

    // ---- import and export ----------------------------------------------------------------------

    fun exportText(): String = team.value.toFileText()

    fun parseImport(text: String): Result<Team> = runCatching { TeamFile.parse(text) }

    fun applyImport(imported: Team) {
        wf.teams.replace(imported)
        viewModelScope.launch { say("Team file imported: ${count(imported.members.size, "member")}, ${count(imported.cards.size, "card")}.") }
    }
}

private fun count(n: Int, noun: String): String = if (n == 1) "1 $noun" else "$n ${noun}s"
