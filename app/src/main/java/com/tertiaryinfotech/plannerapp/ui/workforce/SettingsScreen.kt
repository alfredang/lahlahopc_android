package com.tertiaryinfotech.plannerapp.ui.workforce

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.Org
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import kotlinx.coroutines.launch

private const val MAX_IMPORT_BYTES = 8 * 1024 * 1024

private fun readText(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readBytes()
        if (bytes.size > MAX_IMPORT_BYTES) null else String(bytes, Charsets.UTF_8)
    }
}.getOrNull()

/** Settings: company, model providers, how agents run on this phone, consent, and the team file. */
@Composable
fun SettingsSection(vm: WorkforceViewModel, team: Team) {
    val context = LocalContext.current
    var provider by remember { mutableStateOf<Provider?>(null) }
    var importProblem by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Team?>(null) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val ok = runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(vm.exportText().toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
            vm.say(if (ok) "Team file saved." else "The team file could not be saved there.")
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = readText(context, uri)
            if (text == null) importProblem = "That file could not be read."
            else vm.parseImport(text).fold({ pending = it }, { importProblem = it.message ?: "That is not a team file." })
        }
    }

    provider?.let { ProviderDialog(vm, it) { provider = null } }
    importProblem?.let { text ->
        AlertDialog(
            onDismissRequest = { importProblem = null },
            title = { Text("Not imported") },
            text = { Text("$text Nothing was changed.") },
            confirmButton = { TextButton(onClick = { importProblem = null }) { Text("OK") } },
        )
    }
    pending?.let { incoming ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Replace the team?") },
            text = {
                Text(
                    "This replaces the ${count(team.members.size, "member")} and ${count(team.cards.size, "card")} on this phone with the " +
                        "${count(incoming.members.size, "member")} and ${count(incoming.cards.size, "card")} in the file. " +
                        "API keys, tokens and run history stay as they are.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.applyImport(incoming); pending = null }) { Text("Replace") } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Group("Company") {
            OutlinedTextField(team.company.name, { v -> vm.update { it.copy(company = it.company.copy(name = v)) } }, label = { Text("Company name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(team.company.mission, { v -> vm.update { it.copy(company = it.company.copy(mission = v)) } }, label = { Text("Mission") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            val agents = team.members.filter { it.isAgent && it.enabled }
            val auto = Org.coordinator(team.copy(coordinatorId = null))
            ChoiceField(
                "Coordinator", listOf<Member?>(null) + agents, team.member(team.coordinatorId),
                { it?.name ?: "Automatic" + (auto?.let { a -> " (${a.name})" } ?: "") },
                { m -> vm.update { it.copy(coordinatorId = m?.id) } },
            )
        }

        Group("Model providers") {
            Text("Agents call the provider you choose with your own API key. Keys are encrypted on this phone and never leave it except to that provider.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Provider.entries.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { provider = p }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.label, style = MaterialTheme.typography.bodyLarge)
                        val custom = vm.secretsVersion.let { vm.baseUrlOverride(p) }
                        if (custom.isNotEmpty()) Text(custom, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (vm.secretsVersion >= 0 && vm.hasKey(p)) Pill("Key saved", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer) else Pill("No key")
                }
            }
        }

        Group("Agents on this phone") {
            SwitchRow(
                "Run agents on this device", vm.runOnThisDevice, { on -> if (on) vm.withConsent { vm.changeRunOnThisDevice(true) } else vm.changeRunOnThisDevice(false) },
                "Schedules and board cards are checked every 15 seconds while the app is open, and about every 15 minutes in the background when Android allows it.",
            )
            SwitchRow(
                "Review before done", team.reviewBeforeDone, { v -> vm.update { it.copy(reviewBeforeDone = v) } },
                "Finished cards stop in Review until a person moves them to Done.",
            )
        }

        Group("Consent") {
            Text(CONSENT_TEXT, style = MaterialTheme.typography.bodyMedium)
            Text(if (vm.consent) "You agreed on this phone." else "Not agreed yet. Agents will not call a model.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (vm.consent) OutlinedButton(onClick = { vm.withdrawConsent() }) { Text("Withdraw consent") }
            else OutlinedButton(onClick = { vm.askConsent() }) { Text("Review and agree") }
        }

        Group("Incoming webhooks") {
            Text("Incoming webhooks start a run from another service. They run on the desktop apps (Mac and Windows) only. Outgoing webhooks work on this phone.", style = MaterialTheme.typography.bodyMedium)
        }

        Group("Team file") {
            Text("The team file (workforce.json) holds members, connectors, skills and cards. Every LahLah OPC app reads the same file. Keys and tokens are never in it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { exporter.launch("workforce.json") }) { Text("Export team file") }
                OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Import team file") }
            }
            if (team.members.isEmpty()) OutlinedButton(onClick = { vm.createStarter() }) { Text("Create a starter team") }
        }
    }
}

private fun count(n: Int, noun: String) = "$n ${if (n == 1) noun else noun + "s"}"

@Composable
private fun ProviderDialog(vm: WorkforceViewModel, p: Provider, onDismiss: () -> Unit) {
    val hadKey = remember { vm.hasKey(p) }
    var key by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(vm.baseUrlOverride(p)) }
    var removed by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun store() {
        if (key.isNotBlank()) vm.setKey(p, key) else if (removed) vm.setKey(p, null)
        vm.setBaseUrl(p, url)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(p.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    key, { key = it; removed = false }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(if (hadKey && !removed) "API key (saved, type to replace)" else "API key") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (hadKey && !removed && key.isEmpty()) TextButton(onClick = { removed = true }) { Text("Remove the saved key") }
                OutlinedTextField(
                    url, { url = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL") }, placeholder = { Text(p.defaultBaseUrl) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = { Text("Leave empty for ${p.defaultBaseUrl}") },
                )
                p.chinaBaseUrl?.let { china ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { url = "" }) { Text("International") }
                        TextButton(onClick = { url = china }) { Text("China endpoint") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        enabled = !testing,
                        onClick = {
                            store()
                            vm.withConsent {
                                testing = true; result = null
                                scope.launch {
                                    vm.loadModels(p).fold(
                                        { failed = false; result = "It works. ${it.size} ${if (it.size == 1) "model" else "models"} listed." },
                                        { failed = true; result = it.message ?: "The test failed." },
                                    )
                                    testing = false
                                }
                            }
                        },
                    ) { Text("Test") }
                    if (testing) CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                }
                result?.let { Text(it, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = { store(); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
