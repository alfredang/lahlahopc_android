package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_AGENT
import com.tertiaryinfotech.plannerapp.workforce.model.KIND_HUMAN

/** The text the spec fixes for the one-time notice before the first model call. */
const val CONSENT_TEXT = "Agents send the task, their instructions and tool results to the model provider you choose " +
    "(Claude, OpenAI, DeepSeek, GLM, Kimi or OpenRouter) using your own API key. Nothing is sent to Tertiary Infotech."

sealed interface Page {
    data object Home : Page
    data class MemberEdit(val id: String?, val kind: String) : Page
    data class RunDetail(val id: String) : Page
    data class CardEdit(val id: String) : Page
    data class ConnectorEdit(val id: String?) : Page
    data class SkillEdit(val id: String?) : Page
}

private val SECTIONS = listOf("Team", "Org chart", "Work", "Runs", "Connectors", "Skills", "Settings")

/** The Workforce tab: the team, the org chart, giving work, run history, connectors, skills and settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkforceScreen(onReport: (String) -> Unit, vm: WorkforceViewModel = viewModel()) {
    val team by vm.team.collectAsState()
    val runs by vm.runs.collectAsState()
    var section by rememberSaveable { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<Page>(Page.Home) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    if (vm.showConsent) {
        AlertDialog(
            onDismissRequest = { vm.answerConsent(false) },
            title = { Text("Before agents run") },
            text = { Text(CONSENT_TEXT) },
            confirmButton = { TextButton(onClick = { vm.answerConsent(true) }) { Text("Agree") } },
            dismissButton = { TextButton(onClick = { vm.answerConsent(false) }) { Text("Not now") } },
        )
    }

    val home = { page = Page.Home }
    when (val p = page) {
        is Page.MemberEdit -> { MemberEditor(vm, team, p.id, p.kind, home); return }
        is Page.RunDetail -> { RunDetailPage(team, runs, p.id, home, onReport) { page = Page.RunDetail(it) }; return }
        is Page.CardEdit -> { CardEditor(vm, team, p.id, home, onReport); return }
        is Page.ConnectorEdit -> { ConnectorEditor(vm, team, p.id, home); return }
        is Page.SkillEdit -> { SkillEditor(vm, team, p.id, home); return }
        Page.Home -> Unit
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(title = { Text("Workforce") })
                ScrollableTabRow(selectedTabIndex = section, edgePadding = 8.dp) {
                    SECTIONS.forEachIndexed { i, name ->
                        Tab(selected = section == i, onClick = { section = i }, text = { Text(name, maxLines = 1) })
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val needsTeam = section <= 2 && team.members.isEmpty()
            if (needsTeam) {
                EmptyState(
                    Icons.Filled.Groups, "No team yet",
                    "A team is agents and people, an org chart, and a way of working together. Start with a ready-made team or add your first member.",
                ) {
                    Button(onClick = { vm.createStarter() }) { Text("Create a starter team") }
                    OutlinedButton(onClick = { page = Page.MemberEdit(null, KIND_AGENT) }) { Text("Add an agent") }
                    TextButton(onClick = { page = Page.MemberEdit(null, KIND_HUMAN) }) { Text("Add a person") }
                }
            } else when (section) {
                0 -> TeamSection(vm, team) { page = it }
                1 -> OrgChartSection(team) { page = Page.MemberEdit(it, KIND_AGENT) }
                2 -> WorkSection(vm, team, runs) { page = it }
                3 -> RunsSection(vm, team, runs) { page = Page.RunDetail(it) }
                4 -> ConnectorsSection(vm, team) { page = Page.ConnectorEdit(it) }
                5 -> SkillsSection(team) { page = Page.SkillEdit(it) }
                else -> SettingsSection(vm, team)
            }
        }
    }
}
