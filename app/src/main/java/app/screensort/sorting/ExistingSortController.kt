package app.screensort.sorting

import app.screensort.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface ExistingSortState {
    data object Idle : ExistingSortState
    data object Scanning : ExistingSortState
    data class Ready(val plan: ExistingPlan) : ExistingSortState
    data class Running(val done: Int, val total: Int) : ExistingSortState
    data class Finished(val counts: SortCounts) : ExistingSortState
}

/**
 * Runs "Sort existing screenshots" in the application scope, so leaving the screen doesn't
 * cancel it. The UI watches [state].
 */
class ExistingSortController(private val scope: CoroutineScope, private val sorter: ScreenshotSorter) {
    private val _state = MutableStateFlow<ExistingSortState>(ExistingSortState.Idle)
    val state: StateFlow<ExistingSortState> = _state

    fun scan() {
        if (_state.value is ExistingSortState.Scanning || _state.value is ExistingSortState.Running) return
        _state.value = ExistingSortState.Scanning
        scope.launch {
            _state.value = try {
                ExistingSortState.Ready(sorter.planExisting())
            } catch (e: Exception) {
                L.e("Scanning existing screenshots failed", e)
                ExistingSortState.Idle
            }
        }
    }

    fun start(moveUnknown: Boolean) {
        val plan = (_state.value as? ExistingSortState.Ready)?.plan ?: return
        _state.value = ExistingSortState.Running(0, plan.entries.size)
        scope.launch {
            _state.value = try {
                ExistingSortState.Finished(
                    sorter.sortExisting(plan, moveUnknown) { done, total -> _state.value = ExistingSortState.Running(done, total) }
                )
            } catch (e: Exception) {
                L.e("Sorting existing screenshots failed", e)
                ExistingSortState.Idle
            }
        }
    }

    fun dismiss() {
        if (_state.value is ExistingSortState.Ready || _state.value is ExistingSortState.Finished) {
            _state.value = ExistingSortState.Idle
        }
    }
}
