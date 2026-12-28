package dev.atv.launcher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.atv.launcher.ui.glass.artGlass
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.lerp
import kotlin.math.abs
import kotlin.math.roundToInt

private const val BUTTON_TOP = 874f
private const val BUTTON_HEIGHT = 66f
private const val BUTTON_PADDING = 36f
private const val BUTTON_GAP = 28f
private const val GLYPH_ROOM = 34f
private const val DOT_TOP = 1002f
private const val DOT_PITCH = 24f
private const val MAX_DOTS = 9

/** Buttons and page dots of the full-screen Top Shelf. Composed only while it is (partly) open. */
@Composable
internal fun FullShelfControls(scene: ShelfScene) {
    val hero = scene.heroes.current ?: return
    val state = scene.state
    val playWidth = labelWidth((hero.play.width / scene.px) + GLYPH_ROOM)
    val openWidth = labelWidth(hero.open.width / scene.px)
    Box(Modifier.fillMaxSize()) {
        ShelfButton(scene, 0, left = { HomeMetrics.MARGIN }, width = playWidth, label = { it.play }) {
            scene.heroes.current?.let { state.play(it.item) }
        }
        ShelfButton(
            scene, 1, left = { HomeMetrics.MARGIN + playWidth.value + BUTTON_PADDING * 2 + BUTTON_GAP },
            width = openWidth, label = { it.open },
        ) { state.shelfId?.let(state::openItem) }
        Spacer(Modifier.fillMaxSize().graphicsLayer {}.drawBehind { drawDots(scene) })
    }
}

/** Capsules stretch to fit a new label instead of jumping. */
@Composable
private fun labelWidth(target: Float): Animatable<Float, *> {
    val width = remember { Animatable(target) }
    LaunchedEffect(target) { width.animateTo(target, Motion.focusOut) }
    return width
}

/** A glass capsule that turns solid white when highlighted. Its label fades with the page. */
@Composable
private fun ShelfButton(
    scene: ShelfScene,
    index: Int,
    left: () -> Float,
    width: Animatable<Float, *>,
    label: (Hero) -> Picture,
    onTap: () -> Unit,
) {
    val state = scene.state
    val palette = LocalPalette.current
    val highlighted = state.area == Area.FullShelf && state.shelfButton == index
    val focus = remember { Animatable(if (highlighted) 1f else 0f) }
    LaunchedEffect(highlighted) {
        focus.animateTo(if (highlighted) 1f else 0f, if (highlighted) Motion.focusIn else Motion.focusOut)
    }
    val tap by rememberUpdatedState(onTap)
    val dark = remember(palette) { ColorFilter.tint(palette.focusText) }
    // Entering, the buttons rise into place together with the text above them.
    fun top() = BUTTON_TOP + 46f * (1f - state.full.value)
    Spacer(
        Modifier
            .layout { measurable, _ ->
                val w = ((width.value + BUTTON_PADDING * 2) * scene.px).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, (BUTTON_HEIGHT * scene.px).roundToInt()))
                layout(w, placeable.height) {
                    placeable.placeWithLayer((left() * scene.px).roundToInt(), (top() * scene.px).roundToInt()) {
                        alpha = fade(state.full.value * 1.8f - 0.8f)
                        val scale = lerp(1f, 1.05f, focus.value)
                        scaleX = scale
                        scaleY = scale
                    }
                }
            }
            .pointerInput(scene) { detectTapGestures { tap() } }
            .artGlass(
                remember(scene) { ArtBackdrop(scene) { Offset(left() * scene.px, top() * scene.px) } },
                (BUTTON_HEIGHT / 2).dp,
            ) { drawGlassArt(scene, Offset(left() * scene.px, top() * scene.px)) }
            .drawBehind {
                val on = focus.value.coerceIn(0f, 1f)
                if (on > 0f) drawRect(Color.White, alpha = on)
                val heroes = scene.heroes.items
                for (i in heroes.indices) {
                    val text = label(heroes[i])
                    val alpha = heroes[i].alpha.value
                    var x = BUTTON_PADDING * scene.px
                    val y = (size.height - text.height) / 2
                    if (index == 0) {
                        drawPlay(x, scene.px, Color.White, alpha * (1f - on))
                        drawPlay(x, scene.px, palette.focusText, alpha * on)
                        x += GLYPH_ROOM * scene.px
                    }
                    with(text) {
                        draw(x, y, alpha * (1f - on))
                        draw(x, y, alpha * on, dark)
                    }
                }
            },
    )
}

private val PlayShape = Path().apply {
    moveTo(0f, 0f)
    lineTo(17f, 10f)
    lineTo(0f, 20f)
    close()
}
private val PlayEdge = Stroke(width = 4f, join = StrokeJoin.Round)

private fun DrawScope.drawPlay(x: Float, px: Float, color: Color, alpha: Float) {
    if (alpha <= 0.004f) return
    translate(x + 2f * px, size.height / 2 - 10f * px) {
        scale(px, px, Offset.Zero) {
            drawPath(PlayShape, color, alpha)
            drawPath(PlayShape, color, alpha, PlayEdge)
        }
    }
}

/** Page dots. With many pages only nine show at a time and the outer ones shrink. */
private fun DrawScope.drawDots(scene: ShelfScene) {
    val pages = scene.pages
    val alpha = fade(scene.state.full.value * 1.8f - 0.8f)
    if (pages < 2 || alpha <= 0f) return
    val at = scene.dot.value
    val shown = minOf(pages, MAX_DOTS)
    val first = (at - (shown - 1) / 2f).coerceIn(0f, (pages - shown).toFloat())
    val last = first + shown - 1
    val left = size.width / 2 - (shown - 1) / 2f * DOT_PITCH * scene.px
    for (i in 0 until pages) {
        val beyond = maxOf(first - i, i - last)
        if (beyond >= 1f) continue
        var size = 1f - beyond.coerceAtLeast(0f)
        if (first > 0f) size = minOf(size, ((i - first + 1f) / 2.5f).coerceAtLeast(0.45f))
        if (last < pages - 1) size = minOf(size, ((last - i + 1f) / 2.5f).coerceAtLeast(0.45f))
        if (beyond > 0f) size *= 1f - beyond
        val active = (1f - abs(i - at)).coerceIn(0f, 1f)
        drawCircle(
            Color.White, radius = 5.5f * size * scene.px,
            center = Offset(left + (i - first) * DOT_PITCH * scene.px, DOT_TOP * scene.px),
            alpha = alpha * lerp(0.36f, 1f, active),
        )
    }
}
