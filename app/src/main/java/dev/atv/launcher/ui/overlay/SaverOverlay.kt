package dev.atv.launcher.ui.overlay

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.Graph

class SaverOverlay(val graph: Graph) : Overlay() {
    override val usesBackdrop get() = false

    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
