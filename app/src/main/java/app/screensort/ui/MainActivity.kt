package app.screensort.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.screensort.ui.theme.ScreenSortTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScreenSortTheme { AppRoot() }
        }
    }
}

private enum class Screen { Setup, Main, Settings }

/** Three screens, so plain state instead of a navigation library. */
@Composable
private fun AppRoot(vm: MainViewModel = viewModel()) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }

    val settings by vm.settings.collectAsStateWithLifecycle()
    val loaded = settings ?: return // DataStore still loading (a few ms)

    var screen by rememberSaveable { mutableStateOf(if (loaded.onboarded) Screen.Main else Screen.Setup) }
    BackHandler(enabled = screen != Screen.Main && loaded.onboarded) { screen = Screen.Main }

    when (screen) {
        Screen.Setup -> SetupScreen(vm, canGoBack = loaded.onboarded, onDone = { screen = Screen.Main })
        Screen.Main -> MainScreen(
            vm,
            onOpenSettings = { screen = Screen.Settings },
            onOpenSetup = { screen = Screen.Setup },
        )
        Screen.Settings -> SettingsScreen(onBack = { screen = Screen.Main })
    }
}
