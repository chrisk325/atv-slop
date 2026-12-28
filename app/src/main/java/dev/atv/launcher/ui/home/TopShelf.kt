package dev.atv.launcher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.kyant.backdrop.Backdrop

/** The artwork behind the Home Screen and its crossfades. */
@Stable
class ShelfScene(val state: HomeState)

@Composable
fun rememberShelfScene(state: HomeState): ShelfScene = remember(state) { ShelfScene(state) }

/** Full-screen artwork: sharp behind the dock, melting into blurred wallpaper behind the grid. */
@Composable
fun ShelfBackground(scene: ShelfScene) {}

/** Everything in front of the artwork: title, cards, full-screen shelf, page dots, chevron. */
@Composable
fun ShelfContent(scene: ShelfScene) {}

/**
 * Draws the softly blurred artwork (with its scrim) as seen through a glass element whose top-left
 * corner is at [origin] (in pixels on screen). Cheap: two bitmaps at most.
 */
fun DrawScope.drawGlassArt(scene: ShelfScene, origin: Offset) {}

/** The same as a Backdrop for Kyant's library. [origin] is read while drawing. */
class ArtBackdrop(private val scene: ShelfScene, private val origin: DrawScope.() -> Offset) : Backdrop {
    override val isCoordinatesDependent = false
    override fun DrawScope.drawBackdrop(
        density: androidx.compose.ui.unit.Density,
        coordinates: androidx.compose.ui.layout.LayoutCoordinates?,
        layerBlock: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)?,
    ) = drawGlassArt(scene, origin())
}
