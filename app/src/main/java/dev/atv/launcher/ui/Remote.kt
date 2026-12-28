package dev.atv.launcher.ui

import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class Dir(val dx: Int, val dy: Int) { Left(-1, 0), Right(1, 0), Up(0, -1), Down(0, 1) }

/** Something the remote can control. The front-most one receives every press. */
interface RemoteTarget {
    /** True while a text field needs raw key events. */
    val rawKeys: Boolean get() = false

    fun onMove(dir: Dir, repeat: Boolean) {}
    fun onSelectDown() {}
    fun onSelectCancel() {}
    fun onSelect() {}

    /** Returns true when holding does something; otherwise releasing still counts as a press. */
    fun onHoldSelect(): Boolean = false
    fun onBack() {}
    fun onHoldBack() {}
    fun onPlayPause() {}
    fun onMenu() {}
}

/**
 * Turns raw key events into remote gestures. Working below the view focus system means focus can
 * never get lost or lag behind, no matter what is being rearranged or animated.
 */
class Remote(private val scope: CoroutineScope, private val target: () -> RemoteTarget) {
    private var selectHold: Job? = null
    private var selectDown = false
    private var backHold: Job? = null
    private var backDown = false
    private var lastMove = 0L
    private var repeats = 0

    fun dispatch(event: KeyEvent): Boolean {
        val current = target()
        if (current.rawKeys && event.keyCode != KeyEvent.KEYCODE_BACK) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Dir.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Dir.Right
            KeyEvent.KEYCODE_DPAD_UP -> Dir.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Dir.Down
            else -> null
        }
        if (dir != null) {
            if (down) move(current, dir, event.repeatCount > 0)
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A,
            -> select(current, event)

            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> back(current, event)
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_START ->
                if (down && event.repeatCount == 0) current.onMenu()

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BUTTON_X,
            -> if (down && event.repeatCount == 0) current.onPlayPause()

            else -> return false
        }
        return true
    }

    fun reset() {
        selectHold?.cancel()
        backHold?.cancel()
        if (selectDown) target().onSelectCancel()
        selectDown = false
        backDown = false
    }

    private fun move(target: RemoteTarget, dir: Dir, repeat: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!repeat) {
            repeats = 0
        } else {
            // Holding a direction glides at a steady pace that speeds up, instead of at whatever
            // rate this particular remote happens to repeat.
            val interval = if (repeats < 4) 125L else 82L
            if (now - lastMove < interval) return
            repeats++
        }
        lastMove = now
        target.onMove(dir, repeat)
    }

    private fun select(target: RemoteTarget, event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount > 0 || selectDown) return
            selectDown = true
            target.onSelectDown()
            selectHold = scope.launch {
                delay(HOLD_MS)
                if (selectDown && target.onHoldSelect()) selectDown = false
            }
        } else {
            selectHold?.cancel()
            if (selectDown) {
                selectDown = false
                if (event.isCanceled) target.onSelectCancel() else target.onSelect()
            }
        }
    }

    private fun back(target: RemoteTarget, event: KeyEvent) {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount > 0 || backDown) return
            backDown = true
            backHold = scope.launch {
                delay(HOLD_MS)
                if (backDown) {
                    backDown = false
                    target.onHoldBack()
                }
            }
        } else {
            backHold?.cancel()
            if (backDown) {
                backDown = false
                if (!event.isCanceled) target.onBack()
            }
        }
    }

    private companion object {
        const val HOLD_MS = 460L
    }
}
