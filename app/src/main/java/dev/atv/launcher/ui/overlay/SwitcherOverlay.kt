package dev.atv.launcher.ui.overlay

import android.app.ActivityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.R
import dev.atv.launcher.data.AppEntry
import dev.atv.launcher.data.Sound
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.home.HomeMetrics
import dev.atv.launcher.ui.home.HomeState
import dev.atv.launcher.ui.home.TileImage
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

private val CardShape = RoundedCornerShape(40.dp)
private val CardShadow = Shadow(radius = 60.dp, color = Color.Black, alpha = 0.55f)

/** One recently used app. */
@Stable
private class Card(val app: AppEntry, position: Float) {
    /** How many places right of the centre this card is. */
    val position = Animatable(position)
    val press = Animatable(0f)

    /** 0 to 1 while the card is thrown off the top of the screen. */
    val flick = Animatable(0f)
    val reveal = Animatable(0f)
    var picture by mutableStateOf<ImageBitmap?>(null)

    /** The picture shows what the app is playing; otherwise its icon stands on a blurred backdrop. */
    var hasArtwork by mutableStateOf(false)

    /** The card nearest to the centre covers its neighbours; they swap halfway through a move. */
    val z by derivedStateOf { -abs(this.position.value).roundToInt().toFloat() }
}

/** The apps used last, as big cards. Up throws one away and stops it. */
class SwitcherOverlay(val home: HomeState) : Overlay() {
    private val graph get() = home.graph
    private val scope = CoroutineScope(AndroidUiDispatcher.Main + SupervisorJob())
    private val cards = mutableStateListOf<Card>().apply {
        graph.settings.recents.mapNotNull(graph.apps::get).forEachIndexed { i, app -> add(Card(app, i.toFloat())) }
    }

    /** Thrown away, but still flying. */
    private val leaving = mutableStateListOf<Card>()
    private var index by mutableIntStateOf(0)
    private val current get() = cards.getOrNull(index)

    override fun onClosed() = scope.cancel()

    private fun focus(next: Int) {
        current?.let(::release)
        index = next.coerceIn(0, cards.lastIndex.coerceAtLeast(0))
        cards.forEachIndexed { i, card ->
            val target = (i - index).toFloat()
            if (card.position.targetValue != target) {
                scope.launch { card.position.animateTo(target, Motion.zoomBack) }
            }
        }
    }

    override fun onMove(dir: Dir, repeat: Boolean) {
        val moved = when (dir) {
            Dir.Left -> (index > 0).also { if (it) focus(index - 1) }
            Dir.Right -> (index < cards.lastIndex).also { if (it) focus(index + 1) }
            Dir.Up -> if (repeat) false else current?.let(::quit) != null
            Dir.Down -> false
        }
        if (moved) graph.sounds.play(Sound.Move) else if (!repeat) graph.sounds.play(Sound.Edge)
    }

    private fun quit(card: Card) {
        graph.settings.recents -= card.app.id
        graph.app.getSystemService(ActivityManager::class.java).killBackgroundProcesses(card.app.packageName)
        // The others close the gap while the card is still on its way out.
        cards -= card
        leaving += card
        focus(index)
        scope.launch {
            card.flick.animateTo(1f, Motion.scroll)
            leaving -= card
            if (cards.isEmpty()) {
                delay(700)
                close()
            }
        }
    }

    override fun onSelectDown() {
        current?.let { scope.launch { it.press.animateTo(1f, Motion.press) } }
    }

    override fun onSelectCancel() {
        current?.let(::release)
    }

    private fun release(card: Card) {
        if (card.press.targetValue != 0f) scope.launch { card.press.animateTo(0f, Motion.press) }
    }

    override fun onSelect() {
        val card = current ?: return
        release(card)
        graph.sounds.play(Sound.Select)
        home.openApp(card.app, Rect(LEFT, TOP, LEFT + WIDTH, TOP + HEIGHT))
        close()
    }

    override fun onBack() {
        graph.sounds.play(Sound.Back)
        close()
    }

    @Composable
    override fun Content(backdrop: Backdrop?) {
        Frost(backdrop, rememberWallpaper(home), dim = 0.55f) { presence.value }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onBack() } }) {
            cards.forEachIndexed { i, card ->
                // Neighbours further away than two places are never on screen.
                if (abs(i - index) <= 2) {
                    key(card) { Card(card) { if (i == index) onSelect() else focus(i) } }
                }
            }
            leaving.forEach { card -> key(card) { Card(card) {} } }
            if (cards.isEmpty() && leaving.isEmpty()) {
                Label(
                    stringResource(R.string.switcher_empty), 38f,
                    Modifier.align(Alignment.Center).graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) },
                    color = LocalPalette.current.secondary,
                )
            }
        }
    }

    @Composable
    private fun BoxScope.Card(card: Card, onTap: () -> Unit) {
        LaunchedEffect(card) { load(card) }
        Box(
            Modifier
                .offset(LEFT.dp, TOP.dp)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) { placeable.place(0, 0, card.z) }
                }
                .graphicsLayer {
                    val d = card.position.value
                    val a = abs(d)
                    val p = presence.value
                    val near = a.coerceAtMost(1f)
                    val far = (a - 1f).coerceAtLeast(0f)
                    val scale = (1f - (1f - NEIGHBOUR_SCALE) * near - 0.06f * far.coerceAtMost(1f)) *
                        (1f - 0.03f * card.press.value) * lerp(0.9f, 1f, p)
                    scaleX = scale
                    scaleY = scale
                    translationX = (sign(d) * (near * NEIGHBOUR + far * NEXT) * lerp(1.25f, 1f, p)).dp.toPx()
                    translationY = (-card.flick.value * (TOP + HEIGHT + 40f)).dp.toPx()
                    alpha = p.coerceIn(0f, 1f)
                    // Nothing here overlaps enough to need a full-size offscreen buffer per card.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .size(WIDTH.dp, HEIGHT.dp)
                .pointer(onPoint = {}, onTap = onTap),
        ) {
            Spacer(
                Modifier.matchParentSize()
                    .graphicsLayer { alpha = 1f - abs(card.position.value).coerceAtMost(1f) }
                    .dropShadow(CardShape, CardShadow),
            )
            Caption(card)
            Picture(card)
        }
    }

    @Composable
    private fun BoxScope.Caption(card: Card) {
        Row(
            Modifier.align(Alignment.TopCenter).offset(y = (-94).dp).height(60.dp).requiredWidth(WIDTH.dp)
                .graphicsLayer { alpha = 1f - 0.6f * abs(card.position.value).coerceAtMost(1f) },
            horizontalArrangement = Arrangement.spacedBy(22.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TileImage(graph, card.app.id, Modifier.size(100.dp, 60.dp))
            Label(card.app.label, 34f, Modifier.weight(1f, fill = false), weight = FontWeight.SemiBold)
        }
    }

    @Composable
    private fun BoxScope.Picture(card: Card) {
        val tile by graph.tile(card.app.id)
        val color = tile?.let { Color(it.color) } ?: Color(0xFF3A3A3C)
        Box(
            Modifier.fillMaxSize()
                .clip(CardShape)
                .drawWithContent {
                    drawRect(color)
                    drawRect(Color.Black, alpha = 0.35f)
                    card.picture?.let {
                        drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = card.reveal.value)
                    }
                    drawContent()
                    val shade = 0.42f * abs(card.position.value).coerceAtMost(1f)
                    if (shade > 0f) drawRect(Color.Black, alpha = shade)
                },
            contentAlignment = Alignment.Center,
        ) {
            TileImage(
                graph, card.app.id,
                Modifier.size(350.dp, 210.dp).graphicsLayer {
                    alpha = if (card.hasArtwork) 1f - card.reveal.value else 1f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
                focus = { 0.6f },
            )
        }
    }

    private suspend fun load(card: Card) {
        if (card.picture == null) {
            val shelf = graph.shelfFor(card.app.id).firstOrNull()?.let { graph.art.art(it) }
            card.hasArtwork = shelf != null
            card.picture = shelf?.sharp ?: graph.art.brandArt(card.app)?.wallpaper ?: return
        }
        // Also finishes a fade that was cut short when the card left the screen.
        card.reveal.animateTo(1f, Motion.artwork)
    }

    // In points.
    private companion object {
        const val WIDTH = 1040f
        const val HEIGHT = 585f
        const val LEFT = (HomeMetrics.WIDTH - WIDTH) / 2
        const val TOP = 292f
        const val NEIGHBOUR_SCALE = 0.82f

        /** Distance from the centre to the first neighbour, and between those after it. */
        const val NEIGHBOUR = 800f
        const val NEXT = 620f
    }
}
