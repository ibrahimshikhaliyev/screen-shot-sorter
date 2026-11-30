package app.screensort.prompt

import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.screensort.detection.FolderNames
import app.screensort.detection.SortDecision
import app.screensort.platform.AlbumInfo
import app.screensort.sorting.AlbumChoice
import app.screensort.sorting.AlbumPrompt
import app.screensort.ui.components.Thumbnail
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** State shared with the overlay window: while [creating], the window takes focus so the keyboard can attach. */
@Stable
class AlbumSheetState {
    var creating by mutableStateOf(false)
}

/** How long the album row waits before sorting by app. Touching the sheet stops the countdown. */
private const val ASK_TIMEOUT_MS = 10_000

/** How long "Saved to …" stays before the sheet closes. */
private const val CONFIRM_MS = 900L

private val TILE = 76.dp

/** [label] is the app name for app albums ("Chrome" for "Chrome-screenshots"), else the folder name. */
private data class AlbumOption(val folder: String, val label: String, val cover: Uri?, val suggested: Boolean)

/**
 * "Save to album" sheet shown after a screenshot: the app's album (suggested), every other album,
 * and "New album". Dismissing, closing or letting the countdown run out sorts by app.
 */
@Composable
fun AlbumSheet(
    prompt: AlbumPrompt,
    albums: List<AlbumInfo>,
    baseFolder: String,
    folderPattern: String,
    state: AlbumSheetState,
    onCreatingChange: (Boolean) -> Unit,
    onChoice: (AlbumChoice) -> Unit,
) {
    var counting by remember { mutableStateOf(true) }
    var saved by remember { mutableStateOf<Pair<String, AlbumChoice>?>(null) }
    val countdown = remember { Animatable(1f) }
    val options = remember(albums) { albumOptions(albums, prompt.suggested, folderPattern) }

    LaunchedEffect(counting) {
        if (!counting) return@LaunchedEffect
        // The bar is only a picture of the timer. The timeout itself is a plain delay, because
        // Samsung throttles frames for apps in the background, which would stretch the animation.
        launch { countdown.animateTo(0f, tween(ASK_TIMEOUT_MS, easing = LinearEasing)) }
        delay(ASK_TIMEOUT_MS.toLong())
        onChoice(AlbumChoice.Suggested)
    }
    LaunchedEffect(state.creating) { onCreatingChange(state.creating) }
    LaunchedEffect(saved) {
        val choice = saved?.second ?: return@LaunchedEffect
        delay(CONFIRM_MS)
        onChoice(choice)
    }
    val pick = { folder: String, choice: AlbumChoice ->
        counting = false
        state.creating = false
        saved = folder to choice
    }

    // No Compose enter animation: the first frame must already show the whole sheet. Samsung stops
    // drawing frames for apps in the background, which froze a slide-in on its first, invisible
    // frame. The window fades in instead (AlbumPromptOverlay), which the system animates.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp)
            // Any touch on the sheet means the user is choosing: stop the countdown.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    counting = false
                }
            },
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
    ) {
        val done = saved
        when {
            done != null -> SavedContent(done.first)
            state.creating -> NewAlbumContent(
                albums = albums,
                baseFolder = baseFolder,
                suggestedFolder = prompt.suggested.folderName,
                onBack = { state.creating = false },
                onSave = pick,
            )
            else -> PickContent(
                prompt = prompt,
                options = options,
                countdown = { countdown.value },
                counting = counting,
                onNew = { state.creating = true },
                onPick = { pick(it.folder, if (it.suggested) AlbumChoice.Suggested else AlbumChoice.Album(it.folder)) },
                onClose = { onChoice(AlbumChoice.Suggested) },
            )
        }
    }
}

@Composable
private fun PickContent(
    prompt: AlbumPrompt,
    options: List<AlbumOption>,
    countdown: () -> Float,
    counting: Boolean,
    onNew: () -> Unit,
    onPick: (AlbumOption) -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.padding(top = 12.dp, bottom = 16.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnail(prompt.item.uri, size = 44.dp, corner = 8.dp)
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text("Save to album", style = MaterialTheme.typography.titleMedium)
                Text(
                    prompt.detection.appName?.let { "Taken in $it" } ?: "App not recognized",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close and sort by app") }
        }
        // Time left before it's sorted by app. Hidden (but still taking space, so nothing jumps) once touched.
        LinearProgressIndicator(
            progress = countdown,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .alpha(if (counting) 1f else 0f),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "new-album") { NewAlbumTile(onNew) }
            items(options, key = { "album:${it.folder.lowercase()}" }) { option -> AlbumTile(option) { onPick(option) } }
        }
    }
}

@Composable
private fun AlbumTile(option: AlbumOption, onClick: () -> Unit) {
    TileFrame(label = option.label, caption = "Suggested".takeIf { option.suggested }, highlighted = option.suggested, onClick = onClick) {
        if (option.cover != null) {
            Thumbnail(option.cover, size = TILE - 8.dp, corner = 14.dp)
        } else {
            // The app's album doesn't exist yet: show its initial instead of a cover.
            Box(
                Modifier
                    .size(TILE - 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    String(Character.toChars(option.label.codePointAt(0))).uppercase(),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun NewAlbumTile(onClick: () -> Unit) {
    TileFrame(label = "New album", caption = null, highlighted = false, onClick = onClick) {
        Box(
            Modifier
                .size(TILE - 8.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
        }
    }
}

@Composable
private fun TileFrame(label: String, caption: String?, highlighted: Boolean, onClick: () -> Unit, image: @Composable () -> Unit) {
    Column(
        Modifier
            .width(TILE)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(TILE)
                .then(if (highlighted) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp)) else Modifier)
                .padding(4.dp),
            contentAlignment = Alignment.Center,
        ) { image() }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun NewAlbumContent(
    albums: List<AlbumInfo>,
    baseFolder: String,
    suggestedFolder: String,
    onBack: () -> Unit,
    onSave: (folder: String, choice: AlbumChoice) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // The window only becomes focusable once this is shown (AlbumPromptOverlay), so wait a moment.
    LaunchedEffect(Unit) {
        delay(150)
        focus.requestFocus()
        keyboard?.show()
    }

    fun save() {
        FolderNames.validateAlbumName(name)?.let {
            error = it
            return
        }
        val clean = FolderNames.sanitize(name)
        // Typing the name of an album that exists means that album, with its spelling.
        val folder = albums.firstOrNull { it.folder.equals(clean, ignoreCase = true) }?.folder ?: clean
        keyboard?.hide()
        onSave(folder, if (folder.equals(suggestedFolder, ignoreCase = true)) AlbumChoice.Suggested else AlbumChoice.Album(folder))
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("New album", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                error = null
            },
            label = { Text("Album name") },
            placeholder = { Text("e.g. Recipes") },
            singleLine = true,
            isError = error != null,
            supportingText = {
                val clean = FolderNames.sanitize(name, fallback = "")
                Text(error ?: if (clean.isEmpty()) "" else "Saved in ${FolderNames.relativePath(baseFolder, clean)}")
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onBack) { Text("Back") }
            Button(onClick = { save() }, enabled = name.isNotBlank()) { Text("Save") }
        }
    }
}

@Composable
private fun SavedContent(folder: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text("Saved to $folder", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The suggested (app) album first, even if it doesn't exist yet, then the rest, most recently used first. */
private fun albumOptions(albums: List<AlbumInfo>, suggested: SortDecision.Move, pattern: String): List<AlbumOption> {
    val existing = albums.firstOrNull { it.folder.equals(suggested.folderName, ignoreCase = true) }
    return listOf(AlbumOption(existing?.folder ?: suggested.folderName, suggested.appName, existing?.cover, suggested = true)) +
        albums.filter { it !== existing }.map {
            AlbumOption(it.folder, FolderNames.appFromFolder(pattern, it.folder) ?: it.folder, it.cover, suggested = false)
        }
}
