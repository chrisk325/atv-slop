package dev.atv.launcher.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.atv.launcher.R
import dev.atv.launcher.data.NetworkKind
import dev.atv.launcher.ui.glass.artGlass
import dev.atv.launcher.ui.overlay.ControlCenterOverlay
import dev.atv.launcher.ui.theme.Avatar
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.textStyle

private const val PILL_TOP = 53f
private const val PILL_RIGHT = 1871f
private const val PILL_HEIGHT = 60f

/** The clock in the top right corner, which opens Control Center. */
@Composable
internal fun StatusPill(stage: HomeStage, modifier: Modifier = Modifier) {
    val state = stage.state
    val graph = state.graph
    val system = graph.system
    val palette = LocalPalette.current
    val name = stringResource(R.string.status_control_center)
    var width by remember { mutableIntStateOf(0) }
    val origin: DrawScope.() -> Offset = remember { { Offset(PILL_RIGHT * density - width, PILL_TOP * density) } }
    val backdrop = remember(stage) { ArtBackdrop(stage.scene, origin) }
    Row(
        modifier
            .padding(top = PILL_TOP.dp, end = (HomeMetrics.WIDTH - PILL_RIGHT).dp)
            .graphicsLayer {
                val controls = state.overlays.items.lastOrNull { it is ControlCenterOverlay }?.presence?.value ?: 0f
                alpha = (1f - state.page.value * 1.8f).coerceIn(0f, 1f) * (1f - controls.coerceIn(0f, 1f))
                val scale = 1f + 0.08f * state.status.value
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0.7f, 0.5f)
            }
            .onSizeChanged { width = it.width }
            .height(PILL_HEIGHT.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = name
                role = Role.Button
                onClick {
                    state.openControlCenter()
                    true
                }
            }
            .pointerInput(state) {
                detectTapGestures { if (state.overlays.isEmpty) state.openControlCenter() }
            }
            .artGlass(backdrop, (PILL_HEIGHT / 2).dp) { drawGlassArt(stage.scene, origin()) }
            .drawBehind {
                val focus = state.status.value
                if (focus > 0f) drawRect(palette.focusFill, alpha = focus.coerceAtMost(1f))
            }
            .padding(start = 22.dp, end = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (graph.sleepAt != 0L) StatusIcon(R.drawable.ic_moon, state)
        if (system.network == NetworkKind.None) StatusIcon(R.drawable.ic_wifi_off, state)
        if (system.vpn) StatusIcon(R.drawable.ic_shield, state)
        if (system.headphones != null) StatusIcon(R.drawable.ic_headphones, state)
        if (system.controller) StatusIcon(R.drawable.ic_gamepad, state)
        BasicText(
            text = system.clock,
            style = textStyle(25f),
            maxLines = 1,
            color = { lerp(palette.text, palette.focusText, state.status.value.coerceIn(0f, 1f)) },
        )
        Avatar(graph.settings.profile, Modifier.size(50.dp))
    }
}

/** Drawn in both colours while the pill lights up, so the change needs no recomposition. */
@Composable
private fun StatusIcon(@DrawableRes icon: Int, state: HomeState) {
    val painter = painterResource(icon)
    val palette = LocalPalette.current
    val resting = remember(palette) { ColorFilter.tint(palette.text) }
    val focused = remember(palette) { ColorFilter.tint(palette.focusText) }
    Spacer(
        Modifier.size(26.dp).drawBehind {
            val focus = state.status.value.coerceIn(0f, 1f)
            with(painter) {
                if (focus < 1f) draw(size, 1f - focus, resting)
                if (focus > 0f) draw(size, focus, focused)
            }
        },
    )
}
