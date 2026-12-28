package dev.atv.launcher.ui.glass

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.ui.theme.LocalPalette

/**
 * One blurred copy of what lies behind a group of glass tiles. Blurring is the expensive part of
 * glass, so the tiles share this copy and each only refracts its own piece of it.
 */
@Stable
class GlassGroup internal constructor(private val source: Backdrop, internal val layer: GraphicsLayer) {
    internal var coordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())

    internal fun DrawScope.capture() {
        val density = this
        layer.record { with(source) { drawBackdrop(density, coordinates, null) } }
    }
}

/** Null when this device draws glass without live effects. */
@Composable
fun rememberGlassGroup(backdrop: Backdrop?): GlassGroup? {
    if (backdrop == null || LocalGlassMode.current == GlassMode.Performance || Build.VERSION.SDK_INT < 31) return null
    val layer = rememberGraphicsLayer()
    return remember(backdrop, layer) { GlassGroup(backdrop, layer) }
}

/** Put this on a box that covers the whole group. It draws nothing itself. */
fun Modifier.captureGlass(group: GlassGroup?): Modifier {
    if (group == null || Build.VERSION.SDK_INT < 31) return this
    return onGloballyPositioned { group.coordinates = it }.drawBehind {
        if (group.layer.renderEffect == null) {
            group.layer.renderEffect = frost(BLUR.toPx()).asComposeRenderEffect()
        }
        with(group) { capture() }
    }
}

@RequiresApi(31)
private fun frost(radius: Float): RenderEffect = RenderEffect.createBlurEffect(
    radius, radius,
    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) })),
    Shader.TileMode.CLAMP,
)

/** A tile of glass whose top-left corner is at [x], [y] inside the box that captures [group]. */
@Composable
fun Modifier.groupGlass(group: GlassGroup?, x: Dp, y: Dp, radius: Dp): Modifier {
    if (group == null) {
        val shape = RoundedCornerShape(radius)
        return clip(shape).background(LocalPalette.current.panelSolid).border(1.5f.dp, rimBrush(), shape)
    }
    val piece = remember(group, x, y) { GlassPiece(group, x, y) }
    return artGlass(piece, radius) { piece.draw(this) }
}

@Stable
private class GlassPiece(private val group: GlassGroup, private val x: Dp, private val y: Dp) : Backdrop {
    override val isCoordinatesDependent = false

    fun draw(scope: DrawScope) = with(scope) {
        translate(-x.toPx(), -y.toPx()) { drawLayer(group.layer) }
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) = draw(this)
}

private val BLUR = 30.dp
