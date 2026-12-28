package dev.atv.launcher.ui.overlay

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import com.kyant.backdrop.Backdrop

/** One row of a context menu. With [children] it opens a submenu instead of running [action]. */
class MenuEntry(
    val label: String,
    @param:DrawableRes val icon: Int = 0,
    val destructive: Boolean = false,
    val children: List<MenuEntry> = emptyList(),
    val action: () -> Unit = {},
)

/**
 * The menu that opens when holding an item. [tileRect] is the item's on-screen rectangle in points
 * (its icon [tileId] stays lit there while everything else dims); null centres the menu.
 */
class MenuOverlay(
    val tileId: String,
    val tileRect: Rect?,
    val title: String,
    val entries: List<MenuEntry>,
) : Overlay() {
    @Composable
    override fun Content(backdrop: Backdrop?) {}
}
