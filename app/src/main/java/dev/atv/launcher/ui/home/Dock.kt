package dev.atv.launcher.ui.home

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.atv.launcher.ui.glass.artGlass

/** The glass behind the dock icons. */
@Composable
internal fun DockPlatter(stage: HomeStage) {
    val metrics = stage.state.metrics
    // The same position moves the glass and picks the artwork it refracts, so they never drift apart.
    val origin: DrawScope.() -> Offset = remember(stage) {
        { Offset(stage.state.metrics.platterLeft * density, stage.platterTop * density) }
    }
    val backdrop = remember(stage) { ArtBackdrop(stage.scene, origin) }
    Spacer(
        Modifier
            .graphicsLayer {
                val top = stage.platterTop
                if (top > HomeMetrics.HEIGHT || top + metrics.platterHeight < 0f) alpha = 0f
                translationX = metrics.platterLeft * density
                translationY = top * density
            }
            .size(metrics.platterWidth.dp, metrics.platterHeight.dp)
            .artGlass(backdrop, metrics.platterRadius.dp) { drawGlassArt(stage.scene, origin()) },
    )
}
