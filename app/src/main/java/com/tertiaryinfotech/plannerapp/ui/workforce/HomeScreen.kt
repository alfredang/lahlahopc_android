package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.PlannerViewModel
import com.tertiaryinfotech.plannerapp.logic.KeyReminders
import com.tertiaryinfotech.plannerapp.logic.OpportunityScan
import com.tertiaryinfotech.plannerapp.ui.TAB_PROJECTS
import com.tertiaryinfotech.plannerapp.ui.TAB_TASKS
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_AGENT
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_HUMAN
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import java.time.ZoneId

/**
 * The home page: three numbers, the organisation chart, key reminders and key opportunities.
 * The numbers and the reminders come from the phone's own data; only the opportunity scan
 * asks a model, and only when the owner taps its button.
 */
@Composable
fun HomeSection(
    vm: WorkforceViewModel,
    planner: PlannerViewModel,
    team: Team,
    runs: List<RunRecord>,
    open: (Page) -> Unit,
    onTeam: () -> Unit,
    onTab: (Int) -> Unit,
) {
    val items by planner.activeItems.collectAsState()
    val projects by planner.projects.collectAsState()
    val agents = team.members.count { it.isAgent && it.enabled }
    val pending = items.count { it.isPendingTask }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiTile(agents, "AI agents", Modifier.weight(1f), onTeam)
            KpiTile(projects.size, "Projects", Modifier.weight(1f)) { onTab(TAB_PROJECTS) }
            KpiTile(pending, "Pending tasks", Modifier.weight(1f)) { onTab(TAB_TASKS) }
        }

        Group("Organisation chart") {
            if (team.members.isEmpty()) {
                Text(
                    "No team yet. A team is agents and people, an org chart, and a way of working together.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { vm.createStarter() }) { Text("Create a starter team") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { open(Page.MemberEdit(null, KIND_AGENT)) }) { Text("Add an agent") }
                    TextButton(onClick = { open(Page.MemberEdit(null, KIND_HUMAN)) }) { Text("Add a person") }
                }
            } else {
                OrgChart(team) { open(Page.MemberEdit(it, KIND_AGENT)) }
                Text(
                    "Tap a member to edit them. \"Reports to\" in the editor moves them in the chart.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Group("Key reminders") {
            val lines = KeyReminders.lines(items, System.currentTimeMillis(), ZoneId.systemDefault())
            if (lines.isEmpty()) {
                Text(KeyReminders.EMPTY, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
        }

        OpportunitiesCard(vm, team, runs) { open(Page.RunDetail(it)) }
    }
}

/** One number with its label. The whole tile is the button. */
@Composable
private fun KpiTile(value: Int, label: String, modifier: Modifier, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The latest answer to the opportunity scan, and the button that asks for a new one.
 * A scan is an ordinary run of the coordinator; this card only finds it again by its marker.
 */
@Composable
private fun OpportunitiesCard(vm: WorkforceViewModel, team: Team, runs: List<RunRecord>, openRun: (String) -> Unit) {
    // The history is newest first.
    val scans = runs.filter { it.parentRunId == null && OpportunityScan.isScan(it.input) }
    val latest = scans.firstOrNull()
    val result = scans.firstOrNull { it.status == RunRecord.SUCCEEDED && it.output.isNotBlank() }
    val running = latest?.status == RunRecord.RUNNING
    val coordinator = Org.coordinator(team)

    Group("Key opportunities") {
        if (result != null) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { openRun(result.id) },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // One Text per line, so a long first line cannot push the others out.
                OpportunityScan.preview(result.output).lines().forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "Scanned ${shortTime(result.endedAt ?: result.startedAt)}. Tap to open the run.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (!running) {
            Text(OpportunityScan.EMPTY, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (running) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("${coordinator?.name ?: "The team"} is scanning…", style = MaterialTheme.typography.bodyMedium)
            }
        } else if (latest?.status == RunRecord.FAILED && latest.error.isNotBlank()) {
            Text(
                latest.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.clickable(role = Role.Button) { openRun(latest.id) },
            )
        }
        Button(onClick = { vm.scanOpportunities() }, enabled = !running) {
            Text(if (result != null) "Scan again" else "Ask ${coordinator?.name ?: "your team"} to scan")
        }
    }
}
