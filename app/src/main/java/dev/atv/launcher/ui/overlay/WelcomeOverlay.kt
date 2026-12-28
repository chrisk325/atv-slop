package dev.atv.launcher.ui.overlay

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import dev.atv.launcher.Graph
import dev.atv.launcher.R
import dev.atv.launcher.data.Sound
import dev.atv.launcher.ui.Dir
import dev.atv.launcher.ui.glass.rimBrush
import dev.atv.launcher.ui.theme.Label
import dev.atv.launcher.ui.theme.LocalPalette
import dev.atv.launcher.ui.theme.Motion
import dev.atv.launcher.ui.theme.textStyle
import kotlin.math.abs

private enum class Step(
    @param:DrawableRes val icon: Int,
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
    @param:StringRes val action: Int,
    @param:StringRes val skip: Int = 0,
) {
    Hello(R.drawable.ic_tv, R.string.welcome_title, R.string.welcome_body, R.string.welcome_start),
    Shelf(
        R.drawable.ic_shelf, R.string.welcome_shelf_title, R.string.welcome_shelf_body,
        R.string.welcome_shelf_allow, R.string.welcome_shelf_skip,
    ),
    Home(
        R.drawable.ic_home, R.string.welcome_home_title, R.string.welcome_home_body,
        R.string.welcome_home_set, R.string.welcome_home_skip,
    ),
}

/** The first run: says hello and asks for the two things only the viewer can grant. */
class WelcomeOverlay(val graph: Graph, val actions: HostActions) : Overlay() {
    private val steps = Step.entries.filterNot(::isDone)
    private var index by mutableIntStateOf(0)
    private var button by mutableIntStateOf(0)
    private var pressed by mutableStateOf(false)
    private val step get() = steps[index]

    private fun isDone(step: Step) = when (step) {
        Step.Hello -> false
        Step.Shelf -> !graph.shelf.isSupported || graph.shelf.hasPermission
        Step.Home -> graph.defaultHome.isDefault
    }

    private fun go(to: Int) {
        button = 0
        index = to
    }

    private fun next() = if (index < steps.lastIndex) go(index + 1) else close()

    /** Leaving with the Home button counts as having seen it, too. */
    override fun onClosed() {
        graph.settings.welcomed = true
    }

    override fun onMove(dir: Dir, repeat: Boolean) {
        val last = if (step.skip == 0) 0 else 1
        val target = (button + dir.dy).coerceIn(0, last)
        if (target != button) {
            pressed = false
            button = target
            graph.sounds.play(Sound.Move)
        } else if (!repeat) graph.sounds.play(Sound.Edge)
    }

    override fun onSelectDown() {
        pressed = true
    }

    override fun onSelectCancel() {
        pressed = false
    }

    override fun onSelect() {
        pressed = false
        graph.sounds.play(Sound.Select)
        when {
            button == 1 || step == Step.Hello -> next()
            step == Step.Shelf -> actions.requestShelfPermission()
            else -> actions.requestDefaultHome()
        }
    }

    override fun onBack() {
        if (index > 0) {
            graph.sounds.play(Sound.Back)
            go(index - 1)
        } else graph.sounds.play(Sound.Edge)
    }

    override fun onMenu() = Unit

    @Composable
    override fun Content(backdrop: Backdrop?) {
        val reduceMotion = graph.settings.reduceMotion
        val slide = remember { Animatable(0f) }
        LaunchedEffect(index) { slide.animateTo(index.toFloat(), Motion.scroll) }
        // Coming back from a system screen where access was granted moves on by itself.
        LaunchedEffect(graph.accessVersion) { if (!closing && isDone(step)) next() }

        Frost(backdrop, graph.defaultArt?.wallpaper, dim = 0.62f) { presence.value }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) }) {
            steps.forEachIndexed { i, step ->
                Page(step, active = i == index) {
                    val d = i - slide.value
                    alpha = (1f - abs(d) * 1.6f).coerceIn(0f, 1f)
                    if (!reduceMotion) translationX = d * 520.dp.toPx()
                }
            }
            if (steps.size > 1) Dots(Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp)) { slide.value }
        }
    }

    @Composable
    private fun BoxScope.Page(
        step: Step,
        active: Boolean,
        layer: GraphicsLayerScope.() -> Unit,
    ) {
        val palette = LocalPalette.current
        Column(
            Modifier.align(Alignment.Center).padding(bottom = 60.dp).graphicsLayer(layer),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val shape = RoundedCornerShape(42.dp)
            Box(
                Modifier.size(168.dp)
                    .background(palette.rowFill, shape)
                    .border(1.5f.dp, rimBrush(), shape),
                contentAlignment = Alignment.Center,
            ) { TintIcon(step.icon, 92.dp) { palette.text } }
            Label(
                stringResource(step.title), 96f, Modifier.padding(top = 44.dp),
                weight = FontWeight.Bold, align = TextAlign.Center,
            )
            BasicText(
                stringResource(step.body), Modifier.padding(top = 20.dp).widthIn(max = 1120.dp),
                style = textStyle(36f, FontWeight.Normal, palette.secondary, TextAlign.Center)
                    .copy(lineBreak = LineBreak.Heading),
            )
            Column(
                Modifier.padding(top = 64.dp).height(168.dp).width(560.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                listOf(step.action, step.skip).filter { it != 0 }.forEachIndexed { i, label ->
                    GlassButton(
                        label = stringResource(label),
                        focused = active && button == i,
                        pressed = pressed,
                        onFocus = { if (active) button = i },
                        onClick = { if (active) onSelect() },
                        modifier = Modifier.width(560.dp),
                        height = 74.dp,
                    )
                }
            }
        }
    }

    @Composable
    private fun Dots(modifier: Modifier, position: () -> Float) {
        val color = LocalPalette.current.text
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(steps.size) { i ->
                Spacer(
                    Modifier.size(12.dp).drawBehind {
                        val near = (1f - abs(i - position())).coerceIn(0f, 1f)
                        drawCircle(color, alpha = 0.3f + 0.7f * near)
                    },
                )
            }
        }
    }
}
