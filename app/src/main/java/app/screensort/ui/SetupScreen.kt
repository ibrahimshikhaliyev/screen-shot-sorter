package app.screensort.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.screensort.platform.Permissions
import app.screensort.platform.startFirstAvailable
import app.screensort.ui.theme.grantedGreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(vm: MainViewModel, canGoBack: Boolean, onDone: () -> Unit) {
    val perms by vm.permissions.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Android 13+: ask with the system dialog first. If the user already said no (or it's Android
    // 11/12), go to the app's notification settings instead.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) context.startFirstAvailable(Permissions.notificationSettingsIntents(context))
        vm.refreshPermissions()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (canGoBack) "Permissions" else "Set up ScreenSort") },
                navigationIcon = {
                    if (canGoBack) {
                        IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "ScreenSort moves each new screenshot into an album named after the app it was taken in, " +
                    "e.g. Pictures/Screenshots/WhatsApp. It needs four things:",
                style = MaterialTheme.typography.bodyLarge,
            )

            PermissionItem(
                title = "All files access",
                why = "To move screenshots that your phone's screenshot tool saved into app folders.",
                granted = perms.allFilesAccess,
            ) { context.startFirstAvailable(Permissions.allFilesAccessIntents(context)) }

            PermissionItem(
                title = "Usage access",
                why = "To see which app was open when the file name doesn't say. Stays on your phone.",
                granted = perms.usageAccess,
            ) { context.startFirstAvailable(Permissions.usageAccessIntents(context)) }

            PermissionItem(
                title = "Notifications",
                why = "Android requires a small notification while ScreenSort works in the background.",
                granted = perms.notifications,
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    context.startFirstAvailable(Permissions.notificationSettingsIntents(context))
                }
            }

            PermissionItem(
                title = "Unrestricted battery",
                why = "So the system doesn't stop ScreenSort in the background. Samsung and Xiaomi are especially aggressive.",
                granted = perms.batteryUnrestricted,
            ) { context.startFirstAvailable(Permissions.batteryOptimizationIntents(context)) }

            PermissionItem(
                title = "Display over other apps (optional)",
                why = "To show your albums after each screenshot so you can pick one or create a new one. " +
                    "Without it, screenshots go to the app's album.",
                granted = perms.overlay,
            ) { context.startFirstAvailable(Permissions.overlayIntents(context)) }

            if (perms.allGranted) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Start sorting", style = MaterialTheme.typography.titleMedium)
                            Text("New screenshots will be moved automatically.", style = MaterialTheme.typography.bodyMedium)
                        }
                        Switch(
                            checked = settings?.enabled == true,
                            onCheckedChange = { on ->
                                vm.setSorting(on)
                                if (on) onDone()
                            },
                        )
                    }
                }
            } else {
                Text(
                    "Grant everything above to start.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PermissionItem(title: String, why: String, granted: Boolean, onGrant: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (granted) {
                Icon(Icons.Filled.CheckCircle, contentDescription = "Granted", tint = grantedGreen, modifier = Modifier.size(28.dp))
            } else {
                Box(
                    Modifier
                        .size(28.dp)
                        .padding(2.dp)
                        .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (granted) {
                Text("Granted", style = MaterialTheme.typography.labelLarge, color = grantedGreen)
            } else {
                FilledTonalButton(onClick = onGrant) { Text("Grant") }
            }
        }
    }
}
