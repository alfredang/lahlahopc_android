package com.tertiaryinfotech.plannerapp.ui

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tertiaryinfotech.plannerapp.BuildConfig

private const val DEVELOPER_URL = "https://www.tertiaryinfotech.com"

/** House-style About screen: app card, developer card with link, and version row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: (() -> Unit)? = null) {
    val uri = LocalUriHandler.current
    Scaffold(topBar = { TopAppBar(title = { Text("About") }, navigationIcon = { BackArrow(onBack) }) }) { p ->
        Column(
            Modifier.fillMaxSize().padding(p).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Card {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("LahLah OPC", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(
                        "Run a One Person Company: a planner for your own to-dos and appointments, plus a " +
                            "workforce of AI agents you define. Give each agent a role, instructions, a model " +
                            "and tools, arrange them in an org chart, and hand the team work in Hub & Spoke, " +
                            "Kanban or agent-to-agent mode.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
            }

            Text(
                "DEVELOPER", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Card {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Tertiary Infotech Academy Pte. Ltd.", fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier.fillMaxWidth().clickable { uri.openUri(DEVELOPER_URL) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Language, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("tertiaryinfotech.com", textDecoration = TextDecoration.Underline)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Text(
                            "Privacy", textDecoration = TextDecoration.Underline,
                            modifier = Modifier.clickable { uri.openUri("$DEVELOPER_URL/privacy") },
                        )
                        Text(
                            "Terms", textDecoration = TextDecoration.Underline,
                            modifier = Modifier.clickable { uri.openUri("$DEVELOPER_URL/terms") },
                        )
                    }
                }
            }

            Text(
                "DATA & PRIVACY", fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Card {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Stored on this phone", fontWeight = FontWeight.Medium)
                    Text(
                        "Your planner, team, run history and API keys are kept on this phone. " +
                            "API keys are encrypted with the Android Keystore.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                    )
                    Text("What agents send", fontWeight = FontWeight.Medium)
                    Text(
                        "When an agent runs, the task, its instructions and tool results go to the model " +
                            "provider you chose (Claude, OpenAI, DeepSeek, GLM, Kimi or OpenRouter) with your " +
                            "own API key, and to the connectors and webhooks you set up. Nothing is sent to " +
                            "Tertiary Infotech.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                    )
                }
            }

            Card {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Version", fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
