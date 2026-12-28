package dev.atv.launcher.ui.overlay

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.ui.home.HomeState

class FolderOverlay(val home: HomeState, val folderId: String) : Overlay() {
    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
