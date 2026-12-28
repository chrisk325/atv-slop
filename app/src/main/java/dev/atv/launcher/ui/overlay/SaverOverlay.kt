package dev.atv.launcher.ui.overlay

import android.graphics.Bitmap
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.Graph
import dev.atv.launcher.R
import dev.atv.launcher.data.SaverStyle
import dev.atv.launcher.data.ShelfArt
import dev.atv.launcher.model.ShelfItem
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.lerp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Date
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** The screen saver on top of Home. Any press ends it, except Right, which shows the next picture. */
class SaverOverlay(val graph: Graph) : Overlay() {
    override val usesBackdrop get() = false
    private var skips by mutableIntStateOf(0)

    override fun onMove(dir: Dir, repeat: Boolean) {
        if (dir == Dir.Right && graph.settings.saverStyle == SaverStyle.Artwork) {
            if (!repeat) skips++
        } else close()
    }

    override fun onSelect() = close()
    override fun onPlayPause() = close()
    override fun onHoldBack() = close()
    override fun onHoldSelect(): Boolean {
        close()
        return true
    }

    @Composable
    override fun Content(backdrop: Backdrop?) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) }) {
            SaverContent(graph, skips)
        }
    }
}

/** Drifting artwork or colour with a clock. Shared by the overlay and the system screen saver. */
@Composable
fun SaverContent(graph: Graph, skips: Int = 0) {
    var hasArt by remember { mutableStateOf(true) }
    val style = graph.settings.saverStyle
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val reveal = remember { Animatable(0f) }
        LaunchedEffect(Unit) { reveal.animateTo(1f, tween(REVEAL_MS, easing = FastOutSlowInEasing)) }
        if (style == SaverStyle.Artwork && hasArt) {
            Artwork(graph, skips) { hasArt = false }
        } else {
            Clouds(Modifier.graphicsLayer { alpha = reveal.value })
        }
        Clock(
            graph.system.clock,
            Modifier.align(Alignment.BottomStart).graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = reveal.value
            },
        )
    }
}

// Artwork -------------------------------------------------------------------------------------

private class Slide(val art: ShelfArt, val item: ShelfItem, val app: String, number: Int) {
    val alpha = Animatable(0f)
    val drift = Animatable(0f)

    /** Every picture wanders in a different direction. */
    val dx = if (number % 2 == 0) 1f else -1f
    val dy = if (number / 2 % 2 == 0) 0.6f else -0.6f
    val grows = number % 3 != 2
}

@Composable
private fun Artwork(graph: Graph, skips: Int, onNothing: () -> Unit) {
    val slides = remember { mutableStateListOf<Slide>() }
    val skip by rememberUpdatedState(skips)
    LaunchedEffect(graph) {
        val items = graph.apps.values
            .flatMap { app -> graph.shelfFor(app.id).map { it to app.label } }
            .filter { (item, _) -> item.artUri != null }
            .distinctBy { (item, _) -> item.artUri }
            .let { all -> all.filter { (item, _) -> item.wideArt }.ifEmpty { all } }
            .shuffled()
        var number = 0
        var failures = 0
        var next = 0

        suspend fun load(): Slide? {
            while (failures < items.size) {
                val (item, app) = items[next++ % items.size]
                val art = graph.art.art(item)
                if (art != null) {
                    failures = 0
                    return Slide(art, item, app, number++)
                }
                failures++
            }
            return null
        }

        coroutineScope {
            var slide = load()
            while (slide != null) {
                val current = slide
                slides += current
                launch { current.drift.animateTo(1f, tween(HOLD_MS + FADE_MS * 2, easing = LinearEasing)) }
                launch {
                    current.alpha.animateTo(1f, tween(FADE_MS, easing = FastOutSlowInEasing))
                    slides.removeAll(slides.takeWhile { it !== current })
                }
                val upcoming = async { load() }
                val seen = skip
                withTimeoutOrNull(HOLD_MS.toLong()) { snapshotFlow { skip }.first { it != seen } }
                slide = upcoming.await()
            }
        }
        onNothing()
    }

    for (slide in slides) key(slide) {
        Box(Modifier.fillMaxSize()) {
            Spacer(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        // One picture per layer: fading it needs no offscreen buffer.
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = slide.alpha.value
                        val t = if (slide.grows) slide.drift.value else 1f - slide.drift.value
                        val scale = lerp(1.06f, 1.18f, t)
                        scaleX = scale
                        scaleY = scale
                        val room = lerp(-0.028f, 0.028f, slide.drift.value)
                        translationX = size.width * room * slide.dx
                        translationY = size.height * room * slide.dy
                    }
                    .drawBehind {
                        drawImage(
                            slide.art.sharp,
                            dstSize = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt()),
                        )
                    },
            )
        }
    }
    Spacer(
        Modifier.fillMaxSize().graphicsLayer {}.drawBehind {
            translate(top = size.height / 2) { drawRect(Shade, size = Size(size.width, size.height / 2)) }
        },
    )
    for (slide in slides) key(slide) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 90.dp, bottom = 91.dp)
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        // The old name leaves early so the two never overlap legibly.
                        val leaving = slides.lastOrNull() !== slide
                        alpha = if (leaving) 1f - (slides.last().alpha.value * 2f).coerceAtMost(1f)
                        else (slide.alpha.value * 2f - 1f).coerceAtLeast(0f)
                    },
                horizontalAlignment = Alignment.End,
            ) {
                Label(slide.item.title, 31f, weight = FontWeight.SemiBold, color = Color.White, align = TextAlign.End, shadow = true)
                Label(slide.app, 25f, color = Color.White.copy(alpha = 0.7f), align = TextAlign.End, shadow = true)
            }
        }
    }
}

private val Shade = Brush.verticalGradient(
    0f to Color.Transparent,
    0.5f to Color.Black.copy(alpha = 0.30f),
    1f to Color.Black.copy(alpha = 0.72f),
)

// Drift ---------------------------------------------------------------------------------------

private class Cloud(
    color: Long, val radius: Float,
    val x: Double, val y: Double, val spanX: Double, val spanY: Double, val speedX: Double, val speedY: Double,
) {
    val brush = Color(color).let {
        Brush.radialGradient(
            0f to it, 0.35f to it.copy(alpha = it.alpha * 0.62f), 0.7f to it.copy(alpha = it.alpha * 0.16f),
            1f to it.copy(alpha = 0f), center = Offset.Zero, radius = 1f,
        )
    }
}

private val CloudShapes = listOf(
    Cloud(0xE61D3FA8, 0.66f, 0.25, 0.30, 0.22, 0.20, 0.061, 0.047),
    Cloud(0xD9682BB0, 0.58f, 0.70, 0.22, 0.24, 0.18, 0.043, 0.071),
    Cloud(0xC70C7F86, 0.54f, 0.48, 0.82, 0.30, 0.16, 0.053, 0.037),
    Cloud(0xBFC2477E, 0.42f, 0.86, 0.68, 0.20, 0.24, 0.067, 0.049),
    Cloud(0x99D9803F, 0.32f, 0.14, 0.76, 0.20, 0.18, 0.039, 0.059),
)

/**
 * Colour clouds rendered into a tiny buffer that the GPU then stretches over the screen: they are
 * far too soft for anyone to notice, and it costs next to nothing.
 */
@Composable
private fun Clouds(modifier: Modifier) {
    var seconds by remember { mutableDoubleStateOf(0.0) }
    val screen = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { seconds = (it - start) / 1e9 }
            delay(CLOUD_FRAME_MS)
        }
    }
    Box(modifier.fillMaxSize()) {
        val columns = 240
        val rows = (columns * screen.height / screen.width.coerceAtLeast(1)).coerceAtLeast(1)
        Spacer(
            Modifier
                .requiredSize(with(density) { columns.toDp() }, with(density) { rows.toDp() })
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    compositingStrategy = CompositingStrategy.Offscreen
                    scaleX = screen.width / size.width
                    scaleY = screen.height / size.height
                }
                .drawBehind {
                    drawRect(Color(0xFF05070F))
                    for (cloud in CloudShapes) {
                        val x = cloud.x + cloud.spanX * sin(seconds * cloud.speedX + cloud.y * 9)
                        val y = cloud.y + cloud.spanY * cos(seconds * cloud.speedY + cloud.x * 7)
                        val radius = size.width * cloud.radius
                        withTransform({
                            translate(size.width * x.toFloat(), size.height * y.toFloat())
                            scale(radius, radius, Offset.Zero)
                        }) {
                            drawRect(cloud.brush, Offset(-1f, -1f), Size(2f, 2f), blendMode = BlendMode.Screen)
                        }
                    }
                },
        )
        val grain = remember { grain() }
        Spacer(Modifier.fillMaxSize().graphicsLayer {}.drawBehind { drawRect(grain) })
    }
}

/** Barely visible noise, which keeps the smooth colours from breaking into bands. */
private fun grain(): Brush {
    val size = 128
    val random = Random(7)
    val pixels = IntArray(size * size) { android.graphics.Color.argb(random.nextInt(0, 7), 255, 255, 255) }
    val bitmap = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    return ShaderBrush(ImageShader(bitmap.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

// Clock ---------------------------------------------------------------------------------------

private val ClockFont = FontFamily(Font(R.font.clock))

/** Date and time. [tick] changes every minute, and with it the exact position, to spare the panel. */
@Composable
private fun Clock(tick: String, modifier: Modifier) {
    val context = LocalContext.current
    val now = remember(tick) { Calendar.getInstance() }
    val time = remember(now) {
        // Like on Apple's clocks, there is no AM or PM.
        DateFormat.format(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", now).toString()
    }
    val date = remember(now) {
        val pattern = DateFormat.getBestDateTimePattern(context.resources.configuration.locales[0], "EEEEMMMMd")
        DateFormat.format(pattern, Date(now.timeInMillis)).toString()
    }
    val x = remember { Animatable(0f) }
    val y = remember { Animatable(0f) }
    LaunchedEffect(now) {
        val minute = now.timeInMillis / 60_000
        launch { x.animateTo((sin(minute * 1.7) * 22).toFloat(), tween(CLOCK_MOVE_MS)) }
        launch { y.animateTo((cos(minute * 1.1) * 14).toFloat(), tween(CLOCK_MOVE_MS)) }
    }
    Column(
        modifier
            .padding(start = 90.dp, bottom = 64.dp)
            .graphicsLayer {
                translationX = x.value.dp.toPx()
                translationY = y.value.dp.toPx()
            },
    ) {
        Label(date, 36f, Modifier.padding(start = 6.dp), weight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.9f), shadow = true)
        BasicText(
            time,
            style = TextStyle(
                color = Color.White.copy(alpha = 0.94f),
                fontFamily = ClockFont,
                fontSize = 196.sp,
                lineHeight = 196.sp,
                letterSpacing = (-6).sp,
                fontFeatureSettings = "case",
            ),
        )
    }
}

private const val REVEAL_MS = 1600
private const val HOLD_MS = 14_000
private const val FADE_MS = 2_000

/** Clouds this soft and slow look the same at half the frame rate, for half the power. */
private const val CLOUD_FRAME_MS = 20L
private const val CLOCK_MOVE_MS = 3_000
