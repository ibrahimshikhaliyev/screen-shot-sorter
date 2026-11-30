package app.screensort.ui

import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.screensort.L
import app.screensort.data.db.ProcessedEntity
import app.screensort.detection.DetectionMethod
import app.screensort.platform.Permissions
import app.screensort.platform.startFirstAvailable
import app.screensort.sorting.ExistingPlan
import app.screensort.sorting.ExistingSortState
import app.screensort.ui.components.AskForAlbumRow
import app.screensort.ui.components.Thumbnail

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel, onOpenSettings: () -> Unit, onOpenSetup: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val perms by vm.permissions.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val running by vm.serviceRunning.collectAsStateWithLifecycle()
    val existing by vm.existingSort.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val s = settings ?: return

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ScreenSort") },
                actions = {
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SortingCard(
                    enabled = s.enabled,
                    running = running,
                    destination = "${s.baseFolder}/${s.folderPattern}",
                    asking = s.askForAlbum && perms.overlay,
                    canEnable = perms.allFilesAccess,
                    onToggle = vm::setSorting,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    AskForAlbumRow(
                        on = s.askForAlbum,
                        permitted = perms.overlay,
                        onToggle = { on ->
                            vm.setAskForAlbum(on)
                            if (on && !perms.overlay) context.startFirstAvailable(Permissions.overlayIntents(context))
                        },
                        onGrant = { context.startFirstAvailable(Permissions.overlayIntents(context)) },
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            if (!perms.allGranted) {
                item { MissingPermissionsCard(onOpenSetup) }
            }
            item { ExistingCard(existing, onScan = vm::scanExisting, onDismiss = vm::dismissExisting) }
            item {
                Text(
                    "Recently sorted",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (history.isEmpty()) {
                item {
                    Text(
                        "Nothing sorted yet. Take a screenshot in any app and it will show up here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(history, key = { it.mediaId }) { HistoryRow(it) }
        }
    }

    (existing as? ExistingSortState.Ready)?.let {
        ExistingSortDialog(it.plan, onSort = vm::sortExisting, onDismiss = vm::dismissExisting)
    }
}

@Composable
private fun SortingCard(
    enabled: Boolean,
    running: Boolean,
    destination: String,
    asking: Boolean,
    canEnable: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sorting", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        !enabled -> "Off. New screenshots stay where they are."
                        running && asking -> "On. You pick the album for each new screenshot; if you don't, it goes to $destination"
                        running -> "On. New screenshots go to $destination"
                        else -> "On. Starting…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Switch(checked = enabled, onCheckedChange = onToggle, enabled = enabled || canEnable)
        }
    }
}

@Composable
private fun MissingPermissionsCard(onOpenSetup: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Text(
                "A permission was turned off, so sorting may not work.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            TextButton(onClick = onOpenSetup) { Text("Fix") }
        }
    }
}

@Composable
private fun ExistingCard(state: ExistingSortState, onScan: () -> Unit, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sort existing screenshots", style = MaterialTheme.typography.titleMedium)
            Text(
                "Sorts screenshots from before ScreenSort was on, using the app name in the file name " +
                    "(app usage history isn't reliable for old files). You'll see a summary first.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (state) {
                ExistingSortState.Idle, is ExistingSortState.Ready ->
                    OutlinedButton(onClick = onScan, enabled = state is ExistingSortState.Idle) { Text("Sort existing screenshots") }

                ExistingSortState.Scanning -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Looking for screenshots…")
                }

                is ExistingSortState.Running -> {
                    LinearProgressIndicator(
                        progress = { if (state.total == 0) 0f else state.done.toFloat() / state.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${state.done} of ${state.total}", style = MaterialTheme.typography.bodySmall)
                }

                is ExistingSortState.Finished -> {
                    val c = state.counts
                    Text(
                        buildList {
                            add("Moved ${c.moved}")
                            if (c.excluded > 0) add("${c.excluded} excluded")
                            if (c.skipped > 0) add("${c.skipped} left in place")
                            if (c.failed > 0) add("${c.failed} failed (see logcat)")
                        }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = onDismiss) { Text("OK") }
                }
            }
        }
    }
}

@Composable
private fun ExistingSortDialog(plan: ExistingPlan, onSort: (moveUnknown: Boolean) -> Unit, onDismiss: () -> Unit) {
    if (plan.entries.isEmpty()) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Nothing to sort") },
            text = { Text("Every screenshot is already in an app folder.") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sort ${plural(plan.entries.size, "screenshot", "screenshots")}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (plan.knownApp > 0) {
                    Text("${plan.knownApp} ${if (plan.knownApp == 1) "has" else "have"} an app name in the file name.")
                }
                if (plan.unknownApp > 0) {
                    val n = plan.unknownApp
                    Text("$n ${if (n == 1) "has" else "have"} no app name. \"Sort all\" moves ${if (n == 1) "it" else "them"} to Other.")
                }
                if (plan.excluded > 0) {
                    Text("${plan.excluded} ${if (plan.excluded == 1) "is" else "are"} from excluded apps and will stay put.")
                }
                if (plan.topFolders.isNotEmpty()) {
                    Text(
                        "Folders: " + plan.topFolders.joinToString(", ") { (name, n) -> "$name ($n)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSort(true) }) { Text(if (plan.unknownApp > 0) "Sort all" else "Sort") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                if (plan.unknownApp > 0 && plan.knownApp > 0) {
                    TextButton(onClick = { onSort(false) }) { Text("Known only") }
                }
            }
        },
    )
}

@Composable
private fun HistoryRow(item: ProcessedEntity) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { openImage(context, item) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(item.contentUri)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(item.album ?: item.appName ?: "Other", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "${formatTime(context, item.takenAtMs)} · ${if (item.album != null) "picked by you" else methodLabel(item.method)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

private fun methodLabel(method: String): String = when (method) {
    DetectionMethod.FILENAME_LABEL.name, DetectionMethod.FILENAME_PACKAGE.name, DetectionMethod.FILENAME_HASH.name -> "from file name"
    DetectionMethod.USAGE_STATS.name -> "from app usage"
    else -> "app unknown"
}

private fun formatTime(context: Context, ms: Long): String {
    val flags = if (DateUtils.isToday(ms)) {
        DateUtils.FORMAT_SHOW_TIME
    } else {
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
    }
    return DateUtils.formatDateTime(context, ms, flags)
}

private fun openImage(context: Context, item: ProcessedEntity) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(item.contentUri, "image/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        L.w("No app to open ${item.contentUri}", e)
    }
}
