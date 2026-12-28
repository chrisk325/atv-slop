package dev.atv.launcher.ui.overlay

import androidx.compose.runtime.Composable
import com.kyant.backdrop.Backdrop

class ConfirmOverlay(
    val title: String,
    val message: String,
    val confirm: String,
    val destructive: Boolean = false,
    val onConfirm: () -> Unit,
) : Overlay() {
    @Composable
    override fun Content(backdrop: Backdrop?) {}
}

class TextPromptOverlay(
    val title: String,
    val initial: String,
    val onDone: (String) -> Unit,
) : Overlay() {
    override val rawKeys get() = true

    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
