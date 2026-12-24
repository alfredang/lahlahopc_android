package com.tertiaryinfotech.plannerapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.tertiaryinfotech.plannerapp.PlannerViewModel
import com.tertiaryinfotech.plannerapp.ui.workforce.WorkforceScreen

private data class Tab(val label: String, val icon: ImageVector)

private const val TAB_MORE = 4
private const val MORE_ARCHIVE = "archive"
private const val MORE_FEEDBACK = "feedback"
private const val MORE_ABOUT = "about"

/**
 * Root navigation. Five bottom tabs: the planner's three, the Workforce, and More
 * (Archive, Feedback, About), so no label has to be squeezed.
 */
@Composable
fun RootScreen(viewModel: PlannerViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(1) }
    var more by rememberSaveable { mutableStateOf<String?>(null) }
    var feedbackAbout by rememberSaveable { mutableStateOf("") }
    val tabs = listOf(
        Tab("Assistant", Icons.Filled.AutoAwesome),
        Tab("Plan", Icons.Filled.Checklist),
        Tab("Calendar", Icons.Filled.CalendarMonth),
        Tab("Workforce", Icons.Filled.Groups),
        Tab("More", Icons.Filled.MoreHoriz),
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { if (tab == i && i == TAB_MORE) more = null; tab = i },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label, maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
    ) { padding ->
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        Box(Modifier.fillMaxSize().padding(bottom).consumeWindowInsets(bottom)) {
            when (tab) {
                0 -> AssistantScreen(viewModel)
                1 -> PlannerScreen(viewModel)
                2 -> CalendarScreen(viewModel)
                3 -> WorkforceScreen(onReport = { about -> feedbackAbout = about; more = MORE_FEEDBACK; tab = TAB_MORE })
                else -> {
                    val back = { more = null }
                    if (more != null) BackHandler(onBack = back)
                    when (more) {
                        MORE_ARCHIVE -> ArchiveScreen(viewModel, onBack = back)
                        MORE_FEEDBACK -> FeedbackScreen(about = feedbackAbout, onBack = { feedbackAbout = ""; back() })
                        MORE_ABOUT -> AboutScreen(onBack = back)
                        else -> MoreScreen { more = it }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreScreen(open: (String) -> Unit) {
    val rows = listOf(
        Triple(MORE_ARCHIVE, "Archive", Icons.Filled.Inventory2) to "Finished to-dos and past appointments",
        Triple(MORE_FEEDBACK, "Feedback", Icons.AutoMirrored.Filled.Chat) to "Tell us what to fix or add",
        Triple(MORE_ABOUT, "About", Icons.Filled.Info) to "Version, privacy and terms",
    )
    Scaffold(topBar = { TopAppBar(title = { Text("More") }) }) { p ->
        Column(Modifier.fillMaxSize().padding(p).padding(16.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                rows.forEachIndexed { i, (row, hint) ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable { open(row.first) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(row.third, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(row.second, style = MaterialTheme.typography.bodyLarge)
                            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** The back arrow the More pages share. */
@Composable
fun BackArrow(onBack: (() -> Unit)?) {
    if (onBack != null) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
    }
}
