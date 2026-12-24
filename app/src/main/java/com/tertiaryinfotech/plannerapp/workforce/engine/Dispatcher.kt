package com.tertiaryinfotech.plannerapp.workforce.engine

import com.tertiaryinfotech.plannerapp.workforce.model.Board
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_KANBAN
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Schedules
import com.tertiaryinfotech.plannerapp.workforce.model.cut
import com.tertiaryinfotech.plannerapp.workforce.model.iso
import com.tertiaryinfotech.plannerapp.workforce.model.parseIso
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * The Kanban dispatcher and the schedule runner. `tick()` is called every 15 s while the app is open
 * (and by the background job) on devices with "Run agents on this device" on.
 */
class Dispatcher(private val engine: Engine, private val scope: CoroutineScope) {
    private val teams get() = engine.teams
    private val lock = Mutex()
    private val runningCards = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var triaging = false

    /** One pass over the board. Returns the runs it started, so a caller can wait for them. */
    suspend fun tickBoard(): List<Job> = lock.withLock {
        val jobs = ArrayList<Job>()
        if (!engine.settings.consent || teams.team.mode != MODE_KANBAN) return jobs
        val now = engine.clock()

        // 1. A run that has been "running" for over 30 minutes is queued again.
        for (card in teams.team.cards) {
            if (card.status != "running" || card.id in runningCards) continue
            val since = parseIso(card.updatedAt) ?: continue
            if (Duration.between(since, now) > STALE) {
                teams.update { t ->
                    Board.update(t, card.id, now) {
                        Board.comment(it.copy(status = "todo", runningOn = ""), it.assigneeId ?: "admin", TIMED_OUT, now)
                    }
                }
            }
        }

        // 2. One triage card at a time goes to the coordinator.
        if (!triaging) {
            teams.team.cards.filter { it.status == "triage" }.minByOrNull { it.createdAt }?.let { card ->
                triaging = true
                jobs += scope.launch {
                    try {
                        val coordinator = Org.coordinator(teams.team)
                        if (coordinator != null) {
                            engine.run(coordinator.id, "${Prompts.TRIAGE}\n\n${Board.text(teams.team, card)}", "card")
                        }
                        val at = engine.clock()
                        teams.update { t ->
                            val still = t.cards.firstOrNull { it.id == card.id }
                            if (still == null || still.status != "triage") t
                            else Board.update(t, card.id, at) {
                                if (it.assigneeId != null) it.copy(status = "todo")
                                else Board.comment(it.copy(status = "blocked"), coordinator?.id ?: "admin", NEEDS_HUMAN, at)
                            }
                        }
                    } finally {
                        triaging = false
                    }
                }
            }
        }

        // 3. To-do cards of enabled agents, oldest first, at most two running at once on this device.
        val ready = teams.team.cards
            .filter { c -> c.status == "todo" && teams.team.member(c.assigneeId)?.let { it.isAgent && it.enabled } == true }
            .sortedBy { it.createdAt }
        for (card in ready) {
            if (runningCards.size >= MAX_RUNNING) break
            val assigneeId = card.assigneeId ?: continue
            runningCards += card.id
            teams.update { t ->
                Board.update(t, card.id, now) { it.copy(status = "running", runningOn = engine.settings.deviceName) }
            }
            jobs += scope.launch {
                try {
                    val current = teams.team.cards.firstOrNull { it.id == card.id } ?: return@launch
                    val run = engine.run(assigneeId, Board.text(teams.team, current), "card")
                    val at = engine.clock()
                    teams.update { t ->
                        val still = t.cards.firstOrNull { it.id == card.id }
                        if (still == null || still.status != "running") t
                        else Board.update(t, card.id, at) {
                            if (run.status == RunRecord.SUCCEEDED) {
                                it.copy(
                                    status = if (t.reviewBeforeDone) "review" else "done",
                                    result = run.output.cut(MAX_RESULT), runningOn = "",
                                )
                            } else {
                                Board.comment(it.copy(status = "blocked", runningOn = ""), assigneeId, run.error, at)
                            }
                        }
                    }
                } finally {
                    runningCards -= card.id
                }
            }
        }
        jobs
    }

    /** Fires every due schedule once. `lastRunAt` is set before the run starts. */
    suspend fun tickSchedules(): List<Job> = lock.withLock {
        val jobs = ArrayList<Job>()
        if (!engine.settings.consent) return jobs
        val now = engine.clock()
        val zone = engine.zone()
        for (member in teams.team.members) {
            for (schedule in member.schedules) {
                val firstSeen = engine.settings.firstSeen(schedule.id, now)
                if (!Schedules.isDue(schedule, member, firstSeen, now, zone)) continue
                teams.update { t ->
                    t.copy(members = t.members.map { m ->
                        if (m.id != member.id) m
                        else m.copy(schedules = m.schedules.map { if (it.id == schedule.id) it.copy(lastRunAt = iso(now)) else it })
                    })
                }
                jobs += scope.launch { engine.run(member.id, schedule.prompt, "schedule") }
            }
        }
        jobs
    }

    companion object {
        const val MAX_RUNNING = 2
        const val MAX_RESULT = 8000
        const val TIMED_OUT = "Run timed out; queued again."
        const val NEEDS_HUMAN = "Needs a human: no one was assigned."
        val STALE: Duration = Duration.ofMinutes(30)
    }
}
