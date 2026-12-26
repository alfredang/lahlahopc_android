package com.tertiaryinfotech.plannerapp.workforce.engine

import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.cut
import com.tertiaryinfotech.plannerapp.workforce.model.iso
import com.tertiaryinfotech.plannerapp.workforce.model.newId
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant

/** Device-local secrets: provider keys, connector tokens, webhook secrets. Never in the team file. */
interface SecretStore {
    fun get(name: String): String?
    fun set(name: String, value: String?)

    companion object {
        fun providerKey(providerId: String) = "provider.$providerId"
        fun connectorToken(connectorId: String) = "connector.$connectorId"
        fun webhookSecret(webhookId: String) = "webhook.$webhookId"
    }
}

class MemorySecretStore : SecretStore {
    private val map = HashMap<String, String>()
    override fun get(name: String): String? = synchronized(map) { map[name] }
    override fun set(name: String, value: String?) {
        synchronized(map) { if (value.isNullOrEmpty()) map.remove(name) else map[name] = value }
    }
}

/** Device-local settings. */
interface DeviceSettings {
    var consent: Boolean
    var runOnThisDevice: Boolean
    val deviceName: String
    fun baseUrlOverride(provider: Provider): String?
    fun setBaseUrlOverride(provider: Provider, url: String?)
    /** When this device first saw the schedule (recorded on first ask). */
    fun firstSeen(scheduleId: String, now: Instant): Instant

    fun baseUrl(provider: Provider): String = baseUrlOverride(provider)?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
}

class MemoryDeviceSettings(
    override var consent: Boolean = false,
    override var runOnThisDevice: Boolean = false,
    override val deviceName: String = "Test device",
) : DeviceSettings {
    private val urls = HashMap<String, String>()
    private val seen = HashMap<String, Instant>()
    override fun baseUrlOverride(provider: Provider): String? = urls[provider.id]
    override fun setBaseUrlOverride(provider: Provider, url: String?) {
        if (url.isNullOrBlank()) urls.remove(provider.id) else urls[provider.id] = url.trim()
    }
    override fun firstSeen(scheduleId: String, now: Instant): Instant = seen.getOrPut(scheduleId) { now }
}

/** One planner entry as the planner tools see it. */
/** `project` is the name of the project the item belongs to, if any. */
data class PlanEntry(val title: String, val isAppointment: Boolean, val dateMillis: Long?, val project: String? = null)

/** The planner tools read and write the app's own planner through this. */
interface PlannerPort {
    suspend fun active(): List<PlanEntry>
    /** An entry with a `project` joins the project of that name; a name no project has yet creates one. */
    suspend fun add(entry: PlanEntry)
    /** The names of the owner's projects. */
    suspend fun projects(): List<String> = emptyList()
}

/** The team, held in memory and saved on every change. Updates are atomic. */
class TeamStore(initial: Team = Team(), private val onChange: (Team) -> Unit = {}) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<Team> get() = state
    val team: Team get() = state.value

    fun update(change: (Team) -> Team): Team {
        var after = state.value
        state.update { before -> change(before).also { after = it } }
        onChange(after)
        return after
    }

    fun replace(team: Team) { update { team } }
}

data class RunStep(val at: String, val kind: String, val title: String, val detail: String)

data class RunRecord(
    val id: String,
    val parentRunId: String?,
    val memberId: String,
    val origin: String,
    val input: String,
    val output: String = "",
    val status: String = RUNNING,
    val error: String = "",
    val steps: List<RunStep> = emptyList(),
    val startedAt: String = "",
    val endedAt: String? = null,
) {
    companion object {
        const val RUNNING = "running"
        const val SUCCEEDED = "succeeded"
        const val FAILED = "failed"
        const val STEP_TOOL = "tool"
        const val STEP_HANDOFF = "handoff"
        const val STEP_NOTE = "note"
        const val MAX_DETAIL = 4000
        const val KEEP = 200
    }
}

/** Device-local run history, newest first, at most 200. */
class RunStore(initial: List<RunRecord> = emptyList(), private val onChange: (List<RunRecord>) -> Unit = {}) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<List<RunRecord>> get() = state
    val runs: List<RunRecord> get() = state.value

    fun get(id: String): RunRecord? = state.value.firstOrNull { it.id == id }
    fun children(id: String): List<RunRecord> = state.value.filter { it.parentRunId == id }.asReversed().sortedBy { it.startedAt }

    fun start(memberId: String, origin: String, input: String, parentRunId: String?, now: Instant): RunRecord {
        val run = RunRecord(newId(), parentRunId, memberId, origin, input, startedAt = iso(now))
        change { (listOf(run) + it).take(RunRecord.KEEP) }
        return run
    }

    fun step(runId: String, kind: String, title: String, detail: String, now: Instant) {
        val step = RunStep(iso(now), kind, title, detail.cut(RunRecord.MAX_DETAIL))
        change { list -> list.map { if (it.id == runId) it.copy(steps = it.steps + step) else it } }
    }

    fun finish(runId: String, output: String, error: String?, now: Instant): RunRecord? {
        change { list ->
            list.map {
                if (it.id != runId) it else it.copy(
                    output = output, error = error.orEmpty(), endedAt = iso(now),
                    status = if (error == null) RunRecord.SUCCEEDED else RunRecord.FAILED,
                )
            }
        }
        return get(runId)
    }

    /** Runs that were still going when the app was closed cannot finish any more. */
    fun failInterrupted(now: Instant) {
        if (state.value.none { it.status == RunRecord.RUNNING }) return
        change { list ->
            list.map {
                if (it.status != RunRecord.RUNNING) it
                else it.copy(status = RunRecord.FAILED, error = "Stopped: the app was closed during this run.", endedAt = iso(now))
            }
        }
    }

    fun clear() = change { emptyList() }

    private fun change(f: (List<RunRecord>) -> List<RunRecord>) {
        state.update(f)
        onChange(state.value)
    }
}
