package dev.atv.launcher.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.R
import dev.atv.launcher.data.Sound
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.rimBrush
import dev.atv.launcher.ui.home.HomeMetrics
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.home.TileImage
import dev.atv.launcher.ui.home.TileMotion
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** An open folder. Its icons fly out of the folder's tile onto the Home Screen's own grid. */
class FolderOverlay(val home: HomeState, val folderId: String) : Overlay() {
    private val graph get() = home.graph
    private val scope = CoroutineScope(AndroidUiDispatcher.Main + SupervisorJob())
    private val motions = HashMap<String, TileMotion>()
    private val scroll = Animatable(0f)
    private val columns get() = home.metrics.columns
    private val visibleRows get() = ((HomeMetrics.HEIGHT + 40f - FIRST_ROW) / home.metrics.rowPitch).toInt()

    private var apps by mutableStateOf(emptyList<String>())
    private var name by mutableStateOf("")
    private var focusedId by mutableStateOf<String?>(null)
    private var titleFocused by mutableStateOf(false)
    private var titlePressed by mutableStateOf(false)
    private var carrying by mutableStateOf(false)

    init {
        sync(animate = false)
    }

    override fun onClosed() = scope.cancel()

    private fun motion(id: String): TileMotion = motions.getOrPut(id) {
        val index = apps.indexOf(id).coerceAtLeast(0)
        TileMotion(scope, (index % columns).toFloat(), (index / columns).toFloat(), id.hashCode())
    }

    /** Follows the layout: apps get reordered, moved out or uninstalled while the folder is open. */
    private fun sync(animate: Boolean) {
        val folder = home.layout.folder(folderId)
        if (folder == null) {
            close()
            return
        }
        val focusedIndex = apps.indexOf(focusedId)
        apps = folder.apps
        name = folder.name
        motions.keys.retainAll(apps.toSet())
        apps.forEachIndexed { i, id ->
            motion(id).moveTo((i % columns).toFloat(), (i / columns).toFloat(), animate && !graph.settings.reduceMotion)
        }
        if (focusedId !in apps) {
            carrying = false
            focusedId = null
            focusApp(apps[focusedIndex.coerceIn(0, apps.lastIndex)], null)
        }
        syncScroll()
    }

    private fun syncScroll() {
        val rows = (apps.size + columns - 1) / columns
        val row = if (titleFocused) 0 else apps.indexOf(focusedId) / columns
        // One more row stays visible below the focused one whenever there is one.
        val target = (row - (visibleRows - 2)).coerceIn(0, (rows - visibleRows).coerceAtLeast(0)).toFloat()
        if (scroll.targetValue != target) scope.launch { scroll.animateTo(target, Motion.scroll) }
    }

    private fun focusApp(id: String, from: Dir?) {
        if (id != focusedId || titleFocused) {
            focusedId?.let { motions[it]?.unfocus() }
            motion(id).focus(from, tilt = !graph.settings.reduceMotion)
        }
        focusedId = id
        titleFocused = false
        syncScroll()
    }

    private fun focusTitle() {
        focusedId?.let { motions[it]?.unfocus() }
        titleFocused = true
        syncScroll()
    }

    override fun onMove(dir: Dir, repeat: Boolean) {
        val index = apps.indexOf(focusedId)
        val moved = when {
            titleFocused -> (dir == Dir.Down && index >= 0).also { if (it) focusApp(apps[index], dir) }
            carrying -> neighbour(index, dir)?.let { carryTo(index, it) } != null
            dir == Dir.Up && index < columns -> true.also { focusTitle() }
            else -> neighbour(index, dir)?.let { focusApp(apps[it], dir) } != null
        }
        if (moved) {
            graph.sounds.play(Sound.Move)
        } else if (!repeat) {
            graph.sounds.play(Sound.Edge)
            if (!titleFocused && !graph.settings.reduceMotion) focusedId?.let { motion(it).nudge(dir) }
        }
    }

    private fun neighbour(index: Int, dir: Dir): Int? = when (dir) {
        Dir.Left -> (index - 1).takeIf { index % columns > 0 }
        Dir.Right -> (index + 1).takeIf { index % columns < columns - 1 && index < apps.lastIndex }
        Dir.Up -> (index - columns).takeIf { it >= 0 }
        Dir.Down -> (index + columns).coerceAtMost(apps.lastIndex)
            .takeIf { index / columns < apps.lastIndex / columns }
    }

    private fun carryTo(from: Int, to: Int) {
        graph.edit { reorderInFolder(folderId, from, to) }
        sync(animate = true)
    }

    private fun carry(up: Boolean) {
        carrying = up
        focusedId?.let { motion(it).lift(up) }
    }

    override fun onSelectDown() {
        if (titleFocused) titlePressed = true else focusedId?.let { motion(it).press() }
    }

    override fun onSelectCancel() {
        titlePressed = false
        focusedId?.let { motions[it]?.release() }
    }

    override fun onSelect() {
        onSelectCancel()
        graph.sounds.play(Sound.Select)
        when {
            titleFocused -> home.renameFolder(folderId)
            carrying -> carry(false)
            else -> focusedId?.let { id -> graph.apps[id]?.let { home.openApp(it, rect(id)) } }
        }
    }

    override fun onHoldSelect(): Boolean {
        if (titleFocused || carrying) return false
        val id = focusedId ?: return false
        onSelectCancel()
        graph.sounds.play(Sound.Select)
        home.openAppMenu(graph.apps[id] ?: return false, rect(id))
        return true
    }

    override fun onPlayPause() {
        if (titleFocused || focusedId == null) return
        graph.sounds.play(Sound.Select)
        carry(!carrying)
    }

    override fun onBack() {
        graph.sounds.play(Sound.Back)
        if (carrying) carry(false) else close()
    }

    /** Where an app is drawn at its focused size, in points. */
    private fun rect(id: String): Rect {
        val m = home.metrics
        val motion = motion(id)
        val scale = lerp(1f, m.focusScale, motion.focus.value)
        val w = m.iconWidth * scale
        val h = m.iconHeight * scale
        val left = m.x(motion.column.value) + (m.iconWidth - w) / 2
        val top = y(motion.row.value) + (m.iconHeight - h) / 2
        return Rect(left, top, left + w, top + h)
    }

    private fun y(row: Float) = FIRST_ROW + (row - scroll.value) * home.metrics.rowPitch

    @Composable
    override fun Content(backdrop: Backdrop?) {
        LaunchedEffect(Unit) {
            snapshotFlow { home.layout.folder(folderId) to home.metrics }.collect { if (!closing) sync(animate = true) }
        }
        LaunchedEffect(closing) {
            if (closing) focusedId?.let { motions[it]?.unfocus() }
        }
        Frost(backdrop, rememberWallpaper(home), dim = 0.5f) { presence.value }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onBack() } }) {
            apps.forEachIndexed { index, id -> key(id) { Tile(id, index) } }
            Title()
            Hint()
        }
    }

    /** Places a tile between its miniature on the folder's icon and its slot in the open grid. */
    private fun GraphicsLayerScope.fly(motion: TileMotion, index: Int) {
        val m = home.metrics
        val p = presence.value
        var x = m.x(motion.column.value)
        var y = y(motion.row.value)
        val folderGone = closing && home.layout.folder(folderId) == null
        if (p != 1f) {
            if (folderGone || graph.settings.reduceMotion) {
                alpha = p.coerceIn(0f, 1f)
            } else {
                val tile = home.tileRect(folderId)
                val k = tile.width / 250f
                val shown = index < MINI_COLUMNS * MINI_ROWS
                val column = if (shown) index % MINI_COLUMNS else 1
                val row = if (shown) index / MINI_COLUMNS else 1
                val scale = lerp(MINI_WIDTH * k / m.iconWidth, 1f, p)
                scaleX = scale
                scaleY = scale
                x = lerp(tile.left + k * (MINI_LEFT + column * MINI_PITCH_X), x, p)
                y = lerp(tile.top + k * (MINI_TOP + row * MINI_PITCH_Y), y, p)
                // Only nine apps fit on the folder's icon; the others appear on the way.
                if (!shown) alpha = p.coerceIn(0f, 1f)
            }
        }
        // The focused icon's shadow reaches outside this layer and must not be cut off while fading.
        compositingStrategy = CompositingStrategy.ModulateAlpha
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = x.dp.toPx()
        translationY = y.dp.toPx()
    }

    @Composable
    private fun Tile(id: String, index: Int) {
        val m = home.metrics
        val motion = motion(id)
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0, motion.z) }
                }
                .graphicsLayer { fly(motion, index) }
                .size(m.iconWidth.dp, m.iconHeight.dp)
                .pointer(
                    onPoint = { if (!carrying) focusApp(id, null) },
                    onHold = { onHoldSelect() },
                    onTap = ::onSelect,
                ),
        ) {
            TileImage(
                graph = graph,
                id = id,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val f = motion.focus.value
                    val scale = lerp(1f, m.focusScale, f) *
                        (1f - 0.07f * motion.press.value) * (1f + 0.07f * motion.lift.value)
                    scaleX = scale
                    scaleY = scale
                    if (f > 0f) {
                        rotationY = motion.tiltX.value * MAX_LEAN * f
                        rotationX = -motion.tiltY.value * MAX_LEAN * f
                        cameraDistance = 12f * density
                    }
                },
                focus = { motion.focus.value },
                tiltX = { motion.tiltX.value },
                tiltY = { motion.tiltY.value },
            )
            Label(
                text = graph.apps[id]?.label.orEmpty(),
                size = 29f,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .requiredWidth((m.pitchX + 60f).dp)
                    .graphicsLayer {
                        val f = motion.focus.value
                        alpha = (f * presence.value * (1f - motion.lift.value)).coerceIn(0f, 1f)
                        val bottom = m.iconHeight * (1f + lerp(1f, m.focusScale, f)) / 2
                        translationY = (bottom + LABEL_GAP).dp.toPx()
                    },
                align = TextAlign.Center,
                shadow = LocalPalette.current.dark,
            )
        }
    }

    /** The folder's name, which turns into a button for renaming it. */
    @Composable
    private fun BoxScope.Title() {
        val palette = LocalPalette.current
        val focus = highlight(titleFocused)
        val press = highlight(titleFocused && titlePressed)
        // The prompt for a new name opens in this very place.
        val renaming = highlight(home.overlays.top is TextPromptOverlay)
        val rim = rimBrush()
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = (TITLE_CENTER - TITLE_HEIGHT / 2).dp)
                .graphicsLayer {
                    val scale = 1f + 0.03f * focus.value - 0.04f * press.value
                    scaleX = scale
                    scaleY = scale
                    alpha = (presence.value * (1f - renaming.value)).coerceIn(0f, 1f)
                    translationY = (-scroll.value * home.metrics.rowPitch).dp.toPx()
                }
                .height(TITLE_HEIGHT.dp)
                .widthIn(max = 1500.dp)
                .pointer(
                    onPoint = { if (!carrying && !titleFocused) focusTitle() },
                    onTap = ::onSelect,
                )
                .drawBehind {
                    val f = focus.value.coerceIn(0f, 1f)
                    if (f == 0f) return@drawBehind
                    val radius = CornerRadius(size.height / 2)
                    drawRoundRect(palette.text, cornerRadius = radius, alpha = 0.2f * f)
                    drawRoundRect(rim, cornerRadius = radius, alpha = f, style = Stroke(1.5f.dp.toPx()))
                }
                .padding(horizontal = 92.dp),
            contentAlignment = Alignment.Center,
        ) {
            Label(name, 57f, weight = FontWeight.Bold, align = TextAlign.Center)
            TintIcon(
                R.drawable.ic_pencil, 36.dp,
                Modifier.align(Alignment.CenterEnd).offset(x = 60.dp)
                    .graphicsLayer { alpha = focus.value.coerceIn(0f, 1f) },
            ) { palette.text }
        }
    }

    @Composable
    private fun BoxScope.Hint() {
        val moving = highlight(carrying)
        val color = LocalPalette.current.secondary
        for (active in booleanArrayOf(false, true)) {
            Label(
                text = stringResource(if (active) R.string.folder_hint_moving else R.string.folder_hint),
                size = 22f,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).graphicsLayer {
                    val m = moving.value.coerceIn(0f, 1f)
                    alpha = (if (active) m else 1f - m) * presence.value.coerceIn(0f, 1f)
                },
                color = color,
            )
        }
    }
}

// In points and degrees, the same as on the Home Screen. The miniatures are those on a folder's
// tile of 250 x 150.
private const val FIRST_ROW = 300f
private const val LABEL_GAP = 13f
private const val MAX_LEAN = 14f
private const val TITLE_CENTER = 110f
private const val TITLE_HEIGHT = 96f
private const val MINI_COLUMNS = 3
private const val MINI_ROWS = 3
private const val MINI_LEFT = 26f
private const val MINI_TOP = 14f
private const val MINI_WIDTH = 58f
private const val MINI_PITCH_X = 70.5f
private const val MINI_PITCH_Y = 44.5f
