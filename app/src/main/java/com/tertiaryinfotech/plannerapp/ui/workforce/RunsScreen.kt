package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.model.Team

private val ORIGINS = mapOf(
    "chat" to "Chat", "task" to "Task", "schedule" to "Schedule", "webhook" to "Webhook",
    "card" to "Card", "delegate" to "Delegated", "message" to "Message",
)

private fun memberName(team: Team, run: RunRecord) = team.member(run.memberId)?.name ?: "Former member"

@Composable
fun RunRow(team: Team, run: RunRecord, all: List<RunRecord>, onClick: () -> Unit) {
    val children = all.count { it.parentRunId == run.id }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(memberName(team, run), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Pill(ORIGINS[run.origin] ?: run.origin)
                Spacer(Modifier.weight(1f))
                StatusPill(run.status)
            }
            Text(run.input, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(
                shortTime(run.startedAt) + (if (run.steps.isNotEmpty()) " · ${run.steps.size} ${if (run.steps.size == 1) "step" else "steps"}" else "") +
                    (if (children > 0) " · $children ${if (children == 1) "hand-off" else "hand-offs"}" else ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Runs: the history, newest first. Hand-offs are shown inside the run that made them. */
@Composable
fun RunsSection(vm: WorkforceViewModel, team: Team, runs: List<RunRecord>, open: (String) -> Unit) {
    val top = runs.filter { it.parentRunId == null }
    if (top.isEmpty()) {
        EmptyState(Icons.Filled.History, "No runs yet", "Each time an agent works, the run is kept here with its steps and hand-offs. The last 200 are kept on this phone.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(top, key = { it.id }) { run -> RunRow(team, run, runs) { open(run.id) } }
        item { TextButton(onClick = { vm.clearRuns() }) { Text("Clear run history") } }
    }
}

@Composable
fun RunDetailPage(team: Team, runs: List<RunRecord>, id: String, onBack: () -> Unit, onReport: (String) -> Unit, open: (String) -> Unit) {
    val run = runs.firstOrNull { it.id == id }
    if (run == null) { LaunchedEffect(Unit) { onBack() }; return }
    EditorPage("Run · ${memberName(team, run)}", onBack) {
        RunBody(team, runs, run, 0, onReport)
    }
}

@Composable
private fun RunBody(team: Team, runs: List<RunRecord>, run: RunRecord, depth: Int, onReport: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MemberAvatar(team.member(run.memberId), 32)
            Column(Modifier.weight(1f)) {
                Text(memberName(team, run), fontWeight = FontWeight.SemiBold)
                Text(
                    (ORIGINS[run.origin] ?: run.origin) + " · " + shortTime(run.startedAt) + (run.endedAt?.let { " to " + shortTime(it).substringAfter(", ") } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusPill(run.status)
        }
        Labelled(if (depth == 0) "Task" else "Asked") { Text(run.input) }
        if (run.error.isNotBlank()) {
            Text(
                run.error, color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(12.dp),
            )
        }
        if (run.steps.isNotEmpty()) Labelled("Steps") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { run.steps.forEach { StepLine(it.kind, it.title, it.detail) } }
        }
        // The history is newest first; reversing before the stable sort keeps same-second hand-offs in the order they happened.
        val children = runs.filter { it.parentRunId == run.id }.asReversed().sortedBy { it.startedAt }
        if (children.isNotEmpty()) Labelled(if (children.size == 1) "Hand-off" else "Hand-offs") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                children.forEach { child ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
                        Spacer(Modifier.width(10.dp))
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.weight(1f)) {
                            Box(Modifier.padding(12.dp)) { RunBody(team, runs, child, depth + 1, onReport) }
                        }
                    }
                }
            }
        }
        if (run.output.isNotBlank()) Labelled(if (depth == 0) "Answer" else "Reply") {
            SelectionContainer { Text(run.output) }
        }
        if (depth == 0 && run.status != RunRecord.RUNNING) {
            TextButton(onClick = { onReport("Run ${run.id}") }) { Text("Report a problem with this answer") }
        }
    }
}

@Composable
private fun Labelled(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        GroupLabel(label)
        content()
    }
}

@Composable
private fun StepLine(kind: String, title: String, detail: String) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            when (kind) {
                RunRecord.STEP_HANDOFF -> Icons.AutoMirrored.Filled.CallSplit
                RunRecord.STEP_NOTE -> Icons.AutoMirrored.Filled.Notes
                else -> Icons.Filled.Build
            },
            contentDescription = kind, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp).size(18.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (detail.isNotBlank()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
