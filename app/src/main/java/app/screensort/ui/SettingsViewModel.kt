package app.screensort.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.screensort.L
import app.screensort.container
import app.screensort.data.Settings
import app.screensort.detection.FolderNames
import app.screensort.platform.InstalledApp
import app.screensort.platform.Permissions
import app.screensort.sorting.SortCounts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface RefileState {
    data object Idle : RefileState
    data object Running : RefileState
    data class Done(val counts: SortCounts) : RefileState
}

class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container

    val settings: StateFlow<Settings?> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    /** Apps with a launcher icon, for the picker. */
    val apps: StateFlow<List<InstalledApp>> = _apps

    /** How many sorted screenshots sit in folders from older settings (base folder or album name). */
    val misfiledCount: StateFlow<Int> =
        combine(c.settings.settings, c.database.processedDao().allSortedFlow()) { s, sorted -> c.sorter.misfiled(sorted, s.rules).size }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private val _canDrawOverlays = MutableStateFlow(Permissions.canDrawOverlays(app))
    /** "Display over other apps", needed for "Ask which album". */
    val canDrawOverlays: StateFlow<Boolean> = _canDrawOverlays

    private val _refile = MutableStateFlow<RefileState>(RefileState.Idle)
    val refile: StateFlow<RefileState> = _refile

    init {
        viewModelScope.launch(Dispatchers.IO) { _apps.value = c.appDirectory.installedApps() }
    }

    /** Called on resume: the user may have just granted "Display over other apps". */
    fun refreshPermissions() {
        _canDrawOverlays.value = Permissions.canDrawOverlays(getApplication())
    }

    fun setAskForAlbum(on: Boolean) = viewModelScope.launch { c.settings.setAskForAlbum(on) }

    /** Saves and returns null, or returns why the path isn't allowed. */
    fun saveBaseFolder(input: String): String? {
        FolderNames.validateBase(input)?.let { return it }
        viewModelScope.launch { c.settings.setBaseFolder(input) }
        return null
    }

    /** Saves and returns null, or returns why the pattern isn't allowed. */
    fun saveFolderPattern(input: String): String? {
        FolderNames.validatePattern(input)?.let { return it }
        viewModelScope.launch { c.settings.setFolderPattern(input) }
        return null
    }

    /** Moves already-sorted screenshots to match the current settings. Runs in the app scope so leaving the screen doesn't stop it. */
    fun refileSorted() {
        if (_refile.value == RefileState.Running) return
        _refile.value = RefileState.Running
        c.appScope.launch {
            _refile.value = try {
                RefileState.Done(c.sorter.refileSorted())
            } catch (e: Exception) {
                L.e("Re-filing sorted screenshots failed", e)
                RefileState.Idle
            }
        }
    }

    fun putRename(key: String, folder: String) = viewModelScope.launch { c.settings.putRename(key.trim(), folder.trim()) }
    fun removeRename(key: String) = viewModelScope.launch { c.settings.removeRename(key) }
    fun addExcluded(key: String) = viewModelScope.launch { c.settings.addExcluded(key) }
    fun removeExcluded(key: String) = viewModelScope.launch { c.settings.removeExcluded(key) }
}
