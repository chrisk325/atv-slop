package dev.atv.launcher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.atv.launcher.Graph
import dev.atv.launcher.R
import dev.atv.launcher.data.Appearance
import dev.atv.launcher.ui.glass.GlassMode
import dev.atv.launcher.ui.glass.LocalGlassMode
import dev.atv.launcher.ui.glass.artGlass
import dev.atv.launcher.ui.overlay.OverlayLayer
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.TvTheme
import dev.atv.launcher.ui.theme.lerp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime

/** What the parts of the Home Screen share. The animated positions are for drawing only. */
@Stable
internal class HomeStage(val state: HomeState, val scene: ShelfScene) {
    /** Runs from 0 to 1 once, when the first icons are ready. */
    val entrance = Animatable(if (state.graph.loaded) 1f else 0f)

    /** Top of a row of icons in points: scrolling, plus everything that pushes icons down. */
    fun rowTop(row: Float): Float {
        val y = state.metrics.y(row, state.page.value, state.scroll.value) +
            state.full.value * 340f + state.cards.value * 50f
        val arriving = 1f - entrance.value
        return if (arriving == 0f || state.graph.settings.reduceMotion) y else y + arriving * 80f
    }

    val platterTop: Float get() = rowTop(0f) - state.metrics.platterPadding
}

@Composable
fun HomeScreen(state: HomeState) {
    val settings = state.graph.settings
    val context = LocalContext.current
    val glass = remember(settings.glass, settings.glassCap) {
        GlassMode.resolve(context, settings.glass, settings.glassCap)
    }
    TvTheme(dark = isDark(state.graph)) {
        CompositionLocalProvider(LocalGlassMode provides glass) {
            val scene = rememberShelfScene(state)
            val stage = remember(state, scene) { HomeStage(state, scene) }
            val homeBackdrop = rememberLayerBackdrop()
            HomeEffects(stage)
            Box(Modifier.fillMaxSize()) {
                HomeContent(stage, homeBackdrop)
                EntranceCover(stage)
                OverlayLayer(state.overlays, homeBackdrop)
                // In front of overlays, because apps also open out of folders and the app switcher.
                ZoomLayer(state)
            }
        }
    }
}

/** Automatic follows the clock, as TVs rarely offer a system-wide dark mode. */
@Composable
private fun isDark(graph: Graph): Boolean = when (graph.settings.appearance) {
    Appearance.Dark -> true
    Appearance.Light -> false
    Appearance.Automatic -> remember(graph.system.clock) { LocalTime.now().hour !in 7..18 }
}

@Composable
private fun HomeEffects(stage: HomeStage) {
    val state = stage.state
    val graph = state.graph
    val settings = graph.settings
    val metrics = state.metrics
    val density = LocalDensity.current.density

    LaunchedEffect(metrics, density) {
        val size = metrics.tilePixels(density)
        graph.setTileSize(size.width, size.height)
    }
    LaunchedEffect(state) {
        var placed = false
        snapshotFlow { graph.layout to settings.iconSize }.collect { (layout, _) ->
            state.onLayoutChanged(animate = placed)
            placed = layout.dock.isNotEmpty() || layout.grid.isNotEmpty()
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { Triple(graph.shelves, settings.shelfDisabled, settings.hiddenShelfItems) }
            .collect { state.onShelvesChanged() }
    }
    LaunchedEffect(stage) {
        withContext(Dispatchers.Default) { TileLight.prepare() }
        if (stage.entrance.value == 1f) return@LaunchedEffect
        snapshotFlow { graph.loaded }.first { it }
        // Better to appear a moment later with all dock icons than to watch them pop in.
        withTimeoutOrNull(900) {
            snapshotFlow { state.layout.dock.all { graph.tile(it.id).value != null } }.first { it }
        }
        stage.entrance.animateTo(1f, tween(760, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)))
    }

    val jiggling by remember(state) { derivedStateOf { state.jiggle.value > 0f } }
    if (jiggling && !settings.reduceMotion) {
        LaunchedEffect(state) {
            var last = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                state.jiggleTime += (now - last) / 1e9f
                last = now
            }
        }
    }
}

@Composable
private fun HomeContent(stage: HomeStage, backdrop: LayerBackdrop) {
    val state = stage.state
    val covered by remember(state) {
        derivedStateOf {
            state.overlays.items.any { !it.usesBackdrop && !it.closing && it.presence.value >= 0.999f } ||
                (state.zoom?.progress?.value ?: 0f) >= 1f
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                if (covered) {
                    alpha = 0f
                    return@graphicsLayer
                }
                val zoom = state.zoom ?: return@graphicsLayer
                val scale = 1f + 0.06f * zoom.progress.value.coerceIn(0f, 1f)
                scaleX = scale
                scaleY = scale
                val centre = zoom.from.center
                transformOrigin = TransformOrigin(centre.x / HomeMetrics.WIDTH, centre.y / HomeMetrics.HEIGHT)
            }
            // Recording the screen a second time for panels to blur is only worth it while there is one.
            .then(if (state.overlays.usesBackdrop) Modifier.layerBackdrop(backdrop) else Modifier),
    ) {
        ShelfBackground(stage.scene)
        DockPlatter(stage)
        Tiles(stage)
        GridLabels(stage)
        ShelfContent(stage.scene)
        StatusPill(stage, Modifier.align(Alignment.TopEnd))
        EditHint(stage)
    }
}

/** Fades the first frame in from black without needing an off-screen layer for the content. */
@Composable
private fun EntranceCover(stage: HomeStage) {
    val visible by remember(stage) { derivedStateOf { stage.entrance.value < 1f } }
    if (visible) {
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                drawRect(Color.Black, alpha = (1f - stage.entrance.value).coerceIn(0f, 1f))
            },
        )
    }
}

private const val HINT_HEIGHT = 54f

/** Explains the remote while icons are being rearranged. */
@Composable
private fun BoxScope.EditHint(stage: HomeStage) {
    val state = stage.state
    val visible by remember(state) { derivedStateOf { state.jiggle.value > 0f } }
    if (!visible) return

    var width by remember { mutableIntStateOf(0) }
    val origin: DrawScope.() -> Offset = remember(stage) {
        { Offset((HomeMetrics.WIDTH * density - width) / 2f, stage.hintTop * density) }
    }
    val backdrop = remember(stage) { ArtBackdrop(stage.scene, origin) }
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .graphicsLayer {
                translationY = stage.hintTop * density
                alpha = state.jiggle.value.coerceIn(0f, 1f)
            }
            .onSizeChanged { width = it.width }
            .height(HINT_HEIGHT.dp)
            .artGlass(backdrop, (HINT_HEIGHT / 2).dp) { drawGlassArt(stage.scene, origin()) }
            .padding(horizontal = 30.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label(
            stringResource(if (state.carriedId != null) R.string.edit_hint_carrying else R.string.edit_hint_idle),
            size = 24f,
        )
    }
}

/** At the bottom of the grid, or just above the dock while that is what fills the bottom. */
private val HomeStage.hintTop: Float
    get() = lerp(
        state.metrics.y(0f, 0f, 0f) - state.metrics.platterPadding - HINT_HEIGHT - 24f,
        HomeMetrics.HEIGHT - HINT_HEIGHT - 22f,
        state.page.value,
    )
