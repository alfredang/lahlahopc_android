package com.tertiaryinfotech.plannerapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.tertiaryinfotech.plannerapp.PlannerViewModel
import com.tertiaryinfotech.plannerapp.ui.workforce.WorkforceScreen

private data class Tab(val label: String, val icon: ImageVector)

const val TAB_WORKFORCE = 0
const val TAB_PROJECTS = 1
const val TAB_TASKS = 2
const val TAB_SCHEDULE = 3

/** The pages behind the three-dot menu of the Workforce home. */
const val EXTRA_ASSISTANT = "assistant"
const val EXTRA_ARCHIVE = "archive"
const val EXTRA_FEEDBACK = "feedback"
const val EXTRA_ABOUT = "about"

/**
 * Root navigation. Four bottom tabs: Workforce (the home page), Projects, Tasks and Schedule.
 * Assistant, Archive, Feedback and About open from the three-dot menu of the Workforce home
 * and close with Back.
 */
@Composable
fun RootScreen(viewModel: PlannerViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(TAB_WORKFORCE) }
    var extra by rememberSaveable { mutableStateOf<String?>(null) }
    var feedbackAbout by rememberSaveable { mutableStateOf("") }
    val tabs = listOf(
        Tab("Workforce", Icons.Filled.Groups),
        Tab("Projects", Icons.Filled.Folder),
        Tab("Tasks", Icons.Filled.Checklist),
        Tab("Schedule", Icons.Filled.CalendarMonth),
    )

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { extra = null; tab = i },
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
                TAB_PROJECTS -> ProjectsScreen(viewModel)
                TAB_TASKS -> PlannerScreen(viewModel)
                TAB_SCHEDULE -> CalendarScreen(viewModel)
                else -> {
                    val back = { extra = null }
                    if (extra != null) BackHandler(onBack = back)
                    when (extra) {
                        EXTRA_ASSISTANT -> AssistantScreen(viewModel, onBack = back)
                        EXTRA_ARCHIVE -> ArchiveScreen(viewModel, onBack = back)
                        EXTRA_FEEDBACK -> FeedbackScreen(about = feedbackAbout, onBack = { feedbackAbout = ""; back() })
                        EXTRA_ABOUT -> AboutScreen(onBack = back)
                        else -> WorkforceScreen(
                            planner = viewModel,
                            onOpen = { extra = it },
                            onTab = { tab = it },
                            onReport = { about -> feedbackAbout = about; extra = EXTRA_FEEDBACK },
                        )
                    }
                }
            }
        }
    }
}

/** The back arrow the pages behind the menu share. */
@Composable
fun BackArrow(onBack: (() -> Unit)?) {
    if (onBack != null) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
    }
}
