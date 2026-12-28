package dev.atv.launcher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.theme.Motion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The physical state of one icon. Values are only read while drawing, so a moving icon never
 * causes recomposition or layout - each frame just updates a GPU transform.
 */
class TileMotion(private val scope: CoroutineScope, column: Float, row: Float, seed: Int) {
    val column = Animatable(column)
    val row = Animatable(row)
    val focus = Animatable(0f)
    val press = Animatable(0f)
    val tiltX = Animatable(0f)
    val tiltY = Animatable(0f)

    /** 0 to 1 when an icon is picked up for rearranging. */
    val lift = Animatable(0f)
    var z by mutableFloatStateOf(0f)
    val wobble = (seed and 0xFF) / 255f * 6.2832f

    private var focusJob: Job? = null
    private var pressJob: Job? = null
    private var tiltJob: Job? = null
    private var target = column to row

    fun focus(from: Dir?, tilt: Boolean) {
        z = 2f
        focusJob?.cancel()
        focusJob = scope.launch { focus.animateTo(1f, Motion.focusIn) }
        // The icon arrives leaning the way the finger moved, then rocks level.
        if (from != null && tilt) lean(from, 0.9f)
    }

    fun unfocus() {
        z = 1f
        focusJob?.cancel()
        focusJob = scope.launch {
            focus.animateTo(0f, Motion.focusOut)
            z = 0f
        }
        release()
    }

    /** Pushing against the edge of the screen: the icon leans and springs back. */
    fun nudge(dir: Dir) = lean(dir, 1f)

    private fun lean(dir: Dir, amount: Float) {
        tiltJob?.cancel()
        tiltJob = scope.launch {
            launch { tiltX.animateTo(0f, Motion.tilt, initialVelocity = dir.dx * amount * 11f) }
            launch { tiltY.animateTo(0f, Motion.tilt, initialVelocity = dir.dy * amount * 11f) }
        }
    }

    fun press() {
        pressJob?.cancel()
        pressJob = scope.launch { press.animateTo(1f, Motion.press) }
    }

    fun release() {
        if (press.targetValue == 0f && !press.isRunning) return
        pressJob?.cancel()
        pressJob = scope.launch { press.animateTo(0f, Motion.press) }
    }

    fun lift(up: Boolean) {
        if (up) z = 3f
        scope.launch { lift.animateTo(if (up) 1f else 0f, Motion.focusIn) }
    }

    fun moveTo(newColumn: Float, newRow: Float, animate: Boolean) {
        if (target == newColumn to newRow) return
        target = newColumn to newRow
        scope.launch {
            if (animate) column.animateTo(newColumn, Motion.reorder) else column.snapTo(newColumn)
        }
        scope.launch {
            if (animate) row.animateTo(newRow, Motion.reorder) else row.snapTo(newRow)
        }
    }
}
