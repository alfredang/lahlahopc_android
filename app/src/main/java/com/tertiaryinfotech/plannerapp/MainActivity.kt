package com.tertiaryinfotech.plannerapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.tertiaryinfotech.plannerapp.ui.RootScreen
import com.tertiaryinfotech.plannerapp.ui.theme.PlannerAppTheme
import com.tertiaryinfotech.plannerapp.workforce.store.Workforce

class MainActivity : ComponentActivity() {
    private val viewModel: PlannerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Keeps the 15-minute background job in step with "Run agents on this device".
        Workforce.get(this).syncBackgroundWork()
        setContent {
            PlannerAppTheme {
                RootScreen(viewModel)
            }
        }
    }

    // While the app is on screen, schedules and the board are checked every 15 seconds.
    override fun onStart() {
        super.onStart()
        Workforce.get(this).onForeground()
    }

    override fun onStop() {
        Workforce.get(this).onBackground()
        super.onStop()
    }
}
