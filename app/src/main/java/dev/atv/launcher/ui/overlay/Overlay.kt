package dev.atv.launcher.ui.overlay

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.ui.RemoteTarget
import dev.atv.launcher.ui.theme.Motion

/** Things only an Activity can do. Every call is safe: failures show a message, never crash. */
interface HostActions {
    /** Starts a system or app screen. Returns false (after telling the user) if nothing handles it. */
    fun open(intent: Intent): Boolean
    fun requestShelfPermission()
    fun requestDefaultHome()
    fun toast(message: String)
}

/**
 * Something shown above the Home Screen. It receives all remote input while it is on top and not
 * [closing], and draws itself from [presence], which springs 0 -> 1 on open and 1 -> 0 on close.
 */
@Stable
abstract class Overlay : RemoteTarget {
    var closing by mutableStateOf(false)
        private set

    val presence = Animatable(0f)

    /** False for overlays that cover the whole screen opaquely and do not sample what is behind. */
    open val usesBackdrop: Boolean get() = true

    /** Plays the exit animation, then removes the overlay. */
    fun close() {
        closing = true
    }

    /** Called once after the exit animation has finished. */
    open fun onClosed() {}

    override fun onBack() = close()
    override fun onMenu() = close()

    /** Fills the screen. Read [presence] only inside draw/graphicsLayer blocks. */
    @Composable
    abstract fun Content(backdrop: Backdrop?)
}

@Stable
class OverlayStack {
    val items = mutableStateListOf<Overlay>()

    /** The overlay that currently receives input. */
    val top: Overlay? get() = items.lastOrNull { !it.closing }
    val isEmpty: Boolean get() = items.isEmpty()
    val usesBackdrop: Boolean get() = items.any { it.usesBackdrop }

    fun push(overlay: Overlay) {
        items += overlay
    }

    fun closeAll() = items.forEach { it.close() }
}

@Composable
fun OverlayLayer(stack: OverlayStack, backdrop: Backdrop?) {
    for ((index, overlay) in stack.items.withIndex()) {
        key(overlay) {
            LaunchedEffect(overlay.closing) {
                if (overlay.closing) {
                    overlay.presence.animateTo(0f, Motion.overlayOut)
                    stack.items -= overlay
                    overlay.onClosed()
                } else {
                    overlay.presence.animateTo(1f, Motion.overlayIn)
                }
            }
            // Above an opaque page there is no Home Screen to see through, so panels turn solid.
            val seesHome = overlay.usesBackdrop && stack.items.take(index).all { it.usesBackdrop }
            Box(Modifier.fillMaxSize()) { overlay.Content(if (seesHome) backdrop else null) }
        }
    }
}
