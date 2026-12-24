package com.tertiaryinfotech.plannerapp.ui.workforce

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpClient
import com.tertiaryinfotech.plannerapp.workforce.model.Connector
import com.tertiaryinfotech.plannerapp.workforce.model.Skill
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import kotlinx.coroutines.launch

/** Connectors: remote MCP servers (Streamable HTTP) whose tools agents may use. */
@Composable
fun ConnectorsSection(vm: WorkforceViewModel, team: Team, open: (String?) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(
                "A connector is a remote MCP server. Its tools become available to the agents you switch it on for.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item { FilledTonalButton(onClick = { open(null) }) { Text("Add connector") } }
        items(team.connectors, key = { it.id }) { c ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth().clickable { open(c.id) }) {
                Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name.ifBlank { "Unnamed connector" }, fontWeight = FontWeight.SemiBold)
                        Text(c.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val users = team.members.count { c.id in it.connectorIds }
                        Text("Used by $users ${if (users == 1) "agent" else "agents"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = c.enabled, onCheckedChange = { vm.saveConnector(c.copy(enabled = it), null) })
                }
            }
        }
    }
}

@Composable
fun ConnectorEditor(vm: WorkforceViewModel, team: Team, id: String?, onDone: () -> Unit) {
    val existing = remember(id) { team.connectors.firstOrNull { it.id == id } }
    var c by remember(id) { mutableStateOf(existing ?: Connector()) }
    var token by remember(id) { mutableStateOf("") }
    var clearToken by remember(id) { mutableStateOf(false) }
    val hasToken = vm.secretsVersion.let { vm.hasSecret(SecretStore.connectorToken(c.id)) } && !clearToken
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val urlOk = c.url.startsWith("https://") || c.url.startsWith("http://")

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this connector?") },
            text = { Text("Agents that use it lose its tools.") },
            confirmButton = { TextButton(onClick = { deleting = false; vm.deleteConnector(c.id); onDone() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }

    EditorPage(
        if (existing == null) "New connector" else c.name.ifBlank { "Connector" }, onDone,
        onSave = { vm.saveConnector(c.copy(name = c.name.trim(), url = c.url.trim()), if (token.isNotEmpty()) token else if (clearToken) "" else null); onDone() },
        saveEnabled = c.name.isNotBlank() && urlOk,
    ) {
        Group(null) {
            OutlinedTextField(c.name, { c = c.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                supportingText = { if (c.name.isNotBlank()) Text("Tools are named ${McpClient.slug(c.name)}__<tool>") })
            OutlinedTextField(c.url, { c = c.copy(url = it.trim()) }, label = { Text("Server address") }, placeholder = { Text("https://mcp.example.com/mcp") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                token, { token = it; clearToken = false }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(if (hasToken) "Access token (saved on this phone)" else "Access token (optional)") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                supportingText = { Text("Sent as a bearer token. Kept on this phone only, never in the team file.") },
            )
            if (hasToken && token.isEmpty()) TextButton(onClick = { clearToken = true }) { Text("Remove the saved token") }
            SwitchRow("Enabled", c.enabled, { c = c.copy(enabled = it) })
        }
        Group("Test") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    enabled = urlOk && !testing,
                    onClick = {
                        testing = true; result = null
                        scope.launch {
                            vm.testConnector(c, token).fold(
                                { tools -> failed = false; result = "Connected. ${tools.size} ${if (tools.size == 1) "tool" else "tools"}: " + tools.joinToString(", ") { it.name } },
                                { e -> failed = true; result = e.message ?: "Could not reach the server." },
                            )
                            testing = false
                        }
                    },
                ) { Text("Test") }
                if (testing) CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
            }
            Text(
                result ?: "Connects to the server and lists its tools.",
                color = if (result != null && failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (existing != null) TextButton(onClick = { deleting = true }) { Text("Delete connector", color = MaterialTheme.colorScheme.error) }
    }
}

/** Skills: reusable instructions added to the prompt of each agent that has the skill. */
@Composable
fun SkillsSection(team: Team, open: (String?) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(
                "A skill is reusable instructions, for example a house style. Switch it on per agent in the member editor.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item { FilledTonalButton(onClick = { open(null) }) { Text("Add skill") } }
        items(team.skills, key = { it.id }) { s ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), modifier = Modifier.fillMaxWidth().clickable { open(s.id) }) {
                Column(Modifier.padding(14.dp)) {
                    Text(s.name.ifBlank { "Unnamed skill" }, fontWeight = FontWeight.SemiBold)
                    if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val users = team.members.count { s.id in it.skillIds }
                    Text("Used by $users ${if (users == 1) "agent" else "agents"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SkillEditor(vm: WorkforceViewModel, team: Team, id: String?, onDone: () -> Unit) {
    val existing = remember(id) { team.skills.firstOrNull { it.id == id } }
    var s by remember(id) { mutableStateOf(existing ?: Skill()) }
    var deleting by remember { mutableStateOf(false) }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this skill?") },
            text = { Text("It is removed from every agent that has it.") },
            confirmButton = { TextButton(onClick = { deleting = false; vm.deleteSkill(s.id); onDone() }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }

    EditorPage(
        if (existing == null) "New skill" else s.name.ifBlank { "Skill" }, onDone,
        onSave = { vm.saveSkill(s.copy(name = s.name.trim(), description = s.description.trim())); onDone() },
        saveEnabled = s.name.isNotBlank(),
    ) {
        Group(null) {
            OutlinedTextField(s.name, { s = s.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(s.description, { s = s.copy(description = it) }, label = { Text("One-line description") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(s.instructions, { s = s.copy(instructions = it) }, label = { Text("Instructions (markdown)") }, minLines = 6, modifier = Modifier.fillMaxWidth())
        }
        if (existing != null) TextButton(onClick = { deleting = true }) { Text("Delete skill", color = MaterialTheme.colorScheme.error) }
    }
}
