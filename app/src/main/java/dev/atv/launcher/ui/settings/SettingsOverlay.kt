package dev.atv.launcher.ui.settings

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.overlay.Overlay

class SettingsOverlay(val home: HomeState) : Overlay() {
    override val usesBackdrop get() = false

    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
