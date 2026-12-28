package dev.atv.launcher.ui.home

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.R
import dev.atv.launcher.data.ShelfStyle
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.lerp
import dev.atv.launcher.ui.theme.textStyle
import kotlin.math.ceil

/** Remembers the scene and runs it. Must be called inside TvTheme. */
@Composable
fun rememberShelfScene(state: HomeState): ShelfScene {
    val scope = rememberCoroutineScope()
    val px = LocalDensity.current.density
    val palette = LocalPalette.current
    val scene = remember(state, px) { ShelfScene(state, scope, px, palette) }
    SideEffect { scene.palette = palette }
    LaunchedEffect(scene) { scene.run() }
    return scene
}

/** Full-screen artwork: sharp behind the dock, melting into blurred wallpaper behind the grid. */
@Composable
fun ShelfBackground(scene: ShelfScene) = Canvas { drawArt(scene, Offset.Zero, glass = false) }

/** Everything in front of the artwork: title, cards, full-screen shelf, page dots, chevron. */
@Composable
fun ShelfContent(scene: ShelfScene) {
    val state = scene.state
    Box(Modifier.fillMaxSize()) {
        Canvas { drawHeroes(scene) }
        Canvas { drawCardRows(scene) }
        ShelfHint(scene)
        val touchable by remember(scene) {
            derivedStateOf { state.showsCards && state.page.value < 0.5f && state.full.value < 0.5f }
        }
        if (touchable) CardTaps(scene)
        val fullScreen by remember(scene) { derivedStateOf { state.full.value > 0.001f } }
        if (fullScreen) FullShelfControls(scene)
    }
}

/** A full-screen drawing in a render node of its own, so redrawing it leaves the rest alone. */
@Composable
private fun Canvas(draw: DrawScope.() -> Unit) =
    Spacer(Modifier.fillMaxSize().graphicsLayer {}.drawBehind(draw))

@Composable
private fun CardTaps(scene: ShelfScene) {
    val state = scene.state
    Spacer(
        Modifier
            .offset(y = state.metrics.cardsTop.dp)
            .fillMaxWidth()
            .height(CARD_HEIGHT.dp)
            .pointerInput(scene) {
                detectTapGestures { at -> scene.rows.current?.cardAt(at.x / scene.px)?.let { state.play(it.item) } }
            },
    )
}

/** The chevron above the dock, with a few words of help when there are no cards to go to first. */
@Composable
private fun ShelfHint(scene: ShelfScene) {
    val state = scene.state
    val visible by remember(scene) { derivedStateOf { state.shelfItems.isNotEmpty() } }
    if (!visible) return
    val text = LocalResources.current.getString(R.string.shelf_full_screen_hint)
    val words = state.graph.settings.shelfStyle == ShelfStyle.FullScreen
    val measurer = rememberTextMeasurer(1)
    Spacer(
        Modifier.fillMaxSize()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                translationY = state.metrics.shelfTravel(state.page.value).dp.toPx()
                alpha = HINT_ALPHA * fade(1f - state.page.value * 6f) * fade(1f - state.full.value * 3f) *
                    fade(1f - state.cards.value)
            }
            .drawWithCache {
                val middle = size.width / 2
                val y = (state.metrics.shelfFloor - if (words) 60f else 34f).dp.toPx()
                val chevron = Path().apply {
                    moveTo(middle - 25f.dp.toPx(), y + 5f.dp.toPx())
                    lineTo(middle, y - 5f.dp.toPx())
                    lineTo(middle + 25f.dp.toPx(), y + 5f.dp.toPx())
                }
                val stroke = Stroke(5f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val label = if (words) measurer.measure(text, textStyle(22f, FontWeight.SemiBold)) else null
                onDrawBehind {
                    drawPath(chevron, Color.White, style = stroke)
                    label?.let { drawText(it, topLeft = Offset(middle - it.size.width / 2, y + 16f.dp.toPx())) }
                }
            },
    )
}

private const val HINT_ALPHA = 0.55f

// Artwork ---------------------------------------------------------------------------------------

/**
 * Draws the softly blurred artwork (with its scrim) as seen through a glass element whose top-left
 * corner is at [origin] (in pixels on screen). Cheap: two bitmaps at most.
 */
fun DrawScope.drawGlassArt(scene: ShelfScene, origin: Offset) = drawArt(scene, origin, glass = true)

/** The same as a Backdrop for Kyant's library. [origin] is read while drawing. */
class ArtBackdrop(private val scene: ShelfScene, private val origin: DrawScope.() -> Offset) : Backdrop {
    override val isCoordinatesDependent = false
    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) = drawGlassArt(scene, origin())
}

private fun DrawScope.drawArt(scene: ShelfScene, origin: Offset, glass: Boolean) {
    val state = scene.state
    val page = state.page.value.coerceIn(0f, 1f)
    val width = HomeMetrics.WIDTH * scene.px
    val height = HomeMetrics.HEIGHT * scene.px
    // What this element covers, a little larger because artwork is scaled while it settles.
    val margin = if (glass) 80f * scene.px else 0f
    val area = Offset(origin.x - margin, origin.y - margin)
    val areaSize = Size(size.width + margin * 2, size.height + margin * 2)
    val screen = IntSize(ceil(width).toInt(), ceil(height).toInt())
    var luminance = 0f

    translate(-origin.x, -origin.y) {
        val layers = scene.layers
        for (i in layers.indices) {
            val layer = layers[i]
            val alpha = layer.alpha.value.coerceIn(0f, 1f)
            if (alpha <= 0f) continue
            luminance = lerp(luminance, layer.art.luminance, alpha)
            // Opacities that make "old art under (sharp melting into blurred)" exact without
            // rendering anything offscreen.
            val blurred = alpha * page
            val sharp = if (blurred >= 1f) 0f else alpha * (1f - page) / (1f - blurred)
            withTransform({
                val settle = 1f + SETTLE_SCALE * layer.settle.value
                if (settle != 1f) scale(settle, settle, Offset(width / 2, height / 2))
            }) {
                if (glass) {
                    if (sharp > 0f) drawRect(layer.glass, area, areaSize, sharp)
                    if (blurred > 0f) drawRect(layer.wallpaper, area, areaSize, blurred)
                } else {
                    if (sharp > 0f) drawImage(layer.art.sharp, dstSize = screen, alpha = sharp)
                    if (blurred > 0f) drawImage(layer.art.wallpaper, dstSize = screen, alpha = blurred)
                }
            }
        }
        drawScrims(scene, page, luminance, width, height, area, areaSize)
    }
}

/** Darkens (or in light mode, lightens) what lies behind text and icons. */
private fun DrawScope.drawScrims(
    scene: ShelfScene, page: Float, luminance: Float, width: Float, height: Float, area: Offset, areaSize: Size,
) {
    val state = scene.state
    val full = state.full.value.coerceIn(0f, 1f)
    val dark = scene.palette.dark
    val bottom = area.y + areaSize.height

    // The top left corner while the title is there, the lower left of the full-screen shelf.
    val title = titleOpacity(scene) * fade(1f - page * 2f)
    val corner = title * lerp(0.42f, 0.85f, luminance)
    if (corner * (1f - full) > 0f && area.y < CORNER_HEIGHT * scene.px) {
        withTransform({ scale(CORNER_WIDTH * scene.px, CORNER_HEIGHT * scene.px, Offset.Zero) }) {
            drawRect(CornerBrush, Offset.Zero, Size(1f, 1f), corner * (1f - full))
        }
    }
    if (corner * full > 0f) {
        withTransform({
            translate(0f, height)
            scale(FULL_WIDTH * scene.px, -FULL_HEIGHT * scene.px, Offset.Zero)
        }) { drawRect(CornerBrush, Offset.Zero, Size(1f, 1f), (corner * full * 1.15f).coerceAtMost(1f)) }
    }

    if (!dark && page > 0f) drawRect(scene.palette.scrim, area, areaSize, 0.42f * page)
    // One gradient that slides up as the page scrolls; past its end the last colour continues.
    val rest = lerp(SCRIM_DOCK, SCRIM_CARDS - SCRIM_BRIGHT * luminance, if (dark) scene.shade.value else 0f)
    val top = lerp(rest, SCRIM_GRID, page) + 0.24f * full
    val from = maxOf(top * height, area.y)
    if (from < bottom) {
        val length = SCRIM_LENGTH * height
        translate(0f, top * height) {
            drawRect(
                if (dark) DarkScrim(length) else LightScrim(length),
                Offset(area.x.coerceAtLeast(0f), from - top * height),
                Size(minOf(areaSize.width, width), bottom - from),
                alpha = if (dark) 1f else 1f - full,
            )
        }
    }
}

private fun titleOpacity(scene: ShelfScene): Float {
    var most = 0f
    val heroes = scene.heroes.items
    for (i in heroes.indices) most = maxOf(most, heroes[i].alpha.value)
    return most
}

/** A vertical gradient of a fixed length in pixels, rebuilt only when the length changes. */
private class Scrim(private vararg val stops: Pair<Float, Color>) {
    private var length = 0f
    private var brush: Brush? = null

    operator fun invoke(length: Float): Brush {
        brush?.let { if (this.length == length) return it }
        this.length = length
        return Brush.verticalGradient(*stops, startY = 0f, endY = length).also { brush = it }
    }
}

/** Follows the brightness measured down the edge of tvOS 26's Home Screen. */
private val DarkScrim = Scrim(
    0f to Color.Transparent,
    0.20f to Color(0x0D000000),
    0.38f to Color(0x33000000),
    0.50f to Color(0x57000000),
    0.62f to Color(0x7D000000),
    0.74f to Color(0xA8000000),
    0.86f to Color(0xD1000000),
    1f to Color(0xEE000000),
)

private val LightScrim = Scrim(
    0f to Color(0x00DFE3EA),
    0.18f to Color(0x12DFE3EA),
    0.38f to Color(0x4DDFE3EA),
    0.60f to Color(0x99DFE3EA),
    0.82f to Color(0xCCDFE3EA),
    1f to Color(0xDDDFE3EA),
)

private val CornerBrush = Brush.radialGradient(
    0f to Color(0xD0000000),
    0.35f to Color(0x8C000000),
    0.65f to Color(0x3C000000),
    0.85f to Color(0x0F000000),
    1f to Color.Transparent,
    center = Offset.Zero,
    radius = 1f,
)

private const val SETTLE_SCALE = 0.035f
private const val SCRIM_LENGTH = 0.45f

/** Where the scrim begins, as a fraction of the height. */
private const val SCRIM_DOCK = 0.56f
private const val SCRIM_CARDS = 0.54f
private const val SCRIM_GRID = 0.38f

/** Bright artwork needs the scrim to reach up behind the titles of the card rows. */
private const val SCRIM_BRIGHT = 0.14f

private const val CORNER_WIDTH = 1250f
private const val CORNER_HEIGHT = 560f
private const val FULL_WIDTH = 1700f
private const val FULL_HEIGHT = 1000f
