package dev.atv.launcher.ui.overlay

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.R
import dev.atv.launcher.data.Sound
import dev.atv.launcher.data.Sounds
import dev.atv.launcher.graph
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.panelGlass
import dev.atv.launcher.ui.home.HomeMetrics
import dev.atv.launcher.ui.home.TileImage
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.lerp
import dev.atv.launcher.ui.theme.textStyle
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One row of a context menu. With [children] it opens a submenu instead of running [action]. */
class MenuEntry(
    val label: String,
    @param:DrawableRes val icon: Int = 0,
    val destructive: Boolean = false,
    val children: List<MenuEntry> = emptyList(),
    val action: () -> Unit = {},
)

/** A list of rows: the menu itself, or a submenu that slides in over it. */
@Stable
private class MenuLevel(val title: String, val entries: List<MenuEntry>) {
    var index by mutableIntStateOf(0)
    val scroll = Animatable(0f)
    private val header = if (title.isEmpty()) 0f else HEADER
    private val fullHeight = PADDING * 2 + header + entries.size * ROW
    val height = fullHeight.coerceAtMost(HomeMetrics.HEIGHT - SCREEN_INSET * 2)

    /** Keeps the focused row in the middle of menus that are taller than the screen. */
    val scrollTarget: Float
        get() = (PADDING + header + (index + 0.5f) * ROW - height / 2).coerceIn(0f, fullHeight - height)
}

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
    private val levels = mutableStateListOf(MenuLevel(title, entries))
    private var depth by mutableIntStateOf(0)
    private var pressed by mutableStateOf(false)
    private var sounds: Sounds? = null
    private val level get() = levels[depth]

    private val width = if (tileRect == null) CENTRED_WIDTH else WIDTH
    private val left = when {
        tileRect == null -> (HomeMetrics.WIDTH - width) / 2
        tileRect.right + GAP + width <= HomeMetrics.WIDTH - SCREEN_INSET -> tileRect.right + GAP
        else -> (tileRect.left - GAP - width).coerceAtLeast(SCREEN_INSET)
    }
    private val anchorX = when {
        tileRect == null -> 0.5f
        left > tileRect.left -> 0f
        else -> 1f
    }
    private val anchorY = tileRect?.center?.y ?: (HomeMetrics.HEIGHT / 2)

    private fun top(height: Float) =
        (anchorY - height / 2).coerceIn(SCREEN_INSET, HomeMetrics.HEIGHT - SCREEN_INSET - height)

    override fun onMove(dir: Dir, repeat: Boolean) {
        pressed = false
        val moved = when (dir) {
            Dir.Up -> (level.index > 0).also { if (it) level.index-- }
            Dir.Down -> (level.index < level.entries.lastIndex).also { if (it) level.index++ }
            Dir.Right -> level.entries[level.index].let { entry ->
                entry.children.isNotEmpty().also { if (it) descend(entry) }
            }
            Dir.Left -> (depth > 0).also { if (it) depth-- }
        }
        if (moved) sounds?.play(Sound.Move) else if (!repeat) sounds?.play(Sound.Edge)
    }

    override fun onSelectDown() {
        pressed = true
    }

    override fun onSelectCancel() {
        pressed = false
    }

    override fun onSelect() {
        pressed = false
        sounds?.play(Sound.Select)
        val entry = level.entries[level.index]
        if (entry.children.isNotEmpty()) {
            descend(entry)
        } else {
            close()
            entry.action()
        }
    }

    override fun onBack() {
        sounds?.play(Sound.Back)
        if (depth > 0) depth-- else close()
    }

    private fun descend(entry: MenuEntry) {
        // The submenu left behind by going back stays around to animate; replace it now.
        while (levels.lastIndex > depth) levels.removeAt(levels.lastIndex)
        levels += MenuLevel(entry.label, entry.children)
        depth++
    }

    @Composable
    override fun Content(backdrop: Backdrop?) {
        val graph = LocalContext.current.graph
        SideEffect { sounds = graph.sounds }
        val reduceMotion = graph.settings.reduceMotion
        val height = remember { Animatable(level.height) }
        val slide = remember { Animatable(0f) }
        LaunchedEffect(depth) {
            launch { slide.animateTo(depth.toFloat(), Motion.overlayIn) }
            height.animateTo(level.height, Motion.overlayIn)
        }

        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { close() } }
                .drawBehind { drawRect(Color.Black, alpha = 0.45f * presence.value.coerceIn(0f, 1f)) },
        )
        if (tileRect != null) {
            TileImage(
                graph = graph,
                id = tileId,
                modifier = Modifier
                    .offset(tileRect.left.dp, tileRect.top.dp)
                    .size(tileRect.width.dp, tileRect.height.dp)
                    .graphicsLayer {
                        // Opens exactly on top of the real icon, and dissolves on closing because
                        // the action may have sent the real one somewhere else.
                        val scale = lerp(1f, 1.05f, presence.value)
                        scaleX = scale
                        scaleY = scale
                        alpha = if (closing) presence.value else 1f
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    },
                focus = { 1f },
            )
        }
        Box(
            Modifier
                .offset { IntOffset((left - HALO).dp.roundToPx(), (top(height.value) - HALO).dp.roundToPx()) }
                .graphicsLayer {
                    val p = presence.value
                    val h = height.value
                    val scale = if (reduceMotion) 1f else lerp(0.6f, 1f, p)
                    scaleX = scale
                    scaleY = scale
                    alpha = (p * 1.5f).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(
                        (HALO + anchorX * width) / (width + HALO * 2),
                        (HALO + anchorY - top(h)) / (h + HALO * 2),
                    )
                }
                // Fading clips to the layer's bounds, so they have to include the panel's shadow.
                .padding(HALO.dp)
                .layout { measurable, _ ->
                    val size = Constraints.fixed(width.dp.roundToPx(), height.value.dp.roundToPx())
                    val placeable = measurable.measure(size)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .pointerInput(Unit) { detectTapGestures {} }
                .panelGlass(backdrop, RADIUS.dp),
        ) {
            levels.forEachIndexed { i, level ->
                key(level) { Level(level, active = i == depth, submenu = i > 0) { i - slide.value } }
            }
        }
    }

    @Composable
    private fun Level(level: MenuLevel, active: Boolean, submenu: Boolean, distance: () -> Float) {
        LaunchedEffect(level.index) { level.scroll.animateTo(level.scrollTarget, Motion.scroll) }
        Column(
            Modifier
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .graphicsLayer {
                    val d = distance()
                    translationX = d * size.width * 0.6f
                    translationY = -level.scroll.value.dp.toPx()
                    alpha = (1f - abs(d) * 1.5f).coerceIn(0f, 1f)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .padding(vertical = PADDING.dp),
        ) {
            if (level.title.isNotEmpty()) Header(level.title, submenu)
            level.entries.forEachIndexed { i, entry ->
                val focused = active && level.index == i
                MenuRow(
                    entry = entry,
                    focused = focused,
                    pressed = focused && pressed,
                    onFocus = { if (active) level.index = i },
                    onClick = { if (active) onSelect() },
                )
            }
        }
    }

    @Composable
    private fun Header(title: String, submenu: Boolean) {
        val secondary = LocalPalette.current.secondary
        Row(
            Modifier.fillMaxWidth().height(HEADER.dp)
                .then(if (submenu) Modifier.pointer(onPoint = {}, onTap = ::onBack) else Modifier)
                .padding(start = if (submenu) 24.dp else 34.dp, end = 34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (submenu) TintIcon(R.drawable.ic_chevron_left, 28.dp, Modifier.padding(end = 6.dp)) { secondary }
            Label(title, 23f, color = secondary)
        }
    }
}

@Composable
private fun MenuRow(
    entry: MenuEntry,
    focused: Boolean,
    pressed: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    val fill = LocalPalette.current.focusFill
    val focus = highlight(focused)
    val press = highlight(pressed)
    val color = focusColor(focus, entry.destructive)
    val icon = if (entry.children.isNotEmpty()) R.drawable.ic_chevron_right else entry.icon
    Row(
        Modifier.fillMaxWidth().height(ROW.dp)
            .pointer(onPoint = onFocus, onTap = onClick)
            .graphicsLayer {
                val scale = 1f - 0.03f * press.value
                scaleX = scale
                scaleY = scale
            }
            .drawBehind {
                val f = focus.value.coerceIn(0f, 1f)
                if (f == 0f) return@drawBehind
                // The highlight grows into place from slightly inside its final bounds.
                val inset = PADDING.dp.toPx()
                val shrink = (1f - focus.value) * 8.dp.toPx()
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(inset + shrink, shrink / 2),
                    size = Size(size.width - (inset + shrink) * 2, size.height - shrink),
                    cornerRadius = CornerRadius(22.dp.toPx()),
                    alpha = f,
                )
            }
            .padding(horizontal = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(
            text = entry.label,
            modifier = Modifier.weight(1f).padding(end = 16.dp),
            style = textStyle(28f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = color,
        )
        if (icon != 0) TintIcon(icon, 34.dp, color = color)
    }
}

// In points.
private const val WIDTH = 430f
private const val CENTRED_WIDTH = 560f
private const val RADIUS = 34f
private const val PADDING = 10f
private const val ROW = 66f
private const val HEADER = 52f
private const val GAP = 30f
private const val SCREEN_INSET = 40f

/** Room around the panel for its shadow. */
private const val HALO = 110f
