package dev.atv.launcher.ui.home

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.atv.launcher.model.FolderItem
import dev.atv.launcher.model.HomeItem
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.lerp
import dev.atv.launcher.ui.theme.textStyle
import kotlin.math.cos
import kotlin.math.sin

/** Room around a tile for its focused size and shadow before it counts as off screen. */
private const val OVERHANG = 90f
private const val MAX_LEAN = 14f

/** Every icon of the dock and the grid. One list, so an icon moving between them keeps its state. */
@Composable
internal fun Tiles(stage: HomeStage) {
    val layout = stage.state.layout
    Box(Modifier.fillMaxSize()) {
        for (item in layout.dock + layout.grid) key(item.id) { HomeTile(stage, item) }
    }
}

@Composable
private fun HomeTile(stage: HomeStage, item: HomeItem) {
    val state = stage.state
    val id = item.id
    val metrics = state.metrics
    // Creating the motion looks up the layout; observing that would recompose every tile on edits.
    val motion = remember(id) { Snapshot.withoutReadObservation { state.motion(id) } }
    val art = if (item is FolderItem) rememberFolderArt(state.graph, item) else state.graph.tile(id)
    val label = state.labelOf(item)
    Spacer(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0, zIndex = motion.z) }
            }
            .graphicsLayer { place(stage, motion) }
            .size(metrics.iconWidth.dp, metrics.iconHeight.dp)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick {
                    state.onPointerSelect(id)
                    true
                }
            }
            .pointerInput(id) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent().type == PointerEventType.Enter) state.focusFromPointer(id)
                }
            }
            .pointerInput(id) {
                detectTapGestures(onLongPress = { state.onPointerHold(id) }, onTap = { state.onPointerSelect(id) })
            }
            .drawBehind {
                val focus = motion.focus.value
                // An icon at rest only observes its focus, so nothing else ever makes it redraw.
                if (focus <= 0f) drawTile(art.value, 0f, 0f, 0f)
                else drawTile(art.value, focus, motion.tiltX.value, motion.tiltY.value, motion.lift.value)
            },
    )
}

internal fun HomeState.labelOf(item: HomeItem): String =
    if (item is FolderItem) item.name else graph.apps[item.id]?.label.orEmpty()

private fun GraphicsLayerScope.place(stage: HomeStage, motion: TileMotion) {
    val state = stage.state
    val metrics = state.metrics
    val y = stage.rowTop(motion.row.value)
    if (y > HomeMetrics.HEIGHT + OVERHANG || y + metrics.iconHeight < -OVERHANG) {
        alpha = 0f // The renderer skips the tile entirely.
        return
    }
    translationX = metrics.x(motion.column.value) * density
    translationY = y * density

    val focus = motion.focus.value
    val lift = motion.lift.value
    if (focus > 0f || lift > 0f) {
        val scale = lerp(1f, metrics.focusScale, focus) * (1f - 0.07f * motion.press.value) * (1f + 0.07f * lift)
        scaleX = scale
        scaleY = scale
        rotationY = motion.tiltX.value * MAX_LEAN * focus
        rotationX = -motion.tiltY.value * MAX_LEAN * focus
        cameraDistance = 12f * density
    }

    val jiggle = state.jiggle.value * (1f - lift)
    if (jiggle > 0f && !state.graph.settings.reduceMotion) {
        val phase = state.jiggleTime * (13.5f + motion.wobble * 0.45f) + motion.wobble
        rotationZ = sin(phase) * 1.1f * jiggle
        translationX += cos(phase * 0.83f) * 0.9f * jiggle * density
        translationY += cos(phase) * 1.3f * jiggle * density
    }
}

/**
 * The name under the focused grid icon. One layer draws whichever names are fading, instead of
 * every tile carrying a text of its own.
 */
@Composable
internal fun GridLabels(stage: HomeStage) {
    val state = stage.state
    val metrics = state.metrics
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val color = LocalPalette.current.text
    val texts = remember(measurer, color, metrics) { HashMap<String, TextLayoutResult>() }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer { }.drawBehind {
            val grid = state.layout.grid
            for (i in grid.indices) {
                val item = grid[i]
                val motion = state.motion(item.id)
                val focus = motion.focus.value
                if (focus <= 0.01f) continue
                val row = motion.row.value
                val alpha = focus.coerceAtMost(1f) * row.coerceIn(0f, 1f) * (1f - motion.lift.value.coerceIn(0f, 1f))
                if (alpha <= 0.01f) continue
                val name = state.labelOf(item)
                val text = texts.getOrPut(name) {
                    measurer.measure(
                        text = name,
                        style = textStyle(29f, color = color),
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        constraints = Constraints(maxWidth = (metrics.iconWidth * 1.3f).dp.roundToPx()),
                    )
                }
                val bottom = stage.rowTop(row) + metrics.iconHeight * (1f + lerp(1f, metrics.focusScale, focus)) / 2f
                val centre = metrics.x(motion.column.value) + metrics.iconWidth / 2f
                drawText(
                    textLayoutResult = text,
                    topLeft = Offset(centre * density - text.size.width / 2f, (bottom + LABEL_GAP) * density),
                    alpha = alpha,
                )
            }
        },
    )
}

/** To the top of the line box, which puts the capitals 20 points below the icon. */
private const val LABEL_GAP = 13f
