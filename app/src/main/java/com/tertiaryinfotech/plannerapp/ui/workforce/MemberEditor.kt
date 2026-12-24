package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.engine.WebhookSender
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_AGENT
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_HUMAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.ModelRef
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Schedule
import com.tertiaryinfotech.plannerapp.workforce.model.Schedules
import com.tertiaryinfotech.plannerapp.workforce.model.TOOL_BOARD
import com.tertiaryinfotech.plannerapp.workforce.model.TOOL_PLANNER
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.Webhook
import com.tertiaryinfotech.plannerapp.workforce.model.iso
import com.tertiaryinfotech.plannerapp.workforce.provider.ClaudeModels
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

const val INCOMING_NOTE = "Incoming webhooks run on the desktop apps (Mac and Windows). " +
    "This phone keeps the webhook in the team file but does not listen for it."

private fun List<String>.toggle(id: String, on: Boolean): List<String> = if (on) (this + id).distinct() else this - id

/** The member editor: identity, instructions, model, tools, skills, schedules, webhooks, contact. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberEditor(vm: WorkforceViewModel, team: Team, id: String?, newKind: String, onDone: () -> Unit) {
    val existing = remember(id) { team.member(id) }
    val initial = remember(id) {
        existing ?: Member(kind = newKind, managerId = if (newKind == KIND_AGENT) Org.coordinator(team)?.id else null)
    }
    var m by remember(id) { mutableStateOf(initial) }
    var coordinator by remember(id) { mutableStateOf(team.coordinatorId == initial.id) }
    var secrets by remember(id) { mutableStateOf(mapOf<String, String?>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var editingSchedule by remember { mutableStateOf<Schedule?>(null) }
    var editingWebhook by remember { mutableStateOf<Webhook?>(null) }
    val others = team.members.filter { it.id != m.id }

    error?.let { text ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Not saved") }, text = { Text(text) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } },
        )
    }
    editingSchedule?.let { s ->
        ScheduleDialog(s, onDismiss = { editingSchedule = null }) { saved ->
            m = m.copy(schedules = if (m.schedules.any { it.id == saved.id }) m.schedules.map { if (it.id == saved.id) saved else it } else m.schedules + saved)
            editingSchedule = null
        }
    }
    editingWebhook?.let { w ->
        val stored = vm.secretsVersion.let { vm.hasSecret(SecretStore.webhookSecret(w.id)) }
        WebhookDialog(w, hasSecret = if (secrets.containsKey(w.id)) !secrets[w.id].isNullOrEmpty() else stored, onDismiss = { editingWebhook = null }) { saved, secret ->
            m = m.copy(webhooks = if (m.webhooks.any { it.id == saved.id }) m.webhooks.map { if (it.id == saved.id) saved else it } else m.webhooks + saved)
            if (secret != null) secrets = secrets + (saved.id to secret)
            editingWebhook = null
        }
    }

    fun save() {
        val named = m.copy(name = m.name.trim(), role = m.role.trim())
        if (named.name.isEmpty()) { error = "Give this member a name."; return }
        val problem = vm.saveMember(named, if (named.isAgent) coordinator else false, secrets)
        if (problem != null) error = problem else onDone()
    }

    EditorPage(if (existing == null) (if (m.isAgent) "New agent" else "New person") else m.name.ifBlank { "Member" }, onDone, onSave = ::save) {
        Group("Identity") {
            OutlinedTextField(m.name, { m = m.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(m.role, { m = m.copy(role = it) }, label = { Text("Role") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(KIND_AGENT to "Agent", KIND_HUMAN to "Human").forEachIndexed { i, (kind, label) ->
                    SegmentedButton(selected = m.kind == kind, onClick = { m = m.copy(kind = kind) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            ChoiceField(
                "Reports to", listOf<Member?>(null) + others, team.member(m.managerId),
                { it?.let { o -> if (o.role.isBlank()) o.name else "${o.name} (${o.role})" } ?: "No one (top of the chart)" },
                { m = m.copy(managerId = it?.id) },
            )
            if (existing != null) Org.managerError(team, m.id, m.managerId)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            SwitchRow("Enabled", m.enabled, { m = m.copy(enabled = it) }, "A disabled member gets no work and is dimmed in the chart.")
            if (m.isAgent) SwitchRow("Coordinator", coordinator, { coordinator = it }, "Gets the team's tasks in Hub & Spoke and sorts new board cards.")
        }

        if (m.isAgent) {
            Group("Instructions") {
                OutlinedTextField(
                    m.systemPrompt, { m = m.copy(systemPrompt = it) }, label = { Text("What this agent does and how") },
                    minLines = 4, modifier = Modifier.fillMaxWidth(),
                )
            }
            ModelGroup(vm, m.model) { m = m.copy(model = it) }
            Group("Tools") {
                SwitchRow("Planner", TOOL_PLANNER in m.builtinTools, { m = m.copy(builtinTools = m.builtinTools.toggle(TOOL_PLANNER, it)) }, "Read your to-dos and appointments, and add new ones.")
                SwitchRow("Team board", TOOL_BOARD in m.builtinTools, { m = m.copy(builtinTools = m.builtinTools.toggle(TOOL_BOARD, it)) }, "List, add and update cards on the Kanban board.")
                if (team.connectors.isEmpty()) {
                    Text("No connectors yet. Add MCP servers under Connectors to give agents more tools.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                team.connectors.forEach { c ->
                    SwitchRow(c.name.ifBlank { c.url }, c.id in m.connectorIds, { m = m.copy(connectorIds = m.connectorIds.toggle(c.id, it)) }, if (c.enabled) "Connector" else "Connector (turned off)")
                }
            }
            Group("Skills") {
                if (team.skills.isEmpty()) {
                    Text("No skills yet. A skill is reusable instructions added to an agent's prompt.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                team.skills.forEach { s ->
                    SwitchRow(s.name.ifBlank { "Unnamed skill" }, s.id in m.skillIds, { m = m.copy(skillIds = m.skillIds.toggle(s.id, it)) }, s.description.ifBlank { null })
                }
            }
            Group("Schedules") {
                m.schedules.forEach { s ->
                    ListLine(
                        s.name.ifBlank { "Schedule" },
                        Schedules.describe(s) + if (s.enabled) "" else " · off",
                        onClick = { editingSchedule = s },
                        onDelete = { m = m.copy(schedules = m.schedules.filter { it.id != s.id }) },
                    )
                }
                OutlinedButton(onClick = { editingSchedule = Schedule() }) { Text("Add schedule") }
                Text(
                    if (vm.runOnThisDevice) "Schedules run on this phone while the app is open, and about every 15 minutes in the background."
                    else "Schedules run on devices with \"Run agents on this device\" on. It is off on this phone (Workforce ▸ Settings).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Group("Webhooks") {
                m.webhooks.forEach { w ->
                    ListLine(
                        w.name.ifBlank { "Webhook" },
                        (if (w.direction == "in") "Incoming · runs on the desktop apps" else "Outgoing · ${w.url.ifBlank { "no address" }}") + if (w.enabled) "" else " · off",
                        onClick = { editingWebhook = w },
                        onDelete = { m = m.copy(webhooks = m.webhooks.filter { it.id != w.id }); secrets = secrets + (w.id to null) },
                    )
                }
                OutlinedButton(onClick = { editingWebhook = Webhook() }) { Text("Add webhook") }
            }
        } else {
            Group("Contact") {
                OutlinedTextField(m.contact, { m = m.copy(contact = it) }, label = { Text("Email or phone") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Agents hand work to a person by putting a card on the board for them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ListLine(title: String, subtitle: String, onClick: () -> Unit, onDelete: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete $title") }
    }
}

/** Provider, model (typed, picked from Claude's four, or loaded from the provider) and Claude's effort. */
@Composable
private fun ModelGroup(vm: WorkforceViewModel, model: ModelRef, onChange: (ModelRef) -> Unit) {
    val provider = Provider.of(model.provider) ?: Provider.ANTHROPIC
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var loaded by remember(model.provider) { mutableStateOf<List<String>?>(null) }
    var problem by remember(model.provider) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }

    if (picking) loaded?.let { ids ->
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("${provider.label} models") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (ids.isEmpty()) Text("The provider listed no models.")
                    ids.forEach { id ->
                        Text(id, Modifier.fillMaxWidth().clickable { onChange(model.copy(model = id)); picking = false }.padding(vertical = 12.dp))
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } },
        )
    }

    Group("Model") {
        ChoiceField("Provider", Provider.entries.toList(), provider, { it.label }, {
            if (it != provider) onChange(model.copy(provider = it.id, model = if (it == Provider.ANTHROPIC) ClaudeModels.DEFAULT else "", effort = ""))
        })
        OutlinedTextField(
            model.model, { onChange(model.copy(model = it.trim())) }, label = { Text("Model id") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            supportingText = { if (provider != Provider.ANTHROPIC) Text("Type a model id, or load the list from ${provider.label}.") },
        )
        if (provider == Provider.ANTHROPIC) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ClaudeModels.CHOICES.forEach { id ->
                    FilterChip(selected = model.model == id, onClick = { onChange(model.copy(model = id)) }, label = { Text(id) })
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                enabled = !loading,
                onClick = {
                    vm.withConsent {
                        loading = true; problem = null
                        scope.launch {
                            vm.loadModels(provider).fold({ loaded = it; picking = true }, { problem = it.message ?: "Could not load the models." })
                            loading = false
                        }
                    }
                },
            ) { Text("Load models") }
            if (loading) CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
        }
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (provider == Provider.ANTHROPIC) {
            ChoiceField("Effort", ClaudeModels.EFFORTS, model.effort, { if (it.isEmpty()) "Default (not sent)" else it }, { onChange(model.copy(effort = it)) })
        }
        if (vm.secretsVersion >= 0 && !vm.hasKey(provider)) {
            Text("No ${provider.label} API key on this phone yet. Add one in Workforce ▸ Settings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val KINDS = listOf("interval" to "Every N minutes", "daily" to "Daily", "weekly" to "Weekly", "cron" to "Cron")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleDialog(initial: Schedule, onDismiss: () -> Unit, onSave: (Schedule) -> Unit) {
    var s by remember { mutableStateOf(initial) }
    var minutes by remember { mutableStateOf(initial.everyMinutes.toString()) }
    val candidate = s.copy(everyMinutes = minutes.toIntOrNull() ?: -1)
    val problem = Schedules.problem(candidate) ?: if (s.prompt.isBlank()) "Write what the agent should do." else null
    val next = if (Schedules.problem(candidate) == null) Schedules.nextRun(candidate.copy(lastRunAt = null), Instant.now(), ZoneId.systemDefault()) else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(s.name, { s = s.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s.prompt, { s = s.copy(prompt = it) }, label = { Text("Task for the agent") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                ChoiceField("Repeats", KINDS, KINDS.first { it.first == s.kind }, { it.second }, { s = s.copy(kind = it.first) })
                when (s.kind) {
                    "interval" -> OutlinedTextField(
                        minutes, { minutes = it.filter(Char::isDigit).take(5) }, label = { Text("Minutes (5 to 10080)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                    )
                    "cron" -> OutlinedTextField(
                        s.cron, { s = s.copy(cron = it) }, label = { Text("minute hour day month weekday") }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.fillMaxWidth(),
                    )
                    else -> {
                        OutlinedTextField(s.time, { s = s.copy(time = it) }, label = { Text("Time (24 h, HH:mm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (s.kind == "weekly") FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Schedules.DAY_NAMES.forEachIndexed { i, day ->
                                val n = i + 1
                                FilterChip(selected = n in s.weekdays, onClick = { s = s.copy(weekdays = if (n in s.weekdays) s.weekdays - n else (s.weekdays + n).sorted()) }, label = { Text(day) })
                            }
                        }
                    }
                }
                SwitchRow("Enabled", s.enabled, { s = s.copy(enabled = it) })
                Text(
                    problem ?: next?.let { "Next run: ${shortTime(iso(it))}" } ?: "",
                    color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(enabled = problem == null, onClick = { onSave(candidate.copy(name = s.name.trim())) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val EVENTS = listOf("run.succeeded" to "Run succeeded", "run.failed" to "Run failed")

/** `onSave`'s second value: null keeps the stored secret, "" removes it, anything else replaces it. */
@Composable
private fun WebhookDialog(initial: Webhook, hasSecret: Boolean, onDismiss: () -> Unit, onSave: (Webhook, String?) -> Unit) {
    var w by remember { mutableStateOf(initial) }
    var secret by remember { mutableStateOf("") }
    var clear by remember { mutableStateOf(false) }
    val out = w.direction != "in"
    val problem = when {
        out && !WebhookSender.allowed(w.url) -> "Use an https:// address (http://localhost is allowed for testing)."
        out && w.events.isEmpty() -> "Pick at least one event."
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Webhook") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(w.name, { w = w.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ChoiceField("Direction", listOf("out", "in"), if (out) "out" else "in", { if (it == "out") "Outgoing (tell another service)" else "Incoming (start a run)" }, { w = w.copy(direction = it) })
                if (out) {
                    OutlinedTextField(w.url, { w = w.copy(url = it.trim()) }, label = { Text("Address (https://…)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                    EVENTS.forEach { (id, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(id in w.events, { on -> w = w.copy(events = if (on) (w.events + id).distinct() else w.events - id) })
                            Text(label)
                        }
                    }
                    Text("Sent when a run this agent was given directly ends. With a secret, the request is signed in the X-LahLah-Signature header.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    OutlinedTextField(w.prompt, { w = w.copy(prompt = it) }, label = { Text("Instructions put before the incoming text") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    Text(INCOMING_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    secret, { secret = it; clear = false }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (hasSecret && !clear) "Secret (saved on this phone)" else "Secret (optional)") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { Text("Kept on this phone only. It is never written to the team file.") },
                )
                if (hasSecret && !clear && secret.isEmpty()) TextButton(onClick = { clear = true }) { Text("Remove the saved secret") }
                SwitchRow("Enabled", w.enabled, { w = w.copy(enabled = it) })
                if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = problem == null, onClick = { onSave(w.copy(name = w.name.trim()), if (secret.isNotEmpty()) secret else if (clear) "" else null) }) { Text("Done") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
