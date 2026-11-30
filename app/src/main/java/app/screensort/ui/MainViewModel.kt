package app.screensort.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.screensort.container
import app.screensort.data.Settings
import app.screensort.data.db.ProcessedEntity
import app.screensort.platform.PermissionState
import app.screensort.platform.Permissions
import app.screensort.service.SortingService
import app.screensort.sorting.ExistingSortState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** State and actions for the setup and main screens. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container

    /** Null until DataStore has loaded. */
    val settings: StateFlow<Settings?> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _permissions = MutableStateFlow(Permissions.state(app))
    val permissions: StateFlow<PermissionState> = _permissions

    val history: StateFlow<List<ProcessedEntity>> = c.database.processedDao().recentSorted(HISTORY_SIZE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val serviceRunning: StateFlow<Boolean> = SortingService.running
    val existingSort: StateFlow<ExistingSortState> = c.existingSort.state

    /** Called on every resume: the user may have just granted something in Settings. */
    fun onResume() {
        refreshPermissions()
        viewModelScope.launch {
            // Bring the service back if the system killed it.
            if (c.settings.current().enabled && !SortingService.running.value) {
                SortingService.start(getApplication(), "app opened")
            }
        }
    }

    fun refreshPermissions() {
        _permissions.value = Permissions.state(getApplication())
    }

    fun setSorting(on: Boolean) {
        viewModelScope.launch {
            c.settings.setEnabled(on)
            if (on) SortingService.start(getApplication(), "switched on") else SortingService.stop(getApplication())
        }
    }

    fun setAskForAlbum(on: Boolean) {
        viewModelScope.launch { c.settings.setAskForAlbum(on) }
    }

    fun scanExisting() = c.existingSort.scan()
    fun sortExisting(moveUnknown: Boolean) = c.existingSort.start(moveUnknown)
    fun dismissExisting() = c.existingSort.dismiss()

    private companion object {
        const val HISTORY_SIZE = 50
    }
}
