package dev.atv.launcher.ui.overlay

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.Graph

class WelcomeOverlay(val graph: Graph, val actions: HostActions) : Overlay() {
    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
