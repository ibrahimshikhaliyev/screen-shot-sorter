package app.screensort.ui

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.screensort.detection.FolderNames
import app.screensort.detection.SortDecider
import app.screensort.detection.SortRules
import app.screensort.platform.InstalledApp
import app.screensort.platform.Permissions
import app.screensort.platform.startFirstAvailable
import app.screensort.ui.components.AppPickerDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val s = settings ?: return
    val misfiled by vm.misfiledCount.collectAsStateWithLifecycle()
    val refile by vm.refile.collectAsStateWithLifecycle()
    val canDrawOverlays by vm.canDrawOverlays.collectAsStateWithLifecycle()
    val labels = remember(apps) { apps.associate { it.packageName to it.label } }
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPermissions() }

    var excludePicker by rememberSaveable { mutableStateOf(false) }
    var renameDialog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SectionTitle("New screenshots") }
            item {
                AskForAlbumRow(
                    on = s.askForAlbum,
                    permitted = canDrawOverlays,
                    onToggle = { on ->
                        vm.setAskForAlbum(on)
                        if (on && !canDrawOverlays) context.startFirstAvailable(Permissions.overlayIntents(context))
                    },
                    onGrant = { context.startFirstAvailable(Permissions.overlayIntents(context)) },
                )
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item { SectionTitle("Folders") }
            item {
                SettingTextField(
                    label = "Base folder",
                    current = s.baseFolder,
                    default = FolderNames.DEFAULT_BASE,
                    normalize = FolderNames::normalizeBase,
                    help = { "Albums are created inside ${FolderNames.normalizeBase(it)}/" },
                    onSave = vm::saveBaseFolder,
                )
            }
            item {
                SettingTextField(
                    label = "Album name",
                    current = s.folderPattern,
                    default = FolderNames.DEFAULT_PATTERN,
                    normalize = { it.trim() },
                    help = { pattern ->
                        if (FolderNames.validatePattern(pattern) != null) "Put ${FolderNames.APP_TOKEN} where the app name goes"
                        else "${FolderNames.APP_TOKEN} becomes the app name, e.g. ${FolderNames.applyPattern(pattern, "WhatsApp")}"
                    },
                    onSave = vm::saveFolderPattern,
                )
            }
            if (misfiled > 0 || refile != RefileState.Idle) {
                item { RefileCard(misfiled, refile, onRefile = vm::refileSorted) }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                SectionTitle("Rename apps")
                Hint("Use a different name for an app. It goes where ${FolderNames.APP_TOKEN} is in the album name. Matches the package name (com.instagram.android) or the detected name (Instagram). \"Other\" can be renamed too.")
            }
            items(s.renames.entries.toList(), key = { "rename:${it.key}" }) { (key, folder) ->
                RuleRow(title = "${labels[key] ?: key} → $folder", subtitle = key.takeIf { labels[it] != null }) { vm.removeRename(key) }
            }
            item {
                OutlinedButton(onClick = { renameDialog = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Add rename")
                }
            }

            item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
            item {
                SectionTitle("Excluded apps")
                Hint("Screenshots from these apps stay where they are. Add \"Other\" to leave screenshots from unrecognized apps alone.")
            }
            items(s.excluded.toList(), key = { "excluded:$it" }) { key ->
                RuleRow(title = labels[key] ?: key, subtitle = key.takeIf { labels[it] != null }) { vm.removeExcluded(key) }
            }
            item {
                OutlinedButton(onClick = { excludePicker = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Exclude an app")
                }
            }
        }
    }

    if (excludePicker) {
        AppPickerDialog(
            title = "Exclude an app",
            apps = apps,
            onPick = { key, _ ->
                vm.addExcluded(key)
                excludePicker = false
            },
            onDismiss = { excludePicker = false },
        )
    }
    if (renameDialog) {
        RenameDialog(
            apps = apps,
            rules = s.rules,
            onSave = { key, folder ->
                vm.putRename(key, folder)
                renameDialog = false
            },
            onDismiss = { renameDialog = false },
        )
    }
}

@Composable
private fun AskForAlbumRow(on: Boolean, permitted: Boolean, onToggle: (Boolean) -> Unit, onGrant: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ask which album", style = MaterialTheme.typography.bodyLarge)
                Hint(
                    "After each screenshot, your albums appear over the app you're in. Pick one or create a new one. " +
                        "If you don't pick within 10 seconds, it goes to the app's album as usual.",
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = on, onCheckedChange = onToggle)
        }
        if (on && !permitted) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Needs \"Display over other apps\" to show the albums. Until then, screenshots are sorted by app.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onGrant) { Text("Allow") }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** Text setting with Reset/Save. [onSave] returns an error message, or null when saved. */
@Composable
private fun SettingTextField(
    label: String,
    current: String,
    default: String,
    normalize: (String) -> String,
    help: (String) -> String,
    onSave: (String) -> String?,
) {
    var text by rememberSaveable(current) { mutableStateOf(current) }
    var error by remember(current) { mutableStateOf<String?>(null) }
    Column {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                error = null
            },
            label = { Text(label) },
            singleLine = true,
            isError = error != null,
            supportingText = { Text(error ?: help(text)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { text = default }, enabled = text != default) { Text("Reset") }
            Button(onClick = { error = onSave(text) }, enabled = normalize(text) != current) { Text("Save") }
        }
    }
}

/** Offers to move screenshots sorted under older settings into the current folders. */
@Composable
private fun RefileCard(misfiled: Int, state: RefileState, onRefile: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (state) {
                RefileState.Running -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Moving sorted screenshots…")
                }

                is RefileState.Done -> {
                    val c = state.counts
                    Text(
                        buildList {
                            add("Moved ${c.moved} to the new folders")
                            if (c.skipped > 0) add("${c.skipped} skipped (moved or deleted by you)")
                            if (c.failed > 0) add("${c.failed} failed (see logcat)")
                        }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                RefileState.Idle -> Unit
            }
            if (misfiled > 0 && state != RefileState.Running) {
                Text(
                    "$misfiled already sorted ${if (misfiled == 1) "screenshot is" else "screenshots are"} in folders from your earlier settings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = onRefile) { Text("Move to the new folders") }
            }
        }
    }
}

@Composable
private fun RuleRow(title: String, subtitle: String?, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Remove") }
    }
}

@Composable
private fun RenameDialog(
    apps: List<InstalledApp>,
    rules: SortRules,
    onSave: (key: String, folder: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var key by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename an app") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("Package or detected name") },
                    placeholder = { Text("com.instagram.android") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = { picking = true }) { Icon(Icons.Filled.Search, contentDescription = "Choose an app") }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = folder,
                    onValueChange = { folder = it },
                    label = { Text("Use the name") },
                    placeholder = { Text("Instagram") },
                    singleLine = true,
                    supportingText = {
                        if (folder.isNotBlank()) Text("→ ${SortDecider.targetPath(rules, folder)}")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(key, folder) }, enabled = key.isNotBlank() && folder.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    if (picking) {
        AppPickerDialog(
            title = "Choose an app",
            apps = apps,
            onPick = { pickedKey, label ->
                key = pickedKey
                if (folder.isBlank() && label != null) folder = label
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
