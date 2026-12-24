package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.model.Board
import com.tertiaryinfotech.plannerapp.workforce.model.CARD_STATUSES
import com.tertiaryinfotech.plannerapp.workforce.model.Card as BoardCard
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_A2A
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_HUB
import com.tertiaryinfotech.plannerapp.workforce.model.MODE_KANBAN
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Team

private val MODES = listOf(MODE_HUB to "Hub & Spoke", MODE_KANBAN to "Kanban", MODE_A2A to "A2A")

val STATUS_LABELS = mapOf(
    "triage" to "Triage", "todo" to "To do", "running" to "Running", "blocked" to "Blocked", "review" to "Review", "done" to "Done",
)

private fun who(m: Member?): String = m?.let { if (it.isHuman) "${it.name} (person)" else it.name } ?: ""

/** Work: the mode switch, the composer, and the board (Kanban) or the latest runs (Hub, A2A). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkSection(vm: WorkforceViewModel, team: Team, runs: List<RunRecord>, open: (Page) -> Unit) {
    var task by rememberSaveable { mutableStateOf("") }
    var targetId by rememberSaveable { mutableStateOf<String?>(null) }
    val coordinator = Org.coordinator(team)
    val agents = team.members.filter { it.isAgent && it.enabled }
    val kanban = team.mode == MODE_KANBAN

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                MODES.forEachIndexed { i, (mode, label) ->
                    SegmentedButton(
                        selected = team.mode == mode, onClick = { vm.update { it.copy(mode = mode) }; targetId = null },
                        shape = SegmentedButtonDefaults.itemShape(i, MODES.size),
                    ) { Text(label, maxLines = 1) }
                }
            }
            Text(
                when (team.mode) {
                    MODE_KANBAN -> "Tasks become cards. The coordinator sorts new cards and each agent works on the cards assigned to it."
                    MODE_A2A -> "You pick the agent. Every agent can message any other team member."
                    else -> "${coordinator?.name ?: "The coordinator"} gets the task, hands parts to direct reports and combines their answers."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(task, { task = it }, label = { Text("What should the team do?") }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth())
            if (team.mode == MODE_A2A) {
                ChoiceField("Give it to", agents, agents.firstOrNull { it.id == targetId } ?: coordinator ?: agents.firstOrNull(), { it?.name ?: "No agent" }, { targetId = it?.id })
            }
            if (kanban) {
                ChoiceField("Assign to", listOf<Member?>(null) + team.members.filter { it.enabled }, team.member(targetId), { if (it == null) "No one (the coordinator sorts it)" else who(it) }, { targetId = it?.id })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = task.isNotBlank(), onClick = { vm.submit(task, targetId); task = "" }) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (kanban) "Add to board" else "Run")
                }
            }
            if (kanban && !vm.runOnThisDevice) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text("Agents pick up cards on devices with \"Run agents on this device\" on. It is off on this phone.", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.withConsent { vm.changeRunOnThisDevice(true) } }) { Text("Turn on for this phone") }
                    }
                }
            }
        }

        if (kanban) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CARD_STATUSES.forEach { status ->
                    val cards = team.cards.filter { it.status == status }.sortedByDescending { it.updatedAt }
                    Column(Modifier.width(176.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(STATUS_LABELS[status] ?: status, fontWeight = FontWeight.SemiBold)
                            Pill(cards.size.toString())
                        }
                        if (cards.isEmpty()) {
                            Text("No cards", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                        }
                        cards.forEach { card -> CardTile(team, card) { open(Page.CardEdit(card.id)) } }
                    }
                }
            }
        } else {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GroupLabel("Latest runs", Modifier.padding(start = 4.dp))
                val latest = runs.filter { it.parentRunId == null }.take(6)
                if (latest.isEmpty()) {
                    Text("Nothing has run yet. Give the team a task above.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
                }
                latest.forEach { run -> RunRow(team, run, runs) { open(Page.RunDetail(run.id)) } }
            }
        }
    }
}

@Composable
private fun CardTile(team: Team, card: BoardCard, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(card.title.ifBlank { "Untitled card" }, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(
                (team.member(card.assigneeId)?.let { who(it) } ?: "Unassigned") + " · " + card.id8,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (card.status == "running" && card.runningOn.isNotBlank()) {
                Text("Running on ${card.runningOn}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            card.comments.lastOrNull()?.let {
                Text("${Board.who(team, it.by)}: ${it.text}", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** A card opened from the board: edit, move to any status, reassign, comment, delete. */
@Composable
fun CardEditor(vm: WorkforceViewModel, team: Team, id: String, onDone: () -> Unit, onReport: (String) -> Unit) {
    val card = team.cards.firstOrNull { it.id == id }
    if (card == null) { LaunchedEffect(Unit) { onDone() }; return }
    var title by remember(id) { mutableStateOf(card.title) }
    var detail by remember(id) { mutableStateOf(card.detail) }
    var comment by remember(id) { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this card?") },
            confirmButton = { TextButton(onClick = { deleting = false; vm.deleteCard(id); onDone() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }

    EditorPage(
        "Card ${card.id8}", onDone,
        onSave = { vm.changeCard(id) { it.copy(title = title.trim(), detail = detail.trim()) }; onDone() },
        saveEnabled = title.isNotBlank(),
    ) {
        Group(null) {
            OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(detail, { detail = it }, label = { Text("Detail") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            ChoiceField("Status", CARD_STATUSES, card.status, { STATUS_LABELS[it] ?: it }, { s -> vm.changeCard(id) { it.copy(status = s, runningOn = if (s == "running") it.runningOn else "") } })
            ChoiceField("Assigned to", listOf<Member?>(null) + team.members, team.member(card.assigneeId), { if (it == null) "No one" else who(it) }, { m -> vm.changeCard(id) { it.copy(assigneeId = m?.id) } })
            Text(
                "Added by ${Board.who(team, card.createdBy)} · ${shortTime(card.createdAt)}" + if (card.runningOn.isNotBlank()) " · running on ${card.runningOn}" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (card.result.isNotBlank()) {
            Group("Result") {
                SelectionContainer { Text(card.result) }
                TextButton(onClick = { onReport("Card ${card.id8}: ${card.title}") }) { Text("Report a problem with this answer") }
            }
        }
        Group("Comments") {
            if (card.comments.isEmpty()) Text("No comments yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            card.comments.forEach { c ->
                Column {
                    Text("${Board.who(team, c.by)} · ${shortTime(c.at)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(c.text)
                }
            }
            OutlinedTextField(comment, { comment = it }, label = { Text("Add a comment") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(enabled = comment.isNotBlank(), onClick = { vm.commentCard(id, comment); comment = "" }) { Text("Comment") }
        }
        TextButton(onClick = { deleting = true }) { Text("Delete card", color = MaterialTheme.colorScheme.error) }
    }
}
