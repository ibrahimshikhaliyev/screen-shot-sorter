package app.screensort.prompt

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.screensort.platform.AlbumInfo
import app.screensort.sorting.AlbumChoice
import app.screensort.sorting.AlbumPrompt
import app.screensort.ui.theme.ScreenSortTheme
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Shows [AlbumSheet] in a window over whatever app is in front (TYPE_APPLICATION_OVERLAY, needs
 * "Display over other apps").
 *
 * While the album row is shown the window is not focusable and not touch-modal: the app below
 * keeps the keyboard and its touches, and a tap outside the sheet dismisses it. While a new album
 * name is typed it becomes a normal focusable, modal window with a dim behind it, so the keyboard
 * can attach and Back returns to the album row.
 */
class AlbumPromptOverlay(private val context: Context) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    /** Suspends until the user picks, dismisses, or the countdown runs out. Must be called on the main thread. */
    suspend fun ask(prompt: AlbumPrompt, albums: List<AlbumInfo>, baseFolder: String, folderPattern: String): AlbumChoice =
        suspendCancellableCoroutine { cont ->
            val owner = OverlayOwner()
            val state = AlbumSheetState()
            val params = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                PASSIVE_FLAGS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                // Top, not bottom: the system's screenshot preview (thumbnail, Share, Edit) sits at
                // the bottom on most phones for the first seconds, right when this appears. Up
                // here the keyboard never covers the name field either.
                gravity = Gravity.TOP
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                dimAmount = 0.32f
                // Fade in/out run by the system, not by this app: Samsung throttles frames for
                // apps in the background, so an animation drawn here could stall half-visible.
                windowAnimations = android.R.style.Animation_Toast
                title = "ScreenSort album list"
            }
            var root: OverlayRoot? = null

            fun close() {
                val view = root ?: return
                root = null
                runCatching { windowManager.removeView(view) }
                owner.destroy()
            }

            fun finish(choice: AlbumChoice) {
                close()
                if (cont.isActive) cont.resume(choice)
            }

            fun setTyping(typing: Boolean) {
                val view = root ?: return
                val flags = if (typing) WindowManager.LayoutParams.FLAG_DIM_BEHIND else PASSIVE_FLAGS
                if (params.flags == flags) return
                params.flags = flags
                runCatching { windowManager.updateViewLayout(view, params) }
            }

            val view = OverlayRoot(
                context,
                onOutsideTouch = { if (!state.creating) finish(AlbumChoice.Suggested) },
                onBack = { if (state.creating) state.creating = false else finish(AlbumChoice.Suggested) },
            )
            view.setViewTreeLifecycleOwner(owner)
            view.setViewTreeSavedStateRegistryOwner(owner)
            view.addView(
                ComposeView(context).apply {
                    setContent {
                        ScreenSortTheme {
                            AlbumSheet(
                                prompt = prompt,
                                albums = albums,
                                baseFolder = baseFolder,
                                folderPattern = folderPattern,
                                state = state,
                                onCreatingChange = { setTyping(it) },
                                onChoice = { finish(it) },
                            )
                        }
                    }
                },
            )
            owner.start()
            root = view
            windowManager.addView(view, params) // throws if the permission was revoked; the caller falls back
            cont.invokeOnCancellation { main.post { close() } }
        }

    private companion object {
        const val PASSIVE_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    }
}

/** Root view of the overlay: turns outside touches and Back into callbacks (there's no Activity to do it). */
@SuppressLint("ViewConstructor")
private class OverlayRoot(
    context: Context,
    private val onOutsideTouch: () -> Unit,
    private val onBack: () -> Unit,
) : FrameLayout(context) {

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch()
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

/** Compose needs a lifecycle and a saved-state registry on the view tree; an Activity normally provides them. */
private class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    fun start() {
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
    }
}
