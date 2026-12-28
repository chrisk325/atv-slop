package dev.atv.launcher.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.atv.launcher.Graph
import dev.atv.launcher.data.AppsRepository
import dev.atv.launcher.data.Sound
import dev.atv.launcher.model.Slot
import dev.atv.launcher.model.Zone
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.rimBrush
import dev.atv.launcher.ui.home.TileImage
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.focusAsState
import kotlinx.coroutines.launch

/** Rearranging the miniature dock at the top of the Dock page. */
@Stable
internal class DockEditor(private val graph: Graph) {
    /** True while the miniature dock has focus instead of the list below it. */
    var active by mutableStateOf(false)
        private set
    var carriedId by mutableStateOf<String?>(null)
        private set
    private var slot by mutableIntStateOf(0)
    val focusedId: String? get() = if (active) graph.layout.dock.getOrNull(slot)?.id else null

    fun enter(): Boolean {
        active = graph.layout.dock.isNotEmpty()
        slot = 0
        return active
    }

    fun leave() {
        active = false
        carriedId = null
    }

    fun move(dir: Dir): Boolean {
        val id = carriedId
        if (dir == Dir.Down && id == null) {
            leave()
            return true
        }
        val next = slot + dir.dx
        if (dir.dx == 0 || next !in graph.layout.dock.indices) return false
        if (id != null) graph.edit { move(id, Slot(Zone.Dock, next), it) }
        slot = next
        return true
    }

    fun select() {
        carriedId = if (carriedId == null) focusedId else null
    }

    /** Puts down a carried app, or else returns to the list. */
    fun back() = if (carriedId != null) carriedId = null else leave()

    fun tap(id: String) {
        val target = graph.layout.dock.indexOfFirst { it.id == id }
        if (target < 0) return
        active = true
        val carried = carriedId
        if (carried != null && carried != id) graph.edit { move(carried, Slot(Zone.Dock, target), it) }
        slot = target
        select()
        graph.sounds.play(Sound.Select)
    }
}

@Stable
private class DockTile(val id: String, index: Int, presence: Float) {
    val place = Animatable(index.toFloat())
    val presence = Animatable(presence)
}

/** The dock in miniature. Apps slide, appear and disappear as the real layout changes. */
@Composable
internal fun MiniDock(graph: Graph, editor: DockEditor, modifier: Modifier) {
    val palette = LocalPalette.current
    val columns = graph.settings.iconSize.columns
    val ids = graph.layout.dock.map { it.id }
    val tiles = remember { mutableStateListOf<DockTile>().apply { ids.forEachIndexed { i, id -> add(DockTile(id, i, 1f)) } } }
    LaunchedEffect(ids) {
        ids.forEachIndexed { i, id ->
            val tile = tiles.firstOrNull { it.id == id } ?: DockTile(id, i, 0f).also(tiles::add)
            launch { tile.place.animateTo(i.toFloat(), Motion.reorder) }
            launch { tile.presence.animateTo(1f, Motion.focusIn) }
        }
        tiles.filter { it.id !in ids }.forEach { tile ->
            launch {
                tile.presence.animateTo(0f, Motion.quick)
                tiles.remove(tile)
            }
        }
    }
    val radius = MINI_CORNER + MINI_PADDING
    Box(
        modifier
            .size(miniDockWidth(columns).dp, MINI_DOCK_HEIGHT.dp)
            .border(1.5f.dp, rimBrush(), RoundedCornerShape(radius.dp))
            .drawBehind {
                drawRoundRect(palette.rowFill, cornerRadius = CornerRadius(radius.dp.toPx()))
                // Free places stay visible, so it is clear how many apps still fit.
                for (i in 0 until columns) {
                    drawRoundRect(
                        palette.rowFill,
                        topLeft = Offset((MINI_PADDING + i * MINI_PITCH).dp.toPx(), MINI_PADDING.dp.toPx()),
                        size = Size(MINI_WIDTH.dp.toPx(), MINI_HEIGHT.dp.toPx()),
                        cornerRadius = CornerRadius(MINI_CORNER.dp.toPx()),
                        alpha = 0.6f,
                    )
                }
            },
    ) {
        for (tile in tiles) key(tile.id) { MiniTile(graph, editor, tile) }
    }
}

@Composable
private fun MiniTile(graph: Graph, editor: DockEditor, tile: DockTile) {
    val focused = editor.focusedId == tile.id
    val focus = focusAsState(focused)
    val lift = focusAsState(editor.carriedId == tile.id)
    TileImage(
        graph, tile.id,
        Modifier
            .zIndex(if (focused) 1f else 0f)
            .offset(MINI_PADDING.dp, MINI_PADDING.dp)
            .size(MINI_WIDTH.dp, MINI_HEIGHT.dp)
            .graphicsLayer {
                val shown = tile.presence.value
                translationX = tile.place.value * MINI_PITCH.dp.toPx()
                translationY = -6.dp.toPx() * lift.value
                alpha = shown.coerceIn(0f, 1f)
                scaleX = (0.6f + 0.4f * shown) * (1f + 0.15f * focus.value + 0.08f * lift.value)
                scaleY = scaleX
            }
            .pointerInput(tile) { detectTapGestures { editor.tap(tile.id) } },
        focus = focus::value,
    )
}

private const val MINI_WIDTH = 180f
private const val MINI_HEIGHT = 108f
private const val MINI_PITCH = 208f
private const val MINI_PADDING = 28f
private const val MINI_CORNER = MINI_HEIGHT * AppsRepository.CORNER_FRACTION
internal const val MINI_DOCK_HEIGHT = MINI_HEIGHT + MINI_PADDING * 2

private fun miniDockWidth(columns: Int) = MINI_PADDING * 2 + (columns - 1) * MINI_PITCH + MINI_WIDTH
