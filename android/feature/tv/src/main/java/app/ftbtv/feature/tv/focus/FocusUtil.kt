package app.ftbtv.feature.tv.focus

import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** Requests focus, retrying for a few frames while the target is still being composed. */
suspend fun FocusRequester.tryFocus(frames: Int = 12): Boolean {
        // Let freshly composed surfaces subscribe to their interaction source first, or the focus highlight is lost.
        withFrameNanos { }
    repeat(frames) {
        if (runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
        withFrameNanos { }
    }
    return false
}

/** Keeps D-pad focus inside this group (side panels, dialogs). Closing is done with Back. */
fun Modifier.trapFocus(): Modifier = this
    .focusProperties { onExit = { cancelFocusChange() } }
    .focusGroup()

/**
 * Coming into this row with Up or Down lands on the element with [key] instead of the one that happens to be closest. Not
 * on screen (or null): the usual search decides.
 */
fun Modifier.enterAt(restorer: FocusRestorer, key: () -> String?): Modifier = this
    .focusProperties {
        onEnter = {
            val vertical = requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Up
            key()?.takeIf { vertical && restorer.isAttached(it) }?.let { restorer.requester(it).requestFocus() }
        }
    }
    .focusGroup()

/**
 * For panels opened by holding OK: the release of that same press arrives here (focus has moved), and TV surfaces
 * click on key-up, so it would pick the first option at once. Swallow OK key-ups until a fresh OK press starts here.
 */
fun Modifier.ignoreHeldOkRelease(): Modifier = composed {
    var pressedHere by remember { mutableStateOf(false) }
    onPreviewKeyEvent { e ->
        if (e.key !in ENTER_KEYS) return@onPreviewKeyEvent false
        when (e.type) {
            KeyEventType.KeyDown -> {
                if (e.nativeKeyEvent.repeatCount == 0) pressedHere = true
                !pressedHere // auto-repeats of the held press: ignore
            }
            KeyEventType.KeyUp -> !pressedHere.also { pressedHere = false }
            else -> false
        }
    }
}

/**
 * OK and holding OK on one element. A tv-material surface only notices a hold by the remote's key repeats; some remotes
 * send none, and then letting go counts as a click. This one also measures the time. The Menu key does the same as
 * holding. Put it on the surface itself and give the surface the same [onClick] (touch, mouse).
 */
fun Modifier.holdOk(onClick: () -> Unit, onHold: (() -> Unit)?): Modifier = if (onHold == null) this else composed {
    val scope = rememberCoroutineScope()
    val click by rememberUpdatedState(onClick)
    val hold by rememberUpdatedState(onHold)
    val press = remember { HoldState() }
    fun held() {
        press.timer?.cancel()
        if (press.down) hold()
        press.down = false
    }
    DisposableEffect(Unit) { onDispose { press.timer?.cancel() } }
    onFocusChanged { if (!it.hasFocus) { press.timer?.cancel(); press.down = false } }.onPreviewKeyEvent { e ->
        when {
            e.key == Key.Menu -> { if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) hold(); true }
            e.key !in ENTER_KEYS -> false
            e.type == KeyEventType.KeyDown -> {
                if (e.nativeKeyEvent.repeatCount == 0) {
                    press.down = true
                    press.timer?.cancel()
                    press.timer = scope.launch { delay(HOLD_MS); held() }
                } else held()
                true
            }
            e.type == KeyEventType.KeyUp -> {
                press.timer?.cancel()
                if (press.down) { press.down = false; click() } // a hold already did its work, or the press began elsewhere
                true
            }
            else -> false
        }
    }
}

private class HoldState {
    var down = false
    var timer: Job? = null
}

private const val HOLD_MS = 500L

private val ENTER_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
