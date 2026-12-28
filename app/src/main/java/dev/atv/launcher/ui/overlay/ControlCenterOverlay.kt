package dev.atv.launcher.ui.overlay

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.Graph

class ControlCenterOverlay(
    val graph: Graph,
    val actions: HostActions,
    val onSaver: () -> Unit,
    val onSettings: () -> Unit,
) : Overlay() {
    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
