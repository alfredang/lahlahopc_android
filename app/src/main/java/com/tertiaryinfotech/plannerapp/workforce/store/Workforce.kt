package com.tertiaryinfotech.plannerapp.workforce.store

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.tertiaryinfotech.plannerapp.BuildConfig
import com.tertiaryinfotech.plannerapp.data.PlannerDatabase
import com.tertiaryinfotech.plannerapp.workforce.engine.Dispatcher
import com.tertiaryinfotech.plannerapp.workforce.engine.Engine
import com.tertiaryinfotech.plannerapp.workforce.engine.RunStore
import com.tertiaryinfotech.plannerapp.workforce.engine.TeamStore
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpClient
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.provider.DefaultModelGateway
import com.tertiaryinfotech.plannerapp.workforce.provider.ModelGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The workforce on this device: the team file, run history, settings, secrets, engine and dispatcher. */
class Workforce private constructor(private val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val disk = Executors.newSingleThreadExecutor()
    private val teamFile = File(app.filesDir, TEAM_FILE)
    private val runsFile = File(app.filesDir, "workforce-runs.json")
    private val teamDirty = AtomicBoolean(false)
    private val runsDirty = AtomicBoolean(false)

    val settings = PrefsDeviceSettings(app)
    val secrets = KeystoreSecretStore(app)
    val gateway: ModelGateway = DefaultModelGateway()
    val mcp = McpClient(BuildConfig.VERSION_NAME)

    val teams: TeamStore = TeamStore(loadTeam()) {
        teamDirty.set(true)
        disk.execute { if (teamDirty.getAndSet(false)) write(teamFile, teams.team.toFileText()) }
    }

    val runs: RunStore = RunStore(loadRuns()) {
        runsDirty.set(true)
        disk.execute { if (runsDirty.getAndSet(false)) write(runsFile, RunsJson.encode(runs.runs)) }
    }

    val engine = Engine(
        teams, runs, settings, secrets, gateway, mcp,
        RoomPlannerPort(PlannerDatabase.get(app).plannerDao()),
    )
    val dispatcher = Dispatcher(engine, scope)

    private var loop: Job? = null

    init {
        runs.failInterrupted(Instant.now())
    }

    private fun loadTeam(): Team {
        if (!teamFile.exists()) return Team()
        return try {
            Team.from(Json.parseToJsonElement(teamFile.readText()) as JsonObject)
        } catch (e: Exception) {
            // Keep the unreadable file aside instead of overwriting it.
            runCatching { teamFile.copyTo(File(app.filesDir, "$TEAM_FILE.unreadable"), overwrite = true) }
            Team()
        }
    }

    private fun loadRuns() = if (runsFile.exists()) RunsJson.decode(runCatching { runsFile.readText() }.getOrDefault("[]")) else emptyList()

    private fun write(file: File, text: String) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
        }
    }

    /** While the app is open: schedules and the board are checked every 15 s when this device runs agents. */
    @Synchronized
    fun onForeground() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                tickNow()
                delay(TICK_MS)
            }
        }
    }

    @Synchronized
    fun onBackground() {
        loop?.cancel()
        loop = null
    }

    suspend fun tickNow(): List<Job> {
        if (!settings.runOnThisDevice) return emptyList()
        return runCatching { dispatcher.tickSchedules() + dispatcher.tickBoard() }.getOrDefault(emptyList())
    }

    fun kick() { scope.launch { tickNow() } }

    /** Registers or cancels the 15-minute background job to match "Run agents on this device". */
    fun syncBackgroundWork() {
        val manager = WorkManager.getInstance(app)
        if (settings.runOnThisDevice) {
            val request = PeriodicWorkRequestBuilder<BackgroundWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            manager.cancelUniqueWork(WORK_NAME)
        }
    }

    /** Runs due schedules and the dispatcher once, then waits (up to 8 minutes) for what it started. */
    class BackgroundWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val workforce = get(applicationContext)
            if (!workforce.settings.runOnThisDevice) return Result.success()
            withTimeoutOrNull(8 * 60_000L) {
                repeat(3) {
                    val jobs = workforce.tickNow()
                    if (jobs.isEmpty()) return@withTimeoutOrNull
                    jobs.joinAll()
                }
            }
            return Result.success()
        }
    }

    companion object {
        const val TEAM_FILE = "workforce.json"
        const val WORK_NAME = "workforce-background"
        const val TICK_MS = 15_000L

        @Volatile private var instance: Workforce? = null

        fun get(context: Context): Workforce = instance ?: synchronized(this) {
            instance ?: Workforce(context.applicationContext).also { instance = it }
        }
    }
}
